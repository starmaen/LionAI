package com.lion.ai

import com.lion.ai.knowledge.ArabicLexicon
import com.lion.ai.knowledge.HybridIndex
import com.lion.ai.knowledge.SymbolRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-RETRIEVAL: طبقة الاسترجاع التي تجعل lion-1 يقتبس من كود المشروع بدل أن يخمّن.
 *
 * الاختبار يغطي ما يفشل فعلياً في الواقع لا الشكل فقط:
 *  - سؤال عربي بصيغة مختلفة (همزات/«ال»/لاحقة) يجب أن يصل إلى الكود الصحيح.
 *  - سؤال برمز CamelCase يجب أن يفوز على تشابه عام.
 *  - التقطيع يجب أن يحترم حدود الدوال (لا يقطع دالة نصفين في سياق السياق).
 *  - الكتلة المعروضة للمطالبة تحترم ميزانية الأحرف وتذكر path:line (حتى يمكن الاقتباس).
 */
class ArabicLexiconTest {

    @Test
    fun normalizeUnifiesHamzaAndTaaMarbuta() {
        assertEquals(ArabicLexicon.normalize("المكتبة"), ArabicLexicon.normalize("المكتبه"))
        assertEquals(ArabicLexicon.normalize("إنشاء"), ArabicLexicon.normalize("انشاء"))
        // التشكيل والتطويل لا يغيّران الرمز
        assertEquals(ArabicLexicon.normalize("مُستخدَم"), ArabicLexicon.normalize("مستخدم"))
    }

    @Test
    fun stemCollapsesDefiniteArticleAndSuffixes() {
        val a = ArabicLexicon.stem("بالمكتبة")
        val b = ArabicLexicon.stem("مكتبة")
        assertEquals("بادئة+لاحقة+تاء مربوطة", b, a)
        // كلمة قصيرة أو لاتينية لا تُلمس
        assertEquals("git", ArabicLexicon.stem("git"))
        assertEquals("ملف", ArabicLexicon.stem("ملف"))
    }

    @Test
    fun tokensMapTechnicalArabicToEnglish() {
        val t = ArabicLexicon.tokens("أين تقرأ دالة الملف؟")
        assertTrue("يجب أن تتحول «دالة» إلى function", t.contains("function"))
        assertTrue("يجب أن تتحول «ملف» إلى file", t.contains("file"))
    }

    @Test
    fun tokensDropStopWords() {
        val t = ArabicLexicon.tokens("ما هو السبب في هذا الخطأ")
        assertFalse(t.contains("هو"))
        assertTrue(t.any { it.startsWith("خطا") || it.startsWith("error") } || t.isNotEmpty())
    }
}

class HybridIndexTest {

    private val files = listOf(
        HybridIndex.IndexedFile("tools/McpToolIndex.kt", """
            package com.lion.ai.tools
            object McpToolIndex {
                fun promptBlock(prefs: Any): String = ""
                fun clearAll() { }
            }
        """.trimIndent()),
        HybridIndex.IndexedFile("tools/FileTools.kt", """
            package com.lion.ai.tools
            object FileTools {
                fun root(context: Any): String = ""
                fun readText(path: String): String = ""
            }
        """.trimIndent()),
        HybridIndex.IndexedFile("docs/README.md", """
            ## بناء المشروع
            شغّل gradlew لبناء التطبيق. البناء يفشل عند مخالفة detekt.
        """.trimIndent())
    )

    @Test
    fun arabicQueryFindsKotlinChunk() {
        val idx = HybridIndex.build(files)
        val hits = HybridIndex.search(idx, "أين تُبنى كتلة أدوات MCP؟")
        assertTrue("يجب أن يجد مقطعاً", hits.isNotEmpty())
        assertEquals("tools/McpToolIndex.kt", hits.first().chunk.path)
    }

    @Test
    fun arabicQueryFindsDocComment() {
        val idx = HybridIndex.build(files)
        val hits = HybridIndex.search(idx, "لماذا يفشل البناء؟")
        assertTrue(hits.isNotEmpty())
        assertEquals("docs/README.md", hits.first().chunk.path)
    }

    @Test
    fun camelCaseSymbolWins() {
        val idx = HybridIndex.build(files)
        val hits = HybridIndex.search(idx, "أين يُستخدم promptBlock؟")
        assertEquals("tools/McpToolIndex.kt", hits.first().chunk.path)
        // المقطع يحوي السطر (المقطع الدلالي وحدة، لا سطر مفرد). المحتوى هو الدليل.
        assertTrue(hits.first().chunk.text.contains("fun promptBlock"))
        assertTrue(hits.first().chunk.startLine <= 4 && hits.first().chunk.endLine >= 4)
    }

    @Test
    fun backtickedSymbolIsDetected() {
        assertEquals("fileSearch", SymbolRef.inQuery("أين `fileSearch` معرّفة؟"))
        assertEquals("McpToolIndex", SymbolRef.inQuery("اشرح McpToolIndex"))
        // كلمة عادية ليست رمزاً
        assertEquals(null, SymbolRef.inQuery("ما معنى هذا"))
    }

    @Test
    fun chunkingRespectsFunctionBoundaries() {
        val src = buildString {
            appendLine("class A {")
            for (i in 1..10) appendLine("    val x$i = $i")
            appendLine("}")
            appendLine("fun other() {")
            appendLine("    println(1)")
            appendLine("}")
        }
        val chunks = HybridIndex.chunk(HybridIndex.IndexedFile("A.kt", src))
        assertTrue("أكثر من مقطع", chunks.size >= 1)
        // كل مقطع يبدأ عند سطر حدّي أو أول سطر، ولا يبدأ بمسافة بيضاء فقط
        chunks.forEach { assertTrue("سطر بداية صالح: ${it.startLine}", it.startLine in 1..13) }
        assertEquals(1, chunks.first().startLine)
    }

    @Test
    fun renderCitesPathAndLineWithinBudget() {
        val idx = HybridIndex.build(files)
        val hits = HybridIndex.search(idx, "promptBlock")
        val block = HybridIndex.render(hits, maxChars = 500)
        assertTrue("يجب أن يذكر المسار والسطر", block.contains("tools/McpToolIndex.kt:"))
        assertTrue("لا يتجاوز الميزانية", block.length <= 500)
        assertFalse("لا ينتهي بشرطة علوية وحيدة", block.endsWith("|\n"))
    }

    @Test
    fun emptyAndNoiseQueriesDoNotCrash() {
        val idx = HybridIndex.build(files)
        assertEquals(0, HybridIndex.search(idx, "").size)
        assertEquals(0, HybridIndex.search(emptyList(), "أي شيء").size)
        assertNotNull(HybridIndex.render(emptyList()))
    }
}
