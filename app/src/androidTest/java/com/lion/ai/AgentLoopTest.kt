package com.lion.ai

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import com.lion.ai.agent.AgentInterrupt
import com.lion.ai.agent.AgentSession
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.LiveStream
import com.lion.ai.agent.ToolAgent
import com.lion.ai.tools.ToolGroup

/**
 * حلقة الوكيل الحقيقية (بوابات، تنبيهات، مقاطعة) بمزود مُمثَّل يرد بنصوص مكتوبة سلفاً: بلا شبكة ولا مفتاح.
 * الأدوات حقيقية على مساحة عمل الجهاز (قراءة فقط هنا).
 */
@RunWith(AndroidJUnit4::class)
class AgentLoopTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs get() = context.getSharedPreferences("agent_loop_test", Context.MODE_PRIVATE)
    private val prompts = mutableListOf<String>()

    @After fun tearDown() {
        ToolAgent.providerOverride = null
        prefs.edit().clear().commit()
    }

    private fun script(onCall: (Int) -> Unit = {}, vararg replies: String) {
        prompts.clear()
        val queue = ArrayDeque(replies.toList())
        ToolAgent.providerOverride = { prompt, _ ->
            prompts.add(prompt)
            onCall(prompts.size)
            queue.removeFirstOrNull() ?: "انتهى النص المكتوب سلفاً دون أي أدلة جديدة تُذكر هنا."
        }
    }

    private fun runLoop(request: String, session: AgentSession = AgentSession("loop-" + System.nanoTime())) = runBlocking {
        ToolAgent.run(
            context = context, prefs = prefs, prompt = request, apiKey = "test-key", provider = "deepseek",
            model = "test-model", accountId = "", history = emptyList(), baseSystemPrompt = "",
            groups = setOf(ToolGroup.FILES), timeoutMs = 120_000L, session = session,
            chatMode = ChatMode.CODE, forceExecution = true, userRequest = request
        )
    }

    private val tree = """[[TOOL]]{"name":"file_tree","args":{}}[[/TOOL]]"""

    /** تحليل بمرجع لملف لم يُقرأ ⇒ تنبيه واحد بالضبط، ثم يُقبل الإصلاح، ويظهر في سطر التدخلات والزمن. */
    @Test fun analysisWithAnUnreadCitationGetsExactlyOneGroundingNudge() {
        script(
            replies = arrayOf(
                tree,
                "الخلاصة: السبب في Ghost.kt:3 حيث تُستدعى الدالة مرتين عند فتح المحادثة، وهذا يفسر البطء الظاهر للمستخدم هنا.",
                "الخلاصة: لم أقرأ ملفاً محدداً بعد فلا أدلة كافية لتحديد السبب بدقة؛ الخطوة التالية قراءة الملفات المرشحة للتحليل."
            )
        )
        val r = runLoop("حلل ملف ToolAgent.kt لماذا يبطؤ التطبيق عند فتح المحادثة")
        assertEquals(3, prompts.size)
        assertTrue(prompts[2].contains("مراجع لم أجد") && prompts[2].contains("Ghost.kt:3"))
        assertTrue(r.complete)
        assertTrue((r.answer + r.systemReport).contains("لا أدلة كافية") || (r.answer + r.systemReport).contains("فلا أدلة كافية"))
        assertTrue((r.answer + r.systemReport).contains("ارتكاز الأدلة 1"))
        assertTrue((r.answer + r.systemReport).contains("- الزمن:"))
    }

    /** ملاحظة المستخدم أثناء العمل لا توقفه: تُدرج في طلب الخطوة التالية، ويتابع دون «أكمل». */
    @Test fun aNoteDuringTheRunIsInjectedWithoutStopping() {
        val chat = "loop-note-" + System.nanoTime()
        script(
            onCall = { n -> if (n == 1) AgentInterrupt.inject(chat, "ملاحظة: ركّز على الأداء لا على الواجهة") },
            replies = arrayOf(
                tree,
                "الخلاصة: فحصتُ هيكل الملفات ولم أجد دليلاً كافياً على سبب محدد، والخطوة التالية قراءة الملفات المرشحة للتحليل."
            )
        )
        val r = runLoop("حلل ملف ToolAgent.kt لماذا يبطؤ التطبيق", AgentSession(chat))
        assertEquals(2, prompts.size)
        assertTrue(prompts[1].contains("ركّز على الأداء") && prompts[1].contains("لا تتوقف"))
        assertFalse(AgentInterrupt.hasInjected(chat))
        assertTrue(r.complete)
        assertTrue((r.answer + r.systemReport).contains("ملاحظات مُدرجة 1"))
    }

    /** بنود الطلب المرقّمة تُحقن معياراً، وإنهاء مبكر (عملية ناجحة واحدة لأربعة بنود) يُنبَّه عليه مرة واحدة. */
    @Test fun numberedStepsBecomeCriteriaAndAnEarlyFinishIsNudgedOnce() {
        script(
            replies = arrayOf(
                tree,
                "الخلاصة: عرضتُ الهيكل ولخّصتُ كل شيء وقارنتُ بين الملفات كما طُلب، وكل البنود منجزة حسب تقديري الشخصي هنا.",
                "الخلاصة: عرضتُ هيكل المشروع فقط، أما التلخيص والمقارنة فلم أنفّذهما بعد، وأذكر ذلك بصراحة للمستخدم الآن."
            )
        )
        val r = runLoop("ToolAgent.kt:\n1) اعرض هيكل المشروع\n2) لخّص كل ملف\n3) قارن بين الملفات\n4) اذكر الخلاصة")
        assertTrue(prompts[0].contains("معيار الإنجاز"))
        assertEquals(3, prompts.size)
        assertTrue(prompts[2].contains("4 بنود") && prompts[2].contains("عملية ناجحة"))
        assertTrue(r.complete)
        assertTrue((r.answer + r.systemReport).contains("بوابة الاكتمال 1"))
    }
}
