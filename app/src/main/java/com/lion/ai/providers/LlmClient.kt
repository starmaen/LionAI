package com.lion.ai.providers
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import com.lion.ai.agent.ActiveChat
import com.lion.ai.agent.CentralBrain
import com.lion.ai.agent.Channel
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.LionOne
import com.lion.ai.agent.LiveStream
import com.lion.ai.agent.NativeToolRoutes
import com.lion.ai.agent.Route
import com.lion.ai.agent.SmartRouter
import com.lion.ai.agent.TaskKind
import com.lion.ai.agent.ToolCall
import com.lion.ai.agent.callLionOne
import com.lion.ai.agent.callLionOneTools
import com.lion.ai.data.ImageAttachment
import com.lion.ai.web.WebChatRuntime
import com.lion.ai.web.WebGateway
import com.lion.ai.web.WebSessionTransport
import com.lion.ai.web.WebToolBridge

object LlmClient {
    /** عناوين وسيطة اختيارية (مثل وسيط Cloudflare Worker) تتجاوز العنوان الافتراضي لكل مزود. */
    @Volatile
    var endpointOverrides: Map<String, String> = emptyMap()

    /** تشخيص آخر الأخطاء/النجاح لكل مزود — يظهر في «أدوات المطور» لإثبات الحالة. */
    private val lastErrors = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val lastSuccess = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun recordSuccess(provider: String, model: String) {
        lastErrors.remove(provider)
        lastSuccess[provider] = "$model — " +
            java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date())
        ProviderHealth.recordAuto(provider, true)
    }

    fun diagnostics(): String = buildString {
        append("الخادم المحلي: ")
        append(if (LocalAIProxy.isRunning()) "يعمل — " + LocalAIProxy.getUrl() else "غير مفعّل ❌")
        if (lastSuccess.isNotEmpty()) {
            append("\n\n✅ نجح مؤخراً:\n")
            lastSuccess.entries.take(12).forEach { (provider, info) -> append("• ").append(provider).append(": ").append(info).append('\n') }
        }
        if (lastErrors.isNotEmpty()) {
            append("\n❌ أخطاء أخيرة:\n")
            lastErrors.entries.take(12).forEach { (provider, info) -> append("• ").append(provider).append(": ").append(info).append('\n') }
        }
        if (lastSuccess.isEmpty() && lastErrors.isEmpty()) append("\nلا محاولات مسجّلة بعد.")
    }

    /**
     * مهلة القراءة الخاصة بنداء واحد. تتيح للمنسّق فرض سقف زمني قصير على الردود السريعة
     * (المجاملات) من دون تغيير المهلة العامة لباقي النداءات.
     */
    private val threadReadTimeout = ThreadLocal<Int>()

    /** سقف زمني لمحاولة واحدة حسب نوع المهمة: البسيط سريع، والبرمجة تحتمل الانتظار. */
    internal fun attemptTimeoutMs(kind: TaskKind): Int = when (kind) {
        TaskKind.FAST -> 20_000
        // LION-FAST-FAILOVER: كانت 60 ثانية لكل محاولة غير مثبتة، فكان المزود المعلّق
        // يستهلك دقيقة قبل التبديل للبديل. 45 ثانية تكفي لأطول جواب عادي وتسرّع التبديل.
        TaskKind.GENERAL, TaskKind.WRITING -> 45_000
        TaskKind.FACTUAL -> 45_000
        TaskKind.REASONING -> 120_000
        TaskKind.VISION, TaskKind.IMAGE_EDIT -> 90_000
        TaskKind.CODE, TaskKind.DEV -> 180_000
        TaskKind.LONG_DOC -> 120_000
    }

    private inline fun <T> withReadTimeout(ms: Int, block: () -> T): T {
        val previous = threadReadTimeout.get()
        threadReadTimeout.set(ms)
        return try {
            block()
        } finally {
            if (previous == null) threadReadTimeout.remove() else threadReadTimeout.set(previous)
        }
    }

    internal fun currentReadTimeout(): Int = threadReadTimeout.get() ?: LLM_READ_TIMEOUT

    fun reloadOverrides(prefs: android.content.SharedPreferences) {
        WebChatRuntime.load(prefs)
        val base = PROVIDERS.associate { it.id to (prefs.getString("endpoint_" + it.id, "") ?: "").trim() }
        val imported = runCatching {
            ImportedProviders.endpoints(prefs)
        }.getOrDefault(emptyMap())
        endpointOverrides = base + imported
        WebGateway.load(prefs)
    }

    internal fun endpoint(provider: String, default: String): String {
        val custom = endpointOverrides[provider]?.trim().orEmpty()
        return if (custom.isNotEmpty() && isSafeEndpoint(custom)) custom else default
    }

    /** يسمح بـ HTTPS، أو HTTP للشبكات المحلية فقط (LiteLLM/Ollama على نفس الجهاز أو LAN). */
    internal fun isSafeEndpoint(url: String): Boolean {
        if (url.startsWith("https://")) return true
        if (!url.startsWith("http://")) return false
        val authority = url.removePrefix("http://").substringBefore('/')
        val host = authority.substringBefore(':').lowercase()
        if (host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2") return true
        if (host.startsWith("192.168.") || host.startsWith("10.")) return true
        if (host.startsWith("172.")) {
            val second = host.split('.').getOrNull(1)?.toIntOrNull() ?: return false
            return second in 16..31
        }
        return false
    }

    /**
     * يطبّع Base URL لخادم OpenAI-Compatible:
     * يقبل الرابط الكامل أو /v1 أو جذر الخادم، ويضيف /v1/chat/completions عند الحاجة.
     */
    internal fun normalizeCustomUrl(raw: String): String {
        var url = raw.trim().trimEnd('/')
        if (url.isBlank()) return ""
        // حروف زائدة قبل http (لصق/إكمال تلقائي من لوحة المفاتيح) تُحذف بدل أن تكسر البروتوكول.
        val schemeAt = Regex("(?i)https?://").find(url)?.range?.first ?: -1
        if (schemeAt > 0) url = url.substring(schemeAt)
        if (!url.contains("://")) {
            val host = url.substringBefore('/').substringBefore(':').lowercase()
            val second172 = host.split('.').getOrNull(1)?.toIntOrNull() ?: -1
            val private = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" ||
                host.startsWith("192.168.") || host.startsWith("10.") ||
                (host.startsWith("172.") && second172 in 16..31)
            url = (if (private) "http://" else "https://") + url
        }
        if (url.endsWith("/chat/completions")) return url
        if (url.endsWith("/models")) return url.removeSuffix("/models") + "/chat/completions"
        if (url.endsWith("/v1")) return "$url/chat/completions"
        return "$url/v1/chat/completions"
    }

    /**
     * يشرح سبب رفض Base URL المخصص، أو null إذا كان صالحًا.
     * أهم حالة: المستخدم يلصق رابط التوثيق (docs.litellm.ai) بدل خادمه.
     */
    internal fun customUrlProblem(raw: String): String? {
        val url = raw.trim()
        if (url.isBlank()) {
            return "أدخل Base URL لخادمك، مثل http://192.168.1.10:4000/v1 (LiteLLM) أو http://192.168.1.10:11434/v1 (Ollama)."
        }
        val lower = url.lowercase()
        val docsHosts = listOf(
            "docs.litellm.ai", "litellm.ai/docs", "github.com", "ollama.com/library",
            "openrouter.ai/docs", "platform.openai.com/docs", ".html", "/docs"
        )
        if (docsHosts.any { lower.contains(it) }) {
            return "هذا رابط توثيق وليس خادمًا. المزود المخصص يتصل بخادم OpenAI-Compatible تشغّله أنت (LiteLLM/Ollama) أو بوابة جاهزة. بدون خادم استخدم Gemini أو OpenRouter من قائمة المزودات أعلاه."
        }
        if (!isSafeEndpoint(normalizeCustomUrl(url))) {
            return "رابط غير مقبول: استخدم https:// للخوادم العامة، أو http:// لعنوان محلي (localhost / 192.168 / 10.x / 172.16-31)."
        }
        return null
    }

    private fun openCodeId(prefix: String): String =
        prefix + java.util.UUID.randomUUID().toString().replace("-", "").take(26)

    /** معرّف جلسة ثابت يرسله OpenCode لتوجيه الطلبات وتخزين الـ prompt cache. */
    internal val openCodeSession: String by lazy { openCodeId("ses_") }

    /** معرّف ثابت للعميل يرسله OpenCode مع كل طلب (x-opencode-request). */
    internal val openCodeRequest: String by lazy { openCodeId("usr_") }

    /** هل الموديل الحالي يقرأ الصور؟ (OpenRouter يعتمد على الموديل، وخطأ المزود يُعرض إن لم يدعمها) */
    fun supportsVision(provider: String, model: String): Boolean = when (provider) {
        "gemini", "openai", "claude", "deepseek", "openrouter", "apinex", "opencode", "opencode-go", "opencode-console", "opencode-local",
        "mistral", "cloudflare", "zai", "ollama", "together", "nvidia", "ovh", "custom" -> true
        "groq" -> (model.ifBlank { providerInfo("groq").defaultModel }).contains("llama-4")
        else -> false
    }

    fun planImageEdit(
        userText: String,
        apiKey: String,
        provider: String,
        model: String,
        accountId: String
    ): String? {
        if (WebChatRuntime.handles(provider)) return null
        val reply = ask(userText, apiKey, provider, emptyList(), model, accountId, null, LLM_IMAGE_EDIT_PROMPT)
        if (isErrorReply(reply)) return null
        return stripThinking(reply)
    }

    fun isErrorReply(reply: String): Boolean =
        reply.startsWith("⚠️") || reply.startsWith("🔑") || reply.startsWith("⏳") ||
            reply.startsWith("💳") || reply.startsWith("🆓") || reply.startsWith("⛔") ||
            reply.startsWith("لم يصل رد")

    private fun stripThinking(text: String): String =
        text.replace(Regex("(?s)<think>.*?</think>"), "").trim()

    fun generateTitle(
        userText: String,
        assistantText: String,
        apiKey: String,
        provider: String,
        model: String,
        accountId: String
    ): String? {
        if (WebChatRuntime.handles(provider)) return null
        val arabic = userText.any { it in '\u0600'..'\u06FF' }
        val langNote = if (arabic) "اكتب العنوان بالعربية.\n" else ""
        val prompt = "اكتب عنواناً لهذه المحادثة.\n" + langNote +
            "\nالمستخدم: ${userText.take(400)}\nالمساعد: ${assistantText.take(400)}"
        val reply = ask(prompt, apiKey, provider, emptyList(), model, accountId, null, LLM_TITLE_PROMPT)
        if (isErrorReply(reply)) return null
        val line = stripThinking(reply).lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        val clean = line.trim('"', '\'', '«', '»', '*', '#', '`', '.', '،', ':', ' ').take(40)
        return clean.ifBlank { null }
    }

    fun extractIntent(
        userText: String,
        apiKey: String,
        provider: String,
        model: String,
        accountId: String,
        nowMillis: Long
    ): String? {
        if (WebChatRuntime.handles(provider)) return null
        val now = SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(nowMillis)) +
            " (" + TimeZone.getDefault().id + ")"
        val reply = ask(userText, apiKey, provider, emptyList(), model, accountId, null, LLM_INTENT_PROMPT.replace("{NOW}", now))
        if (isErrorReply(reply)) return null
        return stripThinking(reply)
    }

    fun defaultModel(provider: String): String = providerInfo(provider).defaultModel

    /** ترويسات اختيارية تُخبر الخادم المحلي بوضع المحادثة الحالي. */
    private fun proxyHeaders(mode: ChatMode?, chatId: String): Map<String, String> = buildMap {
        mode?.let { put("X-Lion-Chat-Mode", it.id) }
        if (chatId.matches(Regex("[A-Za-z0-9_-]{1,100}"))) put("X-Lion-Chat-Id", chatId)
    }

    fun ask(
        message: String,
        apiKey: String,
        provider: String,
        history: List<ChatTurn>,
        modelOverride: String = "",
        accountId: String = "",
        image: ImageAttachment? = null,
        systemPrompt: String = LLM_SYSTEM_PROMPT,
        readTimeoutMs: Int = 0,
        chatModeHint: ChatMode? = null,
        forceDirect: Boolean = false,
        via: String = Channel.AUTO,
        chatId: String = ""
    ): String {
        // يربط معرّف المحادثة بالخيط الحالي ليبث المسار المتوافق مع OpenAI النص حياً إلى هذه المحادثة.
        LiveStream.bind(chatId)
        try {
            return askInner(
                message, apiKey, provider, history, modelOverride, accountId, image, systemPrompt,
                readTimeoutMs, chatModeHint, forceDirect, via, chatId
            )
        } finally {
            LiveStream.unbind()
        }
    }

    private fun askInner(
        message: String,
        apiKey: String,
        provider: String,
        history: List<ChatTurn>,
        modelOverride: String = "",
        accountId: String = "",
        image: ImageAttachment? = null,
        systemPrompt: String = LLM_SYSTEM_PROMPT,
        readTimeoutMs: Int = 0,
        chatModeHint: ChatMode? = null,
        forceDirect: Boolean = false,
        via: String = Channel.AUTO,
        chatId: String = ""
    ): String {
        if (com.lion.ai.web.MediaPages.isMediaPage(provider)) {
            val prefs = WebChatRuntime.prefs() ?: return "⚠️ افتح إعدادات جلسات الويب أولاً."
            val webFiles = image?.all()?.take(10)?.map { WebSessionTransport.WebFile(it.name, it.mime, it.base64) }.orEmpty()
            return com.lion.ai.web.MediaPages.run(prefs, provider, message, webFiles, chatId, readTimeoutMs)
        }
        if (WebChatRuntime.handles(provider)) {
            val prefs = WebChatRuntime.prefs() ?: return "⚠️ افتح إعدادات جلسات الويب أولاً."
            if (!WebChatRuntime.available(prefs, provider)) return "⚠️ فعّل جلسات الويب والموقع المطلوب من Lion Chat."
            // الصور تُرفق آلياً بصفحة الموقع (حقل ملف أو لصق في المحرر)، بدل رفضها أو تحويلها إلى نص فقط.
            val webFiles = if (image == null) emptyList() else image.all().take(10).map {
                WebSessionTransport.WebFile(it.name, it.mime, it.base64)
            }
            if (webFiles.sumOf { it.base64.length } > 6_000_000) {
                return "⚠️ حجم الصور أكبر من حد النقل الآلي للصفحة (نحو 4.5MB). صغّرها أو ارفعها يدوياً من «الجلسة»."
            }
            if (message.length > 60_000) return "⚠️ سياق المحادثة أكبر من حد النقل الآمن للصفحة (60000 حرف). اختصره أو ابدأ محادثة جديدة."
            // A named site is only that site. The hub may rank verified members.
            // Individual فحص and in-app Send to Arena/Claude/… must never fan out.
            val members = if (provider == WebChatRuntime.HUB) WebChatRuntime.members(prefs)
                else listOf(providerInfo(provider))
            val routes = members.map { Route(it.id, "web-session", Channel.WEB) }
            val ordered = if (provider == WebChatRuntime.HUB && prefs.getBoolean(WebChatRuntime.CENTRAL, true)) {
                CentralBrain.rankRoutes(prefs, SmartRouter.classify(message, false, 0, null), routes, chatModeHint ?: ChatMode.GENERAL)
            } else routes
            val deadline = System.currentTimeMillis() +
                (if (readTimeoutMs > 0) readTimeoutMs.toLong() else WebChatRuntime.timeoutMs(prefs, provider))
            val errors = mutableListOf<String>()
            for (route in ordered) {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtMost(WebChatRuntime.MAX_TIMEOUT_MS).toInt()
                if (remaining <= 0 || Thread.currentThread().isInterrupted) break
                val started = System.currentTimeMillis()
                // حدود المحادثة في الصفحة (وكيل ↔ دردشة عادية) وتشكيل رسالة الوكيل لكل موقع على حدة.
                if (chatModeHint == ChatMode.DIRECT) WebToolBridge.resetMode(route.provider)
                val shaped = WebToolBridge.plan(route.provider, systemPrompt, message)
                // معرّف المحادثة يأتي من الطلب نفسه؛ ActiveChat متغير عام يتغير عند تبديل علامة التبويب
                // فيوجّه الرد/إعادة التحميل/الانعكاس إلى محادثة خاطئة.
                // LION-CHAT-KEEP-2: إن فارغ الاثنان كان المفتاح `web_chat_url_{provider}_` بلا لاحقة
                // فتصبح خانة مشتركة تُطمسها كل محادثة وتفقد رابطها المحفوظ. «default» ثابتة
                // فنفس الجلسة تقرأ وتكتب الخانة نفسها دائماً بدل تصادم متغيّر.
                val chatKey = chatId.ifBlank { ActiveChat.id }.ifBlank { "default" }
                val (recapFull, recapDelta) = WebToolBridge.recaps(route.provider, chatKey, history)
                val result = WebSessionTransport.exchange(
                    route.provider, shaped.text, remaining, shaped.fresh, recapFull, recapDelta,
                    chatKey, if (route === ordered.first()) webFiles else emptyList()
                )
                if (result.success) WebToolBridge.markSeen(route.provider, chatKey, history.size)
                SmartRouter.record(route, result.success, System.currentTimeMillis() - started)
                prefs.edit().putBoolean("web_session_verified_${route.provider}", result.success).apply()
                if (result.success && result.text.isNotBlank() && !isErrorReply(result.text)) {
                    recordSuccess(provider, "web-session/${route.provider}")
                    return result.text
                }
                val failText = result.text.ifBlank { "لم يصل جواب من الصفحة" }.let {
                    if (isErrorReply(it)) it else "⚠️ $it"
                }
                lastErrors[route.provider] = failText.take(200)
                errors += "${providerInfo(route.provider).shortName}: $failText"
                // Uncertain delivery: never retry another site and never treat leftover page text as the chat reply.
                if (result.submitted) return failText
            }
            return "⚠️ لم يصل جواب من جلسات الويب.\n" + errors.joinToString("\n")
        }
        // المفاتيح الملصوقة تحمل غالباً مسافة أو سطراً جديداً يُفسد الطلب في كل المزودات
        val apiKey = apiKey.filterNot { it.isWhitespace() }
        // قناة التنفيذ: مباشر/خادم خارجي/خادم محلي. DIRECT يمنع الخادم، و GATEWAY
        // يفرضه دون رجوع داخلي (الرجوع يكون بمحاولة تالية من الخطة).
        val wantDirect = forceDirect || via == Channel.DIRECT
        val gatewayOnly = via == Channel.GATEWAY
        val viaGateway = !wantDirect && WebGateway.shouldRoute(provider)
        if (gatewayOnly && !viaGateway) {
            return "⚠️ قناة «الخادم الخارجي» غير متاحة الآن لهذا المزود: " +
                "تحتاج رابط خادم ومفتاح RELAY_TOKEN ومزوداً تدعمه البوابة."
        }
        if (provider == "cfai" && !viaGateway) {
            return "⚠️ Workers AI مجاني لكنه يعمل عبر خادم الويب فقط.\n" +
                "الإعدادات ← الخادم المحلي ← مزودات خادم الويب ← «خادم أولاً» مع الرابط و RELAY_TOKEN."
        }
        if (apiKey.isBlank() && !viaGateway && !providerInfo(provider).keyless && !provider.startsWith("imp_") && provider != DshLocal.ID) {
            return "⚠️ يرجى إدخال مفتاح API للمزود من الإعدادات (⚙️)"
        }
        if (provider == "cloudflare" && !viaGateway && accountId.isBlank()) {
            return "⚠️ أدخل Cloudflare Account ID من الإعدادات"
        }

        val model = modelOverride.trim().ifBlank { defaultModel(provider) }
        val turns = normalize(history)
        val cap = if (readTimeoutMs > 0) readTimeoutMs else currentReadTimeout()

        if (provider == LionOne.ID) {
            return withReadTimeout(cap) { callLionOne(message, apiKey, model, turns, image, systemPrompt) }
        }

        return withReadTimeout(cap) {
            // خيار الخادم الخارجي: لا يمنع الوضع المباشر ولا يلغيه.
            if (viaGateway) {
                val gwModel = WebGateway.gatewayModel(provider, model)
                var lastWhy = ""
                // كل خادم مفعّل بالترتيب (واحد أو الكل حسب اختيار المستخدم) حتى يرد أحدها.
                for (relay in WebGateway.relays()) {
                    val attempt = runCatching {
                        callOpenAiCompatible(
                            WebGateway.chatUrl(relay.url), relay.token, gwModel, turns, message,
                            extraHeaders = if (relay.token.isBlank()) emptyMap() else mapOf("X-Api-Key" to relay.token),
                            maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                        )
                    }
                    val reply = attempt.getOrNull()
                    if (reply != null && !isErrorReply(reply)) {
                        recordSuccess(provider, "$gwModel · ${relay.name}")
                        return@withReadTimeout reply
                    }
                    lastWhy = relay.name + ": " + (attempt.exceptionOrNull()?.message ?: reply ?: "لا رد من الخادم")
                }
                if (WebGateway.current().mode == WebGateway.MODE_ONLY || gatewayOnly) {
                    val why = lastWhy.ifBlank { "لا رد من الخادم" }
                    lastErrors[provider] = "gateway: " + why.take(200)
                    ProviderHealth.recordAuto(provider, false, lastErrors[provider].orEmpty())
                    return@withReadTimeout "⚠️ تعذّرت الخوادم ($provider): ${why.take(160)}\n" +
                        "فعّل «المباشر أولاً» أو بدّل الاختيار إلى «مباشر» من الإعدادات ← الاتصال."
                }
                // MODE_AUTO: نكمل تلقائياً إلى المزوّد المباشر بنفس مفتاحه.
            }
            try {
            when (provider) {
                "gemini" -> callGemini(message, apiKey, model, turns, image, systemPrompt)
                "opencode", "opencode-go", "opencode-console" -> callOpenCode(
                    provider, message, apiKey, model, turns, image, systemPrompt
                )
                "opencode-local" -> OpenCodeLocal.chat(message, model, turns, image, systemPrompt, chatId)
                DshLocal.ID -> DshLocal.chat(
                    message, apiKey, endpoint(DshLocal.ID, DshLocal.DEFAULT_URL), model, turns, chatId,
                    chatModeHint
                )
                "apinex" -> callOpenAiCompatible(
                    endpoint("apinex", "https://api.apinex.bond/v1/chat/completions"), apiKey, model, turns, message,
                    maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                )
                "groq" -> callOpenAiCompatible(
                    endpoint("groq", "https://api.groq.com/openai/v1/chat/completions"), apiKey, model, turns, message,
                    maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                )
                "openrouter" -> callOpenAiCompatible(
                    endpoint("openrouter", "https://openrouter.ai/api/v1/chat/completions"), apiKey, model, turns, message,
                    mapOf("HTTP-Referer" to "https://github.com/starmaen/LionAI", "X-Title" to "Lion AI"),
                    image = image, systemPrompt = systemPrompt
                )
                "deepseek" -> callOpenAiCompatible(
                    endpoint("deepseek", "https://api.deepseek.com/chat/completions"), apiKey, model, turns, message,
                    omitTemperature = true, maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                )
                "openai" -> callOpenAiCompatible(
                    endpoint("openai", "https://api.openai.com/v1/chat/completions"), apiKey, model, turns, message,
                    tokenParam = "max_completion_tokens", omitTemperature = true,
                    maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                )
                "cloudflare" -> callOpenAiCompatible(
                    "https://api.cloudflare.com/client/v4/accounts/$accountId/ai/v1/chat/completions",
                    apiKey, model, turns, message, image = image, systemPrompt = systemPrompt
                )
                "deepai" -> callDeepAi(message, apiKey, model, image)
                "cohere" -> callCohere(message, apiKey, model, turns, image, systemPrompt)
                "claude" -> callClaude(message, apiKey, model, turns, image, systemPrompt)
                "aihorde" -> callAiHorde(message, apiKey, model, turns, image, systemPrompt)
                "qwen" -> {
                    val primary = endpoint("qwen", providerInfo("qwen").endpoint)
                    try {
                        callOpenAiCompatible(
                            primary, apiKey, model, turns, message,
                            maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                        )
                    } catch (primaryError: Exception) {
                        // المفتاح الصيني والدولي يستخدمان نطاقين مختلفين؛ جرّب الآخر تلقائياً.
                        if (!primary.contains("dashscope")) throw primaryError
                        val fallback = if (primary.contains("dashscope-intl"))
                            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"
                        else "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions"
                        try {
                            callOpenAiCompatible(
                                fallback, apiKey, model, turns, message,
                                maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                            )
                        } catch (secondaryError: Exception) {
                            throw primaryError
                        }
                    }
                }
                "local_proxy" -> {
                    val baseUrl = LocalAIProxy.getUrl()
                    if (baseUrl.isBlank()) {
                        "⚠️ الخادم المحلي غير مفعّل بعد. أعد فتح التطبيق أو شغّل «خادم محلي» من الإعدادات."
                    } else {
                        callOpenAiCompatible(
                            baseUrl, apiKey, model, turns, message,
                            extraHeaders = proxyHeaders(chatModeHint, chatId),
                            maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                        )
                    }
                }
                "custom" -> {
                    val raw = endpointOverrides["custom"]?.trim().orEmpty()
                    val problem = customUrlProblem(raw)
                    if (problem != null) {
                        "⚠️ $problem"
                    } else {
                        callOpenAiCompatible(
                            normalizeCustomUrl(raw), apiKey, model, turns, message,
                            maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                        )
                    }
                }
                else -> {
                    val info = PROVIDERS.firstOrNull { it.id == provider }
                    val target = endpoint(provider, info?.endpoint ?: "")
                    if (info == null && target.isBlank()) {
                        "⚠️ مزود غير معروف: $provider"
                    } else if (target.isBlank()) {
                        "⚠️ مزود غير معروف: $provider"
                    } else {
                        callOpenAiCompatible(
                            normalizeCustomUrl(target), apiKey, model, turns, message,
                            maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = systemPrompt
                        )
                    }
                }
            }
        } catch (e: LlmException) {
            val raw = e.message.orEmpty()
            lastErrors[provider] = "HTTP ${e.status}: " + raw.take(200)
            ProviderHealth.recordAuto(provider, false, lastErrors[provider].orEmpty())
            if (provider.startsWith("opencode") &&
                (raw.contains("FreeUsageLimit", ignoreCase = true) ||
                    raw.contains("Free usage limit", ignoreCase = true) ||
                    raw.contains("free-tier", ignoreCase = true))
            ) {
                return "🆓 الموديل «$model» مجاني، والموديلات المجانية في OpenCode مخصّصة لتطبيق OpenCode الرسمي فقط (FreeUsageLimitError).\n" +
                    "اختر موديلاً مدفوعاً برصيد Zen من قائمة «تحديث»، أو استخدم مزود OpenCode Go إن كان لديك اشتراك."
            }
            when (e.status) {
                402 -> when {
                    provider.startsWith("opencode") ->
                        "💳 لا يوجد رصيد كافٍ في OpenCode لهذا الموديل المدفوع. أضف رصيداً في opencode.ai/console أو استخدم مزود OpenCode Go."
                    provider == "hf" ->
                        "💳 لا يوجد رصيد استدلال كافٍ في حساب Hugging Face. أضف رصيداً من huggingface.co/settings/billing أو استخدم مزوداً مجانياً مثل OpenRouter (موديلات :free) أو Groq."
                    else -> "⚠️ خطأ من المزود (402): ${e.message}"
                }
                401, 403 -> if (provider == "hf") {
                    "توكن Hugging Face غير مقبول (${e.status}).\n" +
                        "أنشئ توكن Fine-grained وفيه صلاحية «Make calls to Inference Providers»، وتأكد أن الحساب يملك رصيداً/حصة استدلال. " +
                        "راوتر HF لا يقدّم موديلات مجانية؛ للاستخدام المجاني جرّب OpenRouter (موديلات :free) أو Groq.\n${e.message}"
                } else {
                    "المفتاح غير صالح أو لا يملك صلاحية لهذا الموديل (${e.status}).\n${e.message}" +
                        regionHint(provider, e.message.orEmpty())
                }
                404 -> "⚠️ الموديل «$model» غير متاح لهذا المفتاح، أو أن المزود رفض الطلب. جرّب موديلاً آخر من الإعدادات." +
                    regionHint(provider, e.message.orEmpty())
                429 -> "⏳ تجاوزت حد الاستخدام المجاني مؤقتاً. انتظر قليلاً ثم أعد المحاولة.\n${e.message}"
                else -> "⚠️ خطأ من المزود (${e.status}): ${e.message}"
            }
        } catch (e: java.net.UnknownHostException) {
            lastErrors[provider] = "DNS: " + (e.message ?: "").take(200)
            ProviderHealth.recordAuto(provider, false, lastErrors[provider].orEmpty())
            "⚠️ تعذّر حل اسم النطاق (DNS) للخادم.\n" +
                "جرّب: إيقاف Private DNS أو ضبطه على 1.1.1.1، أو VPN، أو افتح الرابط في المتصفح للتأكد."
        } catch (e: Exception) {
            lastErrors[provider] = "اتصال: " + (e.message ?: e.javaClass.simpleName).take(200)
            ProviderHealth.recordAuto(provider, false, lastErrors[provider].orEmpty())
            "⚠️ تعذر الاتصال بالمزود: ${e.message ?: e.javaClass.simpleName}"
        }
        }
    }

    private fun regionHint(provider: String, message: String): String {
        if (provider == "groq") {
            return "\n\nGroq يحجب طلبات الدول الخاضعة للعقوبات (يرد 403 أو 404 حتى مع مفتاح صحيح). " +
                "جرّب تشغيل VPN بدولة أخرى، أو أدخل «عنوان وسيط» في الإعدادات، أو استخدم OpenCode / OpenRouter."
        }
        val blocked = message.contains("Access denied", ignoreCase = true) ||
            message.contains("network settings", ignoreCase = true) ||
            message.contains("not supported", ignoreCase = true) ||
            message.contains("1010")
        return if (blocked) {
            "\n\nيبدو أن المزود يرفض الاتصال من شبكتك أو منطقتك. جرّب VPN أو «عنوان وسيط» من الإعدادات."
        } else {
            ""
        }
    }

    /** رد نموذج مع استدعاءات أدوات أصلية (function calling). */
    data class ToolReply(val text: String, val calls: List<ToolCall>)

    /**
     * مسار الأدوات الأصلي للخادم المحلي المتوافق مع OpenAI.
     * إن لم يدعم الخادم tools API نعود تلقائياً لبروتوكول النص [[TOOL]] بدل الفشل.
     */
    suspend fun askWithTools(
        message: String,
        apiKey: String,
        provider: String,
        history: List<ChatTurn>,
        modelOverride: String = "",
        accountId: String = "",
        systemPrompt: String = LLM_SYSTEM_PROMPT,
        tools: JSONArray = JSONArray(),
        readTimeoutMs: Int = 0,
        chatModeHint: ChatMode? = null,
        via: String = Channel.AUTO,
        chatId: String = ""
    ): ToolReply {
        // lion-1 مزود مدمج: المحرّك المحلي يدعم tools أصلية، والمسارات الأخرى تُجرَّب بالترتيب.
        if (provider == LionOne.ID && tools.length() > 0) {
            val cap = if (readTimeoutMs > 0) readTimeoutMs else currentReadTimeout()
            return withReadTimeout(cap) {
                callLionOneTools(message, apiKey, modelOverride, history, systemPrompt, tools)
            }
        }
        // كل مزود API متوافق مع OpenAI (مجاني أو مدفوع) يجرّب الاستدعاء الأصلي أولاً؛ أي فشل = رجوع تلقائي للنص.
        if (tools.length() > 0 && via != Channel.WEB && via != Channel.GATEWAY) {
            val route = NativeToolRoutes.route(provider)
            val nativeModel = modelOverride.trim().ifBlank { defaultModel(provider) }
            val nativeKey = apiKey.filterNot { it.isWhitespace() }
            if (route != null && !NativeToolRoutes.isBroken(provider, nativeModel) &&
                (nativeKey.isNotBlank() || providerInfo(provider).keyless)
            ) {
                val nativeCap = if (readTimeoutMs > 0) readTimeoutMs else currentReadTimeout()
                val nativeTurns = normalize(history)
                val (tokenParam, omitTemp) = NativeToolRoutes.requestParams(provider)
                val attempt = try {
                    withReadTimeout(nativeCap) {
                        callOpenAiTools(
                            route.first, nativeKey, nativeModel, nativeTurns, message, systemPrompt, tools, route.second,
                            tokenParam, omitTemp
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (NativeToolRoutes.shouldMarkBroken(e)) NativeToolRoutes.markBroken(provider, nativeModel)
                    if (NativeToolRoutes.decide(e) == NativeToolRoutes.Fallback.SURFACE_ERROR) {
                        // لا نعيد الإرسال بالبروتوكول النصي: الخطأ (حد/مفتاح/مهلة/سياق) سيتكرر ويضاعف الانتظار والحصة.
                        val msg = (e.message ?: e.javaClass.simpleName).take(200)
                        lastErrors[provider] = "HTTP ${(e as? LlmException)?.status ?: "net"}: $msg"
                        ProviderHealth.recordAuto(provider, false, lastErrors[provider].orEmpty())
                        return ToolReply(NativeToolRoutes.errorReply(e, nativeModel), emptyList())
                    }
                    null
                }
                if (attempt != null && (attempt.calls.isNotEmpty() || attempt.text.isNotBlank())) return attempt
            }
        }
        if ((provider != "custom" && provider != "local_proxy") || tools.length() == 0) {
            return ToolReply(
                ask(
                    message, apiKey, provider, history, modelOverride, accountId, null,
                    systemPrompt, readTimeoutMs, chatModeHint, false, via, chatId
                ),
                emptyList()
            )
        }
        val key = apiKey.filterNot { it.isWhitespace() }
        val raw = if (provider == "local_proxy") LocalAIProxy.getUrl()
            else endpointOverrides["custom"]?.trim().orEmpty()
        val problem = customUrlProblem(raw)
        if (problem != null) return ToolReply("⚠️ $problem", emptyList())
        val model = modelOverride.trim().ifBlank { providerInfo(provider).defaultModel }
        val turns = normalize(history)
        val cap = if (readTimeoutMs > 0) readTimeoutMs else currentReadTimeout()
        return withReadTimeout(cap) {
            try {
                callOpenAiTools(
                    normalizeCustomUrl(raw), key, model, turns, message, systemPrompt, tools,
                    extraHeaders = if (provider == "local_proxy") proxyHeaders(chatModeHint, chatId) else emptyMap()
                )
            } catch (e: Exception) {
                ToolReply("⚠️ تعذر استدعاء أدوات الخادم: ${e.message ?: e.javaClass.simpleName}", emptyList())
            }
        }
    }

    private fun normalize(history: List<ChatTurn>): List<ChatTurn> {
        val result = mutableListOf<ChatTurn>()
        history.forEach { turn ->
            if (turn.content.isBlank()) return@forEach
            val role = if (turn.role == "assistant") "assistant" else "user"
            val last = result.lastOrNull()
            if (last != null && last.role == role) {
                result[result.lastIndex] = last.copy(content = last.content + "\n" + turn.content)
            } else {
                result.add(ChatTurn(role, turn.content))
            }
        }
        while (result.isNotEmpty() && result.first().role != "user") {
            result.removeAt(0)
        }
        return result
    }

    internal fun idsOf(array: JSONArray?, key: String): List<String> {
        val out = mutableListOf<String>()
        if (array != null) {
            for (i in 0 until array.length()) {
                val value = array.optJSONObject(i)?.optString(key, "").orEmpty()
                if (value.isNotBlank()) out.add(value)
            }
        }
        return out
    }

    internal fun requireKey(apiKey: String) {
        if (apiKey.isBlank()) throw LlmException(401, "أدخل مفتاح المزود أولاً ثم اضغط تحديث")
    }

    internal fun getJson(url: String, headers: Map<String, String>): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = LLM_CONNECT_TIMEOUT
            readTimeout = minOf(currentReadTimeout(), 30_000)
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", LLM_USER_AGENT)
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            if (status !in 200..299) throw LlmException(status, errorMessage(json, raw))
            return json ?: throw LlmException(status, "رد غير صالح من المزود")
        } finally {
            connection.disconnect()
        }
    }

    internal fun getJsonArray(url: String, headers: Map<String, String>): JSONArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = LLM_CONNECT_TIMEOUT
            readTimeout = minOf(currentReadTimeout(), 30_000)
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", LLM_USER_AGENT)
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONArray(raw) }.getOrNull()
            if (status !in 200..299) throw LlmException(status, errorMessage(null, raw))
            return json ?: throw LlmException(status, "رد غير صالح من المزود")
        } finally {
            connection.disconnect()
        }
    }

    private val apinexCalls = java.util.ArrayDeque<Long>()

    /** APInex المجاني محدود (حوالي 5 طلبات/دقيقة): نوزّع الطلبات بدل إغراقه فيرد 429. */
    internal fun throttleFor(url: String) {
        if (!url.contains("apinex.bond")) return
        val wait = synchronized(apinexCalls) {
            val now = System.currentTimeMillis()
            while (apinexCalls.isNotEmpty() && now - apinexCalls.first > 60_000) apinexCalls.removeFirst()
            val w = if (apinexCalls.size >= 5) (apinexCalls.first + 60_000 - now).coerceIn(0L, 20_000L) else 0L
            apinexCalls.addLast(now + w)
            w
        }
        if (wait > 0) Thread.sleep(wait)
    }

    private val TRANSIENT_STATUS = setOf(408, 502, 503, 504, 529)

    /** أعطال شبكة عابرة قبل أي رد من الخادم. المهلة البطيئة عند القراءة لا تُعاد حتى لا تتضاعف. */
    private fun isTransientNetwork(e: java.io.IOException): Boolean {
        if (Thread.currentThread().isInterrupted) return false
        return when (e) {
            is java.net.UnknownHostException -> true
            is java.net.SocketTimeoutException -> e.message.orEmpty().contains("connect", ignoreCase = true)
            is java.net.SocketException -> true
            is javax.net.ssl.SSLException -> true
            is java.io.EOFException -> true
            else -> false
        }
    }

    internal fun postJson(
        url: String,
        headers: Map<String, String>,
        body: JSONObject
    ): JSONObject {
        throttleFor(url)
        var attempt = 0
        var netRetries = 0
        while (true) {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = LLM_CONNECT_TIMEOUT
                readTimeout = currentReadTimeout()
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", LLM_USER_AGENT)
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
            }
            try {
                connection.outputStream.use { output ->
                    output.write(body.toString().toByteArray(Charsets.UTF_8))
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()

                if (status == 429 && attempt < 2) {
                    val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.times(1000)
                    attempt++
                    Thread.sleep((retryAfter ?: (4_000L * attempt)).coerceIn(1_000L, 20_000L))
                    continue
                }
                if (status in TRANSIENT_STATUS && netRetries < 2) {
                    netRetries++
                    Thread.sleep(1_500L * netRetries)
                    continue
                }
                if (status !in 200..299) {
                    throw LlmException(status, errorMessage(json, raw))
                }
                return json ?: throw LlmException(status, "رد غير صالح من المزود")
            } catch (e: java.io.IOException) {
                if (netRetries < 2 && isTransientNetwork(e)) {
                    netRetries++
                    Thread.sleep(1_500L * netRetries)
                    continue
                }
                throw e
            } finally {
                connection.disconnect()
            }
        }
    }

    internal fun errorMessage(json: JSONObject?, raw: String): String {
        if (json != null) {
            json.optJSONObject("error")
                ?.optString("message", "")
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?.let { return it }

            json.optString("message", "")
                .takeIf { it.isNotBlank() && it != "null" }
                ?.let { return it }

            json.optJSONArray("errors")
                ?.optJSONObject(0)
                ?.optString("message", "")
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?.let { return it }

            json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("error")
                ?.optString("message", "")
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?.let { return it }
        }
        return raw.take(300).ifBlank { "خطأ غير معروف" }
    }
}
