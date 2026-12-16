package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-MCP-DOMAINS: تصنيف المجالات واستدعاء الخادم المختص وحده.
 *
 * هذه الاختبارات تحمي القرار الذي طلبه المستخدم صراحةً: «بدل أن يستدعي المزوّد كافة الخوادم
 * والأدوات، يستدعي فقط الخادم المختص كل في مجاله». أي تراجع في التوجيه (عرض كل الخوادم،
 * أو استدعاء خادم توثيق في سؤال رياضي، أو استدعاء خادم بحث في طلب تشغيل) يُسقط اختباراً هنا.
 */
class McpDomainsTest {

    private fun srv(id: String, url: String = "https://example.com/mcp", name: String = id) =
        McpServer(id = id, name = name, url = url, token = "", enabled = true)

    private val catalog = listOf(
        srv("livescore", "https://livescoremcp.com/mcp"),
        srv("sportscores", "https://sports-scores-mcp.sigrunner.workers.dev/mcp"),
        srv("newsroom", "https://autonomousobserver.com/mcp"),
        srv("context7", "https://mcp.context7.com/mcp"),
        srv("javadocs", "https://www.javadocs.dev/mcp"),
        srv("mslearn", "https://learn.microsoft.com/api/mcp"),
        srv("jina", "https://mcp.jina.ai/v1"),
        srv("parallel", "https://search.parallel.ai/mcp"),
        srv("keenable", "https://api.keenable.ai/mcp"),
        srv("memory", "npx -y @modelcontextprotocol/server-memory")
    )

    // ── الكشف ──

    @Test
    fun sportsQuestionIsDetectedAsSports() {
        assertTrue(McpDomain.SPORTS in McpDomains.detect("ما نتيجة مباراة الأهلي اليوم؟"))
        assertTrue(McpDomain.SPORTS in McpDomains.detect("Give me today's Premier League fixtures and standings"))
    }

    @Test
    fun newsQuestionIsDetectedAsNews() {
        assertTrue(McpDomain.NEWS in McpDomains.detect("آخر أخبار غزة اليوم"))
        assertTrue(McpDomain.NEWS in McpDomains.detect("latest news about OpenAI"))
    }

    @Test
    fun playbackRequestIsDetectedAsMediaOrStreaming() {
        assertTrue(McpDomain.MEDIA in McpDomains.detect("شغّل لي أغنية عبد الحليم"))
        assertTrue(McpDomain.MEDIA in McpDomains.detect("اعرض لي فيلم معبودة الجماهير"))
        assertTrue(McpDomain.STREAMING in McpDomains.detect("بث مباشر لقناة الجزيرة"))
    }

    @Test
    fun technicalQuestionIsDetectedAsCodeOrDocs() {
        val domains = McpDomains.detect("أصلح خطأ البناء في gradle Kotlin")
        assertTrue(McpDomain.CODE in domains)
        assertTrue(McpDomain.SPORTS !in domains)
    }

    @Test
    fun plainKnowledgeQuestionDetectsNoDomain() {
        assertEquals(emptySet<McpDomain>(), McpDomains.detect("من هو ابن خلدون؟"))
    }

    @Test
    fun automationAndDataDomainsAreDetected() {
        assertTrue(McpDomain.AUTOMATION in McpDomains.detect("أتمتة إرسال تقرير كل يوم عبر cron"))
        assertTrue(McpDomain.DATA in McpDomains.detect("اكتب استعلام SQL على قاعدة البيانات"))
    }

    // ── التوجيه: خادم المجال وحده ──

    @Test
    fun sportsQuestionExposesOnlySportsServers() {
        val plan = McpDomains.plan(catalog, "نتيجة مباراة ريال مدريد اليوم")
        assertEquals(setOf(McpDomain.SPORTS), plan.domains)
        assertTrue(plan.servers.isNotEmpty())
        assertEquals(setOf("livescore", "sportscores"), plan.servers.map { it.id }.toSet())
        // لا خادم توثيق ولا بحث عام في سؤال رياضي — هذا جوهر التوفير.
        assertTrue(plan.servers.none { it.id in listOf("context7", "javadocs", "mslearn", "parallel", "jina") })
    }

    @Test
    fun newsQuestionExposesTheNewsServerNotDocumentation() {
        val plan = McpDomains.plan(catalog, "آخر أخبار التقنية اليوم")
        assertEquals(setOf("newsroom"), plan.servers.map { it.id }.toSet())
    }

    @Test
    fun playbackRequestExposesOnlyMediaServersNotGeneralOrDocs() {
        // LION-MEDIA-LINK: خادم الوسائط المختص (jina: بحث صور ولقطة شاشة) يبقى مربوطاً بطلب
        // الوسائط، ولا يُعرض معه أي خادم توثيق أو رياضة أو بحث عام أو أخبار.
        val plan = McpDomains.plan(catalog, "شغّل أغنية لعبد الحليم حافظ")
        assertEquals(setOf(McpDomain.MEDIA), plan.domains)
        assertEquals(listOf("jina"), plan.servers.map { it.id })
        assertTrue(plan.servers.none { it.id in listOf("livescore", "sportscores", "newsroom", "context7", "javadocs", "mslearn", "parallel", "keenable") })
        assertTrue(plan.note.contains("خوادم الوسائط"))
    }

    @Test
    fun imageRequestLinksMediaServer() {
        val plan = McpDomains.plan(catalog, "اعرض لي صورة لبرج إيفل")
        assertTrue(McpDomain.MEDIA in plan.domains)
        assertEquals(listOf("jina"), plan.servers.map { it.id })
    }

    @Test
    fun liveRequestLinksAddedStreamingServerOnly() {
        val custom = catalog + srv("my_iptv", "https://example.com/live-tv/mcp", "قنواتي")
        val plan = McpDomains.plan(custom, "بث مباشر لقناة الجزيرة")
        assertTrue(McpDomain.STREAMING in plan.domains)
        assertTrue(plan.servers.any { it.id == "my_iptv" })
        assertTrue(plan.servers.none { it.id in setOf("jina", "livescore", "parallel", "context7") })
    }

    @Test
    fun liveRequestWithoutStreamingServerStaysEmpty() {
        val plan = McpDomains.plan(catalog, "بث مباشر لقناة الجزيرة")
        assertTrue("لا خادم بث مفعّل = لا تُعرض خوادم غير مختصة", plan.isEmpty)
        assertTrue(plan.note.contains("لا خادم"))
    }

    @Test
    fun mediaDetectionCoversYouTubeCinemaTvAndAudio() {
        assertTrue(McpDomain.MEDIA in McpDomains.detect("شغّل يوتيوب أغنية"))
        assertTrue(McpDomain.MEDIA in McpDomains.detect("قناة تلفزيونية سينما"))
        assertTrue(McpDomain.MEDIA in McpDomains.detect("حوّل ملف صوت mp3"))
    }

    @Test
    fun addedCinemaAndTvServerIsClassifiedAsMedia() {
        val domains = McpDomains.ofServer("my_cinema", "سينما وتلفزيون", "https://cinema.example/mcp")
        assertTrue("خادم سينما/تلفزيون يجب أن يُصنّف وسائط: $domains", McpDomain.MEDIA in domains)
    }

    @Test
    fun domainWithoutServerDoesNotFallBackToUnrelatedServers() {
        // لا خادم أتمتة في القائمة، والأتمتة ليست مجال بحث: لا خادم يُعرض.
        val plan = McpDomains.plan(catalog, "أتمتة نسخ احتياطي كل يوم الساعة 3")
        assertTrue(plan.isEmpty)
        assertFalse(plan.fallbackToSearch)
        assertTrue(plan.note.contains("لا خادم MCP"))
    }

    @Test
    fun newsWithoutDedicatedServerFallsBackToSingleSearchServer() {
        val onlySearch = catalog.filter { it.id in setOf("jina", "parallel", "keenable", "context7") }
        val plan = McpDomains.plan(onlySearch, "آخر أخبار السودان")
        assertTrue(plan.fallbackToSearch)
        assertEquals("خادم بحث واحد يكفي بدل ثلاثة", 1, plan.servers.size)
        // الأولوية المقاسة: jina أسرع خادم بحث (190ms).
        assertEquals("jina", plan.servers.first().id)
    }

    @Test
    fun generalQuestionGetsOneSearchAndMemoryOnly() {
        val plan = McpDomains.plan(catalog, "من هو ابن خلدون؟")
        assertTrue(plan.domains.isEmpty())
        assertEquals(2, plan.servers.size)
        assertTrue(plan.servers.any { it.id == "jina" })
        assertTrue(plan.servers.any { it.id == "memory" })
        assertTrue(plan.note.contains("سؤال عام"))
    }

    @Test
    fun serverCountIsCapped() {
        val many = (1..10).map { srv("livescore_$it", "https://livescore.example/$it") }
        val plan = McpDomains.plan(many, "نتيجة مباراة اليوم")
        assertEquals(McpDomains.MAX_SERVERS, plan.servers.size)
    }

    @Test
    fun disabledServersAreNeverSelected() {
        val off = catalog.map { if (it.id == "livescore") it.copy(enabled = false) else it }
        val plan = McpDomains.plan(off, "نتيجة مباراة اليوم")
        assertTrue(plan.servers.none { it.id == "livescore" })
        assertTrue(plan.servers.any { it.id == "sportscores" })
    }

    @Test
    fun codeQuestionPrefersCodeAndDocsOverNewsAndSports() {
        val plan = McpDomains.plan(catalog, "أصلح خطأ gradle في Kotlin وأراجع التوثيق")
        assertTrue(plan.servers.isNotEmpty())
        assertTrue(plan.servers.none { it.id in setOf("livescore", "sportscores", "newsroom") })
        assertTrue(plan.servers.all { it.id in setOf("context7", "javadocs", "mslearn") })
    }

    // ── تصنيف الخوادم ──

    @Test
    fun manualServerIsClassifiedFromItsUrl() {
        val domains = McpDomains.ofServer("my_live", "قنواتي", "https://example.com/live-stream/mcp")
        assertTrue(McpDomain.STREAMING in domains)
    }

    @Test
    fun everyCatalogEntryHasADomain() {
        for (entry in McpCatalog.ALL) {
            assertTrue("الخادم ${entry.id} بلا مجال", entry.domains.isNotEmpty())
        }
    }

    @Test
    fun groupsListOnlyDomainsThatHaveServers() {
        val groups = McpDomains.groups(catalog)
        assertTrue(groups.any { it.first == McpDomain.SPORTS })
        assertTrue(groups.none { it.first == McpDomain.FINANCE })
        assertTrue(McpDomain.FINANCE in McpDomains.emptyDomains(catalog))
    }

    // ── حذف الخوادم التي لا تقدّم خدمة ──

    @Test
    fun deprecatedServersAreOutOfTheCatalogButExplained() {
        val removed = listOf("emem", "e2b", "semgrep", "socket", "stripe", "mapbox", "datagouv", "huggingface", "exa", "tavily", "gitmcp")
        for (id in removed) {
            assertEquals("$id يجب أن يكون محذوفاً من الدليل", null, McpCatalog.byId(id))
            assertNotNull("$id يجب أن يشرح سبب الحذف", McpCatalog.deprecatedReason(id))
            // يبقى معروفاً كمعرّف دليل حتى تُشرح الإضافة المرفوضة بدل خطأ غامض.
            assertTrue(McpCatalog.isCatalogRef(id))
        }
    }

    @Test
    fun liveCatalogHasNoDeprecatedId() {
        for (entry in McpCatalog.ALL) {
            assertEquals("${entry.id} محذوف ويجب ألا يظهر في الدليل", null, McpCatalog.deprecatedReason(entry.id))
        }
    }

    @Test
    fun sportsAndNewsDomainsHaveKeylessServers() {
        val sports = McpCatalog.byDomain(McpDomain.SPORTS)
        val news = McpCatalog.byDomain(McpDomain.NEWS)
        assertTrue(sports.isNotEmpty() && sports.none { it.needsToken })
        assertTrue(news.isNotEmpty() && news.none { it.needsToken })
    }

    @Test
    fun financeDomainHasKeylessServersForGoldAndRates() {
        val finance = McpCatalog.byDomain(McpDomain.FINANCE)
        assertTrue(finance.isNotEmpty())
        assertTrue("خوادم المال يجب أن تعمل بلا مفتاح", finance.none { it.needsToken })
        assertTrue(finance.any { it.id == "metals" })
        assertTrue(finance.any { it.id == "fx" })
    }

    @Test
    fun goldQuestionIsRoutedToFinanceServersOnly() {
        val servers = McpCatalog.ALL.map {
            McpServer(id = it.id, name = it.name, url = it.target, enabled = true)
        }
        val plan = McpDomains.plan(servers, "كم سعر غرام الذهب اليوم؟")
        assertTrue(McpDomain.FINANCE in plan.domains)
        assertTrue(plan.servers.isNotEmpty())
        assertTrue(
            "سؤال الذهب يذهب لخوادم المال فقط: " + plan.servers.map { it.id },
            plan.servers.all { it.id == "metals" || it.id == "fx" }
        )
        assertTrue("الذهب يجب أن يصل إلى خادم المعادن", plan.servers.any { it.id == "metals" })
    }

    @Test
    fun describeIsGroupedByDomain() {
        val text = McpCatalog.describe()
        assertTrue(text.contains(McpDomain.SPORTS.label))
        assertTrue(text.contains(McpDomain.NEWS.label))
        assertTrue(text.contains("مجالات لا خادم MCP لها"))
    }
}
