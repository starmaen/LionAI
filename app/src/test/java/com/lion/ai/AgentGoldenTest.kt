package com.lion.ai

import com.lion.ai.agent.TaskContract
import com.lion.ai.agent.UserIntent
import com.lion.ai.agent.WriteIntent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * المجموعة الذهبية لقرارات الوكيل: جداول ثابتة لتصنيف النية وإذن العمل وعقد الإنهاء.
 * أي تعديل على قواعد الفهم يجب أن يمرّ بهذه الجداول؛ أضف حالة جديدة كلما ظهر خطأ حقيقي في الاستخدام.
 */
class AgentGoldenTest {

    private fun item(text: String, status: String, evidence: String = ""): JSONObject =
        JSONObject().put("text", text).put("status", status).put("evidence", evidence)

    // ───────── سؤال أم أمر ─────────
    @Test fun knowledgeQuestionsStayQuestions() {
        assertEquals(UserIntent.Kind.QUESTION, UserIntent.classify("ما هي عاصمة فرنسا؟"))
        assertEquals(UserIntent.Kind.QUESTION, UserIntent.classify("اشرح لي الفرق بين الخيط والعملية"))
        assertEquals(UserIntent.Kind.QUESTION, UserIntent.classify("كيف يعمل التشفير؟"))
    }

    @Test fun capabilityQuestionWithoutTargetIsNotARequest() {
        assertEquals(UserIntent.Kind.CAPABILITY, UserIntent.classify("هل تستطيع قراءة ملفات PDF؟"))
    }

    @Test fun plainImperativeIsRequest() {
        assertEquals(UserIntent.Kind.REQUEST, UserIntent.classify("أصلح ملف المزودات"))
        assertEquals(UserIntent.Kind.REQUEST, UserIntent.classify("أنشئ مجلداً جديداً باسم test"))
    }

    @Test fun complaintFollowedByImperativeIsRequest() {
        assertEquals(UserIntent.Kind.REQUEST, UserIntent.classify("ما زال لا يعمل؟ أصلح ملف المزودات"))
        assertEquals(UserIntent.Kind.REQUEST, UserIntent.classify("هل رأيت الخطأ؟ عدل ملف الإعدادات"))
    }

    @Test fun pronounSuffixedImperativeInLaterClauseCounts() {
        assertTrue(UserIntent.laterImperative("المشكلة ما زالت موجودة، أصلحه الآن"))
        assertFalse(UserIntent.laterImperative("ما سبب المشكلة؟ وكيف تحدث عادة"))
    }

    // ───────── الإذن: الأمر الواضح يكفي ─────────
    @Test fun clearCommandNeedsNoPermissionCard() {
        assertTrue(WriteIntent.impliesWork("أصلح ملف الإعدادات"))
        assertTrue(WriteIntent.impliesWork("ما زال لا يعمل؟ أصلح ملف المزودات"))
    }

    @Test fun questionsAndApprovalsNeverGrantWrite() {
        assertFalse(WriteIntent.impliesWork("هل نجح البناء؟"))
        assertFalse(WriteIntent.impliesWork("ما هي عاصمة فرنسا؟"))
        assertFalse(WriteIntent.impliesWork("نعم"))
    }

    @Test fun explicitReadOnlyWinsOverEverything() {
        assertFalse(WriteIntent.impliesWork("لا تعدل أي ملف، فقط افحص"))
    }

    // ───────── عقد الإنهاء ─────────
    @Test fun contractAcceptsDoneItemsWithEvidence() {
        val c = TaskContract.parse(
            "تم الإصلاح",
            JSONArray().put(item("تعديل الملف", "done", "file_edit app.kt")).put(item("تشغيل الفحص", "done", "code_doctor ok"))
        )
        assertTrue(c.allDone)
        assertEquals(2, c.items.size)
    }

    @Test fun doneWithoutEvidenceIsRejected() {
        try {
            TaskContract.parse("x", JSONArray().put(item("تعديل الملف", "done", "")))
            fail("كان يجب رفض بند منجز بلا دليل")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("evidence"))
        }
    }

    @Test fun emptyItemsAreRejected() {
        try {
            TaskContract.parse("x", JSONArray())
            fail("كان يجب رفض عقد بلا بنود")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("items"))
        }
    }

    @Test fun skippedOrFailedItemsKeepTheTaskOpen() {
        val c = TaskContract.parse(
            "جزئي",
            JSONArray().put(item("أ", "done", "file_edit")).put(item("ب", "failed", "فشل البناء")).put(item("ج", "skipped", "بلا صلاحية"))
        )
        assertFalse(c.allDone)
        assertEquals(2, c.open.size)
        assertTrue(TaskContract.closing(c).contains("لم يتم"))
    }

    @Test fun contractRequiredOnlyForExecutionTasksWithTools() {
        assertTrue(TaskContract.required(answerOnly = false, readOnly = false, toolsUsed = true, mutationIntent = true, okMutations = 0))
        assertTrue(TaskContract.required(answerOnly = false, readOnly = false, toolsUsed = true, mutationIntent = false, okMutations = 2))
        assertFalse(TaskContract.required(answerOnly = true, readOnly = false, toolsUsed = true, mutationIntent = true, okMutations = 1))
        assertFalse(TaskContract.required(answerOnly = false, readOnly = true, toolsUsed = true, mutationIntent = true, okMutations = 1))
        assertFalse(TaskContract.required(answerOnly = false, readOnly = false, toolsUsed = false, mutationIntent = true, okMutations = 0))
    }
}
