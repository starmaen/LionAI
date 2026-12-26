package com.lion.ai.media

import com.lion.ai.agent.TextNorm
import com.lion.ai.web.GlobalSearch
import com.lion.ai.web.SiteRegistry
import com.lion.ai.web.WebTools
import java.net.URLEncoder
import org.json.JSONObject

/**
 * LION-NAMED-PLATFORM: فهم «من موقع فيميو» ونوع الفيلم («إثارة وغموض») بدل إرسال الجملة كعنوان.
 * ديلي موشن وإنترنت أرشيف لهما واجهة بحث عامة بلا مفتاح؛ فيميو لا، فيُبحث عنه عبر محركات البحث.
 * بحث يوتيوب نفسه (MediaBrowser) لا يتغير.
 */
object PlatformSearch {

    enum class Platform(val label: String, val domain: String, val names: List<String>) {
        VIMEO("فيميو", "vimeo.com", listOf("فيميو", "فيمو", "vimeo")),
        DAILYMOTION("ديلي موشن", "dailymotion.com", listOf("ديلي موشن", "ديليموشن", "ديلي موشين", "dailymotion")),
        ARCHIVE("إنترنت أرشيف", "archive.org", listOf("انترنت ارشيف", "internet archive", "archive.org")),
        SOUNDCLOUD("ساوند كلاود", "soundcloud.com", listOf("ساوند كلاود", "soundcloud"))
    }

    private data class Genre(val stem: String, val arabic: String, val english: String)

    private val GENRES = listOf(
        Genre("اثاره", "إثارة", "thriller"), Genre("تشويق", "تشويق", "suspense"),
        Genre("غموض", "غموض", "mystery"), Genre("مغامر", "مغامرات", "adventure"),
        Genre("رعب", "رعب", "horror"), Genre("كوميد", "كوميدي", "comedy"),
        Genre("اكشن", "أكشن", "action"), Genre("دراما", "دراما", "drama"),
        Genre("رومانس", "رومانسي", "romance"), Genre("خيال علمي", "خيال علمي", "science fiction"),
        Genre("وثائقي", "وثائقي", "documentary"), Genre("جريمه", "جريمة", "crime")
    )

    private val FILLER = setOf(
        "اريد", "ابغي", "ابي", "بدي", "عايز", "هات", "هاتلي", "جيب", "جيبلي", "احضر", "اعرض", "ابحث", "دور",
        "شغل", "تشغيل", "شاهد", "اشاهد", "مشاهده", "عرض", "شوف", "لي", "عن", "من", "في", "علي", "موقع", "منصه",
        "كامل", "مترجم", "فيلم", "افلام", "فلم", "عده", "بعض", "نوع", "طيب", "ممكن", "لو", "سمحت", "فقط", "و", "او", "ان",
        "movie", "movies", "film", "films", "watch", "play", "show", "me", "from", "on", "a"
    )

    private val MOVIE = Regex("(?<![\\p{L}])(?:و|ب)?(?:ال)?(?:فيلم|فلم|افلام|movies?|films?)(?![\\p{L}])")
    private val ASK = Regex(
        "(?<![\\p{L}])(?:من|في|علي|اريد|ابغي|بدي|هات|جيب|احضر|اعرض|ابحث|دور|شغل|شاهد|شوف|play|search|find|watch|show|from|on)(?![\\p{L}])"
    )
    private val QUESTION = Regex("^(?:ما|ماذا|هل|كيف|لماذا|ليش|متي|اين|what|how|why|is|does)(?![\\p{L}])")

    private fun norm(text: String) = TextNorm.forMatch(text).lowercase().trim()

    fun named(prompt: String): Platform? {
        val n = norm(prompt)
        return Platform.values().firstOrNull { p -> p.names.any { n.contains(it) } }
    }

    /** هل الجملة طلب بحث/تشغيل من منصة مسماة (لا سؤال معرفي عنها)؟ */
    fun isPlatformRequest(prompt: String): Boolean {
        if (prompt.length > 400 || prompt.contains("http") || prompt.contains("```")) return false
        val n = norm(prompt)
        return named(prompt) != null && !QUESTION.containsMatchIn(n) && ASK.containsMatchIn(n)
    }

    /** موقع أضافه المستخدم وذكره باسمه («من موقع سيما لايت»). */
    fun namedSite(sites: List<SiteRegistry.Site>, prompt: String): SiteRegistry.Site? {
        val n = " " + norm(prompt) + " "
        return SiteRegistry.enabledSites(sites).firstOrNull { s ->
            listOf(norm(s.name), s.domain.substringBefore('.').lowercase())
                .any { it.length >= 4 && (n.contains(" $it ") || n.contains("موقع $it")) }
        }
    }

    private fun genres(prompt: String): List<Genre> = norm(prompt).let { n -> GENRES.filter { n.contains(it.stem) } }

    /** موضوع الطلب بعد حذف أفعال الطلب واسم المنصة وكلمات النوع؛ فارغ = لا عنوان محدد. */
    fun title(prompt: String, extra: String = ""): String {
        var n = norm(prompt)
        Platform.values().flatMap { it.names }.forEach { n = n.replace(it, " ") }
        if (extra.isNotBlank()) n = n.replace(norm(extra), " ")
        GENRES.filter { it.stem.contains(' ') }.forEach { n = n.replace(it.stem, " ") }
        return n.split(Regex("[^\\p{L}\\p{N}]+")).filter { word ->
            val bare = word.removePrefix("و").removePrefix("ال")
            word.length > 1 && word !in FILLER && bare !in FILLER && GENRES.none { bare.startsWith(it.stem) || word.startsWith(it.stem) }
        }.joinToString(" ")
    }

    /** طلب نوع بلا عنوان («فيلم غموض وإثارة») ← استعلام يوتيوب لأفلام كاملة؛ غير ذلك يبقى [fallback] كما هو. */
    fun youTubeQuery(prompt: String, fallback: String): String {
        val g = genres(prompt)
        if (g.isEmpty() || !MOVIE.containsMatchIn(norm(prompt)) || title(prompt).isNotBlank()) return fallback
        return "فيلم " + g.joinToString(" و") { it.arabic } + " كامل مترجم"
    }

    /** استعلام المنصات الأجنبية: النوع بالإنكليزية مع العنوان إن وُجد. */
    fun platformQuery(prompt: String, extra: String = ""): String =
        (listOf(title(prompt, extra)) + genres(prompt).map { it.english }).filter { it.isNotBlank() }.joinToString(" ")

    fun searchPage(platform: Platform, query: String): String {
        val q = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        return when (platform) {
            Platform.VIMEO -> "https://vimeo.com/search?q=$q"
            Platform.DAILYMOTION -> "https://www.dailymotion.com/search/$q/videos"
            Platform.ARCHIVE -> "https://archive.org/search?query=$q"
            Platform.SOUNDCLOUD -> SoundCloudSearch.searchUrl(query)
        }
    }

    internal fun parseDailymotion(json: String): List<MediaAutoBlock.Pick> {
        val list = runCatching { JSONObject(json).optJSONArray("list") }.getOrNull() ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val item = list.optJSONObject(i) ?: return@mapNotNull null
            val url = item.optString("url")
            if (!url.startsWith("https://www.dailymotion.com/video/")) null
            else MediaAutoBlock.Pick(item.optString("title").ifBlank { url }, url, false)
        }
    }

    internal fun parseArchive(json: String): List<MediaAutoBlock.Pick> {
        val docs = runCatching { JSONObject(json).getJSONObject("response").getJSONArray("docs") }.getOrNull()
            ?: return emptyList()
        return (0 until docs.length()).mapNotNull { i ->
            val item = docs.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("identifier")
            if (id.isBlank()) null
            else MediaAutoBlock.Pick(item.optString("title").ifBlank { id }, "https://archive.org/details/$id", false)
        }
    }

    internal fun isVimeoVideo(url: String): Boolean =
        Regex("^https?://(www\\.)?vimeo\\.com/\\d+([/?].*)?$").matches(url)

    /** نتائج من منصة واحدة. نداء شبكة: يُستدعى من IO. */
    suspend fun search(platform: Platform, query: String, movie: Boolean, limit: Int = 5): List<MediaAutoBlock.Pick> {
        if (query.isBlank()) return emptyList()
        val q = URLEncoder.encode(query, "UTF-8")
        return when (platform) {
            Platform.DAILYMOTION -> parseDailymotion(
                WebTools.fetch(
                    "https://api.dailymotion.com/videos?search=$q&fields=title,url&sort=relevance&limit=$limit" +
                        if (movie) "&longer_than=40" else "",
                    500_000, false
                ).text
            )
            Platform.ARCHIVE -> parseArchive(
                WebTools.fetch(
                    "https://archive.org/advancedsearch.php?q=" +
                        URLEncoder.encode("($query) AND mediatype:movies", "UTF-8") +
                        "&fl[]=identifier&fl[]=title&rows=$limit&output=json",
                    500_000, false
                ).text
            )
            Platform.VIMEO -> GlobalSearch.searchPublic("site:vimeo.com $query", limit * 2)
                .filter { isVimeoVideo(it.url) }.take(limit).map { MediaAutoBlock.Pick(it.title, it.url, false) }
            Platform.SOUNDCLOUD -> SoundCloudSearch.search(query).take(limit)
        }
    }
}
