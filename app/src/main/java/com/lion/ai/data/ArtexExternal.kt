package com.lion.ai.data

import android.content.Context
import com.lion.ai.tools.McpServerControl
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * تشغيل ARTEX في تطبيق Termux الخارجي مع بقاء التحكم والنتيجة داخل LionAI:
 * الأمر يُرسل عبر RUN_COMMAND، والسكربت يرسل تقدمه إلى منفذ محلي مؤقت داخل التطبيق.
 */
internal object ArtexExternal {
    const val PREF = "artex_external"
    const val SETUP_COMMAND = "mkdir -p ~/.termux && echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings"

    data class Result(val ok: Boolean, val token: String, val message: String)

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun command(context: Context, vars: List<Pair<String, String>>): String {
        val script = context.assets.open("artex-external.sh").bufferedReader().use { it.readText() }
        return vars.joinToString("") { (k, v) -> "export $k=${shellQuote(v)}\n" } + script
    }

    /** يقرأ طلب POST واحداً ويعيد جسمه إن طابق المسار السري، وإلا null. */
    fun readReport(input: InputStream, secret: String): String? {
        fun line(): String {
            val bytes = java.io.ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code && bytes.size() < 2000) bytes.write(b)
            }
            return bytes.toString("UTF-8")
        }
        if (line().split(' ').getOrNull(1) != "/$secret") return null
        var length = 0
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            if (header.startsWith("Content-Length:", ignoreCase = true)) {
                length = header.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        val body = ByteArray(length.coerceIn(0, 20_000))
        var read = 0
        while (read < body.size) {
            val n = input.read(body, read, body.size - read)
            if (n < 0) break
            read += n
        }
        return String(body, 0, read, Charsets.UTF_8)
    }

    fun start(context: Context, vars: List<Pair<String, String>>, onProgress: (String) -> Unit): Result {
        val secret = java.util.UUID.randomUUID().toString().replace("-", "")
        ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 1000
            val all = vars + listOf("ACTION" to "start", "REPORT" to "http://127.0.0.1:${server.localPort}/$secret")
            val sent = McpServerControl.sendToTermux(context, command(context, all))
            if (!sent.startsWith("✅")) return Result(false, "", sent)
            val started = System.currentTimeMillis()
            var heard = false
            var token = ""
            var last = ""
            while (System.currentTimeMillis() - started < 25 * 60_000L) {
                val socket: Socket = try {
                    server.accept()
                } catch (e: SocketTimeoutException) {
                    if (!heard && System.currentTimeMillis() - started > 40_000) {
                        return Result(false, "", "❌ لم يرد Termux. افتح تطبيق Termux ونفّذ فيه مرة واحدة:\n$SETUP_COMMAND")
                    }
                    continue
                }
                val body = runCatching {
                    socket.use {
                        it.soTimeout = 5000
                        val text = readReport(it.getInputStream(), secret)
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        text
                    }
                }.getOrNull() ?: continue
                heard = true
                val value = body.substringAfter('|', "")
                when (body.substringBefore('|')) {
                    "P" -> { last = value; onProgress(value) }
                    "T" -> token = value
                    "OK" -> return Result(true, token, "")
                    "E" -> return Result(false, "", "❌ $value")
                }
            }
            return Result(false, "", "⚠️ انتهت مهلة Termux الخارجي. آخر خطوة: $last")
        }
    }

    fun stop(context: Context): String = oneShot(context, "stop", 20_000L)

    fun diag(context: Context): String = oneShot(context, "diag", 25_000L)

    /** يرسل أمراً بسيطاً (لا ينزّل/يهيّئ شيئاً) وينتظر تقريراً واحداً (D أو OK أو E). */
    private fun oneShot(context: Context, action: String, timeoutMs: Long): String {
        val secret = java.util.UUID.randomUUID().toString().replace("-", "")
        ServerSocket(0, 10, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 1000
            val vars = listOf("ACTION" to action, "REPORT" to "http://127.0.0.1:${server.localPort}/$secret")
            val sent = McpServerControl.sendToTermux(context, command(context, vars))
            if (!sent.startsWith("✅")) return sent
            val started = System.currentTimeMillis()
            while (System.currentTimeMillis() - started < timeoutMs) {
                val socket: Socket = try {
                    server.accept()
                } catch (e: SocketTimeoutException) {
                    continue
                }
                val body = runCatching {
                    socket.use {
                        it.soTimeout = 5000
                        val text = readReport(it.getInputStream(), secret)
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        text
                    }
                }.getOrNull() ?: continue
                val value = body.substringAfter('|', "")
                return when (body.substringBefore('|')) {
                    "OK" -> "✅"
                    "D" -> value
                    "E" -> "❌ $value"
                    else -> continue
                }
            }
            return "⏳ لم يرد Termux خلال ${timeoutMs / 1000} ثانية."
        }
    }
}
