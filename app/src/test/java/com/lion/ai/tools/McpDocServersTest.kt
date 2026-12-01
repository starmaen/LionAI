package com.lion.ai.tools

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** خوادم التوثيق المتخصصة: AWS وJavadocs في الدليل، وبوابات المجال، ودعم وسيط search_phrase. */
class McpDocServersTest {
    private val awsSearch = JSONObject(
        """{"name":"aws___search_documentation","inputSchema":{"type":"object","properties":{"search_phrase":{"type":"string"},"limit":{"type":"integer"},"topics":{"type":"array"}},"required":["search_phrase"]}}"""
    )

    @Test
    fun awsSearchPhraseIsFilledFromQuestion() {
        val args = McpGrounding.buildArgs(awsSearch, McpGrounding.searchValues("s3 bucket policy"))
        assertNotNull(args)
        assertEquals("s3 bucket policy", args!!.getString("search_phrase"))
        assertFalse("الوسائط الاختيارية لا تُملأ", args.has("limit"))
    }

    @Test
    fun searchValuesCoverCommonArgumentNames() {
        val values = McpGrounding.searchValues("x")
        for (key in listOf("query", "q", "searchquery", "searchphrase", "question", "topic", "keywords")) {
            assertEquals("المفتاح $key", "x", values[key])
        }
    }

    @Test
    fun awsGateMatchesAwsTopicsOnly() {
        val gate = McpGrounding.docGate("aws")!!
        assertTrue(gate.containsMatchIn("how to configure s3 bucket policy"))
        assertTrue(gate.containsMatchIn("aws lambda timeout"))
        assertTrue(gate.containsMatchIn("خطأ في dynamodb"))
        assertFalse("lambda في Kotlin ليست AWS", gate.containsMatchIn("kotlin lambda expression"))
        assertFalse(gate.containsMatchIn("retrofit timeout"))
    }

    @Test
    fun javadocsGateMatchesJvmTopicsOnly() {
        val gate = McpGrounding.docGate("javadocs")!!
        assertTrue(gate.containsMatchIn("kotlin extension function"))
        assertTrue(gate.containsMatchIn("gradle dependency conflict"))
        assertFalse(gate.containsMatchIn("ما هي عاصمة فرنسا"))
    }

    @Test
    fun onlyDomainServersAreGated() {
        for (id in listOf("mslearn", "cloudflare", "aws", "javadocs")) {
            assertNotNull("بوابة $id", McpGrounding.docGate(id))
        }
        assertNull(McpGrounding.docGate("context7"))
        assertNull(McpGrounding.docGate("exa"))
    }

    @Test
    fun everyGatedServerExistsInCatalogWithoutToken() {
        for (id in listOf("mslearn", "cloudflare", "aws", "javadocs")) {
            val entry = McpCatalog.byId(id)
            assertNotNull("الخادم $id في الدليل", entry)
            assertTrue(entry!!.remote)
            assertFalse("الخادم $id بلا توكن", entry.needsToken)
        }
    }

    @Test
    fun awsAndJavadocsEndpointsAreOfficial() {
        assertEquals("https://knowledge-mcp.global.api.aws/mcp", McpCatalog.byId("aws")!!.target)
        assertEquals("https://www.javadocs.dev/mcp", McpCatalog.byId("javadocs")!!.target)
        assertTrue(McpCatalog.isCatalogRef("aws"))
        assertTrue(McpCatalog.isCatalogRef("javadocs"))
    }
}
