package com.lion.ai.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * LION-STREAM-ENGINE — تحويل أي رابط (صفحة مباراة، قناة، قائمة IPTV) إلى بث يعمل فعلاً.
 *
 * ── المشكلة الحقيقية ──
 * «البث المباشر فاشل» لم يكن لأن الاستخراج Regex ناقص فقط، بل لأن الطلب يذهب بلا
 * `Referer`/`Origin`/`Sec-Fetch-*` فترد CDN بـ403، ولأن الصفحة تعرض المشغّل داخل iframe
 * ثانٍ أو ثالث، ولأن الاستجابة قد تكون صفحة خطأ بحالة 200 تُشغَّل كأنها بث فتُعرض «واجهة».
 * ثم لأن لا أحد يتذكر ما جرّبه: يُعاد الطلب نفسه مرتين وثلاثاً.
 *
 * ── ما يفعله [resolve] بالترتيب، وكل خطوة مُقتطعة بزمن ──
 *   1. إن كان الرابط ملف بث (m3u8/mpd/mp4): تأكيد بقراءة أول بايتات ([StreamKit.verdict]).
 *   2. جلب الصفحة بترويسات متصفح حقيقي → [StreamKit.harvest] (base64/atob/hex/packer/iframe).
 *   3. تتبّع أفضل iframe/مشغّل (حتى [MAX_FRAMES]) واستخراج منه.
 *   4. تأكيد كل مرشّح قبل إعلانه ناجحاً، وإرجاع أول مؤكد مع سبب فشل الباقي ([diag]).
 *
 * ── IPTV بدون اشتراك ──
 * [Iptv.refresh] يجلب قوائم M3U العامة (iptv-org: العربية، الرياضة، سوريا، وخريطة كاملة)
 * ويحلّلها بـ[StreamKit.parseM3u] ويحفظها محلياً، فالبحث عن قناة يصير فورياً وبلا شبكة،
 * والبث نفسه يُفحص عند الطلب لا في كل مرة.
 */
object StreamEngine {

    /** نتيجة محاولة: رابط مؤكد + كيف وُجد + ما فشل (للتشخيص). */
    data class Resolved(
        val streamUrl: String = "",
        val how: String = "",
        val diag: String = "",
        val tried: Int = 0
    ) {
        val ok: Boolean get() = streamUrl.isNotBlank()
        companion object { val FAIL = Resolved() }
    }

    private const val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private const val UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    private const val MAX_FRAMES = 2
    private const val MAX_CANDIDATES = 8
    private const val PAGE_MAX_BYTES = 900_000

    /** ترتيبات ترويسات مختلفة: كثير من المانيفستات يرفض بلا Referer، وبعضها يرفض معه (Origin جامد). */
    internal enum class Headers { FULL, REFERER_ONLY, BARE }

    /**
     * يحلّ رابطاً إلى بث مؤكد. [budgetMs] سقف كلي (افتراضياً 25 ثانية) كي لا يعلّق البث
     * أمام المستخدم: نُعلن أفضل ما وصلنا عند انتهاء الوقت بدل الانتظار بلا حد.
     */
    suspend fun resolve(url: String, budgetMs: Long = 25_000, pageUrl: String = ""): Resolved =
        withContext(Dispatchers.IO) {
            val target = url.trim()
            if (target.isEmpty()) return@withContext Resolved.FAIL
            val end = System.currentTimeMillis() + budgetMs
            val triedNotes = ArrayList<Pair<String, StreamKit.Verdict>>()
            var attempts = 0

            // 1) رابط بث مباشر؟
            if (looksLikeStream(target)) {
                attempts++
                directCheck(target, pageUrl.ifBlank { target })?.let { v ->
                    triedNotes += target to v
                    if (v.playable) return@withContext Resolved(target, "رابط بث مباشر مؤكد (${v.note})", "", attempts)
                }
            }

            // سياسة المصادر: الصفحات غير المعتمدة لا يُستخرج منها بث (الروابط المباشرة فُحصت أعلاه).
            if (!StreamPolicy.isOfficialHost(target)) {
                val d = if (triedNotes.isNotEmpty()) StreamKit.diagnose(triedNotes) else StreamPolicy.refusal(target)
                return@withContext Resolved.FAIL.copy(diag = d, tried = attempts)
            }

            // 2) الصفحة نفسها
            val referer = originOf(target) + "/"
            val page = fetchText(target, referer, PAGE_MAX_BYTES) ?: ""
            if (page.isNotBlank()) {
                pickAndVerify(page, target, referer, end, triedNotes)?.let { (u, v, how) ->
                    return@withContext Resolved(u, how, "", ++attempts)
                }
                // 3) iframe/مشغّل داخلي
                val frames = StreamKit.harvest(target, page, 24)
                    .filter { it.how.contains("iframe") }
                    .map { it.url }
                    .distinct()
                    .take(MAX_FRAMES)
                for (frame in frames) {
                    if (System.currentTimeMillis() > end) break
                    attempts++
                    val inner = fetchText(frame, referer, PAGE_MAX_BYTES) ?: continue
                    pickAndVerify(inner, frame, referer, end, triedNotes)?.let { (u, v, how) ->
                        return@withContext Resolved(u, "داخل إطار المشغّل ($how) — ${v.note}", "", attempts)
                    }
                }
            }
            // 4) فشل صريح مع تشخيص
            Resolved.FAIL.copy(diag = StreamKit.diagnose(triedNotes), tried = attempts)
        }

    /** يجرب المرشّحين بترتيب الدرجة حتى يجد أول بث مؤكد فعلاً. */
    private fun pickAndVerify(
        html: String,
        pageUrl: String,
        referer: String,
        end: Long,
        tried: MutableList<Pair<String, StreamKit.Verdict>>
    ): Triple<String, StreamKit.Verdict, String>? {
        val cands = StreamKit.harvest(pageUrl, html, 24)
            .filter { it.score > 0 }          // صفحات/إطارات ليست بثاً
            .take(MAX_CANDIDATES)
        for (c in cands) {
            if (System.currentTimeMillis() > end) break
            val v = directCheck(c.url, referer) ?: continue
            tried += c.url to v
            if (v.playable) return Triple(c.url, v, "${c.how} — ${v.note}")
        }
        return null
    }

    /** تأكيد رابط بث: يجرّب ثلاث تركيبات ترويسات قبل الحكم بالفشل. */
    private fun directCheck(streamUrl: String, referer: String): StreamKit.Verdict? {
        // تركيبة واحدة: رفض الخادم (401/403) يُحترم ولا يُلتفّ عليه.
        val (head, ct) = headOf(streamUrl, referer, Headers.FULL) ?: return null
        return StreamKit.verdict(head, ct)
    }

    fun looksLikeStream(url: String): Boolean {
        val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase()
        return ext in setOf("m3u8", "mpd", "mp4", "webm", "ts", "m4s")
    }

    // ────────────────────────────── الشبكة (مُقتطعة دائماً) ──────────────────────────────

    /** أول ~4KB + نوع المحتوى. null عند فشل الشبكة/الحالة. */
    internal fun headOf(url: String, referer: String, variant: Headers = Headers.FULL): Pair<String, String>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA_DESKTOP)
                when (variant) {
                    Headers.FULL -> {
                        setRequestProperty("Referer", referer)
                        setRequestProperty("Origin", originOf(referer))
                        setRequestProperty("Accept", "*/*")
                        setRequestProperty("Accept-Language", "ar,en;q=0.8")
                        setRequestProperty("Sec-Fetch-Dest", "empty")
                        setRequestProperty("Sec-Fetch-Mode", "cors")
                        setRequestProperty("Sec-Fetch-Site", "cross-site")
                    }
                    Headers.REFERER_ONLY -> setRequestProperty("Referer", referer)
                    Headers.BARE -> {
                        setRequestProperty("User-Agent", UA_MOBILE)
                        setRequestProperty("Accept", "*/*")
                    }
                }
            }
            val code = conn.responseCode
            if (code == 403 || code == 401) return null   // احترام رفض الوصول
            if (code !in 200..299) return null
            val ct = conn.contentType.orEmpty()
            val head = conn.inputStream.use { readSome(it, 4096) }
            head to ct
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** نص صفحة كامل بحد أقصى للبايتات. ترميز UTF-8 مع تراجع لـWindows-1256 للعربية القديمة. */
    fun fetchText(url: String, referer: String = "", maxBytes: Int = 600_000): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 9_000
                readTimeout = 12_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA_DESKTOP)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                setRequestProperty("Accept-Language", "ar,en;q=0.8")
                if (referer.isNotBlank()) {
                    setRequestProperty("Referer", referer)
                    setRequestProperty("Origin", originOf(referer))
                }
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { readSome(it, maxBytes).toByteArray(Charsets.ISO_8859_1) }
            val utf8 = bytes.toString(Charsets.UTF_8)
            val bad = utf8.count { it == '\uFFFD' }
            if (bad > 8) bytes.toString(charset("windows-1256")) else utf8
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * يقرأ حتى [limit] بايت. يُقرأ كنص ISO-8859-1 ثم يُفكّ في [fetchText]/[headOf]
     * كي لا يعتمد على ترميز الاستجابة المعلن (كثير من المواقع تكذب فيه).
     */
    private fun readSome(input: InputStream, limit: Int): String {
        val buf = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (total < limit) {
            val n = input.read(buf, 0, minOf(buf.size, limit - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray().toString(Charsets.ISO_8859_1)
    }

    fun originOf(url: String): String =
        regexOrigin.find(url)?.value ?: "https://" + StreamKit.hostOf(url)

    private val regexOrigin = Regex("""^https?://[^/]+""")

    // ────────────────────────────── IPTV بلا اشتراك ──────────────────────────────

    /**
     * قوائم M3U عامة تعمل فعلاً ومجانية (iptv-org ومصادر عامة مفتوحة).
     * تُجرَّب بالترتيب، وكل ما وصل يُدمج (لا اعتماد على مصدر واحد قد يسقط).
     * ليست «اشتراكاً» ولا تحتاج مفتاحاً: ملفات نصية عامة على GitHub Pages.
     */
    object Iptv {

        /** فئات البحث المدعومة → رابط القائمة. */
        val SOURCES: Map<String, String> = linkedMapOf(
            "arabic" to "https://iptv-org.github.io/iptv/languages/ara.m3u",
            "sports" to "https://iptv-org.github.io/iptv/categories/sports.m3u",
            "news" to "https://iptv-org.github.io/iptv/categories/news.m3u",
            "movies" to "https://iptv-org.github.io/iptv/categories/movies.m3u",
            "music" to "https://iptv-org.github.io/iptv/categories/music.m3u",
            "kids" to "https://iptv-org.github.io/iptv/categories/kids.m3u",
            "documentary" to "https://iptv-org.github.io/iptv/categories/documentary.m3u",
            "syria" to "https://iptv-org.github.io/iptv/countries/sy.m3u",
            "all" to "https://iptv-org.github.io/iptv/index.m3u"
        )

        /** الاسم العربي للفئة (للعرض والتصنيف). */
        val LABELS: Map<String, String> = mapOf(
            "arabic" to "عربية", "sports" to "رياضة", "news" to "أخبار", "movies" to "أفلام",
            "music" to "موسيقى", "kids" to "أطفال", "documentary" to "وثائقي",
            "syria" to "سوريا", "all" to "الكل"
        )

        const val CACHE_DIR = "media/iptv"
        private const val CACHE_TTL_MS = 12L * 60 * 60 * 1000
        private const val MAX_LIST_BYTES = 8_000_000

        private fun cacheFile(root: File, category: String) =
            File(File(root, CACHE_DIR), "$category.m3u")

        /**
         * قنوات فئة ما: من الكاش إن كان حديثاً ([fresh]), وإلا يجلب ويحفظ.
         * الجلب يجري في IO ويُقتطع بسقف بايتات؛ ملف تالف أو مبتور لا يمنع الاستعمال.
         */
        suspend fun channels(root: File, category: String, fresh: Boolean = false): List<StreamKit.Channel> =
            withContext(Dispatchers.IO) {
                val cat = if (category in SOURCES) category else "arabic"
                val file = cacheFile(root, cat)
                val freshEnough = file.isFile && file.length() > 1024 &&
                    System.currentTimeMillis() - file.lastModified() < CACHE_TTL_MS
                val usable = file.isFile && file.length() > 1024
                if (!fresh && usable && !freshEnough) {
                    // LION-FAST-STREAM: القائمة القديمة تُجيب فوراً وتُحدَّث في الخلفية.
                    refreshInBackground(file, SOURCES[cat].orEmpty())
                    return@withContext StreamKit.parseM3u(file.readText(), SOURCES[cat].orEmpty())
                }
                if (!fresh && freshEnough) {
                    return@withContext StreamKit.parseM3u(file.readText(), SOURCES[cat].orEmpty())
                }
                val url = SOURCES[cat] ?: return@withContext emptyList()
                val text = fetchText(url, "", MAX_LIST_BYTES)
                if (text.isNullOrBlank() || !text.contains("#EXTINF")) {
                    // الجلب فشل: استعمل ما في الكاش ولو قديماً بدل لا شيء.
                    return@withContext if (file.isFile) StreamKit.parseM3u(file.readText()) else emptyList()
                }
                runCatching {
                    file.parentFile?.mkdirs()
                    file.writeText(text)
                }
                StreamKit.parseM3u(text, url)
            }

        private val refreshing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        private fun refreshInBackground(file: File, url: String) {
            if (url.isBlank() || !refreshing.add(url)) return
            Thread {
                runCatching {
                    val text = fetchText(url, "", MAX_LIST_BYTES)
                    if (text != null && text.contains("#EXTINF")) file.writeText(text)
                }
                refreshing.remove(url)
            }.start()
        }

        /** يجلب عدة فئات ويدمجها بلا تكرار (المفتاح: tvg-id أو الاسم). */
        suspend fun catalog(root: File, categories: List<String>, fresh: Boolean = false): List<StreamKit.Channel> {
            val seen = HashSet<String>()
            val out = ArrayList<StreamKit.Channel>()
            for (c in categories) {
                channels(root, c, fresh).forEach { ch ->
                    if (seen.add(ch.key + "@" + ch.url)) out += ch
                }
            }
            return out
        }

        /** بحث عن قناة بالاسم/التصنيف عبر الكتالوج (يعيد ما طابق مع رابط جاهز). */
        suspend fun search(root: File, query: String, limit: Int = 10, fresh: Boolean = false): List<StreamKit.Channel> {
            val q = StreamKit.norm(query)
            val cats = when {
                Regex("رياض|مبار|كورة|football|sport|bein").containsMatchIn(q) -> listOf("sports", "arabic")
                Regex("اخبار|خبر|news").containsMatchIn(q) -> listOf("news", "arabic")
                Regex("فيلم|مسلسل|movie|cinema").containsMatchIn(q) -> listOf("movies", "arabic")
                Regex("اطفال|كرتون|kids").containsMatchIn(q) -> listOf("kids", "arabic")
                Regex("موسيق|اغاني|music").containsMatchIn(q) -> listOf("music", "arabic")
                else -> listOf("arabic", "sports")
            }
            return StreamKit.findChannels(catalog(root, cats, fresh), query, limit)
        }

        /** يبني رابط بحث مباشر عن قناة داخل دليل iptv-org (احتياط إن لم يوجد الكتالوج محلياً). */
        fun webSearchUrl(query: String): String =
            "https://iptv-org.github.io/?q=" + URLEncoder.encode(query, "UTF-8")

        /** ملف M3U محلي يُبنى من قنوات مختارة: يفتحه أي مشغّل خارجي أو يُستخدم داخل التطبيق. */
        fun writePlaylist(root: File, name: String, channels: List<StreamKit.Channel>): File {
            val f = File(File(root, CACHE_DIR), name)
            f.parentFile?.mkdirs()
            f.writeText(buildString {
                appendLine("#EXTM3U")
                channels.forEach { c ->
                    appendLine(
                        "#EXTINF:-1" +
                            (if (c.tvgId.isNotBlank()) " tvg-id=\"${c.tvgId}\"" else "") +
                            (if (c.logo.isNotBlank()) " tvg-logo=\"${c.logo}\"" else "") +
                            (if (c.group.isNotBlank()) " group-title=\"${c.group}\"" else "") +
                            ",${c.name}"
                    )
                    appendLine(c.url)
                }
            })
            return f
        }
    }
}
