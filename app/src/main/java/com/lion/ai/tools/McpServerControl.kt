package com.lion.ai.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.lion.ai.data.SecurePrefs
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * خادم MCP محلي يُشغَّل عبر supergateway على منفذ خاص به، ويُدار من داخل التطبيق.
 * [setup] أمر تجهيز (git clone + pip…) يُنفَّذ مرة واحدة في Termux قبل أول تشغيل.
 */
data class LocalMcp(
    val name: String,
    val port: Int,
    val command: String,
    val autostart: Boolean,
    val token: String = "",
    val setup: String = ""
) {
    val endpoint: String get() = "http://127.0.0.1:$port/mcp"
}

/**
 * إدارة خوادم MCP المحلية من داخل التطبيق: قائمة واحدة محفوظة، وكل خادم على منفذ خاص.
 * التطبيق يرسل الأوامر إلى Termux عبر RUN_COMMAND ويتحقق من كل خادم بطلب initialize حقيقي.
 * يتطلب allow-external-apps=true في Termux (يضبطه السكربت).
 * الدوال التي تنتظر (start/stop/add) تحجب الخيط الحالي، فاستدعها من خيط خلفي فقط.
 */
object McpServerControl {
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val KEY = "local_mcp_registry_v1"
    private const val WIFI_SEED_FLAG = "local_mcp_wifi_seeded_v1"
    private const val WIFI_NAME = "wifi-mcp"
    private const val FIRST_PORT = 3001
    private const val DEFAULT_NAME = "filesystem"
    private const val DEFAULT_COMMAND = "npx -y @modelcontextprotocol/server-filesystem \$HOME/LionAI"
    private const val DEFAULT_ENDPOINT = "http://127.0.0.1:$FIRST_PORT/mcp"
    private const val TERMUX_PKG = "com.termux"
    private const val TERMUX_SERVICE = "com.termux.app.RunCommandService"
    private const val TERMUX_BASH = "/data/data/com.termux/files/usr/bin/bash"
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"
    private const val INIT_BODY = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"," +
        "\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{}," +
        "\"clientInfo\":{\"name\":\"lionai\",\"version\":\"1\"}}}"

    fun list(context: Context): List<LocalMcp> {
        val prefs = SecurePrefs.get(context)
        val raw = prefs.getString(KEY, null)
        var parsed: List<LocalMcp>
        if (raw == null) {
            parsed = listOf(
                LocalMcp(DEFAULT_NAME, FIRST_PORT, DEFAULT_COMMAND, true, newLocalToken())
            )
            save(context, parsed)
        } else {
            parsed = runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    LocalMcp(
                        o.getString("name"), o.getInt("port"), o.getString("command"),
                        o.optBoolean("autostart", true), o.optString("token"), o.optString("setup")
                    )
                }
            }.getOrDefault(emptyList())
        }
        // بذر خادم wifi-mcp الحقيقي مرة واحدة كي يظهر في «خوادم MCP المحلية» مع زرّي تشغيل/إيقاف,
        // حتى للمستخدمين الذين سبق أن فُتح التطبيق عندهم. حذفه المستخدم لا يُعاد بذره.
        if (!prefs.getBoolean(WIFI_SEED_FLAG, false)) {
            val entry = McpCatalog.byId(WIFI_NAME)
            if (entry != null && !entry.remote && parsed.none { it.name == WIFI_NAME }) {
                val used = parsed.map { it.port }.toSet()
                val port = (FIRST_PORT..FIRST_PORT + 99).firstOrNull { it !in used } ?: (FIRST_PORT + 100)
                parsed = parsed + LocalMcp(WIFI_NAME, port, entry.target, true, newLocalToken(), entry.setup)
                save(context, parsed)
            }
            prefs.edit().putBoolean(WIFI_SEED_FLAG, true).apply()
        }
        // ترحيل سجلات ما قبل التوكن: خادم محلي بلا توكن يُمنح توكناً ويُحفظ فوراً
        // فلا يبقى أي خادم محلي مفتوحاً بلا مصادقة.
        val filled = withTokens(parsed)
        if (filled != parsed) save(context, filled)
        return filled
    }

    /**
     * توكن مصادقة لكل خادم محلي. الحماية الأساسية للخادم المحلي هي قيده على 127.0.0.1،
     * والتوكن يجعل عميل التطبيق يصادق دائماً (Authorization: Bearer) ويحقق شرط
     * «مضيف خاص مع توكن» في ensureEnabled بدل الخوادم بلا هوية.
     */
    internal fun newLocalToken(): String = java.util.UUID.randomUUID().toString().replace("-", "")

    /** يملأ التوكنات الفارغة — دالة نقية قابلة للاختبار (ترحيل السجلات القديمة). */
    internal fun withTokens(items: List<LocalMcp>): List<LocalMcp> =
        if (items.any { it.token.isBlank() }) items.map { if (it.token.isBlank()) it.copy(token = newLocalToken()) else it }
        else items

    private fun save(context: Context, items: List<LocalMcp>) {
        val arr = JSONArray()
        items.forEach { m ->
            arr.put(
                JSONObject()
                    .put("name", m.name)
                    .put("port", m.port)
                    .put("command", m.command)
                    .put("autostart", m.autostart)
                    .put("token", m.token)
                    .put("setup", m.setup)
            )
        }
        SecurePrefs.get(context).edit().putString(KEY, arr.toString()).apply()
    }

    /** إضافة خادم جديد بمنفذ حر، ثم تشغيله فوراً. */
    fun add(context: Context, name: String, command: String, setup: String = ""): String {
        val clean = name.trim().lowercase().filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        val cmd = command.trim()
        if (clean.isBlank() || cmd.isBlank()) return "⚠️ الاسم والأمر مطلوبان"
        val current = list(context)
        val existing = current.firstOrNull { it.name == clean }
        if (existing != null) {
            // موجود مسبقاً: يكفي تشغيله (مثلاً wifi-mcp المبذور) بدل رفض الطلب.
            return start(context, existing)
        }
        val used = current.map { it.port }.toSet()
        val port = (FIRST_PORT..FIRST_PORT + 99).firstOrNull { it !in used } ?: return "⚠️ لا منفذ متاح"
        val entry = LocalMcp(clean, port, cmd, true, newLocalToken(), setup)
        save(context, current + entry)
        return start(context, entry)
    }

    /** حذف من القائمة. يجب إيقاف الخادم أولاً من الواجهة. */
    fun remove(context: Context, name: String): String {
        val current = list(context)
        if (current.none { it.name == name }) return "⚠️ لا يوجد $name"
        save(context, current.filterNot { it.name == name })
        return "🗑️ حُذف $name من القائمة"
    }

    /** يُستدعى بعد إضافة MCP من نموذج OpenCode: الأوامر المحلية تبدأ فوراً، والروابط البعيدة لا تحتاج تشغيلاً. */
    fun onMcpAdded(context: Context, name: String, target: String): String? {
        val t = target.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return null
        val setup = McpCatalog.byId(name.lowercase())?.takeIf { !it.remote }?.setup.orEmpty()
        return add(context, name, t, setup)
    }

    /** تشغيل خادم معيّن وانتظار استجابته (حتى 20 ثانية). */
    fun start(context: Context, entry: LocalMcp): String {
        setAutostart(context, entry.name, true)
        if (isRunning(entry)) {
            register(context, entry)
            return "✅ ${entry.name} يعمل: ${entry.endpoint}"
        }
        val typed = entry.setup.isNotBlank()
        val sent = sendToTermux(context, startCommand(entry))
        if (!sent.startsWith("✅")) return sent
        // الخادم الذي يحتاج تثبيتاً (git clone + pip + npx supergateway) يستغرق أول تشغيل دقائق.
        val seconds = if (typed) 180 else 20
        repeat(seconds) {
            Thread.sleep(1_000)
            if (isRunning(entry)) {
                register(context, entry)
                return "✅ ${entry.name} يعمل: ${entry.endpoint}"
            }
        }
        return if (typed)
            "⏳ جارٍ تثبيت ${entry.name} وتشغيله في Termux (git clone + pip). أول تشغيل قد يستغرق دقائق؛ " +
                "راجع \$HOME/mcp-${entry.name}-install.log في Termux ثم اضغط «🔄 تحديث»."
        else "⏳ أُرسل أمر تشغيل ${entry.name} ولم يستجب بعد. راجع Termux إن استمر ذلك."
    }

    /** إيقاف خادم معيّن؛ يُحفظ الاختيار فلا يُعاد تشغيله تلقائياً عند الفتح. */
    fun stop(context: Context, entry: LocalMcp): String {
        setAutostart(context, entry.name, false)
        val sent = sendToTermux(context, stopCommand(entry))
        if (!sent.startsWith("✅")) return sent
        repeat(5) {
            Thread.sleep(1_000)
            if (!isRunning(entry)) return "⚪ أُوقف ${entry.name}"
        }
        return "⏳ أُرسل أمر إيقاف ${entry.name} ولا يزال يستجيب."
    }

    /** توافق مع الواجهة القديمة: خادم filesystem الافتراضي. */
    fun start(context: Context): String =
        list(context).firstOrNull { it.name == DEFAULT_NAME }?.let { start(context, it) }
            ?: "⚠️ لا يوجد خادم filesystem"

    fun stop(context: Context): String =
        list(context).firstOrNull { it.name == DEFAULT_NAME }?.let { stop(context, it) }
            ?: "⚠️ لا يوجد خادم filesystem"

    fun isRunning(): Boolean = probe(DEFAULT_ENDPOINT)

    fun isRunning(entry: LocalMcp): Boolean = probe(entry.endpoint, entry.token)

    /** يُستدعى عند فتح التطبيق: يشغّل كل الخوادم المفعّلة للتشغيل التلقائي. */
    fun autoStart(context: Context, requestPermission: () -> Unit) {
        runCatching { McpBootstrap.run(context) }
        if (!isTermuxInstalled(context)) return
        val auto = list(context).filter { it.autostart }
        if (auto.isEmpty()) return
        if (!hasPermission(context)) {
            requestPermission()
            return
        }
        Thread { auto.forEach { start(context, it) } }.apply { isDaemon = true }.start()
    }

    private fun setAutostart(context: Context, name: String, value: Boolean) {
        save(context, list(context).map { if (it.name == name) it.copy(autostart = value) else it })
    }

    /** يسجّل الخادم في قائمة خوادم الوكيل (mcp_servers_v1) ليستخدمه أيضاً، بتوكنه المحلي. */
    private fun register(context: Context, entry: LocalMcp) {
        runCatching {
            McpClient.addServer(
                SecurePrefs.get(context),
                McpServer(id = entry.name, name = entry.name, url = entry.endpoint, token = entry.token, enabled = true)
            )
        }
    }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun isTermuxInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(TERMUX_PKG, 0)
        true
    }.getOrDefault(false)

    /**
     * يتحقق أن supergateway ردّ فعلاً بنتيجة initialize (وليس HTTP 200 مع خطأ في الجسم مثل
     * "MCP server process failed" حين يفشل الخادم الخلفي). بذلك لا تُعرض حالة «يعمل» كاذبة.
     */
    private fun probe(endpoint: String, token: String = ""): Boolean = runCatching {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 2_000
            readTimeout = 3_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            connection.outputStream.use { it.write(INIT_BODY.toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode != 200) return@runCatching false
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            body.contains("\"result\"") && body.contains("serverInfo")
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    /**
     * أمر التشغيل في Termux: تجهيز [LocalMcp.setup] مرة واحدة (بعلامة نجاح) ثم supergateway.
     * داخلي لاختباره بلا أندرويد.
     */
    internal fun startCommand(e: LocalMcp): String {
        val quoted = e.command.replace("\"", "\\\"")
        val prepare = if (e.setup.isBlank()) "" else
            "if [ ! -f \$HOME/.lionai-${e.name}-ready ]; then { ${e.setup}; } " +
                "> \$HOME/mcp-${e.name}-install.log 2>&1 && touch \$HOME/.lionai-${e.name}-ready || exit 1; fi; "
        return "mkdir -p \$HOME/LionAI; $prepare" +
            "nohup npx -y supergateway --stdio \"$quoted\" " +
            "--outputTransport streamableHttp --port ${e.port} --host 127.0.0.1 " +
            "< /dev/null > \$HOME/mcp-${e.name}.log 2>&1 &"
    }

    /** يطابق سطر supergateway بالمنفذ؛ الصيغة [ ] تمنع pkill من مطابقة أمره هو. */
    private fun stopCommand(e: LocalMcp): String = "pkill -f 'port[ ]${e.port} --host'; true"

    internal fun sendToTermux(context: Context, command: String): String {
        if (!isTermuxInstalled(context)) return "⚠️ ثبّت تطبيق Termux أولاً"
        if (!hasPermission(context)) return "⚠️ امنح التطبيق إذن تنفيذ أوامر Termux"
        return runCatching {
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                setClassName(TERMUX_PKG, TERMUX_SERVICE)
                putExtra("com.termux.RUN_COMMAND_PATH", TERMUX_BASH)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", TERMUX_HOME)
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            }
            context.startService(intent)
            "✅ أُرسل الأمر إلى Termux"
        }.getOrElse {
            "❌ تعذّر إرسال الأمر: ${it.message ?: "خطأ"}. تأكد من allow-external-apps=true في Termux"
        }
    }
}
