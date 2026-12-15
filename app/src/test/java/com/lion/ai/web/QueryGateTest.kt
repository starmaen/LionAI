package com.lion.ai.web

import com.lion.ai.agent.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * شكوى المستخدم: الوضع العام والميديا «كمن يبحث في فراغ»؛ إجابات تائهة وربط غير منطقي ومصادر
 * لا علاقة لها بالسؤال. هذه الاختبارات تثبّت الجذور: مطابقة داخل الكلمات، وغياب فلتر الصلة.
 */
class QueryGateTest {
    private fun src(title: String, snippet: String, url: String = "https://example.com/a", origin: String? = null) =
        WebSource(title, url, snippet, origin = origin)

    @Test fun assistantComplaintIsMetaNotSearch() {
        assertTrue(QueryGate.isMeta("لماذا تاخرت بالاجابه"))
        assertTrue(QueryGate.isMeta("لماذا تأخرت في الإجابة؟"))
        assertFalse(WebGrounding.shouldSearch(TaskKind.GENERAL, "لماذا تاخرت بالاجابه"))
        assertFalse(WebGrounding.shouldSearch(TaskKind.FACTUAL, "لماذا تاخرت بالاجابه"))
        // سؤال معرفة حقيقي عن التأخر لا يُحجب.
        assertFalse(QueryGate.isMeta("ما سبب تأخر الطائرة اليوم"))
        assertFalse(QueryGate.isMeta("ابحث عن سبب تأخر الشحنة"))
    }

    @Test fun greetingsAreMetaButGreetingPlusQuestionIsNot() {
        assertTrue(QueryGate.isMeta("مرحبا"))
        assertTrue(QueryGate.isMeta("شكرا لك"))
        assertTrue(QueryGate.isMeta("من انت؟"))
        assertFalse(QueryGate.isMeta("من انتخب الرئيس؟"))
        assertFalse(QueryGate.isMeta("مرحبا ما سعر الذهب اليوم؟"))
    }

    @Test fun wordsInsideOtherWordsDoNotTriggerLiveInfoOrNews() {
        listOf(
            "اخبرني عن الذكاء الاصطناعي",
            "ما فائدة الخبرة في البرمجة؟",
            "كم رقمه في القائمة؟",
            "اعد المحاولة مرة أخرى",
            "الانترنت بطيء عندي"
        ).forEach {
            assertFalse("LiveInfo: $it", LiveInfo.matches(it))
            assertFalse("WebNews: $it", WebNews.isNewsQuery(it))
            assertFalse("shouldSearch: $it", WebGrounding.shouldSearch(TaskKind.GENERAL, it))
        }
    }

    @Test fun realLiveQuestionsStillDetected() {
        listOf("آخر أخبار الدوري", "سعر الدولار اليوم", "بالأمس كيف انتهت مباراة ريال مدريد؟").forEach {
            assertTrue(it, LiveInfo.matches(it))
        }
        assertTrue(WebNews.isNewsQuery("ما هي الأخبار؟"))
        assertTrue(WebGrounding.explicitlyRequested("ابحث عن أحدث إصدار"))
    }

    @Test fun irrelevantResultsAreDropped() {
        val good = src("مواعيد مباريات دوري ابطال اوروبا", "جدول المباريات القادمة")
        val junk = src("BBC Television Shakespeare", "The BBC Television Shakespeare is a series")
        assertEquals(listOf(good), QueryGate.filterRelevant("مواعيد مباريات ابطال اوروبا", listOf(junk, good)))
    }

    @Test fun mcpAndNewsOriginsAreExempt() {
        val mcp = src("Context7", "retrofit docs", origin = "mcp")
        val news = src("خبر عاجل", "منذ ساعة", origin = "news")
        assertEquals(2, QueryGate.filterRelevant("سؤال بلا صلة ابدا", listOf(mcp, news)).size)
    }

    @Test fun socialProfilesAreDroppedUnlessAsked() {
        val li = src("Joe Kimray - Owner - Hardware", "hardware store", "https://www.linkedin.com/in/joe-kimray")
        assertTrue(QueryGate.filterRelevant("hardware store owner", listOf(li)).isEmpty())
        assertEquals(1, QueryGate.filterRelevant("linkedin hardware store owner", listOf(li)).size)
    }

    @Test fun englishTechTermsInArabicQuestionKeepEnglishResults() {
        val s = src("Kotlin coroutines guide", "Learn coroutines in Kotlin")
        assertEquals(1, QueryGate.filterRelevant("لماذا يظهر exception في kotlin coroutines", listOf(s)).size)
    }

    @Test fun contextBlockTellsProviderToIgnoreUnrelatedSnippets() {
        val block = WebGrounding.contextBlock(listOf(src("عنوان", "نص")))
        assertTrue(block.contains("تجاهلها"))
    }
}
