package com.lion.ai

import com.lion.ai.web.EngineSearch
import com.lion.ai.web.SourceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** فهرس محركات البحث ومواقع الأخبار: سلامة البيانات + استنتاج المجال + محللات النتائج. */
class SourceCatalogTest {

    @Test
    fun enginesAreWellFormed() {
        val names = SourceCatalog.ENGINES.map { it.name }
        listOf("Google", "Microsoft Bing", "DuckDuckGo", "Yandex", "Yahoo").forEach { assertTrue(it, it in names) }
        SourceCatalog.ENGINES.forEach {
            assertTrue(it.id, it.template.startsWith("https://") && it.template.contains("{q}"))
        }
        assertEquals(SourceCatalog.ENGINES.size, SourceCatalog.ENGINES.map { it.id }.distinct().size)
    }

    @Test
    fun everyCategoryHasSourcesAndFeedsAreHttps() {
        SourceCatalog.Category.values().forEach { c ->
            assertTrue("لا مصادر لمجال ${c.name}", SourceCatalog.sites(c).size >= 2)
        }
        SourceCatalog.SITES.filter { it.feed.isNotBlank() }.forEach { assertTrue(it.name, it.feed.startsWith("https://")) }
    }

    @Test
    fun categoryDetection() {
        assertEquals(SourceCatalog.Category.PROGRAMMING, SourceCatalog.categoryOf("kotlin coroutines tutorial"))
        assertEquals(SourceCatalog.Category.SCIENCE, SourceCatalog.categoryOf("اكتشاف علمي جديد في الفضاء"))
        assertEquals(SourceCatalog.Category.HISTORY, SourceCatalog.categoryOf("تاريخ الدولة العثمانية"))
        assertEquals(SourceCatalog.Category.TECH, SourceCatalog.categoryOf("آخر أخبار الذكاء الاصطناعي"))
        assertNull(SourceCatalog.categoryOf("كيف حالك اليوم"))
    }

    @Test
    fun arabicFeedsComeFirstForArabicQueries() {
        val ar = SourceCatalog.feeds(SourceCatalog.Category.POLITICS, arabic = true, max = 3)
        assertEquals(3, ar.size)
        val arNames = SourceCatalog.sites(SourceCatalog.Category.POLITICS).filter { it.arabic }.map { it.name }.toSet()
        assertTrue(ar.all { it.first in arNames })
    }

    @Test
    fun siteScopedQueryAndUrls() {
        val q = SourceCatalog.siteScopedQuery(SourceCatalog.Category.PROGRAMMING, "room database", 2)
        assertTrue(q.startsWith("room database (site:") && q.contains(" OR site:"))
        val google = SourceCatalog.engine("GOOGLE")
        assertNotNull(google)
        assertTrue(SourceCatalog.searchUrl(google!!, "a b").contains("q=a+b"))
        assertNotNull(SourceCatalog.imageUrl(google, "lion"))
    }

    @Test
    fun digestMentionsEnginesAndToolArgs() {
        val d = SourceCatalog.referenceDigest()
        assertTrue(d.contains("Yandex") && d.contains("engine=") && d.contains("category="))
        assertTrue(SourceCatalog.knowledgeEntries().all { it.second.length >= 40 })
    }

    private fun pad(s: String) = s + " ".repeat(500)

    @Test
    fun parsesGoogleMojeekAndRejectsBlockedPages() {
        val g = pad("""<a href="/url?q=https://example.com/page&amp;sa=U"><h3>مقال تجريبي عن البحث</h3></a>""")
        val gr = EngineSearch.parse("google", g, 5)
        assertEquals("https://example.com/page", gr.first().url)
        val m = pad("""<a class="title" href="https://example.org/x">Mojeek title</a><p class="s">snippet here</p>""")
        assertEquals("Mojeek title", EngineSearch.parse("mojeek", m, 5).first().title)
        assertTrue(EngineSearch.parse("yandex", pad("<html>showcaptcha unusual traffic</html>"), 5).isEmpty())
        assertFalse(EngineSearch.supports("bing"))
    }
}
