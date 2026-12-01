package com.lion.ai.tools

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}
