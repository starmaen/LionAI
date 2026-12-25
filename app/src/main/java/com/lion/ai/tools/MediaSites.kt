package com.lion.ai.tools

import com.lion.ai.web.SiteRegistry
import org.json.JSONObject

/**
 * إضافة مصادر وسائط مجانية إلى قاعدة مواقع المستخدم بضغطة واحدة، ثم يبحث فيها
 * media_search وsite_search كأي موقع أضافه المستخدم.
 *
 * لماذا: قاعدة المواقع تعمل فعلاً، لكن المزود كان يحتاج إضافة كل موقع على حدة بـsite_add
 * (رابط + اسم + تصنيف) قبل أن يجد شيئاً. هذه الحزمة تربط وضع الميديا بمصادر حقيقية
 * مجانية للصوت والصورة والفيديو (ساوند كلاود، إنترنت أرشيف، جامندو، بيكسلز...).
 * كل المواقع عامة ومجانية، ولا تحتاج مفتاحاً لدخول صفحة البحث.
 */
object MediaSites {

    data class PackSite(val name: String, val url: String, val category: String, val search: String)

    val PACK: List<PackSite> = listOf(
        PackSite("ساوند كلاود", "https://soundcloud.com", "music", "https://soundcloud.com/search?q={q}"),
        PackSite("جامندو", "https://www.jamendo.com", "music", "https://www.jamendo.com/search?q={q}"),
        PackSite("أرشيف الموسيقى الحرة", "https://freemusicarchive.org", "music", "https://freemusicarchive.org/search?quicksearch={q}"),
        PackSite("إنترنت أرشيف", "https://archive.org", "general", "https://archive.org/search?query={q}"),
        PackSite("فيميو", "https://vimeo.com", "movies", "https://vimeo.com/search?q={q}"),
        PackSite("ديلي موشن", "https://www.dailymotion.com", "movies", "https://www.dailymotion.com/search/{q}/videos"),
        PackSite("بيكسلز", "https://www.pexels.com", "arts", "https://www.pexels.com/search/{q}/"),
        PackSite("بيكسابي", "https://pixabay.com", "arts", "https://pixabay.com/images/search/{q}/"),
        PackSite("أنسبلاش", "https://unsplash.com", "arts", "https://unsplash.com/s/photos/{q}"),
        PackSite("أوبن فيرس", "https://openverse.org", "arts", "https://openverse.org/search/?q={q}"),
        PackSite("ويكيميديا كومنز", "https://commons.wikimedia.org", "general", "https://commons.wikimedia.org/w/index.php?search={q}"),
        PackSite("صور ناسا", "https://images.nasa.gov", "science", "https://images.nasa.gov/search?q={q}")
    )

    fun run(ctx: ToolContext, args: JSONObject): String {
        val action = args.optString("action", "list").trim().lowercase()
        val current = SiteRegistry.load(ctx.prefs)
        return when (action) {
            "add" -> {
                val customUrl = args.optString("url").trim()
                if (customUrl.isNotBlank()) {
                    val url = SiteRegistry.normalizeUrl(customUrl) ?: return "❌ رابط غير صالح: $customUrl"
                    val name = args.optString("name").trim().ifBlank { SiteRegistry.domainOf(url) }
                    val category = SiteRegistry.normalizeCategory(args.optString("category"))
                    val site = SiteRegistry.Site(url, name, category, args.optString("search").trim(), true)
                    SiteRegistry.save(ctx.prefs, SiteRegistry.withSite(current, site))
                    return "✅ أُضيف موقع «$name» (${SiteRegistry.label(category)}) إلى قاعدة المواقع. ابحث فيه الآن بـsite_search أو media_search."
                }
                var list = current
                PACK.forEach { p ->
                    list = SiteRegistry.withSite(list, SiteRegistry.Site(p.url, p.name, p.category, p.search, true))
                }
                SiteRegistry.save(ctx.prefs, list)
                buildString {
                    append("✅ أُضيفت حزمة الوسائط (${PACK.size} مصدراً مجانياً) إلى قاعدة المواقع وفُعِّلت:\n")
                    PACK.forEach { append("· ${it.name} — ${SiteRegistry.label(it.category)}\n") }
                    append("\nاستعمل الآن media_search أو site_search (category=music للأغاني، movies للأفلام، arts للصور) ثم اعرض الناتج.")
                }
            }
            "remove" -> {
                val key = args.optString("url").ifBlank { args.optString("name") }.trim()
                if (key.isEmpty()) return "حدّد url أو name للحذف."
                val updated = SiteRegistry.withoutSite(current, key)
                SiteRegistry.save(ctx.prefs, updated)
                if (updated.size == current.size) "لم أجد موقعاً يطابق «$key»." else "🗑 حُذف «$key» من قاعدة المواقع."
            }
            else -> buildString {
                append("🌐 حزمة الوسائط المجانية (media_sites):\n")
                PACK.forEach { append("· ${it.name} (${SiteRegistry.label(it.category)}) — ${it.url}\n") }
                append("\nالمواقع المضافة عندك: ${current.size}")
                if (current.isNotEmpty()) append(" — ").append(current.take(8).joinToString("، ") { it.name })
                append("\nلإضافتها: media_sites action=add. ولإضافة موقع واحد: site_add بـurl وname وcategory.")
            }
        }
    }
}
