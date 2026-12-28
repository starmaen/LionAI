package com.lion.ai

import com.lion.ai.media.MediaBrowser
import org.junit.Assert.assertEquals
import org.junit.Test

class YouTubeSearchFallbackTest {
    @Test fun androidClientRenderersAreRead() {
        val body = """{"a":[{"compactVideoRenderer":{"videoId":"abcdefghijk","title":{"runs":[{"text":"طل الصباح"}]}}},
            {"videoWithContextRenderer":{"videoId":"ABCDEFGHIJK","headline":{"runs":[{"text":"وديع الصافي"}]}}}]}"""
        assertEquals(listOf("طل الصباح", "وديع الصافي"), MediaBrowser.parseYouTubei(body, 5).map { it.title })
    }

    @Test fun ytDlpLinesAreRead() {
        val hits = MediaBrowser.parseYtDlpSearch("WARNING: x\nabcdefghijk\tطل الصباح\n")
        assertEquals("طل الصباح", hits.single().title)
    }
}
