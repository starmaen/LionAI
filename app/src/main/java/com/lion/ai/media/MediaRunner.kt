package com.lion.ai.media

import android.content.Context
import com.lion.ai.tools.FileTools
import com.lion.ai.tools.ShellResult
import com.lion.ai.tools.ShellTools
import java.io.File

/**
 * مُنفّذ الوسائط: يربط أوامر [MediaOps] النقية بالصدفة المحصورة في [ShellTools] وبمساحة العمل.
 *
 * كل تنزيل/تحويل/استخراج يمرّ من هنا، فيُضمن: المسار داخل مساحة العمل، الأداة تُثبَّت تلقائياً،
 * النتيجة تُسجَّل في المكتبة، والأخطاء تُترجم إلى رسالة عربية قابلة للتنفيذ.
 */
object MediaRunner {

    const val FFMPEG = "ffmpeg"
    const val FFPROBE = "ffprobe"
    const val YTDLP = "yt-dlp"

    /** مجلد الوسائط داخل مساحة العمل. */
    fun outputDir(context: Context): File = File(FileTools.root(context), "media").apply { mkdirs() }

    fun workspaceFile(context: Context, path: String): File = FileTools.file(context, path)

    fun has(context: Context, tool: String): Boolean = ShellTools.available(context, tool)

    /** الأداة موجودة وتعمل فعلاً (اختبار إصدار سريع بدل فحص وجود الملف فقط). */
    fun works(context: Context, tool: String): Boolean {
        if (!has(context, tool)) return false
        val flag = if (tool == YTDLP) "--version" else "-version"
        return runCatching { shell(context, "${tool.trim().lowercase()} $flag", 25).ok }.getOrDefault(false)
    }

    /** حالة الأدوات الثلاث: (الاسم، جاهزة وتعمل؟، رسالة). */
    fun status(context: Context): List<Triple<String, Boolean, String>> = listOf(
        Triple(FFMPEG, works(context, FFMPEG), "تحويل/ضغط/قص/استخراج الصوت"),
        Triple(FFPROBE, works(context, FFPROBE) || works(context, FFMPEG), "معلومات الوسائط (يأتي مع ffmpeg)"),
        Triple(YTDLP, works(context, YTDLP), "تنزيل يوتيوب والصوت")
    )

    /** مثبّتة بالفعل أو تُثبَّت الآن. */
    fun ensure(context: Context, tool: String, timeoutSec: Int = 600): Boolean {
        if (tool == FFPROBE) return ensure(context, FFMPEG, timeoutSec)
        if (works(context, tool)) return true
        return install(context, tool, timeoutSec)
    }

    /** ترقية yt-dlp عبر pip (نسخة Alpine قد تتخلف عن تغييرات يوتيوب فيرفض التنزيل). */
    fun upgradeYtDlp(context: Context, timeoutSec: Int = 300): Boolean {
        if (!has(context, "pip") && !has(context, "pip3")) ShellTools.install(context, "python", 600)
        val pip = when {
            has(context, "pip") -> "pip"
            has(context, "pip3") -> "pip3"
            else -> return false
        }
        val result = shell(context, "$pip install --break-system-packages -U 'yt-dlp[default]'", timeoutSec)
        return result.ok
    }

    fun install(context: Context, tool: String, timeoutSec: Int = 600): Boolean {
        val name = tool.trim().lowercase()
        return when (name) {
            FFMPEG, FFPROBE -> ShellTools.install(context, FFMPEG, timeoutSec).ok
            YTDLP -> {
                if (has(context, YTDLP) && works(context, YTDLP)) true
                else {
                    val sys = ShellTools.install(context, "yt-dlp", timeoutSec.coerceAtLeast(900))
                    if (sys.ok && works(context, YTDLP)) true
                    else upgradeYtDlp(context, timeoutSec.coerceAtLeast(300)) && works(context, YTDLP)
                }
            }
            else -> false
        }
    }

    fun installAll(context: Context, onProgress: (String) -> Unit = {}): String = buildString {
        listOf(FFMPEG, YTDLP).forEach { tool ->
            onProgress(tool)
            if (works(context, tool)) {
                append("✅ $tool مثبتة وتعمل.\n")
            } else {
                val ok = install(context, tool)
                append(if (ok) "✅ ثُبّتت $tool.\n" else "❌ فشل تثبيت $tool — جرّب من أدوات المطوّر أو لاحقاً.\n")
            }
        }
    }.trim()

    private fun shell(context: Context, command: String, timeoutSec: Int): ShellResult =
        ShellTools.exec(context, command, timeoutSec)

    /**
     * تشغيل أمر مع تثبيت تلقائي عند «command not found».
     * [needs] اسم الأداة المطلوبة (ffmpeg/yt-dlp) أو "" إذا كان الأمر بلا أدوات.
     */
    fun run(context: Context, command: String, needs: String = "", timeoutSec: Int = 300): ShellResult {
        if (needs.isNotBlank() && !ensure(context, needs, timeoutSec.coerceAtLeast(420))) {
            return ShellResult(false, "❌ لم تُثبَّت «$needs». " + MediaOps.missingToolHint(needs), 127, 0)
        }
        val first = shell(context, command, timeoutSec)
        if (first.ok) return first
        if (needs.isNotBlank() && MediaOps.looksMissingTool(first.output, needs)) {
            if (ensure(context, needs, timeoutSec.coerceAtLeast(480))) {
                return shell(context, command, timeoutSec)
            }
        }
        return first
    }

    /** مسار إخراج جديد داخل media/ لا يصطدم بملف موجود. */
    fun uniqueOutput(context: Context, baseName: String, extension: String): File {
        val dir = outputDir(context)
        val cleanBase = MediaOps.safeName(baseName, "media").substringBeforeLast('.')
        var candidate = File(dir, "$cleanBase.$extension")
        var index = 2
        while (candidate.exists()) {
            candidate = File(dir, "$cleanBase-$index.$extension")
            index++
        }
        return candidate
    }

    /** المسار النسبي لمساحة العمل (كما تحفظه المكتبة). */
    fun relative(context: Context, file: File): String = runCatching { FileTools.relative(context, file) }.getOrDefault(file.name)

    /**
     * تنزيل رابط مباشر (ليس يوتيوب) داخل media/.
     * أولاً curl (أسرع مع إعادة المحاولات)، وإن فشل أو غابت الصدفة نستخدم مُنزِّل التطبيق
     * [com.lion.ai.data.MediaDownloader] (مُحيل متصفح + كوكيز + تحويلات) — كان التنزيل
     * يفشل بصمت عند غياب curl أو رفض الخادم لأمر الطرفية («تنزيل الفيديو لا يعمل»). 
     * وصفحات HTML التالفة تُرفض بدل حفظها كملف وسائط معطوب.
     */
    fun download(context: Context, url: String, nameHint: String = ""): File? {
        val ext = MediaLinks.extensionOf(url).ifBlank { "bin" }
        val base = nameHint.ifBlank { url.substringAfterLast('/').substringBefore('?') }.ifBlank { "download" }
        val target = uniqueOutput(context, base, ext)
        val result = runCatching {
            shell(
                context,
                "curl -L --fail --max-time 900 --retry 2 -A " + MediaOps.quote(BROWSER_UA) +
                    " -o " + MediaOps.quote(target.absolutePath) + " " + MediaOps.quote(url),
                960
            )
        }.getOrNull()
        if (result != null && result.ok && target.length() > 0 && !looksLikeHtml(target)) return target
        runCatching { target.delete() }
        val viaApp = runCatching { com.lion.ai.data.MediaDownloader.toWorkspace(context, url) }.getOrNull()
        if (viaApp != null && looksLikeHtml(viaApp)) {
            runCatching { viaApp.delete() }
            return null
        }
        return viaApp
    }

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** أول بايتات تلمّح لصفحة HTML؟ (خطأ خادم/جدار تسجيل دخول محفوظ بامتداد وسائط) */
    private fun looksLikeHtml(file: File): Boolean = runCatching {
        val head = file.inputStream().use { input ->
            val buffer = ByteArray(256)
            val n = input.read(buffer)
            if (n <= 0) "" else String(buffer, 0, n, Charsets.ISO_8859_1).lowercase()
        }
        head.contains("<!doctype html") || head.contains("<html")
    }.getOrDefault(false)

    /** آخر مخرج من yt-dlp (لعرض السبب الحقيقي عند الفشل بدل «الأداة غير مثبتة»). */
    @Volatile var lastYtDlpOutput: String = ""
        private set

    /** يحفظ مخرج yt-dlp لمسارات تنزيل خارج هذا الملف. */
    fun noteYtDlp(output: String) {
        lastYtDlpOutput = output.trim().takeLast(2000)
    }

    /** تنزيل من يوتيوب/استضافة عبر yt-dlp. */
    fun fetchWithYtDlp(context: Context, url: String, audioOnly: Boolean, format: String = ""): File? =
        fetchManyWithYtDlp(context, url, audioOnly, format).lastOrNull()

    /**
     * مثل [fetchWithYtDlp] لكنه ينزّل كل ما أنشأه الأمر (فيديو مفرد أو قائمة تشغيل كاملة)
     * ويدعم مجلداً فرعياً داخل media/ لتنظيم الدفعات.
     */
    fun fetchManyWithYtDlp(
        context: Context,
        url: String,
        audioOnly: Boolean,
        format: String = "",
        subdir: String = "",
        playlist: Boolean = false,
        maxItems: Int = 0
    ): List<File> {
        val dir = if (subdir.isBlank()) outputDir(context)
        else File(FileTools.root(context), subdir.trim().trimStart('/')).apply { mkdirs() }
        val ext = MediaOps.extensionFor(format.ifBlank { if (audioOnly) "mp3" else "mp4" }, if (audioOnly) "mp3" else "mp4")
        val template = File(dir, "%(title).80B.%(ext)s").absolutePath
        val command = MediaOps.ytDlpCommand(url, template, audioOnly, format, playlist, maxItems)
        val before = dir.listFiles()?.associate { it.name to it.lastModified() }.orEmpty()
        val started = System.currentTimeMillis() - 2000L
        fun freshFiles(): List<File> = dir.listFiles().orEmpty().filter { f ->
            f.isFile && f.length() > 0 && (before[f.name] != f.lastModified() || f.lastModified() >= started)
        }.filter { it.extension.lowercase() != "part" && it.extension.lowercase() != "ytdl" }
        var result = run(context, command, YTDLP, 900)
        var created = freshFiles()
        if (!result.ok && created.isEmpty()) {
            // نسخة Alpine من yt-dlp قد تتخلف عن يوتيوب: رقِّها ثم أعد المحاولة مرة واحدة.
            val firstOut = result.output
            val upgraded = runCatching { upgradeYtDlp(context, 300) }.getOrDefault(false)
            if (upgraded) {
                result = run(context, command, YTDLP, 900)
                created = freshFiles()
            }
            lastYtDlpOutput = (firstOut + if (upgraded) "\n--- بعد ترقية yt-dlp ---\n" + result.output else "")
                .trim().takeLast(2000)
        } else {
            lastYtDlpOutput = result.output.trim().takeLast(2000)
        }
        val preferred = created.filter { it.extension.lowercase() == ext }
        return (if (preferred.isNotEmpty()) preferred else created).sortedBy { it.lastModified() }
    }

    fun forgetStream(url: String) {
        streamCache.remove(url)
        goodAttempt = (goodAttempt + 1) % YouTubeStreams.ATTEMPTS.size
    }

    /**
     * رابط بث مباشر لفيديو يوتيوب عبر yt-dlp لتشغيله بـExoPlayer (حجم قابل للتحكم، خلفية، بلا WebView).
     * يجرّب صيغاً متعددة ثم يعيد المحاولة بمشغّل جافاسكربت node؛ يعيد null عند الفشل مع سبب في [onStatus].
     */
    fun resolveStream(context: Context, url: String, onStatus: (String) -> Unit = {}): String? {
        streamCache[url]?.let { (link, at) -> if (System.currentTimeMillis() - at < STREAM_TTL_MS) return link }
        onStatus("جارٍ تجهيز أداة التشغيل…")
        if (!ensure(context, YTDLP, 900)) {
            onStatus("تعذّر تثبيت yt-dlp — تحقق من الشبكة وفعّل بيئة Linux من أدوات المطوّر.")
            return null
        }
        onStatus("جارٍ استخراج رابط البث…")
        var last = ""
        // كل المحاولات ضمن ميزانية واحدة؛ آخر محاولة نجحت تُجرَّب أولاً.
        fun attemptAll(label: String, budgetMs: Long): String? {
            onStatus(label)
            val deadline = System.currentTimeMillis() + budgetMs
            val count = YouTubeStreams.ATTEMPTS.size
            for (step in 0 until count) {
                val left = ((deadline - System.currentTimeMillis()) / 1000).toInt()
                if (left < 5) break
                val index = (goodAttempt + step) % count
                val extra = YouTubeStreams.ATTEMPTS[index]
                // node وسكربت الحل من GitHub مطلوبان فقط لمحاولات فك تحديات جافاسكربت؛
                // لا نثبّت node قبل المحاولة الأولى (android_vr تعمل بدونه).
                if (YouTubeStreams.needsJs(extra) && !has(context, "node")) {
                    onStatus("جارٍ تثبيت مشغّل جافاسكربت…")
                    ShellTools.install(context, "node", 900)
                }
                val result = shell(
                    context,
                    YouTubeStreams.command(extra, MediaOps.quote(url)),
                    minOf(ATTEMPT_SEC, left)
                )
                val line = YouTubeStreams.pickUrl(result.output)
                if (result.ok && line != null) {
                    goodAttempt = index
                    streamCache[url] = line to System.currentTimeMillis()
                    return line
                }
                last = result.output.trim().takeLast(160)
            }
            return null
        }
        attemptAll("جارٍ استخراج رابط البث…", RESOLVE_BUDGET_MS)?.let { return it }
        // السبب الغالب نسخة yt-dlp قديمة: حدّثها الآن ثم أعد كل المحاولات، لا الأولى فقط.
        if (shouldUpgrade()) {
            onStatus("أداة التشغيل قديمة — أحدّثها الآن (مرة واحدة، قد تستغرق دقائق)…")
            if (runCatching { upgradeYtDlp(context, 300) }.getOrDefault(false)) {
                attemptAll("جارٍ استخراج رابط البث بالأداة المحدَّثة…", RESOLVE_BUDGET_MS)?.let { return it }
            }
        }
        onStatus(
            "تعذّر استخراج البث. أعد المحاولة أو افتح في يوتيوب." +
                if (last.isNotBlank()) "\n$last" else ""
        )
        return null
    }

    /**
     * رابط بث صوتي لصفحة ساوند كلاود عبر yt-dlp (عادة HLS صوتي). يشغّله ExoPlayer مباشرة
     * بدل الاعتماد على مشغّل الويب المضمّن الذي قد لا يعمل داخل WebView.
     */
    fun resolveSoundCloud(context: Context, url: String, onStatus: (String) -> Unit = {}): String? {
        streamCache[url]?.let { (link, at) -> if (System.currentTimeMillis() - at < STREAM_TTL_MS) return link }
        onStatus("جارٍ تجهيز رابط التشغيل…")
        if (!ensure(context, YTDLP, 900)) {
            onStatus("تعذّر تثبيت yt-dlp — تحقق من الشبكة.")
            return null
        }
        onStatus("جارٍ استخراج رابط الصوت…")
        val command = "yt-dlp -g --no-warnings --no-playlist --no-progress -f 'bestaudio/best' " + MediaOps.quote(url)
        var result = shell(context, command, 45)
        var link = YouTubeStreams.pickUrl(result.output)
        if (!result.ok || link == null) {
            lastYtDlpOutput = result.output.trim().takeLast(2000)
            if (runCatching { upgradeYtDlp(context, 300) }.getOrDefault(false)) {
                onStatus("جارٍ استخراج رابط الصوت بالأداة المحدَّثة…")
                result = shell(context, command, 60)
                link = YouTubeStreams.pickUrl(result.output)
            }
        }
        if (result.ok && link != null) {
            streamCache[url] = link to System.currentTimeMillis()
            return link
        }
        lastYtDlpOutput = result.output.trim().takeLast(2000)
        onStatus(
            "تعذّر استخراج بث ساوند كلاود." +
                if (lastYtDlpOutput.isNotBlank()) "\n" + lastYtDlpOutput.takeLast(160) else ""
        )
        return null
    }

    private const val STREAM_TTL_MS = 10 * 60_000L
    private const val RESOLVE_BUDGET_MS = 90_000L
    private const val ATTEMPT_SEC = 40
    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    @Volatile private var goodAttempt = 0
    @Volatile private var lastUpgradeAt = 0L

    /** ترقية yt-dlp مرة واحدة كل 10 دقائق كحد أقصى (لا تتكرر مع كل محاولة تشغيل). */
    @Synchronized private fun shouldUpgrade(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastUpgradeAt < 10 * 60_000L) return false
        lastUpgradeAt = now
        return true
    }

    /** ymDlp: معلومات فيديو بلا تنزيل (JSON). */
    fun youtubeInfo(context: Context, url: String): String {
        val result = run(context, "yt-dlp --no-warnings --no-playlist --dump-single-json " + MediaOps.quote(url), YTDLP, 180)
        return if (result.ok) result.output else ""
    }

    /** ffprobe ثم مترجم النظام كاحتياط. */
    fun info(context: Context, path: String): Map<String, String> {
        val abs = FileTools.file(context, path).absolutePath
        if (!File(abs).exists()) return emptyMap()
        if (ensure(context, FFPROBE, 300)) {
            val result = shell(context, MediaOps.probeCommand(abs), 120)
            val parsed = MediaOps.parseProbe(result.output)
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyMap()
    }

    /** فحص وجود الملف والتأكد أن الحجم > 0 بعد أمر ناجح. */
    fun verifyOutput(file: File?): Boolean = file != null && file.isFile && file.length() > 0

    const val NO_TOOL_HINT =
        "لا تتوفر أدوات الوسائط بعد. تُثبَّت تلقائياً عند أول طلب (ffmpeg للتحويل، yt-dlp لتنزيل يوتيوب) — يُفضّل شبكة مستقرة."
}
