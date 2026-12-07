package com.lion.ai

import com.lion.ai.agent.PhaseTracker
import com.lion.ai.agent.TodoPlan
import com.lion.ai.agent.WorkPlan
import com.lion.ai.core.MergeIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkPlanTest {
    private fun keys(items: List<TodoPlan.Item>) = items.map { WorkPlan.key(it.text) }
    private fun status(items: List<TodoPlan.Item>, key: String) = items.first { WorkPlan.key(it.text) == key }.status

    @Test fun githubPlanIsOrderedAndCloneComesFirst() {
        val k = keys(WorkPlan.template("أضف ميزة جديدة في مستودع github"))
        assertEquals(
            listOf("استنساخ", "قراءة", "فرع", "تعديل", "تحقق", "دفع", "PR", "بناء", "دمج"), k
        )
    }

    @Test fun planAdaptsToRequest() {
        val failed = keys(WorkPlan.template("أصلح فشل بناء المشروع على github"))
        assertEquals("استنساخ", failed.first())
        assertTrue("تشخيص" in failed)
        assertFalse("دمج" in keys(WorkPlan.template("عدّل README في مستودع github ولا تدمج")))
        assertFalse("بناء" in keys(WorkPlan.template("عدّل README في مستودع github بدون بناء")))
        assertFalse("استنساخ" in keys(WorkPlan.template("أنشئ ملف notes.txt فيه قائمة المهام")))
    }

    @Test fun suggestionIsReadyTodoWriteCall() {
        val s = WorkPlan.suggestion("أضف ميزة في مستودع github")
        assertTrue(s.contains("todo_write"))
        assertTrue(s.contains("استنساخ:"))
        assertTrue(s.contains("\"in_progress\""))
    }

    @Test fun ticksFollowRealToolResultsAndNeverRegress() {
        val t = PhaseTracker()
        var plan = WorkPlan.template("أضف ميزة في مستودع github")
        assertNull(WorkPlan.tick(plan, t))

        t.onTool("github_clone", true)
        plan = WorkPlan.tick(plan, t)!!
        assertEquals("done", status(plan, "استنساخ"))
        assertEquals("in_progress", status(plan, "قراءة"))

        t.onTool("github_create_branch", true)
        t.onTool("file_read", true)   // قراءة فعلية: بند «قراءة» لا يُعلّم إلا بقراءة حقيقية
        plan = WorkPlan.tick(plan, t)!!
        assertEquals("done", status(plan, "فرع"))

        t.onTool("file_edit", true, localMutation = true)
        plan = WorkPlan.tick(plan, t)!!
        assertEquals("done", status(plan, "قراءة"))
        assertEquals("in_progress", status(plan, "تعديل"))

        t.onTool("gate_run", true, verifyTool = true)
        t.onTool("github_push_workspace", true)
        t.notePrOpened()
        plan = WorkPlan.tick(plan, t)!!
        assertEquals("done", status(plan, "دفع"))
        assertEquals("done", status(plan, "PR"))
        assertEquals("in_progress", status(plan, "بناء"))

        t.onBuild(passed = true, failed = false, noRun = false)
        plan = WorkPlan.tick(plan, t)!!
        assertEquals("done", status(plan, "بناء"))
        assertEquals("in_progress", status(plan, "دمج"))

        // تعديل محلي لاحق يعيد المرحلة إلى تعديل لكن العلامات المنجزة لا تتراجع.
        t.onTool("file_edit", true, localMutation = true)
        assertNull(WorkPlan.tick(plan, t))

        t.onTool("github_merge_pr", true)
        plan = WorkPlan.tick(plan, t)!!
        assertTrue(plan.all { it.status == "done" })
    }

    @Test fun readItemIsOnlyDoneByActualReads() {
        // بند «قراءة» في الخطة لا يُعلَّم منجزاً بمجرد بدء التعديل — بل بعد أداة قراءة ناجحة فعلية.
        val t = PhaseTracker()
        t.onTool("github_clone", true)
        t.onTool("github_create_branch", true)
        t.onTool("file_edit", true, localMutation = true)   // تعديل بلا قراءة واحدة
        var plan = WorkPlan.template("أضف ميزة في مستودع github")
        plan = WorkPlan.tick(plan, t)!!
        assertEquals("in_progress", status(plan, "قراءة"))   // أول بند مفتوح، لكن ليس منجزاً بلا قراءة فعلية
        t.onTool("file_search", true)
        plan = WorkPlan.tick(plan, t)!!
        assertEquals("done", status(plan, "قراءة"))
    }

    @Test fun freeformPlanIsLeftToTheProvider() {
        val t = PhaseTracker()
        t.onTool("github_clone", true)
        val own = listOf(TodoPlan.Item("افعل شيئاً ما", "in_progress"), TodoPlan.Item("ثم شيئاً آخر", "pending"))
        assertNull(WorkPlan.tick(own, t))
    }

    @Test fun autoOpenedPrKeepsDirectiveOnBuildNotOnCreatePr() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true)
        assertTrue(t.directive().contains("github_create_pr"))
        t.notePrOpened()
        assertTrue(t.directive().contains("github_wait_run"))
        assertFalse(t.directive().contains("github_create_pr"))
    }

    @Test fun greenBuildAlwaysSurfacesMergeCardUnlessForbidden() {
        val t = PhaseTracker()
        t.onTool("github_push_workspace", true); t.notePrOpened(); t.onBuild(true, false, false)
        val used = listOf("github_push_workspace")
        assertTrue(t.directive().contains("github_merge_pr"))
        assertTrue(t.requiredStep("أضف ميزة في مستودع github", used)!!.contains("github_merge_pr"))
        val u = PhaseTracker()
        u.onTool("github_push_workspace", true); u.notePrOpened(); u.onBuild(true, false, false)
        assertNull(u.requiredStep("أضف ميزة ولا تدمج", used))
    }

    @Test fun mergeForbiddenDetection() {
        assertTrue(MergeIntent.forbidden("عدّل الملف ولا تدمج"))
        assertFalse(MergeIntent.forbidden("عدّل الملف وادمج"))
        assertFalse(MergeIntent.forbidden("عدّل الملف"))
    }
}
