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
            {"name":"search_and_delete","annotations":{"readOnlyHint":true}},
            {"name":"search_records","description":"Search and delete stale records","annotations":{"readOnlyHint":true}},
            {"name":"query-docs"}
            ]"""
        )
        McpToolIndex.update("t1", tools)
        assertTrue(McpToolIndex.isReadOnly("t1", "read_file"))
        assertFalse(McpToolIndex.isReadOnly("t1", "write_file"))
        assertTrue(McpToolIndex.isReadOnly("t1", "custom"))
        assertFalse(McpToolIndex.isReadOnly("t1", "get_secret"))
        assertFalse("إشارة readOnly لا تتغلب على فعل حذف صريح", McpToolIndex.isReadOnly("t1", "search_and_delete"))
        assertFalse("يُفحص وصف الأداة أيضاً", McpToolIndex.isReadOnly("t1", "search_records"))
        assertTrue(McpToolIndex.isReadOnly("t1", "query-docs"))
        assertFalse(McpToolIndex.isReadOnly("t1", "unknown_tool"))
        assertFalse(McpToolIndex.isReadOnly("missing_server", "read_file"))
        assertEquals(7, McpToolIndex.toolCount("t1"))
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

    @Test fun bilingualSearchFindsRelevantToolsAcrossEnabledServersWithFullSchema() {
        val prefs = FakePrefs()
        prefs.edit().putString(
            "mcp_servers_v1",
            """[
              {"id":"weather-mcp","name":"Weather MCP","url":"https://example.test/mcp","enabled":true},
              {"id":"disabled-news","name":"News MCP","url":"https://example.test/news","enabled":false}
            ]"""
        ).commit()
        McpToolIndex.update(
            "weather-mcp",
            JSONArray(
                """[{"name":"get_weather_forecast","description":"Search current weather forecasts by city", "annotations":{"readOnlyHint":true},
                "inputSchema":{"type":"object","properties":{"city":{"type":"string"},"days":{"type":"integer"}},"required":["city"]}}]"""
            )
        )
        McpToolIndex.update(
            "disabled-news",
            JSONArray("""[{"name":"search_news","description":"Search current news"}]""")
        )

        val matches = McpToolIndex.search(prefs, "أعطني توقعات الطقس", 5)
        assertEquals(1, matches.size)
        assertEquals("weather-mcp", matches.single().serverId)
        assertEquals("get_weather_forecast", matches.single().entry.name)
        assertEquals(listOf("city"), matches.single().entry.required)
        assertTrue(matches.single().entry.inputSchema.contains("city"))

        McpToolIndex.clear("weather-mcp")
        McpToolIndex.clear("disabled-news")
    }

    @Test fun promptBlockIsEmptyWithoutServers() {
        assertEquals("", McpToolIndex.promptBlock(FakePrefs()))
    }

    @Test fun rolesAreKnownForReferenceServers() {
        assertEquals("قراءة صفحات الويب من الروابط", McpToolIndex.roleOf("fetch"))
        assertEquals("بحث الويب", McpToolIndex.roleOf(" Brave "))
        org.junit.Assert.assertNull(McpToolIndex.roleOf("custom-x"))
    }

    @Test fun readOnlyPolicyRejectsHiddenWriteTokens() {
        // اسم يبدأ بفعل قراءة لكنه يحمل شارة كتابة داخلية: يجب ألا يُعدّ قراءة فقط.
        assertFalse(McpToolIndex.readOnlyOf("search_and_delete", null))
        assertFalse(McpToolIndex.readOnlyOf("get_and_replace", null))
        assertFalse(McpToolIndex.readOnlyOf("read_then_write", null))
        // أفعال قراءة صريحة بلا شارة كتابة: قراءة فقط.
        assertTrue(McpToolIndex.readOnlyOf("read_file", null))
        assertTrue(McpToolIndex.readOnlyOf("search_repo", null))
        assertTrue(McpToolIndex.readOnlyOf("query-docs", null))
        // الاسم المجهول لا يُفترَز قراءةً: يخضع لبوابة الكتابة.
        assertFalse(McpToolIndex.readOnlyOf("execute", null))
        assertFalse(McpToolIndex.readOnlyOf("", null))
        // readOnlyHint مفيد كإشارة، لكنه لا يتغلب على اسم يصرّح بفعل كتابي.
        assertTrue(McpToolIndex.readOnlyOf("custom_lookup", true))
        assertTrue("كلمة dataset ليست فعل set", McpToolIndex.readOnlyOf("get_dataset_rows", true))
        assertFalse(McpToolIndex.readOnlyOf("search_and_delete", true))
        assertFalse(McpToolIndex.readOnlyOf("write_file", true))
        assertFalse(McpToolIndex.readOnlyOf("read_file", false))
        assertFalse(McpToolIndex.readOnlyOf("read_file", true, destructive = true))
    }

    @Test fun promptBlockExposesOnlyTheDomainServer() {
        // LION-MCP-DOMAINS: خادمان في مجالين مختلفين، وسؤال رياضي — يظهر خادم الرياضة وحده.
        val prefs = FakePrefs()
        prefs.edit().putString(
            "mcp_servers_v1",
            """[
              {"id":"sportscores","name":"Sports","url":"https://sports.example/mcp","enabled":true},
              {"id":"context7","name":"Docs","url":"https://mcp.context7.com/mcp","enabled":true}
            ]"""
        ).commit()
        McpToolIndex.update("sportscores", JSONArray("""[{"name":"get_live_scores","description":"Live scores"}]"""))
        McpToolIndex.update("context7", JSONArray("""[{"name":"query-docs","description":"Docs"}]"""))
        val block = McpToolIndex.promptBlock(prefs, "ما نتيجة مباراة اليوم؟")
        assertTrue(block, block.contains("[sportscores]"))
        assertFalse("خادم التوثيق لا يُعرض في سؤال رياضي", block.contains("[context7]"))
        McpToolIndex.clear("sportscores")
        McpToolIndex.clear("context7")
    }

    @Test fun promptBlockIsSilentForPlaybackWithoutMatchingServer() {
        // طلب تشغيل لا خادم MCP له: كتلة فارغة تماماً بدل إعلان خوادم لا تعطي رابطاً قابلاً للتشغيل.
        val prefs = FakePrefs()
        prefs.edit().putString(
            "mcp_servers_v1",
            """[{"id":"context7","name":"Docs","url":"https://mcp.context7.com/mcp","enabled":true}]"""
        ).commit()
        McpToolIndex.update("context7", JSONArray("""[{"name":"query-docs","description":"Docs"}]"""))
        assertEquals("", McpToolIndex.promptBlock(prefs, "شغّل لي أغنية"))
        McpToolIndex.clear("context7")
    }

    @Test fun domainRoutingCanBeSwitchedOff() {
        val prefs = FakePrefs()
        prefs.edit().putString(
            "mcp_servers_v1",
            """[
              {"id":"sportscores","name":"Sports","url":"https://sports.example/mcp","enabled":true},
              {"id":"context7","name":"Docs","url":"https://mcp.context7.com/mcp","enabled":true}
            ]"""
        ).putBoolean(McpToolIndex.PREF_DOMAIN_ROUTING, false).commit()
        McpToolIndex.update("sportscores", JSONArray("""[{"name":"get_live_scores","description":"Live scores"}]"""))
        McpToolIndex.update("context7", JSONArray("""[{"name":"query-docs","description":"Docs"}]"""))
        val block = McpToolIndex.promptBlock(prefs, "ما نتيجة مباراة اليوم؟")
        assertTrue("الإيقاف يعيد عرض كل الخوادم", block.contains("[sportscores]") && block.contains("[context7]"))
        McpToolIndex.clear("sportscores")
        McpToolIndex.clear("context7")
    }

    @Test fun awarenessBlockIsEmptyWithoutServers() {
        assertEquals("", McpToolIndex.awarenessBlock(FakePrefs()))
    }

    @Test fun awarenessBlockListsServersWithRolesButNoToolCalls() {
        val prefs = FakePrefs()
        prefs.edit().putString(
            "mcp_servers_v1",
            """[{"id":"fetch","name":"Fetch","url":"https://mcp.example/fetch","enabled":true}]"""
        ).commit()
        // LION-MCP-DOMAINS: العنوان صار «المختصة بهذا الطلب» لأن الكتلة تعرض خادم المجال وحده.
        val block = McpToolIndex.awarenessBlock(prefs)
        assertTrue(block, block.contains("خوادم MCP المختصة"))
        assertTrue(block, block.contains("[fetch]"))
        assertTrue(block, block.contains("قراءة صفحات الويب"))
        // كتلة الوعي للمسار المباشر: بلا صيغة استدعاء أدوات — الاستدعاء متاح في وضع الوكيل فقط.
        assertFalse(block.contains("mcp_call\""))
        assertTrue(block, block.contains("وضع الأدوات"))
        // تعطيل الخادم يعني فراغ الكتلة — لا حشو بلا خوادم فعالة.
        prefs.edit().putString(
            "mcp_servers_v1",
            """[{"id":"fetch","name":"Fetch","url":"https://mcp.example/fetch","enabled":false}]"""
        ).commit()
        assertEquals("", McpToolIndex.awarenessBlock(prefs))
    }
}
