package com.lion.ai.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات [SearchResilience] على **نصوص حقيقية مأخوذة من الشبكة** (مختصرة)، بلا شبكة في الاختبار.
 * الهدف: منع الانحدار الذي جعل «كل المحركات لا تعمل» — خصوصاً تغليف روابط Bing وفارغ RSS.
 */
class SearchResilienceTest {

    @Test
    fun bingRedirectIsUnwrappedToRealSite() {
        // رابط إحالة حقيقي من صفحة Bing: u=a1<base64url> لموقع jdwel.com/today/
        val wrapped = "https://www.bing.com/ck/a?!&&p=eeda22e1&ptn=3&ver=2&hsh=4" +
            "&fclid=2e391755&u=a1aHR0cHM6Ly9qZHdlbC5jb20vdG9kYXkv&ntb=1"
        assertEquals("https://jdwel.com/today/", SearchResilience.unwrapBing(wrapped))
    }

    @Test
    fun commonEnginesRedirectWrappersAreUnwrapped() {
        assertEquals(
            "https://example.com/x",
            SearchResilience.unwrapBing("https://www.google.com/url?q=https%3A%2F%2Fexample.com%2Fx&sa=D")
        )
        assertEquals(
            "https://kooora.com/",
            SearchResilience.unwrapBing("https://duckduckgo.com/l/?uddg=https%3A%2F%2Fkooora.com%2F&rut=1")
        )
        assertEquals(
            "https://yallakora.com/matches",
            SearchResilience.unwrapBing("https://r.search.yahoo.com/_ylt=A/RV=2/RU=https%3A%2F%2Fyallakora.com%2Fmatches/RK=2")
        )
        // رابط عادي يبقى كما هو بلا مساس
        assertEquals("https://www.realmadrid.com/en", SearchResilience.unwrapBing("https://www.realmadrid.com/en"))
    }

    @Test
    fun bingRssIsParsedIntoRealSources() {
        val xml = """
        <rss version="2.0"><channel>
          <item><title>مباريات اليوم | كووورة</title>
            <link>https://www.kooora.com/matches</link>
            <description>جدول مباريات اليوم ونتائجها</description></item>
          <item><title>جدول مباريات اليوم</title>
            <link>https://jdwel.com/today/</link>
            <description>مواعيد المباريات</description></item>
          <item><title>بلا رابط</title><link></link><description></description></item>
        </channel></rss>
        """.trimIndent()
        val out = SearchResilience.parseRss(xml, 10)
        assertEquals(2, out.size)
        assertEquals("https://www.kooora.com/matches", out[0].url)
        assertEquals("bing", out[0].origin)
        assertTrue(out[0].snippet.contains("جدول"))
    }

    @Test
    fun bingHtmlResultsUseInnerLinkNotBingShell() {
        // هيكل b_algo الفعلي: h2 ثم رابط tilk مغلَّف داخل ck/a
        val html = """
        <html><body><ol id="b_results">
        <li class="b_algo"><div class="b_tpcn"><a class="tilk" href="https://www.bing.com/ck/a?!&amp;&amp;p=1&amp;u=a1aHR0cHM6Ly9qZHdlbC5jb20vdG9kYXkv&amp;ntb=1"><div class="tptt">jdwel.com</div></a></div>
          <h2><a href="https://www.bing.com/ck/a?!&amp;&amp;p=1&amp;u=a1aHR0cHM6Ly9qZHdlbC5jb20vdG9kYXkv&amp;ntb=1">جدول مباريات اليوم</a></h2>
          <p>مواعيد مباريات اليوم والقنوات الناقلة</p></li>
        <li class="b_algo"><h2><a href="https://www.kooora.com/">كووورة: الموقع العربي الرياضي</a></h2>
          <p>أخبار الرياضة</p></li>
        </ol></body></html>
        """.trimIndent()
        val out = SearchResilience.parseBingHtml(html, 8)
        assertEquals(2, out.size)
        assertEquals("https://jdwel.com/today/", out[0].url)
        assertEquals("https://www.kooora.com/", out[1].url)
        assertTrue(out.none { it.url.contains("bing.com") })
    }

    @Test
    fun captchaPageYieldsNoResultsInsteadOfGarbage() {
        val ddg = "<html><body>Our systems have detected unusual traffic, please solve the captcha.</body></html>"
        assertTrue(SearchResilience.links(ddg, "https://html.duckduckgo.com/").isEmpty())
        assertTrue(SearchResilience.parseBingHtml(ddg).isEmpty())
        assertTrue(SearchResilience.isBlocked(ddg))
    }

    @Test
    fun genericLinkExtractionSkipsAssetsAndNavigation() {
        val html = """
        <html><body>
        <a href="/login">تسجيل الدخول إلى الحساب الشخصي</a>
        <a href="https://cdn.example.com/app.css">ملف التنسيق الرئيسي للصفحة</a>
        <a href="https://news.example.net/story/1">عنوان خبر عربي طويل بما يكفي للقبول هنا</a>
        <a href="https://www.bing.com/search?q=x">نتيجة داخلية تابعة لمحرك البحث نفسه</a>
        </body></html>
        """.trimIndent()
        val out = SearchResilience.links(html, "https://www.bing.com/")
        assertEquals(1, out.size)
        assertEquals("https://news.example.net/story/1", out[0].url)
    }

    @Test
    fun linkKeyIgnoresTrackingParamsSoDuplicatesCollapse() {
        assertEquals(
            SearchResilience.StreamKey.of("https://www.kooora.com/matches?utm_source=x"),
            SearchResilience.StreamKey.of("https://kooora.com/matches/")
        )
    }
}
