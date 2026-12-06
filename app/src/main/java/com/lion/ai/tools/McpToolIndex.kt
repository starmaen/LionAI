package com.lion.ai.tools

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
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
        val required: List<String> = emptyList()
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
    private const val MAX_TOOLS_PER_SERVER = 25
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
        "find", "ask", "describe", "lookup", "view", "inspect", "download"
    )

    /**
     * أي شارة كتابة في أي موضع من الاسم تلغي افتراض «قراءة فقط» — حتى لو بدأ الاسم بفعل قراءة.
     * كانت القاعدة القديمة regex على البداية فقط، فأداة اسمها search_and_delete مرّت كبقراءة.
     */
    private val WRITE_TOKEN = Regex(
        "(write|create|update|delete|del$|remove|destroy|set_|set$|insert|edit|post|put|send|" +
            "run|exec|deploy|kill|modify|move|rename|patch|add|upload|submit|push|append|apply|" +
            "invoke|cancel|mark|toggle|start|stop|purge|revoke|grant|replace|clear|overwrite|" +
            "truncate|drop|paste|cut$|erase|reset|sync|commit|merge)",
        RegexOption.IGNORE_CASE
    )

    /**
     * قرار «قراءة فقط» كدالة نقية قابلة للاختبار:
     * التصريح الصريح (readOnlyHint) هو الحكم دائماً؛ destructive يلغيه؛
     * وعند غياب التصريح: الاسم يجب أن يبدأ بفعل قراءة معروف **ولا** يحمل أي شارة كتابة.
     * المجهول أو المشكوك فيه = قراءة وكتابة (يخضع لبوابة الكتابة) — الأمان قبل التفاؤل.
     */
    internal fun readOnlyOf(name: String, declared: Boolean?, destructive: Boolean = false): Boolean {
        if (destructive) return false
        if (declared != null) return declared
        val clean = name.trim()
        if (clean.isEmpty()) return false
        val firstSegment = clean.split('-', '_', '.').firstOrNull().orEmpty().lowercase()
        if (firstSegment !in READ_VERBS) return false
        return !WRITE_TOKEN.containsMatchIn(clean)
    }

    /** دور الخادم المعروف (قراءة/بحث/تحليل/إنشاء) ليختار المزود الخادم المناسب للمهمة من أول نظرة. */
    internal fun roleOf(serverId: String): String? = when (serverId.trim().lowercase()) {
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
            val readOnly = readOnlyOf(name, hint, destructive)
            list.add(Entry(name, paramSummary(item), oneLine(item.optString("description"), 110), readOnly, requiredOf(item)))
        }
        snapshots[serverId] = Snapshot(System.currentTimeMillis(), list)
        failures.remove(serverId)
    }

    fun clear(serverId: String) {
        snapshots.remove(serverId)
        failures.remove(serverId)
    }

    /**
     * يسجّل فشل ربط صريحاً (يُستدعى من McpLink) فيرى المزوّد «غير متاح الآن + السبب»
     * بدل الانتظار حتى نهاية TTL أو الادّعاء بأن الأدوات متاحة.
     */
    fun fail(serverId: String, message: String) {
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

    /** «path*:string, depth:number» — الإلزامي أولاً ويحمل نجمة. */
    fun paramSummary(tool: JSONObject): String {
        val schema = tool.optJSONObject("inputSchema") ?: return ""
        val props = schema.optJSONObject("properties") ?: return ""
        val required = HashSet<String>()
        schema.optJSONArray("required")?.let { arr ->
            for (i in 0 until arr.length()) required.add(arr.optString(i))
        }
        val keys = props.keys().asSequence().toList().sortedBy { if (it in required) 0 else 1 }
        val parts = keys.take(8).map { key ->
            key + (if (key in required) "*" else "") + ":" + typeOf(props.optJSONObject(key))
        }.toMutableList()
        if (keys.size > 8) parts.add("…+${keys.size - 8}")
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

    /** كتلة تعليمات للمزوّد: خوادم MCP المفعّلة وأدواتها الحقيقية. فارغة إن لم يوجد خادم مفعّل. */
    fun promptBlock(prefs: SharedPreferences): String {
        val servers = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList()).filter { it.enabled }
        if (servers.isEmpty()) return ""
        refreshAsync(prefs)
        val sb = StringBuilder()
        sb.append("\n\n=== خوادم MCP المتصلة ===\n")
        sb.append("أدوات حقيقية على خوادم خارجية/محلية؛ استدعِ الأداة بـ mcp_call بالصيغة ")
        sb.append("{\"server\":\"<المعرّف>\",\"tool\":\"<الأداة>\",\"args\":{...}}. ")
        sb.append("الحقل الذي يليه * إلزامي؛ لا تخمّن وسائط غير مذكورة (mcp_list_tools يعرض التفاصيل). ")
        sb.append("استعملها للبحث والتوثيق وإثراء العمل بدل التخمين، ولا ترسل إليها أسراراً.\n")
        sb.append("قاعدة الاستخدام التلقائي (لا تنتظر أن يذكر المستخدم MCP): للقراءة (رابط/ملف/مستودع) استعمل خادم القراءة قبل التخمين؛ ")
        sb.append("للبحث استعمل خوادم البحث والتوثيق؛ للتحليل المعقد فكّك المشكلة بخادم التفكير/الذاكرة؛ ")
        sb.append("ولإنشاء محتوى أو حفظه (ملف/ذاكرة) استعمل أدوات الكتابة بعد إذن المستخدم.\n")
        for (server in servers) {
            if (sb.length > MAX_BLOCK_CHARS) {
                sb.append("… بقية الخوادم عبر mcp_servers\n")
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

    private const val MAX_AWARENESS_CHARS = 1_200

    /**
     * كتلة وعي مختصرة لكل المزودين في المحادثة العادية (بلا حلقة أدوات):
     * تخبر النموذج بالخوادم المربوطة وأدوارها فقط — بلا قائمة أدوات ولا صيغة استدعاء،
     * لأن استدعاء mcp_call في هذا المسار غير متاح؛ التأريض التلقائي (McpGrounding) هو
     * الذي يقرأ من هذه الخوادم ويغذّي الرد بالمصادر. إن طلب المستخدم عملاً يحتاج أدوات
     * فعلاً، يوجّه النموذج المستخدم إلى تفعيل وضع الأدوات بدل ادّعاء التنفيذ.
     * فارغة إن لم يوجد خادم مفعّل — فلا حشو في التعليمات.
     */
    fun awarenessBlock(prefs: SharedPreferences): String {
        val servers = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList()).filter { it.enabled }
        if (servers.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("\n\n=== خوادم MCP المتصلة ===\n")
        sb.append("التطبيق مربوط بخوادم معرفة خارجية تعمل بالتأريض التلقائي: قراءة روابط رسالتك ")
        sb.append("والبحث والتوثيق تتم من هذه الخوادم ثم تُغذّى إليك مع المصادر — لا تدّعِ أنك قرأتها بنفسك. ")
        sb.append("هذه الخوادم جزء من عدّتك: لا تطلب من المستخدم تفعيل أدوات أو إذناً باستخدامها ولا أن يسمّي لك الأداة؛ ")
        sb.append("إن احتاج الطلب استدعاءً فعلياً لها فسيفتح التطبيق وضع الأدوات تلقائياً ويتيحها لك لتختار منها ما يناسب.\n")
        for (server in servers) {
            if (sb.length > MAX_AWARENESS_CHARS) {
                sb.append("… خوادم أخرى موجودة\n")
                break
            }
            sb.append('[').append(server.id).append("] ").append(server.name)
            roleOf(server.id)?.let { sb.append(" — دوره: ").append(it) }
            McpAspectPolicy.aspectsOf(server.id)?.let { serves ->
                sb.append(" — يخدم: ").append(serves.joinToString("/") { McpAspectPolicy.label(it) })
            }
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
