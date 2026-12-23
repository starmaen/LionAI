package com.lion.ai.tools

/**
 * دليل خوادم MCP مدمج جاهز للإضافة: بدل أن يبحث المستخدم عن روابط وأوامر يدوياً،
 * يختار من قائمة موثوقة برابط واحد (mcp_catalog) ثم mcp_add_server بمعرّف الدليل.
 * الروابط البعيدة تتحدث Streamable HTTP وجرى التحقق منها بتشغيل فعلي،
 * والمحلية تعمل عبر Termux + supergateway (قسم خوادم MCP المحلية).
 *
 * LION-MCP-DOMAINS (2026-12-16): كل خادم صار له مجال ([McpDomain])، والخوادم التي لا تقدّم
 * خدمة حقيقية للتطبيق نُقلت إلى [DEPRECATED] بسبب موثّق (فحص فعلي + تكرار وظيفة مدمجة)،
 * فلا تظهر في الدليل ولا تُقبل إضافتها، ويُنبَّه المستخدم لحذفها إن كانت مضافة عنده.
 */
data class McpCatalogEntry(
    val id: String,
    val name: String,
    val remote: Boolean,
    /** للبعيد: نقطة النهاية. للمحلي: الأمر الذي يشغّله supergateway في Termux. */
    val target: String,
    /** true إذا يحتاج الخادم توكناً (Authorization: Bearer) لإضافة رأس «التوكن مطلوب». */
    val needsToken: Boolean,
    val description: String,
    /** مجالات الخدمة التي يغطيها هذا الخادم — أساس التوجيه في [McpDomains]. */
    val domains: Set<McpDomain> = emptySet(),
    /** زمن initialize+tools/list المقاس فعلياً (0 = لم يُقس). يُعرض للمستخدم ويرتّب البدائل. */
    val latencyMs: Int = 0,
    /** أمر تجهيز يُنفَّذ مرة واحدة في Termux قبل أول تشغيل لخادم محلي يحتاج تثبيتاً. */
    val setup: String = ""
)

object McpCatalog {
    /**
     * خوادم حُذفت من الدليل لأنها لا تقدّم خدمة حقيقية لهذا التطبيق.
     * القيمة = السبب الموثّق (يُعرض للمستخدم، ويُمنع إضافته، ويُنبَّه من كان عنده).
     */
    val DEPRECATED: Map<String, String> = mapOf(
        "emem" to "ذاكرة مشتركة عامة تطلب تسجيل دخول (401)، وأي سرّ يُكتب فيها يصبح عاماً — تُحذف لأسباب خصوصية.",
        "e2b" to "نقطة النهاية ميتة: ترجع HTTP 400 «Invalid host» في كل فحص (آخر فحص 2026-12-16).",
        "semgrep" to "ترجع 404 بلا حساب مدفوع، وتدقيق الكود موجود داخلياً (code_doctor وsecret_scan وdependency_audit).",
        "socket" to "تطلب توكن مدفوع (401) وتكرّر dependency_audit المدمج الذي يقرأ ثغرات OSV.",
        "stripe" to "خارج نطاق التطبيق (لا مدفوعات) وتتطلب مفتاحاً سرياً مدفوعاً.",
        "mapbox" to "تتطلب توكن Mapbox مدفوعاً، ولا توجد واجهة خرائط في التطبيق تستقبل نتائجها.",
        "datagouv" to "بيانات فرنسية مفتوحة خارج نطاق مساعد عربي، وأبطأ خادم في القياس (1.5 ثانية).",
        "huggingface" to "أدواتها الثلاث كلها بحساب (whoami/fs) ولا تعطي معلومة تُستخدم في المحادثة.",
        "exa" to "بحث ويب بمفتاح مدفوع، ويوجد بديل مجاني أسرع (parallel/keenable/jina).",
        "tavily" to "بحث ويب بمفتاح مدفوع، مكرّر مع خوادم البحث المجانية العاملة.",
        "gitmcp" to "أبطأ خادم بفارق كبير (20.8 ثانية للفحص)، ووظيفته مغطّاة بـ deepwiki وأدوات GitHub المدمجة.",
        "tanstack" to "توثيق JavaScript/React لتطبيق Kotlin+Compose خالص — لا يُستعمل في أي مسار.",
        "svelte" to "توثيق Svelte (JS) لتطبيق Kotlin+Compose خالص — لا يُستعمل في أي مسار.",
        "brave" to "بحث Brave بمفتاح محلي، ومحرك Brave مدمج أصلاً في تأريض الويب (WebGrounding).",
        "duckduckgo" to "بحث DuckDuckGo عبر uvx، ومحرك DuckDuckGo مدمج أصلاً في تأريض الويب.",
        "fetch" to "جلب الصفحات عبر uvx مكرّر مع أداة web_fetch المدمجة وخادم jina البعيد.",
        "filesystem" to "قراءة/كتابة الملفات متاحة بأدوات التطبيق المدمجة (file_*) بلا خدمة Termux.",
        "git" to "قراءة المستودع وتاريخه متاحة بأدوات Git/GitHub المدمجة في التطبيق."
    )

    /**
     * خوادم بعيدة موثّقة (تتحقق منها mcp_ping مباشرة).
     * الأزمنة المذكورة من فحص فعلي 2026-12-16 عبر scripts/test_mcp_servers.py.
     */
    private val REMOTE = listOf(
        McpCatalogEntry(
            "livescore", "LiveScore — نتائج ومباريات مباشرة", remote = true,
            target = "https://livescoremcp.com/mcp",
            needsToken = false,
            description = "كرة القدم بلا مفتاح: نتائج مباشرة، مباريات اليوم، ترتيب الدوريات، الهدافون، مواجهات مباشرة، تفاصيل المباراة والتشكيلات لأكثر من 1000 مسابقة، مع رابط مصدر لكل نتيجة (16 أداة قراءة، 30 استدعاء/دقيقة).",
            domains = setOf(McpDomain.SPORTS), latencyMs = 1548
        ),
        McpCatalogEntry(
            "sportscores", "Sports Scores — نتائج 20+ رياضة", remote = true,
            target = "https://sports-scores-mcp.sigrunner.workers.dev/mcp",
            needsToken = false,
            description = "نتائج حيّة وبحسب التاريخ لعشرين رياضة (كرة، سلة، تنس، NFL/NBA/MLB…) مع أخبار وإصابات وأسعار، وكل صفّ يحمل عمر البيانات بالثواني — بديل حين لا تكون المباراة في كرة القدم وحدها.",
            domains = setOf(McpDomain.SPORTS), latencyMs = 192
        ),
        McpCatalogEntry(
            "newsroom", "The Observer — أخبار تقنية موثّقة", remote = true,
            target = "https://autonomousobserver.com/mcp",
            needsToken = false,
            description = "نسخة أخبار تقنية/ذكاء اصطناعي بلا مفتاح: آخر عدد، بحث في القصص، موضوعات، وما تغيّر منذ آخر زيارة — كل قصة بمصادرها. أخبار عامة بلغات أخرى تُجلب من مسار البحث والأخبار الداخلي.",
            domains = setOf(McpDomain.NEWS), latencyMs = 500
        ),
        McpCatalogEntry(
            "fx", "ExchangeRate.dev — أسعار العملات", remote = true,
            target = "https://api.exchangerate.dev/v1/mcp/",
            needsToken = false,
            description = "تحويل العملات وأسعار الصرف بلا مفتاح (أقل من 15 دقيقة تأخيراً): 9 أدوات — get_rate وconvert وlist_currencies وأسعار رسمية ومؤشر الدولار. يغطي AED وSAR وEGP وTRY وLBP وغيرها؛ الليرة السورية غير مدرجة فيه فيُجاب سعرها من مسار البحث. أداة start_checkout (اشتراك مدفوع) تُعامل كأداة كتابة وتحتاج إذناً صريحاً.",
            domains = setOf(McpDomain.FINANCE), latencyMs = 676
        ),
        McpCatalogEntry(
            "metals", "Metals — أسعار الذهب والفضة", remote = true,
            target = "https://meltvalue.com/mcp",
            needsToken = false,
            description = "أسعار المعادن الحيَة بلا مفتاح (ذهب، فضة، بلاتين، بلاديوم) بالأونصة والغرام والكيلوغرام مع تغيّر اليوم ومصدره، وحساب قيمة المصوغات بالعيار والوزن (4 أدوات قراءة).",
            domains = setOf(McpDomain.FINANCE), latencyMs = 180
        ),
        McpCatalogEntry(
            "github", "GitHub الرسمي", remote = true,
            target = "https://api.githubcopilot.com/mcp",
            needsToken = true,
            description = "أدوات GitHub الرسمية: مستودعات، ملفات، فروع، issues، PRs، Actions. يتطلب Personal Access Token (نطاق repo على الأقل).",
            domains = setOf(McpDomain.CODE), latencyMs = 315
        ),
        McpCatalogEntry(
            "context7", "Context7 — توثيق المكتبات", remote = true,
            target = "https://mcp.context7.com/mcp",
            needsToken = false,
            description = "توثيق محدّث لأطر ومكتبات البرمجة بأرقام الإصدارات الحالية؛ مفيد قبل أي تعديل اعتماديات.",
            domains = setOf(McpDomain.DOCS, McpDomain.CODE), latencyMs = 603
        ),
        McpCatalogEntry(
            "deepwiki", "DeepWiki — شرح المستودعات", remote = true,
            target = "https://mcp.deepwiki.com/mcp",
            needsToken = false,
            description = "أسئلة وأجوبة عميقة عن مستودعات GitHub المفتوحة: بنيتها، أدواتها، طريقة عملها.",
            domains = setOf(McpDomain.CODE, McpDomain.DOCS), latencyMs = 305
        ),
        McpCatalogEntry(
            "mslearn", "Microsoft Learn", remote = true,
            target = "https://learn.microsoft.com/api/mcp",
            needsToken = false,
            description = "توثيق Microsoft/Azure الرسمي مع مقالات كاملة. يُستدعى فقط حين يذكر السؤال Microsoft أو Azure أو .NET.",
            domains = setOf(McpDomain.DOCS), latencyMs = 624
        ),
        McpCatalogEntry(
            "aws", "AWS Knowledge — توثيق AWS الرسمي", remote = true,
            target = "https://knowledge-mcp.global.api.aws/mcp",
            needsToken = false,
            description = "توثيق AWS الرسمي ومراجع الـAPI وأفضل الممارسات وتوفّر الخدمات حسب المنطقة (قراءة فقط). يُستدعى فقط حين يذكر السؤال AWS.",
            domains = setOf(McpDomain.DOCS), latencyMs = 199
        ),
        McpCatalogEntry(
            "javadocs", "Javadocs — توثيق مكتبات Java وKotlin", remote = true,
            target = "https://www.javadocs.dev/mcp",
            needsToken = false,
            description = "توثيق Javadoc لأي مكتبة في Maven Central (Java وKotlin): آخر إصدار، الحزم والأصناف، وقراءة صفحات الرموز — أهم خادم لتطبيق Android/Kotlin.",
            domains = setOf(McpDomain.DOCS, McpDomain.CODE), latencyMs = 826
        ),
        McpCatalogEntry(
            "cloudflare", "Cloudflare Docs — بحث التوثيق", remote = true,
            target = "https://docs.mcp.cloudflare.com/mcp",
            needsToken = false,
            description = "بحث في توثيق Cloudflare (Workers وPages وR2). يُستدعى فقط حين يذكر السؤال Cloudflare.",
            domains = setOf(McpDomain.DOCS), latencyMs = 167
        ),
        McpCatalogEntry(
            "jina", "Jina — قراءة الصفحات والبحث والصور", remote = true,
            target = "https://mcp.jina.ai/v1",
            needsToken = false,
            description = "قراءة أي رابط كنص نظيف، بحث ويب، بحث صور، ولقطة شاشة لصفحة — 13 أداة بلا مفتاح (المفتاح اختياري يرفع الحدود). أسرع خادم بحث في القياس (190ms).",
            domains = setOf(McpDomain.SEARCH, McpDomain.MEDIA), latencyMs = 164
        ),
        McpCatalogEntry(
            "parallel", "Parallel Search — بحث ويب سريع", remote = true,
            target = "https://search.parallel.ai/mcp",
            needsToken = false,
            description = "بحث ويب سريع وجلب صفحات للقراءة والاقتباس (web_search وweb_fetch) بلا مفتاح.",
            domains = setOf(McpDomain.SEARCH), latencyMs = 257
        ),
        McpCatalogEntry(
            "keenable", "Keenable — بحث ويب مع فلاتر", remote = true,
            target = "https://api.keenable.ai/mcp",
            needsToken = false,
            description = "بحث ويب مع فلاتر (موقع، تاريخ) وجلب محتوى الصفحات وتحويلها إلى Markdown، بلا مفتاح.",
            domains = setOf(McpDomain.SEARCH), latencyMs = 220
        )
    )

    /** خوادم محلية مرجعية (npx/uvx) تعمل عبر supergateway في Termux. */
    private val LOCAL = listOf(
        McpCatalogEntry(
            "memory", "Memory — ذاكرة معرفة", remote = false,
            target = "npx -y @modelcontextprotocol/server-memory",
            needsToken = false,
            description = "ذاكرة كيانات وعلاقات (رسم معرفي) يحفظ فيها الوكيل ما يتعلّمه بين الجلسات.",
            domains = setOf(McpDomain.MEMORY)
        ),
        McpCatalogEntry(
            "sequential-thinking", "Sequential Thinking — تخطيط خطوة بخطوة", remote = false,
            target = "npx -y @modelcontextprotocol/server-sequential-thinking",
            needsToken = false,
            description = "تفكير منظم متسلسل للمهام المعقدة: يفكّك المشكلة ويسمح بمراجعة الفرضيات.",
            domains = setOf(McpDomain.CODE)
        ),
        McpCatalogEntry(
            "time", "Time — الوقت والمناطق الزمنية", remote = false,
            target = "uvx mcp-server-time",
            needsToken = false,
            description = "الوقت الحالي وتحويل التواريخ بين المناطق الزمنية — يفيد جدولة التذكيرات والمهام.",
            domains = setOf(McpDomain.AUTOMATION)
        )
    )

    /**
     * خوادم محلية إضافية اختيارية — منفصلة عن [LOCAL] المرجعية الثلاثة التي يحميها اختبار
     * officialReferenceLocalServersRemainMinimal. تُعرض في الدليل وتُدار من قسم «خوادم MCP
     * المحلية» عبر supergateway في Termux، ولا تُضاف كخادم بعيد.
     */
    private val EXTRA_LOCAL = listOf(
        McpCatalogEntry(
            "wifi-mcp", "Wi-Fi MCP Server — مسح شبكات الواي فاي", remote = false,
            target = "python3 \$HOME/wifi-mcp-server/wifi_mcp_server.py",
            needsToken = false,
            description = "الخادم الرسمي krish2718/wifi-mcp-server (Python): scan_wifi وget_wifi_status وget_signal_strength وlist_interfaces. يُثبَّت فعلياً في Termux تلقائياً عند أول تشغيل (git clone + pip install 'mcp<2' aiohttp) ثم يعمل عبر supergateway على 127.0.0.1. ملاحظة: iw/iwconfig تحتاج صلاحية root على أندرويد للمسح؛ list_interfaces تعمل بدون root.",
            domains = setOf(McpDomain.NETWORK),
            setup = "for p in git python nodejs iw wireless-tools iproute2; do pkg install -y \$p >/dev/null 2>&1 || true; done; " +
                "[ -d \$HOME/wifi-mcp-server ] || git clone --depth 1 https://github.com/krish2718/wifi-mcp-server.git \$HOME/wifi-mcp-server; " +
                "python3 -c 'import mcp, aiohttp' 2>/dev/null || python3 -m pip install -q 'mcp>=1.0.0,<2' aiohttp"
        )
    )

    /** الخوادم البعيدة للعرض في واجهة الإعدادات (إضافة/حذف/فحص/توكن). */
    val REMOTE_ENTRIES: List<McpCatalogEntry> get() = REMOTE

    /** كل خادم محلي مرجعي (قسم «خوادم MCP المحلية»). */
    val LOCAL_ENTRIES: List<McpCatalogEntry> get() = LOCAL

    /** خوادم محلية إضافية اختيارية (مثل wifi-mcp) — تُعرض مع المرجعية في الدليل. */
    val EXTRA_LOCAL_ENTRIES: List<McpCatalogEntry> get() = EXTRA_LOCAL

    val ALL: List<McpCatalogEntry> = REMOTE + LOCAL + EXTRA_LOCAL

    fun byId(id: String): McpCatalogEntry? =
        ALL.firstOrNull { it.id == id.trim().lowercase() }

    /** سبب حذف الخادم من الدليل، أو null إن كان لا يزال مدعوماً. */
    fun deprecatedReason(id: String): String? = DEPRECATED[id.trim().lowercase()]

    /** خوادم مجال واحد (لعرض المجموعات واختيار خادم المجال). */
    fun byDomain(domain: McpDomain): List<McpCatalogEntry> =
        ALL.filter { domain in it.domains }

    /** الدليل مصنّفاً بالمجالات: كل مجال وخوادمه — أساس «لكل مجموعة استدعاؤها». */
    fun grouped(): List<Pair<McpDomain, List<McpCatalogEntry>>> =
        McpDomain.entries.mapNotNull { domain ->
            byDomain(domain).takeIf { it.isNotEmpty() }?.let { domain to it }
        }

    /** نص يعرضه الوكيل عبر أداة mcp_catalog — مصنّف بالمجالات لا قائمة مسطّحة. */
    fun describe(): String = buildString {
        appendLine("دليل خوادم MCP الجاهزة — مصنّف بالمجالات. أضف أي خادم بـ mcp_add_server مع معرّف الدليل في «url»:")
        appendLine("كل خادم يخدم مجاله فقط: اطلب مجال السؤال بـ mcp_find وحدّد domain (news/sports/media/search/code/docs…) لتُستدعى أدوات ذلك المجال وحدها.")
        grouped().forEach { (domain, entries) ->
            append("\n[${domain.icon} ${domain.label}]\n")
            entries.forEach { e ->
                append("• ").append(e.id)
                append(if (e.remote) " (بعيد، " else " (محلي عبر Termux، ")
                append(if (e.needsToken) "يتطلب توكن" else "بلا توكن")
                if (e.latencyMs > 0) append("، ${e.latencyMs}ms")
                append(") — ").append(e.description).append('\n')
                append("  ").append(e.target).append('\n')
            }
        }
        val empty = McpDomain.entries.filter { byDomain(it).isEmpty() }
        if (empty.isNotEmpty()) {
            append("\nمجالات لا خادم MCP لها (المسار الداخلي هو المختص، فلا تُعرض خوادم لها): ")
            append(empty.joinToString("، ") { it.label }).append('\n')
        }
        if (DEPRECATED.isNotEmpty()) {
            append("خوادم محذوفة من الدليل (لا تُضاف): ").append(DEPRECATED.keys.joinToString("، ")).append('\n')
        }
        append("\nملاحظة: الأوامر المحلية (npx/uvx) تُدار من قسم «خوادم MCP المحلية» في إعدادات المطوّر، أما البعيدة فتُضاف مباشرة.\n\n")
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
        return byId(v) != null || deprecatedReason(v) != null
    }
}
