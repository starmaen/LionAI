package com.lion.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.AutoResume

class AutoResumeTest {
    private fun go(
        ran: Boolean = true, standalone: Boolean = false, complete: Boolean = false, asked: Boolean = false,
        tools: Boolean = true, stop: Boolean = false, reply: String = "⚠️ لم أعتبر المهمة مكتملة", done: Int = 0
    ) = AutoResume.shouldContinue(ran, standalone, complete, asked, tools, stop, reply, done)

    @Test fun continuesAfterIncompleteStopWithProgress() = assertTrue(go())

    @Test fun neverContinuesWhenCompleteOrAsking() {
        assertFalse(go(complete = true))
        assertFalse(go(asked = true))
    }

    @Test fun respectsUserStopAndStandaloneAndNoTools() {
        assertFalse(go(stop = true))
        assertFalse(go(standalone = true))
        assertFalse(go(ran = false))
        assertFalse(go(tools = false))
    }

    @Test fun stopsAfterTwelveConsecutiveResumes() {
        assertTrue(go(done = AutoResume.MAX_CONSECUTIVE - 1))
        assertFalse(go(done = AutoResume.MAX_CONSECUTIVE))
    }

    @Test fun skipsUnrecoverableReasons() {
        assertFalse(go(reply = "فشلت بسبب الشبكة. حُفظت الجلسة"))
        assertFalse(go(reply = "⛔ الكتابة معطّلة من الإعدادات"))
        assertFalse(go(reply = "وصلت المهمة إلى سقف الخطوات المحدد في الإعدادات"))
        assertFalse(go(reply = "توقفت عند نقطة آمنة. أستمع لملاحظتك الآن"))
        assertFalse(go(reply = "توقفت المهمة لأن الدورة الأخيرة استنفدت خطواتها دون نجاح أي أداة جديدة"))
    }
}
