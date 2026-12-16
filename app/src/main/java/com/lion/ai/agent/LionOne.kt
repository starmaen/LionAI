package com.lion.ai.agent
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap
import com.lion.ai.core.LionEngine
import com.lion.ai.core.LionLearn
import com.lion.ai.knowledge.LionFacts
import com.lion.ai.data.ContextHolder
import com.lion.ai.data.ImageAttachment
import com.lion.ai.data.SecurePrefs
import com.lion.ai.providers.ChatTurn
import com.lion.ai.providers.LLM_OPENAI_MAX_TOKENS
import com.lion.ai.providers.LLM_SYSTEM_PROMPT
import com.lion.ai.providers.LionContext
import com.lion.ai.providers.LionExperience
import com.lion.ai.providers.LlmClient
import com.lion.ai.providers.callOpenAiCompatible
import com.lion.ai.providers.callOpenAiTools
import com.lion.ai.tools.McpToolIndex
import com.lion.ai.web.WebGateway

/**
 * Lion-1 («الأسد»): مزود مدمج يعتمد على نفسه أولاً.
 *
 * ترتيب المسارات (كل مسار يحمل مفتاحه الخاص حتى لا تتكرر الانتظارات):
 *   1) **المحرّك المدمج** — llama.cpp (llama-server) داخل بيئة Alpine/proot التي يملكها التطبيق،
 *      على 127.0.0.1:44045، بنموذج GGUF منزَّل في مساحة العمل. يعمل بلا إنترنت وبلا أي مفتاح،
 *      ويدعم tools الأصلية (function calling) فيستعمل أدوات التطبيق مباشرة.
 *   2) **رابط المستخدم** (Base URL في الإعدادات) — نموذجك المضبوط على خادمك.
 *   3) **الخادم المحلي 44045** — إن شغّلت llama.cpp بنفسك على الجهاز/الشبكة دون تفعيل المحرّك.
 *   4) **البوابة الخارجية** — آخر مسار احتياطي فقط (يبقى معطّلاً ما لم يفعّله المستخدم).
 *
 * الهوية وتعليمات المهام تُحقنان في التطبيق، فلا تعتمد على إصدار البوابة.
 * آخر مسار نجح يُجرَّب أولاً، والمسار الفاشل يُتجاوز 60 ثانية.
 */
internal object LionOne {
    const val ID = "lion1"
    @Volatile var warmed: Boolean = false
    private val expInstance: LionExperience by lazy { LionLearn.experienceStore() }
    fun experience(): LionExperience = expInstance
    const val LOCAL_URL = "http://127.0.0.1:44045/v1/chat/completions"
    private const val COOLDOWN_MS = 60_000L

    /** مسار = وجهة استدعاء واحدة. key ثابت للتمييز بين المسارات المتشابهة في الرابط. */
    class Route(val key: String, val url: String, val token: String, val model: String, val label: String)

    enum class Task(val temp: Double, val prompt: String) {
        CODE(0.2, "المهمة: برمجة (دور المبرمج). افهم المطلوب ثم أعطِ كوداً كاملاً يعمل داخل كتل كود مع تسمية اللغة (```python مثلاً) ودون اختصار بـ«...»، ثم شرحاً موجزاً وطريقة التشغيل. إن استندت إلى مصادر مرفقة فاذكر رقمها."),
        RESEARCH(0.3, "المهمة: بحث (دور الباحث). أجب اعتماداً على المصادر المرفقة عند وجودها واذكر رقم المصدر مثل [1]؛ وإن لم تكفِ فقل صراحة ما لم تجده ولا تخترع معلومة أو رابطاً."),
        TEACH(0.4, "المهمة: تعليم. اشرح خطوة بخطوة بمثال عملي ثم اقترح تمريناً صغيراً."),
        WRITE(0.8, "المهمة: كتابة. اكتب نصاً سليماً ومنظماً يناسب الغرض."),
        REASON(0.3, "المهمة: تحليل (دور المحلل). اذكر الافتراضات، فكّر بخطوات واضحة، قارن الخيارات بمعايير محددة، ثم قدّم خلاصة وتوصية."),
        TRANSLATE(0.2, "المهمة: ترجمة. ترجم بدقة وبأسلوب طبيعي دون إضافات."),
        SUMMARY(0.3, "المهمة: تلخيص. لخّص النقاط الجوهرية فقط."),
        GENERAL(0.6, "المهمة: محادثة عامة. كن ودوداً ومباشراً.")
    }

    private const val IDENTITY =
        "الهوية: أنت «أسد» (Lion-1)، مساعد ذكاء اصطناعي عربي متعدد المهام من Star Syria. " +
            "أنت تعمل داخل التطبيق نفسه على جهاز المستخدم. " +
            "لا تذكر اسم أي مزود أو نموذج خلفي؛ إن سُئلت عن هويتك فأنت Lion-1 من Star Syria."

    /** أسماء النماذج الظاهرة في التطبيق (النموذج الخلفي يُحدَّد بالمسار لا بالمستخدم). */
    val MODELS = listOf("lion-1") + Task.values().map { "lion-1-" + it.name.lowercase() }

    fun task(model: String, message: String): Task {
        val forced = model.trim().lowercase().removePrefix("lion-1").removePrefix("-")
        Task.values().firstOrNull { it.name.lowercase() == forced }?.let { return it }
        val t = message.lowercase()
        fun has(vararg k: String) = k.any { t.contains(it) }
        return when {
            has("```", "كود", "برمج", "خطأ", "error", "function", "kotlin", "python", "gradle", "bug") -> Task.CODE
            has("ابحث", "مصادر", "توثيق", "documentation", "latest version", "آخر إصدار", "آخر اصدار", "search for") -> Task.RESEARCH
            has("اشرح", "علمني", "تعلم", "explain", "teach") -> Task.TEACH
            has("ترجم", "translate") -> Task.TRANSLATE
            has("لخص", "تلخيص", "summar") -> Task.SUMMARY
            has("اكتب", "صغ", "رسالة", "مقال", "write", "email") -> Task.WRITE
            has("حلل", "قارن", "لماذا", "احسب", "analy", "why") -> Task.REASON
            else -> Task.GENERAL
        }
    }

    /**
     * يضيف الهوية دائماً. وصف المهمة يُضاف فقط للمحادثة العادية؛ تعليمات الوكيل/العناوين/الصور
     * تبقى كما هي حتى لا نكسر بروتوكول الأدوات.
     */
    fun systemFor(base: String, task: Task): String =
        if (base == LLM_SYSTEM_PROMPT) "$base\n\n$IDENTITY\n${task.prompt}" else "$base\n\n$IDENTITY"

    private val badUntil = ConcurrentHashMap<String, Long>()
    @Volatile private var lastGood: String? = null

    /**
     * بناء المسارات بترتيب الأولوية. دالة صرفة (تعتمد على حالة المحرّك والمسجَّل فقط)
     * لتكون قابلة للاختبار على JVM.
     */
    fun buildRoutes(
        userUrl: String,
        gateways: List<Route>,
        engineAvailable: Boolean
    ): List<Route> {
        val out = mutableListOf<Route>()
        if (engineAvailable) {
            out += Route("engine", LionEngine.CHAT_URL, "", "lion-1", "المحرّك المدمج")
        }
        val custom = userUrl.trim()
        if (custom.isNotEmpty() && LlmClient.isSafeEndpoint(LlmClient.normalizeCustomUrl(custom))) {
            out += Route("user", LlmClient.normalizeCustomUrl(custom), "", "lion-1", "خادمك")
        }
        // خادم llama.cpp الذي يشغّله المستخدم بنفسه على 44045 (قبل تفعيل المحرّك أو بدلاً منه).
        if (out.none { it.url == LOCAL_URL }) {
            out += Route("local", LOCAL_URL, "", "auto", "خادم محلي")
        }
        out += gateways
        return out
    }

    fun routes(userKey: String): List<Route> {
        val gateways = mutableListOf<Route>()
        val relays = WebGateway.relays()
        if (relays.isNotEmpty()) {
            relays.forEach { gateways += Route("gw:" + it.url, WebGateway.chatUrl(it.url), it.token, "auto", it.name) }
        } else {
            val cfg = WebGateway.current()
            val url = cfg.url.ifBlank { WebGateway.DEFAULT_URL }
            gateways += Route("gw:$url", WebGateway.chatUrl(url), cfg.token, "auto", "البوابة")
        }
        // المحرّك يُدرَج في المسارات إذا كان يعمل أو جاهزاً للتشغيل (يبدأ عند أول طلب).
        val engine = LionEngine.isRunning() ||
            (LionEngine.phase == LionEngine.Phase.READY) ||
            (LionEngine.phase == LionEngine.Phase.STARTING)
        val built = buildRoutes(LlmClient.endpointOverrides[ID].orEmpty(), gateways, engine)
        // مفتاح المستخدم يُستخدم لمسار البوابة إن لم يكن للخادم مفتاح مسجَّل.
        val withKey = built.map {
            if (it.key.startsWith("gw:") && it.token.isBlank() && userKey.isNotBlank())
                Route(it.key, it.url, userKey, it.model, it.label) else it
        }
        val ordered = order(withKey)
        return if (offlineFirst) ordered else preferRemote(ordered)
    }

    /**
     * وضع «أولاً بلا إنترنت»: يُبقي المحرّك المحلي في الصدارة (للاستخدام دون شبكة).
     * الافتراضي true اتساقاً مع هوية Lion-1 في ترويسة الملف: يعتمد على نفسه أولاً
     * والمسارات البعيدة احتياط، والتعلم من التجربة (LionExperience) يصحّح الاختيار لاحقاً.
     * إيقافه يقلب الترتيب: مزودات البوابة بمفتاح أولاً والمحرّك المحلي احتياطاً.
     */
    @Volatile var offlineFirst: Boolean = true

    /**
     * هل تسبق مزوداتُك القوية (البوابة بمفتاح ثم «العقل» = مزوداتك المضبوطة) المحرّك المحلي؟
     * مرتبط بـ [offlineFirst]: يعكسه — فيصير false افتراضياً (وضع أولاً بلا إنترنت)،
     * ويصير true حين يُوقف المستخدم ذلك الوضع فيُقدَّم البعيد. يحكم كذلك مسار الأدوات وميزانية التعليمات.
     */
    fun remoteFirstActive(userKey: String = ""): Boolean = !offlineFirst

    /**
     * يقدّم مسارات البوابة السليمة (غير المتجاوَزة مؤقتاً) على المحلية، ويحفظ الترتيب النسبي فيما عداها.
     * دالة صرفة لتُختبر على JVM.
     */
    internal fun preferRemote(ordered: List<Route>, nowMs: Long = System.currentTimeMillis()): List<Route> {
        fun remoteOk(r: Route) = r.key.startsWith("gw:") && r.token.isNotBlank() && (badUntil[r.key] ?: 0L) <= nowMs
        return ordered.filter(::remoteOk) + ordered.filterNot(::remoteOk)
    }

    /** آخر ناجح أولاً، ثم الباقي؛ المتجاوَز مؤقتاً يُؤخَّر إلى النهاية بدل حذفه. */
    internal fun order(routes: List<Route>): List<Route> {
        val now = System.currentTimeMillis()
        val (ok, cooling) = routes.partition { (badUntil[it.key] ?: 0L) <= now }
        val first = ok.sortedBy { if (it.key == lastGood) 0 else 1 }
        return first + cooling
    }

    /** فحص سريع (0.5ث) لمنفذ محلي: المرفوض يُتجاوز فوراً دون إعادة محاولات الشبكة البطيئة. */
    fun reachable(url: String): Boolean = try {
        val u = java.net.URI(url)
        java.net.Socket().use { it.connect(java.net.InetSocketAddress(u.host, if (u.port > 0) u.port else 80), 500); true }
    } catch (e: Exception) { false }

    /** يضغط التاريخ ضمن سياق المحرّك المدمج (نموذج صغير على الجهاز) مع ملخص لما حُذف. */
    fun fitHistory(history: List<ChatTurn>, system: String, message: String): List<ChatTurn> = runCatching {
        val ctx = ContextHolder.peek()?.let { LionEngine.ctx(SecurePrefs.get(it)) } ?: LionEngine.DEFAULT_CTX
        LionContext.fit(history, LionContext.historyBudget(ctx, system, message, 0))
    }.getOrDefault(history)

        /**
     * كتلة أدوات MCP الحقيقية (الخوادم المفعّلة + أسماء أدواتها + وسائطها الإلزامية) تُحقن في
     * تعليمات طلب النموذج، فيعرف الوكيل ما هو متاح فعلاً ويستدعي mcp_call بوسائط صحيحة من أول محاولة
     * بدل التخمين أو استهلاك جولة كاملة على mcp_list_tools. فارغة إن لم يوجد خادم مفعّل.
     */
    fun mcpBlock(systemPrompt: String, question: String = ""): String {
        // تعليمات الوكيل تحمل كتلة MCP أصلاً (AiTools) — لا نكررها في السياق.
        // (يُقبل العنوانان القديم والجديد: LION-MCP-DOMAINS غيّر نص العنوان إلى «المختصة بهذا الطلب».)
        if (systemPrompt.contains("خوادم MCP المتصلة") || systemPrompt.contains("خوادم MCP المختصة")) return ""
        val prefs = ContextHolder.peek()?.let { SecurePrefs.get(it) } ?: return ""
        // السؤال يُمرَّر ليُحقن خادم مجاله وحده بدل كل الخوادم المفعّلة.
        return runCatching { com.lion.ai.tools.McpToolIndex.promptBlock(prefs, question) }.getOrDefault("")
    }

    /**
     * حقائق المشروع للنموذج المحلي فقط. السحابي يعرف المشروع من السياق أو الأدوات؛ وحقن تفاصيل
     * داخلية في طلب خارجي تسريب لا فائدة منه. الشرط: يوجد مسار محلي/مدمج في القائمة.
     */
    fun factsBlock(question: String = ""): String =
        if (question.isNotBlank() && !projectIntent(question)) ""
        else LionFacts.promptBlock(routes("").any { it.key == "engine" || it.key == "local" })

    private val PROJECT_WORDS = Regex(
        "(lion|اسد|أسد|المشروع|التطبيق|مستودع|repo|github|workflow|\\bci\\b|gradle|detekt|build|بناء|mcp|termux|مزود|provider|" +
            "gateway|بوابه|بوابة|المحرك|المحرّك|apk|kotlin|كود|برمج|ملف|خطأ|error|bug)",
        RegexOption.IGNORE_CASE
    )

    /** هل السؤال عن المشروع/البرمجة؟ وإلا فحقائق المشروع ومقاطع الكود لا علاقة لها وتضلّل الإجابة. */
    internal fun projectIntent(question: String): Boolean = PROJECT_WORDS.containsMatchIn(question)

    /** تعليمات مضغوطة للنموذج المحلي الصغير: بلا دليل الإيموجي والوسائط (آلاف الرموز من نافذة 4–8k). */
    private const val COMPACT_BASE =
        "أنت مساعد عربي ذكي. أجب بالعربية الفصحى المبسطة مباشرة عن سؤال المستخدم فقط، بدقة وإيجاز، " +
            "ولا تخترع معلومات؛ إن لم تعرف فقل ذلك. الكود داخل كتل Markdown مع اسم اللغة."

    fun systemForLocal(base: String, task: Task): String =
        if (base == LLM_SYSTEM_PROMPT) "$COMPACT_BASE\n\n$IDENTITY\n${task.prompt}" else "$base\n\n$IDENTITY"

    /** رد المحرّك المحلي الذي لا يصلح: فارغ، صدى للسؤال، تكرار مفرط، أو بلا أي صلة بكلمات السؤال. */
    internal fun weakReply(reply: String, question: String): Boolean {
        val r = reply.trim()
        if (r.length < 2) return true
        if (r == question.trim()) return true
        val words = r.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size >= 20 && words.toSet().size.toDouble() / words.size < 0.35) return true
        val q = com.lion.ai.knowledge.KbRank.terms(question)
        if (q.size >= 2 && words.size >= 15) {
            val body = com.lion.ai.knowledge.KbRank.tokens(r).toSet()
            if (q.none { it in body }) return true
        }
        return false
    }

    /**
     * مقاطع مساحة العمل ذات الصلة بالسؤال (path:line + أسطر). تُمرَّر للمحرّك المحلي فقط:
     * النموذج 1.5B لا يستطيع حمل ملف كامل في 4096 رمز، فيقتبس من مقتطفات مختارة بدل التخمين.
     * محسوبة على المسار المحلي وحده حتى لا نضيف زمن استرجاع لطلبات البوابة.
     */
    fun retrievalBlock(question: String): String = runCatching {
        if (!projectIntent(question)) return ""
        if (!routes("").any { it.key == "engine" || it.key == "local" }) return ""
        com.lion.ai.knowledge.ProjectIndex.contextFor(question)
    }.getOrDefault("")

    fun markGood(r: Route) { lastGood = r.key; badUntil.remove(r.key) }
    fun markBad(r: Route) { badUntil[r.key] = System.currentTimeMillis() + COOLDOWN_MS; if (lastGood == r.key) lastGood = null }

    /** ردود فشل لا تبدأ برمز ⚠️ (403/مفتاح/صفحة HTML) يجب ألا تُعدّ نجاحاً. */
    fun badReply(r: String): Boolean =
        r.startsWith("المفتاح غير صالح") || r.startsWith("توكن Hugging Face") ||
            r.contains("<html", ignoreCase = true) || r.contains("Error 403")

    internal fun resetHealth() { badUntil.clear(); lastGood = null }
}

/**
 * المسار النصي: يجرّب المسارات بالترتيب، ويشغّل المحرّك المدمج عند الحاجة.
 * إن فشل كل شيء تُعاد رسالة واحدة تشرح ما ينقص فعلياً (لا خطأ شبكة غامض).
 */
internal fun LlmClient.callLionOne(
    message: String,
    apiKey: String,
    model: String,
    history: List<ChatTurn>,
    image: ImageAttachment?,
    systemPrompt: String
): String {
    val task = LionOne.task(model, message)
    // محادثة عادية (لا بروتوكول أدوات): فقط فيها نبحث حياً ونفحص الكود ونصعّد الصعب.
    val plainChat = systemPrompt == LLM_SYSTEM_PROMPT
    // الباحث: قاعدة المعرفة المحلية أولاً، ثم بحث حيّ بمهلة قصيرة إن لم تغطِّ السؤال.
    val sources = runCatching {
        com.lion.ai.knowledge.LionResearch.block(message, allowLive = plainChat && LionLoop.needsResearch(task, message))
    }.getOrDefault("")
    // معارف تعلّمها Lion-1 من المزودين والمصادر (فارغة إن لم يوجد ما يناسب السؤال).
    val extras = LionLearn.contextFor(message) + LionOne.factsBlock(message) + LionOne.retrievalBlock(message) + sources
    val system = LionOne.systemFor(systemPrompt, task) + extras
    val localSystem = LionOne.systemForLocal(systemPrompt, task) + extras
    fun sysFor(route: LionOne.Route) = if (route.key == "engine" || route.key == "local") localSystem else system
    val errors = mutableListOf<String>()
    var weakKept: String? = null

    /** محاولة مسار واحد من مسارات Lion-1 نفسه. يعيد الرد أو null عند الفشل (ويسجّل السبب). */
    fun attempt(route: LionOne.Route): String? {
        if (route.key == "engine" && !LionEngine.ensureReady()) {
            errors += "المحرّك المدمج: ${LionEngine.lastError.ifBlank { LionEngine.phaseLabel(LionEngine.phase) }}"
            return null
        }
        if (route.url.startsWith("http://") && !route.key.startsWith("engine") && !LionOne.reachable(route.url)) {
            LionOne.markBad(route)
            errors += "${route.label}: غير متاح"
            return null
        }
        val startedAt = System.currentTimeMillis()
        return try {
            val reply = callOpenAiCompatible(
                route.url, route.token, route.model,
                if (route.key == "engine" || route.key == "local") LionOne.fitHistory(history, sysFor(route), message) else history,
                message,
                extraHeaders = if (route.token.isBlank()) emptyMap() else mapOf("X-Api-Key" to route.token),
                maxTokens = LLM_OPENAI_MAX_TOKENS, image = image, systemPrompt = sysFor(route),
                temperature = task.temp
            )
            val isLocal = route.key == "engine" || route.key == "local"
            if (plainChat && isLocal && !isErrorReply(reply) && LionOne.weakReply(reply, message)) {
                // رد محلي ضعيف (فارغ/مكرر/بعيد عن السؤال): لا نعرضه قبل تجربة مزوداتك القوية، ونحتفظ به احتياطاً.
                runCatching { LionOne.experience().recordRoute(route.key, false, System.currentTimeMillis() - startedAt) }
                if (weakKept == null && reply.isNotBlank()) weakKept = reply
                errors += "${route.label}: رد ضعيف الصلة بالسؤال"
                null
            } else if (!isErrorReply(reply) && !LionOne.badReply(reply)) {
                LionOne.markGood(route)
                runCatching { LionOne.experience().recordRoute(route.key, true, System.currentTimeMillis() - startedAt) }
                recordSuccess(LionOne.ID, "lion-1 · ${route.label}")
                reply
            } else {
                runCatching { LionOne.experience().recordRoute(route.key, false, System.currentTimeMillis() - startedAt) }
                LionOne.markBad(route)
                errors += "${route.label}: " + (if (reply.contains("<html", ignoreCase = true)) "المزود الخارجي رفض الطلب (صفحة ويب بدل رد)، تحقق من مفتاحه أو جرّب مزوداً آخر" else reply.take(80))
                null
            }
        } catch (e: Exception) {
            LionOne.markBad(route)
            errors += "${route.label}: ${e.message.orEmpty().take(80)}"
            null
        }
    }

    /** إصلاح رد فشل فحصه على المسار نفسه بتقرير الفاحص الحقيقي (درجة حرارة منخفضة). */
    fun repairOn(route: LionOne.Route, prior: String, report: String): String? = try {
        val turns = history + ChatTurn("user", message) + ChatTurn("assistant", prior)
        val ask = LionLoop.repairPrompt(report)
        val local = route.key == "engine" || route.key == "local"
        val r = callOpenAiCompatible(
            route.url, route.token, route.model,
            if (local) LionOne.fitHistory(turns, sysFor(route), ask) else turns, ask,
            extraHeaders = if (route.token.isBlank()) emptyMap() else mapOf("X-Api-Key" to route.token),
            maxTokens = LLM_OPENAI_MAX_TOKENS, image = null, systemPrompt = sysFor(route), temperature = 0.1
        )
        if (!isErrorReply(r) && !LionOne.badReply(r)) r else null
    } catch (e: Exception) {
        null
    }

    /**
     * الفاحص + المصعِّد: يفحص الكود فعلاً، يصلحه على المسار نفسه حتى جولتين، وإن بقي فاشلاً يصعّده إلى
     * مزوداتك القوية. إجابات المزودات القوية تُحفظ (مع علم التحقق) لتدريب Lion-1 لاحقاً.
     */
    fun finish(reply: String, route: LionOne.Route?, viaBrain: Boolean): String {
        if (!plainChat) return reply
        var current = reply
        var check = LionLoop.verify(current)
        var rounds = 0
        var firstReport = ""
        while (task == LionOne.Task.CODE && check.checked && !check.ok && rounds < 2 && route != null) {
            rounds++
            if (firstReport.isEmpty()) firstReport = check.report
            current = repairOn(route, current, check.report) ?: break
            check = LionLoop.verify(current)
        }
        if (rounds > 0 && check.checked && check.ok) {
            runCatching { com.lion.ai.knowledge.LionLessons.rememberFix(message, firstReport, current) }
        }
        if (task == LionOne.Task.CODE && check.checked && !check.ok && !viaBrain) {
            val ask = message + "\n\n(محاولة محلية فشل فحصها الآلي: " + check.report.take(400) +
                " — أعطِ كوداً سليماً كاملاً)"
            val escalated = callLionBrain(task, ask, history, image, system, errors)
            if (escalated != null) {
                val c2 = LionLoop.verify(escalated)
                LionLoop.teach(message, escalated, task, c2.checked && c2.ok)
                if (LionLoop.codeBlocks(escalated).isEmpty() || (c2.checked && c2.ok)) {
                    runCatching { com.lion.ai.knowledge.LionLessons.rememberQa(message, escalated) }
                }
                return escalated
            }
        }
        val clean = current
        if (task == LionOne.Task.CODE && check.checked) {
            current += if (check.ok) "\n\n✅ اجتاز فحص الصياغة الآلي."
            else "\n\n⚠️ فحص الصياغة الآلي وجد مشكلة لم أتمكن من إصلاحها: " + check.report.take(300)
        }
        if (viaBrain) LionLoop.teach(message, clean, task, check.checked && check.ok)
        // ذاكرة التجربة: لا يُحفظ إلا الناجح (كود بلا فحص ناجح لا يُحفظ).
        if (viaBrain && (LionLoop.codeBlocks(clean).isEmpty() || (check.checked && check.ok))) {
            runCatching { com.lion.ai.knowledge.LionLessons.rememberQa(message, clean) }
        }
        return current
    }

    // الترتيب: ١) بوابة بمفتاح ← ٢) «العقل»: مزوداتك ومفاتيحك المضبوطة في التطبيق (Gemini/Groq/…/جلسات الويب)
    // ← ٣) المحرّك/الخادم المحلي (للعمل دون إنترنت). بلا هذا الدور كان Lion-1 يتوقف تماماً
    // حين لا يكون المحرّك مثبّتاً ولا للبوابة مفتاح، رغم وجود مزودات تعمل في بقية التطبيق.
    val all = LionOne.routes(apiKey)
    val remote = if (LionOne.offlineFirst) emptyList() else
        all.filter { it.key.startsWith("gw:") && it.token.isNotBlank() }
    val local = all.filterNot { it in remote }
    // الطلب الصعب يذهب أولاً إلى مزوداتك القوية حتى في وضع «أولاً بلا إنترنت»، والمحلي احتياط.
    val hard = plainChat && LionLoop.isHard(task, message, history.size)
    // نموذج 1.5B المحلي لا يصلح للأسئلة المعرفية/البرمجية/التحليلية: هذه تذهب لمزوداتك أولاً (3 مسارات كحد أقصى)،
    // والمحلي للمحادثة الخفيفة وللعمل دون إنترنت ولاحتياط الفشل.
    val brainFirst = plainChat && LionOne.offlineFirst &&
        (hard || LionLoop.needsResearch(task, message) ||
            task == LionOne.Task.CODE || task == LionOne.Task.RESEARCH || task == LionOne.Task.REASON)
    if (brainFirst) {
        callLionBrain(task, message, history, image, system, errors, maxRoutes = 3)?.let { return finish(it, null, true) }
    }
    for (r in remote) attempt(r)?.let { return finish(it, r, false) }
    if (!LionOne.offlineFirst) {
        callLionBrain(task, message, history, image, system, errors)?.let { return finish(it, null, true) }
    }
    for (r in local) attempt(r)?.let { return finish(it, r, false) }
    if (LionOne.offlineFirst && !brainFirst) {
        callLionBrain(task, message, history, image, system, errors)?.let { return finish(it, null, true) }
    }
    weakKept?.let { return finish(it, null, false) }
    return "⚠️ Lion-1: تعذّرت كل المسارات.\n" + errors.joinToString("\n") + "\n" +
        LionHint.nextStep()
}

/**
 * «عقل» Lion-1: يفوّض إلى مزوداتك الفعلية بخطة العقل المركزي نفسها (SmartRouter.plan)،
 * فيستفيد من كل مفتاح وجلسة ويب مفعّلة، ويتخطى المبرَّد/الفاشل، ويحافظ على سياق المحادثة.
 * يعيد الرد أو null (والأسباب تُضاف إلى [errors]).
 */
internal fun LlmClient.callLionBrain(
    task: LionOne.Task,
    message: String,
    history: List<ChatTurn>,
    image: ImageAttachment?,
    system: String,
    errors: MutableList<String>,
    maxRoutes: Int = 5
): String? {
    val prefs = runCatching { ContextHolder.peek()?.let { SecurePrefs.get(it) } }.getOrNull() ?: return null
    val kind = when {
        image != null -> TaskKind.VISION
        task == LionOne.Task.CODE -> TaskKind.CODE
        task == LionOne.Task.WRITE -> TaskKind.WRITING
        task == LionOne.Task.REASON -> TaskKind.REASONING
        else -> TaskKind.GENERAL
    }
    val plan = runCatching { SmartRouter.plan(prefs, kind) }.getOrDefault(emptyList())
        .filter { it.provider != LionOne.ID && it.provider != "local_proxy" }
    if (plan.isEmpty()) {
        errors += "المزودات: لا يوجد مزود مفعّل بمفتاح أو جلسة ويب"
        return null
    }
    for (route in plan.take(maxRoutes)) {
        val startedAt = System.currentTimeMillis()
        val reply = try {
            ask(
                message = message,
                apiKey = prefs.getString("api_key_${route.provider}", "").orEmpty(),
                provider = route.provider,
                history = history,
                modelOverride = route.model,
                accountId = prefs.getString("cf_account_id", "").orEmpty(),
                image = image,
                systemPrompt = system,
                via = route.via
            )
        } catch (e: Exception) {
            "⚠️ ${e.message.orEmpty()}"
        }
        if (!isErrorReply(reply) && !LionOne.badReply(reply)) {
            QuotaGuard.clear(route.provider)
            runCatching { LionOne.experience().recordRoute("brain:" + route.provider, true, System.currentTimeMillis() - startedAt) }
            recordSuccess(LionOne.ID, "lion-1 · ${route.provider}")
            return reply
        }
        QuotaGuard.mark(route.provider, QuotaGuard.classify(reply))
        runCatching { LionOne.experience().recordRoute("brain:" + route.provider, false, System.currentTimeMillis() - startedAt) }
        errors += "${route.provider}: " + (if (reply.contains("<html", ignoreCase = true)) "المزود الخارجي رفض الطلب (صفحة ويب بدل رد)، تحقق من مفتاحه أو جرّب مزوداً آخر" else reply.take(80))
    }
    return null
}

/**
 * مسار الأدوات الأصلية (function calling) لمزود lion-1.
 *
 * المحرّك المدمج يدعم `tools` عبر llama-server مباشرة، فالوكيل يستدعي أدوات التطبيق
 * (ملفات/شل/ويب/GitHub…) بدل انتظار بروتوكول نصي. إن لم يدعم المسار الحالي الأدوات
 * نعود لرد نصي عادي، فيكمل ToolAgent ببروتوكول [[TOOL]] كما هو مصمَّم.
 */
internal fun LlmClient.callLionOneTools(
    message: String,
    apiKey: String,
    model: String,
    history: List<ChatTurn>,
    systemPrompt: String,
    tools: JSONArray
): LlmClient.ToolReply {
        val task = LionOne.task(model, message)
    val system = LionOne.systemFor(systemPrompt, task) + LionLearn.contextFor(message) +
        LionOne.factsBlock(message) + LionOne.retrievalBlock(message) + LionOne.mcpBlock(systemPrompt, message) +
        runCatching { com.lion.ai.knowledge.LionResearch.block(message, allowLive = false) }.getOrDefault("")
    // لا نغادر مسار الأدوات عند تفعيل تفضيل المزودات البعيدة: نجرّب الأدوات الأصلية على كل
    // المسارات بالترتيب (البوابة أولاً حين تكون مفضّلة) ونعيد أول رد يحمل tool_calls حقيقية.
    // الرد النصي من مسار لا يدعم الأدوات يُحفظ احتياطاً ولا يقطع المحاولة على المحرّك المحلي.
    var textFallback: String? = null
    for (route in LionOne.routes(apiKey)) {
        // بوابة بلا مفتاح لا معنى لمحاولة الأدوات عليها.
        if (route.key.startsWith("gw:") && route.token.isBlank()) continue
        if (route.key == "engine" && !LionEngine.ensureReady()) {
            continue
        }
        try {
            val turn = callOpenAiTools(
                route.url, route.token, route.model, history, message, system, tools,
                extraHeaders = if (route.token.isBlank()) emptyMap() else mapOf("X-Api-Key" to route.token)
            )
            if (turn.calls.isNotEmpty()) {
                LionOne.markGood(route)
                recordSuccess(LionOne.ID, "lion-1 · ${route.label} · tools")
                return turn
            }
            if (turn.text.isNotBlank() && textFallback == null) {
                LionOne.markGood(route)
                textFallback = turn.text
            }
        } catch (e: Exception) {
            LionOne.markBad(route)
        }
    }
    // مسار بعيد أعاد نصاً بلا tool_calls: نعيده بدل إهدار جولة كاملة على المزود.
    textFallback?.let { return LlmClient.ToolReply(it, emptyList()) }
    // لا مسار دعم الأدوات: نعود للرد النصي (فيحلّله ToolAgent ببروتوكول النص).
    val text = callLionOne(message, apiKey, model, history, null, systemPrompt)
    return LlmClient.ToolReply(text, emptyList())
}

/** رسالة إرشاد واحدة صريحة حسب ما ينقص فعلاً — تُعرض للمستخدم بدل أخطاء الشبكة الغامضة. */
internal object LionHint {
    fun nextStep(): String {
        val phase = LionEngine.phase
        val tail = when (phase) {
            LionEngine.Phase.LINUX_MISSING ->
                "فعّل بيئة Linux من «البيئة المحلية» ثم ثبّت المحرّك من بطاقة Lion-1."
            LionEngine.Phase.SERVER_MISSING ->
                "ثبّت محرّك llama.cpp من بطاقة Lion-1 (زر «تثبيت المحرّك»)."
            LionEngine.Phase.MODEL_MISSING ->
                "نزّل النموذج (GGUF) من بطاقة Lion-1 (زر «تنزيل النموذج»)."
            LionEngine.Phase.READY ->
                "المحرّك جاهز لكنه لم يبدأ: اضغط «تشغيل المحرّك» أو فعّل التشغيل التلقائي."
            LionEngine.Phase.STARTING ->
                "المحرّك يبدأ الآن؛ أعد الإرسال بعد لحظات."
            LionEngine.Phase.RUNNING ->
                "المحرّك يعمل لكنه لم يجب: راجع سجل المحرّك في بطاقة Lion-1."
            LionEngine.Phase.ERROR ->
                "راجع سجل المحرّك في بطاقة Lion-1 (الذاكرة المتاحة قد لا تكفي النموذج المختار)."
        }
        return "👉 الأسرع: $tail\n" +
            "بديل فوري: شغّل نموذجك على خادمك وضع رابطه في «البوابة/Base URL» داخل إعدادات lion-1، " +
            "أو فعّل بوابة الخادم الخارجي كمسار احتياطي."
    }
}
