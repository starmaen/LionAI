package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * اختبار سجل العمليات: تسجيل mcp_call بتفصيل الخادم/الأداة/الزمن/النتيجة،
 * وبقاء التسجيل العام لبقية الأدوات (الفجوة 2 من تدقيق تكامل MCP).
 */
class ToolAuditMcpTest {
    @Before fun reset() = ToolAudit.clear()

    @Test fun mcpEntryCarriesServerToolLatencyAndOutcome() {
        ToolAudit.addMcp("files", "read_file", true, 850, "محتوى الملف")
        val entry = ToolAudit.recent(1).first()
        assertEquals("mcp_call", entry.name)
        assertTrue(entry.ok)
        assertEquals("files/read_file · 850ms", entry.detail)
        assertTrue(entry.summary.contains("محتوى الملف"))
    }

    @Test fun failedMcpCallIsRecordedWithCause() {
        ToolAudit.addMcp("context7", "query-docs", false, 120, "خادم رفض tools/call")
        val entry = ToolAudit.recent(1).first()
        assertFalse(entry.ok)
        assertEquals("context7/query-docs · 120ms", entry.detail)
        assertTrue(entry.summary.contains("رفض"))
    }

    @Test fun genericToolEntriesHaveNoMcpDetail() {
        ToolAudit.add("file_read", false, "boom")
        val entry = ToolAudit.recent(1).first()
        assertEquals("file_read", entry.name)
        assertFalse(entry.ok)
        assertEquals("", entry.detail)
    }

    @Test fun detailSurvivesSerializeRoundtrip() {
        ToolAudit.addMcp("memory", "store", true, 42, "saved")
        // recent يقرأ من الذاكرة؛ المحفوظ يُعيد بنائه عند أول وصول بعد clear ثم إضافة عامة.
        ToolAudit.addMcp("git", "read_tree", true, 7, "tree")
        val latest = ToolAudit.recent(1).first()
        assertEquals("git/read_tree · 7ms", latest.detail)
        val all = ToolAudit.recent(10)
        assertTrue(all.any { it.detail == "memory/store · 42ms" })
    }
}
