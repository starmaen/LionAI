package com.lion.ai

import com.lion.ai.media.MediaRecall
import com.lion.ai.ui.Seg
import com.lion.ai.ui.parseSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeneratedMediaTest {
    private val reply = "ها هي:\n![خلفية](media/gen-1798835990728.jpg)"

    @Test
    fun workspaceImagePathRendersAsImage() {
        val images = parseSegments(reply).filterIsInstance<Seg.Image>().map { it.url }
        assertEquals(listOf("media/gen-1798835990728.jpg"), images)
    }

    @Test
    fun showTheImageReturnsTheLastOne() {
        assertEquals(
            "![الصورة](media/gen-1798835990728.jpg)",
            MediaRecall.reply("عرض الصوره", listOf(reply, "لا يوجد")) { true }
        )
    }

    @Test
    fun otherRequestsGoToTheProvider() {
        assertNull(MediaRecall.reply("اعرض صورة قطة", listOf(reply)) { true })
        assertNull(MediaRecall.reply("اعرض الصورة", listOf(reply)) { false })
    }
}
