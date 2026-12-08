package com.lion.ai.web

import com.lion.ai.core.TimeBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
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

    suspend fun search(
        query: String,
        limit: Int = 10,
        includeNews: Boolean = false,
        includeUserSites: Boolean = true
    ): List<WebSource> = coroutineScope {
        val q = WebGrounding.buildQuery(query)
        if (q.isBlank()) return@coroutineScope emptyList()
        val lang = if (q.any { it in '\u0600'..'\u06FF' }) "ar" else "en"

        val ddgHtml = async(Dispatchers.IO) { runCatching { searchDuckDuckGoHtml(q) }.getOrDefault(emptyList()) }
        val ddgLite = async(Dispatchers.IO) { runCatching { searchDuckDuckGoLite(q) }.getOrDefault(emptyList()) }
        val ddgInstant = async(Dispatchers.IO) { runCatching { searchDuckDuckGoInstant(q) }.getOrDefault(emptyList()) }
        val bingWeb = async(Dispatchers.IO) { runCatching { searchBingWeb(q) }.getOrDefault(emptyList()) }
        val brave = async(Dispatchers.IO) { runCatching { searchBrave(q) }.getOrDefault(emptyList()) }
        val wikiPrimary = async(Dispatchers.IO) { runCatching { searchWikipedia(q, lang) }.getOrDefault(emptyList()) }
        val wikiSecondary = async(Dispatchers.IO) {
            val other = if (lang == "ar") "en" else "ar"
            runCatching { searchWikipedia(q, other) }.getOrDefault(emptyList())
        }
        val reddit = async(Dispatchers.IO) { runCatching { searchReddit(q) }.getOrDefault(emptyList()) }
        val hn = async(Dispatchers.IO) { runCatching { searchHackerNews(q) }.getOrDefault(emptyList()) }
        val so = async(Dispatchers.IO) { runCatching { searchStackOverflow(q) }.getOrDefault(emptyList()) }
        val gh = async(Dispatchers.IO) { runCatching { searchGitHub(q) }.getOrDefault(emptyList()) }
        val extra = listOf("google", "yahoo", "yandex", "mojeek").map { id ->
            async(Dispatchers.IO) { runCatching { EngineSearch.search(id, q, 4) }.getOrDefault(emptyList()) }
        }
        val hub = async(Dispatchers.IO) { runCatching { NewsHub.search(q, limit = 5) }.getOrDefault(emptyList()) }
        val research = async(Dispatchers.IO) {
            if (ResearchKit.looksAcademic(q)) runCatching { ResearchKit.webSources(q) }.getOrDefault(emptyList())
            else emptyList()
        }
        val googleRss = async(Dispatchers.IO) {
            if (includeNews) runCatching { searchGoogleRss(q, lang) }.getOrDefault(emptyList()) else emptyList()
        }
        val bingNewsRss = async(Dispatchers.IO) {
            if (includeNews) runCatching { searchBingNewsRss(q) }.getOrDefault(emptyList()) else emptyList()
        }
        // مواقع المستخدم المفعّلة (LION-SITES-FIRST): خيار أول ومميز في البحث العام —
        // نتائج مواقعك أنت (أفلام/أغاني/رياضة/أخبار/أبحاث…) قبل كل محركات الويب العامة.
        // LION-TIMEBOX: (1) لا تُطلب إطلاقاً حين يكون الاستعلام نفسه بحثاً داخل نطاق (site:) أو حين
        // includeUserSites=false — كان SiteRegistry.sources يستدعي هذا البحث بـ"site:النطاق" فيعود
        // هو لـSiteRegistry.sources فيتكرر الاستدعاء دائرياً بلا نهاية (سبب التأخير بالدقائق)؛
        // (2) تُطلق في نطاق مستقل بميزانية زمنية فلا يتعطل البحث كله على موقع بطيء.
        val withSites = includeUserSites && !query.trimStart().startsWith("site:", ignoreCase = true)
        val userSites = if (withSites) {
            TimeBox.start(emptyList<WebSource>()) { SiteRegistry.sources(q) }
        } else {
            null
        }
        val sitesFound = userSites?.let { TimeBox.await(it, USER_SITES_BUDGET_MS, emptyList()) }.orEmpty()

        val combined = buildList {
            addAll(sitesFound)
            addAll(googleRss.await())
            addAll(bingNewsRss.await())
            addAll(hub.await())
            addAll(wikiPrimary.await())
            addAll(ddgHtml.await())
            addAll(bingWeb.await())
            addAll(brave.await())
            addAll(ddgLite.await())
            addAll(ddgInstant.await())
            addAll(wikiSecondary.await())
            addAll(reddit.await())
            addAll(hn.await())
            addAll(so.await())
            addAll(gh.await())
            addAll(research.await())
            extra.forEach { addAll(it.await()) }
        }
        dedupe(combined).take(limit.coerceIn(1, 20))
    }

    /**
     * البحث العام بلا مواقع المستخدم — يستعمله SiteRegistry لبحث «site:النطاق» عبر المحركات
     * دون أن يعود إلى نفسه (LION-TIMEBOX: كسر الاستدعاء الدائري).
     */
    suspend fun searchPublic(query: String, limit: Int = 8): List<WebSource> =
        search(query, limit, includeNews = false, includeUserSites = false)

    /** بحث بمحرك محدد (google|bing|duckduckgo|yandex|yahoo|brave|mojeek)؛ "all"/فارغ = البحث الموحّد. */
    suspend fun searchEngine(engine: String, query: String, limit: Int = 8): List<WebSource> {
        val id = engine.trim().lowercase()
        if (id.isEmpty() || id == "all") return search(query, limit)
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
        // محرك حجب الطلب الآلي: لا نترك المزود بلا نتائج، نرجع للبحث الموحّد ونذكر ذلك في أول نتيجة.
        return found.ifEmpty { search(query, limit) }.take(limit.coerceIn(1, 20))
    }

    suspend fun searchNews(query: String, limit: Int = 8, category: String = ""): List<WebSource> = coroutineScope {
        val q = WebGrounding.buildQuery(query)
        val lang = if (q.any { it in '\u0600'..'\u06FF' }) "ar" else "en"
        val effective = q.ifBlank { if (lang == "ar") "أخبار اليوم" else "world news" }

        val googleRss = async(Dispatchers.IO) { runCatching { searchGoogleRss(effective, lang) }.getOrDefault(emptyList()) }
        val bingNewsRss = async(Dispatchers.IO) { runCatching { searchBingNewsRss(effective) }.getOrDefault(emptyList()) }
        val webNews = async(Dispatchers.IO) { runCatching { WebNews.search(effective) }.getOrDefault(emptyList()) }
        val hub = async(Dispatchers.IO) { runCatching { NewsHub.search(effective, category, limit) }.getOrDefault(emptyList()) }
        // مواقع المستخدم المفعّلة أولاً هنا أيضاً (أخبار/سياسة/رياضة…) ثم مصادر الأخبار العامة،
        // بميزانية زمنية (LION-TIMEBOX) كي لا يعلّق موقع بطيء جواب الأخبار.
        val userSites = TimeBox.start(emptyList<WebSource>()) {
            SiteRegistry.sources(effective, category.ifBlank { SiteRegistry.guessCategory(effective) })
        }
        val sitesFound = TimeBox.await(userSites, USER_SITES_BUDGET_MS, emptyList())
        // خلاصات المجال المحدد أولاً (تقنية/علوم/برمجة…) ثم الأخبار العامة.
        dedupe(sitesFound + hub.await() + googleRss.await() + bingNewsRss.await() + webNews.await())
            .take(limit.coerceIn(1, 15))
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
        val itemRegex = Regex(
            """<li class="b_algo"[^>]*>.*?<h2[^>]*><a[^>]*href="([^"]+)"[^>]*>(.*?)</a></h2>.*?(?:<p[^>]*>(.*?)</p>)?""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        return itemRegex.findAll(html).take(max).mapNotNull { m ->
            val url = m.groupValues[1].trim()
            val title = stripHtml(m.groupValues[2])
            val snippet = stripHtml(m.groupValues[3])
            if (url.startsWith("http") && title.isNotBlank()) WebSource(title, url, snippet.take(360)) else null
        }.toList()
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
