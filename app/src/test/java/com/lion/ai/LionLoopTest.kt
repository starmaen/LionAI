package com.lion.ai

import com.lion.ai.agent.LionLoop
import com.lion.ai.agent.LionOne
import com.lion.ai.tools.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** LION-LOOP: استخراج الكود، فحصه، تقدير الصعوبة، ومرشّح بيانات المعلّم. */
class LionLoopTest {
    private val reply = "إليك الحل:\n```python\nprint('hi')\n```\nو\n```js\nlet x = ;\n```\n"

    @Test
    fun extractsFencedBlocksWithLanguage() {
        val blocks = LionLoop.codeBlocks(reply)
        assertEquals(listOf("python", "js"), blocks.map { it.lang })
    }

    @Test
    fun verifyReportsRealFailuresAndSkipsUncheckable() {
        val check = LionLoop.verify(reply) { lang, _ ->
            when (lang) {
                "python" -> ShellResult(true, "", 0, 0)
                "js" -> ShellResult(false, "SyntaxError: Unexpected token ';'", 1, 0)
                else -> null
            }
        }
        assertTrue(check.checked)
        assertFalse(check.ok)
        assertTrue(check.report.contains("SyntaxError"))
        assertTrue(check.report.contains("js"))
    }

    @Test
    fun nothingCheckableIsNeitherPassNorFail() {
        val check = LionLoop.verify("```kotlin\nval x = 1\n```") { _, _ -> null }
        assertFalse(check.checked)
        assertTrue(check.ok)
    }

    @Test
    fun hardRequestsAreEscalatedAndSimpleOnesAreNot() {
        assertFalse(LionLoop.isHard(LionOne.Task.GENERAL, "كيف حالك؟", 2))
        val hard = "صمم لي architecture لنظام متعدد الخدمات مع تحسين الأداء و" + "تفاصيل ".repeat(120)
        assertTrue(LionLoop.isHard(LionOne.Task.REASON, hard, 3))
    }

    @Test
    fun researchOnlyForInformationalTasks() {
        assertTrue(LionLoop.needsResearch(LionOne.Task.CODE, "اكتب دالة تقرأ ملف JSON في Kotlin"))
        assertFalse(LionLoop.needsResearch(LionOne.Task.TRANSLATE, "ترجم هذه الجملة الطويلة إلى الإنجليزية من فضلك"))
        assertFalse(LionLoop.needsResearch(LionOne.Task.GENERAL, "مرحبا كيف حالك اليوم يا صديقي؟"))
    }

    @Test
    fun teacherLineKeepsCleanPairsAndRejectsSecrets() {
        val good = "الحل: استخدم دالة map على القائمة ثم collect النتائج. هذا يعمل في أغلب الحالات ويُبقي الكود مقروءاً وقصيراً."
        val line = LionLoop.teacherLine("كيف أحوّل قائمة إلى أخرى في لغة كوتلن؟", good, LionOne.Task.CODE, true, 1L)
        assertNotNull(line)
        assertTrue(line!!.contains("\"verified\":true"))
        assertNull(LionLoop.teacherLine("سؤال عن مفتاح ghp_x", good, LionOne.Task.CODE, false, 1L))
    }
}
