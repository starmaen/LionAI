package com.lion.ai.media

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * فحص رابط وسيط قبل فتح المشغّل: هل هو حيّ؟ نوعه الحقيقي؟ يدعم التقديم/التخطي؟ بث HLS؟ يمنع التضمين؟
 *
 * الفائدة: بدل مشغّل أسود فارغ يعتذر التطبيق برسالة صريحة (404، حماية، يوتيوب محجوب التضمين،
 * شبكة بطيئة) — ويعمل هذا بلا أي أداة خارجية.
 */
object MediaProbe {

    enum class Status(val label: String) {
        OK("جاهز"),
        REDIRECT("تحويل"),
        BLOCKED("محمي"),
        AUTH("يتطلب تسجيل دخول"),
        NOT_FOUND("غير موجود (404)"),
        SERVER_ERROR("خطأ في الخادم"),
        NETWORK("تعذّر الاتصال"),
        TIMEOUT("انتهت المهلة"),
        NOT_MEDIA("ليس وسيطاً"),
        UNKNOWN("غير معروف")
    }

    data class Result(
        val url: String,
        val status: Status,
        val mime: String = "",
        val bytes: Long = 0L,
        val supportsRange: Boolean = false,
        val supportsStreaming: Boolean = false,
        val finalUrl: String = "",
        val message: String = ""
    ) {
        val ok: Boolean get() = status == Status.OK || status == Status.REDIRECT
        // LION-LIVE-MIME-CASE: النوع يُقارن بأحرف صغيرة دائماً. خوادم البث تعيد
        // application/x-mpegURL (أحرف كبيرة) فتفشل المقارنة الحرفية ويُصنَّف البث «ليس وسيطاً».
        private val mimeLower: String get() = mime.lowercase()
        val isVideo: Boolean
            get() = mimeLower.startsWith("video/") || mimeLower.contains("mpegurl") ||
                mimeLower.contains("dash") || finalUrl.substringBefore('?').endsWith(".m3u8")
        val isAudio: Boolean get() = mimeLower.startsWith("audio/")
        val isImage: Boolean get() = mimeLower.startsWith("image/")
        val isStream: Boolean
            get() = supportsStreaming || mimeLower.contains("mpegurl") || mimeLower.contains("dash")

        /** سطر أو سطران للمستخدم/المزود. */
        fun summary(): String = buildString {
            val kind = when {
                isImage -> "صورة"
                isAudio -> "صوت"
                isStream -> "بث مباشر (HLS/DASH)"
                isVideo -> "فيديو"
                mime.isNotBlank() -> mime
                else -> "وسيط"
            }
            append("${if (ok) "✅" else "⚠️"} $kind — ${status.label}")
            if (mime.isNotBlank()) append(" · $mime")
            if (bytes > 0) append(" · ${MediaOps.humanSize(bytes)}")
            if (ok && !isStream) append(if (supportsRange) " · تقديم/تخطي متاح" else " · التقديم محدود")
            if (message.isNotBlank()) append("\n$message")
        }
    }

    private val cache = ConcurrentHashMap<String, Result>()
    private const val TTL_MS = 5 * 60 * 1000
    private val times = ConcurrentHashMap<String, Long>()

    fun forget(url: String) {
        cache.remove(url)
        times.remove(url)
    }

    /** نتيجة محفوظة حديثاً أو null. */
    fun cached(url: String): Result? {
        val at = times[url] ?: return null
        if (System.currentTimeMillis() - at > TTL_MS) {
            forget(url)
            return null
        }
        return cache[url]
    }

    /** فحص كامل (GET مصغّر أو HEAD). يستخدم الشبكة فقط عند عدم وجود نتيجة حديثة. */
    fun check(url: String): Result {
        cached(url)?.let { return it }
        val result = if (url.startsWith("file://") || !url.contains("://")) {
            Result(url, Status.OK, mimeFor(url), message = "ملف محلي داخل التطبيق.")
        } else {
            run(url)
        }
        cache[url] = result
        times[url] = System.currentTimeMillis()
        return result
    }

    fun checkFile(file: java.io.File, displayUrl: String = ""): Result {
        val url = displayUrl.ifBlank { file.absolutePath }
        if (!file.exists()) {
            return Result(url, Status.NOT_FOUND, message = "لا يوجد ملف بهذا المسار: ${file.name}")
        }
        return Result(url, Status.OK, mime = mimeFor(file.name), bytes = file.length())
    }

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase().substringBefore('?')) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "ts", "mts", "m2ts" -> "video/mp2t"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "mpd" -> "application/dash+xml"
        "avi" -> "video/x-msvideo"
        "wmv" -> "video/x-ms-wmv"
        "flv" -> "video/x-flv"
        "mpg", "mpeg" -> "video/mpeg"
        "ogv" -> "video/ogg"
        "3gp" -> "video/3gpp"
        "mp3" -> "audio/mpeg"
        "m4a", "m4b" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "ogg", "oga" -> "audio/ogg"
        "opus" -> "audio/opus"
        "weba" -> "audio/webm"
        "amr" -> "audio/amr"
        "aiff", "aif" -> "audio/aiff"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "avif" -> "image/avif"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "tif", "tiff" -> "image/tiff"
        "svg" -> "image/svg+xml"
        "ico" -> "image/x-icon"
        else -> "application/octet-stream"
    }

    private fun run(url: String): Result = try {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=0-0")
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) LionAI/1.0")
        }
        val code = connection.responseCode
        val type = connection.contentType?.substringBefore(';')?.trim().orEmpty()
        // LION-LIVE-MIME-CASE: توحيد الحالة للمقارنة فقط (النوع الأصلي يُعرض كما هو).
        val typeLower = type.lowercase()
        val length = connection.getHeaderField("Content-Range")?.substringAfter('/', "0")?.toLongOrNull()
            ?: connection.contentLengthLong
        val range = code == 206 || connection.getHeaderField("Accept-Ranges")?.contains("bytes", true) == true
        val finalUrl = connection.url?.toString().orEmpty()
        connection.disconnect()

        // بث HLS/DASH: قد يعيد الخادم نصّياً (application/vnd.apple.mpegurl أو x-mpegURL أو octet-stream)
        // أو حتى بلا نوع صحيح؛ فامتداد الرابط نفسه دليل كافٍ على أنه بث حيّ.
        val streamByUrl = finalUrl.substringBefore('?').lowercase().let {
            it.endsWith(".m3u8") || it.endsWith(".mpd")
        }
        val streamByType = typeLower.contains("mpegurl") || typeLower.contains("dash") ||
            typeLower.contains("m3u8") || typeLower.contains("vnd.apple")

        val status = when {
            code in 200..299 && (typeLower.startsWith("video/") || typeLower.startsWith("audio/") ||
                typeLower.startsWith("image/") || streamByType || streamByUrl) -> Status.OK
            code in 200..299 -> Status.NOT_MEDIA
            code in 300..399 -> Status.REDIRECT
            code == 401 || code == 407 -> Status.AUTH
            code == 403 || code == 451 -> Status.BLOCKED
            code == 404 || code == 410 -> Status.NOT_FOUND
            code in 500..599 -> Status.SERVER_ERROR
            else -> Status.UNKNOWN
        }
        val message = when (status) {
            Status.BLOCKED -> "الخادم يمنع الوصول المباشر. جرّب تشغيله في المتصفح الداخلي أو تنزيله."
            Status.AUTH -> "يحتاج تسجيل دخول؛ لن يعمل تشغيله المباشر."
            Status.NOT_FOUND -> "الرابط لا يعود بأي ملف (404). تأكد منه."
            Status.NOT_MEDIA -> "الرابط يعيد صفحة لا ملف وسائط ($type)."
            Status.SERVER_ERROR -> "الخادم يعاني خطأ داخلي الآن؛ أعد المحاولة لاحقاً."
            else -> ""
        }
        Result(
            url, status, type, length.coerceAtLeast(0), range,
            supportsStreaming = streamByType || streamByUrl,
            finalUrl = finalUrl, message = message
        )
    } catch (e: java.net.SocketTimeoutException) {
        Result(url, Status.TIMEOUT, message = "لم يستجب الخادم خلال المهلة (8 ثوانٍ).")
    } catch (e: Exception) {
        Result(url, Status.NETWORK, message = "تعذّر الاتصال: ${e.message ?: e.javaClass.simpleName}")
    }
}
