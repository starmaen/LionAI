package com.lion.ai.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * أخبار ومراجع حسب المجال (تقنية/سياسة/علوم/ثقافة/برمجة/تاريخ…) من خلاصات [SourceCatalog].
 * خلاصة لا تعمل تُتجاوز بصمت. بلا مفاتيح. المهلة الكلية قصيرة حتى لا تُبطئ الإجابة.
 */
object NewsHub {
    private const val TOTAL_TIMEOUT_MS = 9_000L
    private const val MAX_RESULTS = 10

    /** الكلمات التي تُستخرج من السؤال لتصفية العناوين (بعد حذف الحشو). */
    internal fun keywords(query: String): List<String> =
        query.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in STOP }.distinct().take(6)

    private val STOP = setOf(
        "اخر", "أخبار", "اخبار", "خبر", "اليوم", "الان", "عن", "في", "من", "على", "ما", "هي", "هل",
        "latest", "news", "today", "about", "the", "what", "and", "for", "with"
    )

    /** يرتّب العناصر: ما يطابق كلمات السؤال أولاً ثم الأحدث (الترتيب الأصلي يحفظ الأحدث). */
    internal fun rank(items: List<WebNews.Item>, words: List<String>): List<WebNews.Item> {
        if (words.isEmpty()) return items.sortedByDescending { it.published }
        fun score(i: WebNews.Item): Int {
            val t = (i.title + " " + i.summary).lowercase(Locale.ROOT)
            return words.count { t.contains(it) }
        }
        val scored = items.map { it to score(it) }
        val matched = scored.filter { it.second > 0 }
        val base = if (matched.size >= 3) matched else scored
        return base.sortedWith(compareByDescending<Pair<WebNews.Item, Int>> { it.second }.thenByDescending { it.first.published })
            .map { it.first }
    }

    suspend fun byCategory(category: SourceCatalog.Category, query: String = "", limit: Int = MAX_RESULTS): List<WebSource> {
        val arabic = query.any { it in '\u0600'..'\u06FF' }
        val feeds = SourceCatalog.feeds(category, arabic, max = 6)
        if (feeds.isEmpty()) return emptyList()
        val items = withTimeoutOrNull(TOTAL_TIMEOUT_MS) {
            coroutineScope {
                feeds.map { (name, url) ->
                    async(Dispatchers.IO) { runCatching { WebNews.parseRss(WebNews.httpGet(url), name) }.getOrDefault(emptyList()) }
                }.awaitAll().flatten()
            }
        }.orEmpty()
        if (items.isEmpty()) return emptyList()
        val ranked = rank(items, keywords(query))
        return WebNews.toSources(ranked, System.currentTimeMillis()).take(limit.coerceIn(1, 15))
    }

    /** مجال السؤال إن وُجد، وإلا null (فيعتمد المستدعي على بحثه العام). */
    fun categoryFor(query: String, explicit: String = ""): SourceCatalog.Category? {
        val e = explicit.trim().lowercase(Locale.ROOT)
        if (e.isNotEmpty()) {
            SourceCatalog.Category.values().firstOrNull { it.name.lowercase(Locale.ROOT) == e || it.label == explicit.trim() }
                ?.let { return it }
        }
        return SourceCatalog.categoryOf(query)
    }

    suspend fun search(query: String, explicitCategory: String = "", limit: Int = MAX_RESULTS): List<WebSource> {
        val cat = categoryFor(query, explicitCategory) ?: return emptyList()
        return byCategory(cat, query, limit)
    }
}
