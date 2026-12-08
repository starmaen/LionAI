package com.lion.ai

import com.lion.ai.media.StreamExtract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبار منطق استخراج روابط البث من صفحات مواقع البث (نقي بلا شبكة). */
class StreamExtractTest {

    private val page = "https://stream.example.com/match/live"

    @Test
    fun absoluteM3u8IsPicked() {
        val html = """<script>var s = "https://cdn.example.com/live/ch1/index.m3u8";</script>"""
        assertEquals("https://cdn.example.com/live/ch1/index.m3u8", StreamExtract.pick(page, html))
    }

    @Test
    fun protocolRelativeBecomesHttps() {
        val html = """source: "//cdn.example.com/live/a.m3u8?x=1","""
        assertEquals("https://cdn.example.com/live/a.m3u8?x=1", StreamExtract.pick(page, html))
    }

    @Test
    fun relativePathResolvesAgainstPageHost() {
        val html = """<source src="/live/abc.m3u8?token=1">"""
        assertEquals("https://stream.example.com/live/abc.m3u8?token=1", StreamExtract.pick(page, html))
    }

    @Test
    fun htmlEscapedAmpersandIsUnescaped() {
        val html = """<a href="https://cdn.example.com/h/a.m3u8?u=1&amp;t=2">go</a>"""
        assertEquals("https://cdn.example.com/h/a.m3u8?u=1&t=2", StreamExtract.pick(page, html))
    }

    @Test
    fun hlsIsPreferredOverDirectFile() {
        val html = """
            <video src="https://cdn.example.com/clips/game.mp4"></video>
            <script>play("https://cdn.example.com/live/game.m3u8")</script>
        """.trimIndent()
        assertEquals("https://cdn.example.com/live/game.m3u8", StreamExtract.pick(page, html))
    }

    @Test
    fun dashManifestIsPicked() {
        val html = """<video data-src="https://cdn.example.com/dash/live.mpd"></video>"""
        assertEquals("https://cdn.example.com/dash/live.mpd", StreamExtract.pick(page, html))
    }

    @Test
    fun noStreamYieldsNull() {
        val html = """<html><body><h1>القائمة</h1><a href="/page/2">التالي</a></body></html>"""
        assertNull(StreamExtract.pick(page, html))
    }

    @Test
    fun candidatesAreDedupedAndOrdered() {
        val html = """
            "https://a.example/live/x.m3u8"
            "https://a.example/live/x.m3u8"
            <iframe src="https://frame.example/embed/1"></iframe>
        """.trimIndent()
        val all = StreamExtract.candidates(page, html)
        assertEquals(listOf("https://a.example/live/x.m3u8"), all)
        assertEquals(listOf("https://frame.example/embed/1"), StreamExtract.iframes(page, html))
    }

    @Test
    fun iframesAreOnlyFrameUrls() {
        val html = """<iframe src="/embed/2" width="640"></iframe>"""
        assertEquals(listOf("https://stream.example.com/embed/2"), StreamExtract.iframes(page, html))
        assertTrue(StreamExtract.candidates(page, html).isEmpty())
    }

    // ── LION-LIVE-EXTRACT-2: روابط البث المهرّبة داخل سكربتات الصفحات ──

    @Test
    fun jsEscapedSlashesAreUnescaped() {
        // الشكل الشائع في مواقع البث: الرابط داخل JS بنص مهرَّب `\/` فلا يُرى بمسح عادي.
        val html = """<script>var s = "https:\/\/cdn.example.com\/live\/ch1\/index.m3u8";</script>"""
        assertEquals("https://cdn.example.com/live/ch1/index.m3u8", StreamExtract.pick(page, html))
    }

    @Test
    fun unicodeEscapedSlashIsUnescaped() {
        // داخل raw string تبقى `\u002F` كما هي حرفياً — نفس ما تتركه مواقع البث في سكربتاتها.
        val html = """<script>var s = "https:\u002F\u002Fcdn.example.com\u002Flive\u002Fa.m3u8";</script>"""
        assertEquals("https://cdn.example.com/live/a.m3u8", StreamExtract.pick(page, html))
    }

    @Test
    fun unescapeJsKeepsNormalTextIntact() {
        assertEquals("normal text https://a.com/x.m3u8", StreamExtract.unescapeJs("normal text https://a.com/x.m3u8"))
    }
}
