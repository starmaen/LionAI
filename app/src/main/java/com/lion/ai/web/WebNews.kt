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
 *
 * كل الأنماط مكتوبة على النص المطبَّع (انظر norm): بلا تشكيل، أ/إ/آ→ا، ى→ي، ة→ه.
 */
object WebNews {
    enum class Topic { WORLD, POLITICS, TECH, SPORTS, BUSINESS, ARTS, GENERAL }

    private const val UA = "Mozilla/5.0 (Linux; Android 14) LionAI/1.7"
    private const val MAX_ITEMS = 10
    private const val MAX_SNIPPET = 300
    private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

    const val DIRECTIVE =
        "=== أخبار حيّة ===\n" +
            "المقتطفات الآتية أخبار حديثة جُلبت الآن من خلاصات RSS (Google News وBBC وAl Jazeera). " +
            "لخّص أهمها حسب الموضوع مع ذكر المصدر والوقت وأرقام [n]، وأرفق صورة الخبر إن وُجدت علامة 🖼 بصيغة ![وصف](الرابط) في سطر مستقل، وإن لم تجد استعمل أداة web_images على رابط الخبر. " +
            "لا تقل إنك لا تملك وصولاً للويب أو للأخبار، فالبيانات أمامك."

    private val POLITICS = Regex("(سياس|رئيس|حكوم|انتخاب|حرب|وزير|برلمان|politic|election|president|\\bwar\\b|government)")
    private val TECH = Regex("(تقن|تكنولوج|ذكاء اصطناعي|هاتف|ابل|جوجل|اندرويد|\\btech|\\bai\\b|apple|google|openai|software|phone)")
    private val SPORTS = Regex("(رياض|كره|مباراه|مباريات|دوري|كاس|بطول|لاعب|sport|football|soccer|\\bnba\\b|\\bmatch|league)")
    private val ARTS = Regex("(ثقاف|الفنون|فنان|مسلسل|فيلم|افلام|سينما|مهرجان|جايز|اوسكار|موسيق|حفل|البوم|مشاهير|culture|film|movie|cinema|festival|award|oscar|music|album|concert|celebrity)")
    private val BUSINESS = Regex("(اقتصاد|اسهم|بورصه|نفط|ذهب|دولار|business|market|stocks|economy|\\boil\\b)")
    private val WORLD = Regex("(عالم|دول|world|global)")
    private val FILLER = Regex(
        "(اخر|احدث|اهم|الاخبار|اخبار|خبر|العالميه|العالم|اليوم|الان|عاجل|ماذا|حدث|جديد|لي|هل|ما|هي|" +
            "السياسيه|التقنيه|الرياضيه|الاقتصاديه|سياسه|تقنيه|رياضه|اقتصاد|" +
            "latest|news|today|top|headlines|about|the|of|in|what|is|are|any)"
    )

    private fun norm(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[\u064B-\u065F\u0640]"), "")
        .replace(Regex("[أإآ]"), "ا")
        .replace('ى', 'ي')
        .replace('ة', 'ه')
        .replace(Regex("\\s+"), " ")
        .trim()

    fun isNewsQuery(text: String): Boolean = LiveInfo.isNews(text)

    fun topicOf(text: String): Topic {
        val n = norm(text)
        return when {
            SPORTS.containsMatchIn(n) -> Topic.SPORTS
            ARTS.containsMatchIn(n) -> Topic.ARTS
            TECH.containsMatchIn(n) -> Topic.TECH
            POLITICS.containsMatchIn(n) -> Topic.POLITICS
            BUSINESS.containsMatchIn(n) -> Topic.BUSINESS
            WORLD.containsMatchIn(n) -> Topic.WORLD
            else -> Topic.GENERAL
        }
    }

    /** الكلمات المتبقية بعد حذف ألفاظ الأخبار العامة: إن بقي موضوع محدد نبحث عنه تحديداً. */
    internal fun specificTerms(text: String): String =
        text.replace(Regex("[؟?!.،,:؛;]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && !FILLER.matches(norm(it)) && norm(it).length > 1 }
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

    private const val BBC_ARABIC = "https://feeds.bbci.co.uk/arabic/rss.xml"
    private const val DW_ARABIC = "https://rss.dw.com/xml/rss-ar-all"
    private const val FRANCE24_AR = "https://www.france24.com/ar/rss"
    private const val SKY_AR = "https://www.skynewsarabia.com/web/rss"
    private const val ALJAZEERA = "https://www.aljazeera.com/xml/rss/all.xml"
    private const val GUARDIAN = "https://www.theguardian.com"

    /**
     * خلاصات الموضوع بلا بحث محدد. أخبار عالمية/رياضية/ثقافية/فنية من مصادر متعددة؛
     * فشل أي خلاصة لا يُسقط البقية (runCatching لكل خلاصة في search).
     */
    internal fun topicFeeds(topic: Topic, arabic: Boolean): List<Pair<String, String>> {
        val feeds = mutableListOf<Pair<String, String>>()
        when (topic) {
            Topic.SPORTS -> {
                feeds += "Google News" to gTopic("SPORTS", arabic)
                feeds += "BBC Sport" to "https://feeds.bbci.co.uk/sport/rss.xml"
                feeds += "ESPN" to "https://www.espn.com/espn/rss/news"
                feeds += "Sky Sports" to "https://www.skysports.com/rss/12040"
                feeds += "The Guardian Sport" to "$GUARDIAN/sport/rss"
                if (arabic) feeds += "BBC Arabic" to BBC_ARABIC
            }
            Topic.ARTS -> {
                feeds += "Google News" to gTopic("ENTERTAINMENT", arabic)
                feeds += "BBC Entertainment" to "https://feeds.bbci.co.uk/news/entertainment_and_arts/rss.xml"
                feeds += "The Guardian Culture" to "$GUARDIAN/culture/rss"
                feeds += "Variety" to "https://variety.com/feed/"
                feeds += "NPR Arts" to "https://feeds.npr.org/1008/rss.xml"
                if (arabic) feeds += "Al Jazeera" to ALJAZEERA
            }
            Topic.TECH -> {
                feeds += "Google News" to gTopic("TECHNOLOGY", arabic)
                feeds += "BBC Technology" to "https://feeds.bbci.co.uk/news/technology/rss.xml"
                feeds += "The Guardian Tech" to "$GUARDIAN/technology/rss"
            }
            Topic.BUSINESS -> {
                feeds += "Google News" to gTopic("BUSINESS", arabic)
                feeds += "BBC Business" to "https://feeds.bbci.co.uk/news/business/rss.xml"
                feeds += "The Guardian Business" to "$GUARDIAN/business/rss"
            }
            Topic.POLITICS, Topic.WORLD, Topic.GENERAL -> {
                feeds += "Google News" to (if (topic == Topic.POLITICS) gSearch(if (arabic) "سياسة" else "politics", arabic) else gnews("", arabic))
                feeds += "Google News World" to gTopic("WORLD", arabic)
                feeds += "BBC World" to "https://feeds.bbci.co.uk/news/world/rss.xml"
                feeds += "The Guardian World" to "$GUARDIAN/world/rss"
                feeds += "NPR" to "https://feeds.npr.org/1004/rss.xml"
                if (arabic) {
                    feeds += "BBC Arabic" to BBC_ARABIC
                    feeds += "DW Arabic" to DW_ARABIC
                    feeds += "France 24" to FRANCE24_AR
                    feeds += "Sky News Arabia" to SKY_AR
                }
                feeds += "Al Jazeera" to ALJAZEERA
            }
        }
        return feeds
    }

    internal fun feedsFor(query: String, topic: Topic, ignoreSpecific: Boolean = false): List<Pair<String, String>> {
        val arabic = query.any { it in '\u0600'..'\u06FF' }
        val specific = if (ignoreSpecific) "" else specificTerms(query)
        if (specific.length >= 3) {
            val feeds = mutableListOf<Pair<String, String>>()
            feeds += "Google News" to gSearch(specific, arabic)
            if (arabic) feeds += "Google News (EN)" to gSearch(specific, false)
            return feeds
        }
        return topicFeeds(topic, arabic)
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
        suspend fun fetch(feeds: List<Pair<String, String>>): List<Item> = coroutineScope {
            feeds.map { (name, url) ->
                async(Dispatchers.IO) { runCatching { parseRss(httpGet(url), name) }.getOrDefault(emptyList()) }
            }.awaitAll().flatten()
        }
        var items = fetch(feedsFor(query, topic))
        // بحث محدد بلا نتائج (Google News محجوب/لا خبر مطابق): نرجع إلى خلاصات الموضوع من مصادر متعددة
        // بدل إرجاع قائمة فارغة تجعل المزود يقول إنه لا يجد أخباراً.
        if (items.isEmpty()) items = fetch(feedsFor(query, topic, ignoreSpecific = true))
        toSources(items, System.currentTimeMillis())
    }

    /**
     * عرض نتائج الأخبار للأدوات: العنوان والرابط والمقتطف، والصورة سطراً مستقلاً بصيغة ![](..) جاهزة للصق.
     * (كان web_search يقتطع المقتطف عند 240 حرفاً فتضيع علامة الصورة في آخره فيعجز المزود عن عرض صورة الخبر.)
     */
    fun formatForTool(sources: List<WebSource>): String = sources.joinToString("\n\n") { src ->
        val image = IMAGE_MARK.find(src.snippet)?.groupValues?.get(1)
        val text = src.snippet.replace(IMAGE_MARK, "").trim().take(300)
        buildString {
            append("• ").append(src.title).append('\n').append(src.url).append('\n').append(text)
            if (image != null) append("\n![").append(src.title.take(60).replace(']', ')')).append("](").append(image).append(')')
        }
    }

    private val IMAGE_MARK = Regex("\\s*🖼\\s*(\\S+)")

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
            }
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
