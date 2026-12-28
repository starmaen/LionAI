package com.lion.ai

import com.lion.ai.media.MediaBrowser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeResultsPageTest {
    @Test
    fun readsVideosFromDesktopResultsPage() {
        val html = """<script>var ytInitialData = {"c":[{"videoRenderer":{"videoId":"dQw4w9WgXcQ","title":{"runs":[{"text":"أغنية"}]}}}]};</script>"""
        assertEquals("dQw4w9WgXcQ", MediaBrowser.parseResultsPage(html).single().id)
        assertTrue(MediaBrowser.parseResultsPage("<html></html>").isEmpty())
    }
}
