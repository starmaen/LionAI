package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** دليل MCP المدمج: معرّفات فريدة، روابط بعيدة صالحة، وحل المعرّف عند الإضافة. */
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
    fun localTargetsAreCommandsNotUrls() {
        for (entry in McpCatalog.ALL.filter { !it.remote }) {
            assertFalse("الخادم المحلي ${entry.id} لا يجوز أن يكون رابطاً", entry.target.startsWith("http"))
            assertTrue("الخادم المحلي ${entry.id} يجب أن يكون أمراً قابلاً للتنفيذ", entry.target.isNotBlank())
        }
    }

    @Test
    fun githubEndpointIsOfficial() {
        val github = McpCatalog.byId("github")
        assertTrue(github != null)
        assertEquals("https://api.githubcopilot.com/mcp", github!!.target)
        assertTrue("github يتطلب توكناً", github.needsToken)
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
    fun resolveServerReturnsNullForLocalEntries() {
        assertNull(McpCatalog.resolveServer("fs", "fs", "filesystem", "", true))
    }

    @Test
    fun gitmcpEndpointIsFreeAndVerified() {
        val gitmcp = McpCatalog.byId("gitmcp")
        assertTrue(gitmcp != null)
        assertEquals("https://gitmcp.io/docs", gitmcp!!.target)
        assertFalse("gitmcp مجاني بلا توكن", gitmcp.needsToken)
    }

    @Test
    fun huggingfaceEndpointIsPresent() {
        val hf = McpCatalog.byId("huggingface")
        assertTrue(hf != null)
        assertEquals("https://huggingface.co/mcp", hf!!.target)
        assertFalse(hf.needsToken)
    }

    @Test
    fun cloudflareDocsEndpointIsPresent() {
        val cf = McpCatalog.byId("cloudflare")
        assertTrue(cf != null)
        assertEquals("https://docs.mcp.cloudflare.com/mcp", cf!!.target)
        assertFalse(cf.needsToken)
    }

    @Test
    fun exaRequiresToken() {
        val exa = McpCatalog.byId("exa")
        assertTrue(exa != null)
        assertEquals("https://mcp.exa.ai/mcp", exa!!.target)
        assertTrue("exa يتطلب مفتاح API", exa.needsToken)
    }

        @Test
    fun researchAndSecurityServersArePresentAndRequireTokens() {
        val expected = mapOf(
            "tavily" to "https://mcp.tavily.com/mcp/",
            "semgrep" to "https://mcp.semgrep.dev/mcp",
            "e2b" to "https://mcp.e2b.dev/mcp"
        )
        for ((id, endpoint) in expected) {
            val entry = McpCatalog.byId(id)
            assertTrue("الخادم $id موجود في الدليل", entry != null)
            assertTrue("الخادم $id بعيد", entry!!.remote)
            assertEquals(endpoint, entry.target)
            assertTrue("الخادم $id يتطلب مفتاح API", entry.needsToken)
        }
    }

        @Test
    fun braveIsLocalOnlyBecauseItHasNoPublicRemoteEndpoint() {
        // خادم Brave الرسمي محلي (stdio + BRAVE_API_KEY) ولا رابط بعيد رسمي له.
        val brave = McpCatalog.byId("brave")
        assertTrue("brave موجود كخادم محلي", brave != null)
        assertFalse("brave ليس خادماً بعيداً", brave!!.remote)
        assertTrue("brave يحتاج متغيّر BRAVE_API_KEY", "BRAVE_API_KEY" in brave.target)
    }

    @Test
    fun officialReferenceFetchGitTimeArePresentAsLocalCommands() {
        for (id in listOf("fetch", "git", "time")) {
            val entry = McpCatalog.byId(id)
            assertTrue("الخادم $id موجود في الدليل", entry != null)
            assertFalse("الخادم $id محلي لا بعيد", entry!!.remote)
            assertTrue("أمر $id يجب أن يبدأ بـ uvx mcp-server-$id", entry.target.startsWith("uvx mcp-server-$id"))
        }
    }

    @Test
    fun ememStaysAndWarnsAboutPublicSharedMemory() {
        val emem = McpCatalog.byId("emem")
        assertTrue(emem != null)
        assertFalse(emem!!.needsToken)
        assertTrue("يجب أن يحذّر الوصف من الذاكرة العامة", "عامة" in emem.description)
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
