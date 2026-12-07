package com.lion.ai.web

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * سجل مواقع يديره المستخدم: يضيف الموقع برابطه ويصنّفه (أفلام، أغاني، بث رياضي، متاجر تطبيقات، عام)،
 * فيبحث المزود داخل هذه المواقع عبر محركات البحث الموجودة (site:النطاق) أو عبر قالب بحث خاص بالموقع.
 * التخزين في التفضيلات كـ JSON؛ المنطق الخالص (تطبيع/تحليل/بناء الاستعلام) بلا اعتماد على أندرويد فيُختبر مباشرة.
 */
object SiteRegistry {
    const val PREF_KEY = "site_registry_v1"
    const val MAX_SITES = 200
    val CATEGORIES = listOf("movies", "music", "sports", "apps", "news", "general")

    data class Site(
        val url: String,
        val name: String,
        val category: String,
        /** قالب بحث اختياري يحتوي {q}، مثل https://site.com/search?q={q} */
        val searchTemplate: String = ""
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
            else -> "general"
        }
    }

    fun parse(json: String?): List<Site> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = normalizeUrl(o.optString("url")) ?: return@mapNotNull null
                Site(url, o.optString("name").ifBlank { domainOf(url) }, normalizeCategory(o.optString("category")), o.optString("search"))
            }
        }.getOrDefault(emptyList())
    }

    fun serialize(sites: List<Site>): String = JSONArray().also { arr ->
        sites.forEach { arr.put(JSONObject().put("url", it.url).put("name", it.name).put("category", it.category).put("search", it.searchTemplate)) }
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

    /** استعلام البحث داخل موقع: قالب الموقع إن وُجد، وإلا site:النطاق عبر محرك بحث عام. */
    fun searchUrl(site: Site, query: String): String? =
        if (site.searchTemplate.contains("{q}"))
            site.searchTemplate.replace("{q}", java.net.URLEncoder.encode(query, "UTF-8")) else null

    fun engineQuery(site: Site, query: String): String = "site:${site.domain} $query"

    fun select(list: List<Site>, category: String): List<Site> {
        val c = category.trim()
        return if (c.isBlank()) list else normalizeCategory(c).let { cat -> list.filter { it.category == cat } }
    }

    fun load(prefs: SharedPreferences): List<Site> = parse(prefs.getString(PREF_KEY, ""))
    fun save(prefs: SharedPreferences, sites: List<Site>) { prefs.edit().putString(PREF_KEY, serialize(sites)).apply() }

    /** البحث داخل المواقع المضافة: نتائج كل موقع عبر محركات البحث (site:)، مع رابط بحث الموقع نفسه إن حُدد قالب. */
    suspend fun search(prefs: SharedPreferences, query: String, category: String, limitPerSite: Int = 4): String {
        val sites = select(load(prefs), category)
        if (sites.isEmpty()) return "لا مواقع مضافة" + (if (category.isBlank()) "" else " في هذا التصنيف") +
            ". أضف موقعاً بالأداة site_add (الرابط والاسم والتصنيف)."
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
