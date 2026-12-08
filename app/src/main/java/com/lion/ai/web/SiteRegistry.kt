package com.lion.ai.web

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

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
 *
 * التخزين في التفضيلات كـ JSON؛ المنطق الخالص (تطبيع/تحليل/بناء الاستعلام) بلا اعتماد
 * على أندرويد فيُختبر مباشرة.
 */
object SiteRegistry {
    const val PREF_KEY = "site_registry_v1"
    const val MAX_SITES = 200
    /** سقف المواقع المعروضة في فهرس المزود (الباقي يُذكر عدداً) كي لا يتضخّم الطلب. */
    const val MAX_INDEX_SITES = 40
    const val MAX_INDEX_CHARS = 2_400

    /** التصنيفات: الستة الأصلية + سبعة تغطي السياسة والمجتمع والفن والثقافة والعلوم والأبحاث والمطورين. */
    val CATEGORIES = listOf(
        "movies", "music", "sports", "apps", "news", "general",
        "politics", "society", "arts", "culture", "science", "research", "devs"
    )

    /** أسماء عربية للعرض في الواجهة والفهرس. */
    val LABELS: Map<String, String> = linkedMapOf(
        "movies" to "أفلام ومسلسلات",
        "music" to "أغاني وصوت",
        "sports" to "رياضة وبث",
        "apps" to "متاجر تطبيقات",
        "news" to "أخبار",
        "politics" to "سياسة",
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
            Regex("فيلم|افلام|أفلام|مسلسل|movie|film|series|tv").containsMatchIn(t) -> "movies"
            // «اغاني/أغاني» لا تحوي «اغن» المتتابعة (ألف بين الغين والنون)؛ لذا صيغ الكلمة كاملة هنا
            Regex("اغان|أغان|اغني|أغني|اغنا|أغنا|اغن|أغن|موسيق|صوت|music|song|audio").containsMatchIn(t) -> "music"
            Regex("رياض|مباراة|مباريات|بث|sport|live|match").containsMatchIn(t) -> "sports"
            Regex("تطبيق|تطبيقات|متجر|app|store|apk").containsMatchIn(t) -> "apps"
            Regex("خبر|اخبار|أخبار|news").containsMatchIn(t) -> "news"
            // الجديدة: تُفحص بعد الأصلية كي لا تخطف كلماتها تصنيفاً قديماً.
            Regex("سياس|حكوم|برلمان|انتخاب|دبلوماس|politic|government|parliament|election").containsMatchIn(t) -> "politics"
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
    fun guessCategory(text: String): String {
        val c = normalizeCategory(text)
        return if (c == "general") "" else c
    }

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
     * فهرس المواقع المفعّلة لرسالة النظام: يجعل المزود يعرف ما لدى المستخدم قبل أن يقرر
     * البحث، ويوجّهه إلى site_search/web_fetch بدل تخمين الروابط. "" إن لا مواقع مفعّلة.
     */
    fun indexBlock(list: List<Site>, maxChars: Int = MAX_INDEX_CHARS): String {
        val on = enabledSites(list)
        if (on.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("مواقع المستخدم المفعّلة (").append(on.size)
            .append(") — ابحث داخلها بـ site_search، وافتح أي صفحة منها بـ web_fetch:\n")
        on.take(MAX_INDEX_SITES).forEach { s ->
            sb.append("• ").append(s.name).append(" — ").append(s.domain)
                .append(" [").append(label(s.category)).append(']')
            if (s.searchTemplate.contains("{q}")) sb.append(" (بحث مباشر)")
            sb.append('\n')
        }
        if (on.size > MAX_INDEX_SITES) sb.append("… و").append(on.size - MAX_INDEX_SITES).append(" موقعاً آخر.\n")
        return sb.toString().trim().take(maxChars)
    }

    /**
     * تأريض تلقائي: نتائج من المواقع المفعّلة تُضاف إلى مصادر الرد كباقي مصادر الويب وMCP،
     * فلا يضطر المزود لاستدعاء أداة. تُجرَّب أول [maxSites] موقعاً فقط حفاظاً على الزمن.
     */
        suspend fun sources(
        prefs: SharedPreferences,
        query: String,
        category: String = "",
        limitPerSite: Int = 3,
        maxSites: Int = 8
    ): List<WebSource> {
        val cat = if (category.isBlank()) guessCategory(query) else category
        val sites = select(load(prefs), cat).take(maxSites)
        if (sites.isEmpty()) return emptyList()
        val out = ArrayList<WebSource>()
        for (site in sites) {
            // 1) قالب البحث الخاص بالموقع (searchTemplate): يُجلب فعلياً ويُقتطع منه ما يخص السؤال،
            //    بدل الاكتفاء بـ site:النطاق الذي يعيد الصفحة الرئيسية غالباً.
            searchUrl(site, query)?.let { direct ->
                runCatching { WebGrounding.fetchExcerpt(direct, query) }.getOrNull()?.let { (url, text) ->
                    out.add(WebSource(site.name + " — بحث الموقع", url, text, origin = "site"))
                }
            }
            // 2) نتائج محرك البحث داخل النطاق (site:) كمسار ثانٍ.
            val results = runCatching { GlobalSearch.searchEngine("all", engineQuery(site, query), limitPerSite) }
                .getOrDefault(emptyList())
                .filter { domainOf(it.url).endsWith(site.domain, ignoreCase = true) }
            results.forEach { out.add(WebSource(it.title, it.url, it.snippet, origin = "site")) }
            // 3) قراءة كاملة لصفحة النتيجة الأولى داخل الموقع: تحلّ مشكلة «الصفحة الرئيسية فقط».
            results.firstOrNull()?.let { first ->
                runCatching { WebGrounding.fetchExcerpt(first.url, query) }.getOrNull()?.let { (url, text) ->
                    out.add(WebSource(site.name + " — قراءة كاملة", url, text, origin = "site"))
                }
            }
        }
        return out
    }

    /** البحث داخل المواقع المضافة: نتائج كل موقع عبر محركات البحث (site:)، مع رابط بحث الموقع نفسه إن حُدد قالب. */
    suspend fun search(prefs: SharedPreferences, query: String, category: String, limitPerSite: Int = 4): String {
        val all = load(prefs)
        val sites = select(all, category)
        if (sites.isEmpty()) {
            val off = all.count { !it.enabled }
            return "لا مواقع مفعّلة" + (if (category.isBlank()) "" else " في هذا التصنيف") +
                (if (off > 0) " (لديك $off موقعاً معطّلاً — فعّلها من «البيئة المحلية ← مواقع الويب»)" else "") +
                ". أضف موقعاً بالأداة site_add (الرابط والاسم والتصنيف)."
        }
        val out = StringBuilder()
        for (site in sites.take(12)) {
            val results = runCatching { GlobalSearch.searchEngine("all", engineQuery(site, query), limitPerSite) }
                .getOrDefault(emptyList()).filter { domainOf(it.url).endsWith(site.domain, ignoreCase = true) }
            out.append("■ ").append(site.name).append(" (").append(site.domain).append(")\n")
            searchUrl(site, query)?.let { out.append("  بحث الموقع: ").append(it).append('\n') }
            if (results.isEmpty()) out.append("  لا نتائج مفهرسة؛ افتح الموقع مباشرة: ").append(site.url).append('\n')
            results.forEach { out.append("  • ").append(it.title).append('\n').append("    ").append(it.url).append('\n') }
            out.append('\n')
        }
        return out.toString().trim()
    }
}
