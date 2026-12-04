package com.lion.ai.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * حزمة البحث المعرفي لأجل Lion-1 وكل المزودات — «مكتبة + مراكز بحث» داخل التطبيق.
 *
 * لماذا: التأريض الحالي (WebGrounding) يغطي ويكيبيديا والبحث العام وGitHub وStack Overflow،
 * لكن السؤال العلمي/الأكاديمي — «أوراق، دراسات، كتب، مراجع، حقائق موثقة» — كان يعود من نفس
 * محركات الويب العامة بجودة أقل من المصادر المتخصصة. هذه الحزمة تستدعي **واجهات مجانية بلا
 * مفتاح** للمصادر العلمية مباشرة:
 *
 *  - arXiv (export.arxiv.org) — أوراق العلوم والرياضيات والحوسبة.
 *  - Semantic Scholar (api.semanticscholar.org) — أوراق متعددة التخصصات مع السنة والمؤلفين.
 *  - Crossref (api.crossref.org) — الأعمال المنشورة مع DOI.
 *  - Open Library (openlibrary.org) — كتب ومؤلفون وسنوات النشر.
 *  - Wikidata (wikidata.org) — حقائق ومنهيات قصيرة موثقة.
 *
 * التصميم: الدوال المحلِّلة (parse*) نقية تعمل على JVM للاختبار بلا شبكة، والدوال الشبكية
 * كلها بـ runCatching فلا تفشل الأداة لأن مصدراً واحداً توقف. لا أسماء مزودات في النتائج،
 * وكل نتيجة تحمل رابطها الأصلي ليستشهد بها النموذج في رده.
 */
object ResearchKit {

    /** نتيجة بحث واحدة موحّدة من أي مصدر. */
    data class Hit(
        val title: String,
        val url: String,
        val snippet: String = "",
        val authors: String = "",
        val year: String = "",
        val source: String = ""
    )

    /** المصادر المدعومة — أسماء قصيرة تُقبل في حقل source. */
    val SOURCES = listOf("auto", "arxiv", "scholar", "crossref", "books", "wikidata")

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 12_000
    private const val MAX_PER_SOURCE = 8
    private const val SNIPPET_CHARS = 380
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) LionAI/1.6 (research; mailto:lion@localhost)"

    /**
     * كلمات تدل على طلب علمي/أكاديمي (عربي وإنجليزي) — تُقاس على النص بعد تطبيع TextNorm.
     * تستخدمها: (أ) حقل source=auto لاختيار المصادر، (ب) WebGrounding لتضيف الأوراق تلقائياً.
     */
    private val ACADEMIC_WORDS = Regex(
        "ورقه|ورقة|اوراق|بحث علمي|دراسه|دراسة|دراسات|مقاله علميه|مجله|دوريه|مرجع|مراجع|مؤلف|مؤلفين|ملخص|منهجيه|" +
            "نظريه|فرضيه|تجربه علميه|رساله ماجستير|رساله دكتوراه|جامعه|" +
            "paper|papers|arxiv|journal|doi|abstract|study|studies|research article|" +
            "thesis|dissertation|peer reviewed|citation|bibliography|preprint"
    )

    /** هل الاستعلام يطلب مصادر علمية؟ (نقي للاختبار) */
    fun looksAcademic(normalizedQuery: String): Boolean = ACADEMIC_WORDS.containsMatchIn(normalizedQuery)

    /**
     * ترتيب المصادر لحقل source. auto يوزع: علمي ← أوراق أولاً؛ غير علمي ← كتب وحقائق.
     * نقي للاختبار بلا شبكة.
     */
    fun pickSources(source: String, normalizedQuery: String): List<String> {
        val s = source.trim().lowercase()
        if (s in SOURCES && s != "auto") return listOf(s)
        val academic = looksAcademic(normalizedQuery)
        return if (academic) {
            // arXiv وCrossref مستقران بلا تقييد معدل فعلي؛ scholar غني لكنه يُقيَّد أحياناً
            // فيثبت آخراً (فراغه يُتجاهل تلقائياً وبقية المصادر تكفي).
            listOf("arxiv", "crossref", "scholar")
        } else {
            listOf("books", "wikidata", "scholar")
        }
    }

    /** نقطة الدخول للأداة. تعيد نصاً عربياً منسقاً جاهزاً للنموذج والمستخدم. */
    suspend fun search(query: String, source: String = "auto", limit: Int = 5, lang: String = ""): String {
        val q = query.trim()
        if (q.isBlank()) return "❌ حدّد query: موضوع البحث أو السؤال العلمي."
        val max = limit.coerceIn(1, MAX_PER_SOURCE)
        val language = if (lang.isNotBlank()) lang else if (q.any { it in '\u0600'..'\u06FF' }) "ar" else "en"
        val chosen = pickSources(source, q)
        val perSource = if (chosen.size > 1) (max / chosen.size).coerceAtLeast(2) else max

        val groups = coroutineScope {
            chosen.map { src ->
                async(Dispatchers.IO) {
                    runCatching { fetch(src, q, perSource, language) }
                        .getOrDefault(emptyList())
                }
            }.awaitAll().filter { it.isNotEmpty() }
        }

        if (groups.isEmpty()) {
            return "لا نتائج من المصادر العلمية الآن. جرّب كلمات أقل تخصصاً أو أعد المحاولة بعد قليل " +
                "(بعض المصادر تقيّد المعدل مؤقتاً)."
        }
        return render(q, groups, max)
    }

    /** استدعاء شبكي لمصدر واحد. */
    private suspend fun fetch(source: String, q: String, limit: Int, lang: String): List<Hit> =
        withContext(Dispatchers.IO) {
            when (source) {
                "arxiv" -> parseArxiv(httpGet(arxivUrl(q, limit)), limit)
                "scholar" -> parseScholar(httpGet(scholarUrl(q, limit)), limit)
                "crossref" -> parseCrossref(httpGet(crossrefUrl(q, limit)), limit)
                "books" -> parseBooks(httpGet(booksUrl(q, limit)), limit)
                "wikidata" -> parseWikidata(httpGet(wikidataUrl(q, lang, limit)), lang, limit)
                else -> emptyList()
            }
        }

    /** مصادر أوراق مختصرة لصيغة WebSource — تستخدمها WebGrounding في التأريض التلقائي. */
    suspend fun webSources(query: String, limit: Int = 4): List<WebSource> = coroutineScope {
        val a = async(Dispatchers.IO) {
            runCatching { parseArxiv(httpGet(arxivUrl(query, limit)), limit) }.getOrDefault(emptyList())
        }
        val b = async(Dispatchers.IO) {
            runCatching { parseScholar(httpGet(scholarUrl(query, limit)), limit) }.getOrDefault(emptyList())
        }
        (a.await() + b.await()).map { hit ->
            WebSource(hit.title, hit.url, listOf(hit.year, hit.authors, hit.snippet).filter { it.isNotBlank() }.joinToString(" · "))
        }
    }

    // ─────────────────────────── روابط الواجهات ───────────────────────────

    internal fun arxivUrl(q: String, limit: Int): String =
        "https://export.arxiv.org/api/query?search_query=" + encode("all:" + q) +
            "&start=0&max_results=" + limit + "&sortBy=relevance"

    internal fun scholarUrl(q: String, limit: Int): String =
        "https://api.semanticscholar.org/graph/v1/paper/search?query=" + encode(q) +
            "&limit=" + limit + "&fields=title,authors,year,url,abstract,externalIds"

    internal fun crossrefUrl(q: String, limit: Int): String =
        "https://api.crossref.org/works?query=" + encode(q) + "&rows=" + limit

    internal fun booksUrl(q: String, limit: Int): String =
        "https://openlibrary.org/search.json?q=" + encode(q) + "&limit=" + limit +
            "&fields=title,author_name,first_publish_year,key"

    internal fun wikidataUrl(q: String, lang: String, limit: Int): String =
        "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=" + encode(q) +
            "&language=" + lang + "&uselang=" + lang + "&format=json&limit=" + limit

    // ─────────────────────────── المحلِّلات (نقية) ───────────────────────────

    /** Atom XML من arXiv: قسم إلى <entry> واستخرج الحقول بين الوسوم. */
    internal fun parseArxiv(atom: String, limit: Int): List<Hit> {
        if (!atom.contains("<entry>")) return emptyList()
        val entries = atom.split("<entry>").drop(1)
        return entries.take(limit).mapNotNull { body ->
            val title = xmlText(firstTag(body, "title"))
            if (title.isBlank()) return@mapNotNull null
            val link = firstTag(body, "id").trim()
            val summary = snippet(xmlText(firstTag(body, "summary")))
            val authors = Regex("<name>(.*?)</name>").findAll(body)
                .map { it.groupValues[1].trim() }
                .take(4)
                .joinToString(", ")
            val year = Regex("<published>(\\d{4})").find(body)?.groupValues?.get(1).orEmpty()
            Hit(title, link, summary, authors, year, "arXiv")
        }
    }

    /** Semantic Scholar: {"data":[{"title","year","authors":[{"name"}],"url","abstract"}]} */
    internal fun parseScholar(json: String, limit: Int): List<Hit> {
        val data = runCatching { JSONObject(json).optJSONArray("data") }.getOrNull() ?: return emptyList()
        return (0 until data.length()).take(limit).mapNotNull { i ->
            val item = data.optJSONObject(i) ?: return@mapNotNull null
            val title = item.optString("title").trim()
            if (title.isBlank()) return@mapNotNull null
            val authors = item.optJSONArray("authors")?.let { arr ->
                (0 until arr.length()).take(4).mapNotNull { arr.optJSONObject(it)?.optString("name") }
                    .joinToString(", ")
            }.orEmpty()
            val url = item.optString("url").ifBlank {
                val doi = item.optJSONObject("externalIds")?.optString("DOI").orEmpty()
                if (doi.isNotBlank()) "https://doi.org/$doi" else ""
            }
            Hit(title, url, snippet(item.optString("abstract")), authors,
                item.optString("year"), "Semantic Scholar")
        }
    }

    /** Crossref: {"message":{"items":[{"title":[..],"author":[{given,family}],"DOI","issued"}]}} */
    internal fun parseCrossref(json: String, limit: Int): List<Hit> {
        val items = runCatching {
            JSONObject(json).optJSONObject("message")?.optJSONArray("items")
        }.getOrNull() ?: return emptyList()
        return (0 until items.length()).take(limit).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val titleArr = item.optJSONArray("title")
            val title = titleArr?.optString(0).orEmpty().trim()
            if (title.isBlank()) return@mapNotNull null
            val doi = item.optString("DOI").trim()
            if (doi.isBlank()) return@mapNotNull null
            val authors = item.optJSONArray("author")?.let { arr ->
                (0 until arr.length()).take(4).mapNotNull { a ->
                    val p = arr.optJSONObject(a) ?: return@mapNotNull null
                    listOf(p.optString("given"), p.optString("family")).filter { it.isNotBlank() }
                        .joinToString(" ")
                }.joinToString(", ")
            }.orEmpty()
            val year = item.optJSONObject("issued")?.optJSONArray("date-parts")
                ?.optJSONArray(0)?.optString(0).orEmpty()
            Hit(title, "https://doi.org/$doi", snippet(xmlText(item.optString("abstract"))), authors, year, "Crossref")
        }
    }

    /** Open Library: {"docs":[{"title","author_name":[..],"first_publish_year","key"}]} */
    internal fun parseBooks(json: String, limit: Int): List<Hit> {
        val docs = runCatching { JSONObject(json).optJSONArray("docs") }.getOrNull() ?: return emptyList()
        return (0 until docs.length()).take(limit).mapNotNull { i ->
            val doc = docs.optJSONObject(i) ?: return@mapNotNull null
            val title = doc.optString("title").trim()
            if (title.isBlank()) return@mapNotNull null
            val key = doc.optString("key").trim()
            val authors = doc.optJSONArray("author_name")?.let { arr ->
                (0 until arr.length()).take(3).mapNotNull { arr.optString(it) }.joinToString(", ")
            }.orEmpty()
            Hit(
                title,
                if (key.isNotBlank()) "https://openlibrary.org$key" else "https://openlibrary.org/search?q=" + encode(title),
                "", authors, doc.optString("first_publish_year"), "Open Library"
            )
        }
    }

    /** Wikidata: {"search":[{"id","label","description","concepturi"}]} */
    internal fun parseWikidata(json: String, lang: String, limit: Int): List<Hit> {
        val found = runCatching { JSONObject(json).optJSONArray("search") }.getOrNull() ?: return emptyList()
        return (0 until found.length()).take(limit).mapNotNull { i ->
            val item = found.optJSONObject(i) ?: return@mapNotNull null
            val label = item.optString("label").trim()
            if (label.isBlank()) return@mapNotNull null
            Hit(label, item.optString("concepturi").ifBlank {
                "https://www.wikidata.org/wiki/" + item.optString("id")
            }, snippet(item.optString("description")), "", "", "Wikidata")
        }
    }

    // ─────────────────────────── التنسيق ───────────────────────────

    /** نص نهائي: كل مجموعة مصدر تحت عنوانها، والنتائج مرقمة مع المؤلفين والسنة والرابط. */
    internal fun render(query: String, groups: List<List<Hit>>, max: Int): String = buildString {
        append("🎓 نتائج بحث معرفي عن: ").append(query).append('\n')
        var counter = 0
        groups.forEach { hits ->
            if (hits.isEmpty()) return@forEach
            append("\n— ").append(hits.first().source).append(" —\n")
            hits.take(max).forEach { hit ->
                counter++
                append(counter).append(") ").append(hit.title)
                val meta = listOf(hit.year, hit.authors).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) append("  (").append(meta).append(')')
                append('\n')
                if (hit.snippet.isNotBlank()) append("   ").append(hit.snippet).append('\n')
                if (hit.url.isNotBlank()) append("   الرابط: ").append(hit.url).append('\n')
            }
        }
    }.trim()

    // ─────────────────────────── أدوات مساعدة ───────────────────────────

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json, application/atom+xml, text/xml;q=0.9, */*;q=0.8")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream ?: return ""
            return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** أول محتوى لوسم معين (يتسامح مع سمات الوسم مثل <title type="...">). */
    internal fun firstTag(body: String, tag: String): String {
        val open = Regex("<$tag[^>]*>").find(body) ?: return ""
        val start = open.range.last + 1
        val close = body.indexOf("</$tag>", start)
        if (close < 0) return ""
        return body.substring(start, close).trim()
    }

    /** إزالة الوسوم الداخلية وفك كيانات XML — ملخصات arXiv تحمل وسوم رياضية أحياناً. */
    internal fun xmlText(raw: String): String {
        val noTags = raw.replace(Regex("<[^>]*>"), " ")
        return noTags
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    internal fun snippet(value: String): String {
        val clean = value.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= SNIPPET_CHARS) clean else clean.take(SNIPPET_CHARS).trimEnd() + "…"
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
