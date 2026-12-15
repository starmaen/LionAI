package com.lion.ai

import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.Orchestrator
import com.lion.ai.agent.RequestState
import com.lion.ai.agent.RouteKind
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ToolGroup
import com.lion.ai.tools.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-ORCHESTRATOR: اختبارات طبقة التنسيق الواحدة — المصنّف، آلة الحالة، سياسة
 * المهلة/الإعادة/الذاكرة، درع «لا سأفعل بلا تنفيذ»، وملخّص لوحة المراقبة.
 */
class OrchestratorTest {

    // ===== المصنّف: معرفة عامة / إجراء أدوات / هجين =====

    @Test
    fun classify_general_when_agent_not_requested() {
        assertEquals(RouteKind.GENERAL_KNOWLEDGE, Orchestrator.classify(ChatMode.GENERAL, false, emptySet(), false))
    }

    @Test
    fun classify_general_when_no_tool_groups() {
        assertEquals(RouteKind.GENERAL_KNOWLEDGE, Orchestrator.classify(ChatMode.GENERAL, false, emptySet(), true))
    }

    @Test
    fun classify_app_action_for_exec_group() {
        assertEquals(RouteKind.APP_TOOL_ACTION, Orchestrator.classify(ChatMode.GENERAL, false, setOf(ToolGroup.FILES), true))
        assertEquals(RouteKind.APP_TOOL_ACTION, Orchestrator.classify(ChatMode.GENERAL, false, setOf(ToolGroup.GITHUB), true))
        assertEquals(RouteKind.APP_TOOL_ACTION, Orchestrator.classify(ChatMode.GENERAL, false, setOf(ToolGroup.MCP), true))
    }

    @Test
    fun classify_app_action_when_work_open() {
        assertEquals(RouteKind.APP_TOOL_ACTION, Orchestrator.classify(ChatMode.GENERAL, true, setOf(ToolGroup.WEB), true))
    }

    @Test
    fun classify_hybrid_for_web_fetch() {
        assertEquals(RouteKind.HYBRID, Orchestrator.classify(ChatMode.GENERAL, false, setOf(ToolGroup.WEB), true))
        assertEquals(RouteKind.HYBRID, Orchestrator.classify(ChatMode.GENERAL, false, setOf(ToolGroup.MEDIA), true))
    }

    @Test
    fun classify_code_mode_is_app_action() {
        assertEquals(RouteKind.APP_TOOL_ACTION, Orchestrator.classify(ChatMode.CODE, false, setOf(ToolGroup.WEB), true))
    }

    // ===== آلة الحالة: Pending → Running → Succeeded/Failed =====

    @Test
    fun state_transitions_forward_only() {
        assertTrue(Orchestrator.canTransition(RequestState.PENDING, RequestState.RUNNING))
        assertTrue(Orchestrator.canTransition(RequestState.PENDING, RequestState.FAILED))
        assertTrue(Orchestrator.canTransition(RequestState.RUNNING, RequestState.SUCCEEDED))
        assertTrue(Orchestrator.canTransition(RequestState.RUNNING, RequestState.FAILED))
        assertFalse(Orchestrator.canTransition(RequestState.PENDING, RequestState.SUCCEEDED))
        assertFalse(Orchestrator.canTransition(RequestState.SUCCEEDED, RequestState.RUNNING))
        assertFalse(Orchestrator.canTransition(RequestState.FAILED, RequestState.SUCCEEDED))
        assertFalse(Orchestrator.canTransition(RequestState.RUNNING, RequestState.PENDING))
    }

    @Test
    fun trace_lifecycle_begin_running_finish() {
        val prefs = FakePrefs()
        val id = Orchestrator.begin(prefs, "orch-chat-1", RouteKind.HYBRID, "ما أخبار التشفير في السوق؟", now = 1_000L)
        Orchestrator.markRunning(id)
        Orchestrator.recordTool("orch-chat-1", "web_search", ok = true, ms = 800L, attempt = 1)
        val done = Orchestrator.finish(prefs, id, ok = true, provider = "gemini", now = 3_000L)
        assertNotNull(done)
        assertEquals(RequestState.SUCCEEDED, done!!.state)
        assertEquals(2_000L, done.latencyMs)
        assertEquals(1, done.tools.size)
        assertTrue(done.tools[0].ok)
        // الإغلاق مرة ثانية مرفوض (لا انتقال بعد النهاية)
        assertNull(Orchestrator.finish(prefs, id, ok = false, failure = "late", now = 4_000L))
        // تتبّع معلّق (لم يُغلق) لنفس المحادثة يُغلق كـ FAILED(superseded) عند الطلب التالي
        val id2 = Orchestrator.begin(prefs, "orch-chat-1", RouteKind.GENERAL_KNOWLEDGE, "مرحبا", now = 5_000L)
        val id3 = Orchestrator.begin(prefs, "orch-chat-1", RouteKind.GENERAL_KNOWLEDGE, "سؤال ثانٍ", now = 6_000L)
        val all = Orchestrator.load(prefs)
        val superseded = all.firstOrNull { it.traceId == id2 && it.state == RequestState.FAILED }
        assertNotNull(superseded)
        assertEquals("superseded", superseded!!.failure)
        Orchestrator.finish(prefs, id3, ok = true, provider = "gemini", now = 7_000L)
    }

    // ===== سياسة المهلة والإعادة =====

    @Test
    fun retry_only_transient_read_failures() {
        val transient = ToolResult("web_search", "تعذر الاتصال", false, errorCode = "E_TIMEOUT", retryable = true)
        assertTrue(Orchestrator.shouldRetry(transient, attempt = 1, mutating = false))
        assertTrue(Orchestrator.shouldRetry(transient, attempt = 2, mutating = false))
        assertFalse(Orchestrator.shouldRetry(transient, attempt = 3, mutating = false)) // بعد إعادتين يُسلَّم الفشل
        assertFalse(Orchestrator.shouldRetry(transient, attempt = 1, mutating = true))  // الكتابة لا تُعاد أبداً
        val logical = ToolResult("file_read", "الملف غير موجود", false, errorCode = "E_NOT_FOUND")
        assertFalse(Orchestrator.shouldRetry(logical, attempt = 1, mutating = false))   // فشل منطقي لا يُعاد
    }

    @Test
    fun backoff_schedule_is_growing() {
        assertEquals(400L, Orchestrator.retryDelayMs(1))
        assertEquals(1_200L, Orchestrator.retryDelayMs(2))
        assertEquals(1_200L, Orchestrator.retryDelayMs(9)) // ثابت بعد آخر درجة
    }

    @Test
    fun long_running_tools_exempt_from_9s_timeout() {
        assertTrue(Orchestrator.isLongRunning("mcp_call"))
        assertTrue(Orchestrator.isLongRunning("github_wait_run"))
        assertTrue(Orchestrator.isLongRunning("media_do"))
        assertFalse(Orchestrator.isLongRunning("web_search"))
        assertFalse(Orchestrator.isLongRunning("file_read"))
    }

    @Test
    fun timeout_result_is_explicit_failure_not_invented_answer() {
        val r = Orchestrator.timeoutResult(com.lion.ai.agent.ToolCall("web_search", org.json.JSONObject()))
        assertFalse(r.ok)
        assertEquals("E_TIMEOUT", r.errorCode)
        assertTrue(r.output.contains("فشل"))
    }

    // ===== الذاكرة المؤقتة =====

    @Test
    fun cache_put_get_and_ttl_expiry() {
        val key = "web_search\u0001q=android"
        val res = ToolResult("web_search", "نتيجة", true)
        Orchestrator.cachePut(key, res, now = 10_000L)
        assertEquals(res, Orchestrator.cacheGet(key, now = 10_000L))
        assertEquals(res, Orchestrator.cacheGet(key, now = 10_000L + Orchestrator.CACHE_TTL_MS)) // عند الحدّ بعد صالح
        assertNull(Orchestrator.cacheGet(key, now = 10_000L + Orchestrator.CACHE_TTL_MS + 1))     // منتهٍ
        assertNull(Orchestrator.cacheGet("other-key", now = 10_000L))
    }

    @Test
    fun cache_allowlist_is_read_only_network_lookups() {
        assertTrue("web_search" in Orchestrator.CACHEABLE_TOOLS)
        assertTrue("news_search" in Orchestrator.CACHEABLE_TOOLS)
        assertFalse("file_read" in Orchestrator.CACHEABLE_TOOLS)
        assertFalse("file_edit" in Orchestrator.CACHEABLE_TOOLS)
        assertFalse("github_write_file" in Orchestrator.CACHEABLE_TOOLS)
    }

    // ===== درع الدقة: لا «سأفعل» بلا تنفيذ =====

    @Test
    fun promise_without_tools_gets_explicit_failure_notice() {
        val reply = "سأنفّذ ذلك الآن، انتظر قليلاً."
        val guarded = Orchestrator.guardPromise(reply, toolsUsed = emptyList())
        assertTrue(guarded.contains(Orchestrator.NO_EXECUTION_NOTICE))
        assertTrue(guarded.startsWith(reply.trimEnd()))
    }

    @Test
    fun promise_with_executed_tools_untouched() {
        val reply = "سأنفّذ الأمر الآن."
        assertEquals(reply, Orchestrator.guardPromise(reply, toolsUsed = listOf("file_edit")))
    }

    @Test
    fun plain_answer_without_tools_untouched() {
        val reply = "المسافة بين الأرض والشمس نحو 150 مليون كيلومتر."
        assertEquals(reply, Orchestrator.guardPromise(reply, toolsUsed = emptyList()))
    }

    @Test
    fun promise_detection_normalizes_tashkeel_and_hamza() {
        assertTrue(Orchestrator.isBarePromise("سأنفّذ الأمر"))   // تشديد وتشكيل يُزالان
        assertTrue(Orchestrator.isBarePromise("سأفعلها فوراً"))  // أ تُحوّل إلى ا
        assertTrue(Orchestrator.isBarePromise("جاري التحضير"))
        assertFalse(Orchestrator.isBarePromise("تم التنفيذ بنجاح"))
        assertFalse(Orchestrator.isBarePromise("هذه معلومة عامة بلا أي وعد"))
    }

    // ===== الاختيار: حدّ الأدوات المرسلة =====

    @Test
    fun selection_with_query_caps_at_always_plus_relevant() {
        val defs = (1..70).map { AiTools.Def("tool_$it", ToolGroup.UTIL, "{}", "أداة تجريبية") }
        val chosen = AiTools.selectTopK(defs, "file read")
        assertTrue(
            "اختيار بطلب محدّد يجب أن يتخطى الحدّ الأقصى المديد: ${chosen.size}",
            chosen.size <= AiTools.TOPK_ALWAYS.size + AiTools.QUERY_TOPK_EXTRA
        )
        assertTrue(chosen.size >= AiTools.QUERY_TOPK_EXTRA)
    }

    @Test
    fun selection_without_query_keeps_general_limit() {
        val defs = (1..70).map { AiTools.Def("tool_$it", ToolGroup.UTIL, "{}", "أداة تجريبية") }
        val chosen = AiTools.selectTopK(defs, "")
        assertEquals(AiTools.TOPK_LIMIT, chosen.size)
    }

    // ===== لوحة المراقبة: الملخّص =====

    @Test
    fun summary_counts_states_latency_and_failures() {
        val prefs = FakePrefs()
        val ok1 = Orchestrator.begin(prefs, "orch-sum-a", RouteKind.HYBRID, "بحث", now = 10_000L)
        Orchestrator.markRunning(ok1)
        Orchestrator.finish(prefs, ok1, ok = true, provider = "gemini", now = 12_000L)
        val ok2 = Orchestrator.begin(prefs, "orch-sum-b", RouteKind.GENERAL_KNOWLEDGE, "مرحبا", now = 20_000L)
        Orchestrator.markRunning(ok2)
        Orchestrator.finish(prefs, ok2, ok = true, provider = "openai", now = 20_500L)
        val bad = Orchestrator.begin(prefs, "orch-sum-c", RouteKind.APP_TOOL_ACTION, "شغّل البناء", now = 30_000L)
        Orchestrator.markRunning(bad)
        Orchestrator.finish(prefs, bad, ok = false, provider = "gemini", failure = "provider_stall", now = 34_000L)
        val bad2 = Orchestrator.begin(prefs, "orch-sum-d", RouteKind.APP_TOOL_ACTION, "شغّل البناء", now = 40_000L)
        Orchestrator.markRunning(bad2)
        Orchestrator.finish(prefs, bad2, ok = false, provider = "openai", failure = "provider_stall", now = 43_000L)

        val s = Orchestrator.summary(prefs)
        assertEquals(4, s.total)
        assertEquals(2, s.succeeded)
        assertEquals(2, s.failed)
        assertEquals((2_000L + 500L + 4_000L + 3_000L) / 4, s.avgLatencyMs)
        assertEquals(listOf("provider_stall" to 2), s.topFailures)
    }

    @Test
    fun summary_on_empty_prefs_is_zeroed() {
        val s = Orchestrator.summary(FakePrefs())
        assertEquals(0, s.total)
        assertEquals(0, s.succeeded)
        assertEquals(0, s.failed)
        assertEquals(0L, s.avgLatencyMs)
        assertTrue(s.topFailures.isEmpty())
    }
}
