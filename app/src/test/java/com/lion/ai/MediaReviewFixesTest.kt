package com.lion.ai

import android.content.SharedPreferences
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.ToolAgent
import com.lion.ai.data.ImageAttachment
import com.lion.ai.data.MediaDownloader
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaPlayback
import com.lion.ai.tools.ImageToText
import com.lion.ai.tools.MediaInsights
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MediaReviewFixesTest {
    @Before fun setUp() = ImageToText.resetState()

    @After fun tearDown() = ImageToText.resetState()

    @Test fun visionLookupNeverReadsTheWholeStore() {
        val base = FakePrefs(linkedMapOf("api_key_gemini" to "k"))
        val prefs = object : SharedPreferences by base {
            override fun getAll(): MutableMap<String, *> = error("prefs.all")
        }
        ImageToText.candidates(prefs)
        ImageToText.otherAdded(prefs, emptyList())
    }

    @Test fun addedTextModelProviderIsTriedAndRemembered() {
        val prefs = FakePrefs(linkedMapOf("api_key_groq" to "k", "model_groq" to "llama-3.3-70b-versatile"))
        ImageToText.askProvider = { _, id, _, _, _ -> "وصف من $id" }
        ImageToText.transport = { _, _, _ -> 500 to "" }
        assertEquals("وصف من groq", ImageToText.describe(prefs, ImageAttachment("a.png", "image/png", "QUJD"), ""))
        assertEquals("groq", prefs.getString("vision_last_winner", null))
    }

    @Test fun mediaToolsAreInTheLeanSet() {
        listOf("image_info", "media_probe", "media_info", "media_convert", "media_extract_audio")
            .forEach { assertTrue(it, it in ToolAgent.LEAN_TOOLS) }
    }

    @Test fun mediaModeSkipsPlans() {
        assertFalse(ToolAgent.plansApply(ChatMode.MEDIA))
        assertTrue(ToolAgent.plansApply(ChatMode.CODE))
    }

    @Test fun playlistIsCapped() {
        assertTrue("--playlist-end 3" in MediaOps.ytDlpCommand("u", "o", true, "", true, 3))
        assertFalse("--playlist-end" in MediaOps.ytDlpCommand("u", "o", true, "", false, 3))
    }

    @Test fun highlightsPickTheLoudPart() {
        val log = (0 until 120).joinToString("\n") {
            "frame:$it pts:0 pts_time:$it\nlavfi.astats.Overall.RMS_level=${if (it in 60..89) -10 else -60}"
        }
        val picked = MediaInsights.highlightSegments(MediaInsights.parseLoudness(log), 120_000, 1, 30)
        assertEquals(60_000L, picked.single().startMs)
    }

    @Test fun embeddedYouTubeReportsPosition() {
        assertTrue("lionCall('time'" in MediaLinks.embedPage("dQw4w9WgXcQ"))
    }

    @Test fun staleFallbackAndPositionAreIgnored() {
        assertFalse(MediaPlayback.stillWanted("", "https://a/x.mp4"))
        assertFalse(MediaPlayback.stillWanted("https://a/y.mp4", "https://a/x.mp4"))
    }

    @Test fun partialDownloadIsDeleted() {
        val f = File.createTempFile("part", ".bin")
        runCatching { MediaDownloader.writeOrDelete(f) { throw IOException("cut") } }
        assertFalse(f.exists())
    }

    @Test fun onlyFilesInsideTheFolderAreAccepted() {
        val root = File("/data/app/workspace")
        assertTrue(MediaDownloader.isInside(File(root, "media/a.mp3"), root))
        assertFalse(MediaDownloader.isInside(File(root, "../shared_prefs/a.xml"), root))
        assertFalse(MediaDownloader.isInside(File("/data/app/workspace2/a"), root))
    }
}
