package com.lion.ai

import com.lion.ai.tools.AiTools
import com.lion.ai.web.WebToolBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Termux أداة مشتركة لكل المزودين، وفهرس MCP يصل لصفحات الويب في أول رسالة فقط. */
class TermuxMcpAccessTest {

    private val agentMark = "وكيل برمجة وتطوير داخل Lion AI"

    @Test
    fun termuxToolsAreRegisteredAndSharedWithWebProviders() {
        val known = AiTools.knownToolNames()
        assertTrue("termux_run" in known)
        assertTrue("termux_status" in known)
        assertTrue("termux_run يغيّر الجهاز فيجب أن يخضع لبوابة الكتابة", AiTools.byName["termux_run"]!!.write)
        assertFalse("termux_status قراءة فقط", AiTools.byName["termux_status"]!!.write)
        for (name in listOf("termux_run", "termux_status", "mcp_servers", "mcp_find", "mcp_ping", "mcp_call")) {
            assertTrue("$name يجب أن تصل مزودات الويب عبر الجسر", name in WebToolBridge.COMMON_TOOLS)
        }
    }

    @Test
    fun webBridgeCommonToolsAreRegisteredAndUnique() {
        val known = AiTools.knownToolNames()
        assertTrue("mcp_find registered", "mcp_find" in known)
        assertTrue("mcp_find exposed to web providers", "mcp_find" in WebToolBridge.COMMON_TOOLS)
        assertEquals("جسر الويب لا يكرر أسماء الأدوات", WebToolBridge.COMMON_TOOLS.size, WebToolBridge.COMMON_TOOLS.distinct().size)
    }

    @Test
    fun mcpIndexReachesWebPageOnFirstMessageOnly() {
        val system = agentMark + "\n" + WebToolBridge.MCP_START +
            "\n[files] Files MCP\n- read_file(path*)\n" + WebToolBridge.MCP_END
        val first = WebToolBridge.plan("test-site", system, "اقرأ الملف")
        assertTrue(first.text.contains("[files] Files MCP"))
        assertTrue(first.text.contains("termux_run"))
        val next = WebToolBridge.plan("test-site", system, "نتائج الأدوات: ok")
        assertFalse("الاستكمال لا يكرر الفهرس في كل جولة", next.text.contains("[files] Files MCP"))
    }

    @Test
    fun noMcpMarkerMeansNoMcpBlock() {
        val first = WebToolBridge.plan("test-site-2", agentMark, "مرحبا")
        assertFalse(first.text.contains(WebToolBridge.MCP_START))
    }
}
