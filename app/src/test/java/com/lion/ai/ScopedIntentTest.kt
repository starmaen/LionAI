package com.lion.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.AgentInterrupt
import com.lion.ai.agent.PhaseTracker
import com.lion.ai.core.MergeIntent
import com.lion.ai.core.RiskPolicy

class ScopedIntentTest {
    @Test fun explicitMergeCommandsAreRecognised() {
        listOf(
            "ادمج التعديلات", "ادمجها بعد نجاح البناء", "وادمجها", "أدمجه", "ثم ادمج", "ثم الدمج",
            "اصلح الخطأ وادمج", "اصلح البناء وادمجه في main", "ودمج التعديلات",
            "merge it when green", "merge the pr", "merge when build passes"
        ).forEach { assertTrue(it, MergeIntent.requested(it)); assertTrue(it, MergeIntent.permits(it)) }
    }

    @Test fun negatedOrUnrelatedMergeWordsAreNotRequests() {
        listOf(
            "لا تدمج", "افتح PR ولا تدمج قبل نجاح البناء", "بدون دمج", "دون الدمج", "لا تقم بالدمج",
            "do not merge", "don't merge yet", "without merging",
            "افتح طلب دمج", "open a pull request", "المتصفح المدمج", "اشرح لي الدالة"
        ).forEach { assertFalse(it, MergeIntent.requested(it)); assertFalse(it, MergeIntent.permits(it)) }
    }

    @Test fun nounFormPermitsButDoesNotForceMerge() {
        assertTrue(MergeIntent.permits("دمج تلقائي بعد النجاح"))
        assertFalse(MergeIntent.requested("دمج تلقائي بعد النجاح"))
        assertFalse(MergeIntent.requested("ما رقم البناء بعد الدمج؟"))
    }

    @Test fun riskPolicyNoLongerApprovesNegatedMerge() {
        assertFalse(RiskPolicy.userAskedToMerge("اصلح البناء ولا تدمج"))
        assertTrue(RiskPolicy.userAskedToMerge("اصلح البناء ثم ادمج"))
    }

    @Test fun mergeAskedWithClitics_isRequiredAfterGreenBuild() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true); t.onTool("github_create_pr", true); t.onBuild(true, false, false)
        val used = listOf("github_push_workspace", "github_create_pr")
        assertTrue(t.requiredStep("افتح PR وادمجها بعد نجاح البناء", used)!!.contains("github_merge_pr"))
    }

    @Test fun scopedDenialsDoNotStopOrRevokeWrite() {
        listOf(
            "لا تدمج", "لا تعدل ملف الإعدادات", "لا تلمس build.gradle وكمّل", "قلت لا تعدل MainActivity.kt",
            "لا ترفع مجلد docs"
        ).forEach {
            assertFalse(it, AgentInterrupt.isHardStop(it))
            assertFalse(it, AgentInterrupt.deniesChanges(it))
        }
    }

    @Test fun globalDenialsStillStopAndRevoke() {
        listOf(
            "لا تعدل", "لا تعدل اي ملف", "قلت لاتعدل اي شيء", "لاترفع تعديلات", "لا تمس الملف", "لا تتابع", "لا تدفع"
        ).forEach { assertTrue(it, AgentInterrupt.deniesChanges(it)) }
        listOf("لا تعدل", "لا تعدل اي ملف", "لا تتابع", "لا تدفع").forEach { assertTrue(it, AgentInterrupt.isHardStop(it)) }
    }
}
