package com.lion.ai.media

import android.content.Context
import com.lion.ai.tools.FileTools

/**
 * حلّ مسارات الوسائط قبل التشغيل — المفتاح الذي كان ناقصاً في كل التشغيل داخل الدردشة.
 *
 * الأدوات (media_fetch/media_convert/media_extract_audio/image_generate…) والمكتبة تعيد
 * مسارات **نسبية** لمساحة العمل مثل «media/song.mp3»، والمزود قد يكتب [[MEDIA:media/song.mp3]].
 * ExoPlayer لا يفهم مساراً نسبياً فيفشل التشغيل بصمت — والنتيجة التي رأاها المستخدم:
 * «الأغنية تُقدَّم كعلامة/رابط بلا صوت ولا تفاعل».
 *
 * هنا يتحوّل أي مسار نسبي إلى file:// مطلق قبل أن يصل إلى المشغّل أو الشاشة، مع محاولة
 * ذكية داخل المجلدات الشائعة (media/ uploads/ gen/) إن كان المدخل اسماً بلا مجلد.
 * الروابط الشبكية وfile:// وcontent:// وdata: تمرّ بلا تغيير.
 */
object MediaPaths {

    /** صيغ صوتية تعمل بـExoPlayer مباشرة (تُستخدم لتمييز مرفقات المستخدم أيضاً). */
    val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "weba", "amr")

    /** صيغ فيديو شائعة (لتمييز مرفقات المستخدم القابلة للتشغيل داخل الدردشة). */
    val VIDEO_EXT = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp", "ts", "m3u8", "mpd")

    /** المجلدات التي تكتب فيها أدوات الوسائط ومكتبة المستخدم. */
    private val COMMON_DIRS = listOf("media", "uploads", "gen", "media/gen")

    /** هل المسار نسبي لمساحة العمل (بلا مخطط)؟ — دالة نقية بلا أندرويد للاختبار. */
    fun isRelativePath(url: String): Boolean {
        val clean = url.trim()
        if (clean.isBlank() || clean.startsWith("data:")) return false
        return !clean.contains("://")
    }

    fun extensionOf(url: String): String =
        url.trim().substringBefore('?').substringBefore('#')
            .substringAfterLast('/').substringAfterLast('.', "").lowercase()

    fun isAudioPath(url: String): Boolean = extensionOf(url) in AUDIO_EXT

    fun isVideoPath(url: String): Boolean = extensionOf(url) in VIDEO_EXT

    /**
     * يحوّل المسار النسبي (media/song.mp3 أو uploads/x.mp4 أو اسم ملف فقط) إلى file:// مطلق
     * إن وُجد الملف فعلاً؛ وإلا يعيد المدخل كما هو (الرابط الشبكي يمرّ بلا تغيير).
     * آمنة بلا استثناءات: أي فشل في الحل يعيد المدخل الأصلي.
     */
    fun resolve(context: Context, url: String): String {
        val clean = url.trim()
        if (!isRelativePath(clean)) return clean
        val direct = runCatching { FileTools.file(context, clean) }.getOrNull()
        if (direct != null && direct.isFile) return "file://" + direct.absolutePath
        // الاسم فقط أو مسار غير موجود: جرّب المجلدات التي تكتب فيها أدوات الوسائط.
        val name = clean.substringAfterLast('/')
        if (name.isNotBlank()) {
            for (dir in COMMON_DIRS) {
                val candidate = runCatching { FileTools.file(context, "$dir/$name") }.getOrNull()
                if (candidate != null && candidate.isFile) return "file://" + candidate.absolutePath
            }
        }
        return clean
    }
}
