package com.lion.ai.media

/**
 * درجات الجودة الاختيارية يدوياً في المشغّل (زر ⚙ في البطاقة وشرائح الشاشة الكاملة).
 *
 * لماذا ملف نقي بلا أندرويد: دورة الاختيار وحدود الارتفاع تُختبر على JVM في CI،
 * والواجهة تستدعي [MediaPlayback.setQuality] فقط لتطبيق الاختيار على ExoPlayer.
 *
 * «تلقائي» = بلا سقف (ExoPlayer يختار حسب الشبكة). بقية الدرجات = سقف أقصى ارتفاع
 * للفيديو عبر setMaxVideoSize — يعمل على HLS (m3u8) وDASH (mpd) والملفات معاً،
 * وكان التحكم بالدقة غير موجود في التطبيق كله قبل هذا (طلب المستخدم: «لم أجد مكاناً
 * لتحسين دقة العرض أو التحكم به»).
 */
object MediaQuality {

    const val AUTO = "تلقائي"

    /** الدرجات بالترتيب الذي يدور به الزر. */
    val STEPS = listOf(AUTO, "1080p", "720p", "480p", "360p")

    /** أقصى ارتفاع فيديو مسموح للدرجة (تلقائي = بلا سقف). */
    fun heightOf(label: String): Int = when (label) {
        "1080p" -> 1080
        "720p" -> 720
        "480p" -> 480
        "360p" -> 360
        else -> Int.MAX_VALUE
    }

    /** الدورة التالية: تلقائي ← 1080p ← 720p ← 480p ← 360p ← تلقائي. القيمة الغريبة تعامل كتلقائي. */
    fun next(current: String): String {
        val index = STEPS.indexOf(current).coerceAtLeast(0)
        return STEPS[(index + 1) % STEPS.size]
    }
}
