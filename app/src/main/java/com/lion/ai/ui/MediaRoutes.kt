package com.lion.ai.ui

import com.lion.ai.media.MediaLinks

/**
 * عقود الشاشة الموحّدة: مسرح العرض، حجم النافذة، طلب الفتح، وتحويل رابط → طلب.
 *
 * لماذا ملف مستقل بلا أندرويد/Compose: هنا العقل الذي يقرّر أي مسرح يُفتح (يوتيوب/ملف/صوت/
 * صورة/متصفح) وأي رابط يُمرَّر للمشغّل، فيُختبر على JVM في CI ويمكن لأي مزود أو أداة بناء طلب
 * عرض دون لمس الواجهة.
 */
enum class MediaScreenMode {
    YOUTUBE,
    DIRECT,
    IMAGE,
    AUDIO,
    BROWSER
}

/** حجم النافذة: تصغير/تكبير بلا فقدان مكان المستخدم في الدردشة. */
enum class MediaWindowSize(val label: String, val icon: String) {
    SMALL("صغيرة", "▭"),
    WIDE("عريضة", "▬"),
    FULL("شاشة كاملة", "⛶");

        fun next(): MediaWindowSize = when (this) {
        SMALL -> WIDE
        WIDE -> FULL
        FULL -> SMALL
    }
}

/**
 * حجم المسرح الحرّ داخل التطبيق: نسبة من عرض الشاشة ونسبة من ارتفاعها.
 *
 * لماذا: الحالات الثلاث (صغيرة/عريضة/كاملة) كانت تُغيّر الشكل كله ولا تسمح بتوسيع أفقي أو
 * رأسي جزئي حسب رغبة المستخدم. هنا يتحكم المستخدم بالنسبة مباشرة (شرائح) مع قيم جاهزة.
 */
data class MediaStageSize(
    val widthFraction: Float = 1f,
    val heightFraction: Float = 1f
) {
    fun clamped(): MediaStageSize = MediaStageSize(
        widthFraction.coerceIn(MIN_W, 1f),
        heightFraction.coerceIn(MIN_H, 1f)
    )

    companion object {
        const val MIN_W = 0.35f
        const val MIN_H = 0.25f
        val FULL = MediaStageSize(1f, 1f)
        val WIDE = MediaStageSize(1f, 0.45f)
        val SMALL = MediaStageSize(0.7f, 0.3f)
    }
}

/** طريقة ملاءمة الصورة داخل المسرح: كاملة بلا قصّ، ملء مع قصّ، أو تمطيط. */
enum class MediaFitMode(val label: String) {
    FIT("ملاءمة"),
    ZOOM("ملء/قصّ"),
    STRETCH("تمطيط");

    fun next(): MediaFitMode = when (this) {
        FIT -> ZOOM
        ZOOM -> STRETCH
        STRETCH -> FIT
    }
}

/** طلب فتح الشاشة من أي مكان (بطاقة دردشة، مكتبة، أداة، مزود). */
data class MediaRequest(
    val url: String,
    val mode: MediaScreenMode,
    val title: String = "",
    val startSec: Int = 0,
    val autoPlay: Boolean = true
)

object MediaScreenRoutes {

    fun request(url: String, title: String = "", startSec: Int = 0, autoPlay: Boolean = true): MediaRequest? {
        val clean = url.trim()
        if (clean.isEmpty()) return null
        val name = clean.substringAfterLast('/').substringBefore('?')
        val ref = MediaLinks.classify(clean)
        if (ref == null) {
            return when {
                clean.startsWith("http://") || clean.startsWith("https://") ->
                    MediaRequest(clean, MediaScreenMode.BROWSER, title)
                else -> null
            }
        }
        return when (ref.kind) {
            MediaLinks.Kind.IMAGE -> MediaRequest(clean, MediaScreenMode.IMAGE, title.ifBlank { name })
            MediaLinks.Kind.AUDIO -> MediaRequest(clean, MediaScreenMode.AUDIO, title.ifBlank { name }, startSec, autoPlay)
            MediaLinks.Kind.VIDEO -> MediaRequest(clean, MediaScreenMode.DIRECT, title.ifBlank { name }, startSec, autoPlay)
            MediaLinks.Kind.YOUTUBE, MediaLinks.Kind.YOUTUBE_LIVE, MediaLinks.Kind.YOUTUBE_PLAYLIST ->
                MediaRequest(clean, MediaScreenMode.YOUTUBE, title, ref.startSec.coerceAtLeast(startSec), autoPlay)
            MediaLinks.Kind.PAGE -> MediaRequest(clean, MediaScreenMode.BROWSER, title)
        }
    }

    /** هل الرابط يُعرض مباشرة؟ (وإلا يُفتح في المتصفح الداخلي) */
    fun canPlayDirectly(url: String): Boolean {
        val ref = MediaLinks.classify(url) ?: return false
        return ref.needsEmbed || ref.isDirect || ref.kind == MediaLinks.Kind.IMAGE
    }
}
