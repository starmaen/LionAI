package com.lion.ai.providers

import com.lion.ai.agent.ChatMode
import com.lion.ai.data.ContextHolder
import com.lion.ai.data.LinuxEnv
import com.lion.ai.data.SecurePrefs
import com.lion.ai.tools.FileTools
import com.lion.ai.web.WebGateway
import com.lion.ai.web.WebSessionService
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * DeepSeek Harness (dsh) داخل بيئة Alpine المدمجة: وكيل كامل بحلقته وأدواته، يعمل على مساحة عمل التطبيق.
 * كل رسالة = `dsh headless --json`، وتُستأنف جلسة المحادثة نفسها بـ --session-id.
 */
object DshLocal {
    const val ID = "dsh-local"
    const val DEFAULT_URL = "https://api.deepseek.com/v1"
    private const val VERSION = "0.2.2-rc.5"
    private const val IDLE_MS = 10L * 60 * 1000
    private const val TOTAL_MS = 45L * 60 * 1000
    private val sessions = ConcurrentHashMap<String, String>()

    /** مستمع لكل محادثة يعرض خطوات الوكيل أثناء العمل. */
    val listeners = ConcurrentHashMap<String, (String) -> Unit>()

    /** سطر مفهوم من حدث `--json`، أو null لما لا يهم المستخدم. */
    internal fun describe(line: String): String? {
        val json = runCatching { JSONObject(line.trim()) }.getOrNull() ?: return null
        return when (json.optString("type")) {
            "tool_call" -> {
                val input = json.optJSONObject("input")
                val target = listOf("command", "file_path", "path", "pattern", "query", "url")
                    .firstNotNullOfOrNull { key -> input?.optString(key)?.takeIf { it.isNotBlank() } }.orEmpty()
                "🔧 ${json.optString("tool")} ${target.replace('\n', ' ').take(70)}".trim()
            }
            "tool_result" -> if (json.optString("status") == "completed") null else "⚠️ تعذرت الخطوة"
            "text" -> json.optString("text").lineSequence().firstOrNull { it.isNotBlank() }?.let { "💬 " + it.take(90) }
            else -> null
        }
    }

    private var webProcess: Process? = null

    /** رابط الواجهة كما يطبعه `dsh web` (مع رمز الجلسة)، من أي مضيف محلي. */
    internal fun webLink(line: String): String? =
        Regex("https?://(?:127\\.0\\.0\\.1|localhost|\\[::1\\])(?::\\d+)?(?:/\\S*)?").find(line)?.value

    /** يشغّل `dsh web` داخل البيئة ويعيد رابطه المحلي مع رمز الجلسة، أو رسالة خطأ تبدأ بـ ⚠️. */
    @Synchronized
    fun startWeb(apiKey: String, url: String, model: String): String {
        val context = ContextHolder.require()
        stopWeb()
        install()?.let { return it }
        // الواجهة تفتح حتى لو فشل الفحص؛ خطأ الخادم يظهر داخلها.
        val (passing, failures) = select(apiKey, url, model)
        val backend = passing ?: candidates(apiKey, url, model).firstOrNull()
            ?: return "⚠️ لا خادم نماذج:\n$failures"
        // منفذ 0 يجعل النظام يختار منفذاً حراً، فلا يتعارض مع خادم قديم أو عملية لم تُغلق بعد.
        val script = prepare(backend, "workspace-write") + "exec dsh web --no-open --host 127.0.0.1 --port 0"
        val process = LinuxEnv.start(context, script, FileTools.root(context))
        webProcess = process
        WebSessionService.hold(context)
        val found = java.util.concurrent.ArrayBlockingQueue<String>(1)
        val tail = StringBuffer()
        thread(name = "dsh-web", isDaemon = true) {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    webLink(line)?.let { found.offer(it) }
                    if (tail.length < 2000) tail.appendLine(line)
                }
            }
        }
        val until = System.currentTimeMillis() + 180_000L
        var link: String? = null
        while (System.currentTimeMillis() < until) {
            link = found.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (link != null || !process.isAlive) break
        }
        if (link != null) return link
        runCatching { process.destroyForcibly() }
        webProcess = null
        runCatching { WebSessionService.release(context) }
        return "⚠️ لم تبدأ الواجهة:\n" + tail.toString().replace(backend.key, "***").takeLast(1200)
    }

    @Synchronized
    fun stopWeb() {
        val process = webProcess ?: return
        webProcess = null
        runCatching { process.destroyForcibly() }
        runCatching { WebSessionService.release(ContextHolder.require()) }
    }

    private fun prepare(backend: Backend, permission: String): String =
        "export DSH_HOME=\"\$HOME/.dsh-lion\" DSH_TELEMETRY_MODE=DISABLED " +
            "PATH=/workspace/tools/node/bin:\$PATH " +
            "LION_DSH_KEY=${quote(backend.key)} DSH_PERMISSION_MODE=$permission; " +
            "mkdir -p \"\$DSH_HOME\" && printf %s ${quote(config(backend.base, backend.model))} > \"\$DSH_HOME/cordis.patch.yml\" && "

    data class Outcome(val sessionId: String, val text: String, val reason: String)

    private const val GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai"

    /** بادئة المفتاح تدل على صاحبه حين يوضع في حقل Harness والعنوان افتراضي. */
    internal fun ownerOf(apiKey: String): Pair<String, String>? = when {
        apiKey.startsWith("gsk_") -> "groq" to "https://api.groq.com/openai/v1"
        apiKey.startsWith("sk-or-") -> "openrouter" to "https://openrouter.ai/api/v1"
        apiKey.startsWith("xai-") -> "xai" to "https://api.x.ai/v1"
        apiKey.startsWith("csk-") -> "cerebras" to "https://api.cerebras.ai/v1"
        else -> null
    }

    /** مفتاح Gemini مع العنوان الافتراضي يُوجَّه إلى Gemini تلقائياً. */
    internal fun baseFor(apiKey: String, url: String): String {
        val clean = url.trim().trimEnd('/').removeSuffix("/chat/completions")
        val gemini = apiKey.startsWith("AIza") || apiKey.startsWith("AQ.")
        return if (gemini && (clean.isBlank() || clean == DEFAULT_URL)) GEMINI_URL else clean.ifBlank { DEFAULT_URL }
    }

    /** اسم DeepSeek الافتراضي لا يصلح لخادم آخر. */
    internal fun modelFor(base: String, model: String): String = when {
        base == GEMINI_URL && !model.startsWith("gemini") -> "gemini-3.5-flash"
        "api.groq.com" in base && model.startsWith("deepseek-") -> "openai/gpt-oss-120b"
        "openrouter.ai" in base && model == "deepseek-flash" -> providerInfo("openrouter").defaultModel
        else -> model
    }

    /** التعديل والتنفيذ يحتاجان كلمة إذن صريحة؛ غيرها قراءة فقط. */
    internal fun canWrite(message: String): Boolean {
        val words = message.split(Regex("[^\\p{L}\\p{M}]+"))
        val negated = Regex("(لا|بدون|دون)\\s+(ت?نف[ّ]?ذ|تعدل|تعديل|تنفيذ)").containsMatchIn(message)
        return !negated && (words.any { it == "نفذ" || it == "نفّذ" } || message.contains("أكمل التنفيذ"))
    }

    internal fun config(baseUrl: String, model: String): String {
        val url = JSONObject.quote(baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions"))
        val m = JSONObject.quote(model)
        return """
            |- id: llm-pi-ai
            |  config:
            |    providers:
            |      lion:
            |        displayName: Lion
            |        apiKeyEnv: LION_DSH_KEY
            |        api: openai-completions
            |        baseURL: $url
            |        compat:
            |          supportsDeveloperRole: false
            |          maxTokensField: max_tokens
            |        models:
            |          - id: $m
            |            name: $m
            |            contextWindow: 64000
            |            maxTokens: 8192
            |- id: agent-default-model
            |  config:
            |    provider: lion
            |    model: $m
            |""".trimMargin()
    }

    internal fun parse(lines: List<String>): Outcome? = lines.asReversed().firstNotNullOfOrNull { line ->
        val json = runCatching { JSONObject(line.trim()) }.getOrNull()
        if (json?.optString("type") != "final") null else Outcome(
            json.optString("sessionId"), json.optString("text"),
            json.optJSONObject("reason")?.optString("kind").orEmpty()
        )
    }

    private const val MAX_RATE_RETRIES = 8

    /** الخادم رفض الطلب لأنه أكبر من حد الحصة (مثل حد Groq المجاني 7000 رمز في الدقيقة). */
    internal fun requestTooLarge(output: String): Boolean =
        "Request too large" in output || "CONTEXT_WINDOW_EXCEEDED" in output

    /** ثواني الانتظار عند حد المعدل، أو null إن لم يكن حداً مؤقتاً (طلب أكبر من الحد لا ينفع انتظاره). */
    internal fun retryAfter(output: String): Long? {
        if ("RATE_LIMIT" !in output && "rate_limit" !in output) return null
        val limit = Regex("Limit (\\d+)").find(output)?.groupValues?.get(1)?.toLongOrNull()
        val requested = Regex("Requested (\\d+)").find(output)?.groupValues?.get(1)?.toLongOrNull()
        if (limit != null && requested != null && requested > limit) return null
        val seconds = Regex("try again in (?:(\\d+)m)?([\\d.]+)s").find(output)?.let {
            (it.groupValues[1].toLongOrNull() ?: 0) * 60 + (it.groupValues[2].toDoubleOrNull() ?: 0.0).toLong()
        } ?: 60
        return (seconds + 3).takeIf { it <= 180 }
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    data class Backend(val name: String, val base: String, val key: String, val model: String)

    /** مزودات البوابة التي تقبل طلب Harness الكبير (Kilo مجاني وبلا مفتاح، فيعمل حين تنفد حصة غيره). */
    internal val GATEWAY_PROVIDERS = listOf("kilo", "gemini", "unorouter", "groq", "openrouter", "mistral")

    /** رد الفشل من مزود (يبدأ بـ ⚠️) يعني تجربة المزود التالي بدل إيقاف الطلب. */
    internal fun backendFailed(reply: String): Boolean = reply.trimStart().startsWith("⚠️")

    private val OPENAI_BASES = linkedMapOf(
        "openrouter" to "https://openrouter.ai/api/v1",
        "groq" to "https://api.groq.com/openai/v1",
        "mistral" to "https://api.mistral.ai/v1",
        "cerebras" to "https://api.cerebras.ai/v1",
        "deepseek" to DEFAULT_URL,
        "openai" to "https://api.openai.com/v1",
        "custom" to ""
    )

    /** إعداد هارينس الصريح أولاً، ثم مفاتيح المزودين المحفوظة في التطبيق. */
    private fun candidates(apiKey: String, url: String, model: String): List<Backend> {
        // المفاتيح محفوظة في التخزين المشفّر لا في ملف التفضيلات العادي.
        val prefs = SecurePrefs.get(ContextHolder.require())
        fun saved(name: String) = prefs.getString(name, "").orEmpty().trim()
        val list = ArrayList<Backend>()
        if (apiKey.isNotBlank()) {
            val owner = ownerOf(apiKey)?.takeIf { url.isBlank() || url.trim().trimEnd('/') == DEFAULT_URL }
            if (owner == null) {
                val base = baseFor(apiKey, url)
                list.add(Backend("إعداد Harness", base, apiKey, modelFor(base, model)))
            } else {
                val name = model.takeUnless { it.isBlank() || it.startsWith("deepseek") }
                    ?: saved("model_${owner.first}").ifBlank {
                        if (owner.first == "xai") "grok-4" else providerInfo(owner.first).defaultModel
                    }
                list.add(Backend(owner.first, owner.second, apiKey, name))
            }
        }
        // المنصات التي أضافها المستخدم ثم كل مزود متوافق مع OpenAI له مفتاح محفوظ.
        PROVIDERS.filter { it.id != ID && it.id != "opencode-local" && it.id !in OPENAI_BASES && it.endpoint.isNotBlank() }
            .sortedByDescending { it.id.startsWith(UserPlatforms.PREFIX) }
            .forEach { info ->
                val key = saved("api_key_${info.id}").ifBlank { if (info.keyless && info.id.startsWith(UserPlatforms.PREFIX)) "none" else "" }
                if (key.isBlank()) return@forEach
                val base = openAiBase(LlmClient.endpoint(info.id, info.endpoint))
                var name = saved("model_${info.id}").ifBlank { info.defaultModel }
                if (name == "default") {
                    name = runCatching { UserPlatforms.fetchModels(base, key).firstOrNull() }.getOrNull() ?: name
                }
                if (base.startsWith("http") && name.isNotBlank()) list.add(Backend(info.label, base, key, name))
            }
        OPENAI_BASES.forEach { (id, default) ->
            val key = saved("api_key_$id")
            val raw = LlmClient.endpoint(id, default)
            val base = if (id == "custom" && raw.isNotBlank()) openAiBase(raw) else raw.trim().trimEnd('/').removeSuffix("/chat/completions")
            val name = saved("model_$id").ifBlank { providerInfo(id).defaultModel }
            if (key.isNotBlank() && base.startsWith("http") && name.isNotBlank()) list.add(Backend(id, base, key, name))
        }
        // مفتاح Gemini المحفوظ في التطبيق يُستعمل مباشرة أيضاً (لا عبر البوابة فقط).
        val gemKey = saved("api_key_gemini")
        if (gemKey.isNotBlank()) {
            val gemModel = saved("model_gemini").ifBlank { providerInfo("gemini").defaultModel }
            list.add(Backend("gemini", GEMINI_URL, gemKey, modelFor(GEMINI_URL, gemModel)))
        }
        // خادم Lion الخارجي يتجاوز حجب الشبكة، بمفاتيحه هو.
        val token = saved(WebGateway.KEY_TOKEN).filterNot { it.isWhitespace() }
        if (token.isNotBlank()) {
            val gate = WebGateway.normalizeBase(saved(WebGateway.KEY_URL).ifBlank { WebGateway.DEFAULT_URL })
                .removeSuffix("/chat/completions")
            GATEWAY_PROVIDERS.forEach { id ->
                list.add(Backend("الخادم الخارجي/$id", gate, token, WebGateway.gatewayModel(id, providerInfo(id).defaultModel)))
            }
        }
        return list
    }

    /** يقبل الرابط كما يُلصق (بلا /v1 أو مع /chat/completions) ويعيد الأساس الصحيح. */
    private fun openAiBase(url: String): String =
        LlmClient.normalizeCustomUrl(UserPlatforms.sanitizeBaseUrl(url)).trimEnd('/').removeSuffix("/chat/completions")

    /** جولة انقطعت لسبب لا يعني الفشل: نكملها تلقائياً. */
    internal fun continuable(reason: String): Boolean = reason == "max-tokens" || reason == "interrupted"

    private const val MAX_AUTO_CONTINUE = 6

    internal fun explain(code: Int, body: String): String {
        val text = body.trim()
        return if (text.startsWith("<")) "HTTP $code صفحة حجب من الخادم أو الشبكة (الرفض قبل فحص المفتاح غالباً)"
        else "HTTP $code " + text.replace(Regex("\\s+"), " ").take(160)
    }

    /** طلب صغير مع تعريف أداة: الوكيل لا يعمل دون خادم يقبل الأدوات. */
    private fun probe(backend: Backend): String? = runCatching {
        val tool = JSONObject(
            """{"type":"function","function":{"name":"noop","description":"noop","parameters":{"type":"object","properties":{}}}}"""
        )
        val messages = org.json.JSONArray()
        // Harness يرسل تعليماته وأدواته (نحو 10 آلاف رمز). Groq المجاني يرفض ذلك (حد 7000)،
        // فنرسل في الفحص حمولة بحجم مشابه حتى لا يعطي «أخضر» ثم يفشل أول طلب حقيقي.
        if ("api.groq.com" in backend.base) {
            messages.put(JSONObject().put("role", "system").put("content", PROBE_PAD))
        }
        messages.put(JSONObject().put("role", "user").put("content", "ok"))
        val body = JSONObject()
            .put("model", backend.model)
            .put("messages", messages)
            .put("tools", org.json.JSONArray().put(tool))
            .put("stream", true)
        val connection = java.net.URL(backend.base + "/chat/completions").openConnection() as java.net.HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 40_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer " + backend.key)
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            if (code in 200..299) {
                if (connection.contentType.orEmpty().contains("event-stream")) null
                else "الخادم لا يدعم البث الذي يحتاجه الوكيل"
            }
            else explain(code, connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty())
                .replace(backend.key, "***")
        } finally {
            connection.disconnect()
        }
    }.getOrElse { "تعذر الاتصال: ${it.message}" }

    private const val NO_KEYS = "• لا يوجد أي مفتاح محفوظ. أضف منصة متوافقة مع OpenAI أو مفتاح أحد المزودين.\n"

    private fun failure(backend: Backend, reason: String) =
        "• ${backend.name} @ ${backend.base.substringAfter("://").substringBefore('/')} (${backend.model}): $reason\n"

    /** أول خادم يقبل الطلب فعلاً؛ الفحص يتوقف عنده فلا ننتظر كل الخوادم. */
    private fun select(apiKey: String, url: String, model: String): Pair<Backend?, String> {
        val failures = StringBuilder()
        for (backend in candidates(apiKey, url, model)) {
            val error = probe(backend) ?: return backend to failures.toString()
            failures.append(failure(backend, error))
        }
        return null to failures.toString().ifBlank { NO_KEYS }
    }

    /** نص إنجليزي متنوع لقياس حد الرموز في Groq (نحو 10000 رمز). */
    private val PROBE_PAD: String = (
        "The harness sends a long system prompt and many tool definitions with every request. " +
            "Each tool has a name, a description, and a JSON schema with typed fields, required keys, " +
            "and notes about when the tool should be used and when it should not be used. " +
            "Because the whole package travels on every turn, a provider with a small token budget " +
            "rejects the request before the model can answer. This padding text only measures that budget. "
        ).repeat(140)

    /** لزر الاختبار: لا يثبّت شيئاً، يقرر فقط ما هو موجود وما يعمل. */
    fun status(apiKey: String, url: String, model: String): String {
        val context = ContextHolder.require()
        val installed = if (!LinuxEnv.ready(context)) "❌ بيئة Linux غير مثبتة" else {
            val result = LinuxEnv.run(context, "export PATH=/workspace/tools/node/bin:\$PATH && dsh --version", 90)
            if (result.ok) "✅ Harness مثبت: " + result.output.trim().takeLast(60)
            else "❌ Harness غير مثبت بعد (يُثبَّت مع أول رسالة): " + result.output.trim().takeLast(200)
        }
        val (backend, failures) = select(apiKey, url, model)
        val link = if (backend != null) "✅ سيعمل عبر ${backend.name} — ${backend.model}" else "❌ لا يوجد خادم يقبل الطلب"
        return "$installed\n$link" + if (failures.isNotBlank()) "\n$failures" else ""
    }

    /**
     * koffi 3.1.1 (اعتمادية dsh-subprocess-local) يحمّل ثنائي glibc على Alpine/musl فينهار
     * bash tool بـ std::system_error. نستبدله بـ 3.6.0 الذي يقرأ libc من الملف التنفيذي
     * ويختار ثنائي musl، مع حزمة @koromix/koffi-linux-arm64 التي تحمل الثنائيات.
     */
    internal val KOFFI_FIX: String = """
        set -e
        ROOT=/workspace/tools/node/lib/node_modules/@deepseek-ai/dsh
        [ -d "§ROOT" ] || exit 0
        case "§(uname -m)" in
          aarch64|arm64) KP=koffi-linux-arm64 ;;
          x86_64) KP=koffi-linux-x64 ;;
          *) exit 0 ;;
        esac
        NEED=0
        for pkg in §(find "§ROOT" -type d -path '*/node_modules/koffi' 2>/dev/null); do
          [ -f "§pkg/package.json" ] || continue
          V=§(node -e "try{console.log(require('§pkg/package.json').version)}catch(e){}" 2>/dev/null)
          case "§V" in 3.[3-9].*|[4-9].*|[1-9][0-9].*) continue ;; esac
          NEED=1
        done
        [ "§NEED" = 0 ] && exit 0
        IDX=/workspace/tools/koffi-fix
        rm -rf "§IDX" && mkdir -p "§IDX"
        curl -fsSL --retry 4 --retry-delay 2 --connect-timeout 20 -o "§IDX/koffi.tgz" https://registry.npmjs.org/koffi/-/koffi-3.6.0.tgz
        curl -fsSL --retry 4 --retry-delay 2 --connect-timeout 20 -o "§IDX/native.tgz" "https://registry.npmjs.org/@koromix/§KP/-/§KP-3.6.0.tgz"
        for pkg in §(find "§ROOT" -type d -path '*/node_modules/koffi' 2>/dev/null); do
          [ -f "§pkg/package.json" ] || continue
          parent=§(dirname "§pkg")
          rm -rf "§pkg" && mkdir -p "§pkg"
          tar xzf "§IDX/koffi.tgz" -C "§pkg" --strip-components=1
          mkdir -p "§parent/@koromix/§KP"
          tar xzf "§IDX/native.tgz" -C "§parent/@koromix/§KP" --strip-components=1
          node -e "const k=require('§pkg'); if(!k.version) process.exit(1); console.log('koffi ' + k.version)" || exit 1
        done
        rm -rf "§IDX"
    """.trimIndent().replace('§', '$')

    private fun fixKoffi(): String? {
        val context = ContextHolder.require()
        if (!LinuxEnv.ready(context)) return null
        val result = LinuxEnv.run(context, KOFFI_FIX, 300)
        return if (result.ok) null else "⚠️ فشل إصلاح koffi (ثنائي musl):\n" + result.output.takeLast(900)
    }

    private fun install(): String? {
        val context = ContextHolder.require()
        if (!LinuxEnv.ready(context)) return "⚠️ ثبّت بيئة Linux أولاً من «البيئة المحلية» ثم أعد الإرسال."
        // التثبيت القديم يحمل koffi 3.1.1 المعطل، فنصلحه قبل أي تشغيل حتى لا ينهار bash tool.
        fixKoffi()?.let { return it }
        // تثبيت سابق قد يكون ناقصاً بسبب نسخ zod المتداخلة، فننظفها هنا أيضاً.
        val present = "export PATH=/workspace/tools/node/bin:\$PATH && command -v dsh && { " +
            "find /workspace/tools/node/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai " +
            "-type d -name zod -prune -exec rm -rf {} + ; true; }"
        if (LinuxEnv.run(context, present, 60).ok) return null
        val result = LinuxEnv.run(
            context,
            "apk add --no-cache nodejs npm git build-base python3 linux-headers && " +
                                                                "npm install -g @deepseek-ai/dsh@$VERSION --prefix /workspace/tools/node && " +
                // نسخ npm المتداخلة لـ zod تصل ناقصة فتفشل 27 إضافة بـ ERR_MODULE_NOT_FOUND؛
                // حذفها يجعل Node يصعد إلى zod الأم في dsh/node_modules.
                "find /workspace/tools/node/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai " +
                "-type d -name zod -prune -exec rm -rf {} + ; " +
                "export PATH=/workspace/tools/node/bin:\$PATH && command -v dsh",
            1800
        )
        if (!result.ok) return "⚠️ فشل تثبيت DeepSeek Harness:\n" + result.output.takeLast(1500)
        // بعد التثبيت: استبدل koffi 3.1.1 بـ 3.6.0.
        fixKoffi()?.let { return it }
        return null
    }

    @Synchronized
    fun chat(
        message: String, apiKey: String, baseUrl: String, model: String,
        history: List<ChatTurn>, chatId: String, chatMode: ChatMode? = null
    ): String {
        val context = ContextHolder.require()
        val backends = candidates(apiKey, baseUrl, model)
        if (backends.isEmpty()) return "⚠️ لم يبدأ Harness:\n$NO_KEYS"
        WebSessionService.hold(context)
        try {
            install()?.let { return it }
            val failed = StringBuilder()
            for (backend in backends) {
                val error = probe(backend)
                if (error != null) {
                    failed.append(failure(backend, error))
                    continue
                }
                // بعد فشل خادم سابق: نطلب متابعة ما أُنجز في الجلسة نفسها.
                val request = if (failed.isNotEmpty() && sessions[chatId] != null)
                    "تابع الطلب التالي دون تكرار ما أُنجز:\n$message" else message
                val reply = converse(backend, context, request, history, chatId, chatMode)
                if (!backendFailed(reply)) return reply
                val reason = reply.lineSequence().drop(1).firstOrNull { it.isNotBlank() }?.trim()
                    .orEmpty().ifBlank { reply.trim() }.take(170)
                failed.append(failure(backend, reason))
            }
            return "⚠️ جربت كل الخوادم ولم ينجح أي منها:\n$failed" +
                "أضف منصة أخرى أو انتظر تجدد الحصة، ثم اكتب «أكمل التنفيذ»."
        } finally {
            WebSessionService.release(context)
        }
    }

    private fun converse(
        backend: Backend, context: android.content.Context, message: String,
        history: List<ChatTurn>, chatId: String, chatMode: ChatMode?
    ): String {
            var session = sessions[chatId]
            // سياق مختصر: Harness يضيف تعليماته الضخمة، فنتجنب دفع الطلب فوق حد المزود.
            var task = if (session != null || history.isEmpty()) message else
                "سياق سابق:\n" + history.takeLast(4).joinToString("\n") { "${it.role}: ${it.content.take(700)}" } +
                    "\n\nالطلب الحالي:\n" + message
            val root = FileTools.root(context)
            // وضع «المطوّر» يسمح بالتعديل والتنفيذ دون انتظار كلمة «نفذ».
            val write = canWrite(message) || chatMode == ChatMode.CODE
            var outcome: Outcome?
            var output: List<String>
            var retries = 0
            var continues = 0
            val parts = StringBuilder()
            while (true) {
            val script = prepare(backend, if (write) "danger-full-access" else "read-only") +
                "printf %s ${quote(task)} | dsh headless --json" +
                (session?.let { " --session-id ${quote(it)}" } ?: "")
            val process = LinuxEnv.start(context, script, root)
            val lines = ArrayList<String>()
            val last = AtomicLong(System.currentTimeMillis())
            val steps = ArrayDeque<String>()
            val reader = thread(name = "dsh-reader", isDaemon = true) {
                runCatching {
                    process.inputStream.bufferedReader().useLines { seq ->
                        seq.forEach {
                            last.set(System.currentTimeMillis())
                            describe(it)?.let { step ->
                                steps.addLast(step)
                                if (steps.size > 6) steps.removeFirst()
                                listeners[chatId]?.invoke(steps.joinToString("\n"))
                            }
                            synchronized(lines) {
                                lines.add(it)
                                if (lines.size > 400) lines.removeAt(0)
                            }
                        }
                    }
                }
            }
            val started = System.currentTimeMillis()
            try {
                while (process.isAlive) {
                    val now = System.currentTimeMillis()
                    if (now - last.get() > IDLE_MS || now - started > TOTAL_MS) {
                        return "⚠️ توقف DeepSeek Harness عن الاستجابة فأُنهي. أعد إرسال الطلب للمتابعة."
                    }
                    Thread.sleep(300)
                }
            } finally {
                // يشمل زر الإيقاف (InterruptedException).
                if (process.isAlive) process.destroyForcibly()
            }
            reader.join(3000)
            output = synchronized(lines) { lines.toList() }
            outcome = parse(output)
            val wait = if (outcome == null || outcome.reason == "error") retryAfter(output.joinToString("\n")) else null
            val resumeId = outcome?.sessionId.orEmpty()
            // نحفظ الجلسة حتى عند الفشل، ليكمل الخادم التالي من حيث توقف هذا.
            if (resumeId.isNotBlank()) {
                session = resumeId
                sessions[chatId] = resumeId
            }
            if (wait != null && resumeId.isNotBlank() && retries < MAX_RATE_RETRIES) {
                retries++
                listeners[chatId]?.invoke("⏳ حد الباقة: أنتظر $wait ثانية ثم أكمل…")
                Thread.sleep(wait * 1000)
            } else if (outcome != null && continuable(outcome.reason) && resumeId.isNotBlank() && continues < MAX_AUTO_CONTINUE) {
                continues++
                if (outcome.text.isNotBlank()) parts.append(outcome.text).append("\n\n")
                listeners[chatId]?.invoke("↻ أتابع المهمة تلقائياً ($continues)…")
            } else break
            task = "أكمل المهمة السابقة من حيث توقفت دون إعادة ما أُنجز."
            }
            if (outcome != null && outcome.reason == "error" && retryAfter(output.joinToString("\n")) == null) {
                return "⚠️ خطأ من ${backend.name}:\n" +
                    output.takeLast(4).joinToString("\n").replace(backend.key, "***").takeLast(600)
            }
            if (outcome == null || outcome.text.isBlank()) {
                // حد المعدل لا يفسد الجلسة، فنبقيها ليكمل «أكمل التنفيذ».
                if (retryAfter(output.joinToString("\n")) == null) {
                    // جلسة لا يعرفها Harness لا تصلح للاستئناف.
                    if (outcome == null) sessions.remove(chatId)
                } else return "⚠️ حد الباقة المجانية عند ${backend.name} لم يسمح بإكمال المهمة. " +
                    "انتظر دقيقة واكتب «أكمل التنفيذ»، أو استعمل مزوداً بحد أعلى."
                return "⚠️ لم يصل جواب من DeepSeek Harness:\n" +
                    output.takeLast(12).joinToString("\n").replace(backend.key, "***").takeLast(1200)
            }
            if (outcome.sessionId.isNotBlank()) sessions[chatId] = outcome.sessionId
            val notes = buildString {
                if (outcome.reason.isNotBlank() && outcome.reason != "completed") {
                    append("\n\n⚠️ انتهت الجولة قبل الاكتمال (${outcome.reason}). اكتب «أكمل التنفيذ».")
                }
                if (!write) append("\n\n(وضع القراءة فقط — اكتب «نفذ» للسماح بالتعديل.)")
            }
            return parts.toString() + outcome.text + notes + "\n\n— DeepSeek Harness • ${backend.model}"
    }
}
