package com.lion.ai.providers
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.lion.ai.agent.Channel
import com.lion.ai.agent.QuotaGuard
import com.lion.ai.web.WebGateway
import com.lion.ai.web.WebChatRuntime

/**
 * فحص حقيقي للمزودات: يرسل طلباً صغيراً بنفس مسار المحادثة (مباشر ثم الخادم)،
 * فلا تظهر علامة ✔ إلا إذا عاد رد فعلي. النتيجة تُحفظ في ProviderHealth فتبقى بعد الإغلاق.
 */
object ProviderProbe {
    enum class State { OK, FAIL, LIMITED }

    data class Result(val state: State, val note: String, val atMs: Long, val model: String = "")

    const val FRESH_MS = 10 * 60 * 1000L
    private const val TIMEOUT_MS = 25_000L
    private const val PARALLEL = 4

    fun stateOf(e: ProviderHealth.Entry): Result {
        val limited = !e.ok && e.note.startsWith("⏳")
        return Result(if (e.ok) State.OK else if (limited) State.LIMITED else State.FAIL, e.note, e.atMs)
    }

    fun cached(prefs: SharedPreferences, id: String): Result? {
        val parts = prefs.getString("provider_probe_$id", null)?.split("|", limit = 4) ?: return null
        if (parts.size != 4) return null
        val state = runCatching { State.valueOf(parts[0]) }.getOrNull() ?: return null
        return Result(state, parts[3], parts[1].toLongOrNull() ?: return null, parts[2])
    }

    fun isFresh(r: Result?): Boolean =
        r != null && System.currentTimeMillis() - r.atMs < FRESH_MS

    /** فحص مزود واحد (حاجز، يُستدعى من خيط الإدخال/الإخراج). */
    fun check(prefs: SharedPreferences, info: ProviderInfo): Result {
        val id = info.id
        if (WebChatRuntime.isWeb(id)) {
            if (!WebChatRuntime.available(prefs, id)) return finish(prefs, id, State.FAIL, "فعّل جلسة الموقع وسجّل الدخول أولاً")
            val cap = if (com.lion.ai.web.MediaPages.isMediaPage(id)) 360_000L else TIMEOUT_MS
            val reply = runCatching { WebChatRuntime.test(prefs, id, timeoutOverrideMs = cap) }
                .getOrElse { "❌ " + (it.message ?: "تعذر فحص الجلسة") }
            return if (reply.startsWith("✅")) finish(prefs, id, State.OK, "")
                else finish(prefs, id, State.FAIL, reply)
        }
        val model = prefs.getString("model_$id", "").orEmpty().ifBlank { info.defaultModel }
        val key = (prefs.getString("api_key_$id", "") ?: "").trim()
        val account = prefs.getString("cf_account_id", "") ?: ""
        val isServer = info.custom || id == "local_proxy" || id.startsWith(UserPlatforms.PREFIX)

        if (key.isBlank() && !info.keyless && !isServer && id != DshLocal.ID) {
            return finish(prefs, id, State.FAIL, "لا يوجد مفتاح API", model)
        }
        if (info.needsAccountId && account.isBlank()) {
            return finish(prefs, id, State.FAIL, "Account ID ناقص", model)
        }
        if (id == DshLocal.ID) {
            val report = DshLocal.status(key, LlmClient.endpoint(id, DshLocal.DEFAULT_URL), model)
            return if ("✅ سيعمل" in report) finish(prefs, id, State.OK, "", model)
            else finish(prefs, id, State.FAIL, report.takeLast(200), model)
        }
        val probe = "أجب بكلمة واحدة فقط: تم"
        val reply = runCatching {
            var r = LlmClient.ask(probe, key, id, emptyList(), model, account, readTimeoutMs = 12_000, via = Channel.DIRECT)
            if (LlmClient.isErrorReply(r) && WebGateway.shouldRoute(id)) {
                val viaServer = LlmClient.ask(probe, key, id, emptyList(), model, account, readTimeoutMs = 12_000, via = Channel.GATEWAY)
                if (!LlmClient.isErrorReply(viaServer)) r = viaServer
            }
            r
        }.getOrElse { "⚠️ " + (it.message ?: "خطأ غير معروف") }

        return when {
            reply.isBlank() -> finish(prefs, id, State.FAIL, "رد فارغ", model)
            reply.startsWith("⏳") -> finish(prefs, id, State.LIMITED, reply, model)
            LlmClient.isErrorReply(reply) -> finish(prefs, id, State.FAIL, reply, model)
            else -> finish(prefs, id, State.OK, "", model)
        }
    }

    private fun finish(prefs: SharedPreferences, id: String, s: State, note: String, testedModel: String = ""): Result {
        val clean = note.removePrefix("⚠️").removePrefix("🔑").trim()
        val stored = if (s == State.LIMITED && !clean.startsWith("⏳")) "⏳ $clean" else clean
        ProviderHealth.record(prefs, id, s == State.OK, stored)
        if (s == State.OK) QuotaGuard.clear(id) else QuotaGuard.mark(id, if (s == State.LIMITED) QuotaGuard.Kind.RATE else QuotaGuard.classify(clean))
        val at = System.currentTimeMillis()
        val info = PROVIDERS.firstOrNull { it.id == id }
        val model = if (WebChatRuntime.isWeb(id)) "جلسة الويب" else testedModel.ifBlank {
            prefs.getString("model_$id", "").orEmpty().ifBlank { info?.defaultModel.orEmpty() }
        }
        val safeModel = model.replace('|', '/')
        val safeNote = stored.replace('|', '/').replace('\n', ' ').take(160)
        prefs.edit().putString("provider_probe_$id", "${s.name}|$at|$safeModel|$safeNote").apply()
        return Result(s, safeNote, at, safeModel)
    }

    /**
     * يفحص القائمة بتوازٍ محدود (4)، لكل مزود سقف زمني. [onStart]/[onResult] يُستدعيان
     * من أي خيط، تُنقل تحديثات الواجهة إلى الخيط الرئيسي.
     */
    suspend fun checkAll(
        prefs: SharedPreferences,
        list: List<ProviderInfo>,
        onStart: (String) -> Unit,
        onResult: (String, Result) -> Unit
    ) = coroutineScope {
        val gate = Semaphore(PARALLEL)
        list.map { info ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    withContext(Dispatchers.Main) { onStart(info.id) }
                    val cap = if (com.lion.ai.web.MediaPages.isMediaPage(info.id)) 360_000L else TIMEOUT_MS
                    val r = withTimeoutOrNull(cap) {
                        withContext(Dispatchers.IO) { check(prefs, info) }
                    } ?: finish(prefs, info.id, State.FAIL, "انتهت المهلة (${cap / 1000}ث)")
                    withContext(Dispatchers.Main) { onResult(info.id, r) }
                }
            }
        }.awaitAll()
    }
}
