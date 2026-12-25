package com.lion.ai.data

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.MediaRunner
import com.lion.ai.tools.FileTools
import java.io.File

/**
 * تنزيل ومشاركة أي وسيط معروض في الدردشة (صورة/صوت/فيديو/يوتيوب/ملف محلي).
 *
 * لماذا طبقة مستقلة: البطاقات كانت تجلب كل رابط إلى مساحة العمل ثم تنسخه، فيتضاعف حجم
 * الفيديو الكبير ويطول الانتظار. الآن:
 *  - رابط HTTP مباشر ← [DownloadManager] (تنزيل متوازٍ في الخلفية، استئناف، اسم حقيقي،
 *    وإشعار تقدّم) في Download/LionAI.
 *  - يوتيوب ← yt-dlp كما كان (هو الطريق الوحيد لملف حقيقي).
 *  - محلي (file:// أو مسار مكتبة) ← نسخ مباشر إلى Download/LionAI.
 * والمشاركة تعرض خيارات صريحة: مشاركة الملف (ورقة مشاركة أندرويد لكل التطبيقات) أو
 * مشاركة الرابط/نسخه فوراً بلا انتظار تنزيل.
 *
 * كل الدوال هنا حاجبة (شبكة/قرص): تُستدعى من Dispatchers.IO.
 */
object MediaTransfer {

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    sealed interface Result {
        val message: String

        data class Started(override val message: String) : Result
        data class Done(override val message: String) : Result
        data class Failed(override val message: String) : Result
    }

    /**
     * اسم ملف صالح من الرابط: من المسار أولاً، ثم النوع، وإلا اسم زمني.
     * يمنع أسماء بلا امتداد فتظهر في المعرض كملف مجهول.
     */
    fun fileNameFor(url: String, mime: String? = null): String {
        val guessed = runCatching {
            URLUtil.guessFileName(url, null, mime).substringBefore('?').substringBefore('#')
        }.getOrDefault("")
        val clean = guessed.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        val ext = clean.substringAfterLast('.', "").lowercase()
        if (clean.isNotBlank() && ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) return clean.take(120)
        val fallbackExt = MediaStash.extensionFor(mime.orEmpty()).takeIf { it != "bin" }
            ?: MediaLinks.extensionOf(url).takeIf { it.length in 2..5 }
            ?: "bin"
        return "media-${System.currentTimeMillis()}.$fallbackExt"
    }

    /** تنزيل إلى Download/LionAI مع أفضل طريق لكل نوع. */
    fun download(context: Context, source: String): Result {
        val resolved = MediaPaths.resolve(context, source)
        val ref = MediaLinks.classify(resolved)
        return try {
            when {
                resolved.startsWith("file://") -> {
                    val file = File(Uri.parse(resolved).path.orEmpty())
                    if (!file.isFile) Result.Failed("الملف غير موجود")
                    else save(context, file)
                }
                ref?.needsEmbed == true || MediaLinks.soundCloudEmbed(resolved) != null -> {
                    val sound = MediaLinks.soundCloudEmbed(resolved) != null
                    val file = MediaRunner.fetchWithYtDlp(context, resolved, audioOnly = sound)
                    if (file != null) save(context, file) else Result.Failed("تعذّر التنزيل — تحقّق من الشبكة وحاول مجدداً")
                }
                resolved.startsWith("http://") || resolved.startsWith("https://") ->
                    enqueue(context, resolved) ?: fallbackDownload(context, resolved)
                else -> {
                    // مسار نسبي في مساحة العمل (media/song.mp3) لم يُحلّ إلى file://.
                    val file = runCatching { FileTools.file(context, resolved) }.getOrNull()
                    if (file != null && file.isFile) save(context, file) else Result.Failed("تعذّر تحديد الملف المطلوب")
                }
            }
        } catch (e: Exception) {
            Result.Failed(e.message?.take(120)?.ifBlank { null } ?: "تعذّر التنزيل")
        }
    }

    /** تنسخ ملفاً موجوداً إلى Download/LionAI. */
    private fun save(context: Context, file: File): Result {
        val saved = FileDelivery.saveFile(context, file)
        return if (saved != null) Result.Done("حُفظ في $saved") else Result.Failed("تعذّر الحفظ على ذاكرة الهاتف")
    }

    /** تنزيل مباشر في مدير التنزيلات: أسرع للفيديو الكبير ويظهر تقدّمه في الإشعارات. */
    private fun enqueue(context: Context, url: String): Result? = runCatching {
        val name = uniquePublicName(fileNameFor(url))
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(name)
            setDescription("Lion AI — Download/LionAI")
            setMimeType(FileDelivery.mime(name))
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "LionAI/$name")
            addRequestHeader("User-Agent", BROWSER_UA)
            CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
            allowScanningByMediaScanner()
        }
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.enqueue(request)
        Result.Started("بدأ التنزيل: Download/LionAI/$name")
    }.getOrNull()

    /** احتياط عند رفض مدير التنزيلات (رابط بترويسات خاصة): جلب ثم حفظ داخل التطبيق. */
    private fun fallbackDownload(context: Context, url: String): Result {
        val file = MediaDownloader.toWorkspace(context, url)
            ?: return Result.Failed("تعذّر تنزيل الرابط — قد يكون محمياً أو غير متاح")
        return save(context, file)
    }

    private fun uniquePublicName(name: String): String {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "LionAI")
        var candidate = name
        var index = 2
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        while (File(dir, candidate).exists() && index < 100) {
            candidate = if (ext.isBlank()) "$base-$index" else "$base-$index.$ext"
            index++
        }
        return candidate
    }

    /** يجهّز نسخة محلية للمشاركة كملف (شبكة/قرص). */
    fun prepareForShare(context: Context, source: String): File? {
        val resolved = MediaPaths.resolve(context, source)
        val ref = MediaLinks.classify(resolved)
        return when {
            resolved.startsWith("file://") -> File(Uri.parse(resolved).path.orEmpty()).takeIf { it.isFile }
            ref?.needsEmbed == true -> MediaRunner.fetchWithYtDlp(context, resolved, audioOnly = false)
            resolved.startsWith("http://") || resolved.startsWith("https://") ->
                MediaDownloader.toWorkspace(context, resolved)
            else -> runCatching { FileTools.file(context, resolved) }.getOrNull()?.takeIf { it.isFile }
        }
    }

    /** مشاركة الملف عبر ورقة مشاركة أندرويد (واتساب/تيليجرام/البريد وكل التطبيقات). */
    fun shareFile(context: Context, source: String): Result {
        val resolved = MediaPaths.resolve(context, source)
        if (MediaLinks.classify(resolved)?.needsEmbed == true) {
            // يوتيوب: مشاركة الرابط أسرع وأصح من تنزيل مئات الميغابايت للمشاركة.
            return if (shareLink(context, resolved)) Result.Done("فُتحت مشاركة الرابط") else Result.Failed("تعذّرت المشاركة")
        }
        val file = prepareForShare(context, source) ?: return Result.Failed("تعذّر تجهيز الملف للمشاركة")
        return if (FileDelivery.share(context, file)) Result.Done("فُتحت مشاركة الملف") else Result.Failed("تعذّرت المشاركة")
    }

    /** مشاركة الرابط كنص (يفتح واتساب/تيليجرام/رسائل وكل تطبيق). */
    fun shareLink(context: Context, source: String, title: String = ""): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, source)
            if (title.isNotBlank()) putExtra(Intent.EXTRA_TITLE, title)
        }
        context.startActivity(Intent.createChooser(send, "مشاركة الرابط").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /** رابط قابل للنسخ: رابط شبكي كما هو، وملف محلي كـ content:// صالح للتطبيقات. */
    fun shareableLink(context: Context, source: String): String {
        val resolved = MediaPaths.resolve(context, source)
        if (resolved.startsWith("http://") || resolved.startsWith("https://")) return resolved
        val file = when {
            resolved.startsWith("file://") -> File(Uri.parse(resolved).path.orEmpty())
            else -> runCatching { FileTools.file(context, resolved) }.getOrNull()
        }
        if (file != null && file.isFile) {
            FileDelivery.contentUri(context, file)?.let { return it }
            return file.absolutePath
        }
        return resolved
    }
}
