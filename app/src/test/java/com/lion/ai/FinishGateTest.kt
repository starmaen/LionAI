package com.lion.ai

import com.lion.ai.agent.FinishReport
import com.lion.ai.agent.NudgeBudget
import com.lion.ai.agent.Unmet
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** بوابة الإنهاء الموحّدة: لا تذكير أعمى متكرر، ولا دوران بلا تقدّم. */
class FinishGateTest {
    @Test fun sameNudgeTwiceWithoutProgressIsDenied() {
        val b = NudgeBudget()
        assertTrue(b.allow("finish", 3))
        assertFalse("النموذج تجاهل التذكير مرة؛ تكراره عمى", b.allow("finish", 3))
    }

    @Test fun progressReopensTheSameNudge() {
        val b = NudgeBudget()
        assertTrue(b.allow("finish", 3))
        b.progress()
        assertTrue(b.allow("finish", 3))
        b.progress()
        assertTrue(b.allow("finish", 3))
        b.progress()
        assertFalse("سقف النوع (3)", b.allow("finish", 3))
    }

    @Test fun differentKindsShareOneConsecutiveCap() {
        val b = NudgeBudget(consecutiveCap = 3, totalCap = 20)
        assertTrue(b.allow("a", 2)); assertTrue(b.allow("b", 2)); assertTrue(b.allow("c", 2))
        assertFalse("سقف متتالٍ مشترك بلا تقدّم", b.allow("d", 2))
        b.progress()
        assertTrue(b.allow("d", 2))
    }

    @Test fun totalCapBoundsTheWholeTask() {
        val b = NudgeBudget(consecutiveCap = 100, totalCap = 5)
        repeat(5) { assertTrue(b.allow("k$it", 1)); b.progress() }
        assertFalse(b.allow("k99", 1))
    }

    @Test fun pushPromptBatchesEveryUnmetItemInOneMessage() {
        val text = FinishReport.pushPrompt(
            listOf(
                Unmet("verify", "شغّل code_doctor", "كود بلا فحص"),
                Unmet("ci", "انتظر البناء", "بناء غير متحقق")
            )
        )
        assertTrue(text.contains("1) شغّل code_doctor"))
        assertTrue(text.contains("2) انتظر البناء"))
        assertTrue(text.contains("دفعة واحدة"))
    }

    @Test fun stopTextListsExactlyWhatRemains() {
        val text = FinishReport.stopText(listOf(Unmet("build", "p", "آخر بناء فشل ولم يُصلَح")))
        assertTrue(text.contains("آخر بناء فشل ولم يُصلَح"))
        assertTrue(text.contains("لم أعتبر المهمة مكتملة"))
    }
}
