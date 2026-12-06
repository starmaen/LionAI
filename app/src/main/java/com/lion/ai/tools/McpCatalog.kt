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
            "aws", "AWS Knowledge — توثيق AWS الرسمي", remote = true,
            target = "https://knowledge-mcp.global.api.aws/mcp",
            needsToken = false,
            description = "توثيق AWS الرسمي ومراجع الـAPI وأفضل الممارسات (Well-Architected) وتوفّر الخدمات حسب المنطقة، مع قراءة الصفحات كاملة؛ خادم عام من AWS بلا مصادقة (قراءة فقط) وبحدود معدل."
        ),
        McpCatalogEntry(
            "javadocs", "Javadocs — توثيق مكتبات Java وKotlin", remote = true,
            target = "https://www.javadocs.dev/mcp",
            needsToken = false,
            description = "توثيق Javadoc لأي مكتبة في Maven Central (Java وKotlin وScala): آخر إصدار للقطعة، وقائمة الحزم والأصناف، وقراءة صفحات الرموز؛ مفيد لاعتماديات Android وGradle قبل تعديلها."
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
        ),
        McpCatalogEntry(
            "tavily", "Tavily — بحث وتحليل الويب", remote = true,
            target = "https://mcp.tavily.com/mcp/",
            needsToken = true,
            description = "بحث ويب حديث مع استخراج نظيف للنتائج؛ يتطلب مفتاح Tavily API."
        ),
        McpCatalogEntry(
            "semgrep", "Semgrep — تدقيق أمني للكود", remote = true,
            target = "https://mcp.semgrep.dev/mcp",
            needsToken = true,
            description = "فحص SAST للثغرات وأسرار الكود؛ يتطلب مفتاح Semgrep API أو تسجيل دخول."
        ),
        McpCatalogEntry(
            "e2b", "E2B — بيئة تنفيذ معزولة", remote = true,
            target = "https://mcp.e2b.dev/mcp",
            needsToken = true,
            description = "تشغيل واختبار الكود داخل بيئة Linux سحابية معزولة؛ يتطلب مفتاح E2B API."
        ),
        McpCatalogEntry(
            "jina", "Jina — قراءة الصفحات والبحث", remote = true,
            target = "https://mcp.jina.ai/v1",
            needsToken = false,
            description = "قراءة أي رابط كنص نظيف، بحث الويب، وبحث الصور؛ بديل بعيد عن fetch المحلي بلا استهلاك ذاكرة الهاتف. المفتاح اختياري (يرفع الحدود)."
        ),
        McpCatalogEntry(
            "socket", "Socket — فحص أمان الاعتماديات", remote = true,
            target = "https://mcp.socket.dev/",
            needsToken = false,
            description = "تقييم أمان وجودة حزم npm/PyPI/Maven قبل إضافتها كاعتماديات."
        ),
        McpCatalogEntry(
            "keenable", "Keenable — بحث ويب مع فلاتر", remote = true,
            target = "https://api.keenable.ai/mcp",
            needsToken = false,
            description = "بحث ويب مع فلاتر (موقع، تاريخ) وجلب محتوى الصفحات وتحويلها إلى Markdown."
        ),
        McpCatalogEntry(
            "parallel", "Parallel Search — بحث ويب سريع", remote = true,
            target = "https://search.parallel.ai/mcp",
            needsToken = false,
            description = "بحث ويب سريع وجلب صفحات للقراءة والاقتباس."
        ),
        McpCatalogEntry(
            "emem", "emem — ذاكرة مشتركة موقّعة", remote = true,
            target = "https://emem.dev/mcp",
            needsToken = false,
            description = "ذاكرة مشتركة قابلة للتحقق بين الوكلاء (OAuth اختياري ولا يلزم). تحذير: الذاكرة مشتركة وعامة، فلا تُكتب فيها أسرار أو بيانات خاصة. النسخة الكاملة (120 أداة) عبر /mcp/full."
        ),
        McpCatalogEntry(
            "datagouv", "data.gouv.fr — بيانات فرنسية مفتوحة", remote = true,
            target = "https://mcp.data.gouv.fr/mcp",
            needsToken = false,
            description = "البحث في مجموعات البيانات الفرنسية المفتوحة وتحليلها (قراءة فقط)."
        ),
        McpCatalogEntry(
            "svelte", "Svelte Docs — توثيق Svelte وSvelteKit الرسمي", remote = true,
            target = "https://mcp.svelte.dev/mcp",
            needsToken = false,
            description = "خادم Svelte الرسمي: توثيق Svelte وSvelteKit، التحقق من صحة الكود، والترقية بين الإصدارات (تحقّق منه بتشغيل فعلي)."
        ),
        McpCatalogEntry(
            "tanstack", "TanStack Docs — توثيق TanStack", remote = true,
            target = "https://mcp.tanstack.com/mcp",
            needsToken = false,
            description = "توثيق TanStack الرسمي: React Query وRouter وTable وForm بأمثلة محدّثة من المصدر."
        ),
        McpCatalogEntry(
            "stripe", "Stripe — أدوات حساب Stripe", remote = true,
            target = "https://mcp.stripe.com",
            needsToken = true,
            description = "أدوات Stripe الرسمية: المنتجات والأسعار والفواتير والعملاء وتقارير الدفع. يتطلب مفتاح Stripe السري (sk_...) كتوكن."
        ),
        McpCatalogEntry(
            "mapbox", "Mapbox — الخرائط والمواقع", remote = true,
            target = "https://mcp.mapbox.com/mcp",
            needsToken = true,
            description = "أدوات Mapbox الرسمية: الترميز الجغرافي، البحث عن المواقع، الملاحة، ومصفوفة المسافات. يتطلب توكن Mapbox كتوكن."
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
            "sequential-thinking", "Sequential Thinking — تخطيط خطوة بخطوة", remote = false,
            target = "npx -y @modelcontextprotocol/server-sequential-thinking",
            needsToken = false,
            description = "أداة تفكير منظم متسلسل للمهام المعقدة: يفكّك المشكلة ويسمح بمراجعة الفرضيات."
        ),
        McpCatalogEntry(
            "fetch", "Fetch — جلب صفحات الويب", remote = false,
            target = "uvx mcp-server-fetch",
            needsToken = false,
            description = "جلب أي رابط وتحويل محتواه إلى Markdown نظيف (خادم مرجعي رسمي من MCP يعمل بـ uvx/Python)."
        ),
        McpCatalogEntry(
            "git", "Git — قراءة المستودعات", remote = false,
            target = "uvx mcp-server-git --repository \$HOME/LionAI",
            needsToken = false,
            description = "قراءة مستودع Git والبحث في تاريخه وعرض الفروق والملفات (خادم مرجعي رسمي من MCP يعمل بـ uvx/Python)."
        ),
        McpCatalogEntry(
            "time", "Time — الوقت والمناطق الزمنية", remote = false,
            target = "uvx mcp-server-time",
            needsToken = false,
            description = "الوقت الحالي وتحويل التواريخ بين المناطق الزمنية (خادم مرجعي رسمي من MCP يعمل بـ uvx/Python)."
        ),
        McpCatalogEntry(
            "brave", "Brave Search — بحث الويب", remote = false,
            target = "BRAVE_API_KEY=<ضع-مفتاحك-هنا> npx -y @brave/brave-search-mcp-server --transport stdio",
            needsToken = false,
            description = "بحث Brave الرسمي: ويب وأخبار وصور. لا يوفّر رابطاً بعيداً عاماً، فيعمل محلياً عبر npx ويحتاج مفتاح BRAVE_API_KEY مجانياً من brave.com/search/api — استبدل <ضع-مفتاحك-هنا> بمفتاحك قبل التشغيل."
        ),
        McpCatalogEntry(
            "duckduckgo", "DuckDuckGo — بحث ويب بلا مفتاح", remote = false,
            target = "uvx duckduckgo-mcp-server",
            needsToken = false,
            description = "بحث DuckDuckGo وجلب محتوى الصفحات بلا مفتاح API (خادم مجتمعي، غير رسمي من MCP)؛ يعمل بـ uvx/Python وهو البديل المجاني الأقرب لمحرك بحث عام."
        )
    )

    /** الخوادم البعيدة للعرض في واجهة الإعدادات (إضافة/حذف/فحص/توكن). */
    val REMOTE_ENTRIES: List<McpCatalogEntry> get() = REMOTE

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
        append("ملاحظة: الأوامر المحلية (npx) تُدار من قسم «خوادم MCP المحلية» في إعدادات المطوّر، أما البعيدة فتُضاف مباشرة.\n\n")
        append(SearchHubs.describe())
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
