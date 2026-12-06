package com.lion.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات توجيه الطلبات: أمر تنفيذ لحظي أم مهمة تطوير؟ ومنع خطة SDLC للأوامر البسيطة. */
class ExecRoutingTest {

    // ── أوامر التنفيذ اللحظية: بلا خطة ولا أدوات Git ─────────────────────────────

    @Test
    fun curlCommandIsExecutionRequest() {
        assertTrue(ExecRouting.isExecutionRequest("نفّذ curl -s https://api.github.com/zen"))
        assertTrue(ExecRouting.isExecutionRequest("نفذ curl على api الخدمة وأعطني النتيجة"))
    }

    @Test
    fun gitStatusCommandIsExecutionRequest() {
        assertTrue(ExecRouting.isExecutionRequest("شغّل git status وأخبرني بالنتيجة"))
        assertTrue(ExecRouting.isExecutionRequest("نفّذ ls -la في مساحة العمل"))
        assertTrue(ExecRouting.isExecutionRequest("شغل ./gradlew test وأعطني الخلاصة"))
    }

    @Test
    fun shellBlockAndDollarPromptAreExecution() {
        assertTrue(ExecRouting.isExecutionRequest("```bash\ncurl -X POST http://127.0.0.1:8080/run\n```"))
        assertTrue(ExecRouting.isExecutionRequest("$ curl -s http://127.0.0.1:5000/status"))
    }

    @Test
    fun terminalMentionIsExecution() {
        assertTrue(ExecRouting.isExecutionRequest("نفّذ هذا الأمر في الطرفية"))
        assertTrue(ExecRouting.isExecutionRequest("شغّل السكربت عبر termux"))
    }

    // ── ليست أوامر تنفيذ ─────────────────────────────────────────────────────────

    @Test
    fun questionsAndDevTasksAreNotExecution() {
        assertFalse(ExecRouting.isExecutionRequest("ما عاصمة فرنسا؟"))
        assertFalse(ExecRouting.isExecutionRequest("اشرح لي الفرق بين git merge وgit rebase"))
        assertFalse(ExecRouting.isExecutionRequest("أصلح ملف Main.kt ثم ارفع التعديلات إلى المستودع"))
        assertFalse(ExecRouting.isExecutionRequest("أضف زر تسجيل دخول إلى التطبيق"))
    }

    @Test
    fun capabilityQuestionIsNotExecution() {
        assertFalse(ExecRouting.isExecutionRequest("هل تستطيع تنفيذ أوامر الطرفية؟"))
    }

    // ── نية سير عمل Git: فقط للطلبات الصريحة ─────────────────────────────────────

    @Test
    fun explicitGitWorkflowIsDetected() {
        assertTrue(ExecRouting.wantsGitWorkflow("ارفع التعديلات إلى المستودع"))
        assertTrue(ExecRouting.wantsGitWorkflow("اعمل commit وpush على المستودع"))
        assertTrue(ExecRouting.wantsGitWorkflow("أنشئ PR ثم ادمجه"))
        assertTrue(ExecRouting.wantsGitWorkflow("استنسخ مستودع المشروع ثم أصلح الخطأ"))
    }

    @Test
    fun localMentionOfRepoWordsIsNotGitWorkflow() {
        // ذكر «المشروع/بناء» وحده لا يفتح خط أنابيب Git الكامل
        assertFalse(ExecRouting.wantsGitWorkflow("أصلح فشل البناء في المشروع"))
        assertFalse(ExecRouting.wantsGitWorkflow("عدّل ملف الإعدادات وشغّل الاختبارات"))
    }

    // ── قوالب الخطة: التنفيذ بلا خطة، والتطوير محلياً بلا بنود Git ────────────────

    @Test
    fun executionRequestHasNoPlanTemplate() {
        assertTrue(WorkPlan.template("نفّذ curl -s https://api.github.com/zen").isEmpty())
        assertTrue(WorkPlan.template("شغّل git status وأخبرني بالنتيجة").isEmpty())
    }

    @Test
    fun localDevTaskHasNoGitSteps() {
        val items = WorkPlan.template("أصلح فشل البناء في المشروع")
        assertTrue(items.isNotEmpty())
        val keys = items.map { WorkPlan.key(it.text) }
        assertFalse("استنساخ" in keys)
        assertFalse("فرع" in keys)
        assertFalse("دفع" in keys)
        assertFalse("PR" in keys)
        assertEquals(listOf("قراءة", "تعديل", "تحقق", "ختام"), keys)
    }

    @Test
    fun gitWorkflowGetsFullPipeline() {
        val items = WorkPlan.template("ارفع التعديلات إلى المستودع")
        val keys = items.map { WorkPlan.key(it.text) }
        assertTrue("استنساخ" in keys)
        assertTrue("فرع" in keys)
        assertTrue("دفع" in keys)
    }

    // ── أدوات معفاة من بوابة الخطة ───────────────────────────────────────────────

    @Test
    fun executionToolsArePlanExempt() {
        for (tool in listOf("shell_exec", "execute_command", "termux_run", "code_run", "web_api", "media_present", "image_generate")) {
            assertTrue(tool in ExecRouting.PLAN_EXEMPT_TOOLS)
        }
        // تعديلات المشروع الحقيقية تبقى خاضعة للبوابة
        assertFalse("file_write" in ExecRouting.PLAN_EXEMPT_TOOLS)
        assertFalse("github_push_workspace" in ExecRouting.PLAN_EXEMPT_TOOLS)
    }
}
