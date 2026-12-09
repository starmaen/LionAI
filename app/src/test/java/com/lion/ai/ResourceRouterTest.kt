package com.lion.ai

import com.lion.ai.web.ResourceRouter
import com.lion.ai.web.ResourceRouter.Why
import com.lion.ai.web.SiteRegistry.Site
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceRouterTest {
    private val sites = listOf(
        Site("https://www.aljazeera.net", "الجزيرة", "politics"),
        Site("https://www.kooora.com", "كووورة", "sports"),
        Site("https://www.egybest.com", "ايجي بست", "movies"),
        Site("https://anghami.com", "انغامي", "music"),
        Site("https://off.example.com", "معطّل", "sports", enabled = false)
    )

    @Test fun politicsQueryGroundsFromPoliticalSites() {
        val d = ResourceRouter.decide("ما آخر مفاوضات الهدنة والعقوبات", sites)
        assertTrue(d.ground)
        assertEquals(Why.DOMAIN_SITES, d.why)
        assertEquals("politics", d.sites.first().category)
    }

    @Test fun sportsLiveRoutesToSportsSitesOnly() {
        val d = ResourceRouter.decide("بث مباشر مباراة ريال مدريد", sites)
        assertTrue(d.ground)
        assertTrue(d.sites.all { it.category == "sports" && it.enabled })
    }

    @Test fun namedSiteWinsEvenForGeneralQuestion() {
        val d = ResourceRouter.decide("ماذا يقول انغامي عن هذا", sites)
        assertEquals(Why.NAMED_SITE, d.why)
        assertEquals("anghami.com", d.sites.first().domain)
    }

    @Test fun futureSiteIsPickedUpWithoutCodeChange() {
        val added = sites + Site("https://newpolitics.example.org", "منصة جديدة", "politics")
        val d = ResourceRouter.decide("انتخابات البرلمان", added)
        assertTrue(d.sites.any { it.domain == "newpolitics.example.org" })
    }

    @Test fun generalChatDoesNotTriggerGrounding() {
        val d = ResourceRouter.decide("صباح الخير كيف حالك", sites)
        assertFalse(d.ground)
    }

    @Test fun mcpDomainGroundsWhenNoSitesButServerExists() {
        val d = ResourceRouter.decide("kotlin gradle compile error", emptyList(), hasMcpFor = { true })
        assertEquals(Why.MCP_DOMAIN, d.why)
        assertFalse(ResourceRouter.decide("kotlin gradle compile error", emptyList()).ground)
    }
}
