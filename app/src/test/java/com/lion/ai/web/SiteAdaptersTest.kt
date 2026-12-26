package com.lion.ai.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteAdaptersTest {
    @Test fun onlyRealResultPagesAreAccepted() {
        assertTrue(SiteAdapters.isResult("elcinema.com", "https://elcinema.com/work/2054555/"))
        assertTrue(SiteAdapters.isResult("justwatch.com", "https://www.justwatch.com/us/movie/the-odyssey-2026"))
        assertFalse(SiteAdapters.isResult("freemusicarchive.org", "https://freemusicarchive.org/music/charts/this-week"))
    }

    @Test fun newsFeedItemsAreParsed() {
        val xml = "<rss><title>feed</title><item><title>خبر</title><link>https://n.example/a</link></item></rss>"
        assertEquals("خبر" to "https://n.example/a", SiteAdapters.parseNews(xml, 3).single())
    }

    @Test fun blockedSitesAreKnown() {
        assertTrue(SiteAdapters.isBlocked("vimeo.com"))
        assertFalse(SiteAdapters.isBlocked("dailymotion.com"))
    }
}
