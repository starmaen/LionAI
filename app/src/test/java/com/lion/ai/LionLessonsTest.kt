package com.lion.ai

import com.lion.ai.knowledge.LionLessons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** LION-EXPERIENCE: ذاكرة التجربة لا تحفظ إلا الناجح النظيف وتحترم مفتاح التعطيل. */
class LionLessonsTest {
    private class Box { val saved = mutableListOf<Triple<String, String, String>>() }

    private val longAnswer = "استخدم OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build() " +
        "وأغلق الاستجابة بعد القراءة لتفادي تسرب الاتصالات في التطبيق."

    @Test
    fun qaIsSavedOnlyWhenCleanAndEnabled() {
        val box = Box()
        val sink: (String, String, String) -> Unit = { k, t, x -> box.saved += Triple(k, t, x) }
        LionLessons.rememberQa("كيف أضبط مهلة الاتصال في OkHttp؟", longAnswer, sink, true)
        assertEquals(1, box.saved.size)
        assertEquals("exp", box.saved[0].first)
        LionLessons.rememberQa("كيف أضبط مهلة الاتصال في OkHttp؟", longAnswer, sink, false)
        LionLessons.rememberQa("كيف أضبط مهلة الاتصال في OkHttp؟", "⚠️ فشل " + longAnswer, sink, true)
        LionLessons.rememberQa("مفتاحي ghp_abcdefghijklmnop كيف أستخدمه؟", longAnswer, sink, true)
        LionLessons.rememberQa("قصير", longAnswer, sink, true)
        assertEquals(1, box.saved.size)
    }

    @Test
    fun toolFailureThenSuccessBecomesLesson() {
        val box = Box()
        val s = LionLessons.Session({ k, t, x -> box.saved += Triple(k, t, x) }, { true })
        s.onTool("github_push", false, "❌ GitHub 422: branch exists", "دفع الفرع")
        s.onTool("github_push", true, "تم الدفع", "دفع الفرع باسم جديد")
        assertEquals(1, box.saved.size)
        assertEquals("lesson", box.saved[0].first)
        assertTrue(box.saved[0].third.contains("422"))
    }

    @Test
    fun sessionSavesExperienceOnlyWhenCompleteWithoutPendingFailure() {
        val box = Box()
        val s = LionLessons.Session({ k, t, x -> box.saved += Triple(k, t, x) }, { true })
        s.onTool("fs_write", false, "❌ مسار غير صالح", "كتابة ملف")
        s.finish("أنشئ ملف README للمشروع وأضف وصفاً", longAnswer, listOf("fs_write"), true)
        assertEquals(0, box.saved.size)
        s.onTool("fs_write", true, "تمت الكتابة", "كتابة README")
        box.saved.clear()
        s.finish("أنشئ ملف README للمشروع وأضف وصفاً", longAnswer, listOf("fs_write", "fs_write"), true)
        assertEquals(1, box.saved.size)
        assertEquals("exp", box.saved[0].first)
        s.finish("أنشئ ملف README للمشروع وأضف وصفاً", longAnswer, listOf("fs_write"), false)
        assertEquals(1, box.saved.size)
    }

    @Test
    fun disabledSessionSavesNothing() {
        val box = Box()
        val s = LionLessons.Session({ k, t, x -> box.saved += Triple(k, t, x) }, { false })
        s.onTool("a", false, "❌ x", "d")
        s.onTool("a", true, "ok", "d")
        s.finish("طلب طويل بما يكفي للحفظ", longAnswer, listOf("a"), true)
        assertEquals(0, box.saved.size)
    }
}
