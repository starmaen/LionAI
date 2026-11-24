package com.lion.ai

import com.lion.ai.core.AnalysisGrounding
import com.lion.ai.tools.LocalRag
import org.junit.Assert.assertTrue
import org.junit.Test

class RagBudgetTest {
    private val longDoc = (1..400).joinToString("\n") { "line $it alpha beta gamma delta epsilon zeta" }

    @Test
    fun queryModeNeverExceedsBudget() {
        val out = LocalRag.select(longDoc, "epsilon", maxChars = 3_000)
        assertTrue(out.length <= 3_000)
    }

    @Test
    fun summarizeModeNeverExceedsBudget() {
        val out = LocalRag.select(longDoc, "summarize", maxChars = 3_000)
        assertTrue(out.length <= 3_000)
    }

    @Test
    fun citationSeenInToolOutputIsGrounded() {
        val out = AnalysisGrounding.ungrounded("الخطأ في Foo.kt:12", emptyList(), "e: Foo.kt:12 unresolved reference")
        assertTrue(out.isEmpty())
    }
}
