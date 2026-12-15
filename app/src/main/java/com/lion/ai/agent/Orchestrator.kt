package com.lion.ai.agent

import android.content.SharedPreferences
import com.lion.ai.core.TimeBox
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ToolCall
import com.lion.ai.tools.ToolContext
import com.lion.ai.tools.ToolGroup
import com.lion.ai.tools.ToolResult
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * LION-ORCHESTRATOR: طبقة التنسيق (Orchestration) الموحّدة — تغيير واحد يجمع ما كان موزّعاً:
 * مصنّف الطلب، آلة حالة التنفيذ، سلوك الأدوات (مهلة/إعادة/ذاكرة مؤقتة)، درع الدقة،
 * وسجل التتبّع (Trace) الذي يغذّي لوحة المراقبة.
 *
 * القواعد التي يفرضها هذا الملف (معايير القبول):
 *  1) التصنيف: [RouteKind.GENERAL_KNOWLEDGE] يذهب للمزود مباشرة بلا حلقة أدوات،
 *     [RouteKind.APP_TOOL_ACTION] و[RouteKind.HYBRID] يمرّان عبر أدوات التطبيق.
 *  2) النموذج لا ينفّذ الأدوات بنفسه: يطلب استدعاءً بصيغة JSON داخل [[TOOL]]، والتطبيق
 *     ينفّذ عبر [runTool] ويعيد النتيجة — ولا يُعرض رد نهائي قبل SUCCEEDED/FAILED.
 *  3) مهلة أداة واحدة [TOOL_TIMEOUT_MS] وإعادة [TOOL_RETRIES] مرات بـ[TOOL_BACKOFF_MS]،
 *     والفشل يعود خطأً صريحاً (E_*) لا إجابة مخترعة.
 *  4) الدقة: بيانات التطبيق تأتي من نتيجة الأداة فقط؛ وعند وعد بلا تنفيذ يُنطق الفشل
 *     صراحةً عبر [guardPromise] بدل ادعاء التنفيذ.
 *  5) الأداء: قراءات الشبكة المتكررة تُخزَّن مؤقتاً ([CACHEABLE_TOOLS])، والاستدعاءات
 *     المتوازية وfallback المزود يبقىان كما هما في ToolAgent/RoutePolicy.
 *  6) المراقبة: كل طلب trace_id + الحالة + المزود + الزمن + الأدوات ونتائجها + سبب الفشل،
 *     تُحفظ في prefs ويقرأها [summary] في لوحة CommsLog.
 */
object Orchestrator {

    // ===== سياسة تنفيذ الأدوات =====

    /** مهلة الأداة الواحدة (8–10 ثوانٍ كما هو مطلوب): شبكة معلّقة لا تأكل الحلقة. */
    const val TOOL_TIMEOUT_MS = 9_000L

    /** عدد إعادة المحاولة بعد المحاولة الأولى (إعادة ×2). */
    const val TOOL_RETRIES = 2

    /** تراجع الخلف (Backoff): 400ms ثم 1200ms — يمنع إغراق الخادم عند العطل. */
    val TOOL_BACKOFF_MS = longArrayOf(400L, 1_200L)

    /**
     * أدوات تُعفى من مهلة 9 ثوانٍ لأن لها مهلتها الخاصة أو تشغيلها طويل
     * (انتظار بناء، تحميل وسائط، استدعاء MCP بمهلته 60 ثانية، أوامر صلاحيات طويلة).
     */
    private val LONG_RUNNING_PREFIXES = listOf(
        "mcp_", "github_wait", "github_clone", "github_push", "media_", "live_",
        "iptv_", "termux_", "file_unzip", "web_api"
    )

    /** أدوات قراءة شبكية متكررة تُخزَّن مؤقتاً (لا تُخزَّن ملفات ولا كتابة أبداً). */
    internal val CACHEABLE_TOOLS = setOf("web_search", "news_search")

    /** صلاحية الذاكرة المؤقتة للقراءات المتكررة. */
    const val CACHE_TTL_MS = 120_000L

    fun retryDelayMs(attempt: Int): Long = TOOL_BACKOFF_MS.getOrElse(attempt - 1) { TOOL_BACKOFF_MS.last() }

    /**
     * هل تُعاد المحاولة؟ فقط لعمليات القراءة حين تُصَرّح الأداة بأن الفشل عابر
     * (retryable=true) أو انتهت مهلتنا (E_TIMEOUT) — الفشل المنطقي («غير موجود») لا يُعاد.
     */
    fun shouldRetry(result: ToolResult, attempt: Int, mutating: Boolean): Boolean =
        !mutating && attempt <= TOOL_RETRIES && !result.ok &&
            (result.retryable == true || result.errorCode == "E_TIMEOUT")

    /** هل هذه الأداة طويلة التشغيل فلا تدخل مهلة 9 ثوانٍ؟ */
    fun isLongRunning(toolName: String): Boolean = LONG_RUNNING_PREFIXES.any { toolName.startsWith(it) }

    fun timeoutResult(call: ToolCall): ToolResult = ToolResult(
        call.name,
        "⛔ انتهت مهلة تنفيذ الأداة (${TOOL_TIMEOUT_MS / 1_000} ثوانٍ) ولم تصل نتيجة. " +
            "هذا فشل صريح لا إجابة بديلة: أعد المحاولة أو اطلب بيانات أخرى أو صلّح الاتصال.",
        false,
        errorCode = "E_TIMEOUT",
        retryable = true
    )

    // ===== المصنّف الموحّد =====

    /**
     * تصنيف الطلب إلى مسار واحد من ثلاثة (المدخل: قرار البوابة نفسها فلا يتفرّق التوجيه):
     *  - [RouteKind.GENERAL_KNOWLEDGE]: بوابة الجواب المباشر (مجاملة/معرفة/بحث صريح/معلومة
     *    حيّة مباشرة) — لا حلقة أدوات إطلاقاً.
     *  - [RouteKind.APP_TOOL_ACTION]: الوكيل مطلوب وله عمل على التطبيق (ملفات/كود/Git/خوادم/
     *    موصلات/مهمة مفتوحة/وضع المطوّر) — النتيجة من الأداة لا من معرفة النموذج.
     *  - [RouteKind.HYBRID]: الوكيل مطلوب لجلب معلومة (ويب/أخبار/وسائط) ثم يصوغ المزود الرد
     *    من نتيجة الأداة.
     */
    fun classify(
        chatMode: ChatMode,
        hasWork: Boolean,
        toolGroups: Set<ToolGroup>,
        agentRequested: Boolean
    ): RouteKind {
        if (!agentRequested || toolGroups.isEmpty()) return RouteKind.GENERAL_KNOWLEDGE
        if (hasWork || chatMode == ChatMode.CODE) return RouteKind.APP_TOOL_ACTION
        return if (toolGroups.any { it in EXEC_GROUPS }) RouteKind.APP_TOOL_ACTION
        else RouteKind.HYBRID
    }

    /** مجموعات «تنفيذ على التطبيق»: نتيجتها فعل لا صياغة. */
    private val EXEC_GROUPS = setOf(
        ToolGroup.FILES, ToolGroup.CODE, ToolGroup.SHELL, ToolGroup.GITHUB,
        ToolGroup.CONTROL, ToolGroup.QUALITY, ToolGroup.MEMORY, ToolGroup.MCP,
        ToolGroup.DATABASE, ToolGroup.FIREBASE, ToolGroup.CONNECTORS, ToolGroup.COMMS
    )

    // ===== آلة حالة الطلب =====

    /** انتقال صحيح فقط للأمام؛ ما عداه يُتجاهل (يمنع إخفاء فشل سابق كنجاح). */
    fun canTransition(from: RequestState, to: RequestState): Boolean = when (from) {
        RequestState.PENDING -> to == RequestState.RUNNING || to == RequestState.FAILED
        RequestState.RUNNING -> to == RequestState.SUCCEEDED || to == RequestState.FAILED
        RequestState.SUCCEEDED, RequestState.FAILED -> false
    }

    data class ToolTrace(
        val name: String,
        val ok: Boolean,
        val ms: Long,
        val attempt: Int,
        val note: String = ""
    )

    data class RequestTrace(
        val traceId: String,
        val chatId: String,
        val kind: RouteKind,
        val promptPreview: String,
        val state: RequestState,
        val startedAt: Long,
        val endedAt: Long = 0L,
        val provider: String = "",
        val latencyMs: Long = 0L,
        val tools: List<ToolTrace> = emptyList(),
        val failure: String = ""
    )

    private const val TRACE_KEY = "orch_trace_v1"
    private const val TRACE_MAX = 40
    private const val TOOLS_MAX = 40

    private val active = LinkedHashMap<String, RequestTrace>()
    private val byChat = HashMap<String, String>()
    private var seq = 0

    /** يبدأ تتبّع طلب: الحالة PENDING، ويُغلق أي تتبّع سابق لنفس المحادثة كـ FAILED (superseded). */
    @Synchronized
    fun begin(prefs: SharedPreferences, chatId: String, kind: RouteKind, prompt: String, now: Long = System.currentTimeMillis()): String {
        byChat[chatId]?.let { old -> finish(prefs, old, ok = false, provider = "", failure = "superseded", now = now) }
        seq++
        val traceId = "t${now.toString(36)}-$seq"
        active[traceId] = RequestTrace(
            traceId = traceId,
            chatId = chatId,
            kind = kind,
            promptPreview = prompt.trim().take(80),
            state = RequestState.PENDING,
            startedAt = now
        )
        byChat[chatId] = traceId
        return traceId
    }

    /** Pending → Running: بدأ التنفيذ فعلياً (مزوّد أو أداة). */
    @Synchronized
    fun markRunning(traceId: String) {
        val t = active[traceId] ?: return
        if (canTransition(t.state, RequestState.RUNNING)) active[traceId] = t.copy(state = RequestState.RUNNING)
    }

    /** يُسجّل تنفيذ أداة واحدة على تتبّع المحادثة النشط (يتزامن مع تنفيذ متوازٍ). */
    @Synchronized
    fun recordTool(chatId: String, name: String, ok: Boolean, ms: Long, attempt: Int, note: String = "") {
        val traceId = byChat[chatId] ?: return
        val t = active[traceId] ?: return
        if (t.state != RequestState.RUNNING) return
        val tools = (t.tools + ToolTrace(name, ok, ms, attempt, note)).takeLast(TOOLS_MAX)
        active[traceId] = t.copy(tools = tools)
    }

    /** Running/Pending → Succeeded/Failed ويُحفظ في سجل المراقبة. */
    @Synchronized
    fun finish(
        prefs: SharedPreferences,
        traceId: String,
        ok: Boolean,
        provider: String = "",
        failure: String = "",
        now: Long = System.currentTimeMillis()
    ): RequestTrace? {
        val t = active[traceId] ?: return null
        val next = if (ok) RequestState.SUCCEEDED else RequestState.FAILED
        if (!canTransition(t.state, next)) return null
        val done = t.copy(
            state = next,
            endedAt = now,
            provider = provider,
            latencyMs = (now - t.startedAt).coerceAtLeast(0L),
            failure = if (ok) "" else failure.ifBlank { "unknown" }
        )
        active.remove(traceId)
        if (byChat[t.chatId] == traceId) byChat.remove(t.chatId)
        persist(prefs, done)
        return done
    }

    private fun persist(prefs: SharedPreferences, trace: RequestTrace) {
        runCatching {
            val list = load(prefs).toMutableList()
            list.removeAll { it.traceId == trace.traceId }
            list.add(trace)
            val arr = JSONArray()
            list.sortedByDescending { it.startedAt }.take(TRACE_MAX).forEach { t ->
                arr.put(
                    JSONObject()
                        .put("id", t.traceId)
                        .put("chat", t.chatId)
                        .put("kind", t.kind.id)
                        .put("prompt", t.promptPreview)
                        .put("state", t.state.name)
                        .put("at", t.startedAt)
                        .put("end", t.endedAt)
                        .put("provider", t.provider)
                        .put("ms", t.latencyMs)
                        .put("fail", t.failure)
                        .put(
                            "tools",
                            JSONArray().also { ta ->
                                t.tools.forEach { tool ->
                                    ta.put(
                                        JSONObject()
                                            .put("n", tool.name)
                                            .put("ok", tool.ok)
                                            .put("ms", tool.ms)
                                            .put("att", tool.attempt)
                                            .put("note", tool.note)
                                    )
                                }
                            }
                        )
                )
            }
            prefs.edit().putString(TRACE_KEY, arr.toString()).apply()
        }
    }

    /** قراءة السجل المحفوظ (للوحة المراقبة والاختبارات). */
    fun load(prefs: SharedPreferences): List<RequestTrace> {
        val raw = prefs.getString(TRACE_KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                RequestTrace(
                    traceId = o.optString("id"),
                    chatId = o.optString("chat"),
                    kind = RouteKind.entries.firstOrNull { it.id == o.optString("kind") } ?: RouteKind.GENERAL_KNOWLEDGE,
                    promptPreview = o.optString("prompt"),
                    state = RequestState.entries.firstOrNull { it.name == o.optString("state") } ?: RequestState.FAILED,
                    startedAt = o.optLong("at"),
                    endedAt = o.optLong("end"),
                    provider = o.optString("provider"),
                    latencyMs = o.optLong("ms"),
                    failure = o.optString("fail"),
                    tools = runCatching {
                        val ta = o.optJSONArray("tools") ?: JSONArray()
                        (0 until ta.length()).mapNotNull { j ->
                            val to = ta.optJSONObject(j) ?: return@mapNotNull null
                            ToolTrace(
                                name = to.optString("n"),
                                ok = to.optBoolean("ok"),
                                ms = to.optLong("ms"),
                                attempt = to.optInt("att", 1),
                                note = to.optString("note")
                            )
                        }
                    }.getOrDefault(emptyList())
                )
            }
        }.getOrDefault(emptyList())
    }

    data class TraceSummary(
        val total: Int,
        val running: Int,
        val succeeded: Int,
        val failed: Int,
        val avgLatencyMs: Long,
        val topFailures: List<Pair<String, Int>>
    )

    /** ملخص لوحة المراقبة: عدّاد كل حالة + متوسط الزمن + أكثر أسباب الفشل. */
    @Synchronized
    fun summary(prefs: SharedPreferences): TraceSummary {
        val done = load(prefs)
        val runningNow = active.values.count { it.state == RequestState.RUNNING || it.state == RequestState.PENDING }
        val succeeded = done.count { it.state == RequestState.SUCCEEDED }
        val failed = done.count { it.state == RequestState.FAILED }
        val avg = if (done.isEmpty()) 0L else done.map { it.latencyMs }.average().toLong()
        val failures = done.filter { it.state == RequestState.FAILED && it.failure.isNotBlank() }
            .groupingBy { it.failure }.eachCount()
            .entries.sortedByDescending { it.value }.take(3)
            .map { it.key to it.value }
        return TraceSummary(done.size, runningNow, succeeded, failed, avg, failures)
    }

    // ===== تنفيذ الأداة: مهلة + إعادة + ذاكرة + تتبّع =====

    private data class CacheEntry(val result: ToolResult, val at: Long)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    internal fun cacheKey(call: ToolCall): String = call.name + "\u0001" + call.args.toString()

    /** قراءة من الذاكرة المؤقتة إن لم تنتهِ الصلاحية (يُختبَر بالوقت الحالي للعزل). */
    internal fun cacheGet(key: String, now: Long): ToolResult? {
        val e = cache[key] ?: return null
        if (now - e.at > CACHE_TTL_MS) {
            cache.remove(key)
            return null
        }
        return e.result
    }

    internal fun cachePut(key: String, result: ToolResult, now: Long) {
        cache[key] = CacheEntry(result, now)
    }

    /**
     * نقطة التنفيذ الوحيدة للأداة في الحلقة: مهلة [TOOL_TIMEOUT_MS] (أو مهلة الأداة الطويلة)،
     * إعادة ×[TOOL_RETRIES] بـ[TOOL_BACKOFF_MS] للأعطال العابرة فقط، ذاكرة مؤقتة للقراءات
     * المتكررة، وتسجيل كل محاولة على تتبّع الطلب. الفشل يعود خطأً صريحاً لا إجابة بديلة.
     */
    suspend fun runTool(ctx: ToolContext, call: ToolCall): ToolResult {
        val mutating = AiTools.isMutation(call)
        val cacheable = !mutating && call.name in CACHEABLE_TOOLS
        if (cacheable) {
            cacheGet(cacheKey(call), System.currentTimeMillis())?.let { hit ->
                recordTool(ctx.chatId, call.name, hit.ok, 0L, 1, "cache")
                return hit
            }
        }
        val timeoutMs = if (isLongRunning(call.name)) null else TOOL_TIMEOUT_MS
        var attempt = 0
        while (true) {
            attempt++
            val t0 = System.currentTimeMillis()
            val result = if (timeoutMs == null) {
                runCatching { AiTools.execute(ctx, call) }.getOrElse {
                    ToolResult(call.name, "⛔ فشل تنفيذ الأداة: ${it.message ?: it.javaClass.simpleName}", false, errorCode = "E_EXCEPTION", retryable = true)
                }
            } else {
                val fallback = timeoutResult(call)
                TimeBox.await(
                    TimeBox.start(fallback) { AiTools.execute(ctx, call) },
                    timeoutMs,
                    fallback
                )
            }
            val ms = System.currentTimeMillis() - t0
            val note = when {
                result.errorCode == "E_TIMEOUT" -> "timeout"
                attempt > 1 -> "retry$attempt"
                else -> ""
            }
            recordTool(ctx.chatId, call.name, result.ok, ms, attempt, note)
            if (result.ok) {
                if (cacheable) cachePut(cacheKey(call), result, System.currentTimeMillis())
                return result
            }
            if (!shouldRetry(result, attempt, mutating)) return result
            delay(retryDelayMs(attempt))
        }
    }

    // ===== درع الدقة: لا «سأفعل» بلا تنفيذ =====

    /**
     * صيغ الوعد النموذجي بعد تطبيع TextNorm (تُزال التشكيل وتهجئ الأ/إ) — تُفحص على الرد
     * النهائي حين لم تُنفَّذ أي أداة في الطلب كله.
     */
    internal val BARE_PROMISE = Regex(
        "(?:سافعل|سانفذ|سوف انفذ|سابدا|ساوخذ|ساجري|ساجيب|ساعمل|ساتصل|ساحاول|سارسل|ساغير|ساجعل)" +
            "|جاري (?:التنفيذ|القراءة|التجهيز|التحضير|العمل|التحميل)" +
            "|\\bi (?:will|'ll) (?:do|run|execute|start|check)\\b|\\blet me\\b",
        RegexOption.IGNORE_CASE
    )

    const val NO_EXECUTION_NOTICE =
        "⚠️ لم يصل التطبيق إلى نتيجة أداة فعلية لهذه الخطوة، فلا أستطيع ادعاء التنفيذ. " +
            "أعد الطلب بصياغة أوضح، أو تحقق من توفر الأداة والاتصال، وسأنفّذ فعلياً قبل الإجابة بالنجاح."

    /** هل الرد وعدٌ خالص بلا تنفيذ؟ (لا يُطبَّق إلا when [toolsUsed] فارغ). */
    fun isBarePromise(reply: String): Boolean {
        val t = TextNorm.forMatch(reply.trim())
        return BARE_PROMISE.containsMatchIn(t)
    }

    /** درع الرد النهائي: وعد بلا أي أداة منفّذة → إخطار فشل صريح بدل ادعاء التنفيذ. */
    fun guardPromise(reply: String, toolsUsed: List<String>): String {
        if (toolsUsed.isNotEmpty()) return reply
        if (!isBarePromise(reply)) return reply
        return reply.trimEnd() + "\n\n" + NO_EXECUTION_NOTICE
    }
}

/** حالة تنفيذ الطلب الموحّدة: Pending → Running → Succeeded/Failed. */
enum class RequestState { PENDING, RUNNING, SUCCEEDED, FAILED }

/** تصنيف الطلب الموحّد لطبقة التنسيق (يُقرأ من شاشات التتبّع والاختبارات). */
enum class RouteKind(val id: String, val label: String) {
    GENERAL_KNOWLEDGE("general_knowledge", "معرفة عامة"),
    APP_TOOL_ACTION("app_tool_action", "إجراء أدوات التطبيق"),
    HYBRID("hybrid", "هجين: أداة ثم صياغة")
}
