package com.lion.ai.agent

import android.content.Context
import android.content.SharedPreferences
import com.lion.ai.providers.ChatTurn
import com.lion.ai.providers.ChatMode
import com.lion.ai.tools.ToolGroup

object ToolAgent {
    data class Result(
        val answer: String,
        val tools: List<String>,
        val complete: Boolean = true,
        val responded: Boolean = false,
        val stalled: Boolean = false,
        val protocolStall: Boolean = false,
        val stopKind: StopKind = StopKind.ERROR
    ) {
        val usedTools: Boolean get() = tools.isNotEmpty()
    }

    internal fun run(context: Context, prefs: SharedPreferences, prompt: String, apiKey: String, provider: String, model: String, accountId: String, history: List<ChatTurn>, baseSystemPrompt: String, groups: Set<ToolGroup>, timeoutMs: Long, providerLabel: String, chatMode: ChatMode, forceExecution: Boolean, userRequest: String, readOnly: Boolean): Result {
        return Result("تم استعادة الوكيل", emptyList())
    }

    internal fun stepBudget(chatMode: ChatMode, hasTools: Boolean, prefs: SharedPreferences? = null): Int = 24
    internal fun configuredSteps(prefs: SharedPreferences?): Int = 0
    internal fun autoExtendSteps(prefs: SharedPreferences?): Boolean = true
    internal fun isReadPermissionSeek(text: String): Boolean = false
    internal fun needsFinalAudit(m: Boolean, r: Boolean, a: Boolean, t: Boolean, o: Int, f: Int): Boolean = false
    internal fun parallelReads(calls: List<Any>): List<Any> = emptyList()
    internal fun isCapabilityDenial(text: String): Boolean = false
    internal fun buildFailed(output: String): Boolean = false
    internal fun ciResultFailed(ok: Boolean, output: String): Boolean = false
    internal fun noRunFound(output: String): Boolean = false
    internal fun isPermissionAsk(text: String): Boolean = false
    internal fun isIntentOnly(reply: String): Boolean = false
}