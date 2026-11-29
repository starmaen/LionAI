package com.lion.ai.tools

/**
 * دليل خوادم MCP مدمج. مُقلّص عمداً: الخوادم المحلية كانت تشغّل عملية Node لكل منها،
 * وأدواتها مكررة مع أدوات التطبيق الداخلية.
 */
data class McpCatalogEntry(
    val id: String,
    val name: String,
    val remote: Boolean,
    val target: String,
    val needsToken: Boolean,
    val description: String
)

object McpCatalog {
    private val REMOTE = listOf(
        McpCatalogEntry(
            "github", "GitHub الرسمي", remote = true,
            target = "https://api.githubcopilot.com/mcp",
            needsToken = true,
            description = "أدوات GitHub الرسمية: مستودعات، ملفات، فروع، issues، PRs، Actions. يتطلب Personal Access Token (نطاق repo على الأقل)."
        ),
        McpCatalogEntry(
            "context7", "Context7 — توثيق المكتبات", remote = true,
            target = "https://mcp.context7.com/mcp",
            needsToken = false,
            description = "توثيق محدّث لأطر ومكتبات البرمجة بأرقام الإصدارات الحالية؛ مفيد قبل ترقية الاعتماديات."
        )
    )

    val LOCAL: List<McpCatalogEntry> = emptyList()

    val ALL: List<McpCatalogEntry> = REMOTE + LOCAL

    fun byId(id: String): McpCatalogEntry? =
        ALL.firstOrNull { it.id == id.trim().lowercase() }

    fun describe(): String = buildString {
        appendLine("دليل خوادم MCP الجاهزة — أضف أي منها بـ mcp_add_server مع وضع معرّف الدليل في «url»:")
        REMOTE.forEach { e ->
            append("• ").append(e.id).append(" (بعيد، ").append(if (e.needsToken) "يتطلب توكن" else "بلا توكن")
            append(") — ").append(e.description).append('\n')
            append("  ").append(e.target).append('\n')
        }
        append("ملاحظة: أدوات الملفات وSQLite والجلب والذاكرة والتخطيط متوفرة داخل التطبيق دون خوادم خارجية.")
    }

    fun resolveServer(
        id: String,
        name: String,
        urlRef: String,
        token: String,
        enabled: Boolean
    ): McpServer? {
        val entry = byId(urlRef) ?: return null
        val serverId = if (id.isBlank()) entry.id else id
        val serverName = if (name.isBlank()) entry.name else name
        return if (entry.remote) {
            McpServer(id = serverId, name = serverName, url = entry.target, token = token, enabled = enabled)
        } else null
    }

    fun isCatalogRef(value: String): Boolean {
        val v = value.trim().lowercase()
        if (v.startsWith("http://") || v.startsWith("https://")) return false
        if (v.contains(' ') || v.contains('/')) return false
        return byId(v) != null
    }
}
