package com.lion.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.TaskContinuity
import com.lion.ai.tools.ToolResult

class NotExecutedMutationTest {
    /** أداة رُفضت قبل التنفيذ (مثل code_run بوسائط خاطئة) لا تترك عملية «غير مؤكدة» تطلب التحقق لاحقاً. */
    @Test fun discardedMutationLeavesNoUncertainReceipt() {
        val m = TaskContinuity()
        assertTrue(m.beginMutation("k"))
        assertTrue(m.hasUncertainMutation())
        m.discardMutation("k")
        assertFalse(m.hasUncertainMutation())
        assertNull(m.receipt("k"))
    }

    @Test fun realNetworkFailureStaysUncertain() {
        val m = TaskContinuity()
        m.beginMutation("n")
        m.recordMutation("n", "timeout", ok = false)
        assertTrue(m.hasUncertainMutation())
    }

    @Test fun toolResultDefaultsToExecuted() {
        assertTrue(ToolResult("x", "o", true).executed)
        assertFalse(ToolResult("x", "o", false, executed = false).executed)
    }
}
