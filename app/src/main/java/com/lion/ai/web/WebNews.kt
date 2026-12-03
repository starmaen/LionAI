package com.lion.ai.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * أخبار حيّة مجانية بلا مفاتيح عبر RSS: Google News (سياسة/تقنية/رياضة/عالم + بحث حر)
 * وBBC وAl Jazeera. تُرجع WebSource بأصل "news" لتُحقن في سياق أي مزود كما تفعل WebGrounding.
 */
object WebNews {
    enum class Topic { WORLD, POLITICS, TECH, SPORTS, BUSINESS, GENERAL }

    private const val UA = "Mozilla/5.0 (Linux; Android 14) LionAI/1.7"
    private const val MAX_ITEMS = 8
    private const val MAX_SNIPPET = 300
    private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

    const val DIRECTIVE =
        "=== أخبار حيّة ===\n" +
            "المقتطفات الآتية أخبار حديثة جُلبت الآن من خلاصات RSS (Google News وBBC وAl Jazeera). " +
            "لخّص أهمها حسب الموضوع مع ذكر المصدر والوقت وأرقام [n]، وأرفق روابط الصور إن وُجدت. " +
            "لا تقل إنك لا تملك وصولاً للويب أو للأخبار، فالبيانات أمامك."

    private val NEWS_INTENT = Regex(
        "(اخبار|خبر|عاجل|مستجدات|احداث|حدث|ماذا حدث|ما الجديد|جديد|headlines|news|breaking|" +
            "latest|what happened|مباراة|مباريات|نتيجة|نتائج|ترتيب الدوري|score)"
    )
    private val POLITICS = Regex("(سياس|رئيس|حكوم|انتخاب|حرب|وزير|برلمان|politic|election|president|war|government)")
    private val TECH = Regex("(تقن|تكنولوج|ذكاء اصطناعي|هاتف|ابل|جوجل|اندرويد|tech|ai\\b|apple|google|openai|chip|software|phone)")
    private val SPORTS = Regex("(رياض|كرة|مباراة|دوري|كاس|بطولة|لاعب|sport|football|soccer|nba|match|league|score)")
    private val BUSINESS = Regex("(اقتصاد|اسهم|بورصة|اسعار|نفط|ذهب|دولار|business|market|stocks|economy|oil)")
    private val FILLER = Regex(
        "(اخر|احدث|اهم|الاخبار|اخبار|خبر|العالمية|العالم|اليوم|الان|عاجل|ماذا|حدث|جديد|لي|هل|ما|هي|" +
            "السياسية|التقنية|الرياضية|الاقتصادية|سياسة|تقنية|رياضة|اقتصاد|" +
            "latest|news|today|top|headlines|about|the|of|in|what|is|are|any)"
    )

    private fun norm(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[\u064B-\u065F\u0640]"), "")
        .replace(Regex("[أإآ]"), "ا")
        .replace('ى', 'ي')
        .replace('ة', 'ه')
        .replace("ه ", " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    // ملاحظة: التطبيع يحوّل ة→ه ثم يحذف ه المنتهية، لذا الأنماط أعلاه مكتوبة بصيغة مطبّعة.
    private fun normForMatch(text: String): String = norm(text).replace("ه", "")

    fun isNewsQuery(text: String): Boolean {
        val n = normForMatch(text)
        return NEWS_INTENT.containsMatchIn(n.replace("ه", ""))
    }

    fun topicOf(text: String): Topic {
        val n = normForMatch(text)
        return when {
            SPORTS.containsMatchIn(n) -> Topic.SPORTS
            TECH.containsMatchIn(n) -> Topic.TECH
            POLITICS.containsMatchIn(n) -> Topic.POLITICS
            BUSINESS.containsMatchIn(n) -> Topic.BUSINESS
            Regex("(عالم|دول|world|global)").containsMatchIn(n) -> Topic.WORLD
            else -> Topic.GENERAL
        }
    }

    /** الكلمات المتبقية بعد حذف ألفاظ الأخبار العامة: إن بقي موضوع محدد نبحث عنه تحديداً. */
    internal fun specificTerms(text: String): String =
        text.replace(Regex("[؟?!.،,:؛;]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && !FILLER.matches(normForMatch(it)) && normForMatch(it).length > 1 }
            .joinToString(" ")
            .trim()

    private fun gnews(path: String, arabic: Boolean): String {
        val loc = if (arabic) "hl=ar&gl=SA&ceid=SA:ar" else "hl=en-US&gl=US&ceid=US:en"
        return "https://news.google.com/rss$path${if (path.contains('?')) "&" else "?"}$loc"
    }

    private fun gTopic(topic: String, arabic: Boolean) =
        gnews("/headlines/section/topic/$topic", arabic)

    private fun gSearch(q: String, arabic: Boolean) =
        gnews("/search?q=${URLEncoder.encode("$q when:3d", "UTF-8")}", arabic)

    internal fun feedsFor(query: String, topic: Topic): List<Pair<String, String>> {
        val arabic = query.any { it in '\u0600'..'\u06FF' }
        val specific = specificTerms(query)
        val feeds = mutableListOf<Pair<String, String>>()
        if (specific.length >= 3) {
            feeds += "Google News" to gSearch(specific, arabic)
            if (arabic) feeds += "Google News (EN)" to gSearch(specific, false)
            return feeds
        }
        when (topic) {
            Topic.SPORTS -> {
                feeds += "Google News" to gTopic("SPORTS", arabic)
                feeds += "BBC Sport" to "https://feeds.bbci.co.uk/sport/rss.xml"
            }
            Topic.TECH -> {
                feeds += "Google News" to gTopic("TECHNOLOGY", arabic)
                feeds += "BBC Technology" to "https://feeds.bbci.co.uk/news/technology/rss.xml"
            }
            Topic.BUSINESS -> {
                feeds += "Google News" to gTopic("BUSINESS", arabic)
                feeds += "BBC Business" to "https://feeds.bbci.co.uk/news/business/rss.xml"
            }
            Topic.POLITICS -> {
                feeds += "Google News" to gSearch(if (arabic) "سياسة" else "politics", arabic)
                feeds += "Google News World" to gTopic("WORLD", arabic)
                feeds += "BBC Arabic" to "https://feeds.bbci.co.uk/arabic/rss.xml"
            }
            else -> {
                feeds += "Google News" to gnews("", arabic)
                feeds += "Google News World" to gTopic("WORLD", arabic)
                feeds += "BBC Arabic" to "https://feeds.bbci.co.uk/arabic/rss.xml"
                feeds += "Al Jazeera" to "https://www.aljazeera.com/xml/rss/all.xml"
            }
        }
        return feeds
    }

    data class Item(
        val title: String,
        val link: String,
        val published: Long,
        val summary: String,
        val image: String?,
        val feed: String
    )

    suspend fun search(query: String): List<WebSource> = coroutineScope {
        val topic = topicOf(query)
        val feeds = feedsFor(query, topic)
        val items = feeds.map { (name, url) ->
            async(Dispatchers.IO) { runCatching { parseRss(httpGet(url), name) }.getOrDefault(emptyList()) }
        }.awaitAll().flatten()
        toSources(items, System.currentTimeMillis())
    }

    internal fun toSources(items: List<Item>, now: Long): List<WebSource> {
        val unique = items.distinctBy { it.title.lowercase(Locale.ROOT).take(60) }
        val fresh = unique.filter { it.published == 0L || now - it.published <= MAX_AGE_MS }
            .ifEmpty { unique }
        val sorted = fresh.sortedByDescending { it.published }
        // تنويع المصادر: لا أكثر من 4 عناصر من خلاصة واحدة.
        val perFeed = mutableMapOf<String, Int>()
        val picked = sorted.filter { item ->
            val n = (perFeed[item.feed] ?: 0) + 1
            perFeed[item.feed] = n
            n <= 4
        }.take(MAX_ITEMS)
        return picked.map { item ->
            val snippet = buildString {
                append(ageLabel(item.published, now))
                append(" · ").append(item.feed)
                if (item.summary.isNotBlank()) append(" — ").append(item.summary)
                item.image?.let { append(" 🖼 ").append(it) }
            }.take(MAX_SNIPPET + 200)
            WebSource(item.title.take(160), item.link, snippet, origin = "news")
        }
    }

    private fun ageLabel(published: Long, now: Long): String {
        if (published == 0L) return "وقت غير معروف"
        val minutes = ((now - published) / 60_000).coerceAtLeast(0)
        return when {
            minutes < 60 -> "منذ $minutes دقيقة"
            minutes < 1440 -> "منذ ${minutes / 60} ساعة"
            else -> "منذ ${minutes / 1440} يوم"
        }
    }

    private val ITEM = Regex("(?is)<item[^>]*>(.*?)</item>")
    private fun tag(block: String, name: String): String =
        Regex("(?is)<$name[^>]*>(.*?)</$name>").find(block)?.groupValues?.get(1).orEmpty()
            .replace(Regex("(?s)<!\\[CDATA\\[(.*?)]]>"), "$1").trim()
    private fun attr(block: String, tagName: String, attrName: String): String? =
        Regex("(?is)<$tagName\\b[^>]*\\b$attrName=[\"']([^\"']+)[\"']").find(block)?.groupValues?.get(1)

    internal fun parseRss(xml: String, feed: String): List<Item> {
        if (xml.isBlank()) return emptyList()
        val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH)
        return ITEM.findAll(xml).take(25).mapNotNull { m ->
            val block = m.groupValues[1]
            val title = clean(tag(block, "title"))
            val link = tag(block, "link").ifBlank { attr(block, "link", "href").orEmpty() }
            if (title.isBlank() || !link.startsWith("http")) return@mapNotNull null
            val time = runCatching { format.parse(tag(block, "pubDate"))?.time ?: 0L }.getOrDefault(0L)
            val summary = clean(tag(block, "description")).let { if (it.startsWith(title)) "" else it }
                .take(MAX_SNIPPET)
            val image = attr(block, "media:thumbnail", "url")
                ?: attr(block, "media:content", "url")
                ?: attr(block, "enclosure", "url")
            Item(title, link, time, summary, image?.takeIf { it.startsWith("http") }, feed)
        }.toList()
    }

    private fun clean(value: String): String =
        value.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            .replace(Regex("\\s+"), " ").trim()

    private fun httpGet(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/rss+xml,application/xml,text/xml,*/*")
        }
        return try {
            if (c.responseCode !in 200..299) "" else c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
