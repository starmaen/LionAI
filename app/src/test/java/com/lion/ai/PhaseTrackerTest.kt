package com.lion.ai

import com.lion.ai.agent.buildWorkflows
import com.lion.ai.agent.PhaseTracker
import com.lion.ai.agent.PhaseTracker.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseTrackerTest {
    @Test fun fullCycleAdvancesInOrder() {
        val t = PhaseTracker()
        t.onTool("github_clone", true); assertEquals(Phase.CLONED, t.phase)
        t.onTool("github_create_branch", true); assertEquals(Phase.BRANCHED, t.phase)
        t.onTool("file_edit", true, localMutation = true); assertEquals(Phase.EDITING, t.phase)
        t.onTool("code_doctor", true, verifyTool = true); assertEquals(Phase.VERIFIED, t.phase)
        t.onTool("github_push_workspace", true); assertEquals(Phase.PUSHED, t.phase)
        t.onBuild(passed = true, failed = false, noRun = false); assertEquals(Phase.BUILD_OK, t.phase)
        t.onTool("github_create_pr", true)
        t.onTool("github_merge_pr", true); assertEquals(Phase.MERGED, t.phase)
    }

    @Test fun mergeBlockedUntilBuildPasses() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        assertNotNull(t.blockReason("github_merge_pr"))
        t.onBuild(passed = false, failed = true, noRun = false)
        assertNotNull(t.blockReason("github_merge_pr"))
        t.onTool("github_push_workspace", true)
        t.onBuild(passed = true, failed = false, noRun = false)
        assertNull(t.blockReason("github_merge_pr"))
    }

    @Test fun missingRunIsNotProofOfNoCi() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        t.onBuild(passed = false, failed = false, noRun = true)
        assertNotNull(t.blockReason("github_merge_pr"))
        assertTrue(t.directive().contains("PR"))
    }

    @Test fun staleFailureAndDryRunDoNotChangePhase() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true, dryRun = true)
        assertEquals(Phase.UNDERSTAND, t.phase)
        t.onTool("github_push_workspace", true)
        t.onBuild(passed = false, failed = true, noRun = false, stale = true)
        assertEquals(Phase.PUSHED, t.phase)
    }

    @Test fun failedToolNeverAdvances() {
        val t = PhaseTracker()
        t.onTool("github_clone", false)
        assertEquals(Phase.UNDERSTAND, t.phase)
        assertTrue(!t.cloned)
    }

    @Test fun directiveFollowsActualState() {
        val t = PhaseTracker()
        t.onTool("file_edit", true, localMutation = true)
        assertTrue(t.directive().contains("تحقّق"))
        t.onTool("github_push_workspace", true)
        assertTrue(t.directive().contains("github_wait_run"))
        t.onBuild(passed = false, failed = true, noRun = false)
        assertTrue(t.directive().contains("build_diagnose"))
    }

    @Test fun changeIsReportedOnce() {
        val t = PhaseTracker()
        t.onTool("github_clone", true)
        assertEquals(Phase.CLONED, t.takeChange())
        assertNull(t.takeChange())
    }

    @Test fun ciGateSurvivesEditsAfterPush() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        assertTrue(t.awaitingCi)
        t.onTool("file_edit", true, localMutation = true)   // تعديل بعد الدفع لا يُسقط انتظار CI
        assertTrue(t.awaitingCi)
        t.onBuild(passed = true, failed = false, noRun = false)
        assertTrue(!t.awaitingCi)
    }

    @Test fun missingRunStillWaitsAfterAnotherPush() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        t.onBuild(passed = false, failed = false, noRun = true)
        assertTrue(t.awaitingCi)
        t.onTool("github_push_workspace", true)
        assertTrue(t.awaitingCi)
    }

    @Test fun staleFailureDoesNotCountAndNewResultClearsFailure() {
        val t = PhaseTracker()
        t.onBuild(passed = false, failed = true, noRun = false, stale = true)
        assertTrue(!t.buildFailed)
        t.onBuild(passed = false, failed = true, noRun = false)
        assertTrue(t.buildFailed)
        t.onBuild(passed = true, failed = false, noRun = false)
        assertTrue(!t.buildFailed)
    }

    @Test fun openPrIsRequiredAfterPushWhenRequested() {
        val t = PhaseTracker()
        t.onTool("github_clone", true); t.onTool("github_push_workspace", true)
        val used = listOf("github_clone", "github_push_workspace")
        assertTrue(t.requiredStep("ادفع وافتح PR نحو main", used)!!.contains("github_create_pr"))
        assertEquals(null, PhaseTracker().requiredStep("اشرح لي الدالة", used))
    }

    @Test fun mergeIsRequiredAfterGreenBuildOnlyWhenAsked() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true); t.onTool("github_create_pr", true); t.onBuild(true, false, false)
        val used = listOf("github_push_workspace", "github_create_pr")
        assertTrue(t.requiredStep("افتح PR ثم ادمج بعد نجاح البناء", used)!!.contains("github_merge_pr"))
        val u = PhaseTracker()
        u.onTool("github_push_workspace", true); u.onTool("github_create_pr", true); u.onBuild(true, false, false)
        assertEquals(null, u.requiredStep("افتح PR ولا تدمج قبل نجاح البناء", used))
    }

    @Test fun repeatedReadGetsRedirectHint() {
        val t = PhaseTracker()
        assertTrue(t.repeatHint("file_read:a").contains("تتكرر (1)"))
        assertTrue(t.repeatHint("file_read:a").contains("تتكرر (2)"))
    }
    @Test fun failureSurvivesEditsPendingAndMissingRuns() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        t.onBuild(false, true, false)
        t.onTool("file_edit", true, localMutation = true)
        t.onBuild(false, false, false)
        t.onBuild(false, false, true)
        assertTrue(t.buildFailed)
        assertNotNull(t.blockReason("github_merge_pr"))
        t.onTool("github_push_workspace", true)
        assertTrue(t.awaitingCi)
        assertTrue(!t.buildFailed)
        assertNotNull(t.blockReason("github_merge_pr"))
        t.onBuild(true, false, false)
        assertNull(t.blockReason("github_merge_pr"))
    }

    @Test fun editsAfterPushCannotBeMergedEvenIfVerified() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        t.onTool("file_edit", true, localMutation = true)
        t.onTool("code_doctor", true, verifyTool = true)
        t.onBuild(true, false, false)
        assertNotNull(t.blockReason("github_merge_pr"))
    }

    @Test fun staleSuccessCannotClearCurrentFailure() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        t.onBuild(false, true, false)
        t.onBuild(true, false, false, stale = true)
        assertTrue(t.buildFailed)
        assertNotNull(t.blockReason("github_merge_pr"))
    }

    @Test fun cloneGuardTracksTargetsIndependently() {
        val t = PhaseTracker()
        t.rememberClone("/workspace/repos/a")
        assertTrue(t.alreadyCloned("/workspace/repos/a"))
        assertTrue(!t.alreadyCloned("/workspace/repos/b"))
        assertTrue(!t.alreadyCloned(""))
    }

    // ── بوابات بروتوكول 2026-12: لا تعديل إلا على فرع عمل، ولا رفع قبل التحقق ──
    @Test fun editsRequireWorkBranchAfterClone() {
        val t = PhaseTracker()
        t.onTool("github_clone", true)
        assertNotNull(t.blockReason("file_edit"))
        assertNotNull(t.blockReason("file_apply_patch"))
        assertNotNull(t.blockReason("file_write"))
        t.onTool("github_create_branch", true)
        assertNull(t.blockReason("file_edit"))
        // قبل الاستنساخ لا تمنع هذه البوابة (منع «لا تعديل قبل الاستنساخ» مسؤولية أخرى)
        assertNull(PhaseTracker().blockReason("file_edit"))
    }

    @Test fun pushBlockedUntilLocalEditVerified() {
        val t = PhaseTracker()
        t.onTool("github_clone", true); t.onTool("github_create_branch", true)
        t.onTool("file_edit", true, localMutation = true)
        assertNotNull(t.blockReason("github_push_workspace"))
        t.onTool("code_doctor", true, verifyTool = true)
        assertNull(t.blockReason("github_push_workspace"))
        // تعديل جديد بعد التحقق يعيد قفل الدفع حتى فحص جديد
        t.onTool("file_write", true, localMutation = true)
        assertNotNull(t.blockReason("github_push_workspace"))
    }

    @Test fun remoteDirectWritesAndReadsNotBlockedByLocalGates() {
        val t = PhaseTracker()
        t.onTool("file_edit", true, localMutation = true)
        assertNull(t.blockReason("github_commit_files"))
        assertNull(t.blockReason("github_read_file"))
        // الدفع الوهمي (dry_run) لا يغيّر الحالة أصلاً فلا يفتح ولا يغلق البوابة
        t.onTool("github_push_workspace", true, dryRun = true)
        assertNotNull(t.blockReason("github_push_workspace"))
    }

    @Test fun onlyRealReadToolsCountAsReads() {
        val t = PhaseTracker()
        assertTrue(!t.hasReads)
        t.onTool("file_read", true)
        t.onTool("github_read_file", true)
        t.onTool("file_search", true)
        assertTrue(t.hasReads)
        // التعديل والفحص والدفع ليست قراءات
        val u = PhaseTracker()
        u.onTool("file_edit", true, localMutation = true)
        u.onTool("code_doctor", true, verifyTool = true)
        u.onTool("github_push_workspace", true)
        assertTrue(!u.hasReads)
    }

    @Test fun requiredStepEscalatesWithFinalWarningThenFallsSilent() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        val used = listOf("github_push_workspace")
        val req = "ادفع وافتح PR نحو main"
        assertNotNull(t.requiredStep(req, used))
        assertNotNull(t.requiredStep(req, used))
        assertNotNull(t.requiredStep(req, used))
        val last = t.requiredStep(req, used)!!
        assertTrue(last.contains("إنذار أخير"))
        // بعد الإنذار الأخير يسكت الموجّه (لا حلقة دوران لا نهاية)
        assertNull(t.requiredStep(req, used))
        assertNull(t.requiredStep(req, used))
    }

    @Test fun selectsBuildWorkflowInsteadOfCodeql() {
        val workflows = listOf(1L to "CodeQL Security Analysis", 2L to "Build Lion AI APK")
        assertEquals(listOf(2L to "Build Lion AI APK"), buildWorkflows(workflows))
        assertEquals(2, buildWorkflows(workflows + (3L to "Build backend")).size)
    }

    @Test fun branchGateReleasesAfterTwoBlocksInsteadOfLooping() {
        val t = PhaseTracker()
        t.onTool("github_clone", true)
        assertNotNull(t.blockReason("file_edit"))
        t.recordBlock("file_edit")
        assertNotNull(t.blockReason("file_edit"))
        t.recordBlock("file_edit")
        // بعد منعين لا تبقى البوابة تدور بالمزود
        assertNull(t.blockReason("file_edit"))
    }

    @Test fun existingBranchReleasesEditGateAtOnce() {
        val t = PhaseTracker()
        t.onTool("github_clone", true)
        t.markBranched()
        assertNull(t.blockReason("file_edit"))
    }

    @Test fun pushGateReleasesAfterTwoBlocks() {
        val t = PhaseTracker()
        t.onTool("file_edit", true, localMutation = true)
        assertNotNull(t.blockReason("github_push_workspace"))
        t.recordBlock("github_push_workspace")
        t.recordBlock("github_push_workspace")
        assertNull(t.blockReason("github_push_workspace"))
    }

    // ── سقف دورات إصلاح البناء: توقف صادق بدل دوران diagnose/fix/fail بلا نهاية ──
    @Test fun buildFixCyclesStopAfterLimitInsteadOfLooping() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        repeat(3) {
            t.onBuild(false, true, false)
            assertTrue(t.directive().contains("build_diagnose"))
            t.onTool("github_push_workspace", true)
        }
        assertEquals(3, t.buildFixCycles)
        t.onBuild(false, true, false)
        assertEquals(4, t.buildFixCycles)
        // بعد تجاوز السقف: توجيه التوقف الصادق بدل طلب دورة إصلاح جديدة
        assertTrue(t.directive().contains("توقف"))
        assertTrue(t.directive().contains("دورة إصلاح جديدة"))
    }
}
