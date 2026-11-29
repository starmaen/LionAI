package com.lion.ai.tools

/**
 * دليل خوادم MCP مدمج جاهز للإضافة: بدل أن يبحث المستخدم عن روابط وأوامر يدوياً،
 * يختار من قائمة موثوقة برابط واحد (mcp_catalog) ثم mcp_add_server بمعرّف الدليل.
 * الروابط البعيدة تتحدث Streamable HTTP وجرى التحقق منها بتشغيل فعلي،
 * والمحلية تعمل عبر Termux + supergateway (قسم خوادم MCP المحلية).
 */
data class McpCatalogEntry(
    val id: String,
    val name: String,
    val remote: Boolean,
    /** للبعيد: نقطة النهاية. للمحلي: الأمر الذي يشغّله supergateway في Termux. */
    val target: String,
    /** true إذا يحتاج الخادم توكناً (Authorization: Bearer) لإضافة رأس «التوكن مطلوب». */
    val needsToken: Boolean,
    val description: String
)

object McpCatalog {
    /** خوادم بعيدة موثّقة (تتحقق منها mcp_ping مباشرة). */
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
            description = "توثيق محدّث لأطر ومكتبات البرمجة بأرقام الإصدارات الحالية؛ مفيد قبل أي تعديل اعتماديات."
        ),
        McpCatalogEntry(
            "deepwiki", "DeepWiki — شرح المستودعات", remote = true,
            target = "https://mcp.deepwiki.com/mcp",
            needsToken = false,
            description = "أسئلة وأجوبة عميقة عن مستودعات GitHub المفتوحة: بنيتها، أدواتها، طريقة عملها."
        ),
        McpCatalogEntry(
            "mslearn", "Microsoft Learn", remote = true,
            target = "https://learn.microsoft.com/api/mcp",
            needsToken = false,
            description = "توثيق Microsoft/Azure الرسمي مع مقالات كاملة."
        ),
        McpCatalogEntry(
            "gitmcp", "GitMCP — توثيق أي مستودع", remote = true,
            target = "https://gitmcp.io/docs",
            needsToken = false,
            description = "توثيق محدّث لأي مستودع GitHub عام مباشرة من مصدره؛ يكمّل deepwiki بمهام التطوير (تحقّق منه بتشغيل فعلي)."
        ),
        McpCatalogEntry(
            "huggingface", "Hugging Face — النماذج والبيانات", remote = true,
            target = "https://huggingface.co/mcp",
            needsToken = false,
            description = "بحث النماذج ومجموعات البيانات والمساحات على Hugging Face؛ مفيد لمهام الذكاء الاصطناعي (قد يطلب دخولاً لبعض العمليات المتقدمة)."
        ),
        McpCatalogEntry(
            "cloudflare", "Cloudflare Docs — بحث التوثيق", remote = true,
            target = "https://docs.mcp.cloudflare.com/mcp",
            needsToken = false,
            description = "بحث ذكي في توثيق Cloudflare كامل (Workers وPages وR2 وغيرها) مع اقتباسات مباشرة."
        ),
        McpCatalogEntry(
            "exa", "Exa — بحث ويب دلالي", remote = true,
            target = "https://mcp.exa.ai/mcp",
            needsToken = true,
            description = "بحث دلالي قوي في الويب بنتائج نظيفة أفضل من بحث الكلمات المفتاحية؛ يتطلب مفتاح Exa API كتوكن."
        )
    )

    /** خوادم محلية مرجعية (npx) تعمل عبر supergateway في Termux. */
    private val LOCAL = listOf(
        McpCatalogEntry(
            "filesystem", "Filesystem — ملفات مساحة العمل", remote = false,
            target = "npx -y @modelcontextprotocol/server-filesystem \$HOME/LionAI",
            needsToken = false,
            description = "قراءة وكتابة ملفات مجلد ~/LionAI في Termux. هو الخادم الافتراضي المبدئي."
        ),
        McpCatalogEntry(
            "memory", "Memory — ذاكرة معرفة", remote = false,
            target = "npx -y @modelcontextprotocol/server-memory",
            needsToken = false,
            description = "ذاكرة كيانات وعلاقات (رسم معرفي) يحفظ فيها الوكيل ما يتعلّمه بين الجلسات."
        ),
        McpCatalogEntry(
            "fetch", "Fetch — جلب صفحات الويب (الرسمي)", remote = false,
            target = "uvx mcp-server-fetch",
            needsToken = false,
            description = "الخادم الرسمي mcp-server-fetch: يجلب أي رابط ويحوّله إلى Markdown مع max_length وstart_index لقراءة الصفحات الطويلة على دفعات. يحتاج uv في Termux (pkg install uv)؛ إن لم يتوفر فاستخدم fetch-node."
        ),
        McpCatalogEntry(
            "git", "Git — إدارة المستودعات المحلية", remote = false,
            target = "npx -y @cyanheads/git-mcp-server",
            needsToken = false,
            description = "عمليات Git كاملة على مستودعات Termux: status وdiff وlog وbranch وcommit وmerge وstash وtag وgit_set_working_dir، بلا حاجة لكتابة أوامر shell. يتطلب git في Termux (pkg install git). جُرّب بمصافحة MCP فعلية."
        ),
        McpCatalogEntry(
            "fetch-node", "Fetch (Node) — جلب الويب بلا Python", remote = false,
            target = "npx -y mcp-fetch-server",
            needsToken = false,
            description = "بديل يعمل بـ npx فقط (نفس مسار supergateway): أدوات fetch_html وfetch_markdown وfetch_txt وfetch_json مع ترويسات مخصصة. تحقّق منه بمصافحة MCP فعلية."
        ),
        McpCatalogEntry(
            "sequential-thinking", "Sequential Thinking — تخطيط خطوة بخطوة", remote = false,
            target = "npx -y @modelcontextprotocol/server-sequential-thinking",
            needsToken = false,
            description = "أداة تفكير منظم متسلسل للمهام المعقدة: يفكّك المشكلة ويسمح بمراجعة الفرضيات."
        )
    )

    val ALL: List<McpCatalogEntry> = REMOTE + LOCAL

    fun byId(id: String): McpCatalogEntry? =
        ALL.firstOrNull { it.id == id.trim().lowercase() }

    /** نص يعرضه الوكيل عبر أداة mcp_catalog. */
    fun describe(): String = buildString {
        appendLine("دليل خوادم MCP الجاهزة — أضف أي منها بـ mcp_add_server مع وضع معرّف الدليل في «url»:")
        REMOTE.forEach { e ->
            append("• ").append(e.id).append(" (بعيد، ").append(if (e.needsToken) "يتطلب توكن" else "بلا توكن")
            append(") — ").append(e.description).append('\n')
            append("  ").append(e.target).append('\n')
        }
        LOCAL.forEach { e ->
            append("• ").append(e.id).append(" (محلي عبر Termux) — ").append(e.description).append('\n')
            append("  الأمر: ").append(e.target).append('\n')
        }
        append("ملاحظة: الأوامر المحلية (npx) تُدار من قسم «خوادم MCP المحلية» في إعدادات المطوّر، أما البعيدة فتُضاف مباشرة.")
    }

    /**
     * يحوّل مدخل إضافة خادم إلى McpServer: إن كان «url» معرّفاً من الدليل يستخدم هدفه،
     * وإلا يعيده كما هو. يُستخدم في mcp_add_server ليعمل «{"url":"github","token":"…"}».
     */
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

    /** هل المدخل يبدو معرّف دليل (ليس رابطاً ولا أمراً)؟ */
    fun isCatalogRef(value: String): Boolean {
        val v = value.trim().lowercase()
        if (v.startsWith("http://") || v.startsWith("https://")) return false
        if (v.contains(' ') || v.contains('/')) return false
        return byId(v) != null
    }
}
