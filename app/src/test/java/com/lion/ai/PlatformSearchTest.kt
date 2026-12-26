package com.lion.ai

import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.PlatformSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformSearchTest {
    @Test fun namedPlatformRequestsAreUnderstood() {
        assertEquals(PlatformSearch.Platform.VIMEO, PlatformSearch.named("من موقع فيمو"))
        assertTrue(MediaAutoBlock.shouldBuild("من موقع فيميو"))
        assertFalse(PlatformSearch.isPlatformRequest("ما هو موقع فيميو"))
    }

    @Test fun genreIsNotTreatedAsATitle() {
        val ask = "اريد مشاهدة فيلم عن الغموض والاثارة"
        assertEquals("", PlatformSearch.title(ask))
        assertEquals("فيلم إثارة وغموض كامل مترجم", PlatformSearch.youTubeQuery(ask, ask))
        assertEquals("thriller mystery", PlatformSearch.platformQuery("$ask من موقع فيميو"))
    }

    @Test fun titleRequestsKeepTheirQuery() {
        assertEquals("x", PlatformSearch.youTubeQuery("شغل فيلم النصابين", "x"))
    }

    @Test fun vimeoVideoLinksOnly() {
        assertTrue(PlatformSearch.isVimeoVideo("https://vimeo.com/123456"))
        assertFalse(PlatformSearch.isVimeoVideo("https://vimeo.com/search?q=a"))
    }
}
