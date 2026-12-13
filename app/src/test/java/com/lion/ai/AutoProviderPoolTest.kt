package com.lion.ai

import com.lion.ai.agent.AnswerMode
import com.lion.ai.agent.AutoProviderPool
import com.lion.ai.agent.CentralBrain
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.LastRoute
import com.lion.ai.agent.OperationsRoom
import com.lion.ai.agent.Route
import com.lion.ai.agent.RoutePolicy
import com.lion.ai.agent.SmartRouter
import com.lion.ai.agent.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoProviderPoolTest {
    private val ids = setOf("gemini", "groq", "openai", "deepseek", "mistral")

    private fun configured(): FakePrefs = FakePrefs().also { prefs ->
        prefs.edit().putBoolean("auto_route", true).putString("provider", "anthropic").apply()
        (ids + "anthropic").forEach { prefs.edit().putString("api_key_$it", "configured").apply() }
    }

    @Test fun rejectsOverTenAndBlocksExecutionBelowFive() {
        val prefs = configured()
        assertTrue(AutoProviderPool.save(prefs, ids.take(4).toSet()))
        assertFalse(AutoProviderPool.isValid(prefs))
        assertTrue(RoutePolicy.appPlan(prefs, TaskKind.GENERAL, AnswerMode.BALANCED).isEmpty())
        assertTrue(RoutePolicy.serverPlan(prefs, TaskKind.GENERAL, AnswerMode.BALANCED, ChatMode.GENERAL).isEmpty())
        assertFalse(AutoProviderPool.save(prefs, (1..11).map { "id_$it" }.toSet()))
        assertEquals(4, AutoProviderPool.selected(prefs).size)
    }

    @Test fun automaticRoutesRescueAndStickyStayInsideSelectedProviders() {
        val prefs = configured()
        assertTrue(AutoProviderPool.save(prefs, ids))
        assertTrue(AutoProviderPool.isValid(prefs))
        LastRoute.set(prefs, "chat", Route("anthropic", "outside"))
        val app = RoutePolicy.appPlan(prefs, TaskKind.GENERAL, AnswerMode.BALANCED, chatId = "chat")
        val server = RoutePolicy.serverPlan(prefs, TaskKind.GENERAL, AnswerMode.BALANCED, ChatMode.GENERAL, "chat")
        val rescue = CentralBrain.rescueRoutes(prefs, TaskKind.GENERAL, emptyList(), image = false)
        assertTrue(app.isNotEmpty())
        assertTrue(app.all { it.provider in ids })
        assertTrue(server.all { it.provider in ids })
        assertTrue(rescue.all { it.provider in ids })
        assertTrue(OperationsRoom.apiMembers(prefs).all { it in ids })
        assertTrue(SmartRouter.plan(prefs, TaskKind.FAST).all { it.provider in ids })
    }

    @Test fun disabledProviderCannotSatisfyTheMinimum() {
        val prefs = configured()
        AutoProviderPool.save(prefs, ids)
        prefs.edit().putBoolean("enabled_gemini", false).apply()
        assertFalse(AutoProviderPool.isValid(prefs))
        assertTrue(RoutePolicy.appPlan(prefs, TaskKind.GENERAL, AnswerMode.BALANCED).isEmpty())
    }

    @Test fun manualChoiceWorksWithoutAutomaticPool() {
        val prefs = configured()
        prefs.edit().putBoolean("auto_route", false).putString("provider", "gemini").apply()
        assertEquals("gemini", RoutePolicy.appPlan(prefs, TaskKind.GENERAL, AnswerMode.BALANCED).first().provider)
    }
}
