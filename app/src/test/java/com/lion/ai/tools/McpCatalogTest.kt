package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * دليل MCP المدمج: معرّفات فريدة، روابط بعيدة صالحة، وحل المعرّف عند الإضافة.
 *
 * LION-MCP-DOMAINS (2026-12-16): حُذفت من الدليل الخوادم التي لا تقدّم خدمة حقيقية للتطبيق
 * (نقطة نهاية ميتة، أو تسجيل دخول إلزامي، أو تكرار وظيفة مدمجة) بعد فحص فعلي لكل نقطة نهاية.
 * الاختبارات هنا تحمي الحدّ: ما حُذف لا يعود بلا قرار، وما بقي له مجال معروف.
 */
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
    fun everyEntryDeclaresItsDomain() {
        for (entry in McpCatalog.ALL) {
            assertTrue("الخادم ${entry.id} بلا مجال — لن يعرف التوجيه متى يستدعيه", entry.domains.isNotEmpty())
        }
    }

    @Test
    fun githubEndpointIsOfficial() {
        val github = McpCatalog.byId("github")
        assertTrue(github != null)
        assertEquals("https://api.githubcopilot.com/mcp", github!!.target)
        assertTrue("github يتطلب توكناً", github.needsToken)
        assertTrue(McpDomain.CODE in github.domains)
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
        assertFalse(McpCatalog.isCatalogRef("npx -y @modelcontextprotocol/server-memory"))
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
        // memory خادم محلي (npx) فلا يُضاف كخادم بعيد.
        assertNull(McpCatalog.resolveServer("mem", "mem", "memory", "", true))
    }

    @Test
    fun cloudflareDocsEndpointIsPresent() {
        val cf = McpCatalog.byId("cloudflare")
        assertTrue(cf != null)
        assertEquals("https://docs.mcp.cloudflare.com/mcp", cf!!.target)
        assertFalse(cf.needsToken)
        assertTrue(McpDomain.DOCS in cf.domains)
    }

    @Test
    fun searchServersAreKeylessAndFast() {
        for (id in listOf("jina", "parallel", "keenable")) {
            val entry = McpCatalog.byId(id)
            assertTrue("$id موجود", entry != null)
            assertFalse("$id بلا مفتاح", entry!!.needsToken)
            assertTrue("$id خادم بحث", McpDomain.SEARCH in entry.domains)
        }
    }

    @Test
    fun wifiEntryIsRealServerWithSetup() {
        val wifi = McpCatalog.byId("wifi-mcp")
        assertTrue(wifi != null)
        assertFalse(wifi!!.remote)
        assertTrue("يشغّل سكربت المشروع الأصلي", wifi.target.contains("wifi_mcp_server.py"))
        assertFalse("ليس حزمة npm مختلقة", wifi.target.contains("@lv24"))
        assertTrue("يستنسخ المشروع الرسمي", wifi.setup.contains("github.com/krish2718/wifi-mcp-server"))
        assertTrue("يثبّت mcp 1.x لأن 2.x يكسر الخادم", wifi.setup.contains("mcp>=1.0.0,<2"))
        assertTrue(McpDomain.NETWORK in wifi.domains)
    }

    @Test
    fun officialReferenceLocalServersRemainMinimal() {
        // بعد الحذف: ما بقي محلياً هو ما لا يعوّضه شيء مدمج (ذاكرة، تفكير متسلسل، وقت).
        assertEquals(
            setOf("memory", "sequential-thinking", "time"),
            McpCatalog.LOCAL_ENTRIES.map { it.id }.toSet()
        )
        for (entry in McpCatalog.LOCAL_ENTRIES) {
            assertFalse(entry.remote)
            assertTrue(entry.target.isNotBlank())
        }
    }

    @Test
    fun removedServersAreDocumentedWithReason() {
        val reasons = McpCatalog.DEPRECATED
        assertTrue(reasons.isNotEmpty())
        for ((id, reason) in reasons) {
            assertNull("$id عاد إلى الدليل بعد حذفه", McpCatalog.byId(id))
            assertTrue("سبب حذف $id يجب أن يكون موثّقاً لا فارغاً", reason.length > 25)
        }
        // حالات موثّقة بالفحص الفعلي 2026-12-16.
        assertTrue(McpCatalog.deprecatedReason("e2b")!!.contains("400"))
        assertTrue(McpCatalog.deprecatedReason("gitmcp")!!.contains("20.8"))
    }

    @Test
    fun describeListsEveryEntryWithGuidance() {
        val text = McpCatalog.describe()
        for (entry in McpCatalog.ALL) {
            assertTrue("الوصف لا يذكر ${entry.id}", entry.id in text)
        }
        assertTrue("الوصف يجب أن يوضح طريقة الإضافة", "mcp_add_server" in text)
        assertTrue("الوصف يجب أن يكون مصنّفاً بالمجالات", McpDomain.SPORTS.label in text)
    }

    @Test
    fun groupedCoversEveryRemoteEntry() {
        val grouped = McpCatalog.grouped().flatMap { it.second }.map { it.id }.toSet()
        assertEquals(McpCatalog.ALL.map { it.id }.toSet(), grouped)
    }
}
