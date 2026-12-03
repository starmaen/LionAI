package com.lion.ai.data

import android.util.Base64
import java.io.File

/**
 * يحفظ الصور التي يعيدها المزود بصيغة base64 في ملف مؤقت ويعيد رابط file:// قصيراً.
 * بهذا يُعرض الناتج في الدردشة بصيغة ![](file://...) بدل تضخيم نص الرد وسجل المحادثة المُعاد إرساله للمزود.
 * ملاحظة: الملفات في مجلد الكاش، وقد يمسحها النظام؛ زر «تنزيل» ينسخها إلى Download/LionAI.
 */
object MediaStash {
    private const val MAX_BYTES = 25 * 1024 * 1024

    fun extensionFor(mime: String): String = when (mime.lowercase().substringBefore(';').trim()) {
        "image/png" -> "png"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        else -> "bin"
    }

    /** يعيد file://... أو null عند الفشل. */
    fun saveBase64(mime: String, base64: String): String? {
        if (base64.isBlank()) return null
        return runCatching {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
            val base = System.getProperty("java.io.tmpdir") ?: return null
            val dir = File(base, "lion-media").apply { mkdirs() }
            val file = File(dir, "gen-${System.currentTimeMillis()}-${bytes.size}.${extensionFor(mime)}")
            file.writeBytes(bytes)
            "file://" + file.absolutePath
        }.getOrNull()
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
