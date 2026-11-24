package com.lion.ai.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import com.lion.ai.agent.FindingsLedger
import com.lion.ai.core.AnalysisGrounding
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Context

@RunWith(AndroidJUnit4::class)
class RAGAnalysisTest {
    @Test
    fun testCoverageForFile() {
        val ledger = FindingsLedger()
        ledger.record("testTool", "core/AnalysisGrounding.kt", true, "(الأسطر 10-20 من 100)")
        val coverage = ledger.coverageByName()
        assertEquals(1, coverage.size)
        assertTrue(coverage.containsValue(10 to 100))
    }

    @Test
    fun testLineIssues() {
        val grounding = AnalysisGrounding()
        val coverage = mapOf("core/AnalysisGrounding.kt" to 10 to 20)
        val issues = grounding.lineIssues("core/AnalysisGrounding.kt:25", coverage)
        assertTrue(issues.isEmpty())
    }
}