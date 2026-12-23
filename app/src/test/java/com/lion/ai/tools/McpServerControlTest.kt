package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبار توكن الخوادم المحلية (الفجوة 4 من تدقيق تكامل MCP):
 * كل خادم محلي يحمل توكناً — الترحيل يملأ الفراغ ولا يمسّ الموجود.
 */
class McpServerControlTest {
    @Test fun withTokensFillsBlankAndKeepsExisting() {
        val items = listOf(
            LocalMcp("a", 3001, "cmd-a", true, "existing-token"),
            LocalMcp("b", 3002, "cmd-b", true, "")
        )
        val filled = McpServerControl.withTokens(items)
        assertEquals("existing-token", filled[0].token)
        assertTrue(filled[1].token.isNotBlank())
    }

    @Test fun withTokensIsIdentityWhenAllFilled() {
        val items = listOf(
            LocalMcp("a", 3001, "cmd-a", true, "tok-1"),
            LocalMcp("b", 3002, "cmd-b", false, "tok-2")
        )
        assertEquals(items, McpServerControl.withTokens(items))
    }

    @Test fun startCommandRunsSetupOnceThenSupergateway() {
        val entry = LocalMcp("wifi-mcp", 3002, "python3 \$HOME/wifi-mcp-server/wifi_mcp_server.py", true, "tok", "git clone repo")
        val cmd = McpServerControl.startCommand(entry)
        assertTrue(cmd.contains("git clone repo"))
        assertTrue("علامة نجاح التثبيت", cmd.contains(".lionai-wifi-mcp-ready"))
        assertTrue("لا يعاد التثبيت بعد النجاح", cmd.contains("if [ ! -f"))
        assertTrue(cmd.contains("supergateway --stdio"))
        assertTrue(cmd.contains("--port 3002 --host 127.0.0.1"))
        assertTrue(cmd.contains("wifi_mcp_server.py"))
    }

    @Test fun startCommandWithoutSetupKeepsPlainForm() {
        val cmd = McpServerControl.startCommand(LocalMcp("filesystem", 3001, "npx -y @modelcontextprotocol/server-filesystem \$HOME/LionAI", true))
        assertTrue(!cmd.contains("-ready"))
        assertTrue(cmd.contains("supergateway --stdio"))
    }

    @Test fun generatedTokensAreUniquePerServer() {
        val filled = McpServerControl.withTokens(
            listOf(
                LocalMcp("a", 3001, "cmd-a", true, ""),
                LocalMcp("b", 3002, "cmd-b", true, "")
            )
        )
        assertTrue(filled[0].token.isNotBlank())
        assertNotEquals(filled[0].token, filled[1].token)
        assertNotEquals("tok-1", filled[0].token)
    }
}
