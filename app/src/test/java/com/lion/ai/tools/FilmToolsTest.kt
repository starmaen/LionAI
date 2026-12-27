package com.lion.ai.tools

import com.lion.ai.media.MediaKit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmToolsTest {
    private fun spec(op: String) = FilmTools.Spec(
        op = op, input = "a.mp4", output = "o.mp4", extra = "b.mp4",
        durationSec = 4.0, width = 320, height = 240
    )

    @Test fun everyOpBuildsACommand() {
        FilmTools.OPS.forEach { assertTrue(it, FilmTools.command(spec(it)).startsWith("ffmpeg ")) }
    }

    @Test fun transitionStartsBeforeFirstClipEnds() {
        assertTrue(FilmTools.command(spec("transition")).contains("offset=3.000"))
    }

    @Test(expected = IllegalArgumentException::class) fun longReverseIsRejected() {
        FilmTools.command(spec("reverse").copy(durationSec = 120.0))
    }

    @Test fun toolIsRegistered() {
        assertTrue("video_fx" in AiTools.knownToolNames())
        assertEquals("video_fx", MediaKit.op("video_fx")?.tools?.firstOrNull())
    }
}
