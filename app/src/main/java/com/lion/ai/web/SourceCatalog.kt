package com.lion.ai.web

import java.net.URLEncoder
import java.util.Locale

/**
 * فهرس المراجع الأساسية لكل المزودين: محركات البحث المعروفة ومواقع الأخبار حسب المجال.
 *
 * هذا الملف بيانات + دوال صرفة (بلا شبكة) لتُختبر على JVM. يُستعمل في ثلاثة أماكن:
 *  - [GlobalSearch]/[WebGrounding]: تتوسع نتائج المحادثة العامة بمحركات إضافية.
 *  - [NewsHub]: أخبار حسب المجال من خلاصات RSS المذكورة هنا.
 *  - قاعدة معرفة Lion-1 والأدوات: [referenceDigest] نص مرجعي قصير يعرّف المزود بما هو متاح.
 *
 * أي خلاصة لا تعمل تُتجاوز بصمت؛ لا نعتمد على مصدر واحد.
 */
object SourceCatalog {

    enum class Category(val label: String) {
        TECH("تقنية"), POLITICS("سياسة"), WORLD("عالم"), SCIENCE("علوم"),
        CULTURE("ثقافة وفن"), PROGRAMMING("برمجة"), HISTORY("تاريخ"), BUSINESS("اقتصاد"), SPORTS("رياضة")
    }

    /** محرك بحث: [template] يحوي {q} مكان الاستعلام المشفّر. [parsed] = له محلّل نتائج داخل التطبيق. */
    data class Engine(val id: String, val name: String, val template: String, val parsed: Boolean, val images: String = "")

    /** موقع أخبار/مرجع: [feed] خلاصة RSS/Atom إن وجدت، و[domain] لاستعماله مع site: في أي محرك. */
    data class Site(val name: String, val category: Category, val arabic: Boolean, val domain: String, val feed: String = "")

    val ENGINES: List<Engine> = listOf(
        Engine("google", "Google", "https://www.google.com/search?q={q}&hl=ar&num=8&gbv=1", true,
            "https://www.google.com/search?q={q}&tbm=isch"),
        Engine("bing", "Microsoft Bing", "https://www.bing.com/search?q={q}&count=8", true,
            "https://www.bing.com/images/search?q={q}"),
        Engine("duckduckgo", "DuckDuckGo", "https://html.duckduckgo.com/html/?q={q}", true,
            "https://duckduckgo.com/?q={q}&iax=images&ia=images"),
        Engine("yandex", "Yandex", "https://yandex.com/search/?text={q}", true,
            "https://yandex.com/images/search?text={q}"),
        Engine("yahoo", "Yahoo", "https://search.yahoo.com/search?p={q}", true,
            "https://images.search.yahoo.com/search/images?p={q}"),
        Engine("brave", "Brave Search", "https://search.brave.com/search?q={q}", true,
            "https://search.brave.com/images?q={q}"),
        Engine("mojeek", "Mojeek", "https://www.mojeek.com/search?q={q}", true),
        Engine("startpage", "Startpage", "https://www.startpage.com/do/search?q={q}", false),
        Engine("ecosia", "Ecosia", "https://www.ecosia.org/search?q={q}", false),
        Engine("qwant", "Qwant", "https://www.qwant.com/?q={q}", false),
        Engine("baidu", "Baidu", "https://www.baidu.com/s?wd={q}", false),
        Engine("naver", "Naver", "https://search.naver.com/search.naver?query={q}", false),
        Engine("wikipedia", "Wikipedia", "https://ar.wikipedia.org/w/index.php?search={q}", false),
        Engine("scholar", "Google Scholar", "https://scholar.google.com/scholar?q={q}", false)
    )

    val SITES: List<Site> = listOf(
        // تقنية
        Site("TechCrunch", Category.TECH, false, "techcrunch.com", "https://techcrunch.com/feed/"),
        Site("The Verge", Category.TECH, false, "theverge.com", "https://www.theverge.com/rss/index.xml"),
        Site("Ars Technica", Category.TECH, false, "arstechnica.com", "https://feeds.arstechnica.com/arstechnica/index"),
        Site("Wired", Category.TECH, false, "wired.com", "https://www.wired.com/feed/rss"),
        Site("Engadget", Category.TECH, false, "engadget.com", "https://www.engadget.com/rss.xml"),
        Site("BBC Technology", Category.TECH, false, "bbc.com", "https://feeds.bbci.co.uk/news/technology/rss.xml"),
        Site("عالم التقنية", Category.TECH, true, "tech-wd.com", "https://www.tech-wd.com/wd/feed/"),
        Site("أراجيك", Category.TECH, true, "arageek.com", "https://www.arageek.com/feed"),
        Site("البوابة العربية للأخبار التقنية", Category.TECH, true, "aitnews.com", "https://aitnews.com/feed/"),
        // سياسة وعالم
        Site("BBC World", Category.WORLD, false, "bbc.com", "https://feeds.bbci.co.uk/news/world/rss.xml"),
        Site("BBC Arabic", Category.POLITICS, true, "bbc.com", "https://feeds.bbci.co.uk/arabic/rss.xml"),
        Site("Al Jazeera", Category.POLITICS, false, "aljazeera.com", "https://www.aljazeera.com/xml/rss/all.xml"),
        Site("DW Arabic", Category.POLITICS, true, "dw.com", "https://rss.dw.com/xml/rss-ar-all"),
        Site("France 24 Arabic", Category.POLITICS, true, "france24.com", "https://www.france24.com/ar/rss"),
        Site("Sky News Arabia", Category.POLITICS, true, "skynewsarabia.com", "https://www.skynewsarabia.com/rss"),
        Site("Al Arabiya", Category.POLITICS, true, "alarabiya.net", "https://www.alarabiya.net/feed/rss2/ar.xml"),
        Site("The Guardian World", Category.WORLD, false, "theguardian.com", "https://www.theguardian.com/world/rss"),
        Site("NPR World", Category.WORLD, false, "npr.org", "https://feeds.npr.org/1004/rss.xml"),
        Site("Reuters", Category.WORLD, false, "reuters.com"),
        Site("Associated Press", Category.WORLD, false, "apnews.com"),
        // علوم
        Site("Nature", Category.SCIENCE, false, "nature.com", "https://www.nature.com/nature.rss"),
        Site("Science News", Category.SCIENCE, false, "sciencenews.org", "https://www.sciencenews.org/feed"),
        Site("ScienceDaily", Category.SCIENCE, false, "sciencedaily.com", "https://www.sciencedaily.com/rss/all.xml"),
        Site("Phys.org", Category.SCIENCE, false, "phys.org", "https://phys.org/rss-feed/"),
        Site("NASA", Category.SCIENCE, false, "nasa.gov", "https://www.nasa.gov/feed/"),
        Site("New Scientist", Category.SCIENCE, false, "newscientist.com", "https://www.newscientist.com/feed/home/"),
        Site("BBC Science", Category.SCIENCE, false, "bbc.com", "https://feeds.bbci.co.uk/news/science_and_environment/rss.xml"),
        Site("arXiv", Category.SCIENCE, false, "arxiv.org"),
        // ثقافة وفن
        Site("The Guardian Culture", Category.CULTURE, false, "theguardian.com", "https://www.theguardian.com/culture/rss"),
        Site("BBC Entertainment & Arts", Category.CULTURE, false, "bbc.com", "https://feeds.bbci.co.uk/news/entertainment_and_arts/rss.xml"),
        Site("Variety", Category.CULTURE, false, "variety.com", "https://variety.com/feed/"),
        Site("Smithsonian Magazine", Category.CULTURE, false, "smithsonianmag.com", "https://www.smithsonianmag.com/rss/latest_articles/"),
        Site("Al-Araby Al-Jadeed Culture", Category.CULTURE, true, "alaraby.co.uk"),
        // برمجة
        Site("Hacker News", Category.PROGRAMMING, false, "news.ycombinator.com", "https://news.ycombinator.com/rss"),
        Site("DEV Community", Category.PROGRAMMING, false, "dev.to", "https://dev.to/feed"),
        Site("Stack Overflow Blog", Category.PROGRAMMING, false, "stackoverflow.blog", "https://stackoverflow.blog/feed/"),
        Site("GitHub Blog", Category.PROGRAMMING, false, "github.blog", "https://github.blog/feed/"),
        Site("Android Developers Blog", Category.PROGRAMMING, false, "android-developers.googleblog.com",
            "https://feeds.feedburner.com/blogspot/hsDu"),
        Site("Kotlin Blog", Category.PROGRAMMING, false, "blog.jetbrains.com", "https://blog.jetbrains.com/kotlin/feed/"),
        Site("InfoQ", Category.PROGRAMMING, false, "infoq.com", "https://feed.infoq.com/"),
        Site("freeCodeCamp", Category.PROGRAMMING, false, "freecodecamp.org", "https://www.freecodecamp.org/news/rss/"),
        Site("Real Python", Category.PROGRAMMING, false, "realpython.com", "https://realpython.com/atom.xml"),
        Site("Lobsters", Category.PROGRAMMING, false, "lobste.rs", "https://lobste.rs/rss"),
        Site("MDN Web Docs", Category.PROGRAMMING, false, "developer.mozilla.org"),
        Site("Stack Overflow", Category.PROGRAMMING, false, "stackoverflow.com"),
        // تاريخ
        Site("History Today", Category.HISTORY, false, "historytoday.com"),
        Site("World History Encyclopedia", Category.HISTORY, false, "worldhistory.org"),
        Site("Britannica", Category.HISTORY, false, "britannica.com"),
        Site("Smithsonian History", Category.HISTORY, false, "smithsonianmag.com", "https://www.smithsonianmag.com/rss/history/"),
        Site("Wikipedia", Category.HISTORY, false, "wikipedia.org"),
        Site("موسوعة التاريخ العربي", Category.HISTORY, true, "ar.wikipedia.org"),
        // اقتصاد ورياضة
        Site("BBC Business", Category.BUSINESS, false, "bbc.com", "https://feeds.bbci.co.uk/news/business/rss.xml"),
        Site("CNBC", Category.BUSINESS, false, "cnbc.com", "https://www.cnbc.com/id/100003114/device/rss/rss.html"),
        Site("BBC Sport", Category.SPORTS, false, "bbc.com", "https://feeds.bbci.co.uk/sport/rss.xml"),
        Site("ESPN", Category.SPORTS, false, "espn.com", "https://www.espn.com/espn/rss/news")
    )

    private fun norm(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[\u064B-\u065F\u0640]"), "")
        .replace(Regex("[أإآ]"), "ا")
        .replace('ى', 'ي')
        .replace('ة', 'ه')

    /**
     * مطابقة بحدود الكلمة: العربية تقبل السوابق (و/ف/ب/ل/ك + ال/لل) واللواحق المحددة لكل جذر،
     * والإنجليزية كلمة كاملة — فلا تُحسب «smartphone» فناً ولا «software» حرباً ولا «الرياض» رياضة.
     */
    private fun words(arabic: String, english: String) = Regex(
        "(?<!\\p{L})[وف]?[بلك]?(?:ال|لل)?(?:$arabic)(?!\\p{L})|\\b(?:$english)\\b"
    )

    private val CATEGORY_WORDS: List<Pair<Category, Regex>> = listOf(
        Category.PROGRAMMING to words(
            "برمج\\p{L}*|مبرمج\\p{L}*|كود|اكواد|مطور(?:ين|ون)?|اندرويد|كوتلن|بايثون|جافا",
            "github|apis?|frameworks?|developers?|coding|code|kotlin|python|java|javascript|programming"),
        Category.SCIENCE to words(
            "علوم|علمي(?:ه)?|العلم|فضاء|ناسا|فيزياء|كيمياء|اكتشاف(?:ات)? علمي(?:ه)?",
            "science|scientific|space|nasa|physics|biology|research|discovery"),
        Category.HISTORY to words(
            "تاريخ|تاريخي(?:ه)?|حضاره|حضارات|امبراطور(?:يه)?|حرب العالميه|عصور?",
            "history|historical|ancient|empires?|medieval|century"),
        Category.CULTURE to words(
            "ثقاف(?:ه|ي|يه)|فن(?:ي|يه|ون|ان|انه|انين)?|سينما|فيلم|افلام|مسلسل(?:ات)?|موسيقي|ادب|كتاب|كتب|مهرجان(?:ات)?",
            "culture|cultural|cinema|movies?|music|literature|festivals?|arts?"),
        Category.TECH to words(
            "تقني(?:ه|ات)?|تكنولوج\\p{L}*|ذكاء|اصطناعي|هاتف|هواتف|جوال|حاسوب|ابل|جوجل|سامسونج",
            "tech|technology|ai|apple|google|samsung|gadgets?|chips?|openai|smartphones?"),
        Category.BUSINESS to words(
            "اقتصاد(?:ي|يه)?|اسهم|بورصه|نفط|ذهب|عمله|عملات|دولار",
            "business|markets?|stocks?|economy|crypto"),
        Category.SPORTS to words(
            "رياضه|رياضي(?:ه)?|كره|مباراه|مباريات|دوري|كاس|لاعب(?:ين|ون)?|منتخب",
            "sports?|football|soccer|leagues?|match(?:es)?"),
        Category.POLITICS to words(
            "سياس(?:ه|ي|يه)|رئيس|رئاس\\p{L}*|حكوم(?:ه|ي|يه)|انتخاب(?:ات|ي|يه)?|حرب|وزير|وزراء|برلمان",
            "politics?|political|elections?|presidents?|government|war")
    )

    /** يستنتج المجال من نص السؤال؛ null إن لم يظهر مجال واضح. */
    fun categoryOf(text: String): Category? {
        val n = norm(text)
        return CATEGORY_WORDS.firstOrNull { it.second.containsMatchIn(n) }?.first
    }

    fun engine(id: String): Engine? = ENGINES.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    fun sites(category: Category): List<Site> = SITES.filter { it.category == category }

    /** خلاصات المجال (RSS فقط)؛ العربية أولاً حين يكتب المستخدم بالعربية. */
    fun feeds(category: Category, arabic: Boolean, max: Int = 6): List<Pair<String, String>> =
        sites(category).filter { it.feed.isNotBlank() }
            .sortedByDescending { if (it.arabic == arabic) 1 else 0 }
            .take(max).map { it.name to it.feed }

    fun searchUrl(engine: Engine, query: String): String =
        engine.template.replace("{q}", URLEncoder.encode(query, "UTF-8"))

    fun imageUrl(engine: Engine, query: String): String? =
        engine.images.takeIf { it.isNotBlank() }?.replace("{q}", URLEncoder.encode(query, "UTF-8"))

    /** استعلام محصور في مواقع مجال معيّن: site:a OR site:b — يعمل مع أي محرك. */
    fun siteScopedQuery(category: Category, query: String, maxSites: Int = 4): String {
        val domains = sites(category).map { it.domain }.distinct().take(maxSites)
        if (domains.isEmpty()) return query
        return "$query (" + domains.joinToString(" OR ") { "site:$it" } + ")"
    }

    /** ملخص مرجعي قصير يُدرج في قاعدة المعرفة وتعليمات الأدوات (محرّك واحد في سطر). */
    fun referenceDigest(): String = buildString {
        append("محركات البحث المعتمدة: ")
        append(ENGINES.joinToString("، ") { it.name })
        append(".\nمواقع الأخبار والمراجع حسب المجال:\n")
        Category.values().forEach { c ->
            val names = sites(c).joinToString("، ") { it.name }
            if (names.isNotBlank()) append("• ").append(c.label).append(": ").append(names).append('\n')
        }
        append("للبحث بمحرك محدد: web_search مع engine=google|bing|yandex|duckduckgo|yahoo|brave|mojeek. ")
        append("لأخبار مجال محدد: news_search مع category=tech|politics|world|science|culture|programming|history|business|sports.")
    }

    /** مقاطع جاهزة للإدخال في قاعدة المعرفة: (عنوان، نص). تُدخل مرة واحدة لكل إصدار من الفهرس. */
    fun knowledgeEntries(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        out += "مرجع: محركات البحث" to
            ENGINES.joinToString("\n") { "${it.name} (${it.id}): ${it.template.substringBefore("?")}" }
        Category.values().forEach { c ->
            val list = sites(c)
            if (list.isNotEmpty()) {
                out += "مرجع: مصادر ${c.label}" to
                    list.joinToString("\n") { "${it.name} — ${it.domain}" + if (it.feed.isNotBlank()) " (RSS)" else "" }
            }
        }
        return out
    }

    const val VERSION = 1
}
