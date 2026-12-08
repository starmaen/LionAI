package com.lion.ai

import com.lion.ai.media.MediaQuality
import org.junit.Assert.assertEquals
import org.junit.Test

/** اختبار دورة الجودة اليدوية (زر ⚙ وشرائح الشاشة): نقية بلا أندرويد. */
class MediaQualityTest {

    @Test
    fun cycleGoesFromAutoUpThenBackToAuto() {
        assertEquals("1080p", MediaQuality.next(MediaQuality.AUTO))
        assertEquals("720p", MediaQuality.next("1080p"))
        assertEquals("480p", MediaQuality.next("720p"))
        assertEquals("360p", MediaQuality.next("480p"))
        assertEquals(MediaQuality.AUTO, MediaQuality.next("360p"))
    }

    @Test
    fun unknownLabelIsTreatedAsAuto() {
        assertEquals("1080p", MediaQuality.next("غير معروفة"))
    }

    @Test
    fun heightsMapToVideoSizeCap() {
        assertEquals(Int.MAX_VALUE, MediaQuality.heightOf(MediaQuality.AUTO))
        assertEquals(1080, MediaQuality.heightOf("1080p"))
        assertEquals(720, MediaQuality.heightOf("720p"))
        assertEquals(480, MediaQuality.heightOf("480p"))
        assertEquals(360, MediaQuality.heightOf("360p"))
    }

    @Test
    fun stepsAreTheFiveExpectedChoices() {
        assertEquals(listOf("تلقائي", "1080p", "720p", "480p", "360p"), MediaQuality.STEPS)
    }
}
