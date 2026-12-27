package com.lion.ai.tools

import com.lion.ai.web.SiteRegistry
import com.lion.ai.web.SourceCatalog

/**
 * الفهرس الموحّد بثلاث مجموعات: بحث وأخبار · ميديا وبث · برمجة وتطوير.
 * يُبنى من الحالة الفعلية (الخوادم المفعّلة وأدواتها المعلنة ومواقع المستخدم)، فكل ما يُضاف لاحقاً
 * يدخل تلقائياً، وما لم تُجلب أدواته يُوسم «غير مؤكد» ولا يُعرض كأنه بالخدمة.
 */
object ResourceIndex {
    enum class Group(val label: String) {
        SEARCH("🔎 بحث عام وأخبار"), MEDIA("🎬 ميديا وبث مباشر"), DEV("🛠️ برمجة وتطوير")
    }

    fun groupOf(domain: McpDomain): Group = when (domain) {
        McpDomain.MEDIA, McpDomain.STREAMING, McpDomain.SOCIAL -> Group.MEDIA
        McpDomain.CODE, McpDomain.DOCS, McpDomain.DATA, McpDomain.SECURITY,
        McpDomain.AUTOMATION, McpDomain.NETWORK, McpDomain.AI, McpDomain.MEMORY -> Group.DEV
        McpDomain.SEARCH, McpDomain.NEWS, McpDomain.SPORTS, McpDomain.FINANCE,
        McpDomain.MAPS, McpDomain.COMMS -> Group.SEARCH
    }

    private val BUILTIN: Map<Group, String> = mapOf(
        Group.SEARCH to "web_search، news_search (category=politics|world|culture|sports|business|science|tech)، web_fetch",
        Group.MEDIA to "media_do، image_generate، image_ai، image_edit، video_edit، video_fx، audio_edit، media_translate، media_summarize، media_shorts، media_batch، live_play، iptv_search",
        Group.DEV to "file_*، code_run، shell_exec، أدوات Git/GitHub"
    )

    private const val MAX_TOOLS = 8
    private const val MAX_SITES = 12

    fun describe(
        servers: List<McpServer>,
        sites: List<SiteRegistry.Site>,
        toolNames: (String) -> List<String>,
        only: Group? = null
    ): String = buildString {
        append("الفهرس الموحّد — استدعِ أداة الخادم بـ mcp_call، وللتفاصيل mcp_find(query,domain).\n")
        val on = servers.filter { it.enabled }
        Group.entries.filter { only == null || it == only }.forEach { group ->
            append("\n## ").append(group.label).append('\n')
            append("أدوات التطبيق: ").append(BUILTIN.getValue(group)).append('\n')
            on.forEach { server ->
                val domains = McpDomains.ofServer(server.id, server.name, server.url)
                    .filter { groupOf(it) == group }
                if (domains.isEmpty()) return@forEach
                append("• ").append(server.id).append(" (")
                append(domains.joinToString("، ") { it.id }).append("): ")
                val tools = toolNames(server.id)
                if (tools.isEmpty()) append("غير مؤكد — لم تُجلب أدواته بعد (mcp_ping)")
                else {
                    append(tools.take(MAX_TOOLS).joinToString("، "))
                    if (tools.size > MAX_TOOLS) append(" …+").append(tools.size - MAX_TOOLS)
                }
                append('\n')
            }
            if (group == Group.SEARCH) {
                append("محركات: ").append(SourceCatalog.ENGINES.filter { it.parsed }.joinToString("، ") { it.id }).append('\n')
            }
            val mine = SiteRegistry.enabledSites(sites).filter { siteGroup(it.category) == group }
            if (mine.isNotEmpty()) {
                append("مواقعك: ").append(mine.take(MAX_SITES).joinToString("، ") { it.domain })
                if (mine.size > MAX_SITES) append(" …+").append(mine.size - MAX_SITES)
                append('\n')
            }
        }
    }

    internal fun siteGroup(category: String): Group {
        val c = SiteRegistry.normalizeCategory(category).lowercase()
        return when {
            listOf("movie", "music", "video", "media", "live", "stream", "tv", "أفلام", "موسيقى", "بث", "ميديا").any { it in c } -> Group.MEDIA
            listOf("dev", "program", "code", "tech", "برمج", "تطوير").any { it in c } -> Group.DEV
            else -> Group.SEARCH
        }
    }
}
