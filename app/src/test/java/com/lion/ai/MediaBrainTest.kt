package com.lion.ai

import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.MediaBrain
import com.lion.ai.media.MediaBrain.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaBrainTest {
    @Test fun usersPhrasingsMeanPlay() {
        listOf("اريظ ان استمع الى اغنية فيروز", "اريد اغنية ام كلثوم", "اسمعني اغنية", "اعرض فيلم قديم", "شغل اغنية ما")
            .forEach { assertEquals(it, Intent.PLAY, (MediaBrain.obvious(it) ?: MediaBrain.fallback(it)).intent) }
    }

    @Test fun editTranslateMergeAreFileWork() {
        listOf("اريد تعديل فيديو", "ترجم المقطع", "ادمج الفيديوين", "قص الاغنية")
            .forEach { assertEquals(it, Intent.FILE, MediaBrain.obvious(it)?.intent) }
    }

    @Test fun questionsAreNotActions() {
        assertNull(MediaBrain.obvious("كيف اعدل فيديو"))
        assertEquals(Intent.CHAT, MediaBrain.fallback("اريد كلمات اغنية فيروز").intent)
    }

    @Test fun parsesModelDecision() {
        val plan = MediaBrain.parse("```json\n{\"intent\":\"play\",\"query\":\"أغنية فيروز\"}\n```")
        assertEquals(Intent.PLAY, plan?.intent)
        assertEquals("أغنية فيروز", plan?.query)
        assertNull(MediaBrain.parse("{\"intent\":\"play\",\"query\":\"\"}"))
        assertNull(MediaBrain.parse("لا أعرف"))
    }

    @Test fun unrelatedSiteResultsAreDropped() {
        val picks = listOf(
            MediaAutoBlock.Pick("أخبار الاقتصاد", "https://a.example/x.mp4", false),
            MediaAutoBlock.Pick("فيروز - زهرة المدائن", "https://a.example/y.mp3", false),
        )
        assertEquals(1, MediaBrain.relevant(picks, "اغنية فيروز").size)
    }
}
