package com.lion.ai

import com.lion.ai.media.MediaAct
import com.lion.ai.media.MediaAct.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaActTest {
    @Test
    fun directCommandsAreRecognized() {
        assertEquals(Kind.EXTRACT_AUDIO, MediaAct.kind("استخرج الصوت من الفيديو"))
        assertEquals(Kind.MAKE_VIDEO, MediaAct.kind("ادمج الصوت مع الصورة"))
        assertEquals(Kind.MAKE_VIDEO, MediaAct.kind("اصنع فيديو 5 ثواني من الصورة"))
        assertEquals(Kind.TEXT_IMAGE, MediaAct.kind("صمم صورة مكتوب عليها: كل عام وأنتم بخير"))
        assertEquals("كل عام وأنتم بخير", MediaAct.overlayText("صمم صورة مكتوب عليها: كل عام وأنتم بخير"))
        assertEquals(5, MediaAct.seconds("اصنع فيديو 5 ثواني"))
    }

    @Test
    fun otherRequestsGoToTheProvider() {
        assertNull(MediaAct.kind("كيف استخرج الصوت من فيديو"))
        assertNull(MediaAct.kind("اعرض فيديو عن دمشق"))
        assertNull(MediaAct.kind("أنشئ صورة عن الماضي"))
    }

    @Test
    fun latestReferenceWins() {
        val chat = listOf("![a](media/a.jpg)", "[[VIDEO:media/v.mp4]]", "![b](media/b.png)")
        assertEquals("media/b.png", MediaAct.latest(chat, MediaAct.IMAGES))
        assertEquals("media/v.mp4", MediaAct.latest(chat, setOf("mp4")))
    }
}
