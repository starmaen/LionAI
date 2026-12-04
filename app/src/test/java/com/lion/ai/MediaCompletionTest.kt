package com.lion.ai

import com.lion.ai.data.Attachments
import com.lion.ai.data.MediaStash
import com.lion.ai.tools.MediaGen
import com.lion.ai.tools.VideoTools
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCompletionTest {

    @Test
    fun imagesResponseReadsB64AndUrl() {
        val json = JSONObject(
            """{"output_format":"jpeg","data":[{"b64_json":"QUJD"},{"url":"https://x.test/a.png"},{"url":"ftp://bad"},{}]}"""
        )
        val entries = MediaStash.imageEntries(json)
        assertEquals(2, entries.size)
        assertEquals("b64", entries[0].kind)
        assertEquals("image/jpeg", entries[0].mime)
        assertEquals("url", entries[1].kind)
        assertEquals("https://x.test/a.png", entries[1].value)
    }

    @Test
    fun imagesResponseWithoutDataIsEmpty() {
        assertTrue(MediaStash.imageEntries(JSONObject("""{"choices":[]}""")).isEmpty())
    }

    @Test
    fun sniffsRealImageFormats() {
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val webp = "RIFF....WEBPVP8 ".toByteArray(Charsets.US_ASCII)
        assertEquals("jpg", MediaGen.sniffExtension(jpg))
        assertEquals("png", MediaGen.sniffExtension(png))
        assertEquals("webp", MediaGen.sniffExtension(webp))
        assertNull(MediaGen.sniffExtension("<html>error page</html>".toByteArray()))
    }

    @Test
    fun requestUrlEncodesAndClamps() {
        val url = MediaGen.requestUrl("أسد عند الغروب & نجوم", 1024, 768, 7)
        assertTrue(url.startsWith("https://image.pollinations.ai/prompt/"))
        assertTrue(!url.substringBefore("?").contains(" "))
        assertTrue(url.contains("width=1024&height=768&seed=7"))
        assertEquals(256, MediaGen.clampSide(10))
        assertEquals(1536, MediaGen.clampSide(9999))
    }

    @Test
    fun videoFrameCountScalesWithDuration() {
        assertEquals(1, Attachments.videoFrameCount(0))
        assertEquals(3, Attachments.videoFrameCount(3_000))
        assertEquals(5, Attachments.videoFrameCount(20_000))
        assertEquals(8, Attachments.videoFrameCount(120_000))
    }

    @Test
    fun videoFrameTimesAreEvenlySpacedMidpoints() {
        assertEquals(listOf(0L), VideoTools.frameTimesUs(0, 5))
        assertEquals(listOf(0L), VideoTools.frameTimesUs(10_000, 1))
        val t = VideoTools.frameTimesUs(10_000, 5)
        assertEquals(5, t.size)
        assertEquals(1_000_000L, t.first())
        assertEquals(9_000_000L, t.last())
        assertEquals(8, VideoTools.frameTimesUs(60_000, 99).size)
    }
}
