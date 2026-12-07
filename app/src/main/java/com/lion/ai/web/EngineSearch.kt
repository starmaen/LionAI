package com.lion.ai.web

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * محللات نتائج محركات إضافية بلا مفاتيح: Google (النسخة الأساسية)، Yahoo، Yandex، Mojeek.
 * (Bing وDuckDuckGo وBrave لها محللاتها في [GlobalSearch]).
 *
 * محركات البحث تحجب الطلبات الآلية أحياناً (كابتشا/«حركة غير عادية»): نكتشف ذلك ونعيد قائمة فارغة
 * بدل تحليل صفحة الحظر، فيكمل المستدعي بمحرك آخر. التحليل دوال صرفة قابلة للاختبار.
 */
object EngineSearch {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 LionAI/1.8"
    private const val CONNECT_MS = 4_000
    private const val READ_MS = 6_000
    private const val MAX_BYTES = 600_000

    private val BLOCKED = Regex("(captcha|unusual traffic|are you a robot|showcaptcha|verify you are human)", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("<[^>]+>")
    private val SPACES = Regex("\\s+")

    private fun clean(s: String): String = TAGS.replace(s, " ")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
        .replace("&lt;", "<").replace("&gt;", ">")
        .let { SPACES.replace(it, " ") }.trim()

    private fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** أي محرك id مدعوم هنا؟ (غيرها تعالجه GlobalSearch أو لا يملك محللاً). */
    fun supports(id: String): Boolean = id.lowercase() in setOf("google", "yahoo", "yandex", "mojeek")

    fun search(id: String, query: String, max: Int = 6): List<WebSource> {
        val engine = SourceCatalog.engine(id) ?: return emptyList()
        if (!supports(engine.id)) return emptyList()
        val html = fetch(SourceCatalog.searchUrl(engine, query)) ?: return emptyList()
        return parse(engine.id, html, max)
    }

    internal fun parse(id: String, html: String, max: Int): List<WebSource> {
        if (html.length < 400 || BLOCKED.containsMatchIn(html.take(6_000))) return emptyList()
        val raw = when (id) {
            "google" -> parseGoogle(html)
            "yahoo" -> parseYahoo(html)
            "yandex" -> parseYandex(html)
            "mojeek" -> parseMojeek(html)
            else -> emptyList()
        }
        return raw.filter { it.url.startsWith("http") && it.title.length >= 3 && !isEngineSelf(it.url) }
            .distinctBy { it.url }.take(max)
    }

    private fun isEngineSelf(url: String): Boolean {
        val host = runCatching { URL(url).host.lowercase() }.getOrDefault("")
        return host.endsWith("google.com") || host.endsWith("yahoo.com") || host.endsWith("yandex.com") ||
            host.endsWith("yandex.ru") || host.endsWith("mojeek.com")
    }

    private val GOOGLE_LINK = Regex("<a href=\"/url\\?q=([^\"&]+)[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)

    internal fun parseGoogle(html: String): List<WebSource> =
        GOOGLE_LINK.findAll(html).map { m ->
            val title = clean(m.groupValues[2])
            WebSource(title.take(140), dec(m.groupValues[1]), "")
        }.filter { it.title.isNotBlank() }.toList()

    private val YAHOO_ITEM = Regex(
        "<h3 class=\"title\"[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>.*?(?:<p[^>]*>(.*?)</p>)?",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    internal fun parseYahoo(html: String): List<WebSource> =
        YAHOO_ITEM.findAll(html).map { m ->
            val link = m.groupValues[1].let { l ->
                val ru = Regex("/RU=([^/]+)/").find(l)?.groupValues?.get(1)
                if (ru != null) dec(ru) else l
            }
            WebSource(clean(m.groupValues[2]).take(140), link, clean(m.groupValues[3]).take(300))
        }.toList()

    private val YANDEX_ITEM = Regex(
        "<a[^>]*class=\"[^\"]*OrganicTitle-Link[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
        RegexOption.DOT_MATCHES_ALL
    )

    internal fun parseYandex(html: String): List<WebSource> =
        YANDEX_ITEM.findAll(html).map { m ->
            WebSource(clean(m.groupValues[2]).take(140), m.groupValues[1].replace("&amp;", "&"), "")
        }.toList()

    private val MOJEEK_ITEM = Regex(
        "<a class=\"title\" href=\"([^\"]+)\"[^>]*>(.*?)</a>.*?(?:<p class=\"s\">(.*?)</p>)?",
        RegexOption.DOT_MATCHES_ALL
    )

    internal fun parseMojeek(html: String): List<WebSource> =
        MOJEEK_ITEM.findAll(html).map { m ->
            WebSource(clean(m.groupValues[2]).take(140), m.groupValues[1].replace("&amp;", "&"), clean(m.groupValues[3]).take(300))
        }.toList()

    private fun fetch(url: String): String? = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_MS; readTimeout = READ_MS; instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
            setRequestProperty("Accept-Language", "ar,en;q=0.8")
        }
        if (c.responseCode !in 200..299) null
        else c.inputStream.bufferedReader().use { r ->
            val sb = StringBuilder()
            val buf = CharArray(8_192)
            while (sb.length < MAX_BYTES) {
                val n = r.read(buf)
                if (n < 0) break
                sb.append(buf, 0, n)
            }
            sb.toString()
        }
    } catch (e: Exception) {
        null
    }
}
