package com.lion.ai

import com.lion.ai.agent.ToolsStatusReply
import com.lion.ai.agent.UserIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * أسئلة القدرة عن الأدوات/MCP/GitHub (عربي وإنجليزي) تُكتشف وتُجاب حتمياً من الإعدادات،
 * لا من ذاكرة النموذج — هذا كان سبب الادعاء المتكرر «لا أملك أدوات».
 */
class ToolsStatusReplyTest {

    @Test fun arabicCapabilityQuestionsAboutToolsAreDetected() {
        assertTrue(ToolsStatusReply.asksAboutTools("هل تستطيع الوصول الى الادوات"))
        assertTrue(ToolsStatusReply.asksAboutTools("هل لديك وصول لأدوات mcp"))
        assertTrue(ToolsStatusReply.asksAboutTools("هل الادوات موجوده"))
    }

    @Test fun englishCapabilityQuestionsAboutToolsAreDetected() {
        assertEquals(UserIntent.Kind.CAPABILITY, UserIntent.classify("can you access mcp servers"))
        assertTrue(ToolsStatusReply.asksAboutTools("can you access mcp servers"))
        assertTrue(ToolsStatusReply.asksAboutTools("do you have access to github tools"))
        assertTrue(ToolsStatusReply.asksAboutTools("do you have access to tools"))
    }

    @Test fun availabilityQuestionsInQuestionFormAreDetected() {
        assertTrue(ToolsStatusReply.asksAboutTools("ما هي الادوات المتاحة لديك؟"))
        assertTrue(ToolsStatusReply.asksAboutTools("هل يمكن الوصول إلى أدوات GitHub؟"))
    }

    @Test fun unrelatedGithubQuestionsAreNotToolStatusQuestions() {
        // طلب تنفيذ حقيقي: يبقى طلباً لا جواباً حتمياً.
        assertFalse(ToolsStatusReply.asksAboutTools("كيف اضيف توكن github؟"))
        assertFalse(ToolsStatusReply.asksAboutTools("هل تستطيع رفع الملفات إلى github.com/me/repo"))
        assertFalse(ToolsStatusReply.asksAboutTools("فشل البناء بعد التعديل"))
    }
}
