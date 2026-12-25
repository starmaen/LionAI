package com.lion.ai

import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.SongPreviews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongSourcesTest {
    @Test fun searchEnginesAndSearchPagesAreNotMedia() {
        listOf(
            "https://lite.duckduckgo.com/lite/", "https://lite.duckduckgo.com/lite/?q=x",
            "https://www.google.com/search?q=x", "https://site.example/", "https://site.example/?s=x",
            "https://site.example/search/x"
        ).forEach { assertFalse(it, MediaAutoBlock.playableCandidate(it)) }
    }

    @Test fun realMediaPagesStay() {
        listOf("https://site.example/watch/123", "https://site.example/song.mp3", "https://site.example/?p=55")
            .forEach { assertTrue(it, MediaAutoBlock.playableCandidate(it)) }
    }

    @Test fun previewResultsAreParsedAndLabelled() {
        val picks = SongPreviews.parse(
            """{"results":[{"trackName":"أ","artistName":"ب","previewUrl":"https://a.example/x.m4a"},{"trackName":"بلا رابط"}]}"""
        )
        assertEquals("https://a.example/x.m4a", picks.single().url)
        assertTrue("30" in picks.single().title)
    }

    @Test fun requestWordsAreDroppedFromTheSongQuery() {
        assertEquals("فيروز", SongPreviews.term("شغل اغنية فيروز"))
        assertTrue(SongPreviews.wants("بدي اغنية لفيروز"))
        assertFalse(SongPreviews.wants("فيلم جديد"))
    }

    @Test fun replySaysWhenYouTubeDidNotAnswer() {
        val only = listOf(MediaAutoBlock.Pick("x", "https://a.example/x.m4a", false))
        assertTrue("youtube.com/results" in MediaAutoBlock.directReply("اغنية فيروز", only))
    }
}
