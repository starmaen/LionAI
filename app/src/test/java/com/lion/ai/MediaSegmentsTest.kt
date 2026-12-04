package com.lion.ai

import com.lion.ai.ui.Seg
import com.lion.ai.ui.parseSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSegmentsTest {
    @Test
    fun httpImageBecomesImageSegment() {
        val segs = parseSegments("قبل ![x](https://a.com/p.png) بعد")
        assertTrue(segs.any { it is Seg.Image })
    }

    @Test
    fun videoLinkBecomesVideoSegment() {
        val segs = parseSegments("![v](https://a.com/clip.mp4)")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Video)
    }

    @Test
    fun videoMarkerBecomesVideoSegment() {
        val segs = parseSegments("[[VIDEO:https://a.com/x.webm]]")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Video)
    }

    @Test
    fun localFileImageBecomesImageSegment() {
        val segs = parseSegments("![](file:///data/user/0/com.lion.ai/cache/lion-media/gen-1.png)")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Image)
    }

    @Test
    fun dataImageBecomesImageSegment() {
        val segs = parseSegments("![](data:image/png;base64,AAAA)")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Image)
    }

    @Test
    fun audioLinkBecomesAudioSegment() {
        val segs = parseSegments("استمع ![أغنية](https://cdn.test/song.mp3)")
        assertTrue(segs.any { it is Seg.Audio })
    }

    @Test
    fun dataAudioBecomesAudioSegment() {
        val segs = parseSegments("![](data:audio/mpeg;base64,AAAA)")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Audio)
    }

    @Test
    fun audioMarkerBecomesAudioSegment() {
        val segs = parseSegments("[[AUDIO:https://cdn.test/track.m4a]]")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Audio)
    }

    @Test
    fun hlsStreamBecomesVideoSegment() {
        val segs = parseSegments("![](https://cdn.test/live/index.m3u8)")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Video)
    }

    @Test
    fun heicImageBecomesImageSegment() {
        val segs = parseSegments("![](https://cdn.test/photo.heic)")
        assertEquals(1, segs.size)
        assertTrue(segs[0] is Seg.Image)
    }

    @Test
    fun fileMarkerStillWorks() {
        val segs = parseSegments("[[FILE:out/report.pdf]]")
        assertTrue(segs[0] is Seg.FileRef)
    }
}
