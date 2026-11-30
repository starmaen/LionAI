package com.lion.ai.tools

import com.lion.ai.FakePrefs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpToolIndexTest {
    @Test fun paramSummaryPutsRequiredFirstWithStar() {
        val tool = JSONObject(
            """{"name":"query-docs","inputSchema":{"type":"object","properties":{
            "topic":{"type":"string"},"tokens":{"type":"number"},"libraryId":{"type":"string"}},
            "required":["libraryId"]}}"""
        )
        val summary = McpToolIndex.paramSummary(tool)
        assertTrue(summary, summary.startsWith("libraryId*:string"))
        assertTrue(summary, summary.contains("tokens:number"))
        assertTrue(summary, summary.contains("topic:string"))
    }

    @Test fun readOnlyComesFromAnnotationThenName() {
        val tools = JSONArray(
            """[
            {"name":"read_file"},
            {"name":"write_file"},
            {"name":"custom","annotations":{"readOnlyHint":true}},
            {"name":"get_secret","annotations":{"readOnlyHint":false}},
            {"name":"query-docs"}
            ]"""
        )
        McpToolIndex.update("t1", tools)
        assertTrue(McpToolIndex.isReadOnly("t1", "read_file"))
        assertFalse(McpToolIndex.isReadOnly("t1", "write_file"))
        assertTrue(McpToolIndex.isReadOnly("t1", "custom"))
        assertFalse(McpToolIndex.isReadOnly("t1", "get_secret"))
        assertTrue(McpToolIndex.isReadOnly("t1", "query-docs"))
        assertFalse(McpToolIndex.isReadOnly("t1", "unknown_tool"))
        assertFalse(McpToolIndex.isReadOnly("missing_server", "read_file"))
        assertEquals(5, McpToolIndex.toolCount("t1"))
        McpToolIndex.clear("t1")
        assertEquals(0, McpToolIndex.toolCount("t1"))
    }

    @Test fun promptBlockIsEmptyWithoutServers() {
        assertEquals("", McpToolIndex.promptBlock(FakePrefs()))
    }
}
