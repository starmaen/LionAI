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

    @Test fun selectsBuildWorkflowInsteadOfCodeql() {
        val workflows = listOf(1L to "CodeQL Security Analysis", 2L to "Build Lion AI APK")
        assertEquals(listOf(2L to "Build Lion AI APK"), buildWorkflows(workflows))
        assertEquals(2, buildWorkflows(workflows + (3L to "Build backend")).size)
    }

}
