package com.lion.ai

import com.lion.ai.agent.AgentGate
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.UserIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsQuestionTest {
    private val complaint =
        "انت تكرر نفس الجواب انا سالتك سؤال واضح ومحدد هل الادوات موجوده وهل انت قادر للوصول الى الادوات ام لا"

    @Test fun embeddedToolsQuestionIsCapabilityNotTask() {
        assertEquals(UserIntent.Kind.CAPABILITY, UserIntent.classify(complaint))
    }

    @Test fun complaintNeverOpensToolsEvenWithOpenWork() {
        for (mode in ChatMode.values()) {
            assertFalse(AgentGate.shouldUseAgent(complaint, true, mode))
            assertFalse(AgentGate.shouldUseAgent(complaint, false, mode))
        }
    }

    @Test fun pureRepeatComplaintStaysDirect() {
        val t = "انت تكرر نفس الجواب"
        assertTrue(UserIntent.isConversationMeta(t))
        assertFalse(AgentGate.shouldUseAgent(t, true, ChatMode.CODE))
    }

    @Test fun complaintWithLaterCommandIsStillATask() {
        assertFalse(UserIntent.isConversationMeta("انت تكرر نفس الجواب. اصلح ملف Main.kt"))
    }

    @Test fun specificTargetQuestionStaysATask() {
        assertEquals(UserIntent.Kind.REQUEST, UserIntent.classify("هل تستطيع اصلاح الملف Main.kt"))
    }

    @Test fun realProjectFailureStillOpensTools() {
        assertTrue(AgentGate.shouldUseAgent("فشل البناء بعد التعديل", false, ChatMode.CODE))
    }
}
