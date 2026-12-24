package com.lion.ai.tools

import java.util.Locale

/**
 * LION-MCP-DOMAINS: تصنيف خوادم MCP إلى مجالات، واستدعاء خادم المجال وحده.
 *
 * المشكلة التي يحلّها: كان المزوّد يرى *كل* الخوادم المفعّلة وكل أدواتها في تعليمات كل سؤال
 * (`McpToolIndex.promptBlock`)، فيصير كل خادم مرشّحاً لكل مهمة: تعليمات أطول، رموز أكثر،
 * وجولات استدعاء على خوادم لا علاقة لها بالسؤال (خادم توثيق AWS في سؤال عن مباراة، وخادم
 * أخبار في سؤال عن Gradle). النتيجة: بحث أبطأ وإنتاجية أقل.
 *
 * القاعدة الآن: كل خادم ينتمي إلى مجال واحد أو أكثر ([McpDomain])، وكل سؤال يُصنَّف محلياً
 * إلى مجاله، ثم لا يُعرض على المزوّد إلا **خادم المجال المختص** (وسقف ثلاثة خوادم).
 * LION-MEDIA-LINK: طلب الوسائط/البث لا يُعرض له خادم توثيق أو بحث عام أو أخبار، لكنه يعرض
 * خوادم الوسائط/البث المختصة وحدها (مثل jina للصور ولقطة الشاشة، أو أي خادم وسائط/بث/تلفزيون
 * أضافه المستخدم) فيبقى خيار «الوسائط» مربوطاً بها فعلاً، ويكمل المسار الداخلي (MediaAutoBlock
 * ويوتيوب ومواقع المستخدم وIPTV) التشغيل. لا خادم مختص بهذا المجال = لا كتلة إطلاقاً.
 *
 * هذا الملف نقي: بلا أندرويد وبلا شبكة — قابل للاختبار مباشرة، ومكانه الوحيد لاتخاذ القرار
 * حتى لا يتفرّق التوجيه بين الشاشات والوكيل والتأريض.
 */
enum class McpDomain(
    val id: String,
    val label: String,
    val icon: String,
    /**
     * هل يمكن لخادم بحث ويب عام أن يخدم أسئلة هذا المجال؟
     * صح للأخبار والرياضة والمال (سؤالها بحث في النهاية)، وخطأ للميديا والبث (طلبها تشغيل
     * رابط لا مقالة) وللأتمتة والبيانات (طلبها تنفيذ لا نص).
     */
    val webSearchable: Boolean = false
) {
    CODE("code", "تطوير وكود", "🛠️", webSearchable = true),
    DOCS("docs", "توثيق ومراجع", "📘", webSearchable = true),
    SEARCH("search", "بحث ويب", "🔎", webSearchable = true),
    NEWS("news", "أخبار", "📰", webSearchable = true),
    SPORTS("sports", "رياضة", "⚽", webSearchable = true),
    FINANCE("finance", "مال وأسعار", "💹", webSearchable = true),
    MEDIA("media", "صور وميديا", "🎬"),
    STREAMING("live", "بث مباشر", "📡"),
    AUTOMATION("automation", "أتمتة ومهام", "🤖"),
    DATA("data", "بيانات وتحليل", "📊"),
    MAPS("maps", "خرائط وأماكن", "🗺️", webSearchable = true),
    MEMORY("memory", "ذاكرة", "🧠"),
    SECURITY("security", "أمن وثغرات", "🛡️"),
        COMMS("comms", "اتصالات ورسائل", "💬"),
    NETWORK("network", "شبكة واتصال", "📶"),
    SOCIAL("social", "نشر اجتماعي", "📣"),
    AI("ai", "نماذج ذكاء اصطناعي", "✨", webSearchable = true);

    companion object {
        fun fromId(id: String?): McpDomain? =
            entries.firstOrNull { it.id == id?.trim()?.lowercase(Locale.ROOT) }
    }
}

/**
 * خطة استدعاء خوادم MCP لسؤال واحد.
 *
 * @param domains المجالات المكتشفة من نص السؤال (فارغة = سؤال عام بلا مجال).
 * @param servers الخوادم المختارة بالترتيب (المختص أولاً)، ولا تتجاوز السقف.
 * @param note سبب الاختيار أو سبب عدم وجود خادم — يُحقن في تعليمات المزوّد ليصمت عن الخوادم
 *   التي لم تُعرض بدل أن يخمّنها أو يدّعي عدم امتلاك أدوات.
 * @param fallbackToSearch هل الخوادم المختارة خادم بحث عام بديل عن مجال لا خادم له.
 */
data class McpPlan(
    val domains: Set<McpDomain>,
    val servers: List<McpServer>,
    val note: String,
    val fallbackToSearch: Boolean = false
) {
    val isEmpty: Boolean get() = servers.isEmpty()
}

object McpDomains {

    /** سقف الخوادم المعروضة للمزوّد في سؤال واحد. ثلاثة تكفي: مجال + بديل + احتياط. */
    const val MAX_SERVERS = 3

    /** مجالات السؤال العام: بحث واحد وذاكرة. لا نعرض تسع خوادم توثيق على سؤال «من هو ابن خلدون». */
    private val DEFAULT = setOf(McpDomain.SEARCH, McpDomain.MEMORY)

    /**
     * مجالات تُقابَل بالمسار الداخلي أولاً: طلب التشغيل/المشاهدة لا يجد في خوادم MCP رابطاً
     * قابلاً للتشغيل (MediaAutoBlock ويوتيوب همّا المسار الفعلي)، فإخفاء الخوادم هنا يوفر
     * جولة كاملة من البحث بلا نتيجة.
     */
    private val PLAYBACK = setOf(McpDomain.MEDIA, McpDomain.STREAMING)

    // ── الكلمات المفتاحية: عربية (مطبَّعة: أ→ا، ة→ه، ى→ي، بلا تشكيل) وإنجليزية ──
    private fun rx(vararg parts: String) = Regex(parts.joinToString("|"), RegexOption.IGNORE_CASE)

    private val CODE_WORDS = rx(
        "كود", "برمج", "برمجه", "خطا", "اخطاء", "اصلاح", "اصلح", "بناء", "ابني", "ترقيه",
        "تبعيات", "تبعيه", "فشل", "يتعطل", "لا يعمل", "مستودع", "فرع", "دمج", "مراجعه الكود",
        "\\bcode\\b", "\\bbug\\b", "\\berror\\b", "exception", "stack ?trace", "\\bfix\\b",
        "\\bbuild\\b", "gradle", "kotlin", "android", "compile", "\\brepo\\b", "git\\b", "\\bpr\\b",
        "refactor", "\\bci\\b", "apk", "\\bdex\\b", "proguard"
    )

    private val DOCS_WORDS = rx(
        "توثيق", "وثائق", "مرجع", "دليل", "مكتبه", "اصدار", "تثبيت", "اعداد", "اعتماديه",
        "\\bdocs?\\b", "documentation", "\\bapi\\b", "reference", "how to", "\\binstall\\b",
        "\\bversion\\b", "library", "framework", "\\bsdk\\b"
    )

    private val NEWS_WORDS = rx(
        "خبر", "اخبار", "اخباري", "صحافه", "عاجل", "تطورات", "اخر الاخبار", "مستجدات",
        "\\bnews\\b", "headlines?", "breaking", "\\blatest news\\b", "current events", "\\brss\\b"
    )

    private val SPORTS_WORDS = rx(
        "رياضه", "رياضي", "مباراه", "مباريات", "مباراه اليوم", "دوري", "ملعب", "هداف", "ترتيب الدوري",
        "منتخب", "لاعب", "هدف", "كاس", "ابطال", "\\bmatch\\b", "\\bfixtures?\\b", "\\bleague\\b",
        "\\bscores?\\b", "\\bstandings?\\b", "football", "soccer", "\\bnba\\b", "\\bnfl\\b",
        "premier league", "champions league", "\\bgoal\\b", "lineup"
    )

    private val FINANCE_WORDS = rx(
        "سعر", "اسعار", "ذهب", "فضه", "معادن", "عيار", "بورصه", "سهم", "اسهم",
        "عمله", "عملات", "عملات رقميه", "بيتكوين", "صرف", "دولار", "ليره", "تحويل عمل",
        "استثمار", "تضخم", "فائده", "\\bprice\\b", "\\bstocks?\\b", "\\bmarket\\b", "\\bfinance\\b",
        "\\bcrypto\\b", "bitcoin", "\\busd\\b", "\\bticker\\b", "\\bfx\\b",
        "\\bgold\\b", "\\bsilver\\b", "exchange rate", "\\bforex\\b", "\\bkarat\\b"
    )

    private val MEDIA_WORDS = rx(
        "صوره", "صور", "صوره شخصيه", "رسم", "ارسم", "وليد صوره", "توليد صوره", "فيديو", "مقطع",
        "اغنيه", "اغاني", "فيلم", "مسلسل", "مشاهده", "تحميل فيديو", "مونتاج", "تصميم شعاري",
        "سينما", "تلفزيون", "تلفزيونيه", "مسرحيه", "كرتون", "انمي", "انيمي", "صوت", "صوتيه",
        "موسيقي", "يوتيوب", "بودكاست", "تحويل", "قص الفيديو", "قص المقطع", "قص مقطع",
        "تعديل الصوره", "تحرير",
        "\\bimage\\b", "\\bphoto\\b", "\\bpicture\\b", "\\bvideo\\b", "\\bsong\\b", "\\bmovie\\b",
        "\\bfilm\\b", "\\bclip\\b", "thumbnail", "\\blogo\\b", "\\bposter\\b", "\\bcinema\\b",
        "\\banime\\b", "\\bcartoon\\b", "\\baudio\\b", "\\bmp3\\b", "\\byoutube\\b", "\\btv\\b",
        "\\btelevision\\b", "\\bpodcast\\b", "\\bedit(ing)?\\b", "\\bconvert\\b"
    )

    private val STREAM_WORDS = rx(
        "بث مباشر", "بث مباشره", "بث اليوم", "بثوث", "بث حي", "قنوات", "قناه", "مباشر الان", "يوتيوب مباشر",
        "تلفزيون مباشر", "\\blive\\b", "\\bstream(ing)?\\b", "twitch", "\\bchannel\\b", "\\bepg\\b", "\\bhls\\b",
        "iptv", "\\blive ?tv\\b", "\\bm3u\\b", "\\bstreaming\\b"
    )

    private val AUTOMATION_WORDS = rx(
        "اتمته", "اوتوماتيك", "مجدول", "جدوله", "كل يوم", "كرر", "تشغيل تلقائي", "سكربت", "مهمه متكرره",
        "\\bautomation\\b", "\\bautomate\\b", "\\bschedul(e|er)\\b", "\\bcron\\b", "\\bworkflow\\b",
        "\\bwebhook\\b", "\\bzapier\\b", "\\bn8n\\b", "\\bpipeline\\b"
    )

    private val DATA_WORDS = rx(
        "بيانات", "قاعده بيانات", "استعلام", "جدول بيانات", "احصائ", "تحليل بيانات", "تقارير",
        "\\bsql\\b", "\\bquery\\b", "\\bdatabase\\b", "\\bdataset\\b", "\\bcsv\\b", "\\bspreadsheet\\b",
        "\\banalytics\\b", "\\bexcel\\b"
    )

    private val MAPS_WORDS = rx(
        "خريطه", "خرائط", "موقع", "عنوان", "مكان", "مسافه", "اقرب", "احداثيات", "طريق",
        "\\bmaps?\\b", "geocod", "\\bplaces?\\b", "\\blocation\\b", "\\baddress\\b", "\\bdistance\\b",
        "\\bnearby\\b", "directions"
    )

    private val MEMORY_WORDS = rx(
        "تذكر", "تتذكر", "ذاكره", "احفظ", "لا تنس", "سابقا", "قلت لك", "مشروعي",
        "\\bremember\\b", "\\bmemory\\b", "\\brecall\\b", "\\bearlier\\b"
    )

    private val SECURITY_WORDS = rx(
        "امان", "ثغره", "ثغرات", "اختراق", "تسريب", "مفتاح مسرب", "صلاحيات", "تشفير",
        "\\bsecurity\\b", "vulnerab", "\\bcve\\b", "\\bsast\\b", "\\bexploit\\b", "\\bsecrets?\\b"
    )

    private val COMMS_WORDS = rx(
        "واتساب", "تلجرام", "تلغرام", "رساله", "رسائل", "بريد", "ايميل", "اتصال", "اشعار",
        "\\bwhatsapp\\b", "\\btelegram\\b", "\\bslack\\b", "\\bemail\\b", "\\bgmail\\b", "\\bsms\\b",
        "\\bmessage\\b", "\\bnotification\\b"
    )

        private val NETWORK_WORDS = rx(
        "واي فاي", "وايفاي", "شبكه", "شبكات", "اشاره", "قوه الاشاره",
        "راوتر", "مودم", "انترنت", "wifi", "wi-fi", "wlan", "ssid", "signal",
        "\\bnetwork\\b", "\\binterface\\b", "\\bhotspot\\b", "\\brouter\\b"
    )

    private val SOCIAL_WORDS = rx(
        "منشور", "انشر", "نشر على", "تغريده", "تويتر", "انستغرام", "انستجرام", "فيسبوك", "لينكد", "قنواتي", "مسوده",
        "\\bbuffer\\b", "\\btweet\\b", "\\btwitter\\b", "\\binstagram\\b", "\\bfacebook\\b",
        "\\blinkedin\\b", "social ?media"
    )

    /** الخوادم المذكورة باسمها أو معرّفها في النص. */
    internal fun named(servers: List<McpServer>, text: String): List<McpServer> {
        val t = text.lowercase(Locale.ROOT)
        return servers.filter { server ->
            val names = listOf(
                server.id,
                server.name.replace(Regex("(?i)\\b(mcp|server)\\b"), "")
            ).map { it.trim().lowercase(Locale.ROOT) }
            names.any { it.length >= 4 && Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(it) + "(?![\\p{L}\\p{N}])").containsMatchIn(t) }
        }
    }

    private val AI_WORDS = rx(
        "نموذج", "نماذج", "ذكاء اصطناعي", "تعلم الي", "تدريب", "استدلال", "توكن",
        "\\bllm\\b", "\\bmodel\\b", "hugging ?face", "inference", "\\bfinetune\\b", "\\bembedding\\b",
        "\\bprompt\\b", "\\bai\\b"
    )

    /** تطبيع مطابق لـ TextNorm.forMatch (طول محفوظ، بلا تشكيل) حتى تتطابق البصمات العربية. */
    internal fun norm(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            sb.append(
                when (c) {
                    'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                    'ة' -> 'ه'
                    'ى' -> 'ي'
                    '\u0640' -> ' '
                    else -> c.lowercaseChar()
                }
            )
        }
        return sb.toString()
            .filterNot { it in '\u064B'..'\u065F' }
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * المجالات التي يطلبها نص السؤال. فارغة تعني «سؤال عام» — وهذا قرار مقصود:
     * لا نوسّع إلى كل المجالات، بل نستعمل [DEFAULT] في [plan]، فلا يتضخّم الطلب.
     */
    fun detect(text: String): Set<McpDomain> {
        if (text.isBlank()) return emptySet()
        val t = norm(text)
        val out = LinkedHashSet<McpDomain>()
        if (NEWS_WORDS.containsMatchIn(t)) out.add(McpDomain.NEWS)
        if (SPORTS_WORDS.containsMatchIn(t)) out.add(McpDomain.SPORTS)
        if (FINANCE_WORDS.containsMatchIn(t)) out.add(McpDomain.FINANCE)
        if (STREAM_WORDS.containsMatchIn(t)) out.add(McpDomain.STREAMING)
        if (MEDIA_WORDS.containsMatchIn(t)) out.add(McpDomain.MEDIA)
        if (AUTOMATION_WORDS.containsMatchIn(t)) out.add(McpDomain.AUTOMATION)
        if (CODE_WORDS.containsMatchIn(t)) out.add(McpDomain.CODE)
        if (DOCS_WORDS.containsMatchIn(t)) out.add(McpDomain.DOCS)
        if (DATA_WORDS.containsMatchIn(t)) out.add(McpDomain.DATA)
        if (MAPS_WORDS.containsMatchIn(t)) out.add(McpDomain.MAPS)
        if (MEMORY_WORDS.containsMatchIn(t)) out.add(McpDomain.MEMORY)
        if (SECURITY_WORDS.containsMatchIn(t)) out.add(McpDomain.SECURITY)
                if (COMMS_WORDS.containsMatchIn(t)) out.add(McpDomain.COMMS)
        if (NETWORK_WORDS.containsMatchIn(t)) out.add(McpDomain.NETWORK)
        if (SOCIAL_WORDS.containsMatchIn(t)) out.add(McpDomain.SOCIAL)
        if (AI_WORDS.containsMatchIn(t)) out.add(McpDomain.AI)
        if (SEARCH_TRIGGER.containsMatchIn(t)) out.add(McpDomain.SEARCH)
        return out
    }

    private val SEARCH_TRIGGER = rx(
        "ابحث", "بحث", "فتش", "جوجل", "\\bsearch\\b", "\\bgoogle\\b", "\\bfind\\b", "\\blookup\\b"
    )

    private val HOST_PREFIX = Regex("://(api|mcp|www)\\.")

    /** جذور قصيرة تُطابق كلمة كاملة فقط: «exa» ليست «example» و«repo» ليست «report». */
    private val WHOLE_WORD_ROOTS = setOf(
        "tv", "exa", "map", "maps", "geo", "repo", "code", "data", "sql", "sms", "cve", "hls", "epg",
        "cron", "mail", "build", "post"
    )

    private fun hasRoot(probe: String, vararg roots: String): Boolean {
        val words = probe.split(Regex("[^\\p{L}\\p{N}]+")).toSet()
        return roots.any { if (it in WHOLE_WORD_ROOTS) it in words else it in probe }
    }

    /** مجالات استُنتجت من أدوات أعلنها الخادم فعلاً (tools/list). */
    private val learned = java.util.concurrent.ConcurrentHashMap<String, Set<McpDomain>>()

    private val TOOL_HINTS: List<Pair<McpDomain, Array<String>>> = listOf(
        McpDomain.MEDIA to arrayOf("image", "images", "video", "videos", "audio", "photo", "music", "screenshot", "thumbnail"),
        McpDomain.STREAMING to arrayOf("stream", "streams", "iptv", "epg", "channel", "channels"),
        McpDomain.SPORTS to arrayOf("match", "matches", "fixtures", "standings", "league", "scores"),
        McpDomain.NEWS to arrayOf("news", "headlines", "articles"),
        McpDomain.FINANCE to arrayOf("price", "prices", "rate", "rates", "stock", "stocks", "currency", "currencies", "quote"),
        McpDomain.CODE to arrayOf("repo", "repository", "commit", "branch", "pull", "issue", "code", "build"),
        McpDomain.DOCS to arrayOf("docs", "documentation", "javadoc", "library"),
        McpDomain.SEARCH to arrayOf("search"),
        McpDomain.DATA to arrayOf("sql", "query", "table", "tables", "database", "dataset"),
        McpDomain.SOCIAL to arrayOf("post", "posts", "tweet", "draft"),
        McpDomain.COMMS to arrayOf("message", "messages", "email", "sms"),
        McpDomain.MAPS to arrayOf("geocode", "places", "directions", "route"),
        McpDomain.MEMORY to arrayOf("memory", "entities", "relations")
    )

    /**
     * تصنيف من أسماء الأدوات: المجال يُعتمد إن ظهر في ربع الأدوات على الأقل (أداة واحدة للخوادم الصغيرة)،
     * فلا تكفي أداة «search» عارضة لتحويل خادم كبير إلى خادم بحث.
     */
    fun classifyTools(toolNames: List<String>): Set<McpDomain> {
        if (toolNames.isEmpty()) return emptySet()
        val words = toolNames.map { name ->
            name.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").lowercase(Locale.ROOT)
                .split(Regex("[^a-z0-9]+")).toSet()
        }
        val need = ((toolNames.size + 3) / 4).coerceAtLeast(1)
        return TOOL_HINTS.filter { (_, hints) -> words.count { w -> hints.any { it in w } } >= need }
            .map { it.first }.toSet()
    }

    fun learn(serverId: String, toolNames: List<String>) {
        val key = serverId.trim().lowercase(Locale.ROOT)
        val found = classifyTools(toolNames)
        if (found.isEmpty()) learned.remove(key) else learned[key] = found
    }

    fun forget(serverId: String) {
        learned.remove(serverId.trim().lowercase(Locale.ROOT))
    }

    /**
     * مجالات خادم معروف. يُقرأ من دليل [McpCatalog] عند وجوده، وإلا يُستنتج من الاسم/الرابط
     * (خادم مضاف يدوياً) — فلا يبقى أي خادم «بلا مجال» يُعرض على كل سؤال.
     */
    fun ofServer(serverId: String, name: String = "", url: String = ""): Set<McpDomain> {
        val id = serverId.trim().lowercase(Locale.ROOT)
        McpCatalog.byId(id)?.let { if (it.domains.isNotEmpty()) return it.domains }
        val byTools = learned[id].orEmpty()
        // بادئة المضيف «api./mcp.» ليست دليلاً على المجال.
        val probe = norm("$id $name ${url.replace(HOST_PREFIX, "://")}")
        val found = LinkedHashSet<McpDomain>()
        // جذور الكلمات: الأدوات تسمّي خوادمها «livescore/sportscore/espn» بلا فاصل،
        // وحدود الكلمات وحدها تفوتها («livescore» ليست «live score»).
        if (hasRoot(probe, "livescore", "score", "sport", "fixture", "football", "soccer", "espn", "league")) {
            found.add(McpDomain.SPORTS)
        }
        if (hasRoot(probe, "news", "akhbar", "rss", "headline")) found.add(McpDomain.NEWS)
        if (hasRoot(probe, "stream", "iptv", "twitch", "youtube", "channel", "epg", "hls", "m3u", "live-tv", "livetv", "tv")) {
            found.add(McpDomain.STREAMING)
        }
        if (hasRoot(probe, "media", "image", "photo", "video", "gallery", "cinema", "movie", "film", "anime", "music", "song", "audio", "podcast")) {
            found.add(McpDomain.MEDIA)
        }
        if (hasRoot(probe, "automation", "workflow", "scheduler", "cron", "n8n", "zapier")) {
            found.add(McpDomain.AUTOMATION)
        }
        if (hasRoot(probe, "search", "serp", "brave", "exa", "tavily", "jina", "parallel", "keenable")) {
            found.add(McpDomain.SEARCH)
        }
        if (hasRoot(probe, "docs", "javadoc", "learn", "context7", "deepwiki", "reference")) {
            found.add(McpDomain.DOCS)
        }
        if (hasRoot(probe, "github", "gitlab", "repo", "code", "build", "gradle")) found.add(McpDomain.CODE)
        if (hasRoot(probe, "map", "maps", "mapbox", "geo", "geocod", "place", "location")) found.add(McpDomain.MAPS)
        if (hasRoot(probe, "memory", "recall", "knowledge")) found.add(McpDomain.MEMORY)
        if (hasRoot(probe, "security", "vuln", "sast", "cve")) found.add(McpDomain.SECURITY)
                if (hasRoot(probe, "whatsapp", "telegram", "slack", "gmail", "mail", "email", "sms")) {
            found.add(McpDomain.COMMS)
        }
        if (hasRoot(probe, "wifi", "wi-fi", "wlan", "ssid", "network", "netstat", "router", "hotspot")) {
            found.add(McpDomain.NETWORK)
        }
        if (hasRoot(probe, "buffer", "hootsuite", "social", "twitter", "instagram", "linkedin")) {
            found.add(McpDomain.SOCIAL)
        }
        if (hasRoot(probe, "finance", "stock", "crypto", "price")) found.add(McpDomain.FINANCE)
        if (hasRoot(probe, "sql", "sqlite", "postgres", "database", "dataset", "data")) found.add(McpDomain.DATA)
        if (NEWS_WORDS.containsMatchIn(probe)) found.add(McpDomain.NEWS)
        if (SPORTS_WORDS.containsMatchIn(probe)) found.add(McpDomain.SPORTS)
        if (FINANCE_WORDS.containsMatchIn(probe)) found.add(McpDomain.FINANCE)
        if (STREAM_WORDS.containsMatchIn(probe)) found.add(McpDomain.STREAMING)
        if (MEDIA_WORDS.containsMatchIn(probe)) found.add(McpDomain.MEDIA)
        if (AUTOMATION_WORDS.containsMatchIn(probe) || "automation" in probe || "n8n" in probe) {
            found.add(McpDomain.AUTOMATION)
        }
        if (CODE_WORDS.containsMatchIn(probe) || "mcp" in probe && "github" in probe) found.add(McpDomain.CODE)
        if (DOCS_WORDS.containsMatchIn(probe) || "docs" in probe) found.add(McpDomain.DOCS)
        if (MAPS_WORDS.containsMatchIn(probe)) found.add(McpDomain.MAPS)
        if (MEMORY_WORDS.containsMatchIn(probe) || "memory" in probe) found.add(McpDomain.MEMORY)
        if (SECURITY_WORDS.containsMatchIn(probe) || "security" in probe) found.add(McpDomain.SECURITY)
        if (COMMS_WORDS.containsMatchIn(probe)) found.add(McpDomain.COMMS)
        if (AI_WORDS.containsMatchIn(probe) && "huggingface" in probe) found.add(McpDomain.AI)
        if (SEARCH_TRIGGER.containsMatchIn(probe) || "search" in probe) found.add(McpDomain.SEARCH)
        found.addAll(byTools)
        if (found.isEmpty()) found.add(McpDomain.SEARCH)
        return found
    }

    /**
     * هل السؤال طلب وسائط/بث خالص (صور/صوت/فيديو/أفلام/قنوات)؟ عندها تُعرض خوادم
     * الوسائط/البث المختصة وحدها، ولا يُجرى لها تأريض تلقائي كي لا ينتظر المستخدم بحثاً
     * لا يعيد رابط تشغيل — المسار الداخلي (يوتيوب ومواقع المستخدم وIPTV) يتولّى التشغيل.
     */
    fun playbackOnly(domains: Set<McpDomain>): Boolean =
        domains.isNotEmpty() && domains.all { it in PLAYBACK }

    /**
     * خطة سؤال واحد — القرار المركزي:
     *  1) المجالات المطلوبة = [detect]، أو [DEFAULT] لسؤال عام.
     *  2) خادم مختص: مجالاته تتقاطع مع المطلوب (المطابقة الأقوى أولاً، ثم الأدق مجالاً).
     *  3) لا مختص ومجال السؤال يقبل البحث (أخبار/رياضة/مال/بحث) ← خادم بحث ويب واحد بديل.
     *  4) طلب وسائط/بث خالص ← خوادم الوسائط/البث المختصة فقط (بلا توثيق/رياضة/بحث عام/أخبار)،
     *     ولا خادم لها إن لم يكن أي منها مفعّلاً؛ المسار الداخلي يكمل التشغيل.
     *  5) سقف [MAX_SERVERS].
     */
    fun plan(
        servers: List<McpServer>,
        text: String,
        max: Int = MAX_SERVERS,
        includeDisabled: Boolean = false
    ): McpPlan {
        val base = planByDomain(servers, text, max, includeDisabled)
        val asked = named(servers.filter { includeDisabled || it.enabled }, text)
        if (asked.isEmpty()) return base
        return base.copy(
            servers = (asked + base.servers).distinctBy { it.id }.take(max.coerceIn(1, MAX_SERVERS)),
            note = "طلب المستخدم خادماً بالاسم: ${asked.joinToString("، ") { it.id }}."
        )
    }

    private fun planByDomain(
        servers: List<McpServer>,
        text: String,
        max: Int = MAX_SERVERS,
        includeDisabled: Boolean = false
    ): McpPlan {
        val live = servers.filter { includeDisabled || it.enabled }
        if (live.isEmpty()) return McpPlan(emptySet(), emptyList(), "لا خوادم MCP مفعّلة.")
        val detected = detect(text)
        val wanted = if (detected.isEmpty()) DEFAULT else detected
        val domainMap = live.associate { it.id to ofServer(it.id, it.name, it.url) }
        if (playbackOnly(detected)) {
            // LION-MEDIA-LINK: لا خادم توثيق/بحث عام/أخبار في طلب وسائط، لكن خادم الوسائط أو
            // البث المختص (jina للصور ولقطة الشاشة، أو خادم سينما/تلفزيون/IPTV أضافه المستخدم)
            // يبقى مربوطاً بخيار الوسائط بدل حجبه كلياً.
            val mediaServers = live
                .filter { domainMap[it.id].orEmpty().any { d -> d in detected } }
                .sortedWith(compareBy<McpServer> { latencyOf(it.id) }.thenBy { it.id })
            if (mediaServers.isEmpty()) {
                return McpPlan(
                    detected, emptyList(),
                    "طلب وسائط/بث: لا خادم MCP وسائط أو بث مفعّل — المسار الداخلي (يوتيوب ومواقع المستخدم وIPTV) هو المختص، فلا تُعرض خوادم."
                )
            }
            val chosen = mediaServers.take(max.coerceIn(1, MAX_SERVERS))
            val labels = wanted.joinToString("، ") { d -> d.icon + " " + d.label }
            return McpPlan(
                detected, chosen,
                "مجال السؤال: $labels — خوادم الوسائط/البث المختصة فقط (${chosen.joinToString("، ") { it.id }})، " +
                    "والمسار الداخلي (يوتيوب ومواقع المستخدم وIPTV) يكمل التشغيل."
            )
        }
        val scored = live.mapNotNull { server ->
            val domains = domainMap[server.id].orEmpty()
            val hits = domains.count { it in wanted }
            if (hits == 0) null else Triple(server, domains, hits)
        }
        // الأقوى مطابقة أولاً (عدد المجالات المشتركة)، ثم الخادم الأدق (أقل مجالات = أخصّ)،
        // ثم الأولوية المقاسة، ثم المعرّف ليكون الترتيب ثابتاً وقابلاً للاختبار.
        val dedicated = scored
            .sortedWith(
                compareByDescending<Triple<McpServer, Set<McpDomain>, Int>> { it.third }
                    .thenBy { it.second.size }
                    .thenBy { searchPriority(it.first.id) }
                    .thenBy { latencyOf(it.first.id) }
                    .thenBy { it.first.id }
            )
            .map { it.first }
            .distinctBy { it.id }

        if (dedicated.isNotEmpty()) {
            // سؤال بلا مجال: خادم بحث واحد + ذاكرة واحدة (لا ثلاثة خوادم بحث متكافئة على سؤال عام).
            val capped: List<McpServer> = if (detected.isEmpty()) {
                val out = mutableListOf<McpServer>()
                // خادم البحث الأنسب = الأسرع (لا الأكثر مجالات): jina يخدم البحث والميديا معاً،
                // فكان ترتيب «أدق خادم» يؤخّره عن غيره في سؤال عام بلا سبب.
                dedicated.filter { McpDomain.SEARCH in domainMap[it.id].orEmpty() }
                    .minWithOrNull(compareBy({ searchPriority(it.id) }, { latencyOf(it.id) }, { it.id }))
                    ?.let { out.add(it) }
                dedicated.firstOrNull { McpDomain.MEMORY in domainMap[it.id].orEmpty() }?.let { out.add(it) }
                if (out.isEmpty()) out.add(dedicated.first())
                out
            } else dedicated
            val chosen = capped.take(max.coerceIn(1, MAX_SERVERS))
            val labels = wanted.joinToString("، ") { d -> d.icon + " " + d.label }
            val note = if (detected.isEmpty()) {
                "سؤال عام بلا مجال محدّد: عُرض خادم الذاكرة/البحث الأساسي فقط ($labels)."
            } else {
                "مجال السؤال: $labels — عُرض خادم هذا المجال فقط (${chosen.joinToString("، ") { it.id }})."
            }
            return McpPlan(detected, chosen, note)
        }

        // لا خادم للمجال: إن كان المجال يقبل البحث نستعمل خادم بحث عام واحد بدل «لا شيء».
        if (wanted.any { it.webSearchable }) {
            val fallback = live.filter { McpDomain.SEARCH in domainMap[it.id].orEmpty() }
                .sortedWith(compareBy({ searchPriority(it.id) }, { it.id }))
            if (fallback.isNotEmpty()) {
                return McpPlan(
                    detected, fallback.take(1),
                    "لا خادم مختص لمجال (${wanted.joinToString("، ") { it.label }}): استُعمل خادم بحث ويب عام واحد (${fallback.first().id}).",
                    fallbackToSearch = true
                )
            }
        }
        return McpPlan(
            detected, emptyList(),
            "لا خادم MCP يخدم مجال (${wanted.joinToString("، ") { it.label }}): أكمل بأدوات التطبيق بدل استدعاء خوادم لا علاقة لها."
        )
    }

    /** الزمن المقاس للخادم من الدليل (0/غير معروف ← آخر الترتيب): الأسرع يُقدَّم. */
    private fun latencyOf(id: String): Int =
        McpCatalog.byId(id)?.latencyMs?.takeIf { it > 0 } ?: 9_999

    /** ترتيب خوادم البحث: الأسرع والأخف أولاً (قياس فعلي 2026-12-16: jina 164ms، parallel 257ms). */
    private fun searchPriority(id: String): Int = when (id.trim().lowercase(Locale.ROOT)) {
        "jina" -> 0
        "parallel" -> 1
        "keenable" -> 2
        else -> 9
    }

    /** سطر واحد للعرض في الواجهة/سطر الحالة: «📰 أخبار · ⚽ رياضة». */
    fun labelOf(domains: Set<McpDomain>): String =
        domains.sortedBy { it.ordinal }.joinToString(" · ") { it.icon + " " + it.label }

    /** ملخص لكل مجال: خوادمه المفعّلة — أساس أداة mcp_groups وشاشة الإعدادات. */
    fun groups(servers: List<McpServer>): List<Pair<McpDomain, List<McpServer>>> =
        McpDomain.entries.mapNotNull { domain ->
            val list = servers.filter { it.enabled && domain in ofServer(it.id, it.name, it.url) }
                .sortedBy { searchPriority(it.id) * 1000 + it.id.hashCode().mod(1000) }
            if (list.isEmpty()) null else domain to list
        }

    /** مجالات بلا خادم — تُعرض صراحة حتى يعرف المستخدم أين المسار الداخلي هو المختص. */
    fun emptyDomains(servers: List<McpServer>): List<McpDomain> {
        val covered = servers.flatMap { ofServer(it.id, it.name, it.url) }.toSet()
        return McpDomain.entries.filter { it !in covered }
    }
}
