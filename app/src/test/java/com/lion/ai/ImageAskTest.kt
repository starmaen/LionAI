package com.lion.ai

import com.lion.ai.media.ImageAsk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageAskTest {
    @Test
    fun generationRequestsAreRecognized() {
        assertTrue(ImageAsk.isGenerate("اعد انشاء الصوره وعرضها بهذا الشكل"))
        assertTrue(ImageAsk.isGenerate("طلبت توليد صورة معبرة عن الماضي"))
        assertTrue(ImageAsk.isGenerate("صمم لي غلاف فيسبوك"))
    }

    @Test
    fun otherQuestionsAreLeftToTheProvider() {
        assertFalse(ImageAsk.isGenerate("اعرض الصوره الجديده"))
        assertFalse(ImageAsk.isGenerate("كيف اصمم شعار"))
        assertFalse(ImageAsk.isGenerate("صف هذه الصورة"))
    }

    @Test
    fun badProviderAnswerFallsBackToTheRequest() {
        assertEquals("غلاف", ImageAsk.pick("![x](media/a.jpg)", "غلاف"))
        assertEquals("warm nostalgic cover art", ImageAsk.pick("warm nostalgic cover art", "غلاف"))
    }
}
