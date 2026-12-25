package com.lion.ai

import com.lion.ai.agent.ImageIntent
import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.SoundCloudSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaFullReviewTest {
    @Test fun posterRequestsAreImageWorkButDescriptionsAreNot() {
        assertTrue(ImageIntent.wantsImageWork("صمم لي بوستر من هذه الصورة"))
        assertTrue(ImageIntent.wantsImageWork("اقتص الصورة"))
        assertFalse(ImageIntent.wantsImageWork("صف لي هذه الصورة"))
        assertFalse(ImageIntent.wantsImageWork("ماذا ترى"))
    }

    @Test fun workBlockCarriesMarkAndPaths() {
        val block = ImageIntent.workBlock(listOf("uploads/a.jpg"))
        assertTrue(ImageIntent.WORK_MARK in block && "uploads/a.jpg" in block && "image_edit" in block)
    }

    @Test fun liveRequestsYieldChannelNames() {
        assertEquals("الجزيرة", MediaAutoBlock.channelQuery("شغل بث قناة الجزيرة مباشر"))
        assertEquals("", MediaAutoBlock.channelQuery("اغنية فيروز"))
    }

    @Test fun soundCloudTracksPlayInTheOfficialPlayer() {
        assertNotNull(MediaLinks.soundCloudEmbed("https://soundcloud.com/artist/track"))
        assertNull(MediaLinks.soundCloudEmbed("https://soundcloud.com/search/sounds?q=x"))
        assertNull(MediaLinks.soundCloudEmbed("https://example.com/a/b"))
    }

    @Test fun soundCloudOutputIsParsed() {
        val picks = SoundCloudSearch.parse("https://soundcloud.com/a/my-song|NA\nERROR: x")
        assertEquals("☁️ my song", picks.single().title)
        assertTrue(MediaAutoBlock.playableCandidate(picks.single().url))
    }
}
