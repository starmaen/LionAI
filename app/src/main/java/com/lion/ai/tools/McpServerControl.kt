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

/** خادم MCP محلي يُشغَّل عبر supergateway على منفذ خاص به، ويُدار من داخل التطبيق. */
data class LocalMcp(val name: String, val port: Int, val command: String, val autostart: Boolean) {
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
        val raw = SecurePrefs.get(context).getString(KEY, null)
        if (raw == null) {
            val seeded = listOf(LocalMcp(DEFAULT_NAME, FIRST_PORT, DEFAULT_COMMAND, true))
            save(context, seeded)
            return seeded
        }
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                LocalMcp(o.getString("name"), o.getInt("port"), o.getString("command"), o.optBoolean("autostart", true))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, items: List<LocalMcp>) {
        val arr = JSONArray()
        items.forEach { m ->
            arr.put(
                JSONObject()
                    .put("name", m.name)
                    .put("port", m.port)
                    .put("command", m.command)
                    .put("autostart", m.autostart)
            )
        }
        SecurePrefs.get(context).edit().putString(KEY, arr.toString()).apply()
    }

    /** إضافة خادم جديد بمنفذ حر، ثم تشغيله فوراً. */
    fun add(context: Context, name: String, command: String): String {
        val clean = name.trim().lowercase().filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        val cmd = command.trim()
        if (clean.isBlank() || cmd.isBlank()) return "⚠️ الاسم والأمر مطلوبان"
        val current = list(context)
        if (current.any { it.name == clean }) return "⚠️ يوجد خادم باسم $clean"
        val used = current.map { it.port }.toSet()
        val port = (FIRST_PORT..FIRST_PORT + 99).firstOrNull { it !in used } ?: return "⚠️ لا منفذ متاح"
        val entry = LocalMcp(clean, port, cmd, true)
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
        return add(context, name, t)
    }

    /** تشغيل خادم معيّن وانتظار استجابته (حتى 90 ثانية: أول تشغيل يحمّل الحزم). */
    fun start(context: Context, entry: LocalMcp, markAuto: Boolean = true): String {
        if (markAuto) setAutostart(context, entry.name, true)
        if (isRunning(entry)) {
            register(context, entry)
            return "✅ ${entry.name} يعمل: ${entry.endpoint}"
        }
        val sent = sendToTermux(context, startCommand(entry))
        if (!sent.startsWith("✅")) return sent
        repeat(90) {
            Thread.sleep(1_000)
            if (isRunning(entry)) {
                register(context, entry)
                return "✅ ${entry.name} يعمل: ${entry.endpoint}"
            }
        }
        return "⏳ أُرسل أمر تشغيل ${entry.name} ولم يستجب خلال 90 ثانية. في Termux نفّذ: tail -3 ~/mcp-${entry.name}.log (إن لم يوجد الملف فالأمر لم يصل إلى Termux)"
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

    fun isRunning(entry: LocalMcp): Boolean = probe(entry.endpoint)

    /** يُستدعى عند فتح التطبيق: يشغّل كل الخوادم المفعّلة للتشغيل التلقائي. */
    fun autoStart(context: Context, requestPermission: () -> Unit) {
        if (!isTermuxInstalled(context)) return
        val auto = list(context).filter { it.autostart }
        if (auto.isEmpty()) return
        if (!hasPermission(context)) {
            requestPermission()
            return
        }
        // بالتوازي: خادم فاشل (مثل fetch بلا uv) ينتظر 90 ثانية ولا يجوز أن يؤخّر الباقي.
        Thread {
            auto.forEach { e ->
                Thread { start(context, e, markAuto = false) }.apply { isDaemon = true }.start()
                Thread.sleep(500)
            }
        }.apply { isDaemon = true }.start()
    }

    /** يسجّل في قائمة الوكيل كل خادم يعمل فعلاً ولم يُسجَّل بعد، دون إعادة ضبط جلسة الخادم المسجَّل. */
    fun syncRegistered(context: Context, running: Collection<LocalMcp>) {
        runCatching {
            val existing = McpClient.servers(SecurePrefs.get(context))
            running.forEach { e ->
                if (existing.none { it.id == e.name && it.url == e.endpoint }) register(context, e)
            }
        }
    }

    private fun setAutostart(context: Context, name: String, value: Boolean) {
        save(context, list(context).map { if (it.name == name) it.copy(autostart = value) else it })
    }

    /** يسجّل الخادم في قائمة خوادم الوكيل (mcp_servers_v1) ليستخدمه أيضاً. */
    private fun register(context: Context, entry: LocalMcp) {
        runCatching {
            McpClient.addServer(
                SecurePrefs.get(context),
                McpServer(id = entry.name, name = entry.name, url = entry.endpoint, enabled = true)
            )
        }
    }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun isTermuxInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(TERMUX_PKG, 0)
        true
    }.getOrDefault(false)

    private fun probe(endpoint: String): Boolean = runCatching {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 2_000
            readTimeout = 3_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
        }
        try {
            connection.outputStream.use { it.write(INIT_BODY.toByteArray(Charsets.UTF_8)) }
            connection.responseCode == 200
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    /**
     * سجل Termux أظهر: "nohup: failed to run command 'supergateway': No such file or directory" رغم أن
     * command -v يجده، وسابقاً "sh: supergateway: not found". ملف supergateway يبدأ بـ #!/usr/bin/env node،
     * وأرجّح أن جلسة RUN_COMMAND لا تحلّ هذا المسار (termux-exec غير محمّل) فيفشل تنفيذ السكربتات مباشرة.
     * لذلك نشغّل node نفسه (ملف ELF) على ملف السكربت دون المرور بالـ shebang، ونحاول ضبط LD_PRELOAD،
     * ونكتب التشخيص في ~/mcp-NAME.log.
     */
    private fun startCommand(e: LocalMcp): String {
        val inner = if (e.command.startsWith("npx ")) {
            "node \$(readlink -f \$(command -v npx)) " + e.command.removePrefix("npx ")
        } else {
            e.command
        }
        val quoted = inner.replace("\"", "\\\"")
        val log = "\$HOME/mcp-${e.name}.log"
        val prefix = "/data/data/com.termux/files/usr"
        val bin = e.command.trim().substringBefore(' ').filter { it.isLetterOrDigit() || it in "._-" }
        val env = "export PATH=$prefix/bin:\$PATH; " +
            "if [ -z \"\$LD_PRELOAD\" ]; then for f in $prefix/lib/libtermux-exec-ld-preload.so $prefix/lib/libtermux-exec.so; do " +
            "if [ -f \"\$f\" ]; then export LD_PRELOAD=\$f; break; fi; done; fi; " +
            "echo \"[lion] LD_PRELOAD=\$LD_PRELOAD\" >> $log; "
        val checkBin = "command -v $bin >/dev/null 2>&1 || " +
            "{ echo \"[lion] ERROR: الأمر $bin غير موجود في Termux\" >> $log; exit 1; }; "
        val ensureGateway = "if ! command -v supergateway >/dev/null 2>&1; then " +
            "n=0; while ! mkdir \$HOME/.lion-npm-lock 2>/dev/null && [ \$n -lt 60 ]; do sleep 2; n=\$((n+1)); done; " +
            "command -v supergateway >/dev/null 2>&1 || node \$(readlink -f \$(command -v npm)) i -g supergateway >> $log 2>&1; " +
            "rmdir \$HOME/.lion-npm-lock 2>/dev/null; fi; " +
            "command -v supergateway >/dev/null 2>&1 || " +
            "{ echo \"[lion] ERROR: تعذّر تثبيت supergateway\" >> $log; exit 1; }; " +
            "GW=\$(readlink -f \$(command -v supergateway)); " +
            "echo \"[lion] gw=\$GW shebang=\$(head -n 1 \$GW)\" >> $log; "
        return "mkdir -p \$HOME/LionAI; echo \"[lion] start ${e.name} \$(date)\" > $log; " +
            "(termux-wake-lock 2>/dev/null || true); " + env + checkBin + ensureGateway +
            "nohup node \$GW --stdio \"$quoted\" " +
            "--outputTransport streamableHttp --port ${e.port} --host 127.0.0.1 " +
            "< /dev/null >> $log 2>&1 &"
    }

    /** يطابق سطر supergateway بالمنفذ؛ الصيغة [ ] تمنع pkill من مطابقة أمره هو. */
    private fun stopCommand(e: LocalMcp): String = "pkill -f 'port[ ]${e.port} --host'; true"

    private fun sendToTermux(context: Context, command: String): String {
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
            "❌ تعذّر إرسال الأمر إلى Termux [${it::class.java.simpleName}]: ${it.message ?: "خطأ"}. تأكد من allow-external-apps=true في ~/.termux/termux.properties ثم أغلق Termux وافتحه"
        }
    }
}
