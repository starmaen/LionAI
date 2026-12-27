package com.lion.ai

import com.lion.ai.media.MediaKit
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaOps
import com.lion.ai.ui.MediaScreenMode
import com.lion.ai.ui.MediaScreenRoutes
import com.lion.ai.ui.MediaWindowSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-MEDIA-GUARD: كل ما في طبقة الوسائط النقية (تحليل الروابط، أوامر ffmpeg/yt-dlp، المكتبة،
 * جدول القدرات، توجيه الشاشة) محمي هنا. الاختبارات بلا أندرويد فتعمل في CI على JVM.
 */
class MediaLinksTest {

    @Test
    fun detectsEveryYouTubeUrlShape() {
        val shapes = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42s",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ"
        )
        shapes.forEach { url ->
            assertEquals("لم يُستخرج المعرّف من: $url", "dQw4w9WgXcQ", MediaLinks.youtubeId(url))
            val ref = MediaLinks.classify(url)
            assertNotNull("لم يُصنَّف: $url", ref)
            assertTrue("يجب أن يحتاج إطار يوتيوب: $url", ref!!.needsEmbed)
        }
    }

    @Test
    fun startTimeIsParsedFromEveryCommonForm() {
        assertEquals(42, MediaLinks.classify("https://youtu.be/dQw4w9WgXcQ?t=42")!!.startSec)
        assertEquals(90, MediaLinks.classify("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1m30s")!!.startSec)
        assertEquals(125, MediaLinks.classify("https://www.youtube.com/watch?v=dQw4w9WgXcQ&start=125")!!.startSec)
        assertEquals(3661, MediaLinks.parseClock("1h1m1s"))
        assertEquals(0, MediaLinks.parseClock("غير رقم"))
    }

    @Test
    fun playlistAndDirectFilesAreDistinguished() {
        val list = MediaLinks.classify("https://www.youtube.com/playlist?list=PL1234567890")
        assertNotNull(list)
        assertTrue(list!!.isPlaylist)

        val mp3 = MediaLinks.classify("https://example.com/audio/song.mp3")
        assertTrue("mp3 يُشغَّل بمشغّل ملفات", mp3!!.isDirect)
        assertEquals(MediaLinks.Kind.AUDIO, mp3.kind)

        assertEquals(MediaLinks.Kind.IMAGE, MediaLinks.classify("https://example.com/cat.png")?.kind)
        assertEquals(MediaLinks.Kind.VIDEO, MediaLinks.classify("https://example.com/clip.webm")?.kind)
        assertEquals(MediaLinks.Kind.IMAGE, MediaLinks.classify("media/cat.png")?.kind)
        assertNull(MediaLinks.classify("نص عادي بلا رابط"))
    }

    @Test
    fun markerRoundTripCarriesUrl() {
        val marker = MediaLinks.marker("https://youtu.be/dQw4w9WgXcQ")
        assertTrue(marker, marker.startsWith("[[MEDIA:"))
        assertTrue(marker.contains("dQw4w9WgXcQ"))
        val ref = MediaLinks.classify(marker.removePrefix("[[MEDIA:").removeSuffix("]]"))
        assertNotNull("الماركر بعد التحليل يجب أن يبقى رابطاً صالحاً", ref)
    }

    @Test
    fun embedUrlUsesPrivacyHostAndKeepsStart() {
        val embed = MediaLinks.embedUrl("dQw4w9WgXcQ", 90, autoplay = true)
        assertTrue(embed, embed.contains("youtube-nocookie.com/embed/dQw4w9WgXcQ"))
        assertTrue(embed, embed.contains("start=90"))
        assertTrue(embed, embed.contains("autoplay=1"))
        assertTrue(MediaLinks.thumbUrl("dQw4w9WgXcQ").contains("dQw4w9WgXcQ"))
        assertTrue(MediaLinks.youTubeSearchUrl("فيروز").startsWith("https://www.youtube.com/results?search_query="))
    }

    @Test
    fun promptRuleMentionsTheMarkerSoWeakModelsLearnIt() {
        assertTrue(MediaLinks.PROMPT_RULE.contains("[[MEDIA:"))
        assertTrue(MediaLinks.PROMPT_RULE.contains("media_present"))
        assertTrue(MediaLinks.PROMPT_RULE.contains("media_do"))
    }
}

class MediaScreenRoutesTest {

    @Test
    fun mapsEachKindToItsStage() {
        assertEquals(MediaScreenMode.YOUTUBE, MediaScreenRoutes.request("https://youtu.be/dQw4w9WgXcQ")?.mode)
        assertEquals(MediaScreenMode.DIRECT, MediaScreenRoutes.request("https://cdn.example.com/a.mp4")?.mode)
        assertEquals(MediaScreenMode.AUDIO, MediaScreenRoutes.request("media/song.mp3")?.mode)
        assertEquals(MediaScreenMode.IMAGE, MediaScreenRoutes.request("https://cdn.example.com/a.png")?.mode)
        assertEquals(MediaScreenMode.BROWSER, MediaScreenRoutes.request("https://example.com/page")?.mode)
    }

    @Test
    fun startSecondsAndTitleSurviveRouting() {
        val request = MediaScreenRoutes.request("https://youtu.be/dQw4w9WgXcQ?t=90", "عنوان")
        assertEquals(90, request?.startSec)
        assertEquals("عنوان", request?.title)
    }

    @Test
    fun emptyUrlIsRejected() {
        assertNull(MediaScreenRoutes.request("   "))
        assertNull(MediaScreenRoutes.request("كلمة"))
        assertFalse(MediaScreenRoutes.canPlayDirectly("كلمة"))
        assertTrue(MediaScreenRoutes.canPlayDirectly("media/song.mp3"))
    }

    @Test
    fun windowSizeCycles() {
        assertEquals(MediaWindowSize.WIDE, MediaWindowSize.SMALL.next())
        assertEquals(MediaWindowSize.FULL, MediaWindowSize.WIDE.next())
        assertEquals(MediaWindowSize.SMALL, MediaWindowSize.FULL.next())
    }
}

class MediaOpsTest {

    @Test
    fun convertCommandTrimsScalesAndMutes() {
        val command = MediaOps.convertCommand("in.mkv", "out.mp4", "mp4", maxSide = 720, startMs = 15_000, endMs = 45_000)
        assertTrue(command, command.startsWith("ffmpeg"))
        assertTrue(command, command.contains("-ss 15.000"))
        assertTrue(command, command.contains("-t 30.000"))
        assertTrue(command, command.contains("scale="))
        assertTrue(command, command.contains("out.mp4"))
        assertTrue(command, command.contains("libx264"))
    }

    @Test
    fun muteDropsAudioStream() {
        assertTrue(MediaOps.convertCommand("in.mp4", "out.mp4", "mp4", mute = true).contains("-an"))
    }

    @Test
    fun pathsAreQuotedAgainstShellInjection() {
        val evil = "a; rm -rf /.mp4"
        val command = MediaOps.convertCommand(evil, "out.mp4", "mp4")
        assertTrue(command, command.contains("'a; rm -rf /.mp4'"))
    }

    @Test
    fun audioExtractionNeverGetsVideoFlags() {
        val command = MediaOps.extractAudioCommandClean("clip.mp4", "song.mp3", "mp3", "192k")
        assertFalse("‎-movflags خاص بالفيديو: $command", command.contains("+faststart"))
        assertTrue(command, command.contains("-vn"))
        assertTrue(command, command.contains("192k"))
    }

    @Test
    fun ytDlpCommandsRequestTheRightStream() {
        val audio = MediaOps.ytDlpCommand("https://youtu.be/dQw4w9WgXcQ", "media/%(title)s.%(ext)s", audioOnly = true)
        assertTrue(audio, audio.contains("--extract-audio") || audio.contains("-x"))
        assertTrue(audio, audio.contains("--audio-format mp3"))
        val video = MediaOps.ytDlpCommand("https://youtu.be/dQw4w9WgXcQ", "media/x.%(ext)s", audioOnly = false, format = "720")
        assertTrue(video, video.contains("height<=720"))
        assertTrue(video, video.contains("--merge-output-format mp4"))
    }

    @Test
    fun namesAndExtensionsAreSafe() {
        assertEquals("mp3", MediaOps.extensionFor("mp3", "mp3"))
        assertEquals("mp4", MediaOps.extensionFor("mp4", "mp4"))
        assertEquals("mp4", MediaOps.extensionFor("غير معروف", "mp4"))
        val name = MediaOps.safeName("اسم ملف: صعب/جداً \"x\"", "fallback")
        assertFalse(name, name.contains('/'))
        assertFalse(name, name.contains('"'))
        assertTrue(name.isNotBlank())
        assertEquals("192k", MediaOps.normalizeBitrate("192"))
        assertEquals("192k", MediaOps.normalizeBitrate("غريب"))
    }

    @Test
    fun probeParsingExtractsDurationAndDimensions() {
        val output = """
            duration=125.5
            width=1920
            height=1080
            codec_name=h264
            bit_rate=128000
            format_name=mov,mp4,m4a
        """.trimIndent()
        val probe = MediaOps.parseProbe(output)
        assertEquals("125.5", probe["duration"])
        assertEquals("1920", probe["width"])
        val text = MediaOps.describeProbe(probe)
        assertTrue(text, text.contains("2:05"))
        assertTrue(text, text.contains("1920×1080"))
        assertTrue(text, text.contains("128 kbps"))
    }

    @Test
    fun probeParsingIgnoresNoiseAndEmptyValues() {
        val probe = MediaOps.parseProbe("N/A=x\n\nbadline\nduration=N/A\nheight=720")
        assertEquals("720", probe["height"])
        assertFalse("N/A لا تُحفظ كمعلومة", probe.containsKey("duration"))
    }

    @Test
    fun clockFormatsHoursAndMinutes() {
        assertEquals("0:05", MediaLinks.clock(5))
        assertEquals("3:41", MediaLinks.clock(221))
        assertEquals("1:01:01", MediaLinks.clock(3661))
    }
}

class MediaLibraryTest {

    private fun entries(): List<MediaLibrary.Entry> = listOf(
        MediaLibrary.entry("media/song.mp3", MediaLibrary.Source.DOWNLOADED, 3_000_000, originUrl = "https://youtu.be/x", note = "فيروز"),
        MediaLibrary.entry("media/clip.mp4", MediaLibrary.Source.EDITED, 12_000_000, note = "مقطوعة"),
        MediaLibrary.entry("media/cat.png", MediaLibrary.Source.GENERATED, 500_000),
        MediaLibrary.entry("media/doc.pdf", MediaLibrary.Source.IMPORTED, 90_000)
    )

    @Test
    fun kindIsInferredFromExtension() {
        val list = entries()
        assertEquals(MediaLibrary.Kind.AUDIO, list[0].kindOf)
        assertEquals(MediaLibrary.Kind.VIDEO, list[1].kindOf)
        assertEquals(MediaLibrary.Kind.IMAGE, list[2].kindOf)
        assertEquals(MediaLibrary.Kind.PDF, list[3].kindOf)
    }

    @Test
    fun searchMatchesNameNoteAndOrigin() {
        val list = entries()
        assertEquals(1, MediaLibrary.search(list, "فيروز").size)
        assertEquals(1, MediaLibrary.search(list, "youtu.be").size)
        assertEquals(4, MediaLibrary.search(list, "").size)
        assertEquals(0, MediaLibrary.search(list, "zzz").size)
    }

    @Test
    fun kindFilterNarrowsResults() {
        val list = entries()
        assertEquals(1, MediaLibrary.ofKind(list, MediaLibrary.Kind.AUDIO).size)
        assertEquals(4, MediaLibrary.ofKind(list, null).size)
    }

    @Test
    fun addReplacesSamePathAndKeepsNewestFirst() {
        var list = emptyList<MediaLibrary.Entry>()
        list = MediaLibrary.add(list, entries()[0])
        list = MediaLibrary.add(list, entries()[1])
        list = MediaLibrary.add(list, entries()[0].copy(bytes = 1))
        assertEquals(2, list.size)
        assertEquals(1L, list.first().bytes)
    }

    @Test
    fun serializeRoundTripsThroughParse() {
        val list = entries()
        val back = MediaLibrary.parse(MediaLibrary.serialize(list))
        assertEquals(list.size, back.size)
        assertEquals(list[0].originUrl, back[0].originUrl)
        assertEquals(list[0].name, back[0].name)
        assertEquals(MediaLibrary.Kind.AUDIO, back[0].kind)
        assertEquals(list[1].bytes, back[1].bytes)
    }

    @Test
    fun renderListsPathsForTheModel() {
        val text = MediaLibrary.render(entries())
        assertTrue(text, text.contains("media/song.mp3"))
        assertTrue(text, text.contains("مكتبة الوسائط"))
        assertTrue(MediaLibrary.render(emptyList()).contains("فارغة"))
    }

    @Test
    fun sizesAreHumanReadable() {
        assertTrue(MediaLibrary.humanSize(3_000_000).contains("MB"))
        assertTrue(MediaLibrary.humanSize(500).contains("B"))
    }

    @Test
    fun mediaPathDetection() {
        assertTrue(MediaLibrary.isMediaPath("media/song.mp3"))
        assertTrue(MediaLibrary.isMediaPath("uploads/x.mp4"))
        assertFalse(MediaLibrary.isMediaPath("src/main/Main.kt"))
    }
}

class MediaKitTest {

    private val known = setOf(
        "media_capabilities", "media_library", "media_present", "media_search", "media_probe", "media_info",
        "media_fetch", "media_download", "media_convert", "media_extract_audio", "media_do",
        "image_generate", "image_edit", "image_read", "video_read", "video_trim", "video_edit", "video_fx", "audio_edit",
        "arabic_text", "media_sites"
    )

    @Test
    fun everyOpResolvesToARegisteredTool() {
        MediaKit.Op.values().forEach { op ->
            assertTrue("عملية بلا أداة مسجّلة: ${op.id}", MediaKit.availableTools(op, known).isNotEmpty())
            assertNotNull(MediaKit.describe(op, known))
        }
    }

    @Test
    fun promptTableMentionsEveryOp() {
        val table = MediaKit.promptTable(known)
        MediaKit.Op.values().forEach { op ->
            assertTrue("الجدول يغفل ${op.id}", table.contains(op.id))
        }
        assertTrue("جدول بلا أدوات يجب أن يكون فارغاً", MediaKit.promptTable(emptySet()).isEmpty())
    }

    @Test
    fun opLookupAcceptsAliases() {
        assertEquals(MediaKit.Op.EXTRACT_AUDIO, MediaKit.op("extract_audio"))
        assertEquals(MediaKit.Op.EXTRACT_AUDIO, MediaKit.op(" Extract_Audio "))
        assertNull(MediaKit.op("لا يوجد"))
        assertTrue(MediaKit.isMediaTool("media_present"))
        assertTrue(MediaKit.allToolNames().contains("media_do"))
    }

    @Test
    fun fallbackHintSuggestsAlternativeTool() {
        val hint = MediaKit.fallbackHint("media_fetch", known)
        assertTrue(hint, hint.contains("media_download"))
    }
}
