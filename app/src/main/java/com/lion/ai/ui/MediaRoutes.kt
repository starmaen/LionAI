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
