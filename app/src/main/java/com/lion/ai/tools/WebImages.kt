package com.lion.ai.tools

import com.lion.ai.web.WebTools
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * أداة `web_images`: روابط صور حقيقية لمزودٍ يريد عرض صورة مع خبر أو موضوع.
 *  - url: صفحة الخبر → صورة og:image/twitter:image أولاً ثم صور المقال النظيفة.
 *  - query: بحث في ويكيميديا كومنز (صور حرة بلا مفتاح).
 * تعيد أسطر ![..](..) جاهزة للصق في الرد فتظهر للمستخدم.
 */
object WebImages {
    private val JUNK = Regex("(?i)(sprite|pixel|tracking|spacer|blank|logo|icon|avatar|badge|1x1|\\.svg|\\.ico|\\.gif(\\?|$))")

    fun usable(url: String): Boolean =
        (url.startsWith("https://") || url.startsWith("http://")) && !JUNK.containsMatchIn(url)

    /** ترتيب الصور: الوسوم الاجتماعية أولاً ثم صور الصفحة، بلا مكرر ولا ضجيج. */
    fun pick(metadata: Map<String, String>, pageImages: List<String>, limit: Int = 6): List<String> {
        val social = listOf("og:image", "og:image:url", "twitter:image", "twitter:image:src")
            .mapNotNull { metadata[it] }
        return (social + pageImages).filter { usable(it) }.distinct().take(limit)
    }

    fun commonsUrl(query: String): String =
        "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=6" +
            "&gsrsearch=" + URLEncoder.encode(query, "UTF-8") + "&prop=imageinfo&iiprop=url%7Cmime&iiurlwidth=800"

    /** (عنوان، رابط) من استجابة كومنز؛ الصور النقطية فقط. */
    fun parseCommons(json: String): List<Pair<String, String>> {
        val pages = runCatching { JSONObject(json).optJSONObject("query")?.optJSONObject("pages") }.getOrNull()
            ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        val keys = pages.keys()
        while (keys.hasNext()) {
            val page = pages.optJSONObject(keys.next()) ?: continue
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            if (!info.optString("mime").startsWith("image/")) continue
            val url = info.optString("thumburl").ifBlank { info.optString("url") }
            if (url.startsWith("https://")) {
                out += page.optString("title").removePrefix("File:").substringBeforeLast('.').take(80) to url
            }
        }
        return out
    }

    private fun httpGet(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", "LionAI/1.0 (media lookup)")
        }
        return try {
            if (c.responseCode !in 200..299) "" else c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** (عنوان، رابط صورة) من صفحات أفضل نتائج البحث الموحّد (أخبار + محركات)؛ بلا اختراع روابط. */
    internal fun imagesFromSearchPages(query: String, maxPages: Int = 4): List<Pair<String, String>> {
        val results = kotlinx.coroutines.runBlocking {
            runCatching { com.lion.ai.web.GlobalSearch.search(query, 8, includeNews = true) }.getOrDefault(emptyList())
        }
        val out = ArrayList<Pair<String, String>>()
        for (r in results.filter { it.url.startsWith("http") }.take(maxPages)) {
            val page = runCatching { WebTools.fetch(r.url, withLinks = true) }.getOrNull() ?: continue
            val img = pick(page.metadata, page.images, limit = 1).firstOrNull() ?: continue
            out += (page.title.ifBlank { r.title }.take(80)) to img
        }
        return out
    }

    private fun fromPagesText(query: String, found: List<Pair<String, String>>): String =
        "صور من صفحات نتائج البحث لـ «$query» (اذكر المصدر عند العرض):\n" +
            found.joinToString("\n") { (t, u) -> "![${t.ifBlank { "صورة" }}]($u)" } + "\n\n" + HOW

    private const val HOW = "انسخ سطر ![..](..) كما هو في ردّك لتظهر الصورة للمستخدم."

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun run(args: JSONObject): String {
        val url = args.optString("url").trim()
        val query = args.optString("query").trim()
        require(url.isNotEmpty() || query.isNotEmpty()) { "حدّد url لصفحة الخبر أو query لبحث صور" }
        if (url.isNotEmpty()) {
            val page = WebTools.fetch(url, withLinks = true)
            val images = pick(page.metadata, page.images)
            if (images.isEmpty()) return "لم أجد صورة صالحة في الصفحة: $url — لا تخترع صورة؛ أخبر المستخدم أن الخبر بلا صورة متاحة."
            return "صور من ${page.finalUrl}:\n" + images.joinToString("\n") { "![${page.title.take(60).ifBlank { "صورة" }}]($it)" } + "\n\n" + HOW
        }
        val newsLike = com.lion.ai.web.WebNews.isNewsQuery(query)
        val fromPages = if (newsLike) imagesFromSearchPages(query) else emptyList()
        if (fromPages.isNotEmpty()) return fromPagesText(query, fromPages)
        val found = runCatching { parseCommons(httpGet(commonsUrl(query))) }.getOrDefault(emptyList())
        if (found.isNotEmpty()) {
            return "صور حرة (ويكيميديا كومنز) لـ «$query»:\n" +
                found.take(4).joinToString("\n") { (t, u) -> "![${t.ifBlank { "صورة" }}]($u)" } + "\n\n" + HOW
        }
        // لا صور حرة: نبحث بمحركات البحث (Google/Bing/Yandex/…) ونأخذ صورة صفحات أفضل النتائج.
        val viaEngines = if (newsLike) emptyList() else imagesFromSearchPages(query)
        if (viaEngines.isNotEmpty()) return fromPagesText(query, viaEngines)
        return "لا توجد صور لـ «$query». جرّب كلمات أخرى أو بالإنجليزية، ولا تخترع رابطاً."
    }
}
