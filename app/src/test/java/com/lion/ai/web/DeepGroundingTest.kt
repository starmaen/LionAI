package com.lion.ai.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** القراءة الكاملة العميقة: استخراج مقتطف مرتبط بالسؤال من صفحة، وبوابة النطاقات الموثوقة. */
class DeepGroundingTest {

    private fun page(title: String, body: String): String = """
        <html><head><title>$title</title>
        <style>.nav{display:none}</style>
        <script>var tracking = "secret-script-data";</script></head>
        <body><nav>القائمة الرئيسية</nav>
        <article>$body</article>
        <noscript>فعّل الجافاسكربت</noscript>
        </body></html>
    """.trimIndent()

    @Test
    fun pageExcerptStripsScriptStyleNoscriptAndKeepsBody() {
        val html = page(
            "Gradle",
            "Gradle 8 يستخدم DSL الجديد لتعريف الاعتماديات. " + "تفاصيل التهيئة كثيرة جداً. ".repeat(60) + "نهاية الصفحة."
        )
        val excerpt = WebGrounding.pageExcerpt(html, "gradle dependencies DSL")
        assertTrue("يجب أن يقتطع من نص الصفحة", excerpt.isNotBlank())
        assertFalse("يجب حذف محتوى script", "secret-script-data" in excerpt)
        assertFalse("يجب حذف محتوى noscript", "فعّل الجافاسكربت" in excerpt)
        assertTrue(excerpt.length <= 1_500)
    }

    @Test
    fun pageExcerptReturnsEmptyForTinyPages() {
        assertEquals("", WebGrounding.pageExcerpt("<html><body>قصير</body></html>", "gradle"))
        assertEquals("", WebGrounding.pageExcerpt("", "gradle"))
    }

    @Test
    fun deepReadableAllowsOnlyTrustedDomains() {
        assertTrue(WebGrounding.isDeepReadable("https://developer.android.com/guide/components"))
        assertTrue(WebGrounding.isDeepReadable("https://docs.github.com/en/actions"))
        assertFalse("النطاقات غير الموثوقة تُقرأ بالمقتطفات فقط", WebGrounding.isDeepReadable("https://random-blog.example.com/post"))
        assertFalse("الملفات الثنائية تُستبعد", WebGrounding.isDeepReadable("https://kotlinlang.org/spec.pdf"))
        assertFalse(WebGrounding.isDeepReadable("https://nodejs.org/dist/package.zip"))
    }

    @Test
    fun searchWithoutDeepKeepsSignature() {
        // التوقيع القديم يستمر يعمل (deep افتراضياً false) فلا تنكسر الاستدعاءات الحالية.
        assertTrue(WebGrounding.shouldSearch(
            com.lion.ai.agent.TaskKind.DEV,
            "لماذا فشل البناء في gradle؟ سجل البناء يظهر خطأ compile"
        ))
    }
}
