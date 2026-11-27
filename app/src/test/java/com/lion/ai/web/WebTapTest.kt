package com.lion.ai.web

import org.junit.Assert.*
import org.junit.Test

/** LION-TAP-1: ربط AIFreeForever بالتقاط الشبكة (جسر شبيه بمزود API) وتنقية ضجيج الصفحة. */
class WebTapTest {
    private val aiff get() = WebSiteAdapters.all().filter { it.id.startsWith("aifreeforever_") }

    @Test fun everyAifreeforeverPageUsesNetworkTapAndOwnUrl() {
        assertTrue("web + 9 models", aiff.size >= 10)
        aiff.forEach {
            assertTrue(it.id, it.tap)
            assertTrue(it.accepts(it.url))
            assertTrue(it.url.startsWith("https://aifreeforever.com/chat/"))
            assertEquals("AI is thinking", it.busyText)
        }
        assertEquals(aiff.size, aiff.map { it.url }.toSet().size)
    }

    @Test fun tapIsOptInForOtherSites() {
        WebSiteAdapters.all().filter { !it.id.startsWith("aifreeforever_") }.forEach { assertFalse(it.id, it.tap) }
    }

    @Test fun configReachesThePageScript() {
        val json = aiff.first().json()
        assertTrue(json.getBoolean("tap"))
        assertEquals("AI is thinking", json.getString("busyText"))
        assertTrue(json.getJSONArray("noise").length() >= 1)
    }

    @Test fun noisePatternsStripSiteChromeFromPageFallback() {
        val noise = aiff.first().noise.map { Regex(it, RegexOption.IGNORE_CASE) }
        val page = "تم.\nYou are chatting with AI (Claude Haiku 5.5). It is not human and can make mistakes.\nAI is thinking"
        val cleaned = noise.fold(page) { acc, r -> r.replace(acc, "") }.trim()
        assertEquals("تم.", cleaned)
    }

    @Test fun pageScriptCarriesTheTapAndStaysBalanced() {
        val js = listOf(java.io.File("src/main/assets/web-session.js"), java.io.File("app/src/main/assets/web-session.js"))
            .first { it.isFile }.readText()
        listOf("LION-TAP-1", "installTap", "tapPick", "tapExtract", "text_delta", "event-stream").forEach {
            assertTrue(it, js.contains(it))
        }
        // الالتقاط لا يغيّر طلبات الصفحة الأصلية: يستنسخ الاستجابة ويعيدها كما هي.
        assertTrue(js.contains("res.clone()"))
    }
}
