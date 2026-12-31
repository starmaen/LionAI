package com.lion.ai

import com.lion.ai.media.MediaLinks
import com.lion.ai.media.YouTubeStreams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeStreamsTest {
    @Test fun embedIdentityIsTheAppNotYouTube() {
        assertEquals("https://com.lion.ai", MediaLinks.EMBED_BASE)
    }

    @Test fun channelLiveLinksArePlayableYouTube() {
        listOf("https://www.youtube.com/@natgeo/live", "https://youtube.com/channel/UCabc/live?x=1").forEach {
            assertEquals(MediaLinks.Kind.YOUTUBE_LIVE, MediaLinks.classify(it)?.kind)
        }
        assertFalse(MediaLinks.isChannelLive("https://www.youtube.com/live"))
    }

    @Test fun commandAllowsHlsLive() {
        val solver = YouTubeStreams.ATTEMPTS.first { it.contains("--js-runtimes node") }
        val c = YouTubeStreams.command(solver, "'u'")
        assertTrue(c.contains("--js-runtimes node"))
        assertFalse(c.contains("protocol^=http"))
    }

    @Test fun firstAttemptNeedsNoJavaScript() {
        val first = YouTubeStreams.ATTEMPTS.first()
        assertFalse(YouTubeStreams.needsJs(first))
        assertTrue(first.contains("android_vr"))
    }

    @Test fun manifestDetection() {
        assertTrue(YouTubeStreams.isHls("https://manifest.googlevideo.com/api/manifest/hls_playlist/a/index.m3u8"))
        assertFalse(YouTubeStreams.isDash("https://r1.googlevideo.com/videoplayback?sig=abmpdc"))
    }

    @Test fun separateVideoAndAudioLinksAreBothKept() {
        assertEquals("https://v\nhttps://a", YouTubeStreams.pickUrl("WARNING x\nhttps://v\nhttps://a\n"))
        assertEquals("https://v", YouTubeStreams.pickUrl("https://v"))
        assertEquals(null, YouTubeStreams.pickUrl("ERROR: Requested format is not available"))
        assertTrue(YouTubeStreams.FORMAT.contains("bv*[height<=720]+ba"))
    }
}
