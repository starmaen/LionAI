package com.lion.ai.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Toast
import com.lion.ai.tools.FileTools
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * تنزيل الوسائط (صور/صوت/فيديو) القادمة من المزودين:
 *  - [toWorkspace]: يجلب أي مصدر (http/https أو data: أو file://) إلى مساحة العمل (media/) ليُحفظ أو يُشارك.
 *  - [fromWeb]: يُستدعى من DownloadListener في WebView لحفظ ما تنتجه صفحات المزودين داخل Download/LionAI.
 * [toWorkspace] عملية شبكة/قرص متزامنة: تُستدعى من Dispatchers.IO فقط.
 *
 * إصلاح «تنزيل الفيديو لا ينزل ولا يُحمَّل»: كثير من خوادم الوسائط ترفض طلبات «LionAI/1.0» (403)
 * أو تحوّل عبر بروتوكول آخر لا يتبعه HttpURLConnection تلقائياً، وكان أي ملف يتجاوز 80MB يُحذف
 * بعد تنزيله كله. الآن: مُحيل متصفح حقيقي + كوكيز الجلسة + تتبّع تحويلات يدوي حتى 5 قفزات
 * + سقف 512MB يكفي للفيديو العادي.
 */
object MediaDownloader {
    private const val MAX_BYTES = 512L * 1024 * 1024
    private const val MAX_REDIRECTS = 5
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }

    /** يعيد true إذا عولج التنزيل داخل التطبيق، وfalse ليُفتح الرابط خارجياً كما كان. */
    fun fromWeb(context: Context, url: String, userAgent: String?, contentDisposition: String?, mime: String?): Boolean {
        return try {
            when {
                url.startsWith("data:") -> {
                    Thread {
                        val file = toWorkspace(context, url)
                        val saved = file?.let { FileDelivery.saveFile(context, it) }
                        toast(context, if (saved != null) "حُفظ في $saved" else "تعذّر حفظ الملف")
                    }.start()
                    true
                }
                url.startsWith("http://") || url.startsWith("https://") -> {
                    val name = URLUtil.guessFileName(url, contentDisposition, mime)
                    val request = DownloadManager.Request(Uri.parse(url))
                    if (!mime.isNullOrBlank()) request.setMimeType(mime)
                    CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
                    if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
                    request.setTitle(name)
                    request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "LionAI/$name")
                    val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    manager.enqueue(request)
                    toast(context, "بدأ التنزيل: Download/LionAI/$name")
                    true
                }
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    /** يجلب المصدر إلى <workspace>/media ويعيد الملف، أو null عند الفشل. */
    fun toWorkspace(context: Context, source: String): File? {
        val root = FileTools.root(context).toString()
        val dir = File(root, "media").apply { mkdirs() }
        return runCatching {
            when {
                source.startsWith("data:") -> fromDataUri(dir, source)
                source.startsWith("file://") -> {
                    val f = File(Uri.parse(source).path ?: return null)
                    // مساحة العمل والذاكرة المؤقتة فقط: لا نسخ لملفات التطبيق الخاصة.
                    f.takeIf { it.isFile && (isInside(it, File(root)) || isInside(it, context.cacheDir)) }
                }
                source.startsWith("http://") || source.startsWith("https://") -> download(dir, source)
                else -> null
            }
        }.getOrNull()
    }

    internal fun isInside(file: File, dir: File): Boolean =
        file.canonicalPath.startsWith(dir.canonicalPath + File.separator)

    private fun fromDataUri(dir: File, source: String): File? {
        val header = source.substringBefore(',')
        val payload = source.substringAfter(',', "")
        if (payload.isEmpty()) return null
        val mime = header.removePrefix("data:").substringBefore(';')
        val bytes = if (header.contains(";base64")) {
            Base64.decode(payload, Base64.DEFAULT)
        } else {
            URLDecoder.decode(payload, "UTF-8").toByteArray()
        }
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val ext = MediaStash.extensionFor(mime).takeIf { it != "bin" } ?: "bin"
        val out = File(dir, "media-${System.currentTimeMillis()}.$ext")
        out.writeBytes(bytes)
        return out
    }

    private fun download(dir: File, source: String): File? {
        // تتبّع التحويلات يدوياً: HttpURLConnection لا يعبر من http إلى https (وسائط كثيرة تحوّل هكذا).
        var current = source
        var redirects = 0
        while (true) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                CookieManager.getInstance().getCookie(current)?.let { setRequestProperty("Cookie", it) }
            }
            try {
                val code = conn.responseCode
                if (code in 301..308) {
                    val location = conn.getHeaderField("Location") ?: return null
                    conn.disconnect()
                    redirects++
                    if (redirects > MAX_REDIRECTS) return null
                    current = URL(URL(current), location).toString()
                    continue
                }
                if (code !in 200..299) return null
                if (conn.contentLengthLong > MAX_BYTES) return null
                // صفحة خطأ/جدار تسجيل دخول ليست وسيطاً: ارفض بدل حفظ ملف تالف بامتداد وسائط.
                if ((conn.contentType ?: "").contains("text/html")) return null
                val out = uniqueFile(dir, fileNameFor(current, conn.contentType))
                val ok = writeOrDelete(out) { conn.inputStream.use { input -> out.outputStream().use { o -> copyLimited(input, o) } } }
                if (!ok) {
                    out.delete()
                    return null
                }
                return out
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * اسم ملف حقيقي من الرابط (بدل media-<timestamp>): يساعد المستخدم أن يجد الملف في المعرض
     * أو تطبيق الملفات باسمه الصحيح، ويمنع امتداداً خاطئاً أو بلا امتداد.
     */
    internal fun fileNameFor(url: String, contentType: String?): String {
        val guessed = runCatching { URLUtil.guessFileName(url, null, contentType) }.getOrDefault("")
            .substringBefore('?').substringBefore('#').replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        val ext = guessed.substringAfterLast('.', "").lowercase()
        val fallbackExt = MediaStash.extensionFor(contentType.orEmpty()).takeIf { it != "bin" }
            ?: extFromUrl(url) ?: "bin"
        if (guessed.isNotBlank() && ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) return guessed.take(120)
        return "media-${System.currentTimeMillis()}.$fallbackExt"
    }

    /** مسار جديد داخل media/ لا يصطدم باسم موجود. */
    internal fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var index = 2
        while (candidate.exists() && index < 1000) {
            candidate = File(dir, if (ext.isBlank()) "$base-$index" else "$base-$index.$ext")
            index++
        }
        return candidate
    }

    /** ينفّذ الكتابة ويحذف الملف الجزئي إن انقطعت. */
    internal fun writeOrDelete(out: File, write: () -> Boolean): Boolean =
        try {
            write()
        } catch (e: Exception) {
            out.delete()
            throw e
        }

    private fun copyLimited(input: InputStream, output: OutputStream): Boolean {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > MAX_BYTES) return false
            output.write(buffer, 0, n)
        }
        return total > 0
    }

    private fun extFromUrl(url: String): String? {
        val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
        return ext.takeIf { it.length in 2..5 && it.all { c -> c.isLetterOrDigit() } }
    }
}
