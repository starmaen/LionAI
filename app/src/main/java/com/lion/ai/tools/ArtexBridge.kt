package com.lion.ai.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * جسر ARTEX: يُشغّل ويوقف خادم ARTEX الموجود في Termux الخارجي عبر RUN_COMMAND،
 * ويتحقق من جاهزيته بطلب HTTP حقيقي على 127.0.0.1:8787.
 *
 * ملاحظات:
 *  - ARTEX ثنائي Go يُشغَّل عبر start.sh داخل ~/artex/artex-0.7.2-linux-arm64.
 *  - يحتاج PostgreSQL على 127.0.0.1:5433 (pgdata في ~/artex/pgdata) قبل الإقلاع.
 *  - الدوال التي تنتظر (start/stop) تحجب الخيط الحالي، فاستدعها من خيط خلفي فقط.
 *  - يتطلب allow-external-apps=true في Termux.
 */
object ArtexBridge {
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    const val PORT = 8787
    const val ENDPOINT = "http://127.0.0.1:$PORT/"
    private const val PG_PORT = 5433
    private const val TERMUX_PKG = "com.termux"
    private const val TERMUX_SERVICE = "com.termux.app.RunCommandService"
    private const val TERMUX_BASH = "/data/data/com.termux/files/usr/bin/bash"
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"
    private const val ARTEX_DIR = "\$HOME/artex/artex-0.7.2-linux-arm64"
    private const val PGDATA = "\$HOME/artex/pgdata"

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun isTermuxInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(TERMUX_PKG, 0)
        true
    }.getOrDefault(false)

    /** هل يستجيب خادم ARTEX على المنفذ 8787؟ */
    fun isRunning(): Boolean = runCatching {
        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 1_500
            readTimeout = 2_500
        }
        try {
            conn.responseCode in 200..399
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    /** هل PostgreSQL يستجيب على 5433؟ (فحص TCP خام) */
    fun isPostgresUp(): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", PG_PORT), 1_200)
            true
        }
    }.getOrDefault(false)

    /** تشغيل: PostgreSQL (إن لم يكن يعمل) ثم ARTEX، ثم انتظار استجابة 8787. */
    fun start(context: Context): String {
        if (isRunning()) return "✅ ARTEX يعمل أصلاً: $ENDPOINT"
        val sent = sendToTermux(context, startCommand())
        if (!sent.startsWith("✅")) return sent
        repeat(20) {
            Thread.sleep(1_000)
            if (isRunning()) return "✅ ARTEX يعمل: $ENDPOINT"
        }
        return "⏳ أُرسل أمر التشغيل ولم يستجب ARTEX بعد. راجع \$HOME/artex/artex.log في Termux."
    }

    /** إيقاف: إنهاء عملية artex ثم إيقاف PostgreSQL. */
    fun stop(context: Context): String {
        val sent = sendToTermux(context, stopCommand())
        if (!sent.startsWith("✅")) return sent
        repeat(8) {
            Thread.sleep(1_000)
            if (!isRunning()) return "⚪ أُوقف ARTEX"
        }
        return "⏳ أُرسل أمر الإيقاف ولا يزال ARTEX يستجيب."
    }

    private fun startCommand(): String = buildString {
        append("cd $ARTEX_DIR || exit 1; ")
        // PostgreSQL أولاً إن لم يكن يستمع على 5433
        append("if ! (echo > /dev/tcp/127.0.0.1/$PG_PORT) 2>/dev/null; then ")
        append("pg_ctl -D $PGDATA -l \$HOME/artex/pg.log -o '-p $PG_PORT -k \$HOME/artex' start >/dev/null 2>&1 || true; ")
        append("sleep 3; fi; ")
        append("nohup ./start.sh > \$HOME/artex/artex.log 2>&1 < /dev/null &")
    }

    private fun stopCommand(): String =
        "pkill -f 'artex-0.7.2-linux-arm64/artex' 2>/dev/null; " +
            "pkill -f 'artex-0.7.2-linux-arm64/start.sh' 2>/dev/null; " +
            "pg_ctl -D $PGDATA stop -m fast >/dev/null 2>&1; true"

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
            "❌ تعذّر إرسال الأمر: ${it.message ?: "خطأ"}. تأكد من allow-external-apps=true في Termux"
        }
    }
}
