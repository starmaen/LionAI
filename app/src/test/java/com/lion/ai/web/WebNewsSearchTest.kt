package com.lion.ai

import com.lion.ai.web.WebGrounding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** بحث الأخبار: كشف النية، وتحليل RSS/GDELT/DuckDuckGo lite دون شبكة. */
class WebNewsSearchTest {

    @Test
    fun detectsNewsQueriesInArabicAndEnglish() {
        assertTrue(WebGrounding.isNewsQuery("اخبار العالم اليوم"))
        assertTrue(WebGrounding.isNewsQuery("اخبار عاجله سوريا"))
        assertTrue(WebGrounding.isNewsQuery("latest news about ukraine"))
        assertFalse(WebGrounding.isNewsQuery("كيف اثبت gradle"))
        assertFalse(WebGrounding.isNewsQuery("اختبر الكود وصلح breaking change"))
    }

    @Test
    fun genericNewsMeansWorldHeadlinesNotAKeywordSearch() {
        assertTrue(WebGrounding.isGenericNews("اخبار عالميه اليوم"))
        assertTrue(WebGrounding.isGenericNews("latest world news today"))
        assertFalse(WebGrounding.isGenericNews("اخبار سوريا اليوم"))
        assertFalse(WebGrounding.isGenericNews("news about london"))
    }

    @Test
    fun parsesGoogleNewsStyleRss() {
        val xml = """
            <rss><channel>
            <item><title>Leaders meet for summit - Reuters</title>
            <link>https://news.google.com/rss/articles/abc</link>
            <pubDate>Thu, 03 Dec 2026 08:00:00 GMT</pubDate>
            <description>&lt;a href="x"&gt;Leaders meet for summit&lt;/a&gt;</description></item>
            <item><title><![CDATA[Markets rally & close higher]]></title>
            <link>https://example.com/markets</link>
            <pubDate>Thu, 03 Dec 2026 07:00:00 GMT</pubDate></item>
            <item><title>No link here</title><link></link></item>
            </channel></rss>
        """.trimIndent()
        val items = WebGrounding.parseRss(xml)
        assertEquals(2, items.size)
        assertEquals("news", items[0].origin)
        assertEquals("Leaders meet for summit - Reuters", items[0].title)
        assertTrue(items[0].snippet.contains("03 Dec 2026"))
        assertEquals("Markets rally & close higher", items[1].title)
    }

    @Test
    fun rssParserIgnoresNonFeedsAndHonoursMax() {
        assertTrue(WebGrounding.parseRss("").isEmpty())
        assertTrue(WebGrounding.parseRss("<html>blocked</html>").isEmpty())
        val many = (1..10).joinToString("") {
            "<item><title>T$it</title><link>https://e.com/$it</link></item>"
        }
        assertEquals(3, WebGrounding.parseRss("<rss>$many</rss>", max = 3).size)
    }

    @Test
    fun parsesGdeltArticleList() {
        val json = """{"articles":[
            {"url":"https://a.com/1","title":"First","seendate":"20261203T080000Z","domain":"a.com"},
            {"url":"","title":"No url"},
            {"url":"https://b.com/2","title":"Second","domain":"b.com"}]}"""
        val items = WebGrounding.parseGdelt(json)
        assertEquals(listOf("First", "Second"), items.map { it.title })
        assertEquals("news", items.first().origin)
        assertTrue(WebGrounding.parseGdelt("not json").isEmpty())
    }

    @Test
    fun parsesDuckDuckGoLiteResults() {
        val html = """
            <table>
            <tr><td><a rel="nofollow" href="https://example.org/page" class='result-link'>Example Page</a></td></tr>
            <tr><td class='result-snippet'>A short <b>description</b> here.</td></tr>
            </table>
        """.trimIndent()
        val items = WebGrounding.parseDuckDuckGoLite(html)
        assertEquals(1, items.size)
        assertEquals("https://example.org/page", items[0].url)
        assertEquals("A short description here.", items[0].snippet)
        assertNull(items[0].origin)
    }
}
