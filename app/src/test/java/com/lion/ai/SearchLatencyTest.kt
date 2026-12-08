package com.lion.ai

import com.lion.ai.core.TimeBox
import com.lion.ai.media.MediaAutoBlock
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-TIMEBOX: البحث لا يُعلَّق على أبطأ موقع، وطلبات التشغيل بصيغ المصدر (تشغيل/مشاهدة/عرض)
 * تُكتشف (شكوى المستخدم: «طلبت المشاهدة أو العرض أو التشغيل ولم أحصل على جواب»).
 */
class SearchLatencyTest {

    @Test fun slowJobReturnsFallbackQuickly() {
        runBlocking {
            val slow = TimeBox.start(listOf("d")) {
                delay(10_000)
                listOf("late")
            }
            val started = System.currentTimeMillis()
            val got = TimeBox.await(slow, 200L, listOf("fallback"))
            assertEquals(listOf("fallback"), got)
            assertTrue(System.currentTimeMillis() - started < 3_000L)
        }
    }

    @Test fun fastJobReturnsItsValue() {
        runBlocking {
            val fast = TimeBox.start(emptyList<String>()) { listOf("ok") }
            assertEquals(listOf("ok"), TimeBox.await(fast, 3_000L, emptyList()))
        }
    }

    @Test fun failingJobTurnsIntoDefault() {
        runBlocking {
            val bad = TimeBox.start(listOf("default")) { error("boom") }
            assertEquals(listOf("default"), TimeBox.await(bad, 3_000L, emptyList()))
        }
    }

    @Test fun playRequestsWithNounVerbsAreDetected() {
        assertTrue(MediaAutoBlock.shouldBuild("اريد تشغيل اغنيه معروفه"))
        assertTrue(MediaAutoBlock.shouldBuild("عرض فيلم النصابين"))
        assertTrue(MediaAutoBlock.shouldBuild("ابي اسمع اغنيه ام كلثوم"))
    }
}
