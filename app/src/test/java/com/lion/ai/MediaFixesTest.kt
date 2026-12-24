package com.lion.ai

import com.lion.ai.tools.MediaInsights
import com.lion.ai.tools.MediaText
import com.lion.ai.tools.MediaTranscribe
import com.lion.ai.tools.MediaTranslate
import com.lion.ai.tools.WavJoiner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MediaFixesTest {
    private val srt = "1\n00:00:01,000 --> 00:00:03,000\nأ\n\n2\n00:01:05,500 --> 00:01:07,000\nب"

    @Test fun chaptersKeepTimestamps() {
        assertEquals(65_500L, MediaInsights.startMs("00:01:05,500 --> 00:01:07,000"))
        assertEquals(65_500L, MediaInsights.startMs("01:05.500 --> 01:07.000"))
        val body = MediaInsights.timedBody(MediaText.parse(srt))
        assertEquals(2, body.lines().size)
        assertTrue(body.lines().all { it.startsWith("[") })
    }

    @Test fun subtitleChunksNeverSplitCues() {
        val chunks = MediaTranslate.subtitleChunks(srt, 10)
        assertEquals(2, chunks.size)
        assertEquals(srt, chunks.joinToString("\n\n"))
    }

    @Test fun whisperSegmentsBecomeVtt() {
        val vtt = MediaTranscribe.vttFromVerbose("""{"segments":[{"start":1.5,"end":3,"text":" مرحبا "}]}""")
        assertEquals("00:00:01.500 --> 00:00:03.000", MediaText.timingLines(vtt.orEmpty()).single())
    }

    @Test fun wavPartsArePlacedAtTheirTime() {
        // PCM أحادي 16 بت بمعدل 1000 عينة/ث = 2000 بايت/ث.
        fun le(v: Int, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }
        val fmt = le(1, 2) + le(1, 2) + le(1000, 4) + le(2000, 4) + le(2, 2) + le(16, 2)
        val part = File.createTempFile("part", ".wav")
        part.writeBytes(
            "RIFF".toByteArray() + le(40, 4) + "WAVEfmt ".toByteArray() + le(16, 4) + fmt +
                "data".toByteArray() + le(4, 4) + byteArrayOf(1, 2, 3, 4)
        )
        val out = File.createTempFile("joined", ".wav")
        WavJoiner(out).use {
            assertTrue(it.add(part))
            assertTrue(it.add(part, 1000L))
        }
        assertEquals((44 + 2000 + 4).toLong(), out.length())
        part.delete()
        out.delete()
    }
}
