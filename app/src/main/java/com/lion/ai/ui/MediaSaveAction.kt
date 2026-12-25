package com.lion.ai.ui

import android.content.Context
import com.lion.ai.data.MediaTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * يحفظ أي وسيط معروض على ذاكرة الهاتف Download/LionAI.
 * الرابط المباشر ← مدير التنزيلات (أسرع وله تقدّم)، ويوتيوب ← yt-dlp، والملف المحلي ← نسخ.
 * يعيد رسالة عربية للمستخدم أو null عند الفشل.
 */
internal suspend fun saveMediaToPhone(context: Context, url: String): String? = withContext(Dispatchers.IO) {
    when (val result = MediaTransfer.download(context, url)) {
        is MediaTransfer.Result.Failed -> null
        else -> result.message
    }
}
