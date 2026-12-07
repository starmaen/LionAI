package com.lion.ai

import com.lion.ai.agent.LionOne
import com.lion.ai.knowledge.KbHit
import com.lion.ai.knowledge.KbRow
import com.lion.ai.knowledge.LionResearch
import com.lion.ai.providers.LLM_SYSTEM_PROMPT
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ثوابت إصلاح تراجع lion1: لا سياق غير ذي صلة، تعليمات مضغوطة محلياً، وكشف الرد الضعيف. */
class LionOneRelevanceTest {

    @Test
    fun projectContextOnlyForProjectQuestions() {
        assertFalse(LionOne.projectIntent("ما هي عاصمة فرنسا وكم عدد سكانها؟"))
        assertFalse(LionOne.projectIntent("اشرح لي كيف تعمل الزراعة المائية"))
        assertTrue(LionOne.projectIntent("لماذا فشل بناء gradle في المشروع؟"))
        assertTrue(LionOne.projectIntent("ما هي MCP checks في Lion AI"))
    }

    @Test
    fun localSystemPromptIsCompact() {
        val full = LionOne.systemFor(LLM_SYSTEM_PROMPT, LionOne.Task.GENERAL)
        val local = LionOne.systemForLocal(LLM_SYSTEM_PROMPT, LionOne.Task.GENERAL)
        assertTrue("المحلي أقصر بوضوح", local.length < full.length / 2)
        assertTrue(local.contains("Lion-1"))
        // بروتوكول الأدوات لا يُمسّ
        assertTrue(LionOne.systemForLocal("TOOLS", LionOne.Task.GENERAL).startsWith("TOOLS"))
    }

    @Test
    fun weakRepliesAreDetected() {
        val q = "ما أسباب ارتفاع أسعار النفط عالمياً هذا العام؟"
        assertTrue(LionOne.weakReply("", q))
        assertTrue(LionOne.weakReply(q, q))
        assertTrue(LionOne.weakReply(("نعم " .repeat(30)).trim(), q))
        val offTopic = "الطقس جميل اليوم والسماء صافية والحدائق مليئة بالزهور الملونة والعصافير تغني على الأغصان طوال الصباح الباكر"
        assertTrue(LionOne.weakReply(offTopic, q))
        assertFalse(LionOne.weakReply("ترتفع أسعار النفط عالمياً بسبب خفض الإنتاج وزيادة الطلب وتوترات الإمداد في عدة مناطق.", q))
    }

    @Test
    fun marginalKnowledgeHitsAreNotInjected() {
        fun hit(kind: String, cov: Double) =
            KbHit(KbRow(1, "https://lion.local/x", "t", kind, "lion.local", 0, "text"), 1.0, cov)
        assertFalse(LionResearch.relevant(hit("web", 0.3)))
        assertTrue(LionResearch.relevant(hit("web", 0.5)))
        assertFalse(LionResearch.relevant(hit("exp", 0.5)))
        assertTrue(LionResearch.relevant(hit("ref", 0.8)))
    }
}
