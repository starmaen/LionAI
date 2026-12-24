package com.lion.ai.web

/**
 * موجّه البحث (LION-ROUTER): يصنّف السؤال ويقرّر أي القنوات تُسأل أولاً.
 *
 * المشكلة التي يحلّها: كل مسار بحث كان يسأل كل شيء بلا تمييز (أكثر من 15 محركاً ومصدراً معاً، ومواقع
 * المستخدم بالترتيب الذي أُضيفت به) فيختلط سؤال السياسة بنتائج GitHub، وسؤال الأغنية بمواقع الأخبار،
 * وكل إصلاح لجهة (يوتيوب مثلاً) كان يُفسد جهة أخرى لأنها كلها تشترك في قرار واحد غير منظّم.
 *
 * هنا القرار في مكان واحد نقي بلا شبكة وبلا اعتماد على أندرويد (قابل للاختبار):
 *  - [plan] يعيد خطة: المجال، وتصنيفات مواقع المستخدم بالأولوية، وأي قنوات عامة تدخل الموجة الأولى.
 *  - لا شيء يُحذف نهائياً: ما لم يدخل الموجة الأولى يدخل «موجة الاحتياط» إن لم تكفِ النتائج،
 *    فيبقى الوصول إلى كل المواقع والخوادم المفعّلة ممكناً، لكن بحسب نوع السؤال لا عشوائياً.
 *  - يوتيوب قناة مستقلة عن المواقع ([Plan.youtube]): تعطّل موقع أو خادم لا يمسّها وبالعكس.
 */
object SearchRouter {

    enum class Domain {
        POLITICS, SPORTS, MUSIC, MOVIES, NEWS, BUSINESS, SCIENCE, RESEARCH, DEVS, APPS, CULTURE, ARTS, SOCIETY, GENERAL
    }

    /** خطة بحث واحدة لسؤال واحد. */
    data class Plan(
        val domain: Domain,
        /** تصنيفات مواقع المستخدم بالأولوية (ما يطابق السؤال أولاً، ثم «general» تلقائياً). */
        val siteCategories: List<String>,
        /** يوتيوب ضمن الموجة الأولى (أغنية/فيلم/بث/ملخص/فيديو). */
        val youtube: Boolean,
        /** خلاصات الأخبار (Google/Bing News + NewsHub). */
        val news: Boolean,
        /** موسوعة (ويكيبيديا). */
        val encyclopedia: Boolean,
        /** مصادر المطورين (StackOverflow/GitHub/HackerNews). */
        val dev: Boolean,
        /** مجتمعات النقاش (Reddit). */
        val community: Boolean,
        /** بحث أكاديمي (arXiv/Semantic Scholar). */
        val academic: Boolean,
        /** طلب بث/نقل مباشر. */
        val live: Boolean,
        /** طلب تشغيل/مشاهدة/استماع/تنزيل صريح. */
        val mediaIntent: Boolean
    ) {
        /** أول تصنيف مواقع مطابق أو "" إن كان السؤال عاماً. */
        val primaryCategory: String get() = siteCategories.firstOrNull().orEmpty()
    }

    private val WEIGHTED: Map<Domain, List<Pair<String, Int>>> = mapOf(
        Domain.SPORTS to listOf(
            "مباراه" to 3, "مباريات" to 3, "دوري" to 2, "كاس" to 1, "اهداف" to 2, "هدف" to 1, "لاعب" to 2,
            "لاعبين" to 2, "نادي" to 2, "منتخب" to 3, "رياضه" to 3, "رياضي" to 3, "رياضيه" to 3,
            "بطوله" to 2, "ملعب" to 2, "تشكيله" to 2, "كره القدم" to 3, "كره السله" to 3,
            "ريال مدريد" to 3, "برشلونه" to 3, "ليفربول" to 3, "مانشستر" to 3, "ارسنال" to 3, "تشيلسي" to 3,
            "الهلال" to 2, "النصر" to 2, "الاهلي" to 2, "الزمالك" to 2, "الاتحاد" to 1,
            "ميسي" to 3, "رونالدو" to 3, "football" to 3, "soccer" to 3, "match" to 2, "league" to 2,
            "goal" to 1, "goals" to 2, "nba" to 3, "ufc" to 3, "tennis" to 3, "premier" to 2, "laliga" to 3,
            "champions" to 2, "basketball" to 3, "fixtures" to 3, "highlights" to 2
        ),
        Domain.MUSIC to listOf(
            "اغنيه" to 3, "اغاني" to 3, "اغنيات" to 3, "انشوده" to 3, "اناشيد" to 3, "موسيقي" to 3,
            "كليب" to 3, "البوم" to 3, "مغني" to 3, "مطرب" to 3, "ريمكس" to 3, "كلمات اغنيه" to 3,
            "حفله غنائيه" to 3, "song" to 3, "songs" to 3, "music" to 3, "album" to 3, "singer" to 3,
            "mp3" to 3, "lyrics" to 3, "soundcloud" to 3, "spotify" to 3, "playlist" to 3
        ),
        Domain.MOVIES to listOf(
            "فيلم" to 3, "افلام" to 3, "مسلسل" to 3, "مسلسلات" to 3, "حلقه" to 2, "حلقات" to 2,
            "موسم" to 1, "ممثل" to 2, "ممثله" to 2, "سينما" to 3, "كرتون" to 3, "انمي" to 3,
            "تريلر" to 3, "مترجم" to 2, "movie" to 3, "movies" to 3, "film" to 3, "series" to 2,
            "episode" to 2, "season" to 1, "trailer" to 3, "anime" to 3, "cartoon" to 3, "imdb" to 3,
            "netflix" to 3
        ),
        Domain.NEWS to listOf(
            "خبر" to 3, "اخبار" to 3, "عاجل" to 3, "تقرير" to 1, "تطورات" to 2, "مستجدات" to 3,
            "news" to 3, "breaking" to 3, "headline" to 3, "headlines" to 3, "latest" to 1
        ),
        // LION-ECONOMY: كانت أسئلة الاقتصاد/الأسهم/النفط/العملات تصنف «عاماً» فلا أخبار ولا
        // مواقع اقتصادية تُستدعى. الآن مجال مستقل له تصنيفه وخلاصاته.
        Domain.BUSINESS to listOf(
            "اقتصاد" to 3, "اقتصادي" to 3, "اقتصاديه" to 3, "اسهم" to 3, "سهم" to 2, "بورصه" to 3,
            "نفط" to 3, "ذهب" to 2, "عمله" to 1, "عملات" to 2, "دولار" to 2, "بيتكوين" to 3,
            "تضخم" to 3, "بنك" to 2, "بنوك" to 2, "ميزانيه" to 2, "تجاره" to 2, "شركه" to 1,
            "market" to 2, "stocks" to 3, "economy" to 3, "economic" to 3, "inflation" to 3,
            "bitcoin" to 3, "oil" to 2, "gold" to 2, "dollar" to 2, "finance" to 3, "business" to 3, "trade" to 2
        ),
        Domain.POLITICS to listOf(
            "سياسه" to 3, "سياسي" to 3, "سياسيه" to 3, "رئيس" to 2, "رئاسه" to 2, "حكومه" to 3,
            "وزير" to 2, "وزاره" to 2, "انتخابات" to 3, "برلمان" to 3, "دبلوماسي" to 3, "عقوبات" to 3,
            "حرب" to 2, "هدنه" to 3, "مفاوضات" to 3, "قمه" to 1, "سفير" to 2, "حزب" to 2,
            "الامم المتحده" to 3, "مجلس الامن" to 3, "الاتحاد الاوروبي" to 3, "ناتو" to 3,
            "politics" to 3, "political" to 3, "president" to 2, "government" to 3, "election" to 3,
            "elections" to 3, "parliament" to 3, "minister" to 2, "sanctions" to 3, "ceasefire" to 3,
            "nato" to 3, "diplomatic" to 3, "congress" to 2, "senate" to 2
        ),
        Domain.SCIENCE to listOf(
            "علوم" to 3, "علمي" to 2, "علميه" to 2, "فيزياء" to 3, "كيمياء" to 3, "احياء" to 3,
            "فضاء" to 3, "ناسا" to 3, "مجره" to 3, "كوكب" to 2, "جينات" to 3, "لقاح" to 3,
            "طب" to 2, "الطب" to 2, "science" to 3, "physics" to 3, "chemistry" to 3, "biology" to 3,
            "medicine" to 3, "space" to 2, "nasa" to 3, "astronomy" to 3, "climate" to 3, "quantum" to 3,
            "vaccine" to 3
        ),
        Domain.RESEARCH to listOf(
            "ابحاث" to 3, "دراسه علميه" to 3, "دراسات" to 2, "بحث علمي" to 3, "ورقه بحثيه" to 3,
            "مجله علميه" to 3, "رساله ماجستير" to 3, "research" to 3, "paper" to 3, "papers" to 3,
            "arxiv" to 3, "journal" to 3, "scholar" to 3, "thesis" to 3, "doi" to 3, "citation" to 3
        ),
        Domain.DEVS to listOf(
            "برمجه" to 3, "مبرمج" to 3, "كود" to 2, "خطا برمجي" to 3, "bug" to 3, "error" to 2,
            "exception" to 3, "api" to 3, "github" to 3, "stackoverflow" to 3, "kotlin" to 3, "java" to 3,
            "python" to 3, "javascript" to 3, "typescript" to 3, "android" to 2, "gradle" to 3,
            "docker" to 3, "linux" to 2, "npm" to 3, "library" to 2, "framework" to 3, "compile" to 3,
            "sdk" to 3, "regex" to 3, "sql" to 3, "git" to 3, "termux" to 3, "function" to 1,
            "compose" to 2, "react" to 2, "rust" to 2, "golang" to 3
        ),
        Domain.APPS to listOf(
            "تطبيق" to 3, "تطبيقات" to 3, "apk" to 3, "متجر" to 2, "بلاي ستور" to 3, "جوجل بلاي" to 3,
            "app store" to 3, "playstore" to 3, "لعبه" to 2, "العاب" to 2, "app" to 2, "apps" to 3
        ),
        Domain.CULTURE to listOf(
            "تاريخ" to 3, "تراث" to 3, "ادب" to 3, "شعر" to 2, "روايه" to 3, "كتاب" to 2, "كتب" to 2,
            "مكتبه" to 2, "حضاره" to 3, "لغه" to 1, "history" to 3, "literature" to 3, "poetry" to 3,
            "book" to 2, "books" to 2, "novel" to 3, "heritage" to 3
        ),
        Domain.ARTS to listOf(
            "فنون" to 3, "لوحه" to 3, "معرض" to 2, "مسرح" to 3, "تشكيلي" to 3, "فنان" to 2, "نحت" to 3,
            "painting" to 3, "gallery" to 3, "theatre" to 3, "theater" to 3, "sculpture" to 3
        ),
        Domain.SOCIETY to listOf(
            "مجتمع" to 3, "اجتماعي" to 3, "حقوق الانسان" to 3, "حقوق" to 2, "لاجئين" to 3, "تعليم" to 2,
            "اسره" to 2, "نساء" to 2, "اطفال" to 1, "society" to 3, "social" to 2, "rights" to 2,
            "refugees" to 3, "education" to 2
        )
    )

    /** نظام التفضيل عند التعادل: الأخص أولاً. */
    private val TIE_ORDER = listOf(
        Domain.MUSIC, Domain.MOVIES, Domain.SPORTS, Domain.DEVS, Domain.APPS, Domain.RESEARCH,
        Domain.SCIENCE, Domain.POLITICS, Domain.BUSINESS, Domain.NEWS, Domain.ARTS, Domain.CULTURE, Domain.SOCIETY
    )

    private val LIVE = listOf("بث مباشر", "مباشر", "بث", "نقل مباشر", "live", "stream", "streaming", "يلا شوت", "بث حي")
    private val PLAY = listOf(
        "شغل", "شغلي", "تشغيل", "شاهد", "اشاهد", "مشاهده", "شوف", "شوفلي", "استمع", "اسمع", "استماع",
        "نزل", "حمل", "تحميل", "تنزيل", "اعرض", "ارني", "ورني", "play", "watch", "listen", "download"
    )
    private val VIDEO_WORDS = listOf("فيديو", "فيديوهات", "مقطع", "مقاطع", "اهداف المباراه", "video", "clip", "highlights")

    /** تطبيع عربي موحّد (تشكيل/أ إ آ/ة/ى) + أحرف صغيرة. */
    internal fun norm(text: String): String =
        text.lowercase()
            .replace(Regex("[\\u064B-\\u0652\\u0640]"), "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ة', 'ه').replace('ى', 'ي')

    private fun tokensOf(normalized: String): List<String> =
        normalized.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private val PREFIXES = listOf("و", "ف", "ب", "ل", "ك")

    /** صيغ الكلمة بعد نزع السوابق الشائعة (ال/لل/و/ف/ب/ل/ك + ال). */
    private fun variants(token: String): List<String> {
        val out = LinkedHashSet<String>()
        out.add(token)
        if (token.startsWith("لل") && token.length > 4) out.add(token.removePrefix("لل"))
        if (token.startsWith("ال") && token.length > 3) out.add(token.removePrefix("ال"))
        for (p in PREFIXES) {
            if (token.length > 3 && token.startsWith(p)) out.add(token.removePrefix(p))
            if (token.length > 5 && token.startsWith(p + "ال")) out.add(token.removePrefix(p + "ال"))
        }
        return out.toList()
    }

    private fun matchesKeyword(text: String, tokens: List<String>, keyword: String): Boolean {
        if (keyword.contains(' ')) return text.contains(keyword)
        for (tok in tokens) {
            for (v in variants(tok)) {
                if (v == keyword) return true
                // جذع: «مباري» داخل «مباريات»؛ يُسمح به للكلمات الطويلة فقط كي لا تلتقط كلمات قصيرة غير ذات صلة.
                if (keyword.length >= 5 && v.length > keyword.length && v.startsWith(keyword)) return true
            }
        }
        return false
    }

    private fun anyKeyword(text: String, tokens: List<String>, words: List<String>): Boolean =
        words.any { matchesKeyword(text, tokens, it) }

    /** درجة كل مجال (تُستعمل للاختبار والتشخيص أيضاً). */
    internal fun scores(text: String): Map<Domain, Int> {
        val n = norm(text)
        val tokens = tokensOf(n)
        val out = LinkedHashMap<Domain, Int>()
        for ((domain, list) in WEIGHTED) {
            var s = 0
            for ((kw, w) in list) if (matchesKeyword(n, tokens, kw)) s += w
            if (s > 0) out[domain] = s
        }
        return out
    }

    /** الخطة الكاملة لسؤال. نقية وسريعة (لا شبكة). */
    fun plan(query: String): Plan {
        val n = norm(query)
        val tokens = tokensOf(n)
        val sc = scores(query)
        val live = anyKeyword(n, tokens, LIVE)
        val play = anyKeyword(n, tokens, PLAY)
        val video = anyKeyword(n, tokens, VIDEO_WORDS)
        val summary = anyKeyword(n, tokens, listOf("ملخص", "ملخصات"))
        val recency = anyKeyword(n, tokens, listOf("اليوم", "الان", "اخر", "جديد", "حاليا", "today", "latest", "now", "current"))

        var domain = Domain.GENERAL
        if (sc.isNotEmpty()) {
            val best = sc.values.maxOrNull() ?: 0
            domain = TIE_ORDER.first { (sc[it] ?: 0) == best }
        }
        // «بث مباشر» بلا مجال آخر ظاهر غالباً مباراة/حدث: توجَّه للرياضة بدل العام.
        if (live && domain == Domain.GENERAL) domain = Domain.SPORTS
        // أخبار + مجال أخص (سياسة/رياضة…): الأخص يربح لكن الأخبار تبقى قناة مفعّلة.
        val newsToo = (sc[Domain.NEWS] ?: 0) > 0

        val cats: List<String> = when (domain) {
            Domain.POLITICS -> listOf("politics", "news", "society")
            Domain.SPORTS -> if (live || play) listOf("sports") else listOf("sports", "news")
            Domain.MUSIC -> listOf("music")
            Domain.MOVIES -> listOf("movies")
            Domain.NEWS -> listOf("news", "politics", "society")
            Domain.BUSINESS -> listOf("business", "news")
            Domain.SCIENCE -> listOf("science", "research")
            Domain.RESEARCH -> listOf("research", "science")
            Domain.DEVS -> listOf("devs")
            Domain.APPS -> listOf("apps", "devs")
            Domain.CULTURE -> listOf("culture", "arts")
            Domain.ARTS -> listOf("arts", "culture")
            Domain.SOCIETY -> listOf("society", "news")
            Domain.GENERAL -> emptyList()
        }

        val youtube = when (domain) {
            Domain.MUSIC, Domain.MOVIES -> true
            Domain.SPORTS -> live || play || video || summary
            // «تحميل تطبيق/مكتبة» ليس طلب فيديو: لا يوتيوب لأسئلة التطبيقات والبرمجة.
            Domain.APPS, Domain.DEVS -> false
            else -> play || video || live
        }
        val news = newsToo || when (domain) {
            Domain.POLITICS, Domain.NEWS, Domain.BUSINESS, Domain.SPORTS, Domain.SCIENCE, Domain.SOCIETY -> true
            Domain.GENERAL -> recency // السؤال العام لا يستدعي الأخبار إلا إن بدا راهناً (اليوم/الآن/آخر…).
            else -> false
        }
        val mediaOnly = (domain == Domain.MUSIC || domain == Domain.MOVIES) && (play || live)
        val encyclopedia = !mediaOnly && when (domain) {
            Domain.DEVS, Domain.APPS, Domain.MUSIC -> false
            Domain.SPORTS -> !live && !play
            else -> true
        }
        val dev = domain == Domain.DEVS || domain == Domain.APPS
        val community = domain == Domain.DEVS || domain == Domain.APPS
        val academic = domain == Domain.RESEARCH || domain == Domain.SCIENCE
        return Plan(
            domain = domain,
            siteCategories = cats,
            youtube = youtube,
            news = news,
            encyclopedia = encyclopedia,
            dev = dev,
            community = community,
            academic = academic,
            live = live,
            mediaIntent = play || live
        )
    }

    /**
     * تصنيفات مواقع الوسائط لطلب تشغيل/مشاهدة: تصنيف السؤال إن ظهر، وإلا كل تصنيفات الوسائط
     * (أغاني وأفلام ورياضة) — لا مواقع أخبار ولا مطورين في بحث وسائط.
     */
    fun mediaCategories(query: String): List<String> {
        val own = plan(query).siteCategories.filter { it == "music" || it == "movies" || it == "sports" }
        return own.ifEmpty { listOf("music", "movies", "sports") }
    }

    /** مجال واحد للعرض في الفهرس/التشخيص. */
    fun domainLabel(domain: Domain): String = when (domain) {
        Domain.POLITICS -> "سياسة"
        Domain.SPORTS -> "رياضة"
        Domain.MUSIC -> "أغاني"
        Domain.MOVIES -> "أفلام ومسلسلات"
        Domain.NEWS -> "أخبار"
        Domain.BUSINESS -> "اقتصاد وأسواق"
        Domain.SCIENCE -> "علوم"
        Domain.RESEARCH -> "أبحاث"
        Domain.DEVS -> "برمجة وتقنية"
        Domain.APPS -> "تطبيقات"
        Domain.CULTURE -> "ثقافة وتاريخ"
        Domain.ARTS -> "فنون"
        Domain.SOCIETY -> "مجتمع"
        Domain.GENERAL -> "عام"
    }
}
