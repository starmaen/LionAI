package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.ContextProfiles
import com.lion.ai.agent.ToolAgent
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ToolGroup

class ToolBudgetTest {
    @Test
    fun picksFirstTierThatFitsBudget() {
        val out = ToolAgent.fitSystem(10, { "x".repeat(30) }, { "y".repeat(8) }, { "z" })
        assertEquals("y".repeat(8), out)
    }

    @Test
    fun fallsBackToSmallestWhenNothingFits() {
        val out = ToolAgent.fitSystem(5, { "x".repeat(30) }, { "y".repeat(20) })
        assertEquals("y".repeat(20), out)
    }

    @Test
    fun leanSetKeepsTheEditBuildLoopAndDiscovery() {
        val lean = ToolAgent.LEAN_TOOLS
        listOf("tools_schema", "file_read", "file_edit", "file_write", "android_build", "github_wait_run",
            "github_push_workspace", "github_commit_files")
            .forEach { assertTrue("$it missing", it in lean) }
    }

    /**
     * الحزمة المختصرة تُعرَض عبر Top-K عند تجاوز [AiTools.TOPK_LIMIT]، وTop-K يُقدّم كل اسم في
     * [AiTools.TOPK_ALWAYS] على غيره (Int.MAX_VALUE). لذلك الضمانة الحقيقية ليست أن كل اسم في
     * الحزمة يظهر في العرض، بل أن **ما يجب أن يراه المزود المضغوط دائماً** يظهر بمخططه.
     */
    @Test
    fun leanSetCarriesEveryToolTheLoopInstructionsNameAndAllOfThemExist() {
        val lean = ToolAgent.LEAN_TOOLS
        listOf("github_merge_pr", "github_dispatch", "github_get_run", "github_delete_branch", "code_doctor", "file_delete")
            .forEach { assertTrue("$it missing", it in lean) }
        val mustBeVisible = setOf(
            "tools_schema", "tools_groups", "todo_write", "task_complete", "file_read", "file_edit",
            "mcp_call", "media_present", "media_do"
        )
        assertTrue("TOP-K must not drop essentials", mustBeVisible.all { it in AiTools.TOPK_ALWAYS })
        val spec = AiTools.spec(ToolGroup.values().toSet(), FakePrefs(), lean)
        // كل اسم في TOPK_ALWAYS يجب أن يكون له تعريف مُسجَّل فعلاً، وإلا سقط بصمت من العرض.
        AiTools.TOPK_ALWAYS.forEach { assertTrue("$it has no definition", spec.contains(it)) }
    }

    @Test
    fun leanSetKeepsMcpToolsSoCompressedProvidersSeeTheMcpBlock() {
        val lean = ToolAgent.LEAN_TOOLS
        // في الحزمة كما هي…
        listOf("mcp_call", "mcp_list_tools").forEach { assertTrue("$it missing", it in lean) }
        // …وفي العرض المضغوط عند تجاوز السقف: أدوات MCP أصلية لا تُقتطع لأن مبدّل الأدوات
        // (mcp_call) بدونها يجعل فهرس MCP المُحقن بلا أداة تنفّذه.
        assertTrue("mcp_call must be Top-K always", "mcp_call" in AiTools.TOPK_ALWAYS)
        val want = setOf("mcp_call", "mcp_find", "tools_schema")
        val mcpOnly = lean.filter { it.startsWith("mcp_") }
        val shown = AiTools.spec(setOf(ToolGroup.MCP, ToolGroup.META), FakePrefs(), lean)
        assertTrue(shown.contains("mcp_call"))
        want.forEach { assertTrue("$it must stay in the compressed view", shown.contains(it)) }
        // فهرس MCP الذي يراه المزود يشير إلى mcp_call بالاسم.
        assertTrue(mcpOnly.isNotEmpty())
    }

    @Test
    fun generalChatWithoutKeywordsStillHasMetaToolsOnDemand() {
        val prefs = FakePrefs()
        prefs.edit().putBoolean("agent_tools", true).putBoolean("tools_everywhere", true).apply()
        val profile = ContextProfiles.of(ChatMode.GENERAL, prefs, "كيف حالك اليوم")
        assertTrue(profile.allowTools)
        assertTrue(profile.groups.contains(ToolGroup.META))
    }
}
