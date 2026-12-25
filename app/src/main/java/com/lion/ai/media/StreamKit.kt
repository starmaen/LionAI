package com.lion.ai.media

/**
 * LION-STREAM-KIT — استخراج البث الحقيقي من صفحة موقع، والمحاولة التي تنجح فعلاً.
 *
 * ── لماذا ملف جديد بدل تعديل [StreamExtract] ──
 * القياس الفعلي على صفحات بث حقيقية (ديسمبر 2026) كشف ثلاث ثغرات لا يحلّها regex وحده:
 *   1) **الرابط داخل السكربت مشفَّر أو مُهرَّب**: `file:"aHR0cHM6Ly8…"` (base64)،
 *      `atob('…')`، `\x68\x74\x74\x70`، `\u002F`، `eval(function(p,a,c,k,e,d){…})` (packer).
 *      كلها تفلت من مسح `.m3u8` المباشر فتذهب الصفحة للمتصفح — «واجهة بلا بث».
 *   2) **الرابط في iframe أو في manifest آخر**: صفحة ← iframe ← مشغّل ← m3u8.
 *   3) **الطلب يفشل بلا Referer/Origin/UA الصحيحين**: 403 من CDN رغم أن الرابط سليم.
 *
 * ── ما يقدّمه ──
 *  • [Harvest] يستخرج من نص واحد: base64، atob، hex، unicode، eval-packer (فك idempotent)،
 *    m3u8/mpd نسبية ومطلقة، وروابط iframe — مرتّبة بدرجة أولوية.
 *  • [verdict]: قراءة أول بايتات من manifest لتأكيد أنه HLS/DASH فعلاً (لا صفحة خطأ 200).
 *  • [parseM3u]: تحليل قائمة قنوات M3U/M3U8 حقيقية (اسم، شعار، تصنيف، رابط) — أساس IPTV.
 *  • [StreamProbe]: خطة محاولة متدرّجة (رابط مباشر → صفحة → iframe → manifest) تُنفَّذ
 *    في [StreamEngine]، فتعمل مع كل المزودات بنفس المنطق.
 *
 * كل ما هنا **نقّي** (نص ← بيانات) عدا [StreamProbe.plan] التي تبني نيّة لا شبكة؛
 * الشبكة في [StreamEngine] وحدها. لهذا يمكن اختبار كل الحالات على JVM بلا جهاز.
 */
object StreamKit {

    // ────────────────────────────── 1) الاستخراج من نص واحد ──────────────────────────────

    /** مرشّح بث واحد مع سبب ترشيحه (يُعرض في التشخيص ويُستخدم في الترتيب). */
    data class Cand(val url: String, val score: Int, val how: String)

    /** أدوات فكّ التهريب/التعمية الشائعة. كلها آمنة الفشل (تعيد النص كما هو). */
    object Unmask {

        /** `\/` و`\u002F` و`\x2F` داخل سكربتات JavaScript. */
        fun js(s: String): String = s
            .replace("\\u002F", "/").replace("\\u002f", "/")
            .replace("\\u003A", ":").replace("\\u003a", ":")
            .replace("\\u002E", ".").replace("\\u002e", ".")
            .replace("\\x2F", "/").replace("\\x2f", "/")
            .replace("\\x3A", ":").replace("\\x3a", ":")
            .replace("\\x2E", ".").replace("\\x2e", ".")
            .replace("\\/", "/")

        /**
         * `\x68\x74\x74\x70` (hex لكل حرف) ← `http`. سلسلة الحروف قد تُقطع ب`.` أو `-` أو `/`
         * (مثال: `\x69\x6f` + `/` + `\x67`)، فنفكّ كل مجموعة hex على حدة ونصلها كما وصلها السكربت.
         */
        fun hex(s: String): String {
            val run = Regex("""(?:\\x[0-9a-fA-F]{2}){2,}(?:[\.\-/:_?&=][^\s"'<>]*)?(?:\\x[0-9a-fA-F]{2})*""")
            return run.replace(s) { m ->
                runCatching {
                    Regex("""\\x([0-9a-fA-F]{2})""").replace(m.value) { g ->
                        g.groupValues[1].toInt(16).toChar().toString()
                    }
                }.getOrDefault(m.value)
            }
        }

        /** `\u0068\u0074…` (unicode لكل حرف) ← نص. */
        fun unicode(s: String): String = Regex("""(?:\\u00[0-7][0-9a-fA-F]){6,}""").replace(s) { m ->
            runCatching {
                Regex("""\\u00([0-7][0-9a-fA-F])""").replace(m.value) { g ->
                    g.groupValues[1].toInt(16).toChar().toString()
                }
            }.getOrDefault(m.value)
        }

        /** كل ما سبق بالترتيب الآمن (لا يغيّر معنى إلا الروابط المشفَّرة). */
        fun all(s: String): String = unicode(hex(js(s)))

        /** base64 القابل للفك إلى نص يشبه رابطاً. يتحقق أن الفكّ أنتج `http`. */
        fun b64(token: String): String? {
            if (token.length < 16 || token.length > 4096) return null
            val norm = token.replace('-', '+').replace('_', '/').replace("%3D", "=").replace("%3d", "=")
            for (candidate in listOf(norm, norm.padEnd((norm.length + 3) / 4 * 4, '='))) {
                val decoded = runCatching {
                    java.util.Base64.getDecoder().decode(candidate).toString(Charsets.UTF_8)
                }.getOrNull() ?: continue
                if (decoded.startsWith("http") || decoded.startsWith("//")) return decoded
            }
            return null
        }

        /**
         * Dean Edwards packer: `eval(function(p,a,c,k,e,d){…}('hash',10,10,'word|…'.split('|')))`.
         * فكّه يكشف أسماء الدوال والروابط، ومنه يظهر رابط m3u8 في صفحات مشغّلات كثيرة.
         * تطبيق مرة واحدة idempotent (لا حلقات).
         */
        fun packer(s: String): String {
            val head = Regex("""function\s*\(\s*\w+\s*,\s*\w+\s*,\s*\w+\s*,\s*\w+\s*,\s*\w+\s*,\s*\w+\s*\)""").find(s)
                ?: return s
            // نأخذ آخر استدعاء يحمل الوسائط الثلاثة (النص ثم قاعدتان).
            val call = Regex("""'\s*([^']{20,})'\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*'([^']*)'\s*\.\s*split""")
                .findAll(s.substring(head.range.first)).lastOrNull() ?: return s
            val payload = call.groupValues[1]
            val radix = call.groupValues[2].toIntOrNull() ?: return s
            val dict = call.groupValues[4].split('|')
            fun word(i: Int): String = if (i >= 0 && i < dict.size && dict[i].isNotBlank()) dict[i] else i.toString(radix)
            var out = payload
            // استبدال كل توكن base36 برقمه في المعجم، من الأطول للأقصر لتفادي التداخل.
            out = Regex("""\b[0-9a-zA-Z]+\b""").replace(out) { m ->
                val n = m.value.toIntOrNull(radix) ?: return@replace m.value
                word(n)
            }
            return unmaskTail(out)
        }

        private fun unmaskTail(s: String): String = all(s)
    }

    /** الروابط المطلقة والنسبية لأي امتداد بث/فيديو (لا يقتصر على m3u8). */
    private val ABS = Regex(
        """(?:https?:)?//[^"'\\\s<>(){}\[\]]+\.(?:m3u8|mpd|mp4|webm|m4s|ts)(?:\?[^"'\\\s<>(){}\[\]]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val REL = Regex(
        """(?<=["'=(])\/[^"'\\\s<>(){}\[\]]+?\.(?:m3u8|mpd)(?:\?[^"'\\\s<>(){}\[\]]*)?""",
        RegexOption.IGNORE_CASE
    )
    private val IFRAME = Regex(
        """<i?frame[^>]+?src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE
    )
    private val SOURCE_TAG = Regex(
        """<(?:source|video)[^>]+?src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE
    )
    private val META_REFRESH = Regex(
        """<meta[^>]+http-equiv=["']refresh["'][^>]+content=["'][^"']*url=([^"'>\s]+)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * يستخرج كل مرشّحي البث من صفحة واحدة — بكل طبقات التعمية التي تظهر فعلاً في المواقع.
     * ترتيب النتيجة: درجة أعلى أولاً ثم ترتيب الظهور (حتمي تماماً، قابل للاختبار).
     */
    fun harvest(pageUrl: String, html: String, limit: Int = 24): List<Cand> {
        val text = Unmask.packer(Unmask.all(html))
        val out = LinkedHashMap<String, Cand>()

        fun add(raw: String, bonus: Int, how: String) {
            val url = normalize(raw, pageUrl) ?: return
            val s = baseScore(pageUrl, url) + bonus
            val old = out[url]
            if (old == null || old.score < s) out[url] = Cand(url, s, how)
        }

        ABS.findAll(text).forEach { add(it.value, 0, "نص") }
        REL.findAll(text).forEach { add(it.value, 0, "نسبي") }
        SOURCE_TAG.findAll(text).forEach { add(it.groupValues[1], 2, "وسم source") }
        IFRAME.findAll(text).forEach { add(it.groupValues[1], -1, "iframe") }
        // base64: كل توكن طويل قابل للفك إلى رابط
        Regex("""["'=:]\s*([A-Za-z0-9+/_\-]{24,}={0,2})""").findAll(text).forEach { m ->
            Unmask.b64(m.groupValues[1])?.let { add(it, 1, "base64") }
        }
        // atob('…')
        Regex("""atob\(\s*["']([^"']{16,})["']\s*\)""").findAll(text).forEach { m ->
            Unmask.b64(m.groupValues[1])?.let { add(it, 1, "atob") }
        }
        // meta refresh إلى مشغّل
        META_REFRESH.findAll(text).forEach { add(it.groupValues[1], -2, "meta refresh") }

        return out.values.sortedWith(
            compareByDescending<Cand> { it.score }.thenBy { it.how }
        ).take(limit)
    }

    /** درجة أولوية الرابط: بث حي أولاً، ثم mp4، ثم قرب المضيف من الصفحة. */
    fun baseScore(pageUrl: String, url: String): Int {
        val u = url.lowercase()
        val host = hostOf(pageUrl)
        var s = 0
        if (u.contains(".m3u8")) s += 6
        if (u.contains(".mpd")) s += 5
        if (u.contains(".mp4") || u.contains(".webm")) s += 2
        if (u.contains(".ts")) s -= 1
        if (u.contains("/live") || u.contains("stream") || u.contains("playlist") || u.contains("manifest")) s += 2
        if (host.isNotBlank() && u.contains(host)) s += 1
        if (u.contains("master")) s += 1
        return s
    }

    fun hostOf(url: String): String =
        Regex("""https?://([^/:?#]+)""").find(url)?.groupValues?.get(1)?.lowercase().orEmpty()

    /** يحوّل رابطاً نسبياً/بروتوكول-نسبياً إلى مطلق. null إن لم يصلح. */
    fun normalize(link: String, pageUrl: String): String? {
        val l = link.trim().replace("&amp;", "&")
        if (l.isEmpty()) return null
        val full = when {
            l.startsWith("//") -> "https:" + l
            l.startsWith("http") -> l
            l.startsWith("/") -> "https://" + hostOf(pageUrl) + l
            l.startsWith("./") || l.startsWith("../") -> runCatching { java.net.URI(pageUrl).resolve(l).toString() }.getOrNull()
            l.startsWith("data:") || l.startsWith("blob:") || l.startsWith("javascript:") -> null
            else -> runCatching { java.net.URI(pageUrl).resolve(l).toString() }.getOrNull()
        } ?: return null
        if (!full.startsWith("http")) return null
        return if (full.contains(' ')) full.replace(" ", "%20") else full
    }

    // ────────────────────────────── 2) تأكيد أن الرابط بث حقيقي ──────────────────────────────

    enum class StreamKind { HLS, DASH, MP4, PAGE, UNKNOWN }

    /** حكم على محتوى أول بايتات من الرابط. */
    data class Verdict(val kind: StreamKind, val ok: Boolean, val note: String) {
        val playable: Boolean get() = kind == StreamKind.HLS || kind == StreamKind.DASH || kind == StreamKind.MP4
    }

    /**
     * يصنّف محتوى أول 4KB من الرابط: `#EXTM3U` ← HLS، `<MPD` ← DASH، `ftyp`/صفر ← MP4،
     * `<html` ← صفحة (أي: الرابط ليس بثاً). صفحة خطأ بحالة 200 تُكشف هنا فلا تُشغَّل «واجهة».
     */
    fun verdict(head: String, contentType: String = ""): Verdict {
        val h = head.trimStart()
        val ct = contentType.lowercase()
        return when {
            h.startsWith("#EXTM3U") -> Verdict(StreamKind.HLS, true, if (h.contains("#EXT-X-STREAM-INF")) "HLS متعدد الجودات" else "HLS")
            h.startsWith("#EXTINF") -> Verdict(StreamKind.HLS, true, "قائمة HLS بلا ترويسة (تُقبل)")
            ct.contains("dash") || Regex("""<(?:\?xml[^>]*>\s*)?<MPD""", RegexOption.IGNORE_CASE).containsMatchIn(h) ->
                Verdict(StreamKind.DASH, true, "DASH")
            h.startsWith("<!doctype", true) || h.startsWith("<html", true) || ct.contains("text/html") ->
                Verdict(StreamKind.PAGE, false, "الرابط صفحة HTML لا بث — يُستخرج منها، لا تُشغَّل")
            ct.contains("video/") || ct.contains("audio/") || ct.contains("mpegurl") ->
                Verdict(StreamKind.MP4, true, "ملف وسائط مباشر")
            h.length >= 12 && h.substring(4, 8) == "ftyp" -> Verdict(StreamKind.MP4, true, "MP4")
            h.startsWith("{") || ct.contains("json") ->
                Verdict(StreamKind.UNKNOWN, false, "استجابة JSON (غالباً خطأ أو توقيع) — ليست بثاً")
            else -> Verdict(StreamKind.UNKNOWN, false, "محتوى غير معروف")
        }
    }

    // ────────────────────────────── 3) قوائم IPTV (M3U) ──────────────────────────────

    /** قناة واحدة من قائمة M3U. */
    data class Channel(
        val name: String,
        val url: String,
        val logo: String = "",
        val group: String = "",
        val tvgId: String = "",
        /** مدة EPG اختيارية (ساعة) إن ذُكرت. */
        val epgShift: Int = 0
    ) {
        val key: String get() = (tvgId.ifBlank { name }).lowercase().trim()
    }

    private val ATTR = Regex("""([a-zA-Z0-9-]+)="([^"]*)"""")

    /**
     * يحلّل قائمة M3U/M3U8: `#EXTINF:-1 tvg-id=".." tvg-logo=".." group-title="..",الاسم` ثم سطر الرابط.
     * يتجاهل التعليقات والوسوم غير المعروفة ويقبل \r\n. الروابط النسبية تُحلّ على [baseUrl].
     * لا يفشل على ملف مبتور (يأخذ ما اكتمل) — تحمّل القوائم العامة الكبيرة المليئة بالأخطاء.
     */
    fun parseM3u(text: String, baseUrl: String = ""): List<Channel> {
        if (!text.contains("#EXTINF")) return emptyList()
        val out = ArrayList<Channel>(512)
        var pending: Channel? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim().removeSuffix("\r")
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                val attrs = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                val name = line.substringAfter(',', "").trim().ifBlank { attrs["tvg-name"].orEmpty() }
                pending = Channel(
                    name = name,
                    url = "",
                    logo = attrs["tvg-logo"].orEmpty(),
                    group = attrs["group-title"].orEmpty(),
                    tvgId = attrs["tvg-id"].orEmpty(),
                    epgShift = attrs["tvg-shift"]?.toIntOrNull() ?: 0
                )
            } else if (line.startsWith("#")) {
                continue
            } else {
                val p = pending ?: continue
                val url = if (line.startsWith("http")) line else normalize(line, baseUrl) ?: line
                if (url.startsWith("http") && p.url.isEmpty()) {
                    out.add(p.copy(url = url))
                }
                pending = null
            }
        }
        return out
    }

    /** القوائم العامة تكتب الأسماء باللاتينية: «الجزيرة» لا تطابق Al Jazeera بلا هذا التحويل. */
    private val CHANNEL_NAMES = listOf(
        "الجزيره" to "jazeera", "العربيه" to "arabiya", "الحدث" to "hadath", "سكاي نيوز" to "sky news",
        "الميادين" to "mayadeen", "المنار" to "manar", "المملكه" to "mamlaka", "الاخباريه" to "ekhbariya",
        "ام بي سي" to "mbc", "روتانا" to "rotana", "ابوظبي" to "abu dhabi", "دبي" to "dubai",
        "قطر" to "qatar", "الكويت" to "kuwait", "الشرقيه" to "sharqiya", "فرانس" to "france",
        "سوريا" to "syria", "بي ان" to "bein"
    )

    internal fun latinName(query: String): String {
        val q = norm(query)
        return CHANNEL_NAMES.firstOrNull { q.contains(it.first) }?.second ?: query
    }

    /** بحث محلي في قائمة قنوات: تطبيع عربي + مطابقة جزئية على الاسم والتصنيف. */
    fun findChannels(channels: List<Channel>, query: String, limit: Int = 12): List<Channel> {
        val q = norm(latinName(query))
        if (q.isBlank()) return emptyList()
        val words = q.split(' ').filter { it.length >= 2 }
        return channels.asSequence()
            .map { c -> c to scoreChannel(norm(c.name), norm(c.group), words) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(limit)
            .toList()
    }

    private fun scoreChannel(name: String, group: String, words: List<String>): Int {
        var s = 0
        for (w in words) {
            if (name.contains(w)) s += 3
            else if (group.contains(w)) s += 1
            else if (w.length >= 4 && (name.contains(w.take(4)) || group.contains(w.take(4)))) s += 1
        }
        return s
    }

    /** تطبيع عربي موحّد للأسماء (أ/إ/آ ← ا، ة ← ه، ى ← ي، بلا تشكيل، بلا رموز). */
    fun norm(s: String): String = s.lowercase()
        .replace(Regex("[\u064B-\u0652\u0640]"), "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace('ة', 'ه').replace('ى', 'ي')
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

    // ────────────────────────────── 4) خطة المحاولة ──────────────────────────────

    /**
     * خطة متدرّجة لتحويل «رابط صفحة» إلى «بث يعمل». كل خطوة لها سبب، وتُسجَّل نتيجتها،
     * فلا يدور التطبيق بين الصفحة والمتصفح بلا نهاية:
     *   1. الرابط نفسه إن كان بثاً (m3u8/mpd/mp4) ← تأكيد مباشر.
     *   2. جلب الصفحة (بـReferer/UA) ← harvest بكل طبقات التعمية.
     *   3. جلب أفضل iframe (حتى اثنين) ← harvest داخله.
     *   4. جرّب المرشّحين بالترتيب حتى ينجح أول manifest مؤكد.
     */
    sealed class Step {
        data class Direct(val url: String) : Step()
        data class Fetch(val url: String, val referer: String) : Step()
    }

    fun plan(url: String, maxFrames: Int = 2): List<Step> {
        val u = url.trim()
        if (u.isEmpty()) return emptyList()
        val ext = u.substringBefore('?').substringAfterLast('.', "").lowercase()
        return if (ext in setOf("m3u8", "mpd", "mp4", "webm", "ts", "m4s")) {
            listOf(Step.Direct(u))
        } else {
            listOf(Step.Fetch(u, u)) // الصفحة تُجلب، والتفرّعات تُبنى من محتواها (يفعلها StreamEngine)
        }
    }

    /** ملخّص تشخيصي عربي لآخر محاولة — يُعرض للمستخدم بدل «فشل» المبهم. */
    fun diagnose(tried: List<Pair<String, Verdict>>): String {
        if (tried.isEmpty()) return "لم أجد أي رابط بث في الصفحة (لا m3u8 ولا mpd، ولا iframe مشغّل)."
        val lines = tried.take(6).map { (u, v) ->
            "• ${v.kind.name} ${if (v.playable) "✅" else "✖"} — ${v.note}: ${u.take(90)}"
        }
        return (listOf("نتيجة الاستخراج:") + lines).joinToString("\n")
    }
}
