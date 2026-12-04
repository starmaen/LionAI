package com.lion.ai.media

import java.io.File

/**
 * قرار «كيف أشغّل هذا الرابط؟» — منطق نقي بلا أندرويد ليمكن اختباره على JVM.
 *
 * سبب الملف: في التشغيل داخل الدردشة كان الرابط يُعرض في WebView صغير (أو صورة تُعرض ثم تتوقف)
 * فيبدو المشغّل «واجهة شكلية» بلا صوت ولا حركة. والحقيقة أن حالة كل رابط مختلفة:
 *  - يوتيوب لا يُشغَّل إلا بتضمين في WebView (وليس ExoPlayer).
 *  - mp4/mp3/webm/m3u8 تشغيلها الأمثل بـExoPlayer مباشرة (صوت + صورة + تحكم).
 *  - صور = عرض فقط. صفحات/بث محمي (DRM) = متصفح.
 * فنجعل القرار صريحاً واحداً يُستخدم في كل مكان (الدردشة، الشاشة، الخلفية).
 */
object MediaEngine {

    /** محرّك التشغيل المختار لرابط ما. */
    enum class Kind {
        /** ExoPlayer: الصوت والصورة معاً، تحكم كامل، ويعمل في الخلفية بخدمة. */
        EXO,

        /** WebView بتضمين يوتيوب (لا يمكن تشغيل يوتيوب بـExoPlayer قانونياً/عملياً). */
        EMBED,

        /** عرض صورة ثابتة (بلا صوت/حركة أصلاً). */
        IMAGE,

        /** متصفح داخلي: صفحات، HLS محمي، أو رابط غير معروف. */
        BROWSER
    }

    data class Plan(
        val engine: Kind,
        val url: String,
        val youtubeId: String = "",
        val playlistId: String = "",
        val startSec: Int = 0,
        /** هل يستمر الصوت في الخلفية؟ (Exo فقط، وللصوت/الفيديو المباشر) */
        val background: Boolean = false
    )

    /**
     * يختار المحرّك لرابط. لا يرمي استثناءات؛ الروابط المجهولة تذهب للمتصفح.
     *
     * @param preferAudioOnly عند طلب «صوت فقط» لملف فيديو (توفير بيانات/حرارة).
     */
    fun plan(url: String, startSec: Int = 0, preferAudioOnly: Boolean = false): Plan {
        val clean = url.trim()
        val ref = MediaLinks.classify(clean)
        if (ref == null) return Plan(Kind.BROWSER, clean, startSec = startSec)
        return when (ref.kind) {
            MediaLinks.Kind.YOUTUBE, MediaLinks.Kind.YOUTUBE_LIVE, MediaLinks.Kind.YOUTUBE_PLAYLIST -> Plan(
                engine = Kind.EMBED,
                url = clean,
                youtubeId = ref.id,
                playlistId = MediaLinks.playlistId(clean),
                startSec = ref.startSec.coerceAtLeast(startSec),
                // يوتيوب في WebView: الصوت يتوقف عند مغادرة الصفحة، فلا نَعِد بخلفية كاذبة.
                background = false
            )
            MediaLinks.Kind.IMAGE -> Plan(Kind.IMAGE, clean, startSec = startSec)
            MediaLinks.Kind.AUDIO -> Plan(Kind.EXO, clean, startSec = startSec, background = true)
            MediaLinks.Kind.VIDEO -> Plan(
                Kind.EXO, clean, startSec = startSec,
                background = !preferAudioOnly || androidFreeVideoExt(clean)
            )
            MediaLinks.Kind.PAGE -> Plan(Kind.BROWSER, clean, startSec = startSec)
        }
    }

    /** صيغ يقبلها ExoPlayer كفيديو مباشر بلا فكّ خاص. HLS/DASH تعتمد على manifest صالح. */
    private fun androidFreeVideoExt(url: String): Boolean =
        MediaLinks.extensionOf(url) in setOf("mp4", "webm", "m4v", "mkv", "m3u8", "mpd", "mov", "3gp")

    /**
     * هل نحتاج تنزيلاً قبل التشغيل؟ يوتيوب نعم (تضمينه لا يعمل بلا صفحة)، والبث المباشر لا،
     * والملفات المباشرة لا (ExoPlayer يجلبها بنفسه ويتيح التقديم والتحكم).
     */
    fun needsDownload(url: String): Boolean {
        val ref = MediaLinks.classify(url) ?: return false
        return ref.needsEmbed
    }

    /** صيغة البث: يُستخدم في أسماء الملفات المحفوظة وفي الخدمة الأمامية. */
    fun mimeOf(url: String): String = when (MediaLinks.extensionOf(url)) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "m3u8" -> "application/x-mpegURL"
        "mpd" -> "application/dash+xml"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "ogg", "oga", "opus" -> "audio/ogg"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "application/octet-stream"
    }

    /**
     * اسم ملف آمن من رابط (للتخزين المؤقت والتنزيل): بلا محارف ممنوعة، وبامتداد حقيقي.
     * لا نستخدم اسم الرابط كما هو لأنه قد يحوي استعلاماً طويلاً أو محارف تكسر نظام الملفات.
     */
    fun safeFileName(url: String, fallbackBase: String = "media"): String {
        val base = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .take(60)
            .ifBlank { fallbackBase }
        val hasExt = base.substringAfterLast('.', "").length in 1..5
        return if (hasExt) base else base + "." + defaultExtensionFor(url)
    }

    private fun defaultExtensionFor(url: String): String = when (MediaLinks.extensionOf(url)) {
        "" -> "bin"
        else -> MediaLinks.extensionOf(url)
    }
}

/**
 * مدير التنزيل قبل التشغيل — نقي بلا أندرويد: يستقبل دالة تنزيل ويقرّر التسمية والاستئناف.
 * الفائدة أنه قابل للاختبار: أي رابط يستحق تنزيلاً، وما اسم ملفه، ومتى نُعيد المحاولة.
 */
object MediaDownloadPolicy {

    enum class Decision { PLAY_NOW, DOWNLOAD_THEN_PLAY, REFUSE }

    fun decide(url: String, alreadyLocal: Boolean): Decision = when {
        url.isBlank() && !alreadyLocal -> Decision.REFUSE
        alreadyLocal || url.startsWith("file://") || url.startsWith("/") -> Decision.PLAY_NOW
        url.isBlank() -> Decision.REFUSE
        // الخلط الذي حدث فعلاً: صفحة عادية كانت تُوجَّه للتنزيل. المعيار الصحيح هو محرّك التشغيل:
        // التضمين وحده (يوتيوب/قائمة) يحتاج تنزيلاً مسبقاً؛ Direct/Exo والمتصفح لا يحتاجانه.
        MediaEngine.plan(url).engine == MediaEngine.Kind.EMBED -> Decision.DOWNLOAD_THEN_PLAY
        else -> Decision.PLAY_NOW
    }

    /** هل نُظهر للمستخدم تقدّماً؟ (النسبة تظهر فقط عند معرفة الحجم) */
    fun showProgress(totalBytes: Long): Boolean = totalBytes > 0

    /** مسار مؤقّت حتمي لكل رابط: يمنع تكرار التنزيل ويسمح بالاستئناف. */
    fun cacheFile(dir: File, url: String): File = File(dir, MediaEngine.safeFileName(url, "stream"))

    /** هل الملف المؤقّت صالح لإعادة الاستخدام؟ */
    fun reusable(file: File, totalBytes: Long): Boolean =
        file.isFile && file.length() > 0 && (totalBytes <= 0 || file.length() >= totalBytes)
}
