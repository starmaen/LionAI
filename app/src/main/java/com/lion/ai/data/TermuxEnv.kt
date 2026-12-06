package com.lion.ai.data
import android.content.Context
import android.system.Os
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lion.ai.tools.FileTools
import com.lion.ai.tools.ShellResult
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/** أرشيف bootstrap الرسمي لـ Termux (aarch64) كما تنشره termux-packages. */
data class TermuxBootstrap(val tag: String, val url: String, val sha256: String)

/** سطر من SYMLINKS.txt داخل الأرشيف بصيغة «الهدف←المسار». */
internal data class TermuxSymlink(val target: String, val path: String)

internal fun parseTermuxSymlink(line: String): TermuxSymlink? {
    val parts = line.trim().split('←')
    if (parts.size != 2) return null
    val target = parts[0]
    val path = parts[1].removePrefix("./")
    if (target.isEmpty() || path.isEmpty() || path.split('/').any { it == ".." }) return null
    return TermuxSymlink(target, path)
}

/** نفس قاعدة تطبيق Termux: هذه المسارات فقط تُمنح صلاحية التنفيذ. */
internal fun isTermuxExecutable(entryName: String): Boolean =
    entryName.startsWith("bin/") || entryName.startsWith("libexec") ||
        entryName.startsWith("lib/apt/apt-helper") || entryName.startsWith("lib/apt/methods")

/**
 * يختار أحدث إصدار bootstrap (apt.android-7) من قائمة إصدارات GitHub، مع بصمة sha256 من حقل digest،
 * وإن غاب فمن نص الإصدار. يعيد null إن لم يجد أرشيفاً بروابط https وبصمة كاملة.
 */
internal fun parseBootstrapRelease(json: String): TermuxBootstrap? {
    val releases = runCatching { JSONArray(json) }.getOrNull() ?: return null
    for (i in 0 until releases.length()) {
        val release = releases.optJSONObject(i) ?: continue
        val tag = release.optString("tag_name")
        val isAndroid7 = "apt.android-7" in tag || "apt-android-7" in tag
        if (!tag.startsWith("bootstrap-") || !isAndroid7) continue
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
        val assets = release.optJSONArray("assets") ?: continue
        for (j in 0 until assets.length()) {
            val asset = assets.optJSONObject(j) ?: continue
            if (asset.optString("name") != "bootstrap-aarch64.zip") continue
            val url = asset.optString("browser_download_url")
            val digest = asset.optString("digest").removePrefix("sha256:").lowercase()
            val sha = if (digest.length == 64) {
                digest
            } else {
                Regex("([0-9a-fA-F]{64})\\s+bootstrap-aarch64\\.zip")
                    .find(release.optString("body"))?.groupValues?.get(1)?.lowercase().orEmpty()
            }
            if (url.startsWith("https://") && sha.length == 64) return TermuxBootstrap(tag, url, sha)
        }
    }
    return null
}

/**
 * طبقة Termux الاختيارية: يثبّتها المستخدم من داخل التطبيق عند الحاجة، فلا تزيد حجم APK.
 *
 * Termux مبنية على بادئة ثابتة /data/data/com.termux/files/usr، ولذلك لا يعمل apt/pkg/dpkg خارج تطبيقها.
 * الحل: نفك الـbootstrap الرسمي داخل filesDir/termux/usr ثم نشغّله عبر proot نفسه الذي تستعمله بيئة Alpine،
 * مع ربط (bind) المجلد على البادئة المتوقعة؛ فترى الحزم المسار الذي بُنيت عليه وتعمل أدوات apt بلا تعديل.
 * مسار تجريبي: نجاحه على جهاز معيّن يُتحقق منه بزر «تشخيص» لا بالافتراض.
 */
object TermuxEnv {
    const val PREFIX_GUEST = "/data/data/com.termux/files/usr"
    const val HOME_GUEST = "/data/data/com.termux/files/home"
    private const val RELEASES_API = "https://api.github.com/repos/termux/termux-packages/releases?per_page=30"

    var installing by mutableStateOf(false)
        private set
    var progress by mutableStateOf("")
        private set
    var lastError by mutableStateOf("")
        private set

    fun base(context: Context): File = File(context.filesDir, "termux").apply { mkdirs() }
    fun prefix(context: Context): File = File(base(context), "usr")
    fun home(context: Context): File = File(base(context), "home")
    private fun marker(context: Context): File = File(base(context), ".installed")

    /** مثبّتة وجاهزة؟ تتطلب مكوّنات proot المضمّنة في APK (نفس متطلب بيئة Alpine). */
    fun ready(context: Context): Boolean =
        LinuxEnv.runtimeAvailable(context) && marker(context).isFile && File(prefix(context), "bin/dpkg").exists()

    fun version(context: Context): String =
        marker(context).takeIf { it.isFile }?.readText()?.trim().orEmpty()

    // ───────────── تشغيل الأوامر داخل Termux ─────────────

    private fun command(context: Context, script: String, hostCwd: File?): List<String> {
        val proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so").absolutePath
        val cwd = (hostCwd ?: FileTools.root(context)).absolutePath
        return listOf(
            proot, "--kill-on-exit", "--link2symlink",
            "-b", prefix(context).absolutePath + ":" + PREFIX_GUEST,
            "-b", home(context).absolutePath + ":" + HOME_GUEST,
            "-w", cwd,
            "$PREFIX_GUEST/bin/env", "-i",
            "HOME=$HOME_GUEST", "PREFIX=$PREFIX_GUEST", "TMPDIR=$PREFIX_GUEST/tmp",
            "PATH=$PREFIX_GUEST/bin", "LANG=en_US.UTF-8", "TERM=xterm-256color",
            "ANDROID_ROOT=/system", "ANDROID_DATA=/data",
            "$PREFIX_GUEST/bin/sh", "-c", script
        )
    }

    /** يبدأ عملية داخل Termux (stderr مدموج في stdout). */
    fun start(context: Context, script: String, hostCwd: File? = null): Process {
        File(prefix(context), "tmp").mkdirs()
        home(context).mkdirs()
        val tmp = File(base(context), "proot-tmp").apply { mkdirs() }
        val libDir = context.applicationInfo.nativeLibraryDir
        val builder = ProcessBuilder(command(context, script, hostCwd)).redirectErrorStream(true)
        builder.environment().putAll(prootProcessEnvironment(libDir))
        builder.environment()["PROOT_LOADER"] = File(libDir, "libproot-loader.so").absolutePath
        builder.environment()["PROOT_TMP_DIR"] = tmp.absolutePath
        builder.environment()["PROOT_NO_SECCOMP"] = "1"
        return builder.start()
    }

    fun run(
        context: Context,
        script: String,
        timeoutSec: Int = 120,
        hostCwd: File? = null,
        onLine: ((String) -> Unit)? = null
    ): ShellResult {
        val started = System.currentTimeMillis()
        return try {
            val process = start(context, script, hostCwd)
            val out = StringBuilder()
            val reader = thread(start = true, name = "lion-termux-reader") {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        synchronized(out) {
                            out.append(line).append('\n')
                            if (out.length > 40_000) out.delete(0, out.length - 30_000)
                        }
                        onLine?.invoke(line)
                    }
                }
            }
            val finished = process.waitFor(timeoutSec.coerceIn(5, 1800).toLong(), TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            reader.join(2000)
            val code = runCatching { process.exitValue() }.getOrDefault(if (finished) 1 else 124)
            val text = synchronized(out) { out.toString() }
            ShellResult(
                ok = finished && code == 0,
                output = if (text.isBlank()) "(لا مخرجات)" else text,
                exitCode = code,
                elapsedMs = System.currentTimeMillis() - started,
                timedOut = !finished
            )
        } catch (e: Exception) {
            ShellResult(false, "❌ تعذر التنفيذ: ${e.message ?: e.javaClass.simpleName}", 1, 0)
        }
    }

    /** فحص حقيقي: يطبع إصدارات apt وdpkg والبادئة، فيظهر خطأ الـlinker بدل رسالة عامة. */
    fun diagnose(context: Context): ShellResult {
        if (!ready(context)) return ShellResult(false, "Termux غير مثبّتة بعد.", 1, 0)
        val script = "echo PREFIX=\$PREFIX; uname -m; apt --version | head -1; dpkg --version | head -1; ls \$PREFIX/etc/apt"
        return run(context, script, 60)
    }

    /** ترقية حزم Termux المثبتة فقط (زر صريح، لا يُستدعى ضمنياً). */
    @Synchronized
    fun upgrade(context: Context): ShellResult {
        if (!ready(context)) return ShellResult(false, "ثبّت Termux أولاً.", 1, 0)
        return run(context, "apt update && apt upgrade -y", 1800)
    }

    // ───────────── التثبيت: جلب bootstrap + تحقق + فك + فحص ─────────────

    /** تثبيت متزامن (يُستدعى من خيط خلفي). يعيد سجلاً مقروءاً، ولا يترك علامة نجاح إن فشل apt. */
    @Synchronized
    fun installBlocking(context: Context): ShellResult {
        val started = System.currentTimeMillis()
        installing = true
        lastError = ""
        return try {
            val log = install(context.applicationContext)
            progress = "✅ Termux جاهزة"
            ShellResult(true, "✅ Termux جاهزة\n$log", 0, System.currentTimeMillis() - started)
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            progress = "❌ $lastError"
            ShellResult(false, "❌ $lastError", 1, System.currentTimeMillis() - started)
        } finally {
            installing = false
        }
    }

    private fun install(context: Context): String {
        val runtime = LinuxEnv.diagnoseRuntime(context)
        if (!runtime.ok) throw IllegalStateException("proot لا يعمل:\n" + runtime.output.takeLast(2000))
        val log = StringBuilder()
        progress = "جلب أحدث إصدار bootstrap من termux-packages…"
        val release = parseBootstrapRelease(httpText(RELEASES_API))
            ?: throw IllegalStateException("تعذر العثور على bootstrap-aarch64.zip (مع بصمة sha256) في إصدارات Termux")
        log.appendLine("الإصدار: ${release.tag}")
        val archive = File(base(context), "bootstrap.zip")
        download(release.url, archive) { done, total ->
            progress = if (total > 0) "⬇️ تنزيل Termux ${done * 100 / total}%" else "⬇️ تنزيل Termux ${done / 1024} KB"
        }
        progress = "🔐 التحقق من سلامة الملف…"
        if (sha256(archive) != release.sha256) {
            archive.delete()
            throw IllegalStateException("فشل التحقق من sha256 لأرشيف Termux")
        }
        val staging = File(base(context), "usr-staging")
        extract(archive, staging)
        archive.delete()
        prefix(context).deleteRecursively()
        if (!staging.renameTo(prefix(context))) throw IllegalStateException("تعذر نقل Termux إلى مكانها النهائي")
        File(prefix(context), "tmp").mkdirs()
        home(context).mkdirs()
        marker(context).writeText(release.tag)
        progress = "فحص apt وdpkg داخل proot…"
        val check = run(context, "apt --version | head -1 && dpkg --version | head -1", 90)
        log.appendLine(check.output)
        if (!check.ok) {
            marker(context).delete()
            throw IllegalStateException("apt لا يعمل داخل proot على هذا الجهاز (exit ${check.exitCode}):\n" + check.output.takeLast(3000))
        }
        return log.toString()
    }

    /** يحذف نظام Termux ويُبقي مجلد home (ملفات المستخدم). */
    fun remove(context: Context) {
        prefix(context).deleteRecursively()
        marker(context).delete()
        progress = ""
        lastError = ""
    }

    // ───────────── مساعدات الشبكة والملفات ─────────────

    private fun httpText(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "LionAI-TermuxInstaller")
        if (conn.responseCode !in 200..299) {
            val hint = if (conn.responseCode == 403) " (قد يكون تجاوز حد GitHub API؛ أعد المحاولة لاحقاً)" else ""
            throw IllegalStateException("HTTP ${conn.responseCode} من $url$hint")
        }
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode} أثناء التنزيل")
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
                    if (done - lastReport >= 256 * 1024) {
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

    /** يفك الأرشيف مع حماية Zip-Slip، ثم يُنشئ الروابط الرمزية المذكورة في SYMLINKS.txt. */
    private fun extract(archive: File, dest: File) {
        dest.deleteRecursively()
        dest.mkdirs()
        val destPath = dest.canonicalPath
        val links = mutableListOf<TermuxSymlink>()
        var count = 0
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "SYMLINKS.txt") {
                    zip.readBytes().decodeToString().lineSequence()
                        .mapNotNull { parseTermuxSymlink(it) }
                        .forEach { links += it }
                    continue
                }
                val target = File(dest, entry.name)
                if (!target.canonicalPath.startsWith(destPath + File.separator)) continue
                if (entry.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out -> zip.copyTo(out) }
                val mode = if (isTermuxExecutable(entry.name)) 0x1C0 else 0x180
                runCatching { Os.chmod(target.absolutePath, mode) }
                count++
                if (count % 200 == 0) progress = "📂 فك الملفات ($count)…"
            }
        }
        for (link in links) {
            val file = File(dest, link.path)
            file.parentFile?.mkdirs()
            file.delete()
            runCatching { Os.symlink(link.target, file.absolutePath) }
        }
    }
}
