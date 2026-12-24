package com.lion.ai.tools

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * فهرس أدوات خوادم MCP: يحفظ ما أعلنه كل خادم فعلياً (tools/list) ليراه المزوّد داخل التعليمات
 * بأسماء الأدوات ووسائطها الإلزامية، بدل أن يخمّن أو يضطر لاستدعاء mcp_list_tools أولاً.
 * الجلب يتم في خيط خلفي ولا يحجب بناء التعليمات أبداً.
 */
object McpToolIndex {
    data class Entry(
        val name: String,
        val params: String,
        val description: String,
        val readOnly: Boolean,
        val required: List<String> = emptyList(),
        /** مخطط الإدخال الكامل من tools/list ليراه الوكيل عند العثور على الأداة. */
        val inputSchema: String = "{}"
    )

    data class ToolMatch(
        val serverId: String,
        val serverName: String,
        val entry: Entry,
        val score: Int
    )

    private class Snapshot(val at: Long, val tools: List<Entry>)
    private class Failure(val at: Long, val message: String)

    private const val TTL_MS = 10 * 60 * 1000L
    private const val RETRY_AFTER_FAIL_MS = 60 * 1000L
    /**
     * خادم بطيء (gitmcp مثلاً: initialize وحده ~11 ثانية بتجربة فعلية) لا يجوز أن يحتجز
     * المُهيّئ بينما بقية الخوادم بلا أدوات. الرحلات البطيئة تُنفَّذ بعد السريعة.
     */
    private const val SLOW_ROUND_TRIP_MS = 4_000L
    private const val MAX_TOOLS_PER_SERVER = 40
    private const val MAX_PARAMS = 30
    private const val MAX_BLOCK_CHARS = 3_500

    private val snapshots = ConcurrentHashMap<String, Snapshot>()
    private val failures = ConcurrentHashMap<String, Failure>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * أفعال القراءة الصريحة: الجزء الأول من الاسم يجب أن يكون فعلاً قراءةً معروفاً
     * حتى تُعامل الأداة غير المصرّحة كقراءة فقط.
     */
    private val READ_VERBS = setOf(
        "get", "list", "read", "search", "query", "fetch", "resolve",
        "find", "ask", "describe", "lookup", "view", "inspect"
    )

    /**
     * أي فعل كتابة مستقل في الاسم يلغي افتراض «قراءة فقط» — حتى لو بدأ الاسم بفعل قراءة.
     * التقسيم إلى رموز يمنع التطابقات الجزئية الكاذبة مثل كلمة dataset مع الفعل set.
     */
    private val WRITE_VERBS = setOf(
        "write", "create", "update", "delete", "del", "remove", "destroy", "set", "insert", "edit", "post", "put", "send",
        "run", "exec", "execute", "deploy", "kill", "modify", "move", "rename", "patch", "add", "upload", "submit", "push",
        "append", "apply", "invoke", "cancel", "mark", "toggle", "start", "stop", "purge", "revoke", "grant", "replace",
        "clear", "overwrite", "truncate", "drop", "paste", "cut", "erase", "reset", "sync", "commit", "merge",
        "save", "install", "publish", "download", "copy", "checkout", "enable", "disable", "transfer",
        "import", "export", "mount", "unmount", "connect", "disconnect", "subscribe", "unsubscribe", "follow", "comment", "message",
        "creates", "created", "updates", "updated", "deletes", "deleted", "writes", "written", "removes", "removed",
        "sends", "sent", "uploads", "uploaded", "adds", "added", "saves", "saved", "installs", "installed",
        "حذف", "انشاء", "تعديل", "كتابه", "ارسال", "رفع", "تشغيل", "تنفيذ", "اضافه", "حفظ", "تغيير", "دمج", "الغاء", "مسح", "استبدال", "تحديث"
    )

    private val DESCRIPTION_MUTATION_VERBS = WRITE_VERBS - setOf("run", "exec", "execute", "connect", "disconnect")

    private fun hasWriteVerb(name: String): Boolean {
        val separated = name.replace(Regex("([a-z0-9])([A-Z])"), "\$1 \$2")
        return searchNorm(separated).split(Regex("[^\\p{L}\\p{N}]+"))
            .any { it in WRITE_VERBS }
    }

    private fun describesMutation(description: String): Boolean =
        searchNorm(description).split(Regex("[^\\p{L}\\p{N}]+"))
            .any { it in DESCRIPTION_MUTATION_VERBS }

    /**
     * قرار «قراءة فقط» كدالة نقية قابلة للاختبار:
     * readOnlyHint إشارة فقط: destructive أو فعل كتابة صريح يلغيه؛
     * وعند غياب التصريح يجب أن يبدأ الاسم بفعل قراءة معروف وألا يحمل أي فعل كتابة.
     * المجهول أو المشكوك فيه = قراءة وكتابة (يخضع لبوابة الكتابة) — الأمان قبل التفاؤل.
     */
    internal fun readOnlyOf(
        name: String,
        declared: Boolean?,
        destructive: Boolean = false,
        description: String = ""
    ): Boolean {
        val clean = name.trim()
        // readOnlyHint إشارة من الخادم وليست تفويضاً أمنياً: شارة كتابة بالاسم أو الوصف
        // تتغلب عليها حتى لا تمر أداة متغيرة البيانات كبحث تلقائي أو تتخطى بوابة الكتابة.
        if (destructive || hasWriteVerb(clean) || describesMutation(description)) return false
        if (declared != null) return declared
        if (clean.isEmpty()) return false
        val firstSegment = clean.split('-', '_', '.').firstOrNull().orEmpty().lowercase()
        if (firstSegment !in READ_VERBS) return false
        return true
    }

    /** دور الخادم المعروف (قراءة/بحث/تحليل/إنشاء) ليختار المزود الخادم المناسب للمهمة من أول نظرة. */
    internal fun roleOf(serverId: String): String? =
        roleByDomain(serverId) ?: roleByKnownId(serverId)

    /** الدور من مجال الخادم في الدليل — يغطي كل خادم جديد بلا تعديل هذا الملف. */
    private fun roleByDomain(serverId: String): String? {
        val domains = McpCatalog.byId(serverId)?.domains?.takeIf { it.isNotEmpty() } ?: return null
        return "خادم " + domains.joinToString(" و") { it.label }
    }

    private fun roleByKnownId(serverId: String): String? = when (serverId.trim().lowercase()) {
        "livescore", "sportscores" -> "نتائج ومباريات وإحصاءات رياضية حيّة"
        "newsroom" -> "أخبار موثّقة بمصادرها"
        "jina" -> "قراءة الصفحات وبحث الويب والصور ولقطة الشاشة"
        "keenable", "parallel" -> "بحث الويب وجلب الصفحات"
        "fetch", "fetch-node" -> "قراءة صفحات الويب من الروابط"
        "filesystem" -> "قراءة الملفات وإنشاؤها (الكتابة بإذن)"
        "git" -> "قراءة المستودع وتاريخه وفروقه"
        "memory" -> "ذاكرة معرفية: تحليل وحفظ ما يُتعلَّم"
        "sequential-thinking" -> "تحليل: تفكيك المسائل المعقدة بخطوات"
        "sqlite" -> "تحليل بيانات بالاستعلام"
        "time" -> "الوقت والمناطق الزمنية"
        "context7", "deepwiki", "mslearn", "cloudflare", "aws", "javadocs", "svelte", "tanstack" -> "توثيق وبحث تقني"
        "exa", "tavily", "parallel", "keenable", "jina", "brave" -> "بحث الويب"
        else -> null
    }

    fun update(serverId: String, tools: JSONArray) {
        val list = ArrayList<Entry>(tools.length())
        for (i in 0 until tools.length()) {
            val item = tools.optJSONObject(i) ?: continue
            val name = item.optString("name").trim()
            if (name.isEmpty()) continue
            val ann = item.optJSONObject("annotations")
            val hint: Boolean? = if (ann != null && ann.has("readOnlyHint")) ann.optBoolean("readOnlyHint") else null
            val destructive = ann?.optBoolean("destructiveHint", false) == true
            val description = item.optString("description")
            val readOnly = readOnlyOf(name, hint, destructive, description)
            list.add(
                Entry(
                    name = name,
                    params = paramSummary(item),
                    description = oneLine(item.optString("description"), 110),
                    readOnly = readOnly,
                    required = requiredOf(item),
                    inputSchema = item.optJSONObject("inputSchema")?.toString() ?: "{}"
                )
            )
        }
        snapshots[serverId] = Snapshot(System.currentTimeMillis(), list)
        McpDomains.learn(serverId, list.map { it.name })
        failures.remove(serverId)
    }

    fun clear(serverId: String) {
        McpDomains.forget(serverId)
        snapshots.remove(serverId)
        failures.remove(serverId)
    }

    /**
     * يسجّل فشل ربط صريحاً (يُستدعى من McpLink) فيرى المزوّد «غير متاح الآن + السبب»
     * بدل الانتظار حتى نهاية TTL أو الادّعاء بأن الأدوات متاحة.
     */
    fun fail(serverId: String, message: String) {
        // فشل عابر لا يمحو المجال المتعلَّم من أدواته.
        snapshots.remove(serverId)
        failures[serverId.trim()] = Failure(System.currentTimeMillis(), message.take(200))
    }

    /**
     * يُسقط لقطات الخوادم التي لم تعد مفعّلة/موجودة.
     * كان الفهرس يحتفظ بأدوات خادم حُذف، فيحاول المزوّد استدعاءها ويفشل بلا سبب واضح.
     */
    fun pruneTo(aliveIds: Set<String>) {
        val keep = aliveIds.map { it.trim() }.toSet()
        snapshots.keys.filter { it !in keep }.forEach { clear(it) }
    }

    /** عدد الخوادم المربوطة فعلياً (لقطة أدوات حقيقية) — يُعرض في «مدير الأدوات». */
    fun linkedCount(): Int = snapshots.count { it.value.tools.isNotEmpty() }

    /** ملخّص ربط لكل خادم: عدد الأدوات وكمّ القراءة فقط، أو سبب الفشل. */
    fun summary(serverId: String): String? {
        val key = serverId.trim()
        snapshots[key]?.let { snap ->
            val ro = snap.tools.count { it.readOnly }
            return "${snap.tools.size} أداة ($ro قراءة فقط)"
        }
        failures[key]?.let { return "غير متاح: ${it.message}" }
        return null
    }

    /** هل الأداة معلنة/معروفة كقراءة فقط؟ مجهول = false (يخضع لبوابة الكتابة). */
    fun isReadOnly(serverId: String, tool: String): Boolean =
        snapshots[serverId.trim()]?.tools?.firstOrNull { it.name == tool.trim() }?.readOnly == true

    fun toolCount(serverId: String): Int = snapshots[serverId]?.tools?.size ?: 0

    /** المفاتيح الإلزامية على المستوى الأعلى من inputSchema (فارغة إن لم تُعلن). */
    internal fun requiredOf(tool: JSONObject): List<String> {
        val arr = tool.optJSONObject("inputSchema")?.optJSONArray("required") ?: return emptyList()
        return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }

    /**
     * الوسائط الإلزامية الناقصة حسب ما أعلنه الخادم فعلاً. قائمة فارغة = لا نقص أو لا معرفة بالأداة
     * (لا نمنع أداة مجهولة؛ الخادم نفسه يحكم). يوفّر جولة فاشلة كاملة على المزودات البطيئة.
     */
    fun missingRequired(serverId: String, tool: String, args: JSONObject): List<String> {
        val entry = snapshots[serverId.trim()]?.tools?.firstOrNull { it.name == tool.trim() } ?: return emptyList()
        return entry.required.filter { !args.has(it) || args.isNull(it) }
    }

    /** وصف مخطط أداة واحدة (للتصحيح الذاتي عند نقص الوسائط). */
    fun signatureOf(serverId: String, tool: String): String =
        snapshots[serverId.trim()]?.tools?.firstOrNull { it.name == tool.trim() }
            ?.let { "${it.name}(${it.params})" }.orEmpty()

    /**
     * بحث محلي سريع في فهرس tools/list لكل الخوادم المفعّلة؛ لا يرسل السؤال إلى أي خادم.
     * يعيد الأدوات الأقرب للمهمة مع المخطط الكامل كي يستدعي الوكيل mcp_call بلا تخمين.
     */
    fun search(
        prefs: SharedPreferences,
        query: String,
        limit: Int = 5,
        domain: McpDomain? = null
    ): List<ToolMatch> {
        val all = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList())
            .filter { it.enabled }
        val q = query.trim()
        if (q.length < 2 || all.isEmpty()) return emptyList()
        // LION-MCP-DOMAINS: البحث لا يمسح كل الخوادم — يُقيَّد بخادم المجال المختص.
        // مجال صريح ← خوادم ذلك المجال وحدها؛ بلا مجال ← ما اختاره المخطط لهذا السؤال.
        val scoped = if (domain != null) {
            all.filter { domain in McpDomains.ofServer(it.id, it.name, it.url) }
        } else if (domainRouting(prefs)) {
            planFor(prefs, query).servers
        } else all
        // مجال مختص لا خادم له (ميديا/بث/أتمتة): لا نتائج صادقة أفضل من نتائج خادم عام لا علاقة له.
        if (scoped.isEmpty()) return emptyList()
        val byId = scoped.associateBy { it.id }
        // تحديث الخلفية متوازٍ وغير حاجب. اللقطات الموجودة تُستخدم فوراً، والطلب التالي يرى التحديث.
        refreshAsync(prefs)
        val tokens = tokens(q)
        if (tokens.isEmpty()) return emptyList()
        val related = relatedTokens(tokens)
        val catalogDescriptions = byId.keys.associateWith { McpCatalog.byId(it)?.description.orEmpty() }
        return snapshots.entries.asSequence()
            .filter { it.key in byId }
            .flatMap { (serverId, snapshot) ->
                val server = byId[serverId] ?: return@flatMap emptySequence()
                snapshot.tools.asSequence().mapNotNull { entry ->
                    val role = roleOf(serverId).orEmpty()
                    val catalogDescription = catalogDescriptions[serverId].orEmpty()
                    val fields = listOf(
                        entry.name, entry.description, entry.params, entry.inputSchema.take(2_000),
                        role, server.name, catalogDescription
                    )
                    val normalized = fields.map(::searchNorm)
                    var score = 0
                    val phrase = searchNorm(q)
                    if (phrase.length >= 3 && normalized[0].contains(phrase)) score += 10
                    if (phrase.length >= 4 && normalized[1].contains(phrase)) score += 5
                    for (token in tokens) {
                        if (normalized[0].contains(token)) score += 5
                        if (normalized[1].contains(token)) score += 3
                        if (normalized[2].contains(token) || normalized[3].contains(token)) score += 1
                        if (normalized[4].contains(token) || normalized[5].contains(token) || normalized[6].contains(token)) score += 1
                    }
                    // توسيع متعدد اللغات محافظ: المرادفات تحسن الاسترجاع العربي/الإنجليزي
                    // دون أن تلغي وزن الكلمات الأصلية أو تجعل استدعاء الخادم آلياً.
                    for (token in related) {
                        if (normalized.any { it.contains(token) }) score += 2
                    }
                    // خادم المجال المطلوب صراحةً يُقدَّم على غيره داخل الفهرس نفسه.
                    if (domain != null && domain in McpDomains.ofServer(serverId, server.name, server.url)) {
                        score += 4
                    }
                    if (score < 2) null else ToolMatch(serverId, server.name, entry, score)
                }
            }
            .sortedWith(compareByDescending<ToolMatch> { it.score }.thenBy { it.serverId }.thenBy { it.entry.name })
            .take(limit.coerceIn(1, 10))
            .toList()
    }

    private val QUERY_SYNONYMS = listOf(
        setOf("طقس", "الطقس", "حرارة", "مناخ", "مطر", "weather", "forecast", "temperature", "climate"),
        setOf("خبر", "أخبار", "اخبار", "صحافة", "اخر", "آخر", "تطورات", "حديث", "news", "headline", "current events", "latest", "today"),
        setOf("طب", "طبي", "صحة", "مرض", "دواء", "medical", "health", "clinical", "drug"),
        setOf("مالي", "مال", "بورصة", "استثمار", "عملة", "finance", "financial", "stock", "market", "currency"),
        setOf("بحث علمي", "علمي", "ورقة", "دراسة", "academic", "scholarly", "paper", "study", "arxiv", "research", "science", "scientific", "pubmed"),
        setOf("خريطة", "موقع", "مكان", "عنوان", "map", "geocode", "places", "location", "address"),
        setOf("ترجمة", "ترجم", "translate", "translation", "language"),
        setOf("صورة", "صور", "image", "vision", "screenshot", "visual"),
        setOf("صوت", "تفريغ", "كلام", "audio", "speech", "transcription", "voice"),
        setOf("فيديو", "مقطع", "video", "youtube", "media"),
        setOf("أمان", "امان", "ثغرة", "ثغرات", "اختراق", "security", "vulnerability", "vulnerabilities", "sast", "cve"),
        setOf("قانون", "قانوني", "تشريع", "قضية", "law", "legal", "regulation", "court"),
        setOf("بيانات", "مجموعة بيانات", "إحصاء", "dataset", "data", "statistics", "analytics"),
        setOf("توثيق", "وثائق", "مرجع", "مكتبة", "اعتمادية", "documentation", "docs", "reference", "library", "package"),
        setOf("بحث", "ابحث", "فتش", "search", "find", "lookup", "query")
    )

    private fun tokens(text: String): List<String> =
        searchNorm(text).split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }.distinct().take(16)

    private fun relatedTokens(queryTokens: List<String>): Set<String> {
        val query = queryTokens.joinToString(" ")
        val related = linkedSetOf<String>()
        for (concept in QUERY_SYNONYMS) {
            val normalized = concept.map(::searchNorm)
            if (normalized.any { term ->
                    if (' ' in term) query.contains(term) else term in queryTokens
                }
            ) {
                normalized.flatMapTo(related, ::tokens)
            }
        }
        related.removeAll(queryTokens.toSet())
        return related
    }

    private fun searchNorm(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')

    /** «path*:string, depth:number» — الإلزامي أولاً ويحمل نجمة. */
    fun paramSummary(tool: JSONObject): String {
        val schema = tool.optJSONObject("inputSchema") ?: return ""
        val props = schema.optJSONObject("properties") ?: return ""
        val required = HashSet<String>()
        schema.optJSONArray("required")?.let { arr ->
            for (i in 0 until arr.length()) required.add(arr.optString(i))
        }
        val keys = props.keys().asSequence().toList().sortedBy { if (it in required) 0 else 1 }
        // كل الأسماء تظهر: إخفاء ما بعد الثامن جعل المزوّد يظن أن saveToDraft غير موجود. النوع للثمانية الأولى فقط.
        val parts = keys.take(MAX_PARAMS).mapIndexed { index, key ->
            val mark = if (key in required) "*" else ""
            if (index < 8 || key in required) key + mark + ":" + typeOf(props.optJSONObject(key)) else key
        }.toMutableList()
        if (keys.size > MAX_PARAMS) parts.add("…+${keys.size - MAX_PARAMS} (mcp_list_tools مع tool)")
        return parts.joinToString(", ")
    }

    private fun typeOf(prop: JSONObject?): String {
        val t = prop?.opt("type")
        return when (t) {
            is String -> t
            is JSONArray -> (0 until t.length()).map { t.optString(it) }.firstOrNull { it != "null" } ?: "any"
            else -> unionType(prop)
        }
    }

    private fun unionType(prop: JSONObject?): String {
        if (prop == null) return "any"
        for (key in arrayOf("anyOf", "oneOf")) {
            val arr = prop.optJSONArray(key) ?: continue
            val types = (0 until arr.length()).map { typeOf(arr.optJSONObject(it)) }
                .filter { it != "any" && it != "null" }.distinct()
            if (types.isNotEmpty()) return types.joinToString("|")
        }
        return if (prop.has("enum")) "enum" else "any"
    }

    private fun oneLine(text: String, max: Int): String =
        text.replace(Regex("\\s+"), " ").trim().take(max)

    /**
     * LION-MCP-DOMAINS: خوادم المزوّد لهذا السؤال.
     *
     * قبل: `promptBlock` كانت تُحقن كل خادم مفعّل في كل سؤال، فيرى المزوّد تسع خوادم توثيق
     * وأربعة بحث في سؤال عن مباراة، ويستهلك رموزاً وجولات بلا فائدة.
     * بعد: [McpDomains.plan] يختار خادم مجال السؤال وحده (بسقف ثلاثة)، وإن لم يكن للمجال خادم
     * فلا كتلة إطلاقاً ([McpPlan.isEmpty]) — وهذا مقصود: مسار الميديا/البث الداخلي أسرع.
     * إيقاف التوجيه من الإعدادات ([PREF_DOMAIN_ROUTING] = false) يعيد السلوك القديم (كل الخوادم).
     */
    fun planFor(prefs: SharedPreferences, query: String, max: Int = McpDomains.MAX_SERVERS): McpPlan {
        val all = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList())
        restoreLearned(prefs, all)
        if (!domainRouting(prefs)) {
            val live = all.filter { it.enabled }
            return McpPlan(emptySet(), live, "توجيه المجالات متوقف من الإعدادات: كل الخوادم المفعّلة معروضة.")
        }
        val plan = McpDomains.plan(all, query, max)
        // ذكر اسم أداة بعينها (list_channels مثلاً) يُدخل خادمها أولاً أياً كان مجال السؤال.
        val owners = all.filter { server ->
            server.enabled && snapshots[server.id]?.tools.orEmpty().any {
                it.name.contains('_') && query.contains(it.name, ignoreCase = true)
            }
        }
        if (owners.isEmpty()) return plan
        return plan.copy(
            servers = (owners + plan.servers).distinctBy { it.id }.take(max.coerceAtLeast(1)),
            note = "ذُكرت أداة من خادم: ${owners.joinToString("، ") { it.id }}."
        )
    }

    private const val TOOL_NAMES_KEY = "mcp_tool_names_"

    /** بعد إعادة تشغيل التطبيق: يبقى الخادم في مجاله قبل أن يكتمل جلب أدواته من جديد. */
    private fun restoreLearned(prefs: SharedPreferences, servers: List<McpServer>) {
        servers.filter { !snapshots.containsKey(it.id) }.forEach { server ->
            val saved = prefs.getString(TOOL_NAMES_KEY + server.id, "").orEmpty()
            if (saved.isNotBlank()) McpDomains.learn(server.id, saved.split(','))
        }
    }

    /** أسماء أدوات خادم كما أعلنها (للفهرس الموحّد). */
    fun toolNames(serverId: String): List<String> =
        snapshots[serverId.trim()]?.tools?.map { it.name }.orEmpty()

    /** مفتاح توجيه المجالات (مفعّل افتراضياً): خادم المجال المختص وحده يُعرض للمزوّد. */
    const val PREF_DOMAIN_ROUTING = "mcp_domain_routing"

    fun domainRouting(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(PREF_DOMAIN_ROUTING, true)

    /**
     * كتلة تعليمات للمزوّد: **خادم مجال السؤال** وأدواته الحقيقية فقط.
     * فارغة إن لم يكن في المجال خادم — لا كتلة أصلاً، فلا حشو ولا استدعاءات متعثّرة.
     */
    fun promptBlock(prefs: SharedPreferences, query: String = ""): String {
        // قبل أي خروج مبكر: الخادم المضاف حديثاً لا يُصنَّف حتى تُجلب أدواته.
        refreshAsync(prefs)
        val plan = planFor(prefs, query)
        if (plan.isEmpty) return ""
        val servers = plan.servers
        val sb = StringBuilder()
        sb.append("\n\n=== خوادم MCP المختصة بهذا الطلب ===\n")
        sb.append("🗂️ ").append(plan.note).append('\n')
        sb.append("هذه هي الخوادم المختارة لهذا السؤال فقط؛ بقية الخوادم موجودة ولا تُستدعى هنا. ")
        sb.append("للبحث داخل الأدوات استعمل mcp_find(query,domain) ثم استدعِ الأداة بـ ")
        sb.append("mcp_call بالصيغة {\"server\":\"<المعرّف>\",\"tool\":\"<الأداة>\",\"args\":{...}}. ")
        sb.append("الحقل الذي يليه * إلزامي؛ لا تخمّن وسائط غير مذكورة (mcp_list_tools يعرض التفاصيل). ")
        sb.append("استعملها للبحث والتوثيق وإثراء العمل بدل التخمين، ولا ترسل إليها أسراراً.\n")
        sb.append("قاعدة الاستخدام: خادم القراءة قبل التخمين، وخادم البحث للمعلومة الحيّة، ")
        sb.append("وأدوات الكتابة بعد إذن المستخدم فقط. لا تفحص خوادم خارج هذه القائمة ولا تدّعِ أدواتها.\n")
        for (server in servers) {
            if (sb.length > MAX_BLOCK_CHARS) {
                sb.append("… بقية خوادم المجال عبر mcp_groups\n")
                break
            }
            val snap = snapshots[server.id]
            val fail = failures[server.id]
            when {
                snap != null && snap.tools.isNotEmpty() -> {
                    sb.append('[').append(server.id).append("] ").append(server.name)
                    roleOf(server.id)?.let { sb.append(" — دوره: ").append(it) }
                    // الصيغة التي يخدمها الخادم تُذكر صراحة، فيختاره المزوّد للمهمة المناسبة
                    // بدل «استعمل خوادم البحث» المبهم الذي يجعل كل الخوادم متكافئة.
                    McpAspectPolicy.aspectsOf(server.id)?.let { serves ->
                        sb.append(" — يخدم: ")
                            .append(serves.joinToString("/") { McpAspectPolicy.label(it) })
                    }
                    sb.append(' ')
                    appendDomainTag(sb, server.id, server.name, server.url)
                    sb.append('\n')
                    snap.tools.take(MAX_TOOLS_PER_SERVER).forEach { e ->
                        sb.append("- ").append(e.name).append('(').append(e.params).append(')')
                        if (e.description.isNotBlank()) sb.append(" — ").append(e.description)
                        if (!e.readOnly) sb.append(" [قد يعدّل]")
                        sb.append('\n')
                    }
                    if (snap.tools.size > MAX_TOOLS_PER_SERVER) {
                        sb.append("  … +").append(snap.tools.size - MAX_TOOLS_PER_SERVER)
                            .append(" أداة أخرى (mcp_list_tools)\n")
                    }
                }
                fail != null -> sb.append('[').append(server.id).append("] غير متاح الآن: ")
                    .append(fail.message).append(" — لا تعتمد عليه.\n")
                else -> sb.append('[').append(server.id).append("] ").append(server.name)
                    .append(" — جارٍ جلب أدواته؛ استدعِ mcp_list_tools إن احتجته.\n")
            }
        }
        return sb.toString()
    }

    /** وسم المجال بجانب اسم الخادم: «🗂️ ⚽ رياضة». */
    private fun appendDomainTag(sb: StringBuilder, id: String, name: String, url: String) {
        val domains = McpDomains.ofServer(id, name, url)
        if (domains.isNotEmpty()) sb.append("— 🗂️ ").append(McpDomains.labelOf(domains))
    }

    private const val MAX_AWARENESS_CHARS = 1_200

    /**
     * كتلة وعي مختصرة لكل المزودين في المحادثة العادية (بلا حلقة أدوات):
     * تخبر النموذج بالخادم المختص بهذا السؤال وأدواره فقط — بلا قائمة أدوات ولا صيغة استدعاء،
     * لأن استدعاء mcp_call في هذا المسار غير متاح؛ التأريض التلقائي (McpGrounding) هو
     * الذي يقرأ من هذه الخوادم ويغذّي الرد بالمصادر. إن طلب المستخدم عملاً يحتاج أدوات
     * فعلاً، يوجّه النموذج المستخدم إلى تفعيل وضع الأدوات بدل ادّعاء التنفيذ.
     * فارغة إن لم يكن للمجال خادم — فلا حشو في التعليمات.
     */
    fun awarenessBlock(prefs: SharedPreferences, query: String = ""): String {
        // قبل أي خروج مبكر: الخادم المضاف حديثاً لا يُصنَّف حتى تُجلب أدواته.
        refreshAsync(prefs)
        val plan = planFor(prefs, query)
        if (plan.isEmpty) return ""
        val sb = StringBuilder()
        sb.append("\n\n=== خوادم MCP المختصة بهذا الطلب ===\n")
        sb.append("التطبيق مربوط بخوادم MCP، وهذا الطلب يخدمه: ").append(plan.note).append(' ')
        sb.append("خادم البحث/التوثيق المختص يُستخدم للتأريض التلقائي وتصل المراجع مع المصادر. ")
        sb.append("في دورة الأدوات اختر الخدمة المناسبة بـ mcp_find ثم استدعِ الأداة الملائمة فقط بـ mcp_call؛ ")
        sb.append("لا تفحص كل الخوادم عشوائياً. ")
        sb.append("هذه الخوادم جزء من عدّتك: لا تطلب من المستخدم تفعيل أدوات أو إذناً باستخدامها ولا أن يسمّي لك الأداة؛ ")
        sb.append("إن احتاج الطلب استدعاءً فعلياً لها فسيفتح التطبيق وضع الأدوات تلقائياً ويتيحها لك لتختار منها ما يناسب.\n")
        for (server in plan.servers) {
            if (sb.length > MAX_AWARENESS_CHARS) {
                sb.append("… خوادم أخرى في المجال عبر mcp_groups\n")
                break
            }
            sb.append('[').append(server.id).append("] ").append(server.name)
            roleOf(server.id)?.let { sb.append(" — دوره: ").append(it) }
            McpAspectPolicy.aspectsOf(server.id)?.let { serves ->
                sb.append(" — يخدم: ").append(serves.joinToString("/") { McpAspectPolicy.label(it) })
            }
            sb.append(' ')
            appendDomainTag(sb, server.id, server.name, server.url)
            sb.append('\n')
        }
        return sb.toString()
    }

    /** يحدّث فهرس الخوادم المفعّلة في خيط خلفي (دون حجب)، مع تبريد بعد الفشل. */
    /** آخر زمن استجابة مُقاس لكل خادم — يُستخدم للترتيب ولمنع تجمّد المُهيّئ على خادم بطيء. */
    private val lastLatency = ConcurrentHashMap<String, Long>()

    fun refreshAsync(prefs: SharedPreferences, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val servers = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList()).filter { it.enabled }
            // السريع أولاً: خادم بزمن استجابة معروف سيئ يُؤجَّل فلا يؤخّر ظهور بقية الأدوات.
            .sortedBy { lastLatency[it.id] ?: 0L }
        for (server in servers) {
            val snap = snapshots[server.id]
            val fail = failures[server.id]
            val fresh = snap != null && now - snap.at < TTL_MS
            val coolingDown = fail != null && now - fail.at < RETRY_AFTER_FAIL_MS
            if (!force && (fresh || coolingDown)) continue
            if (!inFlight.add(server.id)) continue
            val worker = Thread {
                try {
                    val t0 = System.currentTimeMillis()
                    McpClient.listTools(prefs, server.id)
                    snapshots[server.id]?.tools?.let { tools ->
                        prefs.edit().putString(TOOL_NAMES_KEY + server.id, tools.joinToString(",") { it.name }).apply()
                    }
                    val ms = System.currentTimeMillis() - t0
                    lastLatency[server.id] = ms
                    if (ms >= SLOW_ROUND_TRIP_MS) {
                        // يُسجَّل كملاحظة لا كفشل: الخادم يعمل، لكنه بطيء ويجب ألا يعطّل غيره.
                        Log.i("McpToolIndex", "بطيء: ${server.id} ${ms}ms")
                    }
                } catch (e: Exception) {
                    val msg = e.message.orEmpty().ifBlank { e.javaClass.simpleName }
                    failures[server.id] = Failure(System.currentTimeMillis(), oneLine(msg, 120))
                } finally {
                    inFlight.remove(server.id)
                }
            }
            worker.isDaemon = true
            worker.name = "mcp-index-" + server.id
            worker.start()
        }
    }
}
