package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.AgentSession
import com.lion.ai.agent.AgentSessions
import com.lion.ai.agent.StopKind
import com.lion.ai.agent.ToolAgent

class AgentSessionTest {

    @Test
    fun recordsToolsAndFilesForResume() {
        val session = AgentSession("chat_test")
        session.start("أصلح ملف Main.kt وارفع التعديل", "Claude")
        session.recordTool("file_read", true, "قرأت الملف", "src/Main.kt")
        session.recordTool("file_write", true, "كتبت الملف", "src/Main.kt")

        assertTrue(session.hasWork())
        assertTrue(session.touchedFiles().contains("src/Main.kt"))
        val context = session.contextBlock()
        assertTrue(context.contains("file_write"))
        assertTrue(context.contains("src/Main.kt"))
        assertTrue(context.contains("Claude"))
    }

    @Test
    fun pendingQuestionIsAnsweredAndKept() {
        val session = AgentSession("chat_q")
        session.start("أضف شاشة إعدادات", "Gemini")
        session.recordTool("file_tree", true, "شجرة الملفات")
        session.askQuestion("هل أنشئ الشاشة في ملف جديد أم أعدّل الموجود؟")
        assertTrue(session.contextBlock().contains("سؤال معلّق"))

        session.start("أنشئها في ملف جديد", "DeepSeek")
        assertNull(session.pendingQuestion)
        val context = session.contextBlock()
        assertTrue(context.contains("إجابة المستخدم"))
        assertTrue(context.contains("DeepSeek"))
    }

    @Test
    fun incompleteSessionSurvivesANewWording() {
        val session = AgentSession("chat_new")
        session.start("اصلح مشكلة البناء", "Claude")
        session.recordTool("github_wait_run", false, "فشل البناء")

        session.start("استخدم الفرع dev ثم أعد المحاولة", "DeepSeek")
        assertTrue(session.hasWork())
        assertTrue(session.contextBlock().contains("المهمة الأصلية"))
        assertTrue(session.contextBlock().contains("DeepSeek"))
    }

    @Test
    fun unfinishedWorkResumesWithoutMagicWord() {
        val session = AgentSession("chat_follow")
        session.beginTurn("أصلح البناء")
        session.recordTool("file_tree", true, "شجرة")
        session.beginTurn("استخدم الفرع dev ثم أعد المحاولة")
        assertTrue(session.continuity.resume)
        assertTrue(session.hasWork())
    }

    @Test
    fun explicitNewTaskDoesNotResumeReceipts() {
        val session = AgentSession("chat_newtask")
        session.beginTurn("أصلح البناء")
        session.recordTool("file_tree", true, "شجرة")
        session.beginTurn("مهمة جديدة")
        assertFalse(session.continuity.resume)
    }

    @Test
    fun readAliasesDoNotBecomeModifiedProjectFiles() {
        val session = AgentSession("chat_reads")
        session.recordTool("read_file", true, "contents", "src/Main.kt")
        session.recordTool("list_dir", true, "files", "src")
        session.recordTool("write_file", true, "written", "src/Main.kt")
        assertEquals(listOf("src/Main.kt"), session.touchedFiles())
    }

    @Test
    fun permissionStateIsInjectedIntoResumeContext() {
        val session = AgentSession("chat_permission")
        session.beginTurn("أنشئ ملف notes.txt")
        session.recordTool("file_tree", true, "شجرة")
        assertTrue(session.continuity.writeGranted)
        assertTrue(session.contextBlock().contains("إذن الكتابة: ممنوح"))
        assertTrue(session.contextBlock().contains("لا تطلب الإذن مجدداً"))
    }

    @Test
    fun answeringAPermissionQuestionGrantsWriteForTheSameTask() {
        val session = AgentSession("chat_approval")
        session.beginTurn("هل يمكنك إنشاء مجلد youtube-translator؟")
        session.recordTool("file_list", true, "ملفات")
        assertFalse(session.continuity.writeGranted)
        session.beginTurn("✅ موافق، تابع")
        assertTrue(session.continuity.writeGranted)
    }

    @Test
    fun grantedPermissionAskIsRecognizedForLoopGuard() {
        assertTrue(ToolAgent.isPermissionAsk("أحتاج صلاحية الكتابة لأكمل إنشاء الملف"))
        assertTrue(ToolAgent.isPermissionAsk("I need permission to write the file"))
        assertFalse(ToolAgent.isPermissionAsk("هل تأذن بحذف الملف؟"))
        assertFalse(ToolAgent.isPermissionAsk("أي خيار تفضل؟"))
    }

    @Test
    fun clearRemovesSession() {
        val session = AgentSessions.of("chat_clear")
        session.start("افحص المشروع", "Groq")
        session.recordTool("file_tree", true, "ملفات")
        assertTrue(AgentSessions.hasProgress("chat_clear"))
        AgentSessions.clear("chat_clear")
        assertFalse(AgentSessions.hasProgress("chat_clear"))
        assertNull(AgentSessions.peek("chat_clear"))
    }

    @Test
    fun evictionPastCapIsRecordedAndWindowStaysBounded() {
        // LION-AGENT-FIX-3: تجاوز سقف نافذة الخطوات كان يحذف الأقدم بصمت؛
        // الآن يُسجَّل ما حُذف ويظهر في سياق الاستئناف، والنافذة تبقى محدودة.
        val session = AgentSession("chat_evict")
        session.start("مهمة طويلة بسياق ضخم", "Claude")
        repeat(75) { index ->
            session.recordTool("file_read", true, "نتيجة رقم $index مع محتوى يُلخّص", "src/File$index.kt")
        }
        // النافذة محدودة دائماً بالسقف
        assertTrue(session.stepCount() <= 60)
        // ما حُذف مُسجّل: العدد وملخصات قصيرة لآخر المحذوف
        assertEquals(75 - 60, session.evictedCount) // start بمزود واحد لا يضيف خطوة (الخطوة تُضاف فقط عند handoff)
        val evicted = session.evictedSummary()
        assertTrue(evicted.isNotBlank())
        assertTrue(evicted.contains("file_read"))
        // الوكيل يرى الإفصاح داخل كتلة السياق
        val context = session.contextBlock()
        assertTrue(context.contains("حُذف "))
        assertTrue(context.contains("لا تفترض نتائج لم تعد في السجل"))
        // التصدير/الاستيراد يحفظان الإفصاح للاستئناف بعد إعادة إنشاء الوكيل
        val exported = session.toJson()
        assertEquals(75 - 60, exported.optInt("evicted_count", -1))
        val restored = AgentSession.fromJson(exported)
        assertEquals(session.evictedCount, restored.evictedCount)
        assertTrue(restored.evictedSummary().isNotBlank())
    }

    @Test
    fun stopKindIsRecordedAndSurvivesCheckpointRoundTrip() {
        // LION-AGENT-FIX-1: سبب التوقف تصنيف صريح على الجلسة، يُحفظ ويُستعاد مع checkpoint.
        val session = AgentSession("chat_stopkind")
        assertNull(session.stopKind)
        session.markStopped(StopKind.FAILURE_STALL)
        assertEquals(StopKind.FAILURE_STALL, session.stopKind)
        val restored = AgentSession.fromJson(session.toJson())
        assertEquals(StopKind.FAILURE_STALL, restored.stopKind)
        // إعادة تعيين الجلسة تمسح التصنيف
        session.reset()
        assertNull(session.stopKind)
    }
}
