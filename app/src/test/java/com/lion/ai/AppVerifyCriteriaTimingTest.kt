package com.lion.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.AcceptanceCriteria
import com.lion.ai.agent.RoundStats
import com.lion.ai.tools.CodeRunner

class AcceptanceCriteriaTest {
    @Test fun parsesSequentialNumberedSteps() {
        val items = AcceptanceCriteria.parse(
            "نفّذ في مساحة العمل:\n1) أنشئ المجلد lion_t1\n2) شغّله\n   require(\"x\");\n3. عدّل الملف\n4- شغّله ثانية\nشكراً"
        )
        assertEquals(listOf("أنشئ المجلد lion_t1", "شغّله", "عدّل الملف", "شغّله ثانية"), items)
    }

    @Test fun arabicIndicDigitsAreAccepted() {
        assertEquals(3, AcceptanceCriteria.parse("١) أ\n٢) ب\n٣) ج").size)
    }

    @Test fun fewerThanThreeOrNonSequentialIsIgnored() {
        assertTrue(AcceptanceCriteria.parse("1) أ\n2) ب").isEmpty())
        assertTrue(AcceptanceCriteria.parse("2) أ\n3) ب\n4) ج").isEmpty())
        assertTrue(AcceptanceCriteria.parse("اشرح لي هذا الخطأ").isEmpty())
    }

    @Test fun promptAndExpectedOps() {
        val items = listOf("أ", "ب", "ج", "د", "هـ", "و", "ز")
        assertEquals(3, AcceptanceCriteria.minExpectedOps(items))
        val line = AcceptanceCriteria.promptLine(items)
        assertTrue(line.contains("7 بنود") && line.contains("1) أ") && line.contains("7) ز"))
    }
}

class RoundStatsTest {
    @Test fun summaryNeedsTwoProviderRounds() {
        val s = RoundStats()
        assertNull(s.summary())
        s.addProvider(5000)
        assertNull(s.summary())
    }

    @Test fun summaryReportsAverageSlowestAndShares() {
        val s = RoundStats()
        s.addProvider(10_000)
        s.addProvider(30_000)
        s.addTools(20_000)
        val text = s.summary()
        assertNotNull(text)
        assertTrue(text!!.contains("2 جولة") && text.contains("20.0") && text.contains("30.0"))
        assertTrue(text.contains("66%") && text.contains("34%"))
    }

    @Test fun timedWrappersRecordAndPropagateResult() = runBlocking {
        val s = RoundStats()
        assertEquals(7, s.timedProvider { 7 })
        assertEquals("x", s.timedProvider { "x" })
        s.timedTools { Thread.sleep(5) }
        assertNotNull(s.summary())
    }
}

class SyntaxKindTest {
    @Test fun kindsByExtension() {
        assertEquals("node", CodeRunner.syntaxKind("lion_t1/a.js"))
        assertEquals("node", CodeRunner.syntaxKind("x.MJS"))
        assertEquals("json", CodeRunner.syntaxKind("package.json"))
        assertEquals("sh", CodeRunner.syntaxKind("run.sh"))
        assertNull(CodeRunner.syntaxKind("Main.kt"))
        assertNull(CodeRunner.syntaxKind("README"))
    }
}
