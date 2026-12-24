package com.lion.ai.tools

import com.lion.ai.web.SourceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceIndexTest {
    private fun srv(id: String, url: String) = McpServer(id = id, name = id, url = url, token = "", enabled = true)

    @Test
    fun partialWordsNoLongerDecideTheDomain() {
        val d = McpDomains.ofServer("acme_reports", "Acme Reports", "https://api.example.com/mcp")
        assertFalse(McpDomain.CODE in d)
        assertFalse(McpDomain.DOCS in d)
    }

    @Test
    fun opaqueServerIsClassifiedFromItsTools() {
        McpDomains.learn("zeta", listOf("generate_image", "edit_video"))
        assertTrue(McpDomain.MEDIA in McpDomains.ofServer("zeta", "Zeta", "https://zeta.example/mcp"))
        McpDomains.forget("zeta")
        assertFalse(McpDomain.MEDIA in McpDomains.ofServer("zeta", "Zeta", "https://zeta.example/mcp"))
    }

    @Test
    fun oneSearchToolDoesNotRelabelALargeServer() {
        val tools = listOf("search_repos", "get_commit", "list_branch", "create_issue", "pull_read", "a", "b", "c")
        assertFalse(McpDomain.SEARCH in McpDomains.classifyTools(tools))
        assertTrue(McpDomain.CODE in McpDomains.classifyTools(tools))
    }

    @Test
    fun indexHasThreeGroupsAndMarksUnverifiedServers() {
        val text = ResourceIndex.describe(listOf(srv("context7", "https://mcp.context7.com/mcp")), emptyList(), { emptyList() })
        ResourceIndex.Group.entries.forEach { assertTrue(it.label in text) }
        assertTrue("غير مؤكد" in text)
    }

    @Test
    fun newsCategoriesMatchWholeWords() {
        assertEquals(SourceCatalog.Category.TECH, SourceCatalog.categoryOf("best smartphone this year"))
        assertEquals(SourceCatalog.Category.CULTURE, SourceCatalog.categoryOf("أخبار الموسيقى"))
        assertEquals(SourceCatalog.Category.SPORTS, SourceCatalog.categoryOf("نتائج المباريات في الدوري"))
        assertEquals(null, SourceCatalog.categoryOf("الطقس في الرياض"))
    }
}
