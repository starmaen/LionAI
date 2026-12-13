package com.lion.ai

import org.junit.Assert.*
import org.junit.Test
import com.lion.ai.agent.AutoProviderPool
import com.lion.ai.agent.AgentSession
import com.lion.ai.agent.ProviderStick
import com.lion.ai.agent.Route
import com.lion.ai.agent.RoutePolicy
import com.lion.ai.agent.TaskKind
import com.lion.ai.agent.ToolCall
import com.lion.ai.tools.AiTools

class ContinuityRoutingTest {
    private fun prefs() = FakePrefs().also { it.edit().putBoolean("auto_route",true)
        .putString("provider","gemini").putString("api_key_openai","test-key")
        .putString("api_key_gemini","test-key").apply()
        AutoProviderPool.save(it, setOf("gemini", "openai", "groq", "deepseek", "mistral"))
    }
    @Test fun healthyProviderAndModelRemainPinnedAcrossTaskTypesAndCompletion() {
        val p=prefs();ProviderStick.set(p,"chatA","openai","pinned-model")
        val ranked=listOf(Route("gemini","new-choice"),Route("openai","different-model"))
        for (kind in listOf(TaskKind.DEV,TaskKind.GENERAL,TaskKind.FAST,TaskKind.LONG_DOC)) {
            val route=RoutePolicy.applySticky(p,kind,"chatA",ranked).first()
            assertEquals("openai",route.provider);assertEquals("pinned-model",route.model)
        }
        AgentSession("chatA").markCompleted()
        assertEquals("openai",ProviderStick.get(p,"chatA"))
    }
    @Test fun pinsArePerConversationNotGlobalActiveChat() {
        val p=prefs();ProviderStick.set(p,"chatA","openai","a")
        assertNull(ProviderStick.get(p,"chatB"))
    }
    @Test fun autoPinSurvivesProviderSettingChangeUntilProviderFails() {
        // في التلقائي يثبت المزود الناجح حتى يفشل، ولا يتأثر بتغيير المزود المختار في الإعدادات.
        val p=prefs();ProviderStick.set(p,"chatA","openai","a")
        p.edit().putString("provider","deepseek").apply()
        assertEquals("openai",ProviderStick.get(p,"chatA"))
    }
    @Test fun switchingToManualReleasesAutoPin() {
        val p=prefs();ProviderStick.set(p,"chatA","openai","a")
        p.edit().putBoolean("auto_route",false).apply()
        assertNull(ProviderStick.get(p,"chatA"))
    }
    @Test fun manualModeNeverCreatesAPin() {
        val p=prefs();p.edit().putBoolean("auto_route",false).apply()
        ProviderStick.set(p,"chatA","openai","a")
        assertNull(ProviderStick.get(p,"chatA"))
    }
    @Test fun anExplicitModelSettingOverridesSavedModel() {
        val p=prefs();ProviderStick.set(p,"chatA","openai","old")
        p.edit().putString("model_openai","user-selected").apply()
        assertEquals("user-selected",RoutePolicy.applySticky(p,TaskKind.DEV,"chatA",listOf(Route("openai","old"))).first().model)
    }
    @Test fun hiddenMutationPathsAreClassifiedBeforeExecution() {
        assertTrue(AiTools.isMutation(ToolCall("web_api",org.json.JSONObject().put("method","POST"),"")))
        assertFalse(AiTools.isMutation(ToolCall("web_api",org.json.JSONObject().put("method","GET"),"")))
        // LION-DB-SPLIT-1: db_query قراءة خالصة الآن، والكتابة عبر db_execute (write=true)
        assertTrue(AiTools.isMutation(ToolCall("db_execute",org.json.JSONObject(),"")))
        assertFalse(AiTools.isMutation(ToolCall("db_query",org.json.JSONObject(),"")))
        assertTrue(AiTools.isMutation(ToolCall("mcp_call",org.json.JSONObject(),"")))
        assertFalse(AiTools.isMutation(ToolCall("github_read_file",org.json.JSONObject(),"")))
    }
}
