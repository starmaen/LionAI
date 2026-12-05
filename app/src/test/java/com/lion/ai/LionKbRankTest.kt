package com.lion.ai

import com.lion.ai.knowledge.KbHit
import com.lion.ai.knowledge.KbRank
import com.lion.ai.knowledge.KbRow
import com.lion.ai.knowledge.LionResearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LION-KB: ترتيب قاعدة المعرفة والتقطيع والعرض (نقي، بلا SQLite). */
class LionKbRankTest {
    private val now = 1_800_000_000_000L

    private fun row(id: Long, host: String, title: String, text: String, at: Long = now) =
        KbRow(id, "https://$host/$id", title, "docs", host, at, text)

    @Test
    fun officialDocsOutrankRandomSiteForSameText() {
        val text = "Kotlin coroutines launch builder starts a new coroutine without blocking the current thread"
        val hits = KbRank.rank(
            "kotlin coroutines launch builder",
            listOf(row(1, "random-blog.example", "notes", text), row(2, "kotlinlang.org", "notes", text)),
            2, now
        )
        assertEquals(2L, hits.first().row.id)
    }

    @Test
    fun arabicDefiniteArticleStillMatches() {
        val hits = KbRank.rank(
            "كيف أتعلم البرمجة بلغة بايثون",
            listOf(row(1, "example.org", "دليل", "تعلم برمجة بايثون خطوة بخطوة للمبتدئين مع أمثلة عملية")),
            3, now
        )
        assertTrue(hits.isNotEmpty())
        assertTrue(hits.first().coverage >= 0.5)
    }

    @Test
    fun unrelatedRowsAreDropped() {
        val hits = KbRank.rank(
            "gradle build cache configuration",
            listOf(row(1, "example.org", "طبخ", "وصفة الكبسة تحتاج أرز ولحم وبهارات كثيرة جداً")),
            3, now
        )
        assertTrue(hits.isEmpty())
    }

    @Test
    fun chunkSplitsLongTextAndSkipsTinyLines() {
        val long = (1..80).joinToString(" ") { "word$it" }
        val parts = KbRank.chunk("قصير\n$long\n$long", 300)
        assertTrue(parts.size >= 3)
        assertTrue(parts.all { it.length in 60..320 })
    }

    @Test
    fun confidenceNeedsCoverage() {
        val r = row(1, "kotlinlang.org", "t", "x")
        assertTrue(KbRank.confident(listOf(KbHit(r, 1.0, 0.8))))
        assertFalse(KbRank.confident(listOf(KbHit(r, 1.0, 0.3))))
        assertFalse(KbRank.confident(emptyList()))
    }

    @Test
    fun renderNumbersSourcesAndRespectsBudget() {
        val hits = (1..4).map { KbHit(row(it.toLong(), "kotlinlang.org", "عنوان $it", "نص ".repeat(300)), 1.0, 1.0) }
        val out = LionResearch.render(hits, 900)
        assertTrue(out.contains("[1]"))
        assertTrue(out.length <= 1_000)
        assertEquals("", LionResearch.render(emptyList()))
    }
}
