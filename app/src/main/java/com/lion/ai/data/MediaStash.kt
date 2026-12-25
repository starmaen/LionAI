package com.lion.ai.data

import android.util.Base64
import org.json.JSONObject
import java.io.File

/**
 * يحفظ الصور التي يعيدها المزود بصيغة base64 في ملف مؤقت ويعيد رابط file:// قصيراً.
 * بهذا يُعرض الناتج في الدردشة بصيغة ![](file://...) بدل تضخيم نص الرد وسجل المحادثة المُعاد إرساله للمزود.
 * ملاحظة: الملفات في مجلد الكاش، وقد يمسحها النظام؛ زر «تنزيل» ينسخها إلى Download/LionAI.
 */
object MediaStash {
    private const val MAX_BYTES = 25 * 1024 * 1024

    @Volatile private var appContext: android.content.Context? = null

    /** يثبّت سياق التطبيق مرة واحدة (يستدعى من onCreate) — بلا هذا لا يوجد مجلد كتابة صالح. */
    fun attach(context: android.content.Context) {
        appContext = context.applicationContext
    }

    /** مجلد الحفظ الفعلي: cacheDir للتطبيق، وjava.io.tmpdir احتياطاً فقط (غير موجود على أندرويد عادة). */
    private fun baseDir(): File? {
        appContext?.let { return File(it.cacheDir, "lion-media") }
        val tmp = System.getProperty("java.io.tmpdir") ?: return null
        return File(tmp, "lion-media")
    }

    fun extensionFor(mime: String): String = when (mime.lowercase().substringBefore(';').trim()) {
        "image/png" -> "png"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp", "image/x-ms-bmp" -> "bmp"
        "image/avif" -> "avif"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/tiff", "image/x-tiff" -> "tiff"
        "image/svg+xml" -> "svg"
        "image/x-icon", "image/vnd.microsoft.icon" -> "ico"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        "video/x-matroska" -> "mkv"
        "video/mp2t", "video/mts" -> "ts"
        "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl" -> "m3u8"
        "application/dash+xml" -> "mpd"
        "video/x-msvideo" -> "avi"
        "video/x-ms-wmv" -> "wmv"
        "video/x-flv" -> "flv"
        "video/mpeg" -> "mpg"
        "video/ogg" -> "ogv"
        "video/3gpp" -> "3gp"
        "audio/mpeg", "audio/mp3", "audio/mpeg3" -> "mp3"
        "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
        "audio/aac", "audio/x-aac", "audio/aacp" -> "aac"
        "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
        "audio/ogg", "audio/x-ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/webm" -> "weba"
        "audio/amr", "audio/x-amr" -> "amr"
        "audio/aiff", "audio/x-aiff" -> "aiff"
        else -> "bin"
    }

    /** يعيد file://... أو null عند الفشل. */
    fun saveBase64(mime: String, base64: String): String? {
        if (base64.isBlank()) return null
        return runCatching {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
            // سابقاً كان الاعتماد على java.io.tmpdir الذي يُصبح null على أندرويد، فتضيع صور
            // المزود المولّدة (b64) صمتاً. الآن الملف في cacheDir دائماً.
            val dir = baseDir()?.apply { mkdirs() } ?: return null
            val file = File(dir, "gen-${System.currentTimeMillis()}-${bytes.size}.${extensionFor(mime)}")
            file.writeBytes(bytes)
            "file://" + file.absolutePath
        }.getOrNull()
    }

    /** مدخل صورة من استجابة توليد صور: النوع "b64" أو "url"، والقيمة، والامتداد/النوع. دالة نقية بلا Android. */
    data class ImageEntry(val kind: String, val value: String, val mime: String)

    /** يقرأ استجابة /images/generations بصيغة OpenAI: data[].b64_json أو data[].url (مع output_format إن وُجد). */
    fun imageEntries(response: JSONObject): List<ImageEntry> {
        val data = response.optJSONArray("data") ?: return emptyList()
        val format = response.optString("output_format", "png").lowercase().ifBlank { "png" }
        val mime = if (format == "jpg") "image/jpeg" else "image/$format"
        val out = ArrayList<ImageEntry>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val b64 = item.optString("b64_json", "")
            val url = item.optString("url", "")
            when {
                b64.isNotBlank() -> out.add(ImageEntry("b64", b64, mime))
                url.startsWith("http://") || url.startsWith("https://") -> out.add(ImageEntry("url", url, mime))
            }
        }
        return out
    }

    /** صيغ Markdown للصور المولّدة في استجابة بصيغة OpenAI (b64_json تُحفظ في ملف، والروابط تُعرض مباشرة). */
    fun markdownFromImagesResponse(response: JSONObject): List<String> =
        imageEntries(response).mapNotNull { e ->
            when (e.kind) {
                "b64" -> saveBase64(e.mime, e.value)?.let { "![صورة]($it)" }
                else -> "![صورة](${e.value})"
            }
        }

    /** صيغة Markdown لصورة واردة (data: أو http/https)، أو null إن لم تكن صالحة. */
    fun markdownFor(url: String): String? {
        val u = url.trim()
        return when {
            u.startsWith("data:image/") -> {
                val mime = u.substringAfter("data:").substringBefore(';')
                val data = u.substringAfter("base64,", "")
                saveBase64(mime, data)?.let { "![صورة]($it)" }
            }
            u.startsWith("https://") || u.startsWith("http://") -> "![صورة]($u)"
            else -> null
        }
    }
}
