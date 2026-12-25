package com.lion.ai.tools
import android.content.SharedPreferences
import com.lion.ai.agent.RoutePolicy
import com.lion.ai.data.ImageAttachment
import com.lion.ai.providers.LlmClient
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * جسر «صورة ← نص» للدردشات والمزودات التي لا تقرأ الصور (صفحات الويب والموديلات بلا رؤية).
 *
 * نحوّل الصور إلى نص بموديل رؤية (استخراج حرفي للنص الظاهر + وصف دقيق)، ثم يُلحق النص بالرسالة
 * أو يُعاد كنتيجة أداة `image_read`. السلسلة: كل مزود لديه مفتاح وموديل رؤية (ومنها Pollinations)
 * ← خدمة OVHcloud المجانية بلا مفتاح. عند فشل مزود ننتقل تلقائياً إلى التالي.
 */
object ImageToText {
    /** ترتيب تفضيل لا حصر: أي مزود آخر أضاف له المستخدم مفتاحاً وموديل رؤية يُلحق بعد هؤلاء. */
    private val ORDER = listOf(
        "gemini", "openai", "claude", "qwen", "mistral", "openrouter", "groq", "together",
        "nvidia", "cloudflare", "zai", "ollama", "deepseek", "ovh", "custom"
    )

    private const val QWEN_VISION_MODEL = "qwen-vl-plus"
    private const val POLLINATIONS = "pollinations"
    private const val POLLINATIONS_URL = "https://gen.pollinations.ai/v1/chat/completions"
    private const val POLLINATIONS_MODEL = "openai"
    private const val OVH_URL = "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1/chat/completions"

    /** المجاني بلا مفتاح محدود بطلبين في الدقيقة لكل موديل، لذا نجرّب أكثر من موديل بالتتابع. */
    private val OVH_FREE_MODELS =
        listOf("Qwen3.6-27B", "Qwen2.5-VL-72B-Instruct", "Mistral-Small-3.2-24B-Instruct-2506")

    private const val INSTRUCTION =
        "حلّل الصور المرفقة بدقة لتُستخدم نتيجتك بديلاً عن رؤيتها. لكل صورة بالترتيب: " +
            "1) إن كانت لقطة شاشة أو صورة تحوي نصاً فانسخ النص الظاهر حرفياً وبنفس لغته وترتيبه (OCR) دون تلخيص. " +
            "2) ثم صف ما فيها بإيجاز دقيق (عناصر الواجهة، الأخطاء، الأرقام، الأشخاص والأشياء والألوان). " +
            "لا تخمّن ما لا يُرى، واذكر بوضوح ما هو غير مقروء."

    /** كل المزودات الجاهزة (لها مفتاح وموديلها يقرأ الصور) بترتيب التفضيل، والمفضَّل أولاً إن كان صالحاً. */
    fun candidates(prefs: SharedPreferences, preferred: String? = null): List<String> {
        val extras = runCatching { prefs.all.keys.toList() }.getOrDefault(emptyList())
            .filter { it.startsWith("api_key_") }
            .map { it.removePrefix("api_key_") }
            .filter { it !in ORDER && it != POLLINATIONS }
            .filter { !prefs.getString("model_$it", "").isNullOrBlank() }
            .sorted()
        val ready = (ORDER + extras).filter { p ->
            val key = prefs.getString("api_key_$p", "").orEmpty()
            val model = prefs.getString("model_$p", "").orEmpty()
            com.lion.ai.agent.AutoProviderPool.allows(prefs, p) && key.isNotBlank() &&
                (p == "qwen" || LlmClient.supportsVision(p, model))
        }
        return if (preferred != null && preferred in ready) listOf(preferred) + ready.filter { it != preferred } else ready
    }

    /** موديل Qwen النصي لا يرى الصور، فنستبدله بموديل رؤية من المزود نفسه. */
    private fun visionModel(prefs: SharedPreferences, provider: String): String {
        val chosen = RoutePolicy.modelFor(prefs, provider)
        return if (provider == "qwen" && !chosen.contains("vl", ignoreCase = true)) QWEN_VISION_MODEL else chosen
    }

    /** مزود رؤية جاهز (له مفتاح وموديله يقرأ الصور)، أو null. */
    fun pickProvider(prefs: SharedPreferences): String? = candidates(prefs).firstOrNull()

    /**
     * الاحتياط الدائم: OCR محلي فقط (بلا مفتاح وبلا إنترنت) لمرفقات الصور.
     * يقرأ النص اللاتيني والأرقام والأكواد؛ العربية تحتاج مزود رؤية. يعيد null إن لم يُعثر على نص.
     * حاجب: يُستدعى من خيط IO.
     */
    fun localDescribe(images: ImageAttachment): String? = ImageTools.localOcrAttachments(images)

    fun asPromptBlock(names: String, analysis: String): String =
        "[صور مرفقة ($names) — حلّلها التطبيق بنموذج رؤية لأن هذه الدردشة لا تستقبل الصور؛ " +
            "اعتمد على التحليل التالي كأنك ترى الصور]\n$analysis\n[نهاية تحليل الصور]"

    /**
     * كتلة الصور المحوّلة محلياً (OCR بلا مزود رؤية). تُرسل دائماً حتى لو لم يُستخرج نص،
     * لأن رفض الرفع كلياً ليس خياراً — الصورة قد تكون فاشلة القراءة لكن سؤال المستخدم يبقى صالحاً.
     */
    fun asLocalBlock(names: String, ocr: String?): String = buildString {
        append("[صور مرفقة ($names) — هذه الدردشة لا تستقبل الصور مباشرة]\n")
        if (ocr.isNullOrBlank()) {
            append("لم يُستخرج نص من الصور محلياً (OCR المحلي يقرأ اللاتينية والأرقام فقط؛ العربية تحتاج موديل رؤية). ")
            append("أجب على سؤال المستخدم بما يمكن، وإن كان الجواب يتوقف على محتوى الصورة فاطلب منه لصق النص الظاهر فيها.")
        } else {
            append("النص المستخرج محلياً (OCR — لاتيني/أرقام):\n$ocr")
        }
        lastFailure?.let { append("\n[سبب فشل الرؤية السحابية: $it]") }
        append("\n[نهاية تحليل الصور]")
    }

    /** مزود فشل بسبب مفتاح/صلاحية/حصة يُستبعد مؤقتاً. المفتاح الجديد يُجرَّب فوراً. */
    private val cooldown = ConcurrentHashMap<String, Pair<Long, String>>()
    private const val COOLDOWN_MS = 10 * 60_000L
    private const val KEYLESS_COOLDOWN_MS = 60_000L
    private const val ATTEMPT_TIMEOUT_MS = 25_000
    private const val KEYED_BUDGET_MS = 50_000L

    @Volatile private var lastWinner: String? = null

    /** أسباب فشل كل المزودين في آخر محاولة، مثل «gemini: 403 | pollinations: HTTP 401». */
    @Volatile var lastFailure: String? = null

    /** طبقة الشبكة (العنوان، المفتاح، الجسم) ← (الرمز، الرد). قابلة للاستبدال في الاختبارات. */
    internal var transport: (String, String, String) -> Pair<Int, String> = ::post

    internal fun resetState() {
        cooldown.clear()
        lastWinner = null
        lastFailure = null
        transport = ::post
    }

    internal fun isAuthOrQuotaFailure(reply: String): Boolean =
        Regex("(?i)(\\b40[13]\\b|\\b429\\b|forbidden|unauthorized|quota|rate.?limit|permission|مفتاح|حصة|صلاحية|الحد)").containsMatchIn(reply)

    private class Route(val id: String, val key: String, val ask: () -> Result<String>)

    private fun providerRoute(prefs: SharedPreferences, provider: String, images: ImageAttachment, question: String): Route {
        val key = prefs.getString("api_key_$provider", "").orEmpty()
        return Route(provider, key) {
            runCatching {
                // بلا forceDirect: قراءة الصور تسلك قناة الدردشة نفسها (الخادم الخارجي إن فُعّل)،
                // وإلا رفض المزود المحجوب جغرافياً الطلب المباشر بـ 403.
                val reply = LlmClient.ask(
                    message = question,
                    apiKey = key,
                    provider = provider,
                    history = emptyList(),
                    modelOverride = visionModel(prefs, provider),
                    accountId = prefs.getString("cf_account_id", "").orEmpty(),
                    image = images,
                    readTimeoutMs = ATTEMPT_TIMEOUT_MS
                )
                check(reply.isNotBlank() && !LlmClient.isErrorReply(reply)) {
                    reply.lineSequence().firstOrNull().orEmpty().take(80).ifBlank { "رد فارغ" }
                }
                reply.trim()
            }
        }
    }

    private fun httpRoute(id: String, url: String, key: String, model: String, images: ImageAttachment, question: String) =
        Route(id, key) {
            runCatching {
                val (code, body) = transport(url, key, chatPayload(model, images, question))
                check(code in 200..299) { "HTTP $code" }
                val text = JSONObject(body).optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content")?.trim().orEmpty()
                check(text.isNotBlank()) { "رد فارغ" }
                text
            }
        }

    internal fun chatPayload(model: String, images: ImageAttachment, question: String): String {
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", question))
        images.all().take(4).forEach { img ->
            content.put(
                JSONObject().put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:${img.mime};base64,${img.base64}"))
            )
        }
        return JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .toString()
    }

    private fun post(url: String, key: String, body: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = ATTEMPT_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "LionAI/1.0")
            if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer $key")
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun cooldownKey(route: Route) = "${route.id}:${route.key.hashCode()}"

    private fun attempt(route: Route, failures: ConcurrentLinkedQueue<String>): String? {
        val now = System.currentTimeMillis()
        cooldown[cooldownKey(route)]?.takeIf { it.first > now }?.let {
            failures.add("${route.id}: ${it.second} (مستبعد مؤقتاً)")
            return null
        }
        return route.ask().fold(
            onSuccess = {
                lastWinner = route.id
                it
            },
            onFailure = { e ->
                val reason = e.message?.take(80) ?: e.javaClass.simpleName
                failures.add("${route.id}: $reason")
                // حد المجاني بالدقيقة، فلا يُستبعد أطول منها.
                val wait = if (route.key.isBlank()) KEYLESS_COOLDOWN_MS else COOLDOWN_MS
                if (isAuthOrQuotaFailure(reason)) cooldown[cooldownKey(route)] = (now + wait) to reason
                null
            }
        )
    }

    /** أول نتيجة ناجحة من عدة مهام متوازية، أو null إن فشلت كلها. */
    private fun firstSuccess(futures: List<CompletableFuture<String?>>): String? {
        while (true) {
            futures.firstOrNull { it.isDone && !it.isCompletedExceptionally && it.get() != null }?.let { f ->
                futures.forEach { if (it !== f) it.cancel(true) }
                return f.get()
            }
            if (futures.all { it.isDone }) return null
            Thread.sleep(80)
        }
    }

    /**
     * يعيد نص الاستخراج/الوصف، أو null إن فشلت كل المحاولات (والأسباب في [lastFailure]).
     * أصحاب المفاتيح يُجرَّبون مثنى مثنى، ثم المجاني بلا مفتاح. [instruction] يستبدل التعليمة الافتراضية.
     * (حاجب: استدعِه خارج الخيط الرئيسي)
     */
    fun describe(
        prefs: SharedPreferences,
        images: ImageAttachment,
        userText: String,
        instruction: String? = null,
        preferred: String? = null,
        maxAttempts: Int = Int.MAX_VALUE
    ): String? {
        val base = instruction?.takeIf { it.isNotBlank() } ?: INSTRUCTION
        val question = if (userText.isBlank()) base else "$base\nسؤال المستخدم المرتبط بالصور (للتركيز فقط): $userText"
        lastFailure = null

        val keyed = candidates(prefs, preferred).map { providerRoute(prefs, it, images, question) }.toMutableList()
        val pollinationsKey = prefs.getString("api_key_$POLLINATIONS", "").orEmpty().trim()
        if (pollinationsKey.isNotBlank()) {
            val model = prefs.getString("model_vision_$POLLINATIONS", "").orEmpty().ifBlank { POLLINATIONS_MODEL }
            keyed.add(httpRoute(POLLINATIONS, POLLINATIONS_URL, pollinationsKey, model, images, question))
        }
        // المفضَّل الصريح أولاً، وإلا فآخر مزود نجح.
        val first = preferred?.takeIf { p -> keyed.any { it.id == p } } ?: lastWinner
        keyed.sortBy { if (it.id == first) 0 else 1 }

        val failures = ConcurrentLinkedQueue<String>()
        val deadline = System.currentTimeMillis() + KEYED_BUDGET_MS
        for (batch in keyed.take(maxAttempts).chunked(2)) {
            if (System.currentTimeMillis() > deadline) break
            val futures = batch.map { r -> CompletableFuture.supplyAsync<String?> { attempt(r, failures) } }
            firstSuccess(futures)?.let { return it }
        }
        for (model in OVH_FREE_MODELS) {
            val route = httpRoute("ovh-free/$model", OVH_URL, "", model, images, question)
            attempt(route, failures)?.let { return it }
        }
        lastFailure = failures.joinToString(" | ").ifBlank { null }
        return null
    }
}
