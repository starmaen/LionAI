package com.lion.ai.tools

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpFullAccessTest {
    private val buffer = McpServer(id = "buffer", name = "Buffer MCP", url = "https://mcp.buffer.com/mcp")

    @Test fun parametersAfterTheEighthStayVisible() {
        val props = JSONObject()
        listOf("channelId", "schedulingType", "mode", "text", "dueAt", "tagIds", "assets", "metadata", "saveToDraft", "draftId", "x")
            .forEach { props.put(it, JSONObject().put("type", "string")) }
        val tool = JSONObject().put("inputSchema", JSONObject().put("properties", props))
        assertTrue(McpToolIndex.paramSummary(tool).contains("saveToDraft"))
    }

    @Test fun socialRequestReachesBufferServer() {
        assertTrue(McpDomain.SOCIAL in McpDomains.detect("انشر منشور على تويتر"))
        assertEquals("buffer", McpDomains.plan(listOf(buffer), "انشر منشور على تويتر").servers.first().id)
    }

    @Test fun serverNamedByUserIsChosenForAnyTopic() {
        assertEquals("buffer", McpDomains.plan(listOf(buffer), "افحص خادم buffer").servers.first().id)
    }
}
