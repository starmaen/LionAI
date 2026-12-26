package com.lion.ai.web

import android.content.SharedPreferences
import com.lion.ai.core.TimeBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/**
 * سجل مواقع يديره المستخدم: يضيف الموقع برابطه ويصنّفه، فيبحث المزود داخل هذه المواقع
 * عبر محركات البحث الموجودة (site:النطاق) أو عبر قالب بحث خاص بالموقع.
 *
 * ── ما أُضيف في هذه النسخة (توسيع القاعدة + تفعيل فعلي + فهرس يقرأه المزود) ──
 * 1) التصنيفات صارت 13: الستة الأصلية + سياسة ومجتمع وفنون وثقافة وعلوم وأبحاث ومطورون،
 *    مع أسماء عربية للعرض ([label]) وتعرّف تلقائي من نص عربي/إنجليزي ([normalizeCategory]).
 * 2) كل موقع له مفتاح [Site.enabled]: الموقع المعطّل يبقى محفوظاً لكنه لا يدخل البحث
 *    ولا الفهرس — تماماً كخادم MCP موقوف.
 * 3) [indexBlock] فهرس مختصر يُحقن في رسالة النظام فيراه كل مزود (API وويب) ويعرف
 *    المواقع المتاحة قبل أن يقرر البحث — بدل أن يجهلها.
 * 4) [sources] تأريض تلقائي: نتائج من المواقع المفعّلة تُضاف إلى مصادر الرد
 *    كباقي مصادر الويب وMCP، فلا يحتاج المزود استدعاء أداة.
 * 5) LION-TIMEBOX: [sources] و[search] يعملان على كل المواقع بالتوازي وبميزانية زمنية صارمة
 *    (كان تسلسلاً بلا مهلة: موقع بطيء أو محجوب = جواب بعد دقائق أو لا جواب)، وبحث «site:» عبر
 *    GlobalSearch.searchPublic لا searchEngine("all") — كان الأخير يعود إلى [sources] دائرياً.
 *
 * التخزين في التفضيلات كـ JSON؛ المنطق الخالص (تطبيع/تحليل/بناء الاستعلام) بلا اعتماد
 * على أندرويد فيُختبر مباشرة.
 */
object SiteRegistry {
    const val PREF_KEY = "site_registry_v1"
    const val MAX_SITES = 200
    /** سقف المواقع المعروضة في فهرس المزود (الباقي يُذكر عدداً) كي لا يتضخّم الطلب. */
    const val MAX_INDEX_SITES = 40
    const val MAX_INDEX_CHARS = 3_800

    /** ميزانية التأريض التلقائي (كل المواقع معاً)، تُقتطع النتائج الجزئية عند انتهائها. */
    const val SOURCES_BUDGET_MS = 7_000L

    /** ميزانية أداة site_search (كل المواقع معاً). */
    const val SEARCH_BUDGET_MS = 20_000L

    /** حصة الموجة الأولى (مواقع نوع السؤال) من ميزانية التأريض حين يوجد احتياط. */
    private const val FIRST_WAVE_SHARE_PERCENT = 65L

    /** التصنيفات: الستة الأصلية + سبعة تغطي السياسة والمجتمع والفن والثقافة والعلوم والأبحاث والمطورين. */
    val CATEGORIES = listOf(
        "movies", "music", "sports", "apps", "news", "general",
        "politics", "business", "society", "arts", "culture", "science", "research", "devs"
    )

    /** أسماء عربية للعرض في الواجهة والفهرس. */
    val LABELS: Map<String, String> = linkedMapOf(
        "movies" to "أفلام ومسلسلات",
        "music" to "أغاني وصوت",
        "sports" to "رياضة وبث",
        "apps" to "متاجر تطبيقات",
        "news" to "أخبار",
        "politics" to "سياسة",
        "business" to "اقتصاد وأسواق",
        "society" to "مجتمع",
        "arts" to "فنون",
        "culture" to "ثقافة",
        "science" to "علوم",
        "research" to "أبحاث ودراسات",
        "devs" to "مطورون وتقنية",
        "general" to "عام"
    )

    fun label(category: String): String = LABELS[category] ?: LABELS.getValue("general")

    data class Site(
        val url: String,
        val name: String,
        val category: String,
        /** قالب بحث اختياري يحتوي {q}، مثل https://site.com/search?q={q} */
        val searchTemplate: String = "",
        /** موقع مفعّل يدخل البحث والفهرس؛ المعطّل يبقى محفوظاً فقط. */
        val enabled: Boolean = true
    ) {
        val domain: String get() = domainOf(url)
    }

    /** يضيف https:// عند غيابه ويزيل المسافات؛ يعيد null إن لم يكن رابطاً صالحاً. */
    fun normalizeUrl(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty() || s.contains(' ')) return null
        if (!Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(s)) s = "https://$s"
        return try {
            val u = URI(s)
            if (u.scheme !in setOf("http", "https")) return null
            val host = u.host ?: return null
            if (!host.contains('.')) return null
            s.trimEnd('/')
        } catch (_: Exception) { null }
    }

    fun domainOf(url: String): String =
        runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")

    fun normalizeCategory(raw: String): String {
        val t = raw.trim().lowercase()
        return when {
            t in CATEGORIES -> t
            Regex("فيلم|افلام|أفلام|مسلسل|سينما|تلفزيون|كرتون|انمي|أنمي|انيمي|cinema|movie|film|series|anime|cartoon|tv").containsMatchIn(t) -> "movies"
            // «اغاني/أغاني» لا تحوي «اغن» المتتابعة (ألف بين الغين والنون)؛ لذا صيغ الكلمة كاملة هنا
            Regex("اغان|أغان|اغني|أغني|اغنا|أغنا|اغن|أغن|موسيق|صوت|بودكاست|music|song|audio|podcast").containsMatchIn(t) -> "music"
            Regex("رياض|مباراة|مباريات|بث|sport|live|match").containsMatchIn(t) -> "sports"
            Regex("تطبيق|تطبيقات|متجر|app|store|apk").containsMatchIn(t) -> "apps"
            Regex("خبر|اخبار|أخبار|news").containsMatchIn(t) -> "news"
            // الجديدة: تُفحص بعد الأصلية كي لا تخطف كلماتها تصنيفاً قديماً.
            Regex("سياس|حكوم|برلمان|انتخاب|دبلوماس|politic|government|parliament|election").containsMatchIn(t) -> "politics"
            Regex("اقتصاد|اسهم|أسهم|بورص|نفط|عملات|عملة|تضخم|بيتكوين|econom|market|stocks|finance|business|crypto").containsMatchIn(t) -> "business"
            Regex("مجتمع|اجتماعي|حقوق|مدني|society|social|civil|human right").containsMatchIn(t) -> "society"
            Regex("فن|فنون|رسم|تصوير|موسيقى كلاسيك|مسرح|art|painting|gallery|theatre").containsMatchIn(t) -> "arts"
            Regex("ثقاف|تراث|تاريخ|أدب|ادب|شعر|كتب|مكتبة|culture|heritage|history|literature|book|library").containsMatchIn(t) -> "culture"
            Regex("علوم|علمي|فيزياء|كيمياء|أحياء|احياء|طب|فضاء|science|physics|chemistry|biology|medicine|space").containsMatchIn(t) -> "science"
            Regex("بحث|أبحاث|ابحاث|دراس|ورق|مرجع أكاديمي|research|paper|journal|arxiv|scholar|study").containsMatchIn(t) -> "research"
            Regex("مطور|برمج|كود|تقني|توثيق|developer|dev|code|programming|docs|api").containsMatchIn(t) -> "devs"
            else -> "general"
        }
    }

    /** يخمّن تصنيفاً من نص السؤال (يُستعمل للتأريض التلقائي)؛ "" إن لم يظهر أي مجال. */
    fun guessCategory(text: String): String = SearchRouter.plan(text).primaryCategory

    fun parse(json: String?): List<Site> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = normalizeUrl(o.optString("url")) ?: return@mapNotNull null
                Site(
                    url,
                    o.optString("name").ifBlank { domainOf(url) },
                    normalizeCategory(o.optString("category")),
                    o.optString("search"),
                    o.optBoolean("enabled", true)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun serialize(sites: List<Site>): String = JSONArray().also { arr ->
        sites.forEach {
            arr.put(
                JSONObject()
                    .put("url", it.url)
                    .put("name", it.name)
                    .put("category", it.category)
                    .put("search", it.searchTemplate)
                    .put("enabled", it.enabled)
            )
        }
    }.toString()

    /** إضافة أو تحديث بالنطاق نفسه؛ يعيد القائمة الجديدة. */
    fun withSite(list: List<Site>, site: Site): List<Site> {
        val rest = list.filterNot { it.domain.equals(site.domain, ignoreCase = true) }
        return (rest + site).takeLast(MAX_SITES)
    }

    fun withoutSite(list: List<Site>, urlOrDomain: String): List<Site> {
        val d = domainOf(normalizeUrl(urlOrDomain) ?: urlOrDomain).ifBlank { urlOrDomain.trim().lowercase() }
        return list.filterNot { it.domain.equals(d, ignoreCase = true) || it.name.equals(urlOrDomain.trim(), ignoreCase = true) }
    }

    /** تفعيل/تعطيل موقع بالرابط أو النطاق أو الاسم؛ يعيد القائمة الجديدة (بلا تغيير إن لم يوجد). */
    fun withEnabled(list: List<Site>, urlOrDomain: String, enabled: Boolean): List<Site> {
        val key = urlOrDomain.trim()
        val d = domainOf(normalizeUrl(key) ?: key).ifBlank { key.lowercase() }
        return list.map {
            if (it.domain.equals(d, ignoreCase = true) || it.name.equals(key, ignoreCase = true)) it.copy(enabled = enabled) else it
        }
    }

    /** المواقع المفعّلة فقط — ما يراه المزود فعلاً. */
    fun enabledSites(list: List<Site>): List<Site> = list.filter { it.enabled }

    /** استعلام البحث داخل موقع: قالب الموقع إن وُجد، وإلا site:النطاق عبر محرك بحث عام. */
    fun searchUrl(site: Site, query: String): String? =
        if (site.searchTemplate.contains("{q}"))
            site.searchTemplate.replace("{q}", java.net.URLEncoder.encode(query, "UTF-8")) else null

    fun engineQuery(site: Site, query: String): String = "site:${site.domain} $query"

    /** تصفية للبحث: المفعّل فقط + التصنيف المطلوب (فراغ = الكل). */
    fun select(list: List<Site>, category: String): List<Site> {
        val c = category.trim()
        val on = enabledSites(list)
        return if (c.isBlank()) on else normalizeCategory(c).let { cat -> on.filter { it.category == cat } }
    }

    /**
     * تصفية مرنة للبحث: مواقع التصنيف المطابق أولاً، ثم بقية المواقع المفعّلة.
     *
     * سبب الإصلاح («فشل بكل شيء»): select() الصارم كان يُسقط موقعاً أضافه المستخدم
     * لأفلام وصُنّف «عام» أو خطأً «رياضة» — فيطلب المستخدم فيلماً ولا يُسأل أي موقع
     * من موقعه، ويعتذر المزود. الآن لا يبقى موقع مفعّل خارج البحث؛ المطابق للتصنيف
     * يتقدم في الترتيب فقط. دالة نقية قابلة للاختبار.
     */
    fun selectWithFallback(list: List<Site>, category: String, max: Int): List<Site> {
        val on = enabledSites(list)
        if (on.isEmpty() || max <= 0) return emptyList()
        val c = category.trim()
        if (c.isBlank()) return on.take(max)
        val cat = normalizeCategory(c)
        val primary = on.filter { it.category == cat }
        val rest = on.filterNot { it in primary }
        return (primary + rest).take(max)
    }

    /** تصفية للعرض في الواجهة: كل المواقع (بما فيها المعطّلة) مع تصنيف اختياري. */
    fun selectAll(list: List<Site>, category: String): List<Site> {
        val c = category.trim()
        return if (c.isBlank()) list else normalizeCategory(c).let { cat -> list.filter { it.category == cat } }
    }

    /** مرجع التفضيلات يُثبَّت عند فتح التطبيق، كي يعمل التأريض التلقائي بلا تمرير prefs في كل مسار. */
    @Volatile
    private var prefsRef: SharedPreferences? = null

    fun attach(prefs: SharedPreferences) { prefsRef = prefs }

    fun load(prefs: SharedPreferences): List<Site> = parse(prefs.getString(PREF_KEY, ""))
    fun save(prefs: SharedPreferences, sites: List<Site>) { prefs.edit().putString(PREF_KEY, serialize(sites)).apply() }

    /** نسخة بلا معاملات لمسار WebGrounding (تستخدم التفضيلات المثبّتة بـ[attach]). */
    suspend fun sources(query: String): List<WebSource> =
        prefsRef?.let { sources(it, query) } ?: emptyList()

    /**
     * نسخة بتصنيف صريح لمسار GlobalSearch (LION-SITES-FIRST): نفس التأريض مع تصنيف محدد
     * أو مُستنبط من السؤال، بلا تمرير تفضيلات في كل موضع استدعاء.
     */
    suspend fun sources(query: String, category: String): List<WebSource> =
        prefsRef?.let { sources(it, query, category) } ?: emptyList()

    /**
     * فهرس المواقع المفعّلة لرسالة النظام: يجعل المزود يعرف ما لدى المستخدم قبل أن يقرر
     * البحث، ويوجّهه إلى site_search/web_fetch بدل تخمين الروابط. "" إن لا مواقع مفعّلة.
     *
     * LION-SITES-STRUCTURED: الفهرس مجمّع بالتصنيفات مع بروتوكول بحث صريح بدل قائمة نطاقات مسطحة،
     * وهو يطابق خطة [SearchRouter] التي ينفّذها التطبيق نفسه (سياسة ← مواقع السياسة والأخبار،
     * رياضة/بث ← مواقع الرياضة، أغنية/فيلم ← مواقعها ويوتيوب).
     */
    fun indexBlock(list: List<Site>, maxChars: Int = MAX_INDEX_CHARS): String {
        val on = enabledSites(list)
        if (on.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("=== فهرس مواقع المستخدم (").append(on.size).append(" موقعاً مفعّلاً) ===\n")
        sb.append("هذه مواقع حقيقية أضافها المستخدم وتعمل الآن. لا تقل إنك لا تستطيع الوصول إليها.\n")
        sb.append("بروتوكول البحث المنضبط (اتّبعه بهذا الترتيب):\n")
        sb.append("1) حدّد تصنيف السؤال من القائمة أدناه (سياسة، رياضة، أغاني، أفلام، علوم…).\n")
        sb.append("2) استدعِ site_search مع category=التصنيف وquery=كلمات السؤال الأساسية فقط (بلا حشو).\n")
        sb.append("3) إن أعادت نتائج، افتح أفضل رابط بـ web_fetch واقرأه قبل الإجابة.\n")
        sb.append("4) إن لم تُعِد نتائج، أعد site_search بلا category (يبحث في كل المواقع المفعّلة) قبل أن تعتذر.\n")
        sb.append("5) للأغاني والأفلام والبث استعمل media_search: يجمع مواقعك ويوتيوب معاً.\n")
        sb.append("6) اذكر اسم الموقع والرابط في المصادر. لا تخمّن روابط لم تُعِدها الأداة.\n")
        // تجميع حسب التصنيف بترتيب CATEGORIES الثابت.
        val shown = on.take(MAX_INDEX_SITES)
        val grouped = CATEGORIES.mapNotNull { cat ->
            val items = shown.filter { it.category == cat }
            if (items.isEmpty()) null else cat to items
        }
        grouped.forEach { (cat, items) ->
            sb.append("\n[").append(label(cat)).append("] category=").append(cat).append('\n')
            items.forEach { s ->
                sb.append("• ").append(s.name).append(" — ").append(s.domain)
                if (s.searchTemplate.contains("{q}")) sb.append(" (قالب بحث مباشر)")
                sb.append('\n')
            }
        }
        if (on.size > MAX_INDEX_SITES) {
            sb.append("\n… و").append(on.size - MAX_INDEX_SITES).append(" موقعاً آخر غير معروض هنا.\n")
        }
        return sb.toString().trim().take(maxChars)
    }

    /** هل الموقع مطابق لخطة السؤال؟ (تصنيف مطلوب، أو «عام»، أو اسمه/نطاقه يظهر في السؤال) */
    private fun fitsPlan(site: Site, cats: List<String>, tokens: List<String>): Boolean {
        if (cats.isEmpty() || site.category == "general" || site.category in cats) return true
        val hay = normalizeForMatch(site.name + " " + site.domain)
        return tokens.any { hay.contains(it) }
    }

    /**
     * ترتيب مواقع المستخدم لسؤال (LION-ROUTER): من يظهر اسمه في السؤال، ثم تصنيفات الخطة بترتيب
     * أولويتها، ثم «عام»، ثم البقية. دالة نقية مستقرة قابلة للاختبار؛ لا تُسقط أي موقع مفعّل.
     */
    internal fun orderForQuery(list: List<Site>, categories: List<String>, query: String): List<Site> {
        val on = enabledSites(list)
        if (on.isEmpty()) return emptyList()
        val cats = categories.map { normalizeCategory(it) }
        val tokens = queryTokens(query)
        fun rank(s: Site): Int {
            val hay = normalizeForMatch(s.name + " " + s.domain)
            val nameHit = tokens.any { hay.contains(it) }
            val idx = cats.indexOf(s.category)
            val catRank = when {
                idx >= 0 -> idx
                s.category == "general" -> cats.size
                else -> cats.size + 1
            }
            return (if (nameHit) 0 else 1000) + catRank
        }
        return on.sortedBy { rank(it) }
    }

    /** موجتا البحث: (المطابق للخطة بحد [max]، والبقية احتياطاً). */
    internal fun splitWaves(
        list: List<Site>,
        categories: List<String>,
        query: String,
        max: Int
    ): Pair<List<Site>, List<Site>> {
        val ordered = orderForQuery(list, categories, query)
        if (ordered.isEmpty() || max <= 0) return emptyList<Site>() to emptyList()
        val cats = categories.map { normalizeCategory(it) }
        val tokens = queryTokens(query)
        val matched = ordered.filter { fitsPlan(it, cats, tokens) }
        val first = (if (cats.isEmpty()) ordered else matched).take(max)
        val rest = ordered.filterNot { it in first }
        return first to rest
    }

    /**
     * تأريض تلقائي: نتائج من المواقع المفعّلة تُضاف إلى مصادر الرد كباقي مصادر الويب وMCP،
     * فلا يضطر المزود لاستدعاء أداة. تُجرَّب أول [maxSites] موقعاً فقط حفاظاً على الزمن.
     *
     * LION-TIMEBOX: كل موقع في مهمة مستقلة بالتوازي، والكل بميزانية [budgetMs]؛ ما جُمع قبل انتهائها
     * يُسلَّم وما تأخر يُترك. كان التسلسل بلا مهلة يعلّق الجواب دقائق عند موقع بطيء أو محجوب.
     */
    suspend fun sources(
        prefs: SharedPreferences,
        query: String,
        category: String = "",
        limitPerSite: Int = 3,
        maxSites: Int = 8,
        budgetMs: Long = SOURCES_BUDGET_MS,
        categories: List<String>? = null
    ): List<WebSource> {
        // التصنيفات: صريحة من المستدعي، أو التصنيف الممرَّر، أو خطة الموجّه من نص السؤال.
        val cats = categories
            ?: if (category.isBlank()) SearchRouter.plan(query).siteCategories else listOf(normalizeCategory(category))
        val (first, rest) = splitWaves(load(prefs), cats, query, maxSites)
        if (first.isEmpty()) return emptyList()
        val end = System.currentTimeMillis() + budgetMs
        // الموجة الأولى: مواقع نوع السؤال. إن وُجد احتياط فلها 65% من الميزانية وتبقى 35% للموجة الثانية.
        val firstBudget = if (rest.isEmpty()) budgetMs else (budgetMs * FIRST_WAVE_SHARE_PERCENT / 100L)
        val got = runWave(first, query, limitPerSite, firstBudget)
        if (got.isNotEmpty() || rest.isEmpty()) return got
        // لا نتائج من مواقع النوع المطابق: نسأل بقية المواقع المفعّلة بالميزانية المتبقية (لا يُحجب شيء).
        return runWave(rest.take(maxSites), query, limitPerSite, TimeBox.remaining(end))
    }

    /** بحث في موقع واحد سمّاه المستخدم. */
    suspend fun sourcesFrom(site: Site, query: String, limit: Int, budgetMs: Long): List<WebSource> =
        runWave(listOf(site), query, limit, budgetMs)

    private suspend fun runWave(sites: List<Site>, query: String, limitPerSite: Int, budgetMs: Long): List<WebSource> {
        val sinks = sites.map { CopyOnWriteArrayList<WebSource>() }
        val jobs = sites.mapIndexed { index, site ->
            TimeBox.start(Unit) { collectSite(site, query, limitPerSite, sinks[index]) }
        }
        val end = System.currentTimeMillis() + budgetMs
        jobs.forEach { TimeBox.await(it, TimeBox.remaining(end), Unit) }
        return sinks.flatMap { it.toList() }
    }

    /** كلمات طلب لا تخص موضوع البحث (أفعال تشغيل/نقل وصيغ سؤال) — تُحذف من استعلام الموقع. */
    private val INTENT_WORDS = setOf(
        "شغل", "شغلي", "تشغيل", "انقل", "نقل", "ابث", "بث", "ابغي", "ابغى", "ابي", "اريد", "هات", "هاتلي",
        "شاهد", "اشاهد", "شوف", "شوفلي", "اعرض", "ارني", "ورني", "ابحث", "دور", "دورلي", "جيب", "جيبلي",
        "ممكن", "لو", "سمحت", "من", "فضلك", "عن", "على", "في", "ماذا", "ما", "هي", "هو", "كم", "هل",
        "يقول", "قال", "تقول", "اخبار", "خبر", "نتيجه", "نتائج"
    )

    /**
     * استعلام الموقع: موضوع السؤال فقط. تُحذف أفعال الطلب وكلمات الاستفهام واسم الموقع نفسه (ذكره في السؤال
     * اختيار للمصدر لا موضوع بحث)، فلا تُرسَل جملة كاملة إلى قالب بحث الموقع فتعود بلا نتائج. إن لم يبقَ شيء
     * (مثل «افتح كووورة») يُرجَع النص الأصلي فيُعرض جديد الموقع.
     */
    internal fun focusQuery(site: Site, query: String): String {
        val own = normalizeForMatch(site.name + " " + site.domain.substringBefore('.'))
        val kept = query.lowercase()
            .replace(Regex("[\\u064B-\\u0652\\u0640]"), "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 && it !in INTENT_WORDS && it !in STOP_WORDS && !(it.length >= 4 && own.contains(it)) }
        return kept.joinToString(" ").ifBlank { query }
    }

    /**
     * مصادر موقع واحد، تُضاف إلى [sink] أولاً بأول فيبقى ما جُمع حتى لو انتهت الميزانية في المنتصف.
     *
     * LION-SITES-DIRECT: المسار التلقائي كان يعتمد على قالب بحث اختياري ثم على محرك خارجي (site:) الذي
     * يحجب الطلبات الآلية غالباً، بينما أداة site_search وحدها تجلب صفحة الموقع وتستخرج روابطها؛ فكان
     * الموقع المسمّى في السؤال يعود بلا شيء. الآن الجلب المباشر (الرئيسية + صفحة بحث الموقع) يعمل بالتوازي
     * لكل موقع، ويُضاف كل رابط مطابق فور وصوله، والمحرك الخارجي احتياط أخير، وإن لم يُجلب شيء يُسلَّم
     * المزود مصدراً يسمّي الموقع ورابطه ليقرأه بـ web_fetch بدل أن يبدو الموقع غير موجود.
     */
    private suspend fun collectSite(site: Site, query: String, limitPerSite: Int, sink: MutableList<WebSource>) {
        val focus = focusQuery(site, query)
        val tokens = queryTokens(focus)
        // LION-SITE-ADAPTERS: طريقة مجرَّبة خاصة بالموقع أولاً.
        val adapted = runCatching { SiteAdapters.search(site, query, limitPerSite) }.getOrNull()
        if (!adapted.isNullOrEmpty()) {
            sink.addAll(adapted)
            return
        }
        // موقع يرفض الطلبات الآلية: لا ننتظر محاولات فاشلة.
        if (SiteAdapters.isBlocked(site.domain)) return
        if (site.category == "news" || site.category == "politics" || site.category == "sports") {
            val news = runCatching { SiteAdapters.news(site, focus, limitPerSite) }.getOrDefault(emptyList())
            if (news.isNotEmpty()) {
                sink.addAll(news)
                return
            }
        }
        val seen = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        fun addLinks(page: WebTools.Page, from: String) {
            val ranked = page.links
                .filter { (label, href) ->
                    domainOf(href).endsWith(site.domain, ignoreCase = true) && href != from && matchesQuery(label, href, tokens)
                }
                .sortedByDescending { scoreOf(it.first, it.second, tokens) }
            for ((label, href) in ranked) {
                if (seen.size >= limitPerSite * 2) break
                if (seen.add(href)) {
                    sink.add(WebSource(label.ifBlank { href }, href, "رابط من " + site.name + " يخص: " + focus, origin = "site"))
                }
            }
        }
        val pages = ArrayList<kotlinx.coroutines.Deferred<Unit>>()
        // أ) الصفحة الرئيسية (الأوثق جلباً): روابط الأخبار/الأفلام/المباريات المطابقة للموضوع.
        pages.add(TimeBox.start(Unit) {
            val home = withContext(Dispatchers.IO) { WebTools.fetch(site.url, 1_500_000, true) }
            addLinks(home, site.url)
        })
        // ب) صفحة بحث الموقع: قالب المستخدم ثم أول مسار شائع.
        val candidate = candidateSearchUrls(site, focus).firstOrNull()
        if (candidate != null) {
            pages.add(TimeBox.start(Unit) {
                val page = withContext(Dispatchers.IO) { WebTools.fetch(candidate, 1_500_000, true) }
                addLinks(page, candidate)
            })
        }
        // ج) قالب البحث الصريح: مقتطف يخص السؤال من صفحة النتائج نفسها.
        searchUrl(site, focus)?.let { direct ->
            pages.add(TimeBox.start(Unit) {
                WebGrounding.fetchExcerpt(direct, focus)?.let { (url, text) ->
                    sink.add(WebSource(site.name + " — بحث الموقع", url, text, origin = "site"))
                }
                Unit
            })
        }
        pages.forEach { runCatching { it.await() } }
        // د) قراءة أول نتيجة مطابقة كاملة، أو محرك البحث (site:) إن لم يُجلب شيء.
        val first = sink.firstOrNull { it.title != site.name + " — بحث الموقع" }
        if (first != null) {
            runCatching { WebGrounding.fetchExcerpt(first.url, focus) }.getOrNull()?.let { (url, text) ->
                sink.add(WebSource(site.name + " — قراءة كاملة", url, text, origin = "site"))
            }
        } else {
            val results = runCatching { GlobalSearch.searchPublic(engineQuery(site, focus), limitPerSite) }
                .getOrDefault(emptyList())
                .filter { domainOf(it.url).endsWith(site.domain, ignoreCase = true) }
            results.forEach { sink.add(WebSource(it.title, it.url, it.snippet, origin = "site")) }
        }
        if (sink.isEmpty()) {
            sink.add(
                WebSource(
                    site.name, site.url,
                    "موقع «" + site.name + "» مفعّل في فهرس المستخدم (تصنيف " + label(site.category) + ") لكن لم يُستخرج منه " +
                        "رابط مطابق لـ«" + focus + "» تلقائياً. اقرأه مباشرة بـ web_fetch على هذا الرابط أو ابحث فيه بـ site_search.",
                    origin = "site"
                )
            )
        }
    }

    /** كلمات السؤال بعد تطبيع عربي مبسّط — تُستعمل لمطابقة عناوين روابط الموقع. */
    private fun queryTokens(query: String): List<String> =
        query.lowercase()
            .replace(Regex("[\\u064B-\\u0652\\u0640]"), "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ة', 'ه').replace('ى', 'ي')
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .distinct()

    private val STOP_WORDS = setOf(
        "اليوم", "الان", "الآن", "افضل", "أفضل", "موقع", "مواقع", "صفحه", "صفحة",
        "the", "and", "for", "with", "from", "this", "that"
    )

    private fun normalizeForMatch(text: String): String =
        text.lowercase()
            .replace(Regex("[\\u064B-\\u0652\\u0640]"), "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ة', 'ه').replace('ى', 'ي')

    /**
     * روابط ليست نتائج: صفحات البحث نفسها (?s= ?q= /search/)، وروابط التنقّل الثابتة
     * (القائمة، تسجيل الدخول، twitter، الوضع المظلم…).
     *
     * سبب الإضافة: في الاختبار الفعلي على المواقع المضافة ظهرت «نتائج زائفة» — سؤال بلا معنى
     * (`zzzqx غير موجود 12345`) أعاد `livesmatch.com/?s=…` بعنوان «القائمة»، و`cora.city/?q=…`
     * بعنوان «twitter»، و`xda…/?s=…` بعنوان «Sign in». السبب أن المطابقة كانت تقبل أي رابط
     * يحوي كلمة من السؤال، وصفحة البحث نفسها تحوي السؤال في رابطها فتُعدّ نتيجةً لنفسها.
     */
    private fun isNoiseLink(label: String, href: String): Boolean {
        val l = normalizeForMatch(label).trim()
        val h = href.lowercase()
        if (l.length < 3) return true
        if (l in NOISE_LABELS) return true
        if (h.contains("?s=") || h.contains("&s=") || h.contains("?q=") || h.contains("&q=") ||
            h.contains("?query=") || h.contains("?keyword=") || h.contains("/search/") ||
            h.contains("?p=") || h.contains("/page/")
        ) return true
        return false
    }

    private val NOISE_LABELS = setOf(
        "القائمه", "الرئيسيه", "تسجيل الدخول", "تسجيل خروج", "اتصل بنا", "سياسه الخصوصيه",
        "twitter", "facebook", "google news", "الوضع المظلم", "اغلاق", "المزيد", "التالي",
        "السابق", "الوسوم", "ارشيف", "الأرشيف", "home", "login", "sign in", "menu"
    )

    /** كم كلمة من السؤال تطابق هذا الرابط؟ (يُستخدم لترتيب النتائج بالأدق أولاً) */
    private fun scoreOf(label: String, href: String, tokens: List<String>): Int {
        if (tokens.isEmpty()) return 0
        val title = normalizeForMatch(label)
        val path = normalizeForMatch(href.substringBefore('?'))
        return tokens.count { title.contains(it) } * 2 + tokens.count { path.contains(it) }
    }

    /** هل يخص هذا الرابط السؤال؟ تطابق حقيقي بعد استبعاد روابط البحث والتنقّل. */
    private fun matchesQuery(label: String, href: String, tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return true
        if (isNoiseLink(label, href)) return false
        val hay = normalizeForMatch(label) + " " + normalizeForMatch(href.substringBefore('?'))
        return tokens.any { hay.contains(it) }
    }

    /** مسارات بحث شائعة داخل المواقع، تُجرَّب حين لا يوجد قالب بحث محدد للموقع. */
    private val SEARCH_PATHS = listOf(
        "/search?q={q}", "/?s={q}", "/search?query={q}", "/search?keyword={q}", "/search/{q}"
    )

    /** روابط بحث مرشّحة للموقع: القالب المحدد أولاً ثم المسارات الشائعة. */
    private fun candidateSearchUrls(site: Site, query: String): List<String> {
        val enc = runCatching { java.net.URLEncoder.encode(query, "UTF-8") }.getOrDefault(query)
        val out = LinkedHashSet<String>()
        searchUrl(site, query)?.let { out.add(it) }
        val base = site.url.trimEnd('/')
        SEARCH_PATHS.forEach { out.add(base + it.replace("{q}", enc)) }
        return out.toList()
    }

    /**
     * البحث داخل المواقع المضافة بجلب فعلي لصفحات الموقع (لا محرك خارجي فقط):
     * 1) يُجرَّب قالب بحث الموقع ثم مسارات بحث شائعة، وتُستخرج روابط النتائج المطابقة للسؤال.
     * 2) تُقرأ الصفحة الرئيسية كاحتياط لاستخراج روابط مطابقة (يحلّ مشكلة «الصفحة الرئيسية فقط»).
     * 3) يُقتطع نص يخص السؤال من أول نتيجة عبر WebGrounding.fetchExcerpt.
     * 4) محرك البحث (site:) يبقى مساراً أخيراً فقط إن فشل الجلب الفعلي.
     *
     * LION-TIMEBOX: المواقع تُفحص بالتوازي وبميزانية [SEARCH_BUDGET_MS]؛ موقع بطيء يظهر بسطر
     * «تأخّر» ولا يعلّق الباقين (كان تسلسلاً حتى 12 موقعاً × عشرات الجلبات).
     */
    suspend fun search(prefs: SharedPreferences, query: String, category: String, limitPerSite: Int = 4): String {
        val all = load(prefs)
        // تصفية مرنة هنا أيضاً: طلب فيلم على موقع صُنّف خطأً لا يبقى بلا نتائج (LION-SITE-FALLBACK).
        val sites = if (category.isBlank()) {
            orderForQuery(all, SearchRouter.plan(query).siteCategories, query).take(12)
        } else {
            selectWithFallback(all, category, 12)
        }
        if (sites.isEmpty()) {
            val off = all.count { !it.enabled }
            return "لا مواقع مفعّلة" + (if (category.isBlank()) "" else " في هذا التصنيف") +
                (if (off > 0) " (لديك $off موقعاً معطّلاً — فعّلها من «البيئة المحلية ← مواقع الويب)" else "") +
                ". أضف موقعاً بالأداة site_add (الرابط والاسم والتصنيف)."
        }
        val tokens = queryTokens(query)
        val picked = sites.take(12)
        val jobs = picked.map { site ->
            TimeBox.start("") { searchOneSite(site, query, tokens, limitPerSite) }
        }
        val end = System.currentTimeMillis() + SEARCH_BUDGET_MS
        val parts = jobs.mapIndexed { index, job ->
            TimeBox.await(job, TimeBox.remaining(end), "").ifBlank {
                val site = picked[index]
                "■ " + site.name + " (" + site.domain + ")\n  تأخّر الموقع في الرد أو حجب الطلب؛ افتحه مباشرة: " + site.url + "\n"
            }
        }
        return parts.joinToString("\n").trim()
    }

    /** بحث موقع واحد وإرجاع نصه الجاهز (انظر [search]). */
    private suspend fun searchOneSite(site: Site, query: String, tokens: List<String>, limitPerSite: Int): String {
        val out = StringBuilder()
        out.append("■ ").append(site.name).append(" (").append(site.domain).append(")\n")
        val hits = LinkedHashMap<String, String>() // url -> title
        var fetchedAny = false

        // 1) صفحات بحث الموقع (قالب المستخدم ثم المسارات الشائعة — أول 4 فقط حفاظاً على الزمن)
        for (candidate in candidateSearchUrls(site, query).take(4)) {
            val page = runCatching {
                withContext(Dispatchers.IO) { WebTools.fetch(candidate, 1_500_000, true) }
            }.getOrNull() ?: continue
            fetchedAny = true
            page.links.forEach { (label, href) ->
                if (!domainOf(href).endsWith(site.domain, ignoreCase = true)) return@forEach
                if (href == candidate) return@forEach
                if (matchesQuery(label, href, tokens)) hits.putIfAbsent(href, label)
            }
            if (hits.size >= limitPerSite) break
        }

        // 2) الصفحة الرئيسية: روابط مطابقة للسؤال
        if (hits.size < limitPerSite) {
            val home = runCatching {
                withContext(Dispatchers.IO) { WebTools.fetch(site.url, 1_500_000, true) }
            }.getOrNull()
            if (home != null) {
                fetchedAny = true
                home.links.forEach { (label, href) ->
                    if (!domainOf(href).endsWith(site.domain, ignoreCase = true)) return@forEach
                    if (matchesQuery(label, href, tokens)) hits.putIfAbsent(href, label)
                }
            }
        }

        // 3) نص يخص السؤال من أول نتيجة (أو من الصفحة الرئيسية)
        // الترتيب بالأدق أولاً: scoreOf يقيس كلمات السؤال في العنوان (وزن 2) والمسار (وزن 1).
        // (sortedByDescending مستقرّة: تعاد النتائج المتساوية بترتيب الجلب الأصلي.)
        val ranked = hits.entries.sortedByDescending { scoreOf(it.value, it.key, tokens) }
        val firstUrl = ranked.firstOrNull()?.key ?: site.url
        val excerpt = runCatching { WebGrounding.fetchExcerpt(firstUrl, query) }.getOrNull()

        if (hits.isNotEmpty()) {
            ranked.take(limitPerSite).forEach { (url, title) ->
                out.append("  • ").append(title.ifBlank { url }).append('\n')
                    .append("    ").append(url).append('\n')
            }
        }
        excerpt?.second?.takeIf { it.isNotBlank() }?.let { text ->
            out.append("  ↳ مقتطف: ").append(text.replace(Regex("\\s+"), " ").take(400)).append('\n')
        }

        // 4) مسار أخير: محرك بحث خارجي داخل النطاق (site:) إن لم يُجلب شيء من الموقع
        if (hits.isEmpty() && excerpt == null) {
            val results = runCatching { GlobalSearch.searchPublic(engineQuery(site, query), limitPerSite) }
                .getOrDefault(emptyList()).filter { domainOf(it.url).endsWith(site.domain, ignoreCase = true) }
            if (results.isEmpty()) {
                out.append("  لم أستطع استخراج نتائج من الموقع")
                out.append(if (fetchedAny) " (جُلب لكن بلا روابط مطابقة)" else " (تعذّر الجلب)")
                out.append("؛ افتحه مباشرة: ").append(site.url).append('\n')
            } else {
                results.forEach { out.append("  • ").append(it.title).append('\n').append("    ").append(it.url).append('\n') }
            }
        }
        out.append('\n')
        return out.toString()
    }
}
