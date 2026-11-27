package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.ToolCallCodec

/**
 * LION-TOOL-FIX-1: اختبار محلّل بروتوكول الأدوات النصي [[TOOL]]…[[/TOOL]] —
 * نداء سليم يُحلّل بالكامل (الاسم + الوسائط)، والصيغ المعطوبة
 * (إغلاق بـ [[TOOL]] بدل [[/TOOL]]، JSON مقطوع، أداة غير معروفة) لا تنتج نداءات خاطئة.
 */
class ToolCallCodecTest {
    private val known = setOf("file_read", "todo_write")

    @Test fun wellFormedToolCallParses() {
        val calls = ToolCallCodec.parse(
            "سأقرأ الملف الآن.\n[[TOOL]]{\"name\":\"file_read\",\"args\":{\"path\":\"a.kt\"}}[[/TOOL]]",
            known
        )
        assertEquals(1, calls.size)
        assertEquals("file_read", calls[0].name)
        assertEquals("a.kt", calls[0].args.getString("path"))
        assertTrue(calls[0].raw.contains("file_read"))
    }

    @Test fun nameAndToolKeysAreEquivalentInWellFormedBlock() {
        val calls = ToolCallCodec.parse(
            "[[TOOL]]{\"tool\":\"file_read\",\"arguments\":{\"path\":\"b.kt\"}}[[/TOOL]]",
            known
        )
        assertEquals(1, calls.size)
        assertEquals("file_read", calls[0].name)
        assertEquals("b.kt", calls[0].args.getString("path"))
    }

    @Test fun brokenClosingMarkerStillRecoversTheCall() {
        // صيغة معطوبة شائعة: إغلاق بـ [[TOOL]] بدل [[/TOOL]].
        val calls = ToolCallCodec.parse(
            "[[TOOL]]{\"name\":\"todo_write\",\"args\":{\"items\":[]}}[[TOOL]]",
            known
        )
        assertEquals(1, calls.size)
        assertEquals("todo_write", calls[0].name)
    }

    @Test fun truncatedJsonInsideBlockYieldsNoCall() {
        val calls = ToolCallCodec.parse(
            "[[TOOL]]{\"name\":\"file_read\",\"args\":{\"path\":",
            known
        )
        assertTrue("JSON مقطوع يجب ألا يُنتج نداءاً", calls.isEmpty())
    }

    @Test fun unknownToolNameIsDroppedNotGuessed() {
        val calls = ToolCallCodec.parse(
            "[[TOOL]]{\"name\":\"does_not_exist\",\"args\":{}}[[/TOOL]]",
            known
        )
        assertTrue(calls.isEmpty())
    }
}
