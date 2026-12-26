package com.lion.ai.web

import com.lion.ai.media.PlatformSearch
import java.net.URLEncoder

/**
 * LION-SITE-ADAPTERS: طرق بحث مجرَّبة فعلاً لكل موقع (فُحصت على خوادم GitHub في 2026-12-26).
 * الاستخراج العام من الصفحات كان يعيد قوائم التنقل أو لا شيء.
 * فيميو وستارز بلاي يرفضان الطلب (403)، وساوند كلاود وجامندو وشوف ماكس تحتاج متصفحاً.
 */
object SiteAdapters {

    private data class Page(val domain: String, val search: String, val result: Regex, val foreign: Boolean)

    private val PAGES = listOf(
        Page("freemusicarchive.org", "https://freemusicarchive.org/search?quicksearch={q}",
            Regex("^https://freemusicarchive\\.org/music/(?!charts)[^/?]+/[^/?]+/[^/?]+/?$"), true),
        Page("elcinema.com", "https://elcinema.com/search/?q={q}",
            Regex("^https://(www\\.)?elcinema\\.com/(en/)?work/\\d+/?$"), false),
        Page("justwatch.com", "https://www.justwatch.com/us/search?q={q}",
            Regex("^https://www\\.justwatch\\.com/us/(movie|tv-show)/[^/?]+$"), true)
    )

    private val BLOCKED = listOf("vimeo.com", "starzplay.com", "soundcloud.com", "jamendo.com", "shoofmax.com")

    private fun matches(domain: String, known: String) = domain == known || domain.endsWith(".$known")

    fun isBlocked(domain: String): Boolean = BLOCKED.any { matches(domain.lowercase(), it) }

    internal fun isResult(domain: String, url: String): Boolean =
        PAGES.firstOrNull { matches(domain, it.domain) }?.result?.matches(url) == true

    /** null = لا طريقة خاصة لهذا الموقع فيُستعمل الاستخراج العام. نداء شبكة: من IO. */
    suspend fun search(site: SiteRegistry.Site, query: String, limit: Int): List<WebSource>? {
        val domain = site.domain.lowercase()
        val foreignQuery = PlatformSearch.platformQuery(query).ifBlank { query }
        val api = listOf(PlatformSearch.Platform.DAILYMOTION, PlatformSearch.Platform.ARCHIVE)
            .firstOrNull { matches(domain, it.domain) }
        if (api != null) {
            return PlatformSearch.search(api, foreignQuery, false, limit)
                .map { WebSource(it.title, it.url, site.name, origin = "site") }
        }
        val page = PAGES.firstOrNull { matches(domain, it.domain) } ?: return null
        val term = if (page.foreign) foreignQuery else PlatformSearch.title(query).ifBlank { query }
        val links = WebTools.fetch(page.search.replace("{q}", URLEncoder.encode(term, "UTF-8")), 1_500_000, true).links
        return links.filter { (label, href) -> page.result.matches(href) && !label.startsWith("http") }
            .distinctBy { it.second }.take(limit)
            .map { (label, href) -> WebSource(label, href, site.name, origin = "site") }
    }

    internal fun parseNews(xml: String, limit: Int): List<Pair<String, String>> =
        Regex("<item>.*?<title>(.*?)</title>.*?<link>(.*?)</link>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).take(limit)
            .map { it.groupValues[1].replace("&quot;", "\"").replace("&amp;", "&") to it.groupValues[2] }.toList()

    /** أخبار موقع بعينه عبر خلاصة أخبار Google: تعمل لمواقع الأخبار والرياضة التي لا تُظهر نتائجها. */
    fun news(site: SiteRegistry.Site, query: String, limit: Int): List<WebSource> {
        val q = URLEncoder.encode("site:${site.domain} $query", "UTF-8")
        val xml = StreamText.get("https://news.google.com/rss/search?q=$q&hl=ar&gl=EG&ceid=EG:ar")
        return parseNews(xml, limit).map { (title, url) -> WebSource(title, url, site.name + " — خبر حديث", origin = "site") }
    }

    private object StreamText {
        fun get(url: String): String = com.lion.ai.media.StreamEngine.fetchText(url, "", 600_000).orEmpty()
    }
}
