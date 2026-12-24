package com.lion.ai

import com.lion.ai.web.SearchRouter
import com.lion.ai.web.SearchRouter.Domain
import com.lion.ai.web.SiteRegistry
import com.lion.ai.web.SiteRegistry.Site
import com.lion.ai.web.WebSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-ROUTER: تصنيف السؤال يحدد القنوات، ويبقى الوصول لكل المواقع المفعّلة ممكناً (موجة احتياط).
 */
class SearchRouterTest {

    @Test fun politicsGoesToPoliticsAndNewsSites() {
        val p = SearchRouter.plan("ما آخر تطورات الانتخابات والحكومة في فرنسا")
        assertEquals(Domain.POLITICS, p.domain)
        assertEquals("politics", p.primaryCategory)
        assertTrue(p.news)
        assertFalse(p.dev)
        assertFalse(p.youtube)
    }

    @Test fun sportsQuestionUsesSportsSites() {
        val p = SearchRouter.plan("نتيجة مباراة ريال مدريد اليوم")
        assertEquals(Domain.SPORTS, p.domain)
        assertEquals("sports", p.primaryCategory)
        assertFalse(p.dev)
    }

    @Test fun liveMatchWantsYoutubeAndSportsOnly() {
        val p = SearchRouter.plan("بث مباشر مباراة الهلال والنصر")
        assertEquals(Domain.SPORTS, p.domain)
        assertTrue(p.live)
        assertTrue(p.youtube)
        assertEquals(listOf("sports"), p.siteCategories)
    }

    @Test fun songGoesToYoutubeAndMusicSites() {
        val p = SearchRouter.plan("اسمع اغنية ام كلثوم")
        assertEquals(Domain.MUSIC, p.domain)
        assertTrue(p.youtube)
        assertEquals("music", p.primaryCategory)
        assertTrue(p.mediaIntent)
    }

    @Test fun movieGoesToMovieSitesAndYoutube() {
        val p = SearchRouter.plan("فيلم العائدون مترجم")
        assertEquals(Domain.MOVIES, p.domain)
        assertTrue(p.youtube)
        assertEquals("movies", p.primaryCategory)
    }

    @Test fun programmingQuestionUsesDevSourcesNotNews() {
        val p = SearchRouter.plan("kotlin coroutine error in gradle build")
        assertEquals(Domain.DEVS, p.domain)
        assertTrue(p.dev)
        assertFalse(p.news)
        assertFalse(p.youtube)
    }

    @Test fun plainFactQuestionStaysGeneral() {
        val p = SearchRouter.plan("عاصمة فرنسا")
        assertEquals(Domain.GENERAL, p.domain)
        assertEquals("", p.primaryCategory)
        assertFalse(p.youtube)
        assertFalse(p.dev)
        assertFalse(p.news)
    }

    @Test fun searchVerbDoesNotMeanResearch() {
        assertEquals(Domain.GENERAL, SearchRouter.plan("ابحث لي عن عاصمة اليابان").domain)
    }

    @Test fun economyQuestionUsesBusinessSitesAndNews() {
        val p = SearchRouter.plan("أسعار الذهب والنفط اليوم")
        assertEquals(Domain.BUSINESS, p.domain)
        assertEquals("business", p.primaryCategory)
        assertTrue(p.news)
        assertFalse(p.dev)
    }

    @Test fun bookSummaryIsCultureNotSports() {
        val p = SearchRouter.plan("ملخص كتاب العادات الذرية")
        assertEquals(Domain.CULTURE, p.domain)
        assertFalse(p.youtube)
    }

    @Test fun substringsDoNotMisclassify() {
        assertEquals(Domain.GENERAL, SearchRouter.plan("what is a device driver at the party").domain)
        assertEquals(Domain.GENERAL, SearchRouter.plan("فنادق رخيصة في اسطنبول").domain)
    }

    @Test fun mediaCategoriesNeverIncludeNewsOrDevs() {
        assertEquals(listOf("music"), SearchRouter.mediaCategories("شغل اغنية فيروز"))
        assertEquals(listOf("music", "movies", "sports"), SearchRouter.mediaCategories("شغل ام كلثوم"))
        assertEquals(listOf("sports"), SearchRouter.mediaCategories("بث مباشر مباراة برشلونة"))
    }

    @Test fun guessCategoryFollowsRouter() {
        assertEquals("sports", SiteRegistry.guessCategory("مباراة اليوم"))
        assertEquals("", SiteRegistry.guessCategory("عاصمة فرنسا"))
    }

    private val sites = listOf(
        Site("https://p.com", "P", "politics"),
        Site("https://s.com", "S", "sports"),
        Site("https://m.com", "M", "music"),
        Site("https://g.com", "G", "general"),
        Site("https://off.com", "Off", "politics", enabled = false)
    )

    @Test fun wavesPutMatchingCategoryFirstAndKeepOthersAsFallback() {
        val (first, rest) = SiteRegistry.splitWaves(sites, listOf("politics", "news"), "انتخابات", 8)
        assertEquals(listOf("P", "G"), first.map { it.name })
        assertEquals(listOf("S", "M"), rest.map { it.name })
        assertFalse(first.any { it.name == "Off" } || rest.any { it.name == "Off" })
    }

    @Test fun generalQuestionAsksGeneralSitesFirstWithoutDroppingAny() {
        val (first, rest) = SiteRegistry.splitWaves(sites, emptyList(), "شيء", 2)
        assertEquals("G", first.first().name)
        assertEquals(4, first.size + rest.size)
    }

    @Test fun siteNamedInQuestionComesFirst() {
        val named = sites + Site("https://kooora.com", "كورة", "sports")
        val (first, _) = SiteRegistry.splitWaves(named, listOf("politics"), "اخبار كورة", 8)
        assertEquals("كورة", first.first().name)
    }

    @Test fun balanceCapsUserSitesShare() {
        val site = (1..10).map { WebSource("s$it", "https://s.com/$it", origin = "site") }
        val pub = (1..10).map { WebSource("w$it", "https://w.com/$it") }
        val out = com.lion.ai.web.GlobalSearch.balance(site + pub, 10)
        assertEquals(10, out.size)
        assertEquals(6, out.count { it.origin == "site" })
        assertEquals(4, out.count { it.origin != "site" })
    }

    @Test fun balanceKeepsEverythingWhenFew() {
        val one = listOf(WebSource("a", "https://a.com/1", origin = "site"))
        assertEquals(1, com.lion.ai.web.GlobalSearch.balance(one, 10).size)
    }
}
