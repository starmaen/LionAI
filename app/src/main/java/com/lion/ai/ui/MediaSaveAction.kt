package com.lion.ai.ui

import android.content.Context
import android.net.Uri
import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.MediaRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * يحفظ أي وسيط معروض (ملف محلي، رابط مباشر، يوتيوب) على ذاكرة الهاتف Download/LionAI.
 * يوتيوب ← yt-dlp، رابط مباشر ← تنزيل، ملف محلي ← نسخ. يعيد المسار الظاهر أو null عند الفشل.
 */
internal suspend fun saveMediaToPhone(context: Context, url: String): String? = withContext(Dispatchers.IO) {
    runCatching {
        val resolved = MediaPaths.resolve(context, url)
        val ref = MediaLinks.classify(resolved)
        val file: File? = when {
            resolved.startsWith("file://") -> File(Uri.parse(resolved).path.orEmpty()).takeIf { it.isFile }
            ref?.needsEmbed == true -> MediaRunner.fetchWithYtDlp(context, resolved, audioOnly = false)
            resolved.startsWith("http://") || resolved.startsWith("https://") -> MediaRunner.download(context, resolved)
            else -> null
        }
        file?.let { FileDelivery.saveFile(context, it) }
    }.getOrNull()
}
