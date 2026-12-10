package com.lion.ai.media

/**
 * سياسة المصادر: لا يستخرج التطبيق بثاً من صفحات إلا إذا كان مصدرها رسمياً/مفتوحاً.
 * غير ذلك يُوجَّه إلى قنوات IPTV العامة أو يوتيوب أو الموقع الرسمي.
 */
object StreamPolicy {
    private val OFFICIAL = listOf(
        "youtube.com", "youtu.be", "archive.org", "iptv-org.github.io",
        "aljazeera.net", "aljazeera.com", "bbc.com", "bbc.co.uk", "dw.com",
        "france24.com", "trtarabi.com", "skynewsarabia.com", "alarabiya.net", "euronews.com"
    )

    fun hostOf(url: String): String =
        runCatching { java.net.URI(url.trim()).host.orEmpty().lowercase().removePrefix("www.") }
            .getOrDefault("")

    fun isOfficialHost(url: String): Boolean {
        val h = hostOf(url)
        return h.isNotEmpty() && OFFICIAL.any { h == it || h.endsWith(".$it") }
    }

    fun refusal(url: String): String =
        "المصدر غير معتمد للاستخراج (" + hostOf(url).ifBlank { "رابط غير صالح" } + "): " +
            "لا يستخرج التطبيق بثاً من صفحات لا يثبت أنها مرخّصة. " +
            "استعمل قنوات IPTV العامة (iptv_search) أو يوتيوب أو الموقع الرسمي للقناة."
}
