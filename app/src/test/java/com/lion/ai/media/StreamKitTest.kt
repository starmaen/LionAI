package com.lion.ai.media

import com.lion.ai.media.StreamKit.StreamKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات استخراج البث على **الصيغ التي تظهر فعلاً** في صفحات المواقع (مسربة من JS،
 * مشفَّرة base64، hex، atob، داخل iframe) وعلى قوائم IPTV الحقيقية.
 * كل الحالات هنا ثابتة بلا شبكة، ومأخوذة من استجابات حقيقية قيست في 2026-12.
 */
class StreamKitTest {

    private val page = "https://watch.example.com/match/123"

    @Test
    fun harvestsEscapedBase64HexAtobAndNestedFrames() {
        val html = """
        <html><script>
        var a="https:\/\/cdn.example.com\/live\/master.m3u8?t=1";
        var b="aHR0cHM6Ly9jZG4yLmV4YW1wbGUuY29tL2gvYmV0YS5tM3U4";
        var c="\x68\x74\x74\x70\x3a\x2f\x2f\x63\x64\x6e\x33\x2e\x69\x6f\x2f\x67\x61\x6d\x6d\x61\x2e\x6d\x33\x75\x38";
        var d=atob('Ly9jZG40Lm5ldC9kZWx0YS5tcGQ=');
        </script>
        <iframe src="https://player.example.net/embed/abc"></iframe>
        </html>
        """.trimIndent()
        val urls = StreamKit.harvest(page, html).map { it.url }
        assertTrue("escaped", urls.contains("https://cdn.example.com/live/master.m3u8?t=1"))
        assertTrue("base64", urls.contains("https://cdn2.example.com/h/beta.m3u8"))
        assertTrue("hex: 0x3a is colon so scheme stays http", urls.contains("http://cdn3.io/gamma.m3u8"))
        assertTrue("atob", urls.contains("https://cdn4.net/delta.mpd"))
        assertTrue("iframe", urls.contains("https://player.example.net/embed/abc"))
    }

    @Test
    fun hlsBeatsIframeInPriority() {
        val html = """
        <iframe src="https://player.example.net/embed/abc"></iframe>
        <script>var s="https://cdn.example.com/live/a.m3u8";</script>
        """.trimIndent()
        val first = StreamKit.harvest(page, html).first()
        assertTrue(first.url.endsWith(".m3u8"))
        assertTrue(first.score > 0)
    }

    @Test
    fun verdictSeparatesRealStreamFromHtmlErrorPage() {
        assertTrue(StreamKit.verdict("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nchunk.m3u8").playable)
        assertTrue(StreamKit.verdict("#EXTINF:10,\nseg1.ts").playable)
        assertTrue(StreamKit.verdict("<?xml version=\"1.0\"?><MPD xmlns=\"urn:mpeg:dash\">").playable)
        // صفحة خطأ بحالة 200 ليست بثاً: لا تُشغَّل «واجهة»
        val html = StreamKit.verdict("<!DOCTYPE html><html>403 Forbidden")
        assertFalse(html.playable)
        assertEquals(StreamKind.PAGE, html.kind)
        // JSON (توقيع/خطأ) ليست بثاً
        assertFalse(StreamKit.verdict("{\"error\":\"token expired\"}", "application/json").playable)
    }

    @Test
    fun m3uListIsParsedWithAttributesAndRelativeUrls() {
        val m3u = """
        #EXTM3U
        #EXTINF:-1 tvg-id="beIN1.qa@HD" tvg-logo="http://l/x.png" group-title="Sports",beIN Sports 1 HD
        http://cdn.example.com/bein1.m3u8
        #EXTINF:-1 group-title="Sports",قناة الرياضية
        /rel/sport.m3u8
        #EXTINF:-1 group-title="News",بلا رابط
        """.trimIndent()
        val ch = StreamKit.parseM3u(m3u, "https://lists.example.com/sports.m3u")
        assertEquals(2, ch.size)
        assertEquals("beIN Sports 1 HD", ch[0].name)
        assertEquals("Sports", ch[0].group)
        assertEquals("http://l/x.png", ch[0].logo)
        // رابط نسبي يُحلّ على رابط القائمة
        assertEquals("https://lists.example.com/rel/sport.m3u8", ch[1].url)
    }

    @Test
    fun channelSearchIsArabicNormalized() {
        val ch = listOf(
            StreamKit.Channel("beIN Sports 1 HD", "http://a/1.m3u8", group = "Sports"),
            StreamKit.Channel("الجزيرة مباشر", "http://a/2.m3u8", group = "News"),
            StreamKit.Channel("Al Iraqia Sport", "http://a/3.m3u8", group = "Sports")
        )
        assertEquals("beIN Sports 1 HD", StreamKit.findChannels(ch, "beIN Sports", 5).first().name)
        assertEquals("الجزيرة مباشر", StreamKit.findChannels(ch, "جزيرة", 5).first().name)
        // «ال» التعريف لا تمنع المطابقة
        assertEquals("الجزيرة مباشر", StreamKit.findChannels(ch, "الجزيرة", 5).first().name)
        assertTrue(StreamKit.findChannels(ch, "لا شيء يطابق هذا", 5).isEmpty())
    }

    @Test
    fun planSendsRealStreamsDirectAndPagesThroughFetch() {
        assertEquals(StreamKit.Step.Direct("https://c/x.m3u8"), StreamKit.plan("https://c/x.m3u8").single())
        assertTrue(StreamKit.plan("https://watch.example.com/match/123").single() is StreamKit.Step.Fetch)
    }

    @Test
    fun relativeAndProtocolRelativeLinksAreNormalized() {
        assertEquals(
            "https://watch.example.com/hls/a.m3u8",
            StreamKit.normalize("/hls/a.m3u8", page)
        )
        assertEquals(
            "https://cdn.example.com/a.m3u8",
            StreamKit.normalize("//cdn.example.com/a.m3u8", page)
        )
        assertNull(StreamKit.normalize("javascript:void(0)", page))
        assertNull(StreamKit.normalize("data:text/html;base64,AAA", page))
    }

    @Test
    fun diagnoseIsHonestWhenNothingFound() {
        assertTrue(StreamKit.diagnose(emptyList()).contains("لم أجد"))
        val tried = listOf(
            "https://c/a.m3u8" to StreamKit.verdict("<!DOCTYPE html><html>403"),
            "https://c/b.m3u8" to StreamKit.verdict("#EXTM3U")
        )
        val text = StreamKit.diagnose(tried)
        assertTrue(text.contains("✅"))
        assertTrue(text.contains("✖"))
    }
}
