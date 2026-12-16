package com.lion.ai.tools

import java.net.URLEncoder

/**
 * مركز بحث أو توثيق يُفتح برابط مباشر (بلا مفتاح API).
 * القالب يحوي {q} فقط؛ يُشفَّر الاستعلام عند البناء.
 */
data class SearchHub(
    val id: String,
    val name: String,
    /** engine = محرك عام، community = مجتمع مطورين، docs = توثيق، packages = حزم ومستودعات. */
    val kind: String,
    val template: String,
    val note: String = ""
)

/**
 * فهرس المحركات ومراكز المطورين المتاحة لكل المزودات عبر أداة mcp_catalog (قسم «روابط البحث المباشرة»).
 * الوكيل يبني الرابط بـ SearchHubs.url ثم يجلبه بأداة قراءة الويب أو يفتحه في متصفح التطبيق.
 *
 * ملاحظة: Google وBing وYandex لا توفّر واجهة بحث ويب مجانية عامة اليوم (Custom Search JSON API مغلق للجدد
 * ويتوقف في 2027، وBing Search API أُوقفت في 2025)، لذا الاعتماد على الروابط المباشرة أو خوادم MCP للبحث.
 */
object SearchHubs {
    private const val ENGINE_NOTE = "قد يعرض كابتشا/موافقة عند الجلب الآلي؛ افتحه في متصفح التطبيق أو استعمل خادم بحث MCP."

    val ALL: List<SearchHub> = listOf(
        SearchHub("google", "Google", "engine", "https://www.google.com/search?q={q}", ENGINE_NOTE),
        SearchHub("yandex", "Yandex", "engine", "https://yandex.com/search/?text={q}", ENGINE_NOTE),
        SearchHub("bing", "Microsoft Bing", "engine", "https://www.bing.com/search?q={q}"),
        SearchHub("duckduckgo", "DuckDuckGo", "engine", "https://duckduckgo.com/?q={q}"),
        SearchHub("brave", "Brave Search", "engine", "https://search.brave.com/search?q={q}"),
        SearchHub(
            "xda-forums", "XDA Forums", "community",
            "https://www.google.com/search?q=site%3Axdaforums.com+{q}",
            "بحث موقعي عبر Google لأن بحث المنتدى الداخلي يتطلب جلسة."
        ),
        SearchHub(
            "xda-news", "XDA Developers (مقالات)", "community",
            "https://www.google.com/search?q=site%3Axda-developers.com+{q}"
        ),
        SearchHub("stackoverflow", "Stack Overflow", "community", "https://stackoverflow.com/search?q={q}"),
        SearchHub("github", "GitHub (مستودعات)", "community", "https://github.com/search?q={q}&type=repositories"),
        SearchHub("reddit-androiddev", "r/androiddev", "community", "https://www.reddit.com/r/androiddev/search/?q={q}&restrict_sr=1"),
        SearchHub("android-docs", "Android Developers", "docs", "https://developer.android.com/s/results?q={q}"),
        SearchHub("mdn", "MDN Web Docs", "docs", "https://developer.mozilla.org/en-US/search?q={q}"),
        SearchHub("mslearn", "Microsoft Learn", "docs", "https://learn.microsoft.com/en-us/search/?terms={q}"),
        SearchHub("kotlin", "Kotlin Docs", "docs", "https://kotlinlang.org/search/?q={q}"),
        SearchHub("termux-wiki", "Termux Wiki", "docs", "https://wiki.termux.com/index.php?search={q}"),
        SearchHub("npm", "npm", "packages", "https://www.npmjs.com/search?q={q}"),
        SearchHub("pypi", "PyPI", "packages", "https://pypi.org/search/?q={q}"),
        SearchHub("maven", "Maven Central", "packages", "https://central.sonatype.com/search?q={q}"),
        SearchHub("huggingface", "Hugging Face (نماذج)", "packages", "https://huggingface.co/models?search={q}"),
        SearchHub("alpine-pkgs", "حزم Alpine (apk)", "packages", "https://pkgs.alpinelinux.org/packages?name={q}"),
        SearchHub(
            "termux-pkgs", "حزم Termux (pkg)", "packages",
            "https://github.com/search?q=repo%3Atermux%2Ftermux-packages+{q}&type=code"
        )
    )

    fun byId(id: String): SearchHub? = ALL.firstOrNull { it.id == id.trim().lowercase() }

    /** يبني الرابط النهائي؛ الاستعلام يُشفَّر UTF-8 (المسافة تصبح +). */
    fun url(hub: SearchHub, query: String): String =
        hub.template.replace("{q}", URLEncoder.encode(query.trim(), "UTF-8"))

    /** نص يُلحق بخرج mcp_catalog ليراه كل مزوّد. */
    fun describe(): String = buildString {
        appendLine("روابط البحث المباشرة (بلا مفتاح) — استبدل {q} بالاستعلام المشفَّر ثم اجلب الرابط أو افتحه في متصفح التطبيق:")
        ALL.forEach { hub ->
            append("• ").append(hub.id).append(" — ").append(hub.name).append(": ").append(hub.template)
            if (hub.note.isNotBlank()) append("  (").append(hub.note).append(')')
            append('\n')
        }
        append("للبحث المنظّم عبر MCP فضّل خوادم المجال search النشطة في الدليل (jina، parallel، keenable)، أو استخدم أداة web_search المدمجة.")
    }
}
