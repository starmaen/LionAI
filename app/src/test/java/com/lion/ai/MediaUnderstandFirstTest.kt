package com.lion.ai

import com.lion.ai.agent.ChatMode
import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.web.SearchPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaUnderstandFirstTest {
    @Test fun requestsThatNeedUnderstandingReachTheProvider() {
        listOf(
            "اريد تعديل فيديو", "ممكن تعدل هذا الفيديو", "قص الفيديو من الثانية 5",
            "ممكن اضافة موسيقى على المقطع", "كيف اشغل فيديو على الهاتف", "لا تشغل اغاني",
            "اريد فيديو عن الكلب"
        ).forEach {
            assertFalse(it, MediaAutoBlock.isPlainPlayCommand(it))
            assertFalse(it, SearchPaths.mediaAnswersDirectly(ChatMode.MEDIA, false, it))
        }
    }

    @Test fun clearPlayCommandsStillRunDirectly() {
        listOf("شغل اغنية فيروز", "عرض فيلم النصابين", "ابحث في اليوتيوب عن فيروز")
            .forEach { assertTrue(it, MediaAutoBlock.isPlainPlayCommand(it)) }
    }

    @Test fun noCardsUnderAClarifyingQuestion() {
        val picks = listOf(MediaAutoBlock.Pick("x", "https://youtu.be/abc12345678", true))
        assertEquals("أي مقطع تقصد؟", MediaAutoBlock.ensureCards("أي مقطع تقصد؟", picks))
    }

    @Test fun sitePagesAreNotAutomaticCards() {
        assertFalse(MediaAutoBlock.isDirectMedia("https://example.com/movie/123"))
        assertTrue(MediaAutoBlock.isDirectMedia("https://example.com/live.m3u8?t=1"))
    }
}
