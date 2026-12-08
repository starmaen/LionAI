package com.lion.ai

import com.lion.ai.media.MediaEngine
import com.lion.ai.media.MediaLinks
import com.lion.ai.tools.formatSiteMediaHits
import com.lion.ai.web.WebSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات دفعة 2026-12-09: مواقع المستخدم خيار أول ومميز في البحث والوسائط،
 * وصفحات البث المباشر تُشغَّل من طلب المزود عبر [[MEDIA:..]] كبث حيّ.
 */
class SitesFirstAndLiveFlowTest {

    // ── صياغة نتائج مواقع المستخدم في media_search ──

    @Test
    fun siteMediaHitsCarryMarkersAndOrder() {
        val out = formatSiteMediaHits(
            "مباراة الهلال",
            listOf(
                WebSource("مباراة الهلال اليوم — بث مباشر", "https://livesmatch.com/hilal-live", "شاهد البث…", origin = "site"),
                WebSource("", "https://cora.city/live/2", "")
            )
        )
        assertTrue(out.contains("من مواقعك المضافة"))
        assertTrue(out.contains("مباراة الهلال اليوم — بث مباشر"))
        assertTrue(out.contains("[[MEDIA:https://livesmatch.com/hilal-live]]"))
        assertTrue(out.contains("[[MEDIA:https://cora.city/live/2]]"))
        assertTrue(out.contains("يستخرج التطبيق البث الحقيقي"))
    }

    @Test
    fun emptySiteHitsProduceNoBlock() {
        assertEquals("", formatSiteMediaHits("q", emptyList()))
    }

    // ── تعليمات المزودات تشمل البث المباشر من مواقع المستخدم ──

    @Test
    fun promptRuleTeachesLiveStreamingFromUserSites() {
        val rule = MediaLinks.PROMPT_RULE
        assertTrue(rule.contains("البث المباشر"))
        assertTrue(rule.contains("site_search"))
        assertTrue(rule.contains("[[MEDIA:"))
        assertTrue(rule.contains("media_search"))
    }

    // ── مسار صفحة البث: [[MEDIA:صفحة]] → بطاقة → استخراج → بث حيّ ──

    @Test
    fun livePageClassifiesAsPageAndGoesToExtractionStage() {
        val url = "https://livesmatch.com/match/hilal-vs-nassr"
        val ref = MediaLinks.classify(url)
        assertEquals(MediaLinks.Kind.PAGE, ref?.kind)
        // قرار المحرّك: متصفح/مسرح الصفحة (PageStreamStage يستخرج البث الحقيقي داخله).
        assertEquals(MediaEngine.Kind.BROWSER, MediaEngine.plan(url).engine)
        // طلب شاشة التلفزيون: نفس القرار في الشاشة الكاملة والبطاقة.
        val request = com.lion.ai.ui.MediaScreenRoutes.request(url, "المباراة")
        assertEquals(com.lion.ai.ui.MediaScreenMode.BROWSER, request?.mode)
    }

    @Test
    fun extractedStreamLinksAreDirectPlayables() {
        // بعد الاستخراج يصير رابط m3u8 فيديو مباشراً يُشغَّل بـExoPlayer (بث حيّ في المشغّل الموحّد).
        val url = "https://cdn.example.com/live/ch1/index.m3u8"
        assertEquals(MediaLinks.Kind.VIDEO, MediaLinks.classify(url)?.kind)
        assertEquals(MediaEngine.Kind.EXO, MediaEngine.plan(url).engine)
    }
}
