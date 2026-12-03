package com.lion.ai.tools

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpGroundingTest {
    @Test fun parsesContext7LibraryId() {
        val text = "- Title: Next.js\n- Context7-compatible library ID: /vercel/next.js\n- Description: x"
        assertEquals("/vercel/next.js", McpGrounding.parseLibraryId(text))
    }

    @Test fun parseLibraryIdReturnsNullWithoutId() {
        assertNull(McpGrounding.parseLibraryId("no results found"))
    }

    @Test fun repoRefFromGithubUrl() {
        assertEquals("square/okhttp", McpGrounding.repoRef("اشرح https://github.com/square/okhttp لي"))
    }

    @Test fun repoRefFromOwnerRepoToken() {
        assertEquals("square/okhttp", McpGrounding.repoRef("how does square/okhttp cache work?"))
    }

    @Test fun repoRefIgnoresPathsAndPhrases() {
        assertNull(McpGrounding.repoRef("open app/src/main and client/server and/or"))
        assertNull(McpGrounding.repoRef("edit src/Main.kt"))
    }

    @Test fun libraryNamePrefersKnownLibraries() {
        assertEquals("retrofit", McpGrounding.libraryName("كيف أستخدم retrofit مع coroutines؟"))
    }

    @Test fun libraryNameMapsComposeAlias() {
        assertEquals("jetpack compose", McpGrounding.libraryName("LazyColumn in compose"))
    }

    @Test fun libraryNameAcceptsPackageLikeNames() {
        assertEquals("react-native", McpGrounding.libraryName("why is react-native slow"))
    }

    @Test fun libraryNameIsNullWithoutLibrary() {
        assertNull(McpGrounding.libraryName("ما هي عاصمة فرنسا"))
        assertNull(McpGrounding.libraryName("explain LazyColumn"))
    }

    @Test fun buildArgsFillsSchemaKeysAndRequiresAllRequired() {
        val tool = JSONObject(
            """{"name":"t","inputSchema":{"type":"object","properties":{"libraryName":{"type":"string"},"query":{"type":"string"}},"required":["libraryName","query"]}}"""
        )
        val ok = McpGrounding.buildArgs(tool, mapOf("libraryname" to "x", "query" to "y"))
        assertNotNull(ok)
        assertEquals("x", ok!!.getString("libraryName"))
        assertEquals("y", ok.getString("query"))
        assertNull(McpGrounding.buildArgs(tool, mapOf("query" to "y")))
    }

    @Test fun normKeyStripsSeparatorsAndCase() {
        assertEquals("context7compatiblelibraryid", McpGrounding.normKey("context7CompatibleLibraryID"))
        assertEquals("reponame", McpGrounding.normKey("repo_name"))
    }

    private fun toolJson(name: String, readOnlyHint: Boolean?): JSONObject {
        val annotations = if (readOnlyHint == null) "" else ""","annotations":{"readOnlyHint":$readOnlyHint}"""
        return JSONObject(
            """{"name":"$name"$annotations,"inputSchema":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}"""
        )
    }

    @Test fun searchToolsPicksReadOnlySearchToolAndSkipsOthers() {
        val tools = JSONArray().put(toolJson("web_search", true)).put(toolJson("create_item", false))
        McpToolIndex.update("srv", tools)
        val picks = McpGrounding.searchTools("srv", tools)
        assertEquals(listOf("web_search"), picks.map { it.optString("name") })
    }

    @Test fun searchToolsFallsBackToNameWhenServerDeclaresNoHints() {
        val tools = JSONArray().put(toolJson("query_docs", null))
        McpToolIndex.update("srv2", tools)
        val picks = McpGrounding.searchTools("srv2", tools)
        assertEquals(listOf("query_docs"), picks.map { it.optString("name") })
    }

    @Test fun searchToolsRejectsNonReadOnlyToolWithSearchInName() {
        val tools = JSONArray().put(toolJson("query_update_all", false))
        McpToolIndex.update("srv3", tools)
        assertTrue(McpGrounding.searchTools("srv3", tools).isEmpty())
    }

    @Test fun searchToolsKeepsAllValidCandidatesForFallbackArgs() {
        val tools = JSONArray().put(toolJson("search", true)).put(toolJson("search_query", true))
        McpToolIndex.update("srv4", tools)
        val picks = McpGrounding.searchTools("srv4", tools)
        assertEquals(2, picks.size)
    }

    @Test fun searchToolsEmptyForEmptyList() {
        assertTrue(McpGrounding.searchTools("srv5", JSONArray()).isEmpty())
    }

    @Test fun readableUrlsSkipsOwnHandledAndDedupes() {
        val urls = McpGrounding.readableUrls(
            "لخص https://example.com/a. وكذلك https://example.com/a و https://github.com/x/y و https://news.site/b?x=1، شكراً"
        )
        assertEquals(listOf("https://example.com/a", "https://news.site/b?x=1"), urls)
    }

    @Test fun readableUrlsCapsAtTwo() {
        assertEquals(2, McpGrounding.readableUrls("https://a.com https://b.com https://c.com").size)
    }

    @Test fun readableUrlsEmptyWithoutLinks() {
        assertEquals(emptyList<String>(), McpGrounding.readableUrls("ما هي عاصمة فرنسا"))
    }
}
