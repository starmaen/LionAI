package com.lion.ai

import com.lion.ai.knowledge.LionFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-KNOWLEDGE: وحدة معرفة المشروع التي تُحقن في تعليمات lion-1.
 *
 * سبب الاختبار: أخطاء lion-1 السابقة لم تكن في الصياغة بل في التخمين — وصف بوابة CI بأنها فحص
 * خوادم داخل التطبيق واخترع «فحص ملفات يتيمة». الحلّ ليس وعداً في التعليمات بل حقائق موجزة من
 * الكود؛ وهذا الملف يثبّتها: حجم محدود، محلية فقط، بلا أسماء مزودين، وبلا ادّعاءات غير موجودة.
 */
class LionFactsTest {

    @Test
    fun blockIsBoundedAndNonEmpty() {
        val b = LionFacts.promptBlock(true)
        assertTrue("الكتلة يجب أن تحمل حقائق فعلية", b.contains("MCP checks"))
        assertTrue("يجب ألا تتجاوز الميزانية المعلنة", b.length < LionFacts.budget() + 300)
    }

    @Test
    fun blockIsLocalOnly() {
        assertEquals("لا حقن لحقائق داخلية في مسار سحابي", "", LionFacts.promptBlock(false))
    }

    @Test
    fun noExternalModelNamesLeak() {
        val b = LionFacts.promptBlock(true).lowercase()
        listOf("gpt", "openai", "claude", "gemini", "llama", "anthropic").forEach {
            assertFalse("تسريب اسم مزود: $it", b.contains(it))
        }
    }

    @Test
    fun correctsTheHallucinatedClaims() {
        val b = LionFacts.promptBlock(true)
        // الادّعاء الخاطئ: البوابة تفحص خوادم MCP.
        assertTrue("يجب أن تنصّ أن mcp-checks بوابة CI لا فحص خوادم", b.contains("ليست فحصاً لخوادم MCP"))
        // الادّعاء الخاطئ: autoStart يبني APK أو يفحص الجودة.
        assertTrue(b.contains("لا يبني APK"))
        // لو تبيّن لاحقاً أن autoStart يُفعّل الخوادم تلقائياً فهذا هو الوصف الصحيح، فليبقَ مصرّحاً.
        assertTrue(b.contains("autostart"))
    }

    @Test
    fun truncationKeepsWholeLines() {
        val lines = LionFacts.lines()
        assertTrue("سطر واحد على الأقل", lines.isNotEmpty())
        assertTrue("لا سطر يتجاوز الميزانية", lines.sumOf { it.length + 1 } <= LionFacts.budget() + 2)
        // آخر عنصر قد يكون علامة اختصار، وإلا فلا سطر مقطوع في منتصفه.
        lines.dropLast(1).forEach { assertFalse(it.length > LionFacts.budget()) }
    }
}
