package com.lion.ai.media

import java.net.HttpURLConnection
import java.net.URL

/**
 * بوابة الويب لليوتيوب بلا مفاتيح API: بحث + عنوان/مؤلف/مدة الفيديو.
 *
 * لماذا: المزود الضعيف لا يملك أدوات، وyt-dlp قد لا يكون مثبتاً. هنا نحصل على عنوان حقيقي
 * لبطاقة العرض من صفحة يوتيوب نفسها (oEmbed + صفحة النتائج) بلا مفتاح ولا حساب — ويبقى
 * التنزيل مسؤولية [MediaRunner].
 */
object MediaBrowser {

    data class YouTubeInfo(val id: String, val title: String, val author: String = "", val ok: Boolean = false) {
        val titleOrId: String get() = title.ifBlank { if (id.isNotBlank()) "فيديو يوتيوب ($id)" else "يوتيوب" }
    }

    data class SearchHit(val id: String, val title: String, val channel: String = "", val duration: String = "") {
        val url: String get() = MediaLinks.watchUrl(id)
    }

    private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"

    /** عميل البحث الداخلي لليوتيوب (youtubei/v1/search) — بلا مفتاح، ويعيد العناوين مباشرة. */
    private const val YOUTUBEI_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val YOUTUBEI_CONTEXT =
        """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20240701.00.00","hl":"ar"}},"query":"%s"}"""

    private fun fetch(url: String, timeoutMs: Int = 8000): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept-Language", "ar,en;q=0.8")
        }
        return try {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName
            ""
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    /** استدعاء POST واحد لواجهة youtubei مع ترويسات العميل المطلوبة (بلا مفتاح). */
    private fun fetchYouTubeiOnce(
        body: String,
        clientName: String,
        clientVersion: String,
        timeoutMs: Int
    ): String {
        val connection = (URL(YOUTUBEI_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept-Language", "ar,en;q=0.8")
            // LION-YT-HEADERS: بلا هذه الترويسات يرد youtubei بـ400/صفحة موافقة فيرجع صفر نتائج.
            setRequestProperty("Origin", "https://www.youtube.com")
            setRequestProperty("Referer", "https://www.youtube.com/")
            setRequestProperty("X-YouTube-Client-Name", clientName)
            setRequestProperty("X-YouTube-Client-Version", clientVersion)
        }
        return try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName
            ""
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    /** سبب آخر فشل للبحث، ليُعرض للمستخدم بدل رسالة عامة. */
    @Volatile var lastError: String = ""
        private set

    private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private const val SEARCH_WAIT_MS = 13_000L

    private fun fetchYouTubei(query: String): String = fetchYouTubeiOnce(
        YOUTUBEI_CONTEXT.format(org.json.JSONObject.quote(query).drop(1).dropLast(1)),
        "1", "2.20240701.00.00", 12_000
    )

    /** نسخة سطح المكتب من صفحة النتائج (نسخة الجوال لا تحوي أي videoId). */
    private fun fetchResultsPage(query: String): String {
        val connection = (URL(MediaLinks.youTubeSearchUrl(query)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", DESKTOP_UA)
            setRequestProperty("Accept-Language", "ar,en;q=0.8")
            setRequestProperty("Cookie", "SOCS=CAI")
        }
        return try {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName
            ""
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    /** يستخرج النتائج من ytInitialData داخل صفحة النتائج. دالة نقية. */
    internal fun parseResultsPage(html: String, limit: Int = 8): List<SearchHit> {
        val json = html.substringAfter("var ytInitialData = ", "").substringBefore(";</script>")
        return parseYouTubei(json, limit)
    }

    private fun searchViaTool(query: String, limit: Int): List<SearchHit> {
        val context = runCatching { com.lion.ai.data.ContextHolder.require() }.getOrNull() ?: return emptyList()
        if (!MediaRunner.has(context, MediaRunner.YTDLP)) return emptyList()
        val command = "yt-dlp --flat-playlist --no-warnings --print '%(id)s|%(title)s' " +
            MediaOps.quote("ytsearch$limit:$query")
        return com.lion.ai.tools.ShellTools.exec(context, command, 12).output.lineSequence().mapNotNull { line ->
            val id = line.substringBefore('|').trim()
            val title = line.substringAfter('|', "").trim()
            if (MediaLinks.isVideoId(id) && title.isNotEmpty()) SearchHit(id, title) else null
        }.toList()
    }

    /** عنوان وقناة الفيديو من oEmbed (بلا مفاتيح، خفيف جداً). */
    fun youTubeInfo(videoId: String): YouTubeInfo {
        if (videoId.isBlank()) return YouTubeInfo("", "", ok = false)
        val endpoint = "https://www.youtube.com/oembed?format=json&url=" +
            java.net.URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
        val body = fetch(endpoint, 6000)
        if (body.isBlank()) return YouTubeInfo(videoId, "", ok = false)
        val title = jsonString(body, "title")
        val author = jsonString(body, "author_name")
        return YouTubeInfo(videoId, title, author, ok = title.isNotBlank())
    }

    private fun jsonString(json: String, key: String): String {
        val marker = "\"$key\""
        val at = json.indexOf(marker)
        if (at < 0) return ""
        val colon = json.indexOf(':', at + marker.length)
        if (colon < 0) return ""
        val start = json.indexOf('"', colon + 1)
        if (start < 0) return ""
        val builder = StringBuilder()
        var i = start + 1
        while (i < json.length) {
            val c = json[i]
            when {
                c == '\\' && i + 1 < json.length -> {
                    val next = json[i + 1]
                    if (next == 'u' && i + 5 < json.length) {
                        val code = json.substring(i + 2, i + 6).toIntOrNull(16)
                        if (code != null) builder.append(code.toChar())
                        i += 6
                    } else {
                        builder.append(if (next == 'n') '\n' else next)
                        i += 2
                    }
                }
                c == '"' -> return builder.toString()
                else -> {
                    builder.append(c)
                    i++
                }
            }
        }
        return builder.toString()
    }

    /**
     * بحث يوتيوب بلا مفتاح: ثلاثة طرق تعمل معاً (youtubei، صفحة النتائج، yt-dlp إن وُجد)
     * ويُؤخذ أول طريق يعيد نتائج؛ كانت المحاولات المتتالية تستهلك المهلة قبل وصول الاحتياط.
     */
    fun search(query: String, limit: Int = 8): List<SearchHit> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        lastError = ""
        val routes: List<() -> List<SearchHit>> = listOf(
            { parseYouTubei(fetchYouTubei(clean), limit) },
            { parseResultsPage(fetchResultsPage(clean), limit) },
            { searchViaTool(clean, limit) }
        )
        val results = java.util.concurrent.LinkedBlockingQueue<List<SearchHit>>()
        routes.forEach { route ->
            Thread { results.put(runCatching(route).getOrDefault(emptyList())) }
                .apply { isDaemon = true }.start()
        }
        val end = System.currentTimeMillis() + SEARCH_WAIT_MS
        repeat(routes.size) {
            val left = (end - System.currentTimeMillis()).coerceAtLeast(0L)
            val hits = results.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!hits.isNullOrEmpty()) return hits
        }
        if (lastError.isEmpty()) lastError = "لا نتائج خلال المهلة"
        return emptyList()
    }

    /**
     * محلّل نتائج youtubei — دالة نقية قابلة للاختبار على JVM.
     * يستخرج videoRenderer فقط (نتائج فيديو حقيقية لا قنوات/قوائم/أرفف)،
     * بالترتيب كما يعيدها يوتيوب (الأكثر مطابقة أولاً).
     */
    internal fun parseYouTubei(body: String, limit: Int = 8): List<SearchHit> {
        if (body.isBlank()) return emptyList()
        val root = runCatching { org.json.JSONObject(body) }.getOrNull() ?: return emptyList()
        val hits = LinkedHashSet<SearchHit>()
        walkVideoRenderers(root).forEach { v ->
            val id = v.optString("videoId").trim()
            if (!MediaLinks.isVideoId(id)) return@forEach
            val title = firstText(v.optJSONObject("title"))
            val channel = firstText(v.optJSONObject("ownerText"))
                .ifBlank { firstText(v.optJSONObject("longBylineText")) }
                .ifBlank { firstText(v.optJSONObject("shortBylineText")) }
            if (title.isNotBlank()) hits += SearchHit(id, title, channel)
        }
        return hits.take(limit)
    }

    /** يمشي شجرة JSON و يجمع كل كائن videoRenderer بالترتيب. */
    private fun walkVideoRenderers(node: Any?): List<org.json.JSONObject> {
        val out = mutableListOf<org.json.JSONObject>()
        when (node) {
            is org.json.JSONObject -> {
                node.optJSONObject("videoRenderer")?.let { out += it }
                node.keys().forEach { key -> out += walkVideoRenderers(node.opt(key)) }
            }
            is org.json.JSONArray -> {
                for (i in 0 until node.length()) out += walkVideoRenderers(node.opt(i))
            }
        }
        return out
    }

    /** أول نص من كتلة {runs:[{text:..}]} أو {simpleText:..} فيعطي العنوان/القناة كما هي. */
    private fun firstText(block: org.json.JSONObject?): String {
        if (block == null) return ""
        block.optString("simpleText").let { if (it.isNotBlank()) return it }
        val runs = block.optJSONArray("runs") ?: return ""
        for (i in 0 until runs.length()) {
            val text = runs.optJSONObject(i)?.optString("text").orEmpty()
            if (text.isNotBlank()) return text
        }
        return ""
    }

    /** نص جاهز للمزود: نتائج البحث بصيغة تُفتح في المشغّل بضغطة. */
    fun searchMarkdown(query: String, hits: List<SearchHit>): String = buildString {
        if (hits.isEmpty()) {
            append("لم أجد نتائج مؤكدة عن «$query» الآن. جرّب صياغة أخرى أو افتح البحث الحيّ:")
            append("\n").append(MediaLinks.marker(MediaLinks.youTubeSearchUrl(query)))
        } else {
            append("🔎 نتائج «$query» (اضغط/اختر الرابط ليفتح في شاشة التلفزيون):\n")
            hits.forEachIndexed { index, hit ->
                append("${index + 1}. ${hit.title}")
                if (hit.channel.isNotBlank()) append(" — ${hit.channel}")
                append("\n   ").append(MediaLinks.marker(hit.url)).append("\n")
            }
        }
    }.trim()

    /** بطاقة نتائج حيّة: صفحة بحث يوتيوب داخل المتصفح الداخلي في الشاشة. */
    fun searchPage(query: String): String = MediaLinks.marker(MediaLinks.youTubeSearchUrl(query))
}
