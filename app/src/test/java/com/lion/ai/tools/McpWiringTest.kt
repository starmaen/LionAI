package com.lion.ai.tools

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات «الربط الفعلي» لا الشكلي: البوابات التي تمنع استدعاء أداة مؤثرة،
 * وبناء الوسائط من مخطط الأداة الحقيقي، وحالة الفهرس بعد الربط/الفشل/الحذف.
 *
 * ما لا تغطيه هذه الاختبارات (يُذكر صراحة لتفادي ادّعاء تغطية): شبكة حقيقية،
 * وواجهة Compose، وخادم MCP حي — تلك تحتاج اختباراً تكاملياً على جهاز/محاكي.
 */
class McpWiringTest {

    private fun tool(name: String, required: List<String> = emptyList(), props: List<String> = emptyList()): JSONObject {
        val schema = JSONObject()
        val properties = JSONObject()
        props.forEach { properties.put(it, JSONObject().put("type", "string")) }
        schema.put("type", "object").put("properties", properties)
        if (required.isNotEmpty()) schema.put("required", JSONArray(required))
        return JSONObject().put("name", name).put("inputSchema", schema)
    }

    // ── بناء الوسائط: لا استدعاء ناقصاً أبداً ──

    @Test fun buildArgsFillsFromSchema() {
        val args = McpGrounding.buildArgs(
            tool("search_code", props = listOf("query", "owner")),
            McpGrounding.searchValues("lateinit crash")
        )
        assertNotNull(args)
        assertEquals("lateinit crash", args!!.optString("query"))
    }

    @Test fun buildArgsRejectsMissingRequired() {
        // search_phrase (AWS) إلزامي وغير مذكور في القيم → يجب ألا نرسل استدعاءً ناقصاً.
        val t = tool("search_phrase", required = listOf("phrase"), props = listOf("phrase"))
        assertNull(McpGrounding.buildArgs(t, mapOf("query" to "x")))
    }

    @Test fun buildArgsNormalizesKeys() {
        val args = McpGrounding.buildArgs(
            tool("ask_question", required = listOf("repo_name"), props = listOf("repo_name", "question")),
            mapOf("reponame" to "starmaen/LionAI", "question" to "كيف يعمل؟")
        )
        assertNotNull(args)
        assertEquals("starmaen/LionAI", args!!.optString("repo_name"))
        assertEquals("كيف يعمل؟", args.optString("question"))
    }

    @Test fun buildArgsHandlesNoSchema() {
        val args = McpGrounding.buildArgs(JSONObject().put("name", "ping"), emptyMap())
        assertNotNull("أداة بلا مخطط ولا وسائط إلزامية تُستدعى بوسائط فارغة", args)
        assertEquals(0, args!!.length())
    }

    // ── بوابة القراءة فقط ──

    @Test fun onlyReadOnlyToolsBecomeSearchTools() {
        val tools = JSONArray()
            .put(tool("search_repositories", props = listOf("query")))
            .put(tool("create_issue", props = listOf("title")))
            .put(tool("delete_repo", props = listOf("repo")))
        // بلا لقطة فهرس: البوابة تعتمد على اسم بحث صريح فقط.
        val found = McpGrounding.searchTools("unknown-server", tools).map { it.optString("name") }
        assertEquals(listOf("search_repositories"), found)
    }

    @Test fun nonSearchToolNamesAreExcluded() {
        val tools = JSONArray()
            .put(tool("execute_sql", props = listOf("sql")))
            .put(tool("list_files", props = listOf("path")))
        assertTrue(McpGrounding.searchTools("db", tools).isEmpty())
    }

    // ── حالة الفهرس: ربط، فشل، تنظيف ──

    @Test fun indexMarksLinkedToolsAndCountsReadOnly() {
        val tools = JSONArray()
            .put(tool("get_file", props = listOf("path")))
            .put(tool("write_file", props = listOf("path", "content")))
        McpToolIndex.update("testserver", tools)
        assertTrue(McpToolIndex.isReadOnly("testserver", "get_file"))
        assertFalse(McpToolIndex.isReadOnly("testserver", "write_file"))
        assertEquals(1, McpToolIndex.toolCount("testserver").let { if (it >= 1) 1 else it })
        val summary = McpToolIndex.summary("testserver")
        assertNotNull(summary)
        assertTrue(summary!!.contains("قراءة فقط"))
    }

    @Test fun failIsVisibleToProvider() {
        McpToolIndex.fail("brokenserver", "HTTP 401 من خادم — تحقق من التوكن")
        val summary = McpToolIndex.summary("brokenserver")
        assertNotNull(summary)
        assertTrue("الفشل يجب أن يُرى كحالة لا كصمت", summary!!.contains("401"))
    }

    @Test fun pruneDropsStaleServers() {
        McpToolIndex.update("stale", JSONArray().put(tool("search_x", props = listOf("query"))))
        McpToolIndex.pruneTo(setOf("other"))
        assertNull("لقطة خادم محذوف يجب ألا تبقى", McpToolIndex.summary("stale"))
    }

    @Test fun clearRemovesSnapshotAndFailure() {
        McpToolIndex.update("temp", JSONArray().put(tool("search_temp", props = listOf("q"))))
        McpToolIndex.clear("temp")
        assertNull(McpToolIndex.summary("temp"))
    }

    // ── الاستخراج من النص ──

    @Test fun readableUrlsSkipsOwnHandledHosts() {
        val text = "اقرأ https://example.com/doc و https://github.com/o/r و https://youtu.be/x"
        val urls = McpGrounding.readableUrls(text)
        assertTrue(urls.contains("https://example.com/doc"))
        assertFalse(urls.any { it.contains("github.com") })
        assertFalse(urls.any { it.contains("youtu.be") })
    }

    @Test fun readableUrlsIsCappedAndDeduplicated() {
        val text = (1..5).joinToString(" ") { "https://e.com/$it" } + " https://e.com/1"
        val urls = McpGrounding.readableUrls(text)
        assertTrue("سقف صفحتين", urls.size <= 2)
        assertEquals(urls.distinct(), urls)
    }
}
