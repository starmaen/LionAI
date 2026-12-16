package com.lion.ai.tools

import android.content.SharedPreferences
import android.util.Log
import com.lion.ai.web.WebSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * تأريض MCP: يجعل خوادم MCP تعمل «تلقائياً» لكل المزودات دون أن يضطر المزود لاختيار mcp_call بنفسه.
 *
 * يُستدعى من مسارين لا ثالث لهما:
 *  - [sources]: من WebGrounding.search — مقتطفات مرقمة تُحقن في الطلب (مسارات API/الويب معاً).
 *  - [assist]: من LionApp — قراءة روابط الرسالة + استدعاء الذاكرة، لكل مزود بلا شرط «ابحث».
 * كلاهما قراءة فقط، ومهما فشل الخادم لا يتوقف جواب المزود.
 *
 * ── ما تغيّر في هذا الملف (إصلاحات موثّقة، لا إعادة بناء) ──
 * 1) «تقني؟» لم يبقَ سؤالاً ثنائياً: صار [McpAspectPolicy] يحدد الصيغة المطلوبة (إصلاح/بناء/مراجعة/تحليل/توثيق/بحث)،
 *    وفيها نُرسل سؤالاً مركّزاً (بصمة الخطأ وحدها) بدل نص المستخدم الخام → دقة أعلى من الخادم نفسه.
 * 2) الترتيب صار حسب الصيغة: الخادم الذي يخدم الصيغة المطلوبة يُقدَّم على الخادم العام؛
 *    سابقاً كان أول خادم في القائمة يفوز بمهمة البحث بلا اعتبار للمهمة.
 * 3) الميزانية تتكيّف: الإصلاح/البناء يسمح بمصدر إضافي ومهمة بحث إضافية لأن دقة المرجع تحسم الجواب.
 * 4) سطر الحالة صار صادقاً: يذكر أي خدمة وأي صيغة وأي خادم، أو سبب عدم وجود نتائج — بدل «بلا نتائج».
 * 5) الخصوصية صارت مُعلنة وقابلة للتحقق: سؤال مركّز فقط، بلا مرفقات ولا تاريخ محادثة ([privacyNote] للعرض في الواجهة).
 *
 * الضمانات السابقة محفوظة كما هي: قراءة فقط (بوابة readOnly)، كشف تلقائي لأي خادم مضاف،
 * بوابة مجال لخوادم التوثيق المتخصصة، مهلة كلية، وتبريد للخادم المتعثر.
 */
object McpGrounding {
    const val PREF_ENABLED = "mcp_grounding"

    private const val TAG = "McpGrounding"
    private const val TOTAL_TIMEOUT_MS = 9_000L
    /** التأريض يحتاج مجالاً أوسع من تعليمات المزوّد: خادم توثيق + خادم بحث معاً. */
    private const val GROUNDING_MAX_SERVERS = 4
    private const val COOLDOWN_MS = 2 * 60 * 1000L
    private const val TOOLS_TTL_MS = 10 * 60 * 1000L
    private const val EXCERPT_CHARS = 1_400
    private const val MAX_SOURCES = 3
    /** سقف مهام البحث العام للسؤال: خادم البحث المعروف + نتائج الكشف التلقائي عن خوادم مضافة يدوياً. */
    private const val MAX_SEARCH_TASKS = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var prefsRef: SharedPreferences? = null
    private val cooldown = ConcurrentHashMap<String, Long>()
    private val toolsCache = ConcurrentHashMap<String, Pair<Long, JSONArray>>()

    /**
     * كشف تلقائي: أدوات البحث المكتشفة لكل خادم (زمن الفحص + اسم الأداة، أو null إن لا أدوات بحث).
     * يغني عن الربط بمعرّفات معروفة: أي خادم يضاف يدوياً بمعرّف أي يُفحص مرة واحدة عبر tools/list
     * الفعلي، ويصبح مرشحاً دائماً للتأريض إن وجدت فيه أداة بحث للقراءة فقط.
     */
    private val searchToolCache = ConcurrentHashMap<String, Pair<Long, String?>>()

    /** قفل لكل خادم: يمنع إرسال tools/list متوازية ومتكررة إلى الخادم نفسه. */
    private val initLocks = ConcurrentHashMap<String, Any>()

    /** سطر حالة آخر تأريض (يُعرض في «مدير الأدوات»): خدمة وزمن ومصادر، أو آخر فشل. */
    @Volatile
    private var lastStatus: String? = null

    /** آخر نتيجة تأريض MCP كنص جاهز للعرض، أو null إن لم يُستخدم بعد. */
    fun statusLine(): String? = lastStatus

    /** يُستدعى من McpBootstrap عند فتح التطبيق ليعرف التأريض مكان إعدادات الخوادم. */
    fun attach(prefs: SharedPreferences) {
        prefsRef = prefs
    }

    /**
     * نص خصوصية قابل للقراءة في الواجهة: ما يُرسل فعلاً لأي خادم. يُعرض تحت مفتاح التأريض
     * لأن المستخدم يجب أن يعرف أن نص سؤاله (مقتطعاً) يخرج إلى خدمة خارجية عند إضافة خادم.
     */
    fun privacyNote(): String =
        "ما يُرسل: سؤال مركّز (حتى 200 حرف، وعند وجود خطأ تُرسل بصمة الخطأ وحدها). " +
            "ما لا يُرسل: المرفقات، تاريخ المحادثة، مفاتيح API، ومسارات ملفاتك. " +
            "يُوقف التأريض كاملاً بمفتاح «تأريض MCP التلقائي»."

    /** خوادم توثيق تُستدعى فقط حين يذكر السؤال مجالها (ولا تدخل الكشف التلقائي العام). */
    private val DOC_SERVERS: Map<String, Regex> = mapOf(
        "mslearn" to Regex("(microsoft|azure|\\.net|dotnet|c#|windows|powershell|visual studio)"),
        "cloudflare" to Regex("(cloudflare|wrangler|workers|\\br2\\b|durable object)"),
        // «lambda» وحدها مستبعدة عمداً: شائعة جداً في أسئلة Kotlin ولا تعني AWS.
        "aws" to Regex(
            "(\\baws\\b|amazon|\\bs3\\b|\\bec2\\b|dynamodb|cloudfront|cloudformation|bedrock|\\biam\\b|" +
                "\\bsqs\\b|\\bsns\\b|\\bcdk\\b|amplify|route ?53|sagemaker|\\beks\\b|\\becs\\b)"
        ),
        "javadocs" to Regex("(java|kotlin|maven|javadoc|jvm|scala|gradle|android)")
        // حُذف svelte وtanstack من الدليل (توثيق JS لتطبيق Kotlin) فلا بوابة لهما بعد اليوم.
    )

    /** بوابة مجال خادم توثيق متخصص، أو null إن لم يكن مقيّداً بمجال. */
    internal fun docGate(id: String): Regex? = DOC_SERVERS[id]

    /**
     * خوادم بحث ويب عامة (كلها بلا مفتاح بعد حذف exa/tavily المدفوعين): يُستخدم أول مفعّل
     * منها فقط حتى لا تتضاعف الطلبات، وترتيبها بالأسرع أولاً (قياس 2026-12-16).
     */
    private val SEARCH_SERVERS = listOf("jina", "parallel", "keenable")

    private val ORIGINS = mapOf(
        "mslearn" to "https://learn.microsoft.com",
        "cloudflare" to "https://developers.cloudflare.com",
        "aws" to "https://docs.aws.amazon.com",
        "javadocs" to "https://www.javadocs.dev"
    )

    private val SEARCH_NAME = Regex("(search|query|ask)", RegexOption.IGNORE_CASE)
    private val SEARCH_SAFE = Regex("(^|[-_])(search|find|lookup)([-_]|$)", RegexOption.IGNORE_CASE)

    private val KNOWN_LIBS = setOf(
        "compose", "retrofit", "okhttp", "hilt", "dagger", "koin", "ktor", "coroutines", "firebase",
        "react", "nextjs", "next.js", "vue", "nuxt", "angular", "svelte", "flutter", "django", "flask",
        "fastapi", "expressjs", "tailwind", "tailwindcss", "prisma", "supabase", "pandas", "numpy",
        "pytorch", "tensorflow", "spring", "gradle", "docker", "kubernetes", "webpack", "vite",
        "typescript", "nodejs", "node.js", "mongodb", "postgres", "redis", "graphql", "laravel", "rails",
        "swiftui", "coil", "glide", "moshi", "gson", "sqldelight", "workmanager"
    )

    private val ALIASES = mapOf(
        "compose" to "jetpack compose",
        "coroutines" to "kotlin coroutines",
        "nextjs" to "next.js",
        "nodejs" to "node.js",
        "tailwind" to "tailwindcss"
    )

    private val WORD = Regex("[A-Za-z0-9][A-Za-z0-9.+#_-]{1,40}")
    private val PACKAGE_LIKE = Regex("^[a-z0-9]+([.-][a-z0-9]+)+$")

    private val REPO_TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9-]{1,38}/[A-Za-z0-9][A-Za-z0-9._-]{1,99}")
    private val FILE_EXT = Regex(
        "\\.(kt|java|md|json|xml|yml|yaml|txt|gradle|kts|py|js|ts|html|css|png|jpg|so|zip|apk)$",
        RegexOption.IGNORE_CASE
    )
    private val NOT_OWNERS = setOf(
        "src", "app", "lib", "docs", "build", "res", "test", "tests", "main", "java", "kotlin", "assets",
        "bin", "usr", "etc", "var", "home", "data", "storage", "sdcard", "mnt", "opt", "tmp", "android",
        "com", "org", "http", "https"
    )
    private val NOT_REPOS = setOf(
        "and/or", "input/output", "client/server", "read/write", "true/false", "yes/no", "on/off",
        "tcp/ip", "http/https", "ui/ux", "ci/cd", "try/catch", "get/set", "front/back"
    )

    private class Task(val serverId: String, val deferred: Deferred<WebSource?>)

    /**
     * مصادر MCP للسؤال. قائمة فارغة إن لم يوجد خادم مناسب أو فشل/تأخر كل شيء.
     * technical: السؤال تقني (يُفعّل Context7 لأسماء المكتبات المعروفة) — يُبقى للتوقيع القائم،
     * لكن القرار الدقيق صار لـ [McpAspectPolicy].
     */
    suspend fun sources(query: String, technical: Boolean): List<WebSource> {
        val prefs = prefsRef ?: return emptyList()
        if (!prefs.getBoolean(PREF_ENABLED, true)) return emptyList()
        val q = query.trim()
        if (q.length < 4) return emptyList()
        val aspects = McpAspectPolicy.detect(q)
        // سؤال الإصلاح/البناء يُرسل مركّزاً إلى الخوادم؛ غيره يبقى على النص الكامل حتى لا نفقد سياقاً.
        val send = McpAspectPolicy.focusQuery(q, aspects)
        val now = System.currentTimeMillis()
        val all = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList())
            .filter { it.enabled && now - (cooldown[it.id] ?: 0L) > COOLDOWN_MS }
        if (all.isEmpty()) {
            lastStatus = "لا خوادم MCP مفعّلة أو كلها في فترة تبريد"
            return emptyList()
        }
        // LION-MCP-DOMAINS: خوادم مجال السؤال وحدها تُرشَّح للتأريض. قبل ذلك كان سؤال المباراة
        // يجرب خوادم التوثيق كلها (زمن + طلبات بلا فائدة)، وكان طلب التشغيل يستهلك مهلة
        // التأريض كاملة (9 ثوانٍ) بحثاً عن مقالة لا تشغّل شيئاً.
        val plan = McpToolIndex.planFor(prefs, q, max = GROUNDING_MAX_SERVERS)
        // LION-MEDIA-LINK: طلب الوسائط/البث لا يُؤرَّض تلقائياً من خادم بحث (يبطئ الجواب بلا
        // رابط تشغيل)؛ خادم الوسائط المختص يبقى معروضاً للمزوّد في promptBlock ويستدعيه هو.
        if (McpToolIndex.domainRouting(prefs) && McpDomains.playbackOnly(plan.domains)) {
            lastStatus = plan.note
            return emptyList()
        }
        if (plan.isEmpty) {
            lastStatus = plan.note
            return emptyList()
        }
        val scopeIds = plan.servers.map { it.id }.toSet()
        val servers = if (McpToolIndex.domainRouting(prefs)) all.filter { it.id in scopeIds } else all
        if (servers.isEmpty()) {
            lastStatus = "لا خادم مختص بهذا المجال — " + plan.note
            return emptyList()
        }
        val byId = servers.associateBy { it.id }
        val tasks = mutableListOf<Task>()

        fun start(id: String, block: () -> WebSource?) {
            tasks += Task(
                id,
                scope.async {
                    runCatching(block).getOrElse { e ->
                        if (shouldCooldown(e)) cooldown[id] = System.currentTimeMillis()
                        null
                    }
                }
            )
        }

        val context7Server = byId["context7"]
        if (technical && context7Server != null) {
            libraryName(q)?.let { lib -> start("context7") { context7(prefs, context7Server, q, lib) } }
        }
        val deepwikiServer = byId["deepwiki"]
        if (deepwikiServer != null) {
            repoRef(q)?.let { repo -> start("deepwiki") { deepwiki(prefs, deepwikiServer, q, repo) } }
        }
        val lower = q.lowercase(Locale.ROOT)
        for ((id, gate) in DOC_SERVERS) {
            val server = byId[id] ?: continue
            if (gate.containsMatchIn(lower)) start(id) { searchServer(prefs, server, send) }
        }
        startSearchTasks(prefs, servers, byId, send, aspects, tasks.map { it.serverId }.toSet(), ::start)
        if (tasks.isEmpty()) {
            lastStatus = "لا خادم يخدم هذه الصيغة (${aspectLabels(aspects)})"
            return emptyList()
        }

        val deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS
        val startedAt = System.currentTimeMillis()
        val out = mutableListOf<WebSource>()
        for (task in tasks) {
            val left = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
            val value = withTimeoutOrNull(left) { task.deferred.await() }
            if (value != null) {
                out += value
            } else if (!task.deferred.isCompleted) {
                cooldown[task.serverId] = System.currentTimeMillis()
                task.deferred.cancel()
            }
        }
        val picked = out.take(McpAspectPolicy.budget(aspects, MAX_SOURCES))
        val elapsedMs = System.currentTimeMillis() - startedAt
        // سطر الحالة صادق: يوضّح سبب الغياب بدل «بلا نتائج» المبهم الذي يجعل تشخيص الربط مستحيلاً.
        lastStatus = if (picked.isEmpty()) {
            "بلا نتائج [${aspectLabels(aspects)}] — ${tasks.size} خادم حاول، ${elapsedMs}ms"
        } else {
            "[" + aspectLabels(aspects) + "] " +
                picked.joinToString(" · ") { it.title.substringBefore(" — ") } + " — ${elapsedMs}ms"
        }
        Log.i(
            TAG,
            "sources=${picked.size}/${tasks.size} aspects=${aspectLabels(aspects)} elapsedMs=$elapsedMs " +
                "servers=${tasks.joinToString(",") { it.serverId }}"
        )
        return picked
    }

    private fun aspectLabels(aspects: Set<McpAspect>): String =
        if (aspects.isEmpty()) "عام" else aspects.joinToString("/") { McpAspectPolicy.label(it) }

    /**
     * مهام البحث العام. تغيّر الترتيب هنا: المرشّحون يُرتَّبون حسب [McpAspectPolicy.serves]
     * (خادم يخدم الصيغة المطلوبة أولاً)، ثم أداة بحث مثبتة من فحص سابق، ثم الخادم المستكشَف الجديد.
     * سابقاً كان الترتيب أبجدياً بقائمة الخوادم فقط، فقد يفوز خادم توثيق بسؤال إصلاح
     * ويُستبعد خادم مراجعة أنسب — وهذا بالضبط «ربط شكلي» لا وظيفي.
     */
    private fun startSearchTasks(
        prefs: SharedPreferences,
        servers: List<McpServer>,
        byId: Map<String, McpServer>,
        q: String,
        aspects: Set<McpAspect>,
        alreadyStarted: Set<String>,
        start: (String, () -> WebSource?) -> Unit
    ) {
        val covered = HashSet(alreadyStarted)
        val needsTokenBlank: (McpServer) -> Boolean = { server ->
            McpCatalog.byId(server.id)?.needsToken == true && server.token.isBlank()
        }
        // خادم البحث العام: يُفضّل الذي يخدم الصيغة، وإلا أول المفعّلين (سلوك سابق محفوظ).
        val searchCandidates = SEARCH_SERVERS.mapNotNull { byId[it] }.filter { !needsTokenBlank(it) }
        val known = searchCandidates.firstOrNull { McpAspectPolicy.serves(it.id, aspects) }
            ?: searchCandidates.firstOrNull()
        if (known != null) {
            start(known.id) { searchServer(prefs, known, q) }
            covered.add(known.id)
        }
        val now = System.currentTimeMillis()
        val eligible = servers.filter { it.id !in covered && it.id !in DOC_SERVERS && !needsTokenBlank(it) }
        // الأولوية: (1) يخدم الصيغة، (2) أداة بحث مثبتة، (3) مستكشَف جديد.
        val ordered = eligible.sortedWith(
            compareBy(
                { if (McpAspectPolicy.serves(it.id, aspects)) 0 else 1 },
                { server ->
                    val cached = searchToolCache[server.id]
                    if (cached != null && now - cached.first < TOOLS_TTL_MS && cached.second != null) 0 else 1
                }
            )
        )
        var searchTasks = if (known != null) 1 else 0
        val limit = McpAspectPolicy.searchTaskLimit(aspects, MAX_SEARCH_TASKS)
        for (server in ordered) {
            if (searchTasks >= limit) break
            start(server.id) { searchServer(prefs, server, q) }
            searchTasks++
        }
    }

    /** أخطاء الاتصال/المهلة تُبرَّد؛ أما رفض الخادم لطلب بعينه (لا نتائج) فلا يعطّل الخادم. */
    private fun shouldCooldown(e: Throwable): Boolean {
        if (e !is McpException) return true
        val message = e.message.orEmpty()
        return message.contains("انتهت") || message.contains("HTTP 5") || message.contains("HTTP 429")
    }

    /**
     * سقف زمن انتظار جلب tools/list في سياق واحد. بدونه، استدعاء محجوب واحد (خادم لا يرد)
     * يستهلك المهلة الكلية للتأريض كلها ويُسقط بقية الخوادم معه.
     */
    private const val TOOLS_FETCH_TIMEOUT_MS = 6_000L

    /**
     * يُنسّق الجلب لكل خادم على حدة (computeIfAbsent على قفل الخادم نفسه):
     * الخيط الأول يجلب، والباقي ينتظر النتيجة بدل إرسال tools/list متوازية ومتكررة إلى الخادم نفسه.
     */
    private fun tools(prefs: SharedPreferences, server: McpServer): JSONArray {
        val now = System.currentTimeMillis()
        val cached = toolsCache[server.id]
        if (cached != null && now - cached.first < TOOLS_TTL_MS) return cached.second
        val lock = initLocks.computeIfAbsent(server.id) { Any() }
        val fresh = runBlocking {
            withTimeoutOrNull(TOOLS_FETCH_TIMEOUT_MS) {
                synchronized(lock) {
                    val recheck = toolsCache[server.id]
                    if (recheck != null && System.currentTimeMillis() - recheck.first < TOOLS_TTL_MS) {
                        return@synchronized recheck.second
                    }
                    val fetched = McpClient.listTools(prefs, server.id)
                    toolsCache[server.id] = System.currentTimeMillis() to fetched
                    fetched
                }
            }
        } ?: throw McpException("انتهت مهلة جلب أدوات الخادم ${server.id}")
        // إصلاح الاعتماد البارد: الجلب هنا يغذّي فهرس الأدوات نفسه، فتعمل بوابة القراءة فقط
        // وحتى الإحماء الخلفي يفشل، ويُلغى جلب tools/list المزدوج بين الفهرس والتأريض.
        McpToolIndex.update(server.id, fresh)
        return fresh
    }

    private fun findTool(tools: JSONArray, name: Regex): JSONObject? {
        for (i in 0 until tools.length()) {
            val tool = tools.optJSONObject(i) ?: continue
            if (name.containsMatchIn(tool.optString("name"))) return tool
        }
        return null
    }

    /** قراءة فقط: معلنة readOnly في الفهرس، أو اسم بحث صريح. لا استدعاء لأي أداة قد تعدّل. */
    private fun allowed(serverId: String, tool: JSONObject): Boolean {
        val name = tool.optString("name")
        return McpToolIndex.isReadOnly(serverId, name) || SEARCH_SAFE.containsMatchIn(name)
    }

    /**
     * أدوات البحث الصالحة في خادم ما: اسم يوحي بالبحث/السؤال ومسموحة ببوابة القراءة فقط.
     * تستخدم في المسار المعروف وخادم الكشف التلقائي على حد سواء.
     */
    internal fun searchTools(serverId: String, tools: JSONArray): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        for (i in 0 until tools.length()) {
            val tool = tools.optJSONObject(i) ?: continue
            if (!SEARCH_NAME.containsMatchIn(tool.optString("name"))) continue
            if (!allowed(serverId, tool)) continue
            out += tool
        }
        return out
    }

    /**
     * أسماء وسائط البحث الشائعة عند الخوادم (مطبَّعة): query/q/question/topic/keywords،
     * وsearch_phrase عند AWS Knowledge. كلها تأخذ نص السؤال نفسه.
     */
    internal fun searchValues(q: String): Map<String, String> = mapOf(
        "query" to q, "q" to q, "searchquery" to q, "searchphrase" to q,
        "question" to q, "topic" to q, "keywords" to q
    )

    private fun context7(prefs: SharedPreferences, server: McpServer, q: String, lib: String): WebSource? {
        val tools = tools(prefs, server)
        val resolve = findTool(tools, Regex("resolve.*library", RegexOption.IGNORE_CASE)) ?: return null
        val docs = findTool(tools, Regex("(library[-_]docs|query[-_]docs)", RegexOption.IGNORE_CASE)) ?: return null
        if (!allowed(server.id, resolve) || !allowed(server.id, docs)) return null
        val resolveArgs = buildArgs(resolve, mapOf("libraryname" to lib, "query" to q)) ?: return null
        val resolved = McpClient.callTool(prefs, server.id, resolve.optString("name"), resolveArgs)
        val id = parseLibraryId(resolved) ?: return null
        val docsArgs = buildArgs(
            docs,
            mapOf(
                "libraryid" to id,
                "context7compatiblelibraryid" to id,
                "query" to q,
                "topic" to q
            )
        ) ?: return null
        val text = McpClient.callTool(prefs, server.id, docs.optString("name"), docsArgs)
        return toSource("Context7 — $id", "https://context7.com$id", text, q)
    }

    private fun deepwiki(prefs: SharedPreferences, server: McpServer, q: String, repo: String): WebSource? {
        val tools = tools(prefs, server)
        val ask = findTool(tools, Regex("ask[-_]question", RegexOption.IGNORE_CASE)) ?: return null
        if (!allowed(server.id, ask)) return null
        val args = buildArgs(ask, mapOf("reponame" to repo, "question" to q, "query" to q)) ?: return null
        val text = McpClient.callTool(prefs, server.id, ask.optString("name"), args)
        return toSource("DeepWiki — $repo", "https://deepwiki.com/$repo", text, q)
    }

    private fun searchServer(prefs: SharedPreferences, server: McpServer, q: String): WebSource? {
        val tools = tools(prefs, server)
        for (tool in searchTools(server.id, tools)) {
            val args = buildArgs(tool, searchValues(q)) ?: continue
            val name = tool.optString("name")
            val text = McpClient.callTool(prefs, server.id, name, args)
            val source = toSource("${server.name} — $name", originOf(server), text, q)
            searchToolCache[server.id] = System.currentTimeMillis() to name
            return source
        }
        // نتيجة سلبية مؤقتة: لا أدوات بحث هنا، فلا نُعاد فحص هذا الخادم في كل سؤال.
        searchToolCache[server.id] = System.currentTimeMillis() to null
        return null
    }

    private fun originOf(server: McpServer): String =
        ORIGINS[server.id] ?: runCatching {
            val uri = URI(server.url.trim())
            uri.scheme + "://" + uri.host
        }.getOrDefault(server.url)

    private fun toSource(title: String, url: String, text: String, q: String): WebSource? {
        val clean = text.trim()
        if (clean.length < 40) return null
        val excerpt = LocalRag.select(clean, q, EXCERPT_CHARS).trim()
        if (excerpt.isBlank()) return null
        return WebSource(title.take(120), url, excerpt, origin = "mcp")
    }

    // ───── المساعدة التلقائية: القراءة والاستدعاء المعرفي (لكل المزودات، بلا حاجة لكلمة «ابحث») ─────

    private val URL_IN_TEXT = Regex("https?://[^\\s)\\]>\"'«»،]+")
    /** روابط تتولاها مسارات أخرى (GitHub/Drive/يوتيوب) فلا تُقرأ عبر خادم الجلب. */
    private val OWN_HANDLED_URL = Regex("(github\\.com|raw\\.githubusercontent\\.com|drive\\.google\\.com|docs\\.google\\.com|youtu\\.be|youtube\\.com)", RegexOption.IGNORE_CASE)
    private val FETCH_TOOL = Regex("(^|[-_])(fetch|read[-_]?url|get[-_]?url|scrape)([-_]|$)", RegexOption.IGNORE_CASE)
    private val RECALL_TOOL = Regex("(search[-_]?nodes|search[-_]?memor|recall)", RegexOption.IGNORE_CASE)
    private const val ASSIST_TIMEOUT_MS = 12_000L
    private const val PAGE_EXCERPT_CHARS = 3_500
    private const val MAX_PAGES = 2
    private const val MIN_RECALL_CHARS = 14

    /** روابط الرسالة التي يصلح قراءتها بخادم الجلب (حتى MAX_PAGES، بلا تكرار). */
    internal fun readableUrls(text: String): List<String> =
        URL_IN_TEXT.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '؟') }
            .filter { !OWN_HANDLED_URL.containsMatchIn(it) }.distinct().take(MAX_PAGES).toList()

    /** خوادم الجلب المرشّحة: المعروفة بالمعرّف أو بالاسم، دون فحص كل الخوادم. */
    private fun isFetchServer(s: McpServer): Boolean =
        s.id.lowercase(Locale.ROOT).let { it == "fetch" || it == "fetch-node" || it.contains("fetch") }

    private fun isMemoryServer(s: McpServer): Boolean = s.id.lowercase(Locale.ROOT) == "memory"

    /**
     * مصادر مساعدة تلقائية لكل المزودات (ويب وAPI)، مستقلة عن «البحث بالويب»:
     *  - قراءة: كل رابط في رسالة المستخدم يُجلب عبر خادم الجلب (إن وُجد مفعّلاً) فيصل المزود محتوى الصفحة فعلاً.
     *  - استدعاء معرفي: خادم الذاكرة (search_nodes) يُسأل بنص الرسالة فيصل المزود ما حُفظ سابقاً (includeRecall).
     * قراءة فقط ببوابة allowed؛ نص الرسالة وحده يُرسل؛ مهلة كلية ASSIST_TIMEOUT_MS وتبريد للخادم المتعثر.
     */
    suspend fun assist(query: String, includeRecall: Boolean): List<WebSource> {
        val prefs = prefsRef ?: return emptyList()
        if (!prefs.getBoolean(PREF_ENABLED, true)) return emptyList()
        val q = query.trim()
        if (q.length < 4) return emptyList()
        val now = System.currentTimeMillis()
        val servers = runCatching { McpClient.servers(prefs) }.getOrDefault(emptyList())
            .filter { it.enabled && now - (cooldown[it.id] ?: 0L) > COOLDOWN_MS }
        if (servers.isEmpty()) return emptyList()
        val tasks = mutableListOf<Task>()
        fun start(id: String, block: () -> WebSource?) {
            tasks += Task(id, scope.async {
                runCatching(block).getOrElse { e ->
                    if (shouldCooldown(e)) cooldown[id] = System.currentTimeMillis()
                    null
                }
            })
        }
        val fetchServer = servers.firstOrNull { isFetchServer(it) }
        if (fetchServer != null) {
            for (url in readableUrls(q)) start(fetchServer.id) { readPage(prefs, fetchServer, url, q) }
        }
        val memoryServer = servers.firstOrNull { isMemoryServer(it) }
        if (includeRecall && memoryServer != null && q.length >= MIN_RECALL_CHARS) {
            start(memoryServer.id) { recall(prefs, memoryServer, q) }
        }
        if (tasks.isEmpty()) return emptyList()
        val deadline = System.currentTimeMillis() + ASSIST_TIMEOUT_MS
        val out = mutableListOf<WebSource>()
        for (task in tasks) {
            val left = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
            val value = withTimeoutOrNull(left) { task.deferred.await() }
            if (value != null) out += value
            else if (!task.deferred.isCompleted) {
                cooldown[task.serverId] = System.currentTimeMillis()
                task.deferred.cancel()
            }
        }
        lastAssist = if (out.isEmpty()) "بلا نتائج" else out.joinToString(" · ") { it.title.substringBefore(" — ") }
        return out
    }

    @Volatile
    private var lastAssist: String? = null

    /** آخر مساعدة تلقائية (قراءة/ذاكرة) للعرض في «مدير الأدوات». */
    fun assistStatusLine(): String? = lastAssist

    private fun readPage(prefs: SharedPreferences, server: McpServer, url: String, q: String): WebSource? {
        val tool = findTool(tools(prefs, server), FETCH_TOOL) ?: return null
        if (!allowed(server.id, tool)) return null
        val args = buildArgs(tool, mapOf("url" to url, "uri" to url)) ?: return null
        val text = McpClient.callTool(prefs, server.id, tool.optString("name"), args).trim()
        if (text.length < 40) return null
        val excerpt = LocalRag.select(text, q, PAGE_EXCERPT_CHARS).trim().ifBlank { text.take(PAGE_EXCERPT_CHARS) }
        return WebSource("قراءة الرابط — " + url.removePrefix("https://").removePrefix("http://").take(80), url, excerpt, origin = "mcp")
    }

    private fun recall(prefs: SharedPreferences, server: McpServer, q: String): WebSource? {
        val tool = findTool(tools(prefs, server), RECALL_TOOL) ?: return null
        if (!allowed(server.id, tool)) return null
        val args = buildArgs(tool, searchValues(q)) ?: return null
        val text = McpClient.callTool(prefs, server.id, tool.optString("name"), args)
        return toSource("ذاكرة المعرفة — ${server.name}", originOf(server), text, q)
    }

    /**
     * يبني وسائط الأداة من قيم مسمّاة (مفاتيح مطبَّعة بلا شرطات ولا حروف كبيرة) حسب مخطط الأداة الفعلي.
     * null إن بقيت وسيطة إلزامية بلا قيمة (فلا نرسل استدعاءً ناقصاً).
     */
    internal fun buildArgs(tool: JSONObject, values: Map<String, String>): JSONObject? {
        val props = tool.optJSONObject("inputSchema")?.optJSONObject("properties")
        val args = JSONObject()
        if (props != null) {
            val keys = props.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = values[normKey(key)] ?: continue
                args.put(key, value)
            }
        }
        return if (McpToolIndex.requiredOf(tool).all { args.has(it) }) args else null
    }

    internal fun normKey(key: String): String =
        key.lowercase(Locale.ROOT).replace("_", "").replace("-", "")

    /** معرّف مكتبة Context7 من ناتج resolve-library-id (مثل /vercel/next.js). */
    internal fun parseLibraryId(text: String): String? {
        Regex("(?i)library id:\\s*(/[A-Za-z0-9_.~-]+/[A-Za-z0-9_.~-]+(?:/[A-Za-z0-9_.~-]+)?)")
            .find(text)?.let { return it.groupValues[1] }
        return Regex("(?m)^\\s*[-*]?\\s*(/[A-Za-z0-9_.~-]+/[A-Za-z0-9_.~-]+)")
            .find(text)?.groupValues?.get(1)
    }

    /** اسم مكتبة معروفة (أو حزمة بصيغة next.js / react-native) داخل السؤال، وإلا null. */
    internal fun libraryName(text: String): String? {
        val tokens = WORD.findAll(text)
            .map { it.value.trimEnd('.', '-', '_') }
            .filter { it.length >= 3 }
            .toList()
        tokens.firstOrNull { it.lowercase(Locale.ROOT) in KNOWN_LIBS }?.let {
            val lower = it.lowercase(Locale.ROOT)
            return ALIASES[lower] ?: it
        }
        // أرقام الإصدارات وعناوين IP (3.12 / 1.2.3) ليست مكتبات: يلزم حرف واحد على الأقل.
        return tokens.firstOrNull {
            PACKAGE_LIKE.matches(it) && it.any { c -> c.isLetter() } && !FILE_EXT.containsMatchIn(it)
        }
    }

    /** مستودع GitHub مذكور صراحة (رابط أو owner/repo) لسؤال DeepWiki. */
    internal fun repoRef(text: String): String? {
        Regex("github\\.com/([A-Za-z0-9-]{1,39})/([A-Za-z0-9._-]{1,100})").find(text)?.let { m ->
            val repo = m.groupValues[2].removeSuffix(".git").trimEnd('.')
            if (repo.isNotBlank()) return m.groupValues[1] + "/" + repo
        }
        for (raw in text.split(Regex("\\s+"))) {
            val token = raw.trim('(', ')', ',', '؟', '?', '.', '،', ':', ';', '"', '\'', '«', '»')
            if (!REPO_TOKEN.matches(token)) continue
            if (token.lowercase(Locale.ROOT) in NOT_REPOS) continue
            if (token.substringBefore('/').lowercase(Locale.ROOT) in NOT_OWNERS) continue
            if (FILE_EXT.containsMatchIn(token)) continue
            return token
        }
        return null
    }
}
