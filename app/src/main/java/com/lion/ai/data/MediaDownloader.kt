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
 * تنزيل الوسائط (صور/فيديو) القادمة من المزودين:
 *  - [toWorkspace]: يجلب أي مصدر (http/https أو data: أو file://) إلى مساحة العمل (media/) ليُحفظ أو يُشارك.
 *  - [fromWeb]: يُستدعى من DownloadListener في WebView لحفظ ما تنتجه صفحات المزودين داخل Download/LionAI.
 * [toWorkspace] عملية شبكة/قرص متزامنة: تُستدعى من Dispatchers.IO فقط.
 */
object MediaDownloader {
    private const val MAX_BYTES = 80L * 1024 * 1024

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
                    when {
                        !f.isFile -> null
                        f.absolutePath.startsWith(root) -> f
                        else -> {
                            val copy = File(dir, f.name)
                            f.copyTo(copy, overwrite = true)
                            copy
                        }
                    }
                }
                source.startsWith("http://") || source.startsWith("https://") -> download(dir, source)
                else -> null
            }
        }.getOrNull()
    }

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
        val conn = URL(source).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 45_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "LionAI")
        try {
            if (conn.responseCode !in 200..299) return null
            if (conn.contentLengthLong > MAX_BYTES) return null
            val ext = MediaStash.extensionFor(conn.contentType.orEmpty()).takeIf { it != "bin" }
                ?: extFromUrl(source) ?: "bin"
            val out = File(dir, "media-${System.currentTimeMillis()}.$ext")
            val ok = conn.inputStream.use { input -> out.outputStream().use { o -> copyLimited(input, o) } }
            if (!ok) {
                out.delete()
                return null
            }
            return out
        } finally {
            conn.disconnect()
        }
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
        return ext.takeIf { it.length in 2..4 && it.all { c -> c.isLetterOrDigit() } }
    }
}
