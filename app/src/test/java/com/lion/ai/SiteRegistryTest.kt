package com.lion.ai

import com.lion.ai.web.SiteRegistry
import com.lion.ai.web.SiteRegistry.Site
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteRegistryTest {
    @Test fun normalizesUrls() {
        assertEquals("https://example.com", SiteRegistry.normalizeUrl(" example.com/ "))
        assertEquals("http://a.org/x", SiteRegistry.normalizeUrl("http://a.org/x"))
        assertNull(SiteRegistry.normalizeUrl("ftp://a.org"))
        assertNull(SiteRegistry.normalizeUrl("not a url"))
        assertNull(SiteRegistry.normalizeUrl("localhost"))
    }

    @Test fun mapsCategoriesFromArabicAndEnglish() {
        assertEquals("movies", SiteRegistry.normalizeCategory("أفلام"))
        assertEquals("music", SiteRegistry.normalizeCategory("اغاني"))
        assertEquals("sports", SiteRegistry.normalizeCategory("بث مباريات"))
        assertEquals("apps", SiteRegistry.normalizeCategory("متجر تطبيقات"))
        assertEquals("general", SiteRegistry.normalizeCategory("شيء آخر"))
    }

    @Test fun addReplacesSameDomainAndRemoveWorks() {
        val a = Site("https://www.x.com", "X", "general")
        val b = Site("https://x.com", "X2", "movies")
        val l = SiteRegistry.withSite(SiteRegistry.withSite(emptyList(), a), b)
        assertEquals(1, l.size)
        assertEquals("X2", l[0].name)
        assertTrue(SiteRegistry.withoutSite(l, "x.com").isEmpty())
        assertTrue(SiteRegistry.withoutSite(l, "X2").isEmpty())
    }

    @Test fun buildsSearchQueries() {
        val s = Site("https://x.com", "X", "movies", "https://x.com/s?q={q}")
        assertEquals("site:x.com inception", SiteRegistry.engineQuery(s, "inception"))
        assertEquals("https://x.com/s?q=a+b", SiteRegistry.searchUrl(s, "a b"))
        assertNull(SiteRegistry.searchUrl(Site("https://y.com", "Y", "general"), "q"))
    }

    @Test fun filtersByCategory() {
        val l = listOf(Site("https://a.com", "A", "movies"), Site("https://b.com", "B", "music"))
        assertEquals(1, SiteRegistry.select(l, "اغاني").size)
        assertEquals(2, SiteRegistry.select(l, "").size)
    }
}
