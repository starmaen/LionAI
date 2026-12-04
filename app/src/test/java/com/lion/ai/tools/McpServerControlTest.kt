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
