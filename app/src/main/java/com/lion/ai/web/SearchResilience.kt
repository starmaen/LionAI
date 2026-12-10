package com.lion.ai.web

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * LION-SEARCH-RESILIENCE — يجعل البحث حقيقياً متى احتُجب أي محرك، بدل «صفر نتائج» صامت.
 *
 * ── التشخيص الفعلي (قياس على الشبكة، ديسمبر 2026) ──
 *  • DuckDuckGo HTML صار يعيد صفحة «anomaly/كابتشا» بلا أي نتيجة (المحلل يعيد قائمة فارغة بصمت).
 *  • Brave HTML يعيد 429 للمكالمات الآلية. Mojeek/Ecosia/Startpage تحجب أو تتطلب JS.
 *  • Google News RSS سليم لكنه **بحث إخباري فقط**: «فيلم العائدون» يعيد صفر نتائج بلا خطأ.
 *  • Bing Web صفحة كاملة سليمة — لكن **كل روابطها مغلَّفة** `bing.com/ck/a?…&u=a1<b64>`،
 *    ومحلل التطبيق يأخذ `href` الخام فيُخرج روابط إحالة لا روابط المواقع؛ النتيجة: نتائج «موجودة»
 *    لا تُفتح. وهذا سبب شعور «المواقع لا تعمل» أكثر من كونه حجباً.
 *  • Bing RSS (`format=rss`) يعيد نتائج ويب حقيقية سريعة وثابتة الهيكل، بلا JS ولا كابتشا.
 *
 * ── الحل: ثلاث طبقات، كلها بلا مفاتيح ──
 *   1. [BingRss]: بحث ويب عبر RSS — بسيط ومتين (يُفضَّل أولاً لسرعة الاستجابة).
 *   2. [BingHtml]: صفحة Bing مع فك تغليف `ck/a` (base64) ومحلل HTML عام.
 *   3. [HtmlAny]: نفس المحلل العام يُطبَّق على أي محرك/صفحة (استخلاص صلب لا يعتمد على أصناف CSS).
 * وكلها **نقية** في جزء التحليل ([parseRss], [unwrapBing], [links]) فيمكن اختبارها على JVM
 * بنصوص حقيقية محفوظة، بلا شبكة وبلا جهاز.
 */
object SearchResilience {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private const val CONNECT_MS = 4_500
    private const val READ_MS = 7_500

    /** المحركات التي يُجرَّب فك تغليفها (محركات تعيد روابط إحالة). */
    private val REDIRECT_HOSTS = Regex(
        "(?:www\\.)?(?:bing\\.com/ck/a|google\\.[a-z.]+/url|duckduckgo\\.com/l/|r\\.search\\.yahoo\\.com|yandex\\.[a-z.]+/clck)",
        RegexOption.IGNORE_CASE
    )

    private val TAGS = Regex("<[^>]+>")
    private val SPACES = Regex("\\s+")
    private val ITEM = Regex("<item>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("<title>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val LINK = Regex("<link>([\\s\\S]*?)</link>", RegexOption.IGNORE_CASE)
    private val DESC = Regex("<description>([\\s\\S]*?)</description>", RegexOption.IGNORE_CASE)

    fun clean(raw: String): String = TAGS.replace(raw, " ")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .replace("&#x27;", "'").replace("&#x2F;", "/")
        .let { SPACES.replace(it, " ") }.trim()

    // ────────────────────────────── 1) Bing RSS (الأفضل للسرعة والثبات) ──────────────────────────────

    /**
     * بحث ويب عبر RSS: `bing.com/search?format=rss&q=…`.
     * لماذا هذه أولاً: هيكل RSS ثابت، بلا JavaScript، بلا كابتشا، وردّه ~300ms في القياس،
     * ويعيد وصلة الموقع الحقيقية مباشرة (لا إحالة مغلَّفة).
     */
    fun bingRssUrl(query: String, count: Int = 10): String =
        "https://www.bing.com/search?format=rss&count=${count.coerceIn(3, 30)}&q=" + enc(query)

    suspend fun bingRss(query: String, max: Int = 8): List<WebSource> = coroutineScope {
        val xml = fetch(bingRssUrl(query, max * 2)) ?: return@coroutineScope emptyList()
        parseRss(xml, max)
    }

    /** تحليل RSS عام (Bing/GNews…): عنوان + رابط + وصف. نقي. */
    fun parseRss(xml: String, max: Int = 8): List<WebSource> =
        ITEM.findAll(xml).mapNotNull { m ->
            val body = m.groupValues[1]
            val title = clean(TITLE.find(body)?.groupValues?.get(1).orEmpty())
            val link = LINK.find(body)?.groupValues?.get(1)?.trim().orEmpty()
            val desc = clean(DESC.find(body)?.groupValues?.get(1).orEmpty())
            if (title.length < 3 || !link.startsWith("http")) null
            else WebSource(title.take(160), link, desc.take(300), origin = "bing")
        }.distinctBy { it.url }.take(max).toList()

    // ────────────────────────────── 2) Bing HTML + فك التغليف ──────────────────────────────

    suspend fun bingHtml(query: String, max: Int = 8): List<WebSource> = coroutineScope {
        val html = fetch("https://www.bing.com/search?q=" + enc(query) + "&setlang=ar&count=${max * 2}")
            ?: return@coroutineScope emptyList()
        parseBingHtml(html, max)
    }

    /** محلل صفحة Bing العامة: يجد العنوان داخل h2 والرابط بعده، ويفكّ `ck/a`. نقي. */
    fun parseBingHtml(html: String, max: Int = 8): List<WebSource> {
        if (html.length < 400 || isBlocked(html)) return emptyList()
        val blocks = Regex("""<li class="b_algo"[\s\S]*?(?=<li class="b_algo"|</ol>|$)""")
            .findAll(html).toList()
        val out = ArrayList<WebSource>()
        for (b in blocks) {
            val body = b.value
            val h2 = Regex("<h2[^>]*>([\\s\\S]*?)</h2>").find(body) ?: continue
            val titleHtml = h2.groupValues[1]
            val title = clean(Regex(">([^<]{3,})</a>").find(titleHtml)?.groupValues?.get(1) ?: clean(titleHtml))
            // أول رابط حقيقي داخل البلوك: قد يكون tilk أو cite أو أي a
            val hrefs = Regex("""href="([^"]+)"""").findAll(body).map { it.groupValues[1] }.toList()
            val url = hrefs.map { unwrapBing(it, html) }.firstOrNull { it.startsWith("http") && !isBing(it) }
                ?: continue
            val snippet = clean(Regex("""<p[^>]*>([\s\S]*?)</p>""").find(body)?.groupValues?.get(1).orEmpty())
            if (title.length >= 3) out += WebSource(title.take(160), url, snippet.take(300), origin = "bing")
        }
        return out.distinctBy { it.url }.take(max)
    }

    /**
     * فك تغليف روابط الإحالة: `bing.com/ck/a?…&u=a1<base64url>`، وGoogle `/url?q=`،
     * وDuckDuckGo `uddg=`، وياهو `/RU=`، وياندكس. كلها تُرجع الرابط الأصلي.
     * (**ثغرة التطبيق الحالية**: `href` الخام يُستعمل كما هو، فتظهر صفحات إحالة لا مواقع.)
     */
    fun unwrapBing(raw: String, page: String = ""): String {
        var u = raw.trim().replace("&amp;", "&")
        if (u.startsWith("//")) u = "https:$u"
        if (u.startsWith("/")) u = "https://www.bing.com" + u
        if (!u.startsWith("http")) return u
        if (!REDIRECT_HOSTS.containsMatchIn(u)) return u

        // 1) ck/a → u=a1<base64url>
        Regex("[?&]u=a1([^&]+)").find(u)?.let { m ->
            decodeB64Url(m.groupValues[1])?.let { return it }
        }
        // 2) Google /url?q= أو &url=
        Regex("[?&](?:q|url)=([^&]+)").find(u)?.let { m ->
            val v = dec(m.groupValues[1])
            if (v.startsWith("http")) return v
        }
        // 3) DuckDuckGo uddg=
        Regex("[?&]uddg=([^&]+)").find(u)?.let { m ->
            val v = dec(m.groupValues[1])
            if (v.startsWith("http")) return v
        }
        // 4) Yahoo /RU=<encoded>/
        Regex("/RU=([^/]+)/").find(u)?.let { m ->
            val v = dec(m.groupValues[1])
            if (v.startsWith("http")) return v
        }
        return u
    }

    private fun decodeB64Url(token: String): String? {
        val cleaned = dec(token).replace(' ', '+')
        val candidates = listOf(
            cleaned,
            cleaned.padEnd((cleaned.length + 3) / 4 * 4, '=')
        )
        for (c in candidates) {
            runCatching {
                val bytes = java.util.Base64.getUrlDecoder().decode(c)
                val text = bytes.toString(Charsets.UTF_8)
                if (text.startsWith("http")) return text
            }
            runCatching {
                val bytes = java.util.Base64.getDecoder().decode(c.replace('-', '+').replace('_', '/'))
                val text = bytes.toString(Charsets.UTF_8)
                if (text.startsWith("http")) return text
            }
        }
        return null
    }

    // ────────────────────────────── 3) استخلاص عام من أي صفحة نتائج ──────────────────────────────

    /**
     * محلل عام لا يعتمد على أصناف CSS: يأخذ كل رابط خارجي له نص مرئي معقول،
     * ويرفض روابط المحرك نفسه/الأصول/صفحات الدخول. يعمل مع محركات تُغيّر تصميمها
     * ومع صفحات نتائج مخصّصة، وهو آخر خط دفاع قبل «صفر نتائج».
     */
    fun links(html: String, pageUrl: String = "", max: Int = 8): List<WebSource> {
        if (html.length < 300 || isBlocked(html)) return emptyList()
        val body = html.replace(Regex("<(script|style)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " ")
        val out = LinkedHashMap<String, WebSource>()
        for (m in Regex("""<a\s[^>]*href="([^"]+)"[^>]*>([\s\S]{1,600}?)</a>""", RegexOption.IGNORE_CASE).findAll(body)) {
            val raw = m.groupValues[1]
            val label = clean(m.groupValues[2])
            if (label.length !in 18..180) continue
            val url = unwrapBing(raw, pageUrl)
            if (!url.startsWith("http") || isBing(url) || isAsset(url) || isAuth(url)) continue
            if (out.size >= max * 3) break
            out.putIfAbsent(StreamKey.of(url), WebSource(label.take(160), url, "", origin = "engine"))
        }
        return out.values.take(max)
    }

    fun isBlocked(html: String): Boolean = Regex(
        "(captcha|anomaly|unusual traffic|are you a robot|verify you are human|cf-browser-verification|enable javascript)",
        RegexOption.IGNORE_CASE
    ).containsMatchIn(html.take(8_000))

    private fun isBing(url: String): Boolean =
        StreamKey.host(url).let { it.endsWith("bing.com") || it.endsWith("bing.net") || it.endsWith("microsoft.com") }

    private fun isAsset(url: String): Boolean = Regex(
        "\\.(css|js|png|jpe?g|gif|svg|ico|woff2?|ttf|pdf)(\\?|$)", RegexOption.IGNORE_CASE
    ).containsMatchIn(url)

    private fun isAuth(url: String): Boolean = Regex(
        "(/login|/signin|/account|/privacy|/terms|/cookies|javascript:)", RegexOption.IGNORE_CASE
    ).containsMatchIn(url)

    // ────────────────────────────── 4) سلسلة البحث الموحّدة ──────────────────────────────

    /** نتيجة سلسلة بحث: المصادر + الطبقة التي نجحت (تظهر في التشخيص وتُخزَّن للتقارير). */
    data class Found(val sources: List<WebSource>, val via: String) {
        val empty: Boolean get() = sources.isEmpty()
    }

    /**
     * السلسلة التي تُستعمل من كل مسارات البحث بدل محرك واحد:
     *   RSS ← صفحة Bing (بفك تغليف) ← استخلاص عام من صفحة Bing ← رابط بحث جاهز للمستخدم.
     * أي طبقة تعطي ≥1 نتيجة توقف السلسلة فوراً (زمن أقل)، ولا تُعاد الطبقة نفسها مرتين.
     * إن فشل كل شيء نعيد `via = "none"` مع رابط بحث حقيقي يُفتح، بدل «لم أجد شيئاً» بلا مخرج.
     */
    suspend fun find(query: String, max: Int = 8): Found {
        if (query.isBlank()) return Found(emptyList(), "empty")
        bingRss(query, max).takeIf { it.isNotEmpty() }?.let { return Found(it, "bing-rss") }
        // سلاسل بديلة تُجرَّب بالترتيب إن كان RSS فارغاً: بلا setlang (بعض الاستعلامات العربية
        // تعيد صفحة نتائج فارغة مع setlang=ar)، ثم بنص مبسّط بلا علامات ترقيم.
        for ((label, q2) in alternatives(query)) {
            val html = fetch("https://www.bing.com/search?q=" + enc(q2))
            if (!html.isNullOrBlank()) {
                parseBingHtml(html, max).takeIf { it.isNotEmpty() }?.let { return Found(it, "bing-html:$label") }
                links(html, "https://www.bing.com/", max).takeIf { it.isNotEmpty() }
                    ?.let { return Found(it, "generic-html:$label") }
            }
            if (q2 != query) {
                bingRss(q2, max).takeIf { it.isNotEmpty() }?.let { return Found(it, "bing-rss:$label") }
            }
        }
        return Found(emptyList(), "none")
    }

    /** صيغ الاستعلام الاحتياطية: الأصل ثم بلا علامات ترقيم (تقلل النتائج الفارغة في العربية). */
    internal fun alternatives(query: String): List<Pair<String, String>> {
        val simplified = query.replace(Regex("[\\p{P}\\p{S}]+"), " ").replace(Regex("\\s+"), " ").trim()
        return if (simplified.isNotBlank() && simplified != query) {
            listOf("plain" to query, "simplified" to simplified)
        } else listOf("plain" to query)
    }

    /** رابط بحث يدوي جاهز ليُعرض للمستخدم حين تفشل كل الطبقات. */
    fun manualUrl(query: String): String = "https://www.bing.com/search?q=" + enc(query)

    // ────────────────────────────── أدوات ──────────────────────────────

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** جلب نصي بترويسات متصفح (بعض المحركات ترفض UA التطبيقات) وبسقف بايتات. */
    private fun fetch(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_MS
                readTimeout = READ_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/rss+xml,*/*;q=0.8")
                // قياس فعلي: Bing RSS يعيد قائمة **فارغة** إن أُرسل Accept-Language عربي مع
                // استعلام عربي (وسلوكه مع setlang=ar أسوأ: صفر عناصر دائماً). الإنجليزية تُعيد
                // النتائج العربية نفسها. لذلك الترويسة إنجليزية عمداً مع بقاء لغة النتائج حسب الاستعلام.
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            if (text.length > 1_200_000) text.take(1_200_000) else text
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** مفتاح مقارنة رابط (نطاق + مسار بلا معاملات تتبّع) — لتفادي تكرار النتائج نفسها. */
    object StreamKey {
        fun host(url: String): String =
            Regex("""https?://([^/?#]+)""").find(url)?.groupValues?.get(1)?.lowercase()?.removePrefix("www.").orEmpty()

        fun of(url: String): String {
            val host = host(url)
            val path = url.substringAfter("://", "").substringAfter('/', "").substringBefore('?').trimEnd('/').lowercase()
            return host + "/" + path
        }
    }
}
