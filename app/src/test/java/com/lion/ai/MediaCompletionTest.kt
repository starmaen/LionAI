package com.lion.ai

import com.lion.ai.data.Attachments
import com.lion.ai.data.MediaStash
import com.lion.ai.media.MediaLibrary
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
    fun imageAiMultipartCarriesPromptModelAndAllImages() {
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(8)
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(8)
        val body = String(
            com.lion.ai.tools.ImageAI.buildMultipart(
                "BOUND", "replace sky with sunset", "black-forest-labs/flux.2-klein-4b", "1024x768",
                listOf(jpg, png)
            ), Charsets.ISO_8859_1
        )
        assertTrue(body.contains("name=\"prompt\"\r\n\r\nreplace sky with sunset"))
        assertTrue(body.contains("name=\"model\"\r\n\r\nblack-forest-labs/flux.2-klein-4b"))
        assertTrue(body.contains("name=\"size\"\r\n\r\n1024x768"))
        assertTrue(body.contains("filename=\"ref0.jpg\""))
        assertTrue(body.contains("filename=\"ref1.png\""))
        assertTrue(body.contains("Content-Type: image/jpeg"))
        assertTrue(body.contains("Content-Type: image/png"))
        assertTrue(body.endsWith("--BOUND--\r\n"))
    }

    @Test
    fun imageAiParsesBase64AndUrlAndCollectsImages() {
        val res = com.lion.ai.tools.ImageAI.parseResponse(
            """{"data":[{"b64_json":"QUJD"},{"url":"https://x.test/a.png"},{"url":"ftp://bad"},{}]}"""
        )
        assertEquals(2, res.size)
        assertEquals("b64", res[0].kind)
        assertEquals("QUJD", res[0].value)
        assertEquals("url", res[1].kind)
        assertEquals("https://x.test/a.png", res[1].value)
        assertTrue(com.lion.ai.tools.ImageAI.parseResponse("""{"choices":[]}""").isEmpty())
        val args = JSONObject("""{"prompt":"x","path":"uploads/a.jpg","images":["uploads/b.png","uploads/a.jpg"]}""")
        assertEquals(listOf("uploads/a.jpg", "uploads/b.png"), com.lion.ai.tools.ImageAI.imagePaths(args))
        assertEquals("نسخة", com.lion.ai.tools.ImageAI.errorOf("""{"error":{"message":"نسخة"}}"""))
    }

    @Test
    fun imageAiIsRegisteredInMediaGroupWithPromptValidation() {
        val def = com.lion.ai.tools.AiTools.byName["image_ai"]
        assertTrue(def != null)
        assertEquals(com.lion.ai.tools.ToolGroup.MEDIA, def!!.group)
        assertTrue(def.description.contains("FLUX.2 klein"))
        assertTrue(com.lion.ai.tools.AiTools.REQUIRED_STRINGS["image_ai"]?.contains("prompt") == true)
        assertTrue(com.lion.ai.agent.ToolAgent.LEAN_TOOLS.contains("image_ai"))
    }

    @Test
    fun subtitleParsingTimingAndPlainText() {
        val srt = "1\n00:00:01,000 --> 00:00:03,000\nمرحباً\n\n2\n00:00:04,000 --> 00:00:06,500\nكيف حالك\nيا صديقي\n"
        val cues = com.lion.ai.tools.MediaText.parse(srt)
        assertEquals(2, cues.size)
        assertEquals("مرحباً", cues[0].text)
        assertEquals("كيف حالك\nيا صديقي", cues[1].text)
        assertTrue(com.lion.ai.tools.MediaText.isSubtitlePath("uploads/movie.srt"))
        assertTrue(!com.lion.ai.tools.MediaText.isSubtitlePath("uploads/clip.mp4"))
        val translated = srt.replace("مرحباً", "Hello").replace("كيف حالك", "How are you").replace("يا صديقي", "my friend")
        assertTrue(com.lion.ai.tools.MediaText.sameTiming(srt, translated))
        assertTrue(!com.lion.ai.tools.MediaText.sameTiming(srt, srt.replace("00:00:01,000", "00:00:09,000")))
        assertTrue(com.lion.ai.tools.MediaText.plainText(srt).contains("مرحباً"))
        assertTrue(!com.lion.ai.tools.MediaText.plainText(srt).contains("-->"))
        assertEquals("abc", com.lion.ai.tools.MediaText.cleanReply("```\nabc\n```"))
        assertTrue(com.lion.ai.tools.MediaText.dubMuxCommand("v.mp4", "a.wav", "o.mp4").contains("-map 0:v:0 -map 1:a:0"))
    }

    @Test
    fun translateSplitsLongTextAndVideoAutoSegments() {
        val chunks = com.lion.ai.tools.MediaTranslate.splitChunks("a\nb\nc\nd", 3)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 3 })
        val segs = com.lion.ai.tools.MediaInsights.autoSegments(120_000L, 3, 0)
        assertEquals(3, segs.size)
        assertEquals(0L, segs.first().startMs)
        assertEquals(40_000L, segs.first().endMs)
        assertEquals(120_000L, segs.last().endMs)
        val fixed = com.lion.ai.tools.MediaInsights.autoSegments(120_000L, 5, 45)
        assertEquals(2, fixed.size)
        assertEquals(45_000L, fixed.first().endMs)
    }

    @Test
    fun smartLibrarySearchUnderstandsArabicAndSynonyms() {
        val list = listOf(
            MediaLibrary.entry("media/song.mp3", MediaLibrary.Source.DOWNLOADED, 3_000_000, originUrl = "https://youtu.be/x", note = "فيروز"),
            MediaLibrary.entry("media/clip.mp4", MediaLibrary.Source.EDITED, 12_000_000, note = "مقطوعة"),
            MediaLibrary.entry("media/cat.png", MediaLibrary.Source.GENERATED, 500_000)
        )
        assertEquals("media/song.mp3", MediaLibrary.smartSearch(list, "اغنية فيروز").first().path)
        assertEquals("media/clip.mp4", MediaLibrary.smartSearch(list, "فيديو").first().path)
        assertEquals("media/cat.png", MediaLibrary.smartSearch(list, "صورة").first().path)
        assertTrue(MediaLibrary.smartSearch(list, "zzz").isEmpty())
        assertEquals(3, MediaLibrary.smartSearch(list, "").size)
    }

    @Test
    fun newMediaToolsAreRegisteredAndReachable() {
        val names = listOf("media_translate", "media_summarize", "media_shorts", "media_batch")
        names.forEach { name ->
            val def = com.lion.ai.tools.AiTools.byName[name]
            assertTrue("غير مسجلة: $name", def != null)
            assertEquals(com.lion.ai.tools.ToolGroup.MEDIA, def!!.group)
            assertTrue("وصف فارغ: $name", def.description.isNotBlank())
            assertTrue("LEAN_TOOLS ناقصة: $name", com.lion.ai.agent.ToolAgent.LEAN_TOOLS.contains(name))
            assertTrue("COMMON_TOOLS ناقصة: $name", com.lion.ai.web.WebToolBridge.COMMON_TOOLS.contains(name))
        }
        assertTrue(com.lion.ai.tools.AiTools.REQUIRED_STRINGS["media_translate"]?.contains("to") == true)
        assertTrue(com.lion.ai.tools.AiTools.REQUIRED_STRINGS["media_shorts"]?.contains("path") == true)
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
    fun inlineImageUrlInsideSentenceBecomesImageSegment() {
        // سابقاً كانت تُترك رابطاً فتظهر «روابط للتنزيل» لا صوراً (شكوى المستخدم)؛ الآن تُعرض صورة.
        val segs = com.lion.ai.ui.parseSegments("الصورة هنا https://cdn.test/photo.jpg في الجملة")
        assertEquals(listOf("https://cdn.test/photo.jpg"), segs.filterIsInstance<com.lion.ai.ui.Seg.Image>().map { it.url })
    }

    @Test
    fun bareVideoUrlBecomesVideoSegment() {
        val segs = com.lion.ai.ui.parseSegments("https://cdn.test/clip.mp4")
        assertTrue(segs.single() is com.lion.ai.ui.Seg.Video)
    }

    @Test
    fun bareStreamUrlBecomesVideoSegment() {
        val segs = com.lion.ai.ui.parseSegments("https://cdn.test/live/index.m3u8")
        assertTrue(segs.single() is com.lion.ai.ui.Seg.Video)
    }

    @Test
    fun insertFormUsesDisplayMarkersForStudioResults() {
        // نتيجة استوديو الوسائط تُدرَج في صندوق الكتابة بالصيغة التي يرسمها التطبيق.
        assertEquals("![](https://cdn.test/a.png)", com.lion.ai.ui.insertFormFor("https://cdn.test/a.png"))
        assertEquals("[[MEDIA:https://cdn.test/a.mp3]]", com.lion.ai.ui.insertFormFor("https://cdn.test/a.mp3"))
        assertEquals("[[MEDIA:https://cdn.test/a.mp4]]", com.lion.ai.ui.insertFormFor("https://cdn.test/a.mp4"))
        assertEquals("https://cdn.test/page", com.lion.ai.ui.insertFormFor("https://cdn.test/page"))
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

class MediaNoPlanTest {
    @Test
    fun readOnlyQuestionsAreNotActions() {
        listOf("ماذا في هذه الصورة؟", "اقرأ النص في الصورة", "حلل الصورة", "صف لي المقطع", "اشرح لي لقطة الشاشة", "ما هذا؟")
            .forEach { assertTrue(it, !com.lion.ai.core.MediaGuide.wantsAction(it)) }
    }

    @Test
    fun editRequestsAreActions() {
        listOf("قص الصورة", "صغّر الصورة", "حوّلها إلى png", "أضف نصاً على الصورة", "crop the image", "resize to 800", "ارفع الملف")
            .forEach { assertTrue(it, com.lion.ai.core.MediaGuide.wantsAction(it)) }
    }

    @Test
    fun kindOfByExtension() {
        assertEquals("image", com.lion.ai.core.MediaGuide.kindOf("uploads/37608.PNG"))
        assertEquals("video", com.lion.ai.core.MediaGuide.kindOf("uploads/a.mp4?x=1"))
        assertNull(com.lion.ai.core.MediaGuide.kindOf("uploads/a.txt"))
    }

    @Test
    fun resizeKeepsAspectAndClamps() {
        assertEquals(500 to 250, com.lion.ai.tools.ImageEdit.targetSize(1000, 500, 500, 0, 0))
        assertEquals(400 to 800, com.lion.ai.tools.ImageEdit.targetSize(1000, 2000, 0, 800, 0))
        assertEquals(1000 to 500, com.lion.ai.tools.ImageEdit.targetSize(4000, 2000, 0, 0, 1000))
        assertEquals(100, com.lion.ai.tools.ImageEdit.clampPercent(500))
    }

    @Test
    fun trimRangeValidated() {
        assertEquals(1_000_000L to 3_000_000L, com.lion.ai.tools.VideoEdit.rangeUs(1000, 3000))
        assertEquals(0L to 0L, com.lion.ai.tools.VideoEdit.rangeUs(0, 0))
        val bad = runCatching { com.lion.ai.tools.VideoEdit.rangeUs(5000, 1000) }
        assertTrue(bad.isFailure)
    }

    @Test
    fun authFailuresAreClassified() {
        assertTrue(com.lion.ai.tools.ImageToText.isAuthOrQuotaFailure("⚠️ خطأ 403 Forbidden"))
        assertTrue(!com.lion.ai.tools.ImageToText.isAuthOrQuotaFailure("⚠️ تعذر الاتصال بالشبكة"))
    }

    @Test
    fun keylessPayloadCarriesImagesAsDataUrls() {
        val img = com.lion.ai.data.ImageAttachment("a.jpg", "image/jpeg", "QUJD")
        val json = org.json.JSONObject(com.lion.ai.tools.ImageToText.keylessPayload(img, "صف"))
        val content = json.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals(2, content.length())
        assertTrue(content.getJSONObject(1).getJSONObject("image_url").getString("url").startsWith("data:image/jpeg;base64,"))
    }
}
