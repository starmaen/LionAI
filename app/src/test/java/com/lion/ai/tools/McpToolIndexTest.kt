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

    @Test fun unionTypesAreDescribedInsteadOfAny() {
        val tool = JSONObject(
            """{"name":"ask_question","inputSchema":{"type":"object","properties":{
            "repoName":{"anyOf":[{"type":"string"},{"type":"array"},{"type":"null"}]},
            "mode":{"oneOf":[{"type":"string"},{"type":"number"}]},
            "plain":{"description":"no type"}},
            "required":["repoName"]}}"""
        )
        val summary = McpToolIndex.paramSummary(tool)
        assertTrue(summary, summary.contains("repoName*:string|array"))
        assertTrue(summary, summary.contains("mode:string|number"))
        assertTrue(summary, summary.contains("plain:any"))
    }

    @Test fun missingRequiredArgsAreDetectedFromTheAdvertisedSchema() {
        val tools = JSONArray(
            """[{"name":"query-docs","inputSchema":{"type":"object","properties":{
            "libraryId":{"type":"string"},"topic":{"type":"string"}},"required":["libraryId","topic"]}}]"""
        )
        McpToolIndex.update("t2", tools)
        val partial = JSONObject().put("libraryId", "/x/y")
        assertEquals(listOf("topic"), McpToolIndex.missingRequired("t2", "query-docs", partial))
        val full = JSONObject().put("libraryId", "/x/y").put("topic", "routing")
        assertTrue(McpToolIndex.missingRequired("t2", "query-docs", full).isEmpty())
        // أداة/خادم مجهول: لا نمنع، والخادم نفسه يحكم.
        assertTrue(McpToolIndex.missingRequired("t2", "unknown", JSONObject()).isEmpty())
        assertTrue(McpToolIndex.missingRequired("nope", "query-docs", JSONObject()).isEmpty())
        assertTrue(McpToolIndex.signatureOf("t2", "query-docs").startsWith("query-docs(libraryId*:string"))
        McpToolIndex.clear("t2")
    }

    @Test fun promptBlockIsEmptyWithoutServers() {
        assertEquals("", McpToolIndex.promptBlock(FakePrefs()))
    }

    @Test fun rolesAreKnownForReferenceServers() {
        assertEquals("قراءة صفحات الويب من الروابط", McpToolIndex.roleOf("fetch"))
        assertEquals("بحث الويب", McpToolIndex.roleOf(" Brave "))
        org.junit.Assert.assertNull(McpToolIndex.roleOf("custom-x"))
    }
}
