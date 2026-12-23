package com.lion.ai.web

import com.lion.ai.core.TimeBox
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
    private const val FEEDS_BUDGET_MS = 4_000L
    private const val MAX_SNIPPET = 300
    private const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

    const val DIRECTIVE =
        "=== أخبار حيّة ===\n" +
            "المقتطفات الآتية أخبار حديثة جُلبت الآن من خلاصات RSS (Google News وBBC وAl Jazeera). " +
            "لخّص أهمها حسب الموضوع مع ذكر المصدر والوقت وأرقام [n]، وأرفق صورة الخبر إن وُجدت علامة 🖼 بصيغة ![وصف](الرابط) في سطر مستقل، وإن لم تجد استعمل أداة web_images على رابط الخبر. " +
            "لا تقل إنك لا تملك وصولاً للويب أو للأخبار، فالبيانات أمامك."

    // LION-RELEVANCE: حدود كلمة — «اخبرني/الخبرة/خبراء» لم تعد تُعدّ طلب أخبار فتُبحث في Google News.
    private val NEWS_INTENT = Regex(
        QueryGate.whole("اخبار|خبر|عاجل|مستجدات|احداث|ماذا حدث|ما الجديد") + "|" +
            QueryGate.lead("مباراه|مباريات|ترتيب الدوري") + "|" +
            QueryGate.latin("headlines|news|breaking|what happened")
    )
    private val POLITICS = Regex("(سياس|رئيس|حكوم|انتخاب|حرب|وزير|برلمان|politic|election|president|\\bwar\\b|government)")
    private val TECH = Regex("(تقن|تكنولوج|ذكاء اصطناعي|هاتف|ابل|جوجل|اندرويد|\\btech|\\bai\\b|apple|google|openai|software|phone)")
    private val SPORTS = Regex("(رياض|كره|مباراه|مباريات|دوري|كاس|بطول|لاعب|sport|football|soccer|\\bnba\\b|\\bmatch|league)")
    private val BUSINESS = Regex("(اقتصاد|اسهم|بورصه|نفط|ذهب|دولار|business|market|stocks|economy|\\boil\\b)")
    private val ARTS = Regex("(سينما|فلم|فيلم|مهرجان|اوسكار|مسلسل|موسيقى|فن|ثقاف|cinema|movie|film|oscar|festival|culture|arts)")
    private val WORLD = Regex("(عالم|دول|world|global)")
    private val FILLER = Regex(
        "(اخر|احدث|اهم|الاخبار|اخبار|خبر|العالميه|العالم|اليوم|الان|عاجل|ماذا|حدث|جديد|لي|هل|ما|هي|" +
            "ماهو|ماهي|وش|ايش|شو|كيف|اين|متى|كم|جدول|مواعيد|موعد|مباريات|مباراه|" +
            "موجز|ملخص|نشره|تقرير|عناوين|ملخصات|تقارير|محليه|دوليه|" +
            "السياسيه|التقنيه|الرياضيه|الاقتصاديه|سياسيه|تقنيه|رياضيه|اقتصاديه|" +
            "سياسه|تقنيه|رياضه|اقتصاد|السياسه|الرياضه|او|و|غيرها|السياسي|الاقتصادي|الرياضي|التقني|" +
            "latest|news|today|top|headlines|summary|brief|report|about|the|of|in|what|is|are|any)"
    )

    private fun norm(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[\u064B-\u065F\u0640]"), "")
        .replace(Regex("[أإآ]"), "ا")
        .replace('ى', 'ي')
        .replace('ة', 'ه')
        .replace(Regex("\\s+"), " ")
        .trim()

    fun formatForTool(sources: List<WebSource>): String =
        sources.mapIndexed { i, s ->
            val imgRegex = Regex("""🖼\s*(https?://\S+)""")
            val imgMatch = imgRegex.find(s.snippet)
            val cleanSnippet = s.snippet.replace(imgRegex, "").trim()
            val imgLine = imgMatch?.groupValues?.get(1)?.let { "\n![${s.title}]($it)" }.orEmpty()
            "[${i + 1}] ${s.title}\n${s.url}${if (cleanSnippet.isNotBlank()) "\n$cleanSnippet" else ""}$imgLine"
        }.joinToString("\n\n")

    fun isNewsQuery(text: String): Boolean = NEWS_INTENT.containsMatchIn(norm(text))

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

    internal fun topicsOf(text: String): List<Topic> {
        val n = norm(text)
        return listOf(Topic.POLITICS to POLITICS, Topic.BUSINESS to BUSINESS, Topic.SPORTS to SPORTS)
            .filter { it.second.containsMatchIn(n) }.map { it.first }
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

    internal fun topicFeeds(topic: Topic, arabic: Boolean): List<Pair<String, String>> {
        val feeds = mutableListOf<Pair<String, String>>()
        when (topic) {
            Topic.SPORTS -> {
                feeds += "Google News" to gTopic("SPORTS", arabic)
                feeds += "BBC Sport" to "https://feeds.bbci.co.uk/sport/rss.xml"
                feeds += "ESPN" to "https://www.espn.com/espn/rss/news"
                feeds += "Sky Sports" to "https://www.skysports.com/rss/12040"
            }
            Topic.TECH -> {
                feeds += "Google News" to gTopic("TECHNOLOGY", arabic)
                feeds += "BBC Technology" to "https://feeds.bbci.co.uk/news/technology/rss.xml"
            }
            Topic.BUSINESS -> {
                feeds += "Google News" to gTopic("BUSINESS", arabic)
                feeds += "BBC Business" to "https://feeds.bbci.co.uk/news/business/rss.xml"
            }
            Topic.ARTS -> {
                feeds += "Google News" to gTopic("ENTERTAINMENT", arabic)
                feeds += "BBC Entertainment" to "https://feeds.bbci.co.uk/news/entertainment_and_arts/rss.xml"
                feeds += "Variety" to "https://variety.com/feed/"
                feeds += "The Guardian Culture" to "https://www.theguardian.com/culture/rss"
            }
            Topic.POLITICS -> {
                feeds += "Google News" to gSearch(if (arabic) "سياسة" else "politics", arabic)
                feeds += "Google News World" to gTopic("WORLD", arabic)
                feeds += "BBC Arabic" to "https://feeds.bbci.co.uk/arabic/rss.xml"
                feeds += "Al Jazeera" to "https://www.aljazeera.com/xml/rss/all.xml"
                feeds += "Bing News" to "https://www.bing.com/news/search?q=${URLEncoder.encode(if (arabic) "أخبار سياسية" else "politics news", "UTF-8")}&format=rss"
            }
            else -> {
                feeds += "Google News" to gnews("", arabic)
                feeds += "Google News World" to gTopic("WORLD", arabic)
                feeds += "BBC Arabic" to "https://feeds.bbci.co.uk/arabic/rss.xml"
                feeds += "Al Jazeera" to "https://www.aljazeera.com/xml/rss/all.xml"
                feeds += "DW Arabic" to "https://rss.dw.com/xml/rss-ar-all"
                feeds += "France 24" to "https://www.france24.com/ar/rss"
                feeds += "Sky News Arabia" to "https://www.skynewsarabia.com/rss"
                feeds += "Bing News" to "https://www.bing.com/news/search?q=${URLEncoder.encode(if (arabic) "أخبار اليوم" else "world news", "UTF-8")}&format=rss"
            }
        }
        return feeds
    }

    internal fun feedsFor(query: String, topic: Topic, ignoreSpecific: Boolean = false): List<Pair<String, String>> {
        val arabic = query.any { it in '\u0600'..'\u06FF' }
        val specific = specificTerms(query)
        if (!ignoreSpecific && specific.length >= 3) {
            val feeds = mutableListOf<Pair<String, String>>()
            feeds += "Google News" to gSearch(topicQuery(specific, topic, arabic), arabic)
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
        val arabicQuery = query.any { it in '\u0600'..'\u06FF' }
        val hubCategory = SourceCatalog.categoryOf(query) ?: when (topic) {
            Topic.TECH -> SourceCatalog.Category.TECH
            Topic.POLITICS -> SourceCatalog.Category.POLITICS
            Topic.ARTS -> SourceCatalog.Category.CULTURE
            Topic.BUSINESS -> SourceCatalog.Category.BUSINESS
            Topic.SPORTS -> SourceCatalog.Category.SPORTS
            Topic.WORLD -> SourceCatalog.Category.WORLD
            Topic.GENERAL -> null
        }
        val extra = hubCategory?.let { SourceCatalog.feeds(it, arabicQuery, 3) }.orEmpty()
        // سؤال يجمع أكثر من مجال («سياسية أو اقتصادية أو رياضية»): خلاصات كل مجال، لا مجال واحد.
        val asked = topicsOf(query)
        val base = if (asked.size >= 2 && specificTerms(query).length < 3) {
            asked.flatMap { t -> topicFeeds(t, arabicQuery).take(3).map { (n, u) -> "$n · ${t.name}" to u } }
        } else feedsFor(query, topic) + extra
        val feeds = base.distinctBy { it.second }
        val specific = specificTerms(query)
        val targeted = specific.length >= 3
        // مصدر ثانٍ للموضوع المحدد: Bing News إلى جانب Google News.
        val bing = if (targeted) {
            listOf("Bing News" to "https://www.bing.com/news/search?q=${URLEncoder.encode(topicQuery(specific, topic, arabicQuery), "UTF-8")}&format=rss")
        } else emptyList()
        val items = fetchFeeds((feeds + bing).distinctBy { it.second }, FEEDS_BUDGET_MS)
        // عند تحديد موضوع لا تُزاحمه خلاصات المجال العامة لمجرد أنها أحدث.
        val words = NewsHub.keywords(specific)
        val relevant = if (targeted && words.isNotEmpty()) {
            items.filter { item ->
                item.feed.startsWith("Google News") || item.feed == "Bing News" ||
                    words.any { norm(item.title + " " + item.summary).contains(norm(it)) }
            }
        } else items
        toSources(relevant, System.currentTimeMillis(), preferArabic = arabicQuery)
    }

    /**
     * يجلب الخلاصات معاً ويأخذ ما وصل خلال [budgetMs]. خلاصة بطيئة أو ساقطة لا تُضيّع نتائج غيرها
     * (كان انتظار الكل معاً يجعل أبطأ خلاصة تُسقط كل الأخبار عند انتهاء مهلة المستدعي).
     */
    internal suspend fun fetchFeeds(
        feeds: List<Pair<String, String>>,
        budgetMs: Long,
        get: (String) -> String = ::httpGet
    ): List<Item> {
        val sinks = feeds.map { java.util.concurrent.CopyOnWriteArrayList<Item>() }
        val jobs = feeds.mapIndexed { i, (name, url) ->
            TimeBox.start(Unit) { sinks[i].addAll(parseRss(get(url), name)); Unit }
        }
        val end = System.currentTimeMillis() + budgetMs
        jobs.forEach { TimeBox.await(it, TimeBox.remaining(end), Unit) }
        return sinks.flatMap { it.toList() }
    }

    /** يُبقي مجال السؤال (اقتصاد/سياسة…) مع الموضوع المحدد: «أخبار سوريا الاقتصادية» لا تصير «سوريا». */
    internal fun topicQuery(specific: String, topic: Topic, arabic: Boolean): String {
        val word = when (topic) {
            Topic.POLITICS -> if (arabic) "سياسة" else "politics"
            Topic.BUSINESS -> if (arabic) "اقتصاد" else "economy"
            Topic.SPORTS -> if (arabic) "رياضة" else "sports"
            Topic.TECH -> if (arabic) "تقنية" else "technology"
            else -> return specific
        }
        return if (norm(specific).contains(norm(word))) specific else "$specific $word"
    }

    internal fun toSources(items: List<Item>, now: Long, preferArabic: Boolean = false): List<WebSource> {
        val unique = items.distinctBy { it.title.lowercase(Locale.ROOT).take(60) }
        val fresh = unique.filter { it.published == 0L || now - it.published <= MAX_AGE_MS }
            .ifEmpty { unique }
        // سؤال عربي: العناوين العربية أولاً، ثم الأحدث.
        val sorted = fresh.sortedWith(
            compareByDescending<Item> { item -> preferArabic && item.title.any { it in '\u0600'..'\u06FF' } }
                .thenByDescending { it.published }
        )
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
        // Google News يرسل الوصف HTML مُرمَّزاً (&lt;a href…): يُفك الترميز قبل حذف الوسوم.
        value.replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&amp;", "&")
            .replace(Regex("\\s+"), " ").trim()

    internal fun httpGet(url: String): String {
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
