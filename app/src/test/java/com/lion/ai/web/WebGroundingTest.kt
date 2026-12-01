package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.TaskKind
import com.lion.ai.web.WebGrounding
import com.lion.ai.web.WebSource

class WebGroundingTest {

    @Test
    fun buildQueryRemovesQuestionPrefix() {
        assertEquals("ابن سينا", WebGrounding.buildQuery("من هو ابن سينا؟"))
        assertEquals("عاصمة سوريا", WebGrounding.buildQuery("ما هي عاصمة سوريا؟"))
    }

    @Test
    fun buildQueryKeepsEnglishAndCapsLength() {
        assertEquals("who is avicenna", WebGrounding.buildQuery("who is avicenna"))
        assertEquals(10, WebGrounding.buildQuery("abcdefghijklmnop", max = 10).length)
    }

    @Test
    fun searchOnlyForFactualText() {
        assertTrue(WebGrounding.shouldSearch(TaskKind.FACTUAL, "من هو ابن سينا؟"))
        assertFalse(WebGrounding.shouldSearch(TaskKind.GENERAL, "من هو ابن سينا؟"))
        assertFalse(WebGrounding.shouldSearch(TaskKind.FACTUAL, "محتوى الملف (book.txt): نص"))
        assertFalse(WebGrounding.shouldSearch(TaskKind.FACTUAL, "لماذا"))
    }

    @Test
    fun greetingsAndSmallTalkNeverTriggerWebSearch() {
        assertFalse(WebGrounding.shouldSearch(TaskKind.FAST, "كيف حالك يا صديقي؟"))
        assertFalse(WebGrounding.shouldSearch(TaskKind.FAST, "مرحبا"))
    }

    @Test
    fun devAndBrokenCodeTriggerWebSearch() {
        assertTrue(WebGrounding.shouldSearch(TaskKind.DEV, "أصلح فشل البناء في المستودع"))
        assertTrue(WebGrounding.shouldSearch(TaskKind.CODE, "لماذا يظهر هذا exception في gradle؟"))
        assertFalse(WebGrounding.shouldSearch(TaskKind.CODE, "اكتب لي دالة لجمع رقمين"))
        assertTrue(WebGrounding.shouldSearch(TaskKind.CODE, "كيف أستخدم coroutines في kotlin؟"))
    }

    @Test
    fun explicitSourceRequestWorksForGeneral() {
        assertTrue(WebGrounding.shouldSearch(TaskKind.GENERAL, "تأكد من المصدر: كم سعر هذا الجهاز اليوم؟"))
        assertTrue(WebGrounding.explicitlyRequested("ابحث عن أحدث إصدار"))
        assertFalse(WebGrounding.explicitlyRequested("اكتب لي نصيحة للسفر"))
    }

    @Test
    fun duckDuckGoHtmlParsesTitleUrlAndSnippet() {
        val html = """
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fgithub.com%2FJetBrains%2Fkotlin&amp;rut=abc">GitHub - <b>JetBrains/kotlin</b></a>
            <a class="result__snippet" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fgithub.com%2FJetBrains%2Fkotlin">The Kotlin programming language.</a>
        """.trimIndent()
        val sources = WebGrounding.parseDuckDuckGoHtml(html)
        assertEquals(1, sources.size)
        assertEquals("GitHub - JetBrains/kotlin", sources[0].title)
        assertEquals("https://github.com/JetBrains/kotlin", sources[0].url)
        assertTrue(sources[0].snippet.contains("Kotlin programming"))
    }

    @Test
    fun contextBlockIsNumberedAndIncludesUrl() {
        val block = WebGrounding.contextBlock(
            listOf(
                WebSource("ابن سينا", "https://ar.wikipedia.org/wiki/ابن_سينا", "طبيب وفيلسوف."),
                WebSource("Avicenna", "https://en.wikipedia.org/wiki/Avicenna", "Persian polymath.")
            )
        )
        assertTrue(block.contains("[1] ابن سينا"))
        assertTrue(block.contains("https://ar.wikipedia.org/wiki/ابن_سينا"))
        assertTrue(block.contains("[2] Avicenna"))
    }

    @Test
    fun emptyContextIsEmpty() {
        assertEquals("", WebGrounding.contextBlock(emptyList()))
    }

    private fun mcpSource(title: String, snippet: String) =
        WebSource(title, "https://context7.com/x/y", snippet, origin = "mcp")

    private fun webSource(title: String, snippet: String) =
        WebSource(title, "https://example.com/a", snippet)

    @Test
    fun orderMcpFirstIsStableAndPrioritizesMcp() {
        val ordered = WebGrounding.orderMcpFirst(
            listOf(
                webSource("ويب1", "نص"),
                mcpSource("Context7 — /square/retrofit", "توثيق"),
                webSource("ويب2", "نص"),
                mcpSource("DeepWiki — square/okhttp", "توثيق")
            )
        )
        assertEquals(listOf("Context7 — /square/retrofit", "DeepWiki — square/okhttp", "ويب1", "ويب2"),
            ordered.map { it.title })
    }

    @Test
    fun budgetUnchangedWhenUnderLimit() {
        val sources = listOf(mcpSource("mcp", "م".repeat(300)), webSource("web", "و".repeat(300)))
        val out = WebGrounding.applySourceBudget(sources, maxChars = 7_000)
        assertEquals(sources, out)
    }

    @Test
    fun budgetTrimsWebFirstAndKeepsMcpLonger() {
        val sources = listOf(
            mcpSource("mcp", "م".repeat(2_000)),
            webSource("web1", "و".repeat(5_000)),
            webSource("web2", "ز".repeat(5_000))
        )
        val out = WebGrounding.applySourceBudget(sources, maxChars = 7_000)
        val total = out.sumOf { it.snippet.length }
        assertTrue("المجموع يجب أن يلتزم بالسقف: $total", total <= 7_100)
        val mcpSnippet = out.first { it.title == "mcp" }.snippet.length
        val webSnippet = out.first { it.title == "web1" }.snippet.length
        assertTrue("مصدر MCP يجب أن يحتفظ بنص أطول من مقتطف الويب", mcpSnippet > webSnippet)
        assertEquals(3, out.size)
    }

    @Test
    fun mcpDirectiveOnlyForMcpSources() {
        assertEquals("", WebGrounding.mcpDirective(listOf(webSource("ويب", "نص")), devMode = false))
        val directive = WebGrounding.mcpDirective(
            listOf(mcpSource("Context7 — /square/retrofit", "توثيق")), devMode = false
        )
        assertTrue(directive.contains("mcp_call"))
        assertTrue(directive.contains("مرجع معتمد"))
        assertTrue(directive.contains("[1] Context7 — /square/retrofit"))
        val devDirective = WebGrounding.mcpDirective(
            listOf(mcpSource("Context7", "توثيق")), devMode = true
        )
        assertTrue(devDirective.contains("تنفيذية"))
    }

    @Test
    fun contextBlockAddsDirectiveForMcpSources() {
        val block = WebGrounding.contextBlock(
            listOf(mcpSource("Context7 — /square/retrofit", "توثيق retrofit")),
            devMode = true
        )
        assertTrue(block.contains("مصادر مرقمة"))
        assertTrue(block.contains("مرجع معتمد"))
        assertTrue(block.contains("تنفيذية"))
        val webOnly = WebGrounding.contextBlock(listOf(webSource("ويب", "نص")))
        assertTrue(webOnly.contains("مقتطفات ويب مرقمة"))
        assertFalse(webOnly.contains("مرجع معتمد"))
    }
}
