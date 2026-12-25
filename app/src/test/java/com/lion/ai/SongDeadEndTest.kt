package com.lion.ai

import com.lion.ai.agent.ChatMode
import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.web.SearchPaths
import org.junit.Assert.assertTrue
import org.junit.Test

class SongDeadEndTest {
    @Test fun songRequestGetsResultsInGeneralAndMedia() {
        listOf("اعطني اغنية نعناعة لمحمد منير", "سمعني نعناعة").forEach {
            assertTrue(it, SearchPaths.mediaAnswersDirectly(ChatMode.GENERAL, false, it))
            assertTrue(it, SearchPaths.mediaAnswersDirectly(ChatMode.MEDIA, false, it))
        }
    }

    @Test fun emptySearchStillGivesLinksAndReason() {
        val reply = MediaAutoBlock.missReply("اغنية نعناعة", "SocketTimeoutException: x")
        assertTrue("youtube.com/results" in reply && "SocketTimeoutException" in reply)
    }
}
