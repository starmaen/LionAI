package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.lion.ai.agent.TaskContinuity
import com.lion.ai.ui.TextEdit

class TextEditTest {
    private val src = "function visible(n) {\n  if (!n) return false;\n  return true;\n}\nfunction other() {\n  return 1;\n}\n"

    @Test fun exactUniqueReplace() {
        val r = TextEdit.replace(src, "  if (!n) return false;", "  if (!n || n.hidden) return false;")
        assertEquals(1, r.count)
        assertTrue(r.text.contains("n.hidden"))
    }

    @Test fun whitespaceInsensitiveMatchKeepsIndent() {
        val r = TextEdit.replace(src, "if (!n) return false;\nreturn true;", "if (!n) return false;\nreturn !n.hidden;")
        assertTrue(r.text.contains("  return !n.hidden;"))
        assertTrue(r.text.contains("  if (!n) return false;"))
    }

    @Test fun ambiguousReplaceNeedsReplaceAll() {
        try { TextEdit.replace("a\nb\na\n", "a", "c"); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("يتكرر")) }
        assertEquals(2, TextEdit.replace("a\nb\na\n", "a", "c", all = true).count)
    }

    @Test fun missingTextExplainsNearestLine() {
        try { TextEdit.replace(src, "function visible(x) {", "z"); fail() } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("function visible"))
        }
    }

    @Test fun failedLocalMutationIsNotUncertain() {
        val m = TaskContinuity()
        m.beginMutation("k"); m.recordMutation("k", "فشل hunk", ok = false, definite = true)
        assertTrue(!m.hasUncertainMutation())
        m.beginMutation("n"); m.recordMutation("n", "timeout", ok = false)
        assertTrue(m.hasUncertainMutation())
    }

    @Test fun tier3WhitespaceFallbackDoesNotDoubleBaseIndentation() {
        // المسافات داخل التعبير مختلفة (فيقفز الفاحص إلى المستوى 3 الخالي من المسافات)؛
        // يجب الحفاظ على إزاحة الملف الأصلية دون مضاعفتها في السطر الأول أو إضاعتها في السطر الثاني.
        val code = "class Demo {\n    val sum = a + b\n    return sum\n}\n"
        val r = TextEdit.replace(
            code,
            "    val sum=a+b\n    return sum",
            "    val sum = a + b + 1\n    if (sum > 0) {\n        return sum\n    }"
        )
        assertEquals(1, r.count)
        val expected = "class Demo {\n    val sum = a + b + 1\n    if (sum > 0) {\n        return sum\n    }\n}\n"
        assertEquals(expected, r.text)
    }

    @Test fun tinyOldWithManyMatchesIsRejectedEvenWithReplaceAll() {
        val text = (1..20).joinToString("\n") { "f($it)" }
        try { TextEdit.replace(text, ")", "}", all = true); fail() } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("قصير جداً"))
            assertTrue(e.message!!.contains("1: f(1)"))
        }
    }

    @Test fun ambiguousErrorListsLineNumbers() {
        val text = "a\nb\na\nb\n"
        try { TextEdit.replace(text, "a", "c"); fail() } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("1: a"))
            assertTrue(e.message!!.contains("3: a"))
        }
    }
}
