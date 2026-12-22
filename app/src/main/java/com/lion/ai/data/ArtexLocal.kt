package com.lion.ai.data

import android.content.Context
import android.content.SharedPreferences
import com.lion.ai.tools.ShellResult
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/**
 * ARTEX المحلي — أداة تعمل عند الطلب فقط، لا خدمة دائمة.
 *
 * يشغّل ARTEX arm64 وPostgreSQL داخل بيئة Termux الاختيارية (proot، بلا root مزيف)
 * على 127.0.0.1:8787. التنزيل يحدث عند أول تشغيل فقط (≈18MB)، والمجلدات كلها تحت
 * filesDir/termux/home/artex. زر الإيقاف (أو إغلاق التطبيق) ينهي العمليتين ويحرر الذاكرة.
 *
 * سبب استخدام Termux بدل Alpine: PostgreSQL يرفض العمل كـ root، وبيئة LionAI Alpine
 * تعمل بـ proot -0 (root مزيف)، أما TermuxEnv فتعمل بمستخدم التطبيق العادي كما في
 * اختبار Termux الناجح على الهاتف.
 */
object ArtexLocal {
    const val VERSION = "0.7.2"
    const val URL_BASE = "http://127.0.0.1:8787"
    private const val DIR_NAME = "artex-$VERSION-linux-arm64"
    private const val ZIP_NAME = "artex-$VERSION-linux-arm64.zip"
    private const val ZIP_URL = "https://github.com/BaaRai/ARTEX/releases/download/v$VERSION/$ZIP_NAME"
    private const val ZIP_SHA256 = "96823b5e69f5e018669df096e53268e4a345d31eb8a6e17d5590737fd2a2ae21"

    data class Status(
        val installed: Boolean,
        val running: Boolean,
        val url: String,
        val setupToken: String,
        val detail: String
    )

    @Volatile var progress: String = ""
        private set
    @Volatile var setupToken: String = ""
        private set
    @Volatile private var server: Process? = null
    private val tail = ConcurrentLinkedQueue<String>()

    private fun artexBase(context: Context): File = File(TermuxEnv.home(context), "artex")
    private fun binary(context: Context): File = File(artexBase(context), "$DIR_NAME/artex")

    fun installed(context: Context): Boolean = TermuxEnv.ready(context) && binary(context).isFile

    private fun httpCode(): Int = try {
        val conn = URL("$URL_BASE/").openConnection() as HttpURLConnection
        conn.connectTimeout = 1500
        conn.readTimeout = 2500
        conn.requestMethod = "GET"
        val code = conn.responseCode
        conn.disconnect()
        code
    } catch (e: Exception) {
        -1
    }

    fun isRunning(): Boolean = httpCode() in 200..399

    fun status(context: Context): Status {
        val app = context.applicationContext
        if (external(SecurePrefs.get(app))) {
            val run = isRunning()
            val detail = if (run) "يعمل على $URL_BASE (Termux الخارجي)" else "متوقف (Termux الخارجي)"
            return Status(true, run, URL_BASE, if (run) setupToken else "", detail)
        }
        val termux = TermuxEnv.ready(app)
        val inst = installed(app)
        val run = isRunning()
        val detail = when {
            !termux -> "Termux غير مثبّتة"
            !inst -> "غير مثبّت (ينزّل عند أول تشغيل)"
            run -> "يعمل على $URL_BASE"
            else -> "متوقف"
        }
        return Status(inst, run, URL_BASE, if (run) setupToken else "", detail)
    }

    fun statusReport(context: Context): String {
        val s = status(context)
        return buildString {
            append(
                when {
                    s.running -> "✅ ARTEX يعمل على ${s.url}"
                    s.installed -> "⏸️ ARTEX مثبّت لكنه متوقف."
                    else -> "❌ ARTEX غير مثبّت بعد."
                }
            )
            append("\n• يعمل عند الطلب فقط داخل بيئة Termux، ولا يبقى في الخلفية بعد الإيقاف.")
            if (!TermuxEnv.ready(context)) {
                append("\n• Termux غير مثبّتة. ثبّتها من «البيئة المحلية ← الأدوات المطلوبة ← Termux» ثم استدعِ artex_start.")
            }
            if (s.running) {
                append("\n• اللوحة: ${s.url}")
                if (s.setupToken.isNotBlank()) append("\n• رمز الإعداد الأول: ${s.setupToken}")
                append("\n• أول مرة: افتح اللوحة، أدخل رمز الإعداد، ثم كلمة سر (12 حرفاً على الأقل).")
                append("\n• لربط النموذج: ARTEX يستخدم مزود LionAI النشط إن كان متوافقاً مع OpenAI (OpenRouter/Groq/DeepSeek/OpenAI/مخصص).")
            }
            append("\n• الذاكرة أثناء التشغيل ≈ 60MB وتتحرر عند الإيقاف.")
        }
    }

    /** يحوّل مزود LionAI النشط إلى متغيرات ARTEX (OpenAI-Compatible) إن أمكن. */
    private fun llmEnv(prefs: SharedPreferences): List<Pair<String, String>> {
        val provider = (prefs.getString("provider", "") ?: "").trim().lowercase()
        if (provider.isBlank()) return emptyList()
        val defaults = mapOf(
            "openrouter" to "https://openrouter.ai/api/v1",
            "groq" to "https://api.groq.com/openai/v1",
            "deepseek" to "https://api.deepseek.com",
            "openai" to "https://api.openai.com/v1",
            "apinex" to "https://api.apinex.bond/v1",
            "qwen" to "https://dashscope.aliyuncs.com/compatible-mode/v1"
        )
        val override = (prefs.getString("endpoint_$provider", "") ?: "").trim()
        val rawBase = override.ifBlank { defaults[provider] ?: "" }
        if (rawBase.isBlank()) return emptyList()
        val key = (prefs.getString("api_key_$provider", "") ?: "").trim()
        val customLike = provider == "custom" || provider.startsWith("imp_")
        if (key.isBlank() && !customLike) return emptyList()
        val base = rawBase.trimEnd('/').removeSuffix("/chat/completions").trimEnd('/')
        val storedModel = (prefs.getString("model_$provider", "") ?: "").trim()
        val model = storedModel.ifBlank {
            runCatching { com.lion.ai.providers.LlmClient.defaultModel(provider) }.getOrDefault("")
                .ifBlank { "gpt-4o" }
        }
        val env = mutableListOf(
            "ARTEX_LLM_PROVIDER" to "openai",
            "ARTEX_LLM_BASE_URL" to base,
            "ARTEX_LLM_MODEL" to model,
            "OPENAI_API_KEY" to key.ifBlank { "lion-local" },
            "ARTEX_LLM_STREAM" to "false"
        )
        // ARTEX يمنع العناوين المحلية إلا إذا ذُكرت صراحة.
        val authority = base.removePrefix("https://").removePrefix("http://").substringBefore('/')
        if (authority.startsWith("127.0.0.1") || authority.startsWith("localhost")) {
            env.add("ARTEX_LLM_PRIVATE_ENDPOINTS" to authority)
        }
        return env
    }

    private fun external(prefs: SharedPreferences): Boolean = prefs.getBoolean(ArtexExternal.PREF, false)

    private fun startExternal(context: Context, prefs: SharedPreferences): String {
        if (isRunning()) return "⚠️ يوجد ARTEX يعمل بالفعل على $URL_BASE."
        setupToken = ""
        progress = "📨 إرسال الأمر إلى Termux الخارجي…"
        val vars = llmEnv(prefs) + listOf(
            "ZIP_URL" to ZIP_URL, "ZIP_SHA" to ZIP_SHA256, "ZIP_DIR" to DIR_NAME
        )
        val result = runCatching { ArtexExternal.start(context, vars) { progress = it } }
            .getOrElse { ArtexExternal.Result(false, "", "❌ تعذر التشغيل: ${it.message}") }
        if (!result.ok) return result.message
        setupToken = result.token
        progress = "✅ ARTEX يعمل"
        return "✅ ARTEX يعمل على $URL_BASE/ (Termux الخارجي)" +
            (if (result.token.isNotBlank()) "\n• رمز الإعداد الأول: ${result.token}" else "")
    }

    private fun q(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    @Synchronized
    fun startReport(context: Context, prefs: SharedPreferences): String {
        val app = context.applicationContext
        if (external(prefs)) return startExternal(app, prefs)
        if (!TermuxEnv.ready(app)) {
            return "❌ Termux غير مثبّتة. ثبّتها أولاً من «البيئة المحلية ← الأدوات المطلوبة ← Termux» ثم أعد المحاولة."
        }
        // PostgreSQL يطلب SysV IPC (shmget/semget)، ونواة أندرويد لا توفّره. يوفّره proot
        // بعلم --sysvipc؛ وبدونه يتوقف initdb عند «selecting dynamic shared memory» بلا نهاية.
        if (!TermuxEnv.sysvipcSupported(app)) {
            return "❌ proot المضمّن في هذا البناء لا يدعم --sysvipc، وبلا هذا الدعم لا يمكن تشغيل " +
                "PostgreSQL داخل التطبيق (يتوقف initdb بلا نهاية).\n" +
                "• الحل: بدّل «وضع التشغيل» إلى «Termux الخارجي» ثم شغّل ARTEX من هناك.\n" +
                "• أو ثبّت بناء LionAI أحدث يحتوي proot بدعم SysV IPC."
        }
        if (isRunning()) {
            return "⚠️ ARTEX يعمل بالفعل على $URL_BASE.\n" +
                (if (setupToken.isNotBlank()) "رمز الإعداد الأول: $setupToken\n" else "") +
                "أوقفه أولاً عبر artex_stop إن أردت إعادة تشغيله بإعدادات جديدة."
        }
        val home = TermuxEnv.home(app)
        try {
            // 1) حزم Termux (مرة واحدة)
            progress = "فحص حزم Termux (postgresql, curl, unzip)…"
            // نشغّل الأدوات فعلياً: وجود الملف لا يعني أن مكتباته (مثل ICU) سليمة.
            val probe = TermuxEnv.run(
                app,
                "initdb --version >/dev/null 2>&1 && pg_ctl --version >/dev/null 2>&1 && " +
                    "psql --version >/dev/null 2>&1 && command -v unzip >/dev/null 2>&1",
                60, home
            )
            if (!probe.ok) {
                progress = "📦 تثبيت postgresql و curl و unzip داخل Termux…"
                // لا نستخدم pkg: فهو يبدّل المرايا ويختار مرآة قد تفشل. نستخدم apt مباشرة،
                // وإن فشل نجرب مرايا معروفة واحدة بعد الأخرى.
                // full-upgrade أولاً: Termux لا تدعم الترقية الجزئية، وقد تنكسر المكتبات.
                val pkgScript = """
                    export PATH="${'$'}PREFIX/bin:${'$'}PATH"
                    set_mirror() {
                      if [ -f "${'$'}PREFIX/etc/apt/sources.list.d/main.sources" ]; then
                        sed -i "s|^URIs:.*|URIs: ${'$'}1|" "${'$'}PREFIX/etc/apt/sources.list.d/main.sources"
                      else
                        echo "deb ${'$'}1 stable main" > "${'$'}PREFIX/etc/apt/sources.list"
                      fi
                    }
                    install_all() {
                      apt-get full-upgrade -y -o Dpkg::Options::=--force-confnew &&
                        apt-get install -y -o Dpkg::Options::=--force-confnew postgresql curl unzip
                    }
                    apt-get update -o Acquire::Retries=2 >/dev/null 2>&1 || true
                    if install_all; then
                      exit 0
                    fi
                    echo "APT_INSTALL_RETRY_WITH_OTHER_MIRRORS"
                    for m in https://packages-cf.termux.dev/apt/termux-main https://mirror.accum.se/mirror/termux.dev/termux-main https://nl.mirror.flokinet.net/termux/termux-main https://mirrors.cfe.re/termux/termux-main; do
                      if curl -fsI --connect-timeout 8 --max-time 15 "${'$'}m/dists/stable/Release" >/dev/null 2>&1; then
                        echo "Using mirror: ${'$'}m"
                        set_mirror "${'$'}m"
                        if apt-get update -o Acquire::Retries=2 && install_all; then
                          exit 0
                        fi
                      fi
                    done
                    exit 1
                """.trimIndent()
                val pkg = TermuxEnv.run(app, pkgScript, 1800, home)
                if (!pkg.ok) {
                    return "❌ فشل تثبيت حزم Termux (exit ${pkg.exitCode}):\n" + pkg.output.takeLast(2500)
                }
            }

            // 2) تنزيل ARTEX arm64 عند أول استخدام + تحقق sha256 (على جانب التطبيق)
            if (!installed(app)) {
                val dir = artexBase(app).apply { mkdirs() }
                val zip = File(dir, ZIP_NAME)
                if (!zip.isFile || sha256(zip) != ZIP_SHA256) {
                    zip.delete()
                    progress = "⬇️ تنزيل ARTEX $VERSION (≈18MB)…"
                    download(ZIP_URL, zip) { done, total ->
                        progress = if (total > 0) "⬇️ تنزيل ARTEX ${done * 100 / total}%" else "⬇️ تنزيل ARTEX ${done / 1024} KB"
                    }
                }
                if (sha256(zip) != ZIP_SHA256) {
                    zip.delete()
                    return "❌ فشل التحقق من بصمة ملف ARTEX (sha256). أعد المحاولة."
                }
                progress = "📦 فك ARTEX وتجهيزه…"
                val un = TermuxEnv.run(
                    app,
                    "cd \$HOME/artex && rm -rf $DIR_NAME && unzip -o -q $ZIP_NAME && " +
                        "chmod +x $DIR_NAME/artex $DIR_NAME/start.sh && $DIR_NAME/artex --version 2>&1 | head -3",
                    300, home
                )
                if (!un.ok || !installed(app)) {
                    return "❌ فشل فك ARTEX (exit ${un.exitCode}):\n" + un.output.takeLast(2500)
                }
            }

            // تهيئة القاعدة خطوة مستقلة: تحت proot قد تستغرق دقائق طويلة، وكانت تُقطع
            // بمهلة التشغيل (3 دقائق) فتبقى قاعدة ناقصة في كل محاولة.
            val initScript = """
                export PATH="${'$'}PREFIX/bin:${'$'}PATH"
                PGDATA="${'$'}PREFIX/var/lib/postgresql"
                [ -s "${'$'}PGDATA/global/pg_control" ] && exit 0
                if [ -f "${'$'}PGDATA/PG_VERSION" ]; then
                  rm -rf "${'$'}PGDATA.broken"
                  mv "${'$'}PGDATA" "${'$'}PGDATA.broken"
                fi
                rm -rf "${'$'}PGDATA"
                [ -d "${'$'}PREFIX/var/lib" ] || mkdir -p "${'$'}PREFIX/var/lib"
                mkdir -m 700 "${'$'}PGDATA" || { echo "PGDATA_MKDIR_FAILED"; exit 24; }
                initdb -D "${'$'}PGDATA" --no-locale --encoding=UTF8 --no-sync \
                  -c max_connections=20 -c shared_buffers=16MB 2>&1 || exit 21
                [ -s "${'$'}PGDATA/global/pg_control" ] || exit 25
            """.trimIndent()
            progress = "🗄️ تهيئة قاعدة البيانات (أول مرة، قد تستغرق عدة دقائق)…"
            // stallSec: تعليق صامت في initdb (مشكلة shared memory) يُكتشف خلال 4 دقائق
            // بدل انتظار 20 دقيقة كاملة كما كان يحدث.
            val init = TermuxEnv.run(app, initScript, 900, home, stallSec = 240) { line ->
                if (line.isNotBlank()) progress = "🗄️ initdb: " + line.take(200)
            }
            if (!init.ok) {
                val why = when {
                    init.timedOut -> "توقف بلا مخرجات (تعليق)"
                    else -> "exit ${init.exitCode}"
                }
                return "❌ فشلت تهيئة قاعدة البيانات ($why):\n" + init.output.takeLast(2000) +
                    "\n\nإن توقفت عند سطر shared memory فالمشكلة في محاكاة SysV IPC داخل proot. " +
                    "جرّب «وضع التشغيل ← Termux الخارجي» ثم أعد المحاولة."
            }

            // 3) تشغيل PostgreSQL ثم ARTEX في عملية Termux واحدة تبقى حية طالما ARTEX يعمل
            val env = llmEnv(prefs)
            val envLines = env.joinToString("\n") { (k, v) -> "export $k=${q(v)}" }
            // أسطر STEP تحدد المرحلة التي توقف عندها التشغيل إن تعلّق بلا خطأ.
            val script = """
                export PATH="${'$'}PREFIX/bin:${'$'}PATH"
                PGDATA="${'$'}PREFIX/var/lib/postgresql"
                mkdir -p "${'$'}PREFIX/var/log" "${'$'}HOME/artex/data"
                : > "${'$'}PREFIX/var/log/postgresql.log"
                echo "STEP 2: pg_ctl start"
                pg_ctl -D "${'$'}PGDATA" -l "${'$'}PREFIX/var/log/postgresql.log" -w start >/dev/null 2>&1 || {
                  # قفل قديم من تشغيل أُنهي بالقوة يمنع البدء في كل محاولة تالية.
                  rm -f "${'$'}PGDATA/postmaster.pid"
                  pg_ctl -D "${'$'}PGDATA" -l "${'$'}PREFIX/var/log/postgresql.log" -w start >/dev/null 2>&1 || {
                    echo "PG_START_FAILED"; tail -20 "${'$'}PREFIX/var/log/postgresql.log"; exit 22;
                  }
                }
                echo "STEP 3: psql role"
                psql -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname='artex'" | grep -q 1 || createuser -s artex
                psql -d postgres -c "ALTER USER artex WITH PASSWORD 'artex123'" >/dev/null 2>&1
                echo "STEP 4: psql database"
                psql -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='artex'" | grep -q 1 || createdb -O artex artex
                export ARTEX_PG_HOST=127.0.0.1
                export ARTEX_PG_PORT=5432
                export ARTEX_PG_USER=artex
                export ARTEX_PG_PASSWORD=artex123
                export ARTEX_PG_DBNAME=artex
                export ARTEX_PG_SSLMODE=disable
                export SSL_CERT_FILE="${'$'}PREFIX/etc/tls/cert.pem"
                export ARTEX_SANDBOX=off
                export ARTEX_ALLOW_UNISOLATED=1
                $envLines
                cd "${'$'}HOME/artex/$DIR_NAME" || exit 23
                echo "STEP 5: artex"
                ./artex -addr 127.0.0.1:8787 -data "${'$'}HOME/artex/data" &
                echo ${'$'}! > "${'$'}HOME/artex/artex.pid"
                wait ${'$'}!
            """.trimIndent()
            setupToken = ""
            tail.clear()
            progress = "🚀 تشغيل PostgreSQL و ARTEX…"
            val process = TermuxEnv.start(app, script, home)
            server = process
            val logReader = thread(name = "artex-log", isDaemon = true) {
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            tail.add(line.take(300))
                            while (tail.size > 100) tail.poll()
                            Regex("Setup token for the /setup page:\\s*(\\S+)").find(line)?.let { setupToken = it.groupValues[1] }
                        }
                    }
                }
            }
            val deadline = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < deadline) {
                if (isRunning()) {
                    Thread.sleep(400) // فرصة لوصول سطر رمز الإعداد في السجل
                    progress = "✅ ARTEX يعمل"
                    return buildString {
                        append("✅ ARTEX يعمل على $URL_BASE/")
                        if (setupToken.isNotBlank()) {
                            append("\n• رمز الإعداد الأول: $setupToken")
                            append("\n• افتح اللوحة في المتصفح ثم أدخل الرمز وكلمة سر (12 حرفاً على الأقل).")
                        } else {
                            append("\n• إن كانت هذه أول مرة افتح اللوحة وأكمل الإعداد.")
                        }
                        if (env.isNotEmpty()) {
                            append("\n• النموذج: مربوط بمزود LionAI النشط (${env.firstOrNull { it.first == "ARTEX_LLM_MODEL" }?.second.orEmpty()}).")
                        } else {
                            append("\n• لم أجد مزوداً متوافقاً مع OpenAI في إعدادات LionAI؛ اربط النموذج من إعدادات ARTEX داخل اللوحة.")
                        }
                        append("\n• للإيقاف وتحرير الذاكرة: artex_stop.")
                    }
                }
                if (!process.isAlive) {
                    server = null
                    logReader.join(2000) // حتى لا تضيع أسطر الخطأ الأخيرة
                    return "❌ توقف ARTEX قبل أن يصبح جاهزاً (exit ${runCatching { process.exitValue() }.getOrNull()}):\n" +
                        tail.joinToString("\n").takeLast(2500)
                }
                Thread.sleep(500)
            }
            // ننسخ السجل قبل الإيقاف: stopInternal يمسحه.
            val lastLog = tail.joinToString("\n").takeLast(2500)
            stopInternal(app)
            return "⚠️ لم يستجب ARTEX خلال 3 دقائق؛ أوقفته لتحرير الذاكرة. آخر السجل:\n" + lastLog
        } catch (e: Exception) {
            stopInternal(app)
            return "❌ تعذر تشغيل ARTEX: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    @Synchronized
    fun stopReport(context: Context): String {
        val app = context.applicationContext
        if (external(SecurePrefs.get(app))) {
            val sent = ArtexExternal.stop(app)
            setupToken = ""
            progress = ""
            Thread.sleep(3000)
            return if (!sent.startsWith("✅")) sent
            else if (isRunning()) "⚠️ أُرسل أمر الإيقاف لكن ARTEX ما زال يرد."
            else "✅ أُوقف ARTEX في Termux الخارجي."
        }
        val res = stopInternal(app)
        return if (isRunning()) {
            "⚠️ أُرسل أمر الإيقاف لكن ARTEX ما زال يرد على $URL_BASE. أعد المحاولة."
        } else {
            "✅ أُوقف ARTEX و PostgreSQL وتحررت الذاكرة." +
                if (!res.ok && res.output.isNotBlank()) "\n" + res.output.takeLast(500) else ""
        }
    }

    private fun stopInternal(context: Context): ShellResult {
        val app = context.applicationContext
        val res = if (TermuxEnv.ready(app)) {
            TermuxEnv.run(
                app,
                """
                    export PATH="${'$'}PREFIX/bin:${'$'}PATH"
                    PGDATA="${'$'}PREFIX/var/lib/postgresql"
                    if [ -f "${'$'}HOME/artex/artex.pid" ]; then kill "${'$'}(cat "${'$'}HOME/artex/artex.pid")" 2>/dev/null || true; fi
                    pg_ctl -D "${'$'}PGDATA" stop -m fast >/dev/null 2>&1 || true
                    rm -f "${'$'}HOME/artex/artex.pid"
                    echo stopped
                """.trimIndent(),
                60, TermuxEnv.home(app)
            )
        } else ShellResult(true, "Termux غير مثبّتة", 0, 0)
        server?.destroy()
        server = null
        setupToken = ""
        tail.clear()
        progress = ""
        Thread.sleep(800)
        return res
    }

    // ───────────── التنزيل والتحقق ─────────────

    private fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 90_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "LionAI-ArtexInstaller")
        if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode} أثناء تنزيل ARTEX")
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            FileOutputStream(dest).use { out ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                var lastReport = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (done - lastReport >= 512 * 1024) {
                        lastReport = done
                        onProgress(done, total)
                    }
                }
                onProgress(done, total)
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
