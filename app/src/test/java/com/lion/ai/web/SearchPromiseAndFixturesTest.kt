package com.lion.ai.web

import com.lion.ai.core.AnswerGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/**
 * LION-SEARCH-PROMISE + LION-FIXTURES:
 * - مزود رد «سأبحث عن جدول…» بلا بحث ولا جواب: يُكتشف ويُعاد سؤاله/يُعرض بديل من المصادر.
 * - سؤال جدول المباريات يُغذّى بجدول حقيقي (بطولة + تاريخ + فرق ومواعيد) من LiveScore.
 */
class SearchPromiseAndFixturesTest {

    // ===== كشف وعد البحث بلا جواب =====

    @Test fun promiseToSearchWithoutAnswerIsDetected() {
        val promises = listOf(
            "سأبحث عن جدول مباريات دوري أبطال أوروبا اليوم.",
            "سوف أبحث عن مواعيد المباريات الآن",
            "دعني أبحث لك عن ذلك.",
            "حسناً، سأبحث عن آخر الأسعار",
            "I'll search the web for today's fixtures.",
            "Let me look that up for you."
        )
        for (p in promises) assertTrue("promise: $p", AnswerGuard.looksLikeSearchPromise(p))
    }

    @Test fun realAnswersAreNotSearchPromises() {
        val answers = listOf(
            "لا توجد مباريات في دوري أبطال أوروبا اليوم [1].",
            "أرسنال 2–4 ريال مدريد — انتهت [1]، وليفربول 1–2 بورتو [1].",
            "سأبحث عن جدول المباريات: إليك الجدول الكامل: الأهلي ضد الزمالك 20:00، ثم الهلال ضد النصر 21:00.",
            "أنا مساعد ذكي أستطيع البحث والإجابة عن أسئلتك."
        )
        for (a in answers) assertFalse("answer: $a", AnswerGuard.looksLikeSearchPromise(a))
    }

    // ===== تنظيف الاستعلام =====

    @Test fun questionPrefixAndFillerAreStrippedForSearch() {
        val q = "ماهو جدول مباريات اليوم دوري ابطال اوروبا بكرة القدم"
        assertEquals("جدول مباريات اليوم دوري ابطال اوروبا بكرة القدم", WebGrounding.buildQuery(q))
        val terms = WebNews.specificTerms("ماهو جدول مباريات اليوم دوري أبطال أوروبا بكرة القدم")
        assertFalse(terms.contains("ماهو"))
        assertFalse(terms.contains("جدول"))
        assertFalse(terms.contains("اليوم"))
        assertTrue(terms.contains("أوروبا"))
    }

    // ===== جدول المباريات =====

    private val sampleJson = """
        {"Stages":[
          {"Snm":"League Stage","Cnm":"Champions League","Events":[
            {"T1":[{"Nm":"Arsenal"}],"T2":[{"Nm":"Real Madrid"}],"Esd":"20261209200000","Eps":"FT","Tr1":"2","Tr2":"4"},
            {"T1":[{"Nm":"Liverpool"}],"T2":[{"Nm":"FC Porto"}],"Esd":"20261209200000","Eps":"FT","Tr1":"1","Tr2":"2"}
          ]},
          {"Snm":"Champions League Path","Cnm":"UEFA Youth League","Events":[
            {"T1":[{"Nm":"Arsenal U19"}],"T2":[{"Nm":"Real Madrid U19"}],"Esd":"20261209130000","Eps":"FT","Tr1":"1","Tr2":"1"}
          ]},
          {"Snm":"Premier League","Cnm":"England","Events":[
            {"T1":[{"Nm":"Derby County"}],"T2":[{"Nm":"Bristol City"}],"Esd":"20261209194500","Eps":"NS"}
          ]}
        ]}
    """.trimIndent()

    @Test fun fixturesQueryAndCompetitionAreDetected() {
        val q = "ماهو جدول مباريات اليوم دوري ابطال اوروبا بكرة القدم"
        assertTrue(MatchSchedule.isFixturesQuery(q))
        assertEquals("champions", MatchSchedule.competition(q)?.key)
        assertFalse(MatchSchedule.isFixturesQuery("من هو مخرج فيلم العائدون؟"))
        // «بكرة القدم» تعني كرة القدم لا الغد: يبقى اليوم (offset = 0).
        assertEquals(0, MatchSchedule.dayOffset("جدول مباريات اليوم دوري ابطال اوروبا بكرة القدم"))
        assertEquals(1, MatchSchedule.dayOffset("مباريات دوري ابطال اوروبا بكرة"))
        assertEquals(-1, MatchSchedule.dayOffset("نتائج مباريات الامس"))
    }

    @Test fun liveScoreJsonIsParsedIntoTodaysCompetitionOnly() {
        val comp = MatchSchedule.competition("مباريات دوري أبطال أوروبا اليوم")
        val utc = TimeZone.getTimeZone("UTC")
        val fixtures = MatchSchedule.parse(sampleJson, comp, utc)
        assertEquals(2, fixtures.size)
        assertEquals("Arsenal", fixtures[0].home)
        assertEquals("Real Madrid", fixtures[0].away)
        assertEquals("20:00", fixtures[0].time)
        assertTrue(fixtures[0].finished)
        assertEquals("2–4", fixtures[0].score)
        // مباريات الدوري الإنجليزي لا تدخل جدول أبطال أوروبا، ولا ناشئي الشباب.
        assertTrue(fixtures.none { it.home.contains("U19") || it.home.contains("Derby") })
    }

    @Test fun renderStatesClearlyWhenThereAreNoMatches() {
        val comp = MatchSchedule.competition("مباريات دوري أبطال أوروبا اليوم")
        val empty = MatchSchedule.render(comp, "اليوم (2026-12-23)", emptyList())
        assertTrue(empty.contains("لا توجد مباريات"))
        assertTrue(empty.contains("دوري أبطال أوروبا"))
        val built = MatchSchedule.render(
            comp, "اليوم (2026-12-09)",
            listOf(MatchSchedule.Fixture("Arsenal", "Real Madrid", "20:00", "", false))
        )
        assertTrue(built.contains("Arsenal ضد Real Madrid — 20:00"))
        assertEquals("20261223", MatchSchedule.dateStamp(0, 1798065600000L, TimeZone.getTimeZone("UTC")))
    }
}
