package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** دليل MCP المدمج المقلّص: معرّفات فريدة، روابط بعيدة صالحة، وحل المعرّف عند الإضافة. */
class McpCatalogTest {

    @Test
    fun idsAreUnique() {
        val ids = McpCatalog.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.isNotEmpty())
    }

    @Test
    fun remoteTargetsAreHttps() {
        for (entry in McpCatalog.ALL.filter { it.remote }) {
            assertTrue("الخادم البعيد ${entry.id} يجب أن يستخدم https://", entry.target.startsWith("https://"))
        }
    }

    @Test
    fun catalogHasOnlyEssentialRemoteServers() {
        val ids = McpCatalog.ALL.map { it.id }.toSet()
        assertEquals(setOf("github", "context7"), ids)
        assertTrue("لا خوادم محلية في الكتالوج الافتراضي", McpCatalog.LOCAL.isEmpty())
    }

    @Test
    fun githubEndpointIsOfficial() {
        val github = McpCatalog.byId("github")
        assertTrue(github != null)
        assertEquals("https://api.githubcopilot.com/mcp", github!!.target)
        assertTrue("github يتطلب توكناً", github.needsToken)
    }

    @Test
    fun context7IsTokenFree() {
        val ctx = McpCatalog.byId("context7")
        assertTrue(ctx != null)
        assertEquals("https://mcp.context7.com/mcp", ctx!!.target)
        assertFalse("context7 بلا توكن", ctx.needsToken)
    }

    @Test
    fun removedServersAreNotInCatalog() {
        for (id in listOf("filesystem", "memory", "fetch", "fetch-node", "sqlite", "exa", "gitmcp", "deepwiki")) {
            assertNull("$id أُزيل من الكتالوج", McpCatalog.byId(id))
        }
    }

    @Test
    fun byIdIsCaseInsensitive() {
        assertEquals("github", McpCatalog.byId("GITHUB")?.id)
        assertNull(McpCatalog.byId("no_such_server"))
    }

    @Test
    fun isCatalogRefRejectsUrlsAndCommands() {
        assertTrue(McpCatalog.isCatalogRef("github"))
        assertTrue(McpCatalog.isCatalogRef("Context7"))
        assertFalse(McpCatalog.isCatalogRef("https://api.githubcopilot.com/mcp"))
        assertFalse(McpCatalog.isCatalogRef("npx -y @modelcontextprotocol/server-filesystem"))
        assertFalse(McpCatalog.isCatalogRef("http://127.0.0.1:3001/mcp"))
        assertFalse(McpCatalog.isCatalogRef("not_in_catalog"))
    }

    @Test
    fun resolveServerFillsRemoteTargetAndToken() {
        val server = McpCatalog.resolveServer("", "", "github", "tok", true)
        assertTrue(server != null)
        assertEquals("github", server!!.id)
        assertEquals("https://api.githubcopilot.com/mcp", server.url)
        assertEquals("tok", server.token)
    }

    @Test
    fun resolveServerKeepsCustomIdAndName() {
        val server = McpCatalog.resolveServer("my_docs", "توثيقي", "context7", "", true)
        assertEquals("my_docs", server!!.id)
        assertEquals("توثيقي", server.name)
    }

    @Test
    fun resolveServerReturnsNullForUnknownRef() {
        assertNull(McpCatalog.resolveServer("fs", "fs", "filesystem", "", true))
    }

    @Test
    fun describeListsEveryEntryWithGuidance() {
        val text = McpCatalog.describe()
        for (entry in McpCatalog.ALL) {
            assertTrue("الوصف لا يذكر ${entry.id}", entry.id in text)
        }
        assertTrue("الوصف يجب أن يوضح طريقة الإضافة", "mcp_add_server" in text)
    }
}
