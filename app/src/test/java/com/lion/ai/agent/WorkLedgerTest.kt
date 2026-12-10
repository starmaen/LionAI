package com.lion.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات دفتر العمل: تمنع الحلقة المفرغة التي وصفها المستخدم —
 * إعادة استنساخ/إنشاء فرع/قراءة سبق إنجازها، والدوران على أداة فاشلة، والتنفيذ في نمط قراءة.
 */
class WorkLedgerTest {

    private fun ledger(mode: WorkLedger.Mode = WorkLedger.Mode.EXECUTE) = WorkLedger().apply {
        open("أصلح خطأ البناء في المستودع وافحص ثم ادفع", mode, WorkLedger.inferCriteria("أصلح خطأ البناء وافحص وادفع", mode), repo = "owner/repo", now = 1)
    }

    @Test
    fun cloneIsExecutedOnceAndRepeatIsRejected() {
        val l = ledger()
        assertNull(l.record("github_clone", "owner/repo", true, now = 10))
        assertTrue(l.done(WorkLedger.Op.CLONE))
        val rej = l.record("github_clone", "owner/repo", true, now = 11)
        assertNotNull("إعادة استنساخ المستودع نفسه يجب أن تُرد", rej)
        assertTrue(rej!!.contains("سبق إنجاز"))
        // المرة الوحيدة المسجّلة فقط
        assertEquals(1, l.brief().lines().count { it.contains("استنساخ") && it.contains("✅") })
    }

    @Test
    fun branchIsRememberedAndNotRecreated() {
        val l = ledger()
        assertNull(l.record("github_create_branch", "fix/build", true, now = 20))
        assertEquals("fix/build", l.goal.branch)
        assertNotNull(l.record("github_create_branch", "fix/build", true, now = 21))
    }

    @Test
    fun twoFailuresOnSameTargetStopTheLoopWithAReadableReason() {
        val l = ledger()
        assertNull(l.mustStop())
        l.record("github_push_workspace", "fix/build", false, now = 30, summary = "403")
        assertNull("محاولة فاشلة واحدة لا توقف", l.mustStop())
        l.record("github_push_workspace", "fix/build", false, now = 31, summary = "403")
        val reason = l.mustStop()
        assertNotNull("محاولتان فاشلتان بنفس المدخلات = قرار توقف", reason)
        assertTrue(reason!!.contains("توقفت"))
        assertTrue(reason.contains("fix/build"))
    }

    @Test
    fun successResetsFailureCounter() {
        val l = ledger()
        l.record("file_write", "app/a.kt", false, now = 40)
        l.record("file_write", "app/a.kt", true, now = 41)
        l.record("file_write", "app/a.kt", false, now = 42)
        assertNull("نجاح بينهما يصفّر العدّاد", l.mustStop())
    }

    @Test
    fun readOnlyModeBlocksEveryMutation() {
        val l = ledger(WorkLedger.Mode.READ_ONLY)
        assertNotNull(l.record("file_write", "app/a.kt", true, now = 50))
        assertNotNull(l.record("github_push_workspace", "b", true, now = 51))
        assertNotNull(l.record("merge_pr", "b", true, now = 52))
        // القراءة مسموحة
        assertNull(l.record("file_read", "app/a.kt", true, now = 53))
    }

    @Test
    fun nextHintFollowsTheRealStateNotAGuess() {
        val l = ledger()
        assertTrue(l.nextHint().contains("استنساخ"))
        l.record("github_clone", "owner/repo", true, now = 60)
        assertTrue(l.nextHint().contains("فرع"))
        l.record("github_create_branch", "fix/build", true, now = 61)
        l.record("file_write", "app/build.gradle.kts", true, now = 62)
        assertTrue("لا دفع قبل فحص التعديل", l.nextHint().contains("فحص"))
        assertTrue(l.nextHint().contains("app/build.gradle.kts"))
        l.record("code_doctor", "app/build.gradle.kts", true, now = 63)
        assertTrue(l.nextHint().contains("دفع"))
        l.record("github_push_workspace", "fix/build", true, now = 64)
        assertTrue(l.nextHint().contains("PR"))
    }

    @Test
    fun criteriaAreProvenByEvidenceNotByClaim() {
        val l = ledger()
        assertFalse(l.goal.allMet)
        l.prove("بناء", "CI: Build Lion AI APK ✓")
        assertTrue(l.goal.criteria.any { it.met && it.evidence.contains("CI") })
        assertTrue(l.report().contains("✅"))
    }

    @Test
    fun modeInferenceKeepsQuestionsReadOnlyAndExplicitEditsExecutable() {
        assertEquals(
            WorkLedger.Mode.READ_ONLY,
            WorkLedger.inferMode("راجع هذا الملف واقترح تحسينات", hasRepo = true, explicitExecute = false)
        )
        assertEquals(
            WorkLedger.Mode.EXECUTE,
            WorkLedger.inferMode("أصلح خطأ البناء في المشروع", hasRepo = true, explicitExecute = false)
        )
        assertEquals(
            WorkLedger.Mode.EXECUTE,
            WorkLedger.inferMode("نفّذ التعديل الآن", hasRepo = false, explicitExecute = true)
        )
        assertEquals(
            WorkLedger.Mode.MEDIA,
            WorkLedger.inferMode("شغل بث مباشر لمباراة ريال مدريد", hasRepo = false, explicitExecute = false)
        )
    }

    @Test
    fun reportIsHonestAboutWhatWasNotDone() {
        val l = ledger()
        l.record("github_clone", "owner/repo", true, now = 70)
        val report = l.report()
        assertTrue(report.contains("الهدف"))
        assertTrue(report.contains("معايير القبول"))
        assertTrue("ما لم يتحقق يظهر فارغاً لا محقَّقاً", report.contains("⬜"))
    }
}
