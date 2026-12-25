package com.lion.ai

import com.lion.ai.agent.ChatMode
import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.web.SearchPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeRequestTest {
    @Test fun youTubeSearchRunsInGeneralAndMediaModes() {
        val ask = "ابحث في اليوتيوب عن فيروز"
        assertTrue(MediaAutoBlock.shouldBuild(ask))
        assertTrue(SearchPaths.mediaAnswersDirectly(ChatMode.GENERAL, false, ask))
        assertTrue(SearchPaths.mediaAnswersDirectly(ChatMode.MEDIA, false, ask))
        assertFalse(SearchPaths.mediaAnswersDirectly(ChatMode.DIRECT, false, ask))
    }

    @Test fun talkingAboutYouTubeIsNotASearch() {
        assertFalse(MediaAutoBlock.asksYouTube("كيف أربح من يوتيوب"))
        assertFalse(MediaAutoBlock.asksYouTube("ما هو يوتيوب"))
    }

    @Test fun requestWordsAreRemovedFromTheTopic() {
        assertEquals("فيروز", MediaAutoBlock.youTubeTopic("ابحث في اليوتيوب عن فيروز"))
    }
}
