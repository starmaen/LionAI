package com.lion.ai.media

import android.content.SharedPreferences
import com.lion.ai.core.TimeBox
import com.lion.ai.web.SiteRegistry
import com.lion.ai.web.WebSource

/**
 * نتائج وسائط جاهزة للتشغيل تُجلب تلقائياً مع كل طلب فيلم/أغنية/بث، وتُحقن في طلب المزود
 * — لمزودات API ومزودات صفحات الويب والنماذج الضعيفة على حد سواء.
 *
 * سبب الملف («فشل بكل شيء… والبحث أصلًا معطّل»): نتائج الوسائط القابلة للتشغيل كانت تعتمد
 * كليًا على استدعاء المزود لأداة media_search بنفسه. المزود الضعيف أو صفحة الويب لا يستدعيها،
 * فيعتذر عن «عدم القدرة على التشغيل» رغم أن الفيلم موجود على مواقع المستخدم وعلى يوتيوب.
 * الآن يبحث التطبيق بنفسه (مواقع المستخدم أولًا ثم يوتيوب) ويُسلّم المزود نتائج بعلامة
 * [[MEDIA:رابط]] جاهزة للعرض، فتُفتح شاشة التلفزيون وتُشغَّل مباشرة.
 *
 * مستقل عن إعداد «البحث الموثّق» تمامًا (كروابط يوتيوب/أنغامي)، ويحكمه إعداده الخاص
 * «media_auto_search» (مفعّل افتراضيًا).
 *
 * LION-TIMEBOX: يوتيوب ومواقع المستخدم يعملان معاً (لا تباعاً) وبميزانية زمنية صارمة؛ كان البحث
 * يمرّ على المواقع تسلسلاً بلا مهلة قبل أن يصل أي شيء للمزود فيتأخر الرد دقائق.
 */
object MediaAutoBlock {

    const val PREF_ENABLED = "media_auto_search"

    /** ميزانية مواقع المستخدم (تُقتطع النتائج الجزئية عند انتهائها). */
    const val SITES_BUDGET_MS = 7_000L

    /**
     * السقف الكلي لبناء الكتلة كلها. LION-MEDIA-DIRECT: خُفّض من 9ث إلى 6ث، لأن النتيجة
     * تُعرض الآن مباشرة في الدردشة (بلا انتظار مزوّد)، فتجاوز الميزانية يعني قطع كل شيء
     * وإرجاع فارغ بينما نتائج يوتيوب جاهزة.
     */
    const val TOTAL_BUDGET_MS = 10_000L

    /**
     * أفعال طلب تشغيل/مشاهدة/استماع/تنزيل — الطلب التعبيري ما بعدها لا يحتاج نتائج جاهزة.
     * الصيغ مكتوبة كما يُنظّمها TextNorm.forMatch (أ/إ→ا، ة→ه، ى→ي، بلا تشكيل):
     * «ابغى» تطبيعها «ابغي»، و«شغّل» تطبيعها «شغل» — لذا تتكرر الصيغتان قبل التطبيع وبعده.
     * تشمل الآن المصادر الاسمية (تشغيل/مشاهدة/عرض/استماع) وبادئة «ال» وصيغ لهجية إضافية.
     */
    private val PLAY_VERB = Regex(
        "(?<![\\p{L}])(?:و|ف)?(?:ال)?(?:شغّل|شغل|شغّلي|شغلي|تشغيل|ابغى|أبغى|ابغي|ابي|ابا|دور|دوّر|دورلي|اجيب|أجيب|" +
            "اريد|أريد|عايز|عيز|بدي|بدنا|ابحث لي|أبحث لي|اطلب|" +
            "شاهد|أشاهد|اشاهد|مشاهده|مشاهدة|شوف|شوفلي|نقل|انقل|أنقل|بث|ابث|أبث|تابع|متابعه|متابعة|استمع|اسمع|استماع|نزّل|نزل|حمّل|حمل|اعرض|أعرض|عرض|" +
            "أرني|ارني|ورني|وريني|بيتا|" +
            "اديني|أديني|هاطيني|هاطين|جيب لي|أجيب لي|جيبلي|طلبت|طلب|أعطني|اعطني|هات|هاتلي|ممكن|احضر|أحضر|" +
            "ابحث عن|ابحث|" +
            "play|watch|listen|show|open)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** كلمات الوسائط القابلة للتشغيل (فيلم/أغنية/بث…) — أضيق من MediaGuide.mentionsMedia: الصور ليست هنا. */
    private val PLAYABLE_WORD = Regex(
        "(?<![\\p{L}])(?:ال|لل|ل|ب|و)?(?:فيلم|افلام|أفلام|مسلسل|مسلسلات|حلقه|حلقة|اغنيه|أغنية|اغنية|اغاني|أغاني|انشوده|أنشودة|اناشيد|" +
            "موسيقى|موسيقي|كليب|مقطع|فيديو|فيديوهات|تريلر|بث مباشر|بث|مباراه|مباراة|مباريات|قناه|قناة|قنوات|" +
            "احداث|أحداث|حدث|الاحداث|كرتون|انمي|مسرحيه|مسرحية|حفله|حفلة|تلاوه|تلاوة|" +
            "movie|film|series|episode|song|music|video|clip|trailer|live|match|channel)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /**
     * بدايات السؤال المعرفي (من هو/ما هو/متى/لماذا…) — تمنع بناء كتلة الوسائط لسؤال عن فيلم
     * لا لطلب تشغيله. الصيغ بعد TextNorm.forMatch (أ/إ→ا، ة→ه، ى→ي).
     */
    private val QUESTION_START = Regex(
        "(?<![\\p{L}])(?:من هو|من هي|ما هو|ما هي|ماذا|لماذا|ليش|كيف|متي|متى|اين|أين|هل|كم|" +
            "who|what|why|how|when|where|is|are|does|did)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /**
     * LION-INFO-GUARD: أفعال تشغيل صريحة (بعد TextNorm.forMatch: أ→ا، ة→ه، ى→ي).
     * «أريد/ابحث/ممكن/دور» أفعال طلب عامة لا تعني تشغيلاً؛ فسؤال «أريد مواعيد مباريات اليوم»
     * كان يُصنَّف طلب وسائط فيُحجب بحثه في العام ويُجاب بمقطع البحث بدل الويب.
     */
    private val STRONG_PLAY = Regex(
        "(?<![\\p{L}])(?:ال)?(?:شغل|شغلي|تشغيل|شاهد|اشاهد|مشاهده|شوف|شوفلي|استمع|اسمع|استماع|" +
            "نزل|نزلي|تنزيل|حمل|حملي|تحميل|اعرض|ارني|ورني|وريني|انقل|نقل|ابث|بث|جيب|جيبلي|" +
            "play|watch|listen|stream|download)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /**
     * كلمات سؤال معلومات (مواعيد/نتائج/ترتيب/أخبار/ملخص…) — مع [STRONG_PLAY] الغائب ليست طلب تشغيل.
     * الصيغ بعد TextNorm.forMatch (أ→ا، ة→ه، ى→ي).
     */
    private val INFO_WORDS = Regex(
        "(?<![\\p{L}])(?:ال)?(?:مواعيد|موعد|ميعاد|جدول|جداول|نتائج|نتيجه|ترتيب|اهداف|ملخص|ملخصات|" +
            "اخبار|خبر|القنوات الناقله|القناه الناقله|تشكيله|اصابات|اصابه|مواجهات|مواجهه|تصريح|بيان|" +
            "schedule|fixtures|results|standings|score|scores|highlights|news)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    private const val YT = "(?:(?:ال|بال|لل)?يوتيوب|youtube)"
    private const val ASK = "(?:ابحث|ابحثلي|دور|دورلي|شغل|شغلي|شوف|شوفلي|هات|هاتلي|جيب|جيبلي|search|play|find)"
    private val YOUTUBE_REQUEST = Regex(
        "(?<![\\p{L}])$ASK(?![\\p{L}])[^.؟?\n]{0,60}(?<![\\p{L}])$YT(?![\\p{L}])|" +
            "(?<![\\p{L}])$YT(?![\\p{L}])[^.؟?\n]{0,30}(?<![\\p{L}])$ASK(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** طلب صريح للبحث أو التشغيل من يوتيوب — يعمل في الوضع العام أيضاً. */
    fun asksYouTube(text: String): Boolean =
        text.length <= 400 && !text.contains("http") &&
            YOUTUBE_REQUEST.containsMatchIn(com.lion.ai.agent.TextNorm.forMatch(text))

    /** يحذف «ابحث في يوتيوب عن» فيبقى موضوع البحث. */
    internal fun youTubeTopic(query: String): String =
        query.replace(
            Regex("(?<![\\p{L}])(?:$ASK|لي|في|على|من|عن|$YT|on|for)(?![\\p{L}])", RegexOption.IGNORE_CASE), " "
        ).replace(Regex("\\s+"), " ").trim().ifBlank { query }

    /** هل هذا الطلب يريد تشغيل وسائط فعلًا (فعل طلب + كلمة وسائط)؟ دالة نقية قابلة للاختبار. */
    fun shouldBuild(text: String): Boolean {
        val t = text.trim()
        if (asksYouTube(t) || PlatformSearch.isPlatformRequest(t)) return true
        if (t.length < 6 || t.length > 400 || t.contains("http") || t.contains("```")) return false
        val norm = com.lion.ai.agent.TextNorm.forMatch(t)
        // سؤال معلومات/مواعيد/نتائج/أخبار بلا فعل تشغيل صريح: بحث ويب عادي لا طلب وسائط.
        if (INFO_WORDS.containsMatchIn(norm) && !STRONG_PLAY.containsMatchIn(norm)) return false
        if (PLAYABLE_WORD.containsMatchIn(norm) && PLAY_VERB.containsMatchIn(norm)) return true
        // LION-MEDIA-SHORT: طلب مختصر بلا فعل صريح («اغنية ام كلثوم»، «فيلم العائدون») كان لا يُبنى
        // فيعتذر المزود عن التشغيل. نبنيه ما دام ليس سؤالاً معرفياً.
        if (QUESTION_START.containsMatchIn(norm)) return false
        return PLAYABLE_WORD.containsMatchIn(norm) && t.length <= 60 && !t.contains('?') && !t.contains('؟')
    }

    /** ما يدل على أن المستخدم يتكلم أو يطلب عملاً على ملف، لا تشغيلاً (الصيغ بعد TextNorm.forMatch). */
    private val NOT_A_PLAY_COMMAND = Regex(
        "(?<![\\p{L}])(?:و|ف)?(?:ال)?(?:عدل|عدلي|تعديل|تعدل|قص|اقص|قطع|دمج|ادمج|اضف|اضافه|احذف|حذف|حول|تحويل|اضغط|ضغط|" +
            "ترجم|ترجمه|لخص|تلخيص|اشرح|شرح|صف|حلل|تحليل|اقرا|استخرج|صمم|اكتب|لون|الوان|فلتر|خلفيه|مونتاج|" +
            "هذا|هذه|هاذا|المرفق|لماذا|ليش|كيف|لا|ما|مو|مش|ليس|بدون|لم|لن|ثم|" +
            "edit|trim|cut|merge|convert|translate|explain|why|how|not)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /**
     * LION-UNDERSTAND-FIRST: الأمر الوحيد الذي ينفّذه التطبيق من تلقائه هو أمر تشغيل صريح وقصير
     * («شغل أغنية فيروز»). أي طلب آخر، ولو ذكر «فيديو» أو «أغنية»، يصل إلى المزود ليفهمه أولاً.
     */
    fun isPlainPlayCommand(text: String): Boolean {
        val t = text.trim()
        if (t.length > 90 || '\n' in t || "uploads/" in t || "media/" in t || !shouldBuild(t)) return false
        val norm = com.lion.ai.agent.TextNorm.forMatch(t)
        if (NOT_A_PLAY_COMMAND.containsMatchIn(norm)) return false
        return asksYouTube(t) || PlatformSearch.isPlatformRequest(t) || STRONG_PLAY.containsMatchIn(norm) ||
            norm.startsWith("عرض ")
    }

    fun enabled(prefs: SharedPreferences): Boolean = prefs.getBoolean(PREF_ENABLED, true)

    /**
     * يجلب النتائج ويرسم الكتلة: مواقع المستخدم المفعّلة أولًا (حسب تصنيفها مع بقاء البقية
     * احتياطًا)، ثم يوتيوب عبر MediaBrowser. البحثان يعملان معاً، وكل منهما بميزانية زمنية؛
     * ما وصل في الوقت يُسلَّم وما تأخر يُترك بدل تعليق الرد. شبكة داخل الدالة؛ المستدعي يناديها من IO.
     */
    suspend fun build(prefs: SharedPreferences, prompt: String, ytLimit: Int = 6): String =
        buildFull(prefs, prompt, ytLimit).block

    /** نتيجة البناء: الكتلة المحقونة للمزود + أفضل 2–3 بطاقات تُعرض على الشاشة مهما كان رد المزود. */
    data class Built(val block: String, val picks: List<Pick>, val reply: String = "") {
        companion object { val EMPTY = Built("", emptyList()) }
    }

    data class Pick(val title: String, val url: String, val fromYouTube: Boolean)

    suspend fun buildFull(prefs: SharedPreferences, prompt: String, ytLimit: Int = 6, root: java.io.File? = null, previous: String = ""): Built {
        val raw = com.lion.ai.web.WebGrounding.buildQuery(prompt)
        if (raw.isBlank()) return Built.EMPTY
        // منصة أو موقع مسمّى ⇒ نتائجه وحده، لا يوتيوب بدلاً منه.
        val platform = PlatformSearch.named(prompt)
        val site = if (platform == null && !asksYouTube(prompt)) {
            PlatformSearch.namedSite(SiteRegistry.load(prefs), prompt)
        } else null
        if (platform != null || site != null) return buildNamed(prefs, prompt, previous, platform, site)
        val query = PlatformSearch.youTubeQuery(prompt, if (asksYouTube(prompt)) youTubeTopic(raw) else raw)
        val movie = query.startsWith("فيلم")
        // منصات لها واجهة بحث: تُسأل لطلبات الأفلام إن فعّلها المستخدم (لا تحل محل يوتيوب).
        val enabledDomains = SiteRegistry.enabledSites(SiteRegistry.load(prefs)).map { it.domain }
        val extraJobs = listOf(PlatformSearch.Platform.DAILYMOTION, PlatformSearch.Platform.ARCHIVE)
            .filter { p -> movie && enabledDomains.any { it.endsWith(p.domain) } }
            .map { p ->
                TimeBox.start(emptyList<Pick>()) {
                    PlatformSearch.search(p, PlatformSearch.platformQuery(prompt), true, 2)
                }
            }

        val ytJob = TimeBox.start(emptyList<MediaBrowser.SearchHit>()) { MediaBrowser.search(query, ytLimit) }
        val siteJob = TimeBox.start(emptyList<WebSource>()) {
            SiteRegistry.sources(
                prefs, query, limitPerSite = 2, maxSites = 8, budgetMs = SITES_BUDGET_MS - 500L,
                categories = com.lion.ai.web.SearchRouter.mediaCategories(query)
            )
        }
        val songJob = TimeBox.start(emptyList<Pick>()) {
            if (SongPreviews.wants(prompt)) SongPreviews.search(query) else emptyList()
        }
        val channelJob = TimeBox.start(emptyList<Pick>()) {
            // root غير نهائي في حالات نادرة (مساحة العمل غير جاهزة): لا نسقط التطبيق،
            // بل نرجع قائمة فارغة وتستمر نتائج يوتيوب والمواقع كالمعتاد.
            if (root == null) return@start emptyList()
            val name = channelQuery(prompt)
            if (name.isBlank()) emptyList()
            else StreamEngine.Iptv.search(root, name, 2).map { Pick("📺 " + it.name, it.url, false) }
        }
        val soundJob = TimeBox.start(emptyList<Pick>()) {
            if (SongPreviews.wants(prompt)) SoundCloudSearch.search(SongPreviews.term(query)) else emptyList()
        }
        val end = System.currentTimeMillis() + TOTAL_BUDGET_MS
        // محركات البحث وصفحاتها والصفحة الرئيسية ليست وسائط تُشغَّل، ولو كانت ضمن فهرس المستخدم.
        val siteHits = TimeBox.await(siteJob, SITES_BUDGET_MS, emptyList())
            .filter { playableCandidate(it.url) }.distinctBy { it.url }
            .let { spreadByHost(it) }.take(8)
        val ytHits = TimeBox.await(ytJob, TimeBox.remaining(end), emptyList())

        val siteLines = StringBuilder()
        siteHits.forEach { s ->
            val label = s.title.ifBlank { s.url.substringAfterLast('/') }
            siteLines.append("• ").append(label.take(90)).append('\n')
                .append("  ").append(s.url).append('\n')
                .append("  ").append(MediaLinks.marker(s.url)).append('\n')
        }

        val ytLines = StringBuilder()
        ytHits.take(ytLimit).forEachIndexed { index, hit ->
            ytLines.append(index + 1).append(". ").append(hit.title.take(100))
            if (hit.channel.isNotBlank()) ytLines.append(" — ").append(hit.channel)
            ytLines.append('\n').append("   ").append(MediaLinks.marker(hit.url)).append('\n')
        }

        val previews = TimeBox.await(songJob, TimeBox.remaining(end), emptyList())
        previews.forEach { siteLines.append("• ").append(it.title).append("\n  ").append(MediaLinks.marker(it.url)).append('\n') }

        val channels = TimeBox.await(channelJob, TimeBox.remaining(end), emptyList())
        val sounds = TimeBox.await(soundJob, TimeBox.remaining(end), emptyList())
        (channels + sounds).forEach { siteLines.append("• ").append(it.title).append("\n  ").append(MediaLinks.marker(it.url)).append('\n') }

        val extras = extraJobs.flatMap { TimeBox.await(it, TimeBox.remaining(end), emptyList()) }
        extras.forEach { siteLines.append("• ").append(it.title).append("\n  ").append(MediaLinks.marker(it.url)).append('\n') }

        if (siteLines.isBlank() && ytLines.isBlank()) return Built.EMPTY
        val picks = pickCards(
            yt = ytHits.map { Pick(it.title, it.url, true) },
            sites = channels.take(1) + sounds.take(1) + extras.take(2) + previews.take(if (sounds.isEmpty()) 1 else 0) + siteHits.filter { isDirectMedia(it.url) }.map { Pick(it.title.ifBlank { it.url }, it.url, false) },
            max = 6
        )
        return Built(render(query, siteLines.toString(), ytLines.toString()), picks)
    }

    private suspend fun buildNamed(
        prefs: SharedPreferences,
        prompt: String,
        previous: String,
        platform: PlatformSearch.Platform?,
        site: SiteRegistry.Site?
    ): Built {
        val label = platform?.label ?: site!!.name
        val own = site?.name.orEmpty()
        // «من موقع فيميو» وحدها تعني موضوع الرسالة السابقة.
        val subject = if (PlatformSearch.platformQuery(prompt, own).isBlank()) previous else prompt
        val movie = subject.contains("فيلم") || subject.contains("افلام") || subject.contains("أفلام")
        val query = if (platform != null) PlatformSearch.platformQuery(subject, own)
            else PlatformSearch.title(subject, own).ifBlank { com.lion.ai.web.WebGrounding.buildQuery(subject) }
        if (query.isBlank()) return Built("", emptyList(), "ماذا تريد أن أبحث عنه في $label؟ اذكر اسماً أو نوعاً.")
        val job = TimeBox.start(emptyList<Pick>()) {
            if (platform != null) PlatformSearch.search(platform, query, movie)
            else SiteRegistry.sourcesFrom(site!!, query, 5, SITES_BUDGET_MS)
                .filter { playableCandidate(it.url) }.map { Pick(it.title.ifBlank { it.url }, it.url, false) }
        }
        val picks = TimeBox.await(job, TOTAL_BUDGET_MS, emptyList()).distinctBy { it.url }.take(5)
        val page = if (platform != null) PlatformSearch.searchPage(platform, query)
            else SiteRegistry.searchUrl(site!!, query) ?: site.url
        if (picks.isEmpty()) {
            val domain = platform?.domain ?: site!!.domain
            if (com.lion.ai.web.SiteAdapters.isBlocked(domain) && platform != PlatformSearch.Platform.SOUNDCLOUD) {
                return Built("", emptyList(), "$label لا يسمح للتطبيق بقراءة نتائجه. افتح البحث فيه من هنا: $page")
            }
            return Built("", emptyList(), "لم أستخرج من $label نتائج لـ«$query» تلقائياً. ابحث فيه مباشرة: $page")
        }
        val reply = buildString {
            append("🎬 من ").append(label).append(" («").append(query).append("»):")
            picks.forEach { append("\n\n🌐 ").append(it.title.take(90)).append('\n').append(MediaLinks.marker(it.url)) }
        }
        return Built(render(query, reply, ""), picks, reply)
    }

    /** نتيجة من كل موقع أولاً ثم الثانية: لا يستأثر موقع واحد بالبطاقات. */
    private fun spreadByHost(list: List<WebSource>): List<WebSource> {
        val seen = HashMap<String, Int>()
        return list.map { item ->
            val host = item.url.substringAfter("://").substringBefore('/')
            val round = seen.getOrDefault(host, 0)
            seen[host] = round + 1
            round to item
        }.sortedBy { it.first }.map { it.second }
    }

    private val LIVE_TV = Regex("(?<![\\p{L}])(?:ال)?(?:قناه|قناة|قنوات|بث|channel|live tv)(?![\\p{L}])", RegexOption.IGNORE_CASE)
    private val LIVE_FILLER = Regex(
        "(?<![\\p{L}])(?:ال)?(?:شغل|شغّل|اريد|أريد|بدي|هات|شاهد|مشاهده|مشاهدة|انقل|نقل|لي|قناه|قناة|قنوات|بث|مباشر|حي|channel|live|tv|watch|play)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /** اسم القناة المطلوبة للبحث في قوائم IPTV العامة، أو "" إن لم يكن الطلب بثاً تلفزيونياً. */
    internal fun channelQuery(prompt: String): String =
        if (!LIVE_TV.containsMatchIn(prompt)) ""
        else prompt.replace(LIVE_FILLER, " ").replace(Regex("\\s+"), " ").trim()

    private val ENGINE_HOSTS = setOf(
        "google", "bing", "duckduckgo", "yandex", "yahoo", "brave", "mojeek", "startpage", "ecosia"
    )

    private val DIRECT_MEDIA = Regex("\\.(?:mp4|m3u8|mpd|webm|mp3|m4a|aac|ogg)(?:\\?.*)?$", RegexOption.IGNORE_CASE)

    /** بطاقة التشغيل التلقائية لملف أو بث مباشر فقط؛ صفحات المواقع كثيراً ما لا تعمل في المشغّل. */
    internal fun isDirectMedia(url: String): Boolean = DIRECT_MEDIA.containsMatchIn(url)

    /** يستبعد محركات البحث وصفحات النتائج والصفحات الرئيسية. دالة نقية. */
    internal fun playableCandidate(url: String): Boolean {
        val uri = runCatching { java.net.URI(url.trim().replace(" ", "%20")) }.getOrNull() ?: return false
        val labels = uri.host?.lowercase()?.split('.') ?: return false
        if (labels.dropLast(1).any { it in ENGINE_HOSTS }) return false
        val path = uri.rawPath.orEmpty().lowercase()
        val query = uri.rawQuery.orEmpty().lowercase()
        if ((path.isEmpty() || path == "/") && query.isEmpty()) return false
        if (path.split('/').any { it == "search" || it == "results" }) return false
        return query.split('&').none { it.substringBefore('=') in setOf("q", "s", "search", "search_query") }
    }

    /**
     * يوتيوب مورد أساسي دائماً (أول نتيجة) ثم موقعان من مواقع المستخدم؛ إن غاب أحد المصدرين
     * يُكمَّل العدد من الآخر. 3 بطاقات كحد أقصى بلا تكرار. دالة نقية قابلة للاختبار.
     */
    internal fun pickCards(yt: List<Pick>, sites: List<Pick>, max: Int = 3): List<Pick> {
        val out = ArrayList<Pick>()
        fun add(p: Pick) { if (out.size < max && out.none { it.url == p.url }) out.add(p) }
        yt.firstOrNull()?.let(::add)
        sites.take(2).forEach(::add)
        yt.drop(1).forEach(::add)
        sites.drop(2).forEach(::add)
        return out
    }

    /**
     * يضمن ظهور بطاقات التشغيل على الشاشة حتى لو لم يكتب المزود أي علامة [[MEDIA:]]
     * (مزود ضعيف/صفحة ويب/اعتذار). إن كتب المزود علامات فلا يُضاف شيء، وردود الأخطاء لا تُلحق.
     */
    fun ensureCards(reply: String, picks: List<Pick>): String {
        if (picks.isEmpty() || reply.isBlank()) return reply
        if (reply.contains(MediaLinks.MARKER_OPEN) || reply.trimStart().startsWith("⚠️")) return reply
        // المزود يسأل ليفهم الطلب: لا نلصق بطاقات تحت سؤاله.
        if (reply.trimEnd().endsWith("؟") || reply.trimEnd().endsWith("?")) return reply
        return buildString {
            append(reply.trimEnd())
            append("\n\n")
            picks.forEach { p ->
                append(if (p.fromYouTube) "▶️ " else "🌐 ").append(p.title.take(90)).append('\n')
                append(MediaLinks.marker(p.url)).append("\n\n")
            }
        }.trimEnd()
    }

    /**
     * LION-MEDIA-DIRECT: رد محلي جاهز لطلب تشغيل وُجدت له نتائج، بنفس صيغة رد المزود
     * (سطر عنوان ثم [[MEDIA:رابط]]) فتُرسم بطاقات التشغيل وتُفتح شاشة التلفزيون مباشرة.
     * يغني عن انتظار مزوّد أو حلقة أدوات تستغرق دقائق في طلب أغنية واحدة.
     * دالة نقية قابلة للاختبار.
     */
    fun directReply(prompt: String, picks: List<Pick>): String {
        if (picks.isEmpty()) return ""
        val query = com.lion.ai.web.WebGrounding.buildQuery(prompt)
        return buildString {
            append("🎬 نتائج «").append(query.ifBlank { prompt.trim() }.take(80))
                .append("» — اختر ما تريد تشغيله:")
            if (picks.none { it.fromYouTube }) {
                append("\n\nلم يردّ بحث يوتيوب في الوقت المحدد. ابحث فيه مباشرة: ")
                    .append(MediaLinks.youTubeSearchUrl(query.ifBlank { prompt.trim() }))
            }
            if (SongPreviews.wants(prompt)) {
                append("\n\nابحث في ساوند كلاود: ").append(SoundCloudSearch.searchUrl(SongPreviews.term(query)))
            }
            picks.forEach { p ->
                append("\n\n")
                append(if (p.fromYouTube) "▶️ " else "🌐 ").append(p.title.take(90)).append('\n')
                append(MediaLinks.marker(p.url))
            }
        }
    }

    /** رسم الكتلة — دالة نقية قابلة للاختبار. */
    internal fun render(query: String, siteLines: String, ytLines: String): String = buildString {
        appendLine()
        appendLine("=== 🎬 نتائج وسائط جاهزة للتشغيل (طلب المستخدم: $query) ===")
        appendLine("هذه نتائج حقيقية جلبها التطبيق الآن من مواقع المستخدم المفعّلة ومن يوتيوب.")
        if (siteLines.isNotBlank()) {
            appendLine("من مواقع المستخدم (الأولوية الأولى والمميزة):")
            append(siteLines.trimEnd())
            appendLine()
        }
        if (ytLines.isNotBlank()) {
            appendLine("من يوتيوب:")
            append(ytLines.trimEnd())
            appendLine()
        }
        appendLine(
            "التوجيه الإلزامي: اختر النتيجة الأنسب والأكثر مطابقة لطلب المستخدم واكتبها بعلامة " +
                "[[MEDIA:الرابط]] في سطر مستقل — تُفتح فورًا في شاشة التلفزيون وتُشغَّل، " +
                "ولو كانت صفحة بث يستخرج التطبيق رابط البث الحقيقي منها ويشغّله حيًّا. " +
                "قدّم 2 إلى 3 نتائج من مصادر مختلفة: يوتيوب مورد أساسي (نتيجة واحدة على الأقل منه) ثم نتيجة أو اثنتان من مواقع المستخدم، " +
                "ولطلب فيلم/أغنية/مباراة اكتب العنوان المطابق بالضبط لا رابطًا مجردًا. " +
                "إن لم يكن قصد المستخدم التشغيل فتجاهل هذه النتائج كلها وأجب عن طلبه. " +
                "لا تعتذر عن التشغيل ولا تقل إنك لا تستطيع؛ وإن لم تُطابق أي نتيجة الطلب فقل ذلك بوضوح واقترح صياغة أخرى."
        )
    }.trim()
}
