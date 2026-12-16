package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات سياسة صيغ السؤال — الكائن الذي يقرر *ماذا* نرسل إلى خوادم MCP.
 * نقية بلا Android، فتُشغَّل في وحدة JVM العادية.
 */
class McpAspectPolicyTest {

    // ── كشف الصيغة ──

    @Test fun detectsFixFromStackTrace() {
        val text = "التطبيق يتعطل عند البدء\n" +
            "java.lang.IllegalStateException: lateinit property prefs not initialized\n" +
            "    at com.lion.ai.MainActivity.onCreate(MainActivity.kt:42)"
        assertTrue(McpAspect.FIX in McpAspectPolicy.detect(text))
    }

    @Test fun detectsBuildFromGradleFailure() {
        val text = "فشل البناء: gradle assembleDebug — Execution failed for task ':app:compileDebugKotlin'"
        val aspects = McpAspectPolicy.detect(text)
        assertTrue(McpAspect.BUILD in aspects)
    }

    @Test fun detectsReviewAndAnalysis() {
        val text = "راجع هذا الملف من ناحية الأمان وأخبرني عن الثغرات المحتملة"
        val aspects = McpAspectPolicy.detect(text)
        assertTrue(McpAspect.REVIEW in aspects)
    }

    @Test fun detectsDocsForLibraryQuestion() {
        val text = "كيف أستخدم retrofit مع kotlin coroutines؟ ما التوثيق الرسمي؟"
        assertTrue(McpAspect.DOCS in McpAspectPolicy.detect(text))
    }

    @Test fun emptyForPlainChitchat() {
        assertTrue(McpAspectPolicy.detect("صباح الخير").isEmpty())
    }

    // ── السؤال المركّز: جوهر التحسين ──

    @Test fun focusSendsErrorSignatureNotWholeMessage() {
        val text = "المهمة: أصلح البناء\n" +
            "```kotlin\nval x = 1\nval y = 2\n```\n" +
            "caused by: java.lang.NoSuchMethodError: 'void com.lion.ai.X.y()'\n" +
            "شكراً جزيلاً وأرجو الشرح بالتفصيل"
        val focus = McpAspectPolicy.focusQuery(text, setOf(McpAspect.FIX))
        assertTrue("يجب أن يحمل بصمة الخطأ", focus.contains("NoSuchMethodError"))
        assertFalse("يجب ألا يحمل الحشو", focus.contains("شكراً جزيلاً"))
        assertFalse("يجب ألا يحمل الكود", focus.contains("val x = 1"))
        assertTrue("يجب أن يبقى قصيراً", focus.length <= 200)
    }

    @Test fun focusKeepsPlainQueryWhenNoSignature() {
        val focus = McpAspectPolicy.focusQuery("اشرح لي كيف يعمل OkHttp cache", setOf(McpAspect.ANALYSIS))
        assertEquals("اشرح لي كيف يعمل OkHttp cache", focus)
    }

    @Test fun focusStripsFencesEvenWithoutSignature() {
        val focus = McpAspectPolicy.focusQuery("ما هذا؟\n```py\nprint(1)\n```\nشكراً", emptySet())
        assertFalse(focus.contains("print(1)"))
    }

    // ── ترتيب الخوادم حسب الصيغة ──

    @Test fun docsServerDoesNotServeFixTask() {
        // خادم توثيق مقيّد لا يُعدّ مناسباً لمهمة إصلاح خطأ — وهذا سبب إعادة الترتيب.
        // (svelte/tanstack حُذفا من الدليل؛ البديل الحي: mslearn مقيّد بالتوثيق وحده.)
        assertFalse(McpAspectPolicy.serves("mslearn", setOf(McpAspect.REVIEW)))
        assertTrue(McpAspectPolicy.serves("context7", setOf(McpAspect.FIX)))
    }

    @Test fun unknownManualServerIsAlwaysEligible() {
        // الكشف التلقائي لا يُقيَّد بمعرّفات معروفة.
        assertTrue(McpAspectPolicy.serves("my-custom-server", setOf(McpAspect.FIX)))
        assertTrue(McpAspectPolicy.serves("my-custom-server", emptySet()))
    }

    @Test fun genericSearchServersServeEverything() {
        // بعد حذف exa/tavily المدفوعين، خوادم البحث الحيّة هي jina/parallel/keenable.
        assertTrue(McpAspectPolicy.serves("jina", setOf(McpAspect.BUILD)))
        assertTrue(McpAspectPolicy.serves("parallel", setOf(McpAspect.REVIEW)))
        assertTrue(McpAspectPolicy.serves("keenable", setOf(McpAspect.SEARCH)))
    }

    @Test fun reviewServerServesReviewNotDocs() {
        assertTrue(McpAspectPolicy.serves("deepwiki", setOf(McpAspect.REVIEW)))
        assertFalse(McpAspectPolicy.serves("deepwiki", setOf(McpAspect.DOCS)))
    }

    // ── الميزانية ──

    @Test fun fixAndBuildGetExtraBudget() {
        assertEquals(4, McpAspectPolicy.budget(setOf(McpAspect.FIX), default = 3))
        assertEquals(4, McpAspectPolicy.budget(setOf(McpAspect.BUILD), default = 3))
        assertEquals(3, McpAspectPolicy.budget(setOf(McpAspect.ANALYSIS), default = 3))
        assertEquals(3, McpAspectPolicy.budget(emptySet(), default = 3))
    }

    @Test fun fixAndBuildGetExtraSearchTask() {
        assertEquals(3, McpAspectPolicy.searchTaskLimit(setOf(McpAspect.FIX), base = 2))
        assertEquals(2, McpAspectPolicy.searchTaskLimit(setOf(McpAspect.DOCS), base = 2))
    }

    // ── العرض ──

    @Test fun labelsAreArabic() {
        assertEquals("إصلاح", McpAspectPolicy.label(McpAspect.FIX))
        assertEquals("بناء", McpAspectPolicy.label(McpAspect.BUILD))
        assertEquals("مراجعة", McpAspectPolicy.label(McpAspect.REVIEW))
    }

    @Test fun aspectsOfIsNullForUnknownServer() {
        assertEquals(setOf(McpAspect.DOCS, McpAspect.FIX, McpAspect.ANALYSIS), McpAspectPolicy.aspectsOf("context7"))
        assertEquals(null, McpAspectPolicy.aspectsOf("someone-elses-server"))
    }
}
