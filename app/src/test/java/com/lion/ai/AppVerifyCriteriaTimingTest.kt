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
        assertEquals(5, AcceptanceCriteria.minExpectedOps(items))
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
        val sum = s.summary()
        assertNotNull(sum)
        assertTrue(sum!!.contains("20.0ث"))
        assertTrue(sum.contains("30.0ث"))
    }
}
