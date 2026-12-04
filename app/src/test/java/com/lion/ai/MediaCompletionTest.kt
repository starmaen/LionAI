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

class MediaPresentationTest {
    @Test
    fun bareImageUrlOnItsOwnLineBecomesImageSegment() {
        val segs = com.lion.ai.ui.parseSegments("الخبر:\nhttps://cdn.test/a/photo.jpg?w=800\nانتهى")
        assertTrue(segs.any { it is com.lion.ai.ui.Seg.Image })
    }

    @Test
    fun inlineUrlInsideSentenceIsLeftAlone() {
        val text = "الصورة هنا https://cdn.test/photo.jpg في الجملة"
        assertEquals(text, com.lion.ai.core.MediaGuide.normalizeBareMedia(text))
    }

    @Test
    fun bareVideoUrlBecomesVideoSegment() {
        val segs = com.lion.ai.ui.parseSegments("https://cdn.test/clip.mp4")
        assertTrue(segs.single() is com.lion.ai.ui.Seg.Video)
    }

    @Test
    fun mediaWordsDetected() {
        assertTrue(com.lion.ai.core.MediaGuide.mentionsMedia("أرسل لي صورة للخبر"))
        assertTrue(!com.lion.ai.core.MediaGuide.mentionsMedia("اشرح لي الحلقات في كوتلن"))
    }

    @Test
    fun socialImageComesFirstAndJunkIsDropped() {
        val picked = com.lion.ai.tools.WebImages.pick(
            mapOf("og:image" to "https://n.test/hero.jpg"),
            listOf("https://n.test/logo.png", "https://n.test/sprite.png", "https://n.test/body.jpg", "https://n.test/hero.jpg")
        )
        assertEquals(listOf("https://n.test/hero.jpg", "https://n.test/body.jpg"), picked)
    }

    @Test
    fun commonsResponseParsesRasterImagesOnly() {
        val json = """{"query":{"pages":{"1":{"title":"File:Damascus skyline.jpg","imageinfo":[{"mime":"image/jpeg","thumburl":"https://upload.test/t.jpg","url":"https://upload.test/o.jpg"}]},"2":{"title":"File:Doc.pdf","imageinfo":[{"mime":"application/pdf","url":"https://upload.test/d.pdf"}]}}}}"""
        val r = com.lion.ai.tools.WebImages.parseCommons(json)
        assertEquals(1, r.size)
        assertEquals("Damascus skyline", r[0].first)
        assertEquals("https://upload.test/t.jpg", r[0].second)
    }
}
