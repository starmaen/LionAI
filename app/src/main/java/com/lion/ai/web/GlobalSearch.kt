package com.lion.ai.web

import com.lion.ai.core.TimeBox
import com.lion.ai.media.MediaBrowser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * محرك بحث عالمي موحّد بدون مفاتيح API:
 * يجمع نتائج من:
 * - Google News RSS
 * - Bing Web + Bing News RSS
 * - DuckDuckGo (HTML / Lite / Instant Answer API)
 * - Brave Search
 * - Wikipedia (AR / EN)
 * - Reddit
 * - HackerNews (Algolia)
 * - StackOverflow
 * - GitHub
 * - ResearchKit (arXiv + Semantic Scholar)
 */
object GlobalSearch {
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0 Mobile Safari/537.36 LionAI/1.6"
    private const val CONNECT_TIMEOUT_MS = 4_500
    private const val READ_TIMEOUT_MS = 6_500

    /**
     * سقف انتظار مواقع المستخدم داخل البحث العام (LION-TIMEBOX).
     * كان البحث كله ينتظر أبطأ موقع مضاف بلا حد، فيتأخر الجواب دقائق أو لا يصل؛ الآن تصل نتائج
     * المحركات العامة في زمنها العادي، ومواقعك تُضاف إن وصلت ضمن هذا السقف.
     */
    private const val USER_SITES_BUDGET_MS = 8_000L

    /** قناة بحث واحدة: ترتيب عرضها، وهل تدخل الموجة الأولى، وعملها الكسول (لا يبدأ قبل طلبه). */
    private class Channel(val rank: Int, val firstWave: Boolean, val job: Deferred<List<WebSource>>)

    /** إن أعادت الموجة الأولى أقل من هذا العدد من النتائج الفريدة تُطلق موجة الاحتياط (بقية القنوات). */
    private const val MIN_ENOUGH_RESULTS = 4

    /** مهلة قناة يوتيوب داخل البحث العام (واجهة youtubei عادةً 1–3 ثوانٍ). */
    private const val YOUTUBE_BUDGET_MS = 7_000L

    /**
     * LION-PATH-SPLIT: سقف الموجة الأولى في المسار العام السريع. القنوات تعمل معاً لكن
     * انتظارها يُقتطع عند هذا الحدّ فتصل نتائج المحركات الأساسية في وقتها مهما تعطّل واحدٌ منها.
     */
    private const val FAST_FIRST_WAVE_MS = 6_000L

    /** نطاق مستقل لقنوات المسار السريع: لا ينتظره coroutineScope فعدم اكتمال قناة لا يؤخّر الرد. */
    private val FAST_SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** أقصى حصة لمواقع المستخدم من النتائج النهائية (بالنسبة المئوية) كي لا تُغرق المحركات العامة ويوتيوب. */
    private const val SITES_MAX_SHARE_PERCENT = 60

    /**
     * البحث العام الموجَّه (LION-ROUTER). بدل سؤال أكثر من 15 مصدراً معاً لكل سؤال:
     *  1) [SearchRouter.plan] يصنّف السؤال (سياسة/رياضة/أغنية/فيلم/برمجة/علوم…).
     *  2) الموجة الأولى: مواقع المستخدم من تصنيف السؤال + القنوات المناسبة للنوع فقط
     *     (سياسة ← أخبار ومحركات، أغنية/فيلم/بث ← يوتيوب ومواقع الوسائط، برمجة ← StackOverflow وGitHub…).
     *  3) إن قلّت النتائج: موجة احتياط تسأل بقية القنوات والمواقع المفعّلة — فلا يُحجب أي مصدر أبداً.
     *  4) توازن نهائي: لا تتجاوز مواقع المستخدم [SITES_MAX_SHARE_PERCENT]% من النتائج.
     * يوتيوب قناة مستقلة بمهلتها؛ تعطّل موقع أو خادم لا يمسّها.
     *
     * مع fast=true (LION-PATH-SPLIT): المسار العام السريع — محركات البحث الأساسية والموسوعة
     * والأخبار فقط (بلا يوتيوب ومواقع المستخدم ومصادر المطورين والمجتمع والأبحاث والمحركات
     * الثانوية)، وموجة أولى مسقوفة بـ[FAST_FIRST_WAVE_MS]، والموجة الاحتياطية عند الصفر فقط.
     */
    suspend fun search(
        query: String,
        limit: Int = 10,
        includeNews: Boolean = false,
        includeUserSites: Boolean = true,
        fast: Boolean = false
    ): List<WebSource> = coroutineScope {
        val q = WebGrounding.buildQuery(query)
        if (q.isBlank()) return@coroutineScope emptyList()
        val lang = if (q.any { it in '\u0600'..'\u06FF' }) "ar" else "en"
        val plan = SearchRouter.plan(q)

        val channels = ArrayList<Channel>()
        // LION-PATH-SPLIT: قنوات المسار السريع تُطلق في نطاق مستقل (مثل TimeBox) — لا ينتظره
        // coroutineScope، فنعود بالنتائج عند انتهاء الميزانية ولو ظلّ محرك معلّقاً في الخلفية
        // (يُلغى وحده بمهلته). غير السريع يبقى في النطاق الانتظاري كي لا يتغيّر سلوكه.
        val fastScope = if (fast) FAST_SCOPE else null
        fun add(rank: Int, firstWave: Boolean, block: suspend () -> List<WebSource>) {
            val job: Deferred<List<WebSource>> = if (fastScope != null) {
                fastScope.async(start = CoroutineStart.LAZY) {
                    runCatching { block() }.getOrDefault(emptyList())
                }
            } else {
                async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    runCatching { block() }.getOrDefault(emptyList())
                }
            }
            channels.add(Channel(rank, firstWave, job))
        }

        val newsOn = includeNews || plan.news
        val devRank = if (plan.dev) 3 else 12
        val researchOn = plan.academic || ResearchKit.looksAcademic(q)

        // يوتيوب: قناة مستقلة للأغاني والأفلام والبث والفيديو، ترتيبها بين الأخبار والموسوعة.
        // LION-PATH-SPLIT: لا تدخل المسار العام السريع — طلب التشغيل من مسار الميديا.
        if (plan.youtube && !fast) {
            add(1, true) {
                val yt = TimeBox.start(emptyList<WebSource>()) {
                    MediaBrowser.search(q, 5).map { WebSource(it.title, it.url, it.channel, origin = "youtube") }
                }
                TimeBox.await(yt, YOUTUBE_BUDGET_MS, emptyList())
            }
        }
        add(1, newsOn) { searchGoogleRss(q, lang) }
        add(2, newsOn) { searchBingNewsRss(q) }
        if (!fast) add(3, true) { NewsHub.search(q, limit = 5) } // يحدد مجاله بنفسه ويعيد فارغاً إن لم يطابق.
        add(4, plan.encyclopedia) { searchWikipedia(q, lang) }
        add(5, true) { searchDuckDuckGoHtml(q) }
        add(6, true) { searchBingWeb(q) }
        add(7, true) { searchBrave(q) }
        add(8, false) { searchDuckDuckGoLite(q) }
        add(9, plan.encyclopedia) { searchDuckDuckGoInstant(q) }
        add(10, false) { searchWikipedia(q, if (lang == "ar") "en" else "ar") }
        // LION-PATH-SPLIT: مجتمعات ومصادر المطورين والأبحاث والمحركات الثانوية — مسارا
        // الميديا والمطوّر فقط، لا المسار العام السريع.
        if (!fast) {
            add(11, plan.community) { searchReddit(q) }
            add(devRank, plan.dev) { searchHackerNews(q) }
            add(devRank + 1, plan.dev) { searchStackOverflow(q) }
            add(devRank + 2, plan.dev) { searchGitHub(q) }
            add(if (plan.academic) 3 else 15, researchOn) {
                if (researchOn) ResearchKit.webSources(q) else emptyList()
            }
            add(16, true) { EngineSearch.search("google", q, 4) }
            listOf("yahoo", "yandex", "mojeek").forEach { id -> add(17, false) { EngineSearch.search(id, q, 4) } }
        }

        // مواقع المستخدم (LION-SITES-FIRST): تُطلق فوراً وبميزانية زمنية، واختيارها بحسب تصنيف السؤال
        // داخل SiteRegistry.sources. لا تُطلب حين يكون الاستعلام نفسه site: (كان يسبب دوراناً بلا نهاية).
        // LION-PATH-SPLIT: مواقع المستخدم جزء من مسارَي الميديا والأخبار — لا تدخل المسار العام السريع.
        val withSites = includeUserSites && !fast && !query.trimStart().startsWith("site:", ignoreCase = true)
        val userSites = if (withSites) {
            TimeBox.start(emptyList<WebSource>()) { SiteRegistry.sources(q) }
        } else {
            null
        }

        val collected = ArrayList<Pair<Int, List<WebSource>>>()
        val firstWave = channels.filter { it.firstWave }
        firstWave.forEach { c -> c.job.start() }
        if (fast) {
            // LION-PATH-SPLIT: موجة أولى مسقوفة — كل قناة تُنتظر بما تبقّى من الميزانية،
            // والمكتملة تُؤخذ فوراً؛ فلا يعلّق محرك بطيء جواب المسار العام.
            val deadline = System.currentTimeMillis() + FAST_FIRST_WAVE_MS
            firstWave.forEach { c ->
                val got = if (c.job.isCompleted) {
                    c.job.await()
                } else {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) emptyList()
                    else withTimeoutOrNull(remaining) { c.job.await() } ?: emptyList()
                }
                collected.add(c.rank to got)
            }
        } else {
            firstWave.forEach { c -> collected.add(c.rank to c.job.await()) }
        }
        val sitesFound = userSites?.let { TimeBox.await(it, USER_SITES_BUDGET_MS, emptyList()) }.orEmpty()

        fun merged(): List<WebSource> = sitesFound + collected.sortedBy { it.first }.flatMap { it.second }
        // LION-PATH-SPLIT: في المسار السريع لا تُطلق موجة ثانية إلا عند غياب النتائج كلياً —
        // كانت أي نتيجة ضعيفة (<4) تشغّل خمس قنوات إضافية فتُضاعف زمن جواب السؤال العادي.
        val needFallback = if (fast) dedupe(merged()).isEmpty() else dedupe(merged()).size < MIN_ENOUGH_RESULTS
        if (needFallback) {
            val rest = channels.filterNot { it.firstWave }
            rest.forEach { it.job.start() }
            rest.forEach { c -> collected.add(c.rank to c.job.await()) }
        }
        val result = balance(merged(), limit)
        // قنوات كسولة لم تُطلق (موجة احتياط لم تلزم): تُلغى كي لا ينتظرها coroutineScope.
        channels.forEach { it.job.cancel() }
        // LION-SEARCH-RESCUE: كل المحركات المحلَّلة قد تُحجب معاً (DDG anomaly، Brave 429…).
        // كان الناتج قائمة فارغة تُعرَض «لا نتائج» رغم وجود الويب. سلسلة [SearchResilience]
        // (Bing RSS ← صفحة Bing بفك تغليف ← استخلاص عام) تُعيد نتائج حقيقية في هذه الحالة وحدها،
        // فلا تُضاعف الزمن في الحالة الطبيعية.
        if (result.isEmpty()) {
            val rescue = SearchResilience.find(q, limit)
            if (rescue.sources.isNotEmpty()) return@coroutineScope rescue.sources
        }
        result
    }

    /** يقتطع [limit] نتيجة مع سقف لحصة مواقع المستخدم (origin = "site") لصالح المصادر العامة ويوتيوب. */
    internal fun balance(all: List<WebSource>, limit: Int): List<WebSource> {
        val max = limit.coerceIn(1, 20)
        val unique = dedupe(all)
        if (unique.size <= max) return unique
        val siteCap = ((max * SITES_MAX_SHARE_PERCENT) / 100).coerceAtLeast(2)
        val picked = ArrayList<WebSource>()
        val skipped = ArrayList<WebSource>()
        var siteCount = 0
        for (s in unique) {
            if (s.origin != "site") {
                picked.add(s)
            } else if (siteCount < siteCap) {
                picked.add(s)
                siteCount++
            } else {
                skipped.add(s)
            }
        }
        return (picked + skipped).take(max)
    }

    /**
     * البحث العام بلا مواقع المستخدم — يستعمله SiteRegistry لبحث «site:النطاق» عبر المحركات
     * دون أن يعود إلى نفسه (LION-TIMEBOX: كسر الاستدعاء الدائري).
     */
    suspend fun searchPublic(query: String, limit: Int = 8): List<WebSource> =
        search(query, limit, includeNews = false, includeUserSites = false)

    /**
     * بحث بمحرك محدد (google|bing|duckduckgo|yandex|yahoo|brave|mojeek)؛ "all"/فارغ = البحث الموحّد.
     * مع fast=true يُمرَّر إلى المسار العام السريع (LION-PATH-SPLIT) — محرك واحد أو المحركات
     * الأساسية بلا يوتيوب ومواقع المستخدم.
     */
    suspend fun searchEngine(engine: String, query: String, limit: Int = 8, fast: Boolean = false): List<WebSource> {
        val id = engine.trim().lowercase()
        if (id.isEmpty() || id == "all") return search(query, limit, fast = fast)
        val q = WebGrounding.buildQuery(query)
        if (q.isBlank()) return emptyList()
        val found = withContext(Dispatchers.IO) {
            runCatching {
                when (id) {
                    "bing" -> searchBingWeb(q)
                    "duckduckgo", "ddg" -> searchDuckDuckGoHtml(q).ifEmpty { searchDuckDuckGoLite(q) }
                    "brave" -> searchBrave(q)
                    else -> EngineSearch.search(id, q, limit)
                }
            }.getOrDefault(emptyList())
        }
        // محرك حجب الطلب الآلي: لا نترك المزود بلا نتائج. أولاً سلسلة الاستجابة (Bing RSS…)،
        // ثم البحث الموحّد. سابقاً كان المحرك المحجوب يعني «صفر نتائج» نهائياً.
        if (found.isNotEmpty()) return found.take(limit.coerceIn(1, 20))
        val rescue = runCatching { SearchResilience.find(q, limit) }.getOrDefault(SearchResilience.Found(emptyList(), "none"))
        if (rescue.sources.isNotEmpty()) return rescue.sources
        return search(query, limit, fast = fast).take(limit.coerceIn(1, 20))
    }

    /**
     * أخبار من خلاصات RSS العالمية. مع fast=true (المسار العام): بلا مواقع المستخدم —
     * خلاصات الأخبار الأساسية تكفي ولا تُضاف 8 ثوانٍ انتظار مواقع بطيئة (LION-PATH-SPLIT).
     */
    suspend fun searchNews(
        query: String,
        limit: Int = 8,
        category: String = "",
        fast: Boolean = false
    ): List<WebSource> = coroutineScope {
        val q = WebGrounding.buildQuery(query)
        val lang = if (q.any { it in '\u0600'..'\u06FF' }) "ar" else "en"
        val effective = q.ifBlank { if (lang == "ar") "أخبار اليوم" else "world news" }

        val googleRss = async(Dispatchers.IO) { runCatching { searchGoogleRss(effective, lang) }.getOrDefault(emptyList()) }
        val bingNewsRss = async(Dispatchers.IO) { runCatching { searchBingNewsRss(effective) }.getOrDefault(emptyList()) }
        val webNews = async(Dispatchers.IO) { runCatching { WebNews.search(effective) }.getOrDefault(emptyList()) }
        // LION-PATH-SPLIT: NewsHub (حتى 9 ثوانٍ لعدة خلاصات) خارج المسار العام — خلاصات
        // الأخبار الأساسية (Google/Bing RSS + WebNews) تكفي الجواب السريع.
        val hub = async(Dispatchers.IO) {
            if (fast) emptyList()
            else runCatching { NewsHub.search(effective, category, limit) }.getOrDefault(emptyList())
        }
        // مواقع المستخدم المفعّلة أولاً هنا أيضاً (أخبار/سياسة/رياضة…) ثم مصادر الأخبار العامة،
        // بميزانية زمنية (LION-TIMEBOX) كي لا يعلّق موقع بطيء جواب الأخبار.
        val sitesFound: List<WebSource> = if (fast) {
            emptyList()
        } else {
            val userSites = TimeBox.start(emptyList<WebSource>()) {
                SiteRegistry.sources(effective, category.ifBlank { SiteRegistry.guessCategory(effective) })
            }
            TimeBox.await(userSites, USER_SITES_BUDGET_MS, emptyList())
        }
        // خلاصات المجال المحدد أولاً (تقنية/علوم/برمجة…) ثم الأخبار العامة.
        val news = dedupe(sitesFound + hub.await() + googleRss.await() + bingNewsRss.await() + webNews.await())
            .take(limit.coerceIn(1, 15))
        // أخبار فارغة (خلاصة ساقطة/شبكة): سلسلة الاستجابة تُغطّي بدل «لا أخبار».
        if (news.isEmpty()) return@coroutineScope SearchResilience.find(effective, limit).sources
        news
    }

    private fun searchGoogleRss(query: String, lang: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val hl = if (lang == "ar") "ar&gl=SA&ceid=SA:ar" else "en-US&gl=US&ceid=US:en"
        val xml = fetchText("https://news.google.com/rss/search?q=$enc&hl=$hl") ?: return emptyList()
        return parseRssItems(xml, 5)
    }

    private fun searchBingNewsRss(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val xml = fetchText("https://www.bing.com/news/search?q=$enc&format=rss") ?: return emptyList()
        return parseRssItems(xml, 5)
    }

    /** Bing ويب — internal ليستفيد منه WebGrounding كاحتياط حين يُحجب DuckDuckGo (403/مهلة). */
    internal fun searchBingWeb(query: String, max: Int = 4): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val html = fetchText("https://www.bing.com/search?q=$enc&count=${(max * 2).coerceAtLeast(6)}") ?: return emptyList()
        // LION-SEARCH-RESILIENCE: الروابط في صفحة Bing اليوم مغلَّفة بـ bing.com/ck/a?…&u=a1<base64>،
        // وكان المحلل يأخذ href الخام فيُخرج روابط إحالة لا مواقع — «نتائج موجودة لا تُفتح».
        // المحلل الجديد في [SearchResilience] يفكّ التغليف ويستخرج العنوان الحقيقي.
        return SearchResilience.parseBingHtml(html, max)
    }

    private fun searchDuckDuckGoHtml(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val html = fetchText("https://html.duckduckgo.com/html/?q=$enc") ?: return emptyList()
        val linkRegex = Regex(
            """<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val snippetRegex = Regex(
            """<a[^>]*class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val links = linkRegex.findAll(html).take(5).toList()
        val snippets = snippetRegex.findAll(html).take(5).toList()
        return links.mapIndexedNotNull { idx, m ->
            val rawUrl = m.groupValues[1]
            val url = unwrapDdgUrl(rawUrl)
            val title = stripHtml(m.groupValues[2])
            val snippet = snippets.getOrNull(idx)?.let { stripHtml(it.groupValues[1]) }.orEmpty()
            if (url.startsWith("http") && title.isNotBlank()) WebSource(title, url, snippet.take(360)) else null
        }
    }

    private fun searchDuckDuckGoLite(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val html = fetchText("https://lite.duckduckgo.com/lite/?q=$enc") ?: return emptyList()
        val linkRegex = Regex(
            """<a[^>]*class="result-link"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        return linkRegex.findAll(html).take(4).mapNotNull { m ->
            val url = unwrapDdgUrl(m.groupValues[1])
            val title = stripHtml(m.groupValues[2])
            if (url.startsWith("http") && title.isNotBlank()) WebSource(title, url, "") else null
        }.toList()
    }

    private fun searchDuckDuckGoInstant(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val json = fetchText("https://api.duckduckgo.com/?q=$enc&format=json&no_html=1&skip_disambig=1")
            ?: return emptyList()
        val obj = JSONObject(json)
        val out = mutableListOf<WebSource>()
        val abstractText = obj.optString("AbstractText").trim()
        val abstractUrl = obj.optString("AbstractURL").trim()
        val heading = obj.optString("Heading").trim()
        if (abstractText.isNotBlank() && abstractUrl.startsWith("http")) {
            out += WebSource(heading.ifBlank { query }, abstractUrl, abstractText.take(400))
        }
        val related = obj.optJSONArray("RelatedTopics")
        if (related != null) {
            for (i in 0 until minOf(related.length(), 3)) {
                val item = related.optJSONObject(i) ?: continue
                val text = item.optString("Text").trim()
                val url = item.optString("FirstURL").trim()
                if (text.isNotBlank() && url.startsWith("http")) {
                    out += WebSource(text.take(80), url, text.take(320))
                }
            }
        }
        return out
    }

    private fun searchBrave(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val html = fetchText("https://search.brave.com/search?q=$enc&source=web") ?: return emptyList()
        val linkRegex = Regex(
            """<a[^>]*href="(https?://[^"]+)"[^>]*class="[^"]*heading-serpresult[^"]*"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        return linkRegex.findAll(html).take(4).mapNotNull { m ->
            val url = m.groupValues[1].trim()
            val title = stripHtml(m.groupValues[2])
            if (title.isNotBlank() && !url.contains("brave.com")) WebSource(title, url, "") else null
        }.toList()
    }

    private fun searchWikipedia(query: String, lang: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val url = "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$enc&srlimit=2&format=json&utf8=1"
        val json = fetchText(url) ?: return emptyList()
        val arr = JSONObject(json).optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        val out = mutableListOf<WebSource>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("title").trim()
            val snippet = stripHtml(item.optString("snippet"))
            if (title.isNotBlank()) {
                val pageUrl = "https://$lang.wikipedia.org/wiki/${URLEncoder.encode(title.replace(" ", "_"), "UTF-8")}"
                out += WebSource(title, pageUrl, snippet.take(360))
            }
        }
        return out
    }

    private fun searchReddit(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val json = fetchText("https://www.reddit.com/search.json?q=$enc&limit=4&sort=relevance") ?: return emptyList()
        val children = JSONObject(json).optJSONObject("data")?.optJSONArray("children") ?: return emptyList()
        val out = mutableListOf<WebSource>()
        for (i in 0 until children.length()) {
            val data = children.optJSONObject(i)?.optJSONObject("data") ?: continue
            val title = data.optString("title").trim()
            val permalink = data.optString("permalink").trim()
            val selftext = data.optString("selftext").trim()
            if (title.isNotBlank() && permalink.isNotBlank()) {
                out += WebSource(title, "https://www.reddit.com$permalink", selftext.take(300))
            }
        }
        return out
    }

    private fun searchHackerNews(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val json = fetchText("https://hn.algolia.com/api/v1/search?query=$enc&hitsPerPage=4") ?: return emptyList()
        val hits = JSONObject(json).optJSONArray("hits") ?: return emptyList()
        val out = mutableListOf<WebSource>()
        for (i in 0 until hits.length()) {
            val hit = hits.optJSONObject(i) ?: continue
            val title = hit.optString("title").trim()
            val url = hit.optString("url").trim().ifBlank {
                val id = hit.optString("objectID").trim()
                if (id.isNotBlank()) "https://news.ycombinator.com/item?id=$id" else ""
            }
            if (title.isNotBlank() && url.startsWith("http")) {
                out += WebSource(title, url, "")
            }
        }
        return out
    }

    private fun searchStackOverflow(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val json = fetchText(
            "https://api.stackexchange.com/2.3/search/advanced?order=desc&sort=relevance&site=stackoverflow&pagesize=3&q=$enc"
        ) ?: return emptyList()
        val items = JSONObject(json).optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<WebSource>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val title = stripHtml(item.optString("title"))
            val link = item.optString("link").trim()
            if (title.isNotBlank() && link.startsWith("http")) {
                out += WebSource(title, link, "")
            }
        }
        return out
    }

    private fun searchGitHub(query: String): List<WebSource> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val json = fetchText("https://api.github.com/search/repositories?q=$enc&sort=stars&per_page=3") ?: return emptyList()
        val items = JSONObject(json).optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<WebSource>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val name = item.optString("full_name").trim()
            val url = item.optString("html_url").trim()
            val desc = item.optString("description").trim()
            if (name.isNotBlank() && url.startsWith("http")) {
                out += WebSource(name, url, desc.take(300))
            }
        }
        return out
    }

    private fun parseRssItems(xml: String, max: Int): List<WebSource> {
        val itemRegex = Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val titleRegex = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val linkRegex = Regex("<link>(.*?)</link>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val descRegex = Regex("<description>(.*?)</description>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        return itemRegex.findAll(xml).take(max).mapNotNull { m ->
            val block = m.groupValues[1]
            val title = stripHtml(cdata(titleRegex.find(block)?.groupValues?.get(1).orEmpty()))
            val link = cdata(linkRegex.find(block)?.groupValues?.get(1).orEmpty()).trim()
            val desc = stripHtml(cdata(descRegex.find(block)?.groupValues?.get(1).orEmpty()))
            if (title.isNotBlank() && link.startsWith("http")) {
                WebSource(title, link, desc.take(320))
            } else {
                null
            }
        }.toList()
    }

    private fun cdata(s: String): String =
        s.replace("<![CDATA[", "").replace("]]>", "").trim()

    private fun stripHtml(s: String): String =
        s.replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun unwrapDdgUrl(raw: String): String {
        val idx = raw.indexOf("uddg=")
        if (idx >= 0) {
            val enc = raw.substring(idx + 5).substringBefore("&")
            return runCatching { URLDecoder.decode(enc, "UTF-8") }.getOrDefault(raw)
        }
        return if (raw.startsWith("//")) "https:$raw" else raw
    }

    private fun dedupe(sources: List<WebSource>): List<WebSource> {
        val seen = HashSet<String>()
        val out = mutableListOf<WebSource>()
        for (s in sources) {
            val key = s.url.trim().trimEnd('/').lowercase()
            if (key.isNotBlank() && seen.add(key)) {
                out += s
            }
        }
        return out
    }

    private fun fetchText(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json,application/xml,text/html,*/*;q=0.8")
            }
            val code = conn.responseCode
            if (code !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
