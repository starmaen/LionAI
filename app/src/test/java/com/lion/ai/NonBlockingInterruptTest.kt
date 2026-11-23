package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.AgentInterrupt

class NonBlockingInterruptTest {
    private val chat = "chat-nb-1"

    /** ملاحظة عادية لا تُعدّ إيقافاً: يستمر العمل ولا تُطلب كلمة «أكمل». */
    @Test fun ordinaryNotesAreNotStopCommands() {
        listOf(
            "لماذا اخترت هذا الملف؟",
            "ملاحظة: اجعل الاسم lion_t3",
            "غيّر الاتجاه واستخدم ts بدل js",
            "هل الملف الثاني موجود؟",
            "what is the exit code?"
        ).forEach { assertFalse(it, AgentInterrupt.isHardStop(it)) }
    }

    /** أوامر الإيقاف والرفض تبقى إيقافاً فورياً كما كانت. */
    @Test fun explicitStopStillStopsImmediately() {
        listOf("توقف", "stop", "لا تعدل", "قف الآن", "لا تكمل").forEach {
            assertTrue(it, AgentInterrupt.isHardStop(it))
        }
    }

    @Test fun injectedNoteIsKeptUntilTakenOnce() {
        AgentInterrupt.clear(chat)
        assertFalse(AgentInterrupt.hasInjected(chat))
        AgentInterrupt.inject(chat, "غيّر الاسم")
        assertTrue(AgentInterrupt.hasInjected(chat))
        assertFalse(AgentInterrupt.isPending(chat)) // لا يُنشئ طلب توقف
        assertEquals("غيّر الاسم", AgentInterrupt.takeInjected(chat))
        assertNull(AgentInterrupt.takeInjected(chat))
    }

    @Test fun consecutiveNotesAreMergedInOrder() {
        AgentInterrupt.clear(chat)
        AgentInterrupt.inject(chat, "الأولى")
        AgentInterrupt.inject(chat, "الثانية")
        assertEquals("الأولى\nالثانية", AgentInterrupt.takeInjected(chat))
    }

    @Test fun clearDropsPendingNotes() {
        AgentInterrupt.inject(chat, "ملاحظة")
        AgentInterrupt.clear(chat)
        assertNull(AgentInterrupt.takeInjected(chat))
    }

    @Test fun blankChatOrNoteIsIgnored() {
        AgentInterrupt.inject("", "x")
        AgentInterrupt.inject(chat, "   ")
        assertFalse(AgentInterrupt.hasInjected(""))
        assertFalse(AgentInterrupt.hasInjected(chat))
    }

    @Test fun envelopeTellsProviderToContinueWithoutWaiting() {
        val q = AgentInterrupt.envelope("لماذا هذا الملف؟")
        assertTrue(q.contains("لماذا هذا الملف؟"))
        assertTrue(q.contains("سؤال جانبي"))
        assertTrue(q.contains("لا تتوقف") && q.contains("أكمل"))
        val n = AgentInterrupt.envelope("استخدم ts بدل js")
        assertTrue(n.contains("ملاحظة أو تصحيح"))
        assertTrue(n.contains("تابع"))
    }

    @Test fun questionDetection() {
        assertTrue(AgentInterrupt.looksLikeQuestion("هل انتهيت؟"))
        assertTrue(AgentInterrupt.looksLikeQuestion("كيف تعمل هذه الدالة"))
        assertTrue(AgentInterrupt.looksLikeQuestion("is it done"))
        assertFalse(AgentInterrupt.looksLikeQuestion("اجعل الاسم lion_t3"))
    }
}
