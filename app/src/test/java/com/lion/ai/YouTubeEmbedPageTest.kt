package com.lion.ai

import com.lion.ai.media.MediaLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-MEDIA-EMBED: صفحة تضمين يوتيوب داخل الدردشة.
 * الخلل الأصلي: تحميل رابط /embed/ مباشرة بلا مُحيل (Referer) يجعل يوتيوب يعرض «خطأ 153»
 * فتبقى الساحة سوداء فارغة. الصفحة الجديدة تُحمَّل بأصل https://www.youtube.com وتبلّغ عن الأخطاء.
 */
class YouTubeEmbedPageTest {

    @Test
    fun pageCarriesVideoIdStartAndAutoplay() {
        val page = MediaLinks.embedPage("dQw4w9WgXcQ", startSec = 90, autoplay = true)
        assertTrue(page, page.contains("videoId:'dQw4w9WgXcQ'"))
        assertTrue(page, page.contains("start:90"))
        assertTrue(page, page.contains("autoplay:1"))
        assertTrue(page, page.contains("https://www.youtube.com/iframe_api"))
        assertTrue(page, page.contains("origin:'" + MediaLinks.EMBED_BASE + "'"))
    }

    @Test
    fun pageReportsErrorsBackToTheApp() {
        val page = MediaLinks.embedPage("dQw4w9WgXcQ")
        assertTrue(page, page.contains("onError"))
        assertTrue(page, page.contains("LionYT"))
        assertTrue(page, page.contains("autoplay:0"))
    }

    @Test
    fun playlistUsesListType() {
        val page = MediaLinks.embedPage("", listId = "PL1234567890")
        assertTrue(page, page.contains("listType:'playlist'"))
        assertTrue(page, page.contains("list:'PL1234567890'"))
        assertFalse(page, page.contains("videoId:"))
    }

    @Test
    fun unsafeIdsNeverReachTheScript() {
        val page = MediaLinks.embedPage("abc');alert(1);//", listId = "x';alert(2);//")
        assertFalse(page, page.contains("alert(1)"))
        assertFalse(page, page.contains("alert(2)"))
        assertEquals("", MediaLinks.safeEmbedId("a b"))
        assertEquals("dQw4w9WgXcQ", MediaLinks.safeEmbedId("dQw4w9WgXcQ"))
    }
}
