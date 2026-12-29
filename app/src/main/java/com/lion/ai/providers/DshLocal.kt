package com.lion.ai.providers

import com.lion.ai.data.ContextHolder
import com.lion.ai.data.LinuxEnv
import com.lion.ai.tools.FileTools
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

    data class Outcome(val sessionId: String, val text: String, val reason: String)

    private const val GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai"

    /** مفتاح Gemini مع العنوان الافتراضي يُوجَّه إلى Gemini تلقائياً. */
    internal fun baseFor(apiKey: String, url: String): String {
        val clean = url.trim().trimEnd('/').removeSuffix("/chat/completions")
        val gemini = apiKey.startsWith("AIza") || apiKey.startsWith("AQ.")
        return if (gemini && (clean.isBlank() || clean == DEFAULT_URL)) GEMINI_URL else clean.ifBlank { DEFAULT_URL }
    }

    /** اسم DeepSeek الافتراضي لا يصلح لخادم آخر. */
    internal fun modelFor(base: String, model: String): String =
        if (base == GEMINI_URL && !model.startsWith("gemini")) "gemini-3.5-flash" else model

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

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private fun install(): String? {
        val context = ContextHolder.require()
        if (!LinuxEnv.ready(context)) return "⚠️ ثبّت بيئة Linux أولاً من «البيئة المحلية» ثم أعد الإرسال."
        if (LinuxEnv.run(context, "command -v dsh", 30).ok) return null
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
        return if (result.ok) null else "⚠️ فشل تثبيت DeepSeek Harness:\n" + result.output.takeLast(1500)
    }

    @Synchronized
    fun chat(
        message: String, apiKey: String, baseUrl: String, model: String,
        history: List<ChatTurn>, chatId: String
    ): String {
        val context = ContextHolder.require()
        val base = baseFor(apiKey, baseUrl)
        WebSessionService.hold(context)
        try {
            install()?.let { return it }
            val session = sessions[chatId]
            val task = if (session != null || history.isEmpty()) message else
                "سياق سابق:\n" + history.takeLast(8).joinToString("\n") { "${it.role}: ${it.content.take(1500)}" } +
                    "\n\nالطلب الحالي:\n" + message
            val root = FileTools.root(context)
            val write = canWrite(message)
            val script = "export DSH_HOME=\"\$HOME/.dsh-lion\" DSH_TELEMETRY_MODE=DISABLED " +
                "export PATH=/workspace/tools/node/bin:\$PATH " +
                "LION_DSH_KEY=${quote(apiKey)} " +
                "DSH_PERMISSION_MODE=${if (write) "danger-full-access" else "read-only"}; " +
                "mkdir -p \"\$DSH_HOME\" && printf %s ${quote(config(base, modelFor(base, model)))} > \"\$DSH_HOME/cordis.patch.yml\" && " +
                "printf %s ${quote(task)} | dsh headless --json" +
                (session?.let { " --session-id ${quote(it)}" } ?: "")
            val process = LinuxEnv.start(context, script, root)
            val lines = ArrayList<String>()
            val last = AtomicLong(System.currentTimeMillis())
            val reader = thread(name = "dsh-reader", isDaemon = true) {
                runCatching {
                    process.inputStream.bufferedReader().useLines { seq ->
                        seq.forEach {
                            last.set(System.currentTimeMillis())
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
            val output = synchronized(lines) { lines.toList() }
            val outcome = parse(output)
            if (outcome == null || outcome.text.isBlank()) {
                sessions.remove(chatId)
                return "⚠️ لم يصل جواب من DeepSeek Harness:\n" +
                    output.takeLast(12).joinToString("\n").replace(apiKey, "***").takeLast(1200)
            }
            if (outcome.sessionId.isNotBlank()) sessions[chatId] = outcome.sessionId
            val notes = buildString {
                if (outcome.reason.isNotBlank() && outcome.reason != "completed") {
                    append("\n\n⚠️ انتهت الجولة قبل الاكتمال (${outcome.reason}). اكتب «أكمل التنفيذ».")
                }
                if (!write) append("\n\n(وضع القراءة فقط — اكتب «نفذ» للسماح بالتعديل.)")
            }
            return outcome.text + notes
        } finally {
            WebSessionService.release(context)
        }
    }
}
