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

/**
 * جسر «صورة ← نص» للدردشات والمزودات التي لا تقرأ الصور (صفحات الويب والموديلات بلا رؤية).
 *
 * نحوّل الصور إلى نص بموديل رؤية من مزودات API المتاحة لدى المستخدم (استخراج حرفي للنص الظاهر
 * + وصف دقيق للصور العادية)، ثم يُلحق النص بالرسالة أو يُعاد كنتيجة أداة `image_read`.
 * عدة صور تُرسل معاً في طلب رؤية واحد. عند فشل مزود (حصة/خطأ) ننتقل تلقائياً إلى التالي.
 */
object ImageToText {
    /** ترتيب التفضيل: الأقوى في العربية/OCR أولاً. */
    private val ORDER = listOf(
        "gemini", "openai", "claude", "mistral", "openrouter", "groq", "together",
        "nvidia", "cloudflare", "zai", "ollama", "deepseek", "ovh", "custom"
    )

    private const val INSTRUCTION =
        "حلّل الصور المرفقة بدقة لتُستخدم نتيجتك بديلاً عن رؤيتها. لكل صورة بالترتيب: " +
            "1) إن كانت لقطة شاشة أو صورة تحوي نصاً فانسخ النص الظاهر حرفياً وبنفس لغته وترتيبه (OCR) دون تلخيص. " +
            "2) ثم صف ما فيها بإيجاز دقيق (عناصر الواجهة، الأخطاء، الأرقام، الأشخاص والأشياء والألوان). " +
            "لا تخمّن ما لا يُرى، واذكر بوضوح ما هو غير مقروء."

    /** كل المزودات الجاهزة (لها مفتاح وموديلها يقرأ الصور) بترتيب التفضيل، والمفضَّل أولاً إن كان صالحاً. */
    fun candidates(prefs: SharedPreferences, preferred: String? = null): List<String> {
        val ready = ORDER.filter { p ->
            val key = prefs.getString("api_key_$p", "").orEmpty()
            val model = prefs.getString("model_$p", "").orEmpty()
            com.lion.ai.agent.AutoProviderPool.allows(prefs, p) && key.isNotBlank() && LlmClient.supportsVision(p, model)
        }
        return if (preferred != null && preferred in ready) listOf(preferred) + ready.filter { it != preferred } else ready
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
        lastFailure?.substringAfter(": ")?.takeIf { it.isNotBlank() }?.let { append("\n[سبب فشل الرؤية السحابية: $it]") }
        append("\n[نهاية تحليل الصور]")
    }

    /** مزود فشل بسبب مفتاح/صلاحية/حصة (401/403/429…) يُستبعد مؤقتاً فلا نضيّع دقائق في إعادة المحاولة معه. */
    private val cooldownUntil = ConcurrentHashMap<String, Long>()
    private const val COOLDOWN_MS = 10 * 60_000L
    private const val ATTEMPT_TIMEOUT_MS = 45_000

    /** آخر سبب فشل (للتشخيص في رسالة المستخدم): مثل «gemini: 403». */
    @Volatile var lastFailure: String? = null

    internal fun isAuthOrQuotaFailure(reply: String): Boolean =
        Regex("(?i)(\\b40[13]\\b|\\b429\\b|forbidden|unauthorized|quota|rate.?limit|permission|مفتاح|حصة|صلاحية|الحد)").containsMatchIn(reply)

    private fun askOnce(prefs: SharedPreferences, provider: String, images: ImageAttachment, question: String): String? {
        val key = prefs.getString("api_key_$provider", "").orEmpty()
        val model = RoutePolicy.modelFor(prefs, provider)
        val reply = runCatching {
            LlmClient.ask(
                message = question,
                apiKey = key,
                provider = provider,
                history = emptyList(),
                modelOverride = model,
                accountId = prefs.getString("cf_account_id", "").orEmpty(),
                image = images,
                readTimeoutMs = ATTEMPT_TIMEOUT_MS,
                forceDirect = true
            )
        }.getOrElse { e ->
            lastFailure = "$provider: ${e.javaClass.simpleName}"
            return null
        }
        if (LlmClient.isErrorReply(reply) || reply.isBlank()) {
            lastFailure = "$provider: " + reply.lineSequence().firstOrNull().orEmpty().take(60)
            if (isAuthOrQuotaFailure(reply)) cooldownUntil[provider] = System.currentTimeMillis() + COOLDOWN_MS
            return null
        }
        cooldownUntil.remove(provider)
        return reply.trim()
    }

    /** احتياط بلا مفتاح: خدمة رؤية مجانية. يُجرَّب أخيراً فقط؛ أي فشل يعني null بلا أثر. */
    internal fun keylessPayload(images: ImageAttachment, question: String): String {
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", question))
        images.all().take(4).forEach { img ->
            content.put(
                JSONObject().put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:${img.mime};base64,${img.base64}"))
            )
        }
        return JSONObject()
            .put("model", "openai")
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .toString()
    }

    private fun askKeyless(images: ImageAttachment, question: String): String? = runCatching {
        val conn = (URL("https://text.pollinations.ai/openai").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 40_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "LionAI/1.0")
        }
        try {
            conn.outputStream.use { it.write(keylessPayload(images, question).toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content")?.trim()?.takeIf { it.isNotBlank() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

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
     * يعيد نص الاستخراج/الوصف، أو null إن فشلت كل المحاولات.
     * السلسلة: أول مزودين جاهزين بالتوازي (الأسرع نجاحاً يفوز) ← بقية المزودين ← خدمة مجانية بلا مفتاح.
     * المزود الذي فشل بـ401/403/429 يُستبعد 10 دقائق. [instruction] يستبدل التعليمة الافتراضية.
     * (حاجب: استدعِه خارج الخيط الرئيسي)
     */
    fun describe(
        prefs: SharedPreferences,
        images: ImageAttachment,
        userText: String,
        instruction: String? = null,
        preferred: String? = null,
        maxAttempts: Int = 3
    ): String? {
        val base = instruction?.takeIf { it.isNotBlank() } ?: INSTRUCTION
        val question = if (userText.isBlank()) base else "$base\nسؤال المستخدم المرتبط بالصور (للتركيز فقط): $userText"
        lastFailure = null
        val now = System.currentTimeMillis()
        val ready = candidates(prefs, preferred).filter { (cooldownUntil[it] ?: 0L) <= now }.take(maxAttempts)
        val first = ready.take(2)
        if (first.isNotEmpty()) {
            val futures = first.map { p -> CompletableFuture.supplyAsync<String?> { askOnce(prefs, p, images, question) } }
            firstSuccess(futures)?.let { return it }
        }
        for (provider in ready.drop(2)) {
            askOnce(prefs, provider, images, question)?.let { return it }
        }
        return askKeyless(images, question)
    }
}
