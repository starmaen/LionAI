package com.lion.ai.tools

import java.util.Locale

/**
 * «صيغة السؤال» (aspect) — تكمّل الفحص التقني العام بمعرفة *ماذا نريد* من خادم MCP.
 *
 * المشكلة التي تحلّها: `McpGrounding` كان يقرر «تقني أم لا» بسؤال واحد ثنائي، ثم يرسل
 * نص رسالة المستخدم كاملاً إلى أول خادم بحث. نتيجةً لذلك:
 *  - سؤال إصلاح خطأ (`fix`) كان يُرسل بكامله مع نص الكود والحشو، فتضيع بصمة الخطأ بين الكلمات
 *    ويعود الخادم بنتائج عامة لا تعالج السبب.
 *  - سؤال بناء/CI كان يُعامل كبحث ويب عام، مع أن المطلوب سجل الفشل لا مقالة تعريفية.
 *  - كل الخوادم كانت مرشّحة بنفس الوزن، فلا تمييز بين خادم توثيق وخادم مراجعة.
 *
 * هذا الكائن نقي (لا Android ولا شبكة) ليكون قابلاً للاختبار مباشرة:
 *  - [detect]: الصيغ المطلوبة من نص السؤال.
 *  - [focusQuery]: سؤال مركّز/دقيق يُرسل للخوادم العامة بدل النص الخام.
 *  - [serves]: هل خادم معروف يخدم هذه الصيغة (فيُقدَّم في الترتيب).
 *  - [budget]: عدد المصادر المناسب لهذه الصيغة.
 */
object McpAspectPolicy {

    private const val MAX_FOCUS_CHARS = 200
    private const val MAX_ERROR_CHARS = 180

    private val FIX = Regex(
        "(خطأ|أخطاء|اخطاء|عطل|يتعطل|لا يعمل|لم يعمل|تعارض|فشل|" +
            "error|exception|traceback|crash|stack ?trace|failed|failure|bug|regression|" +
            "caused by|e/|fatal)",
        RegexOption.IGNORE_CASE
    )

    private val BUILD = Regex(
        "(بناء|ترجمة|يبني|لم يُبن|" +
            "build|rebuild|gradle|compile|compilation|assemble|apk|aab|" +
            "dependenc|تبعية|تبعيات|workflow|\\bci\\b|deploy|نشر|release|keystore|توقيع|" +
            "out of memory|lint|dex|r8|proguard)",
        RegexOption.IGNORE_CASE
    )

    private val REVIEW = Regex(
        "(راجع|مراجعة|أعد النظر|" +
            "review|audit|code ?review|quality|جودة|ثغرة|ثغرات|vulnerab|security|أمان|امان|" +
            "تحقق من الصلاحيات|permission|risky|خطر)",
        RegexOption.IGNORE_CASE
    )

    private val ANALYSIS = Regex(
        "(حلل|تحليل|اشرح|فسّر|فسر|كيف يعمل|لماذا|" +
            "analy[sz]e|analysis|explain|why|how does|architecture|معمارية|بنية|تصميم|design|" +
            "compare|قارن|مقارنة|أداء|اداء|performance|refactor|إعادة هيكلة)",
        RegexOption.IGNORE_CASE
    )

    private val DOCS = Regex(
        "(توثيق|مرجع|دليل|" +
            "docs|documentation|api|reference|guide|version|إصدار|اصدار|" +
            "how to|install|تثبيت|setup|إعداد)",
        RegexOption.IGNORE_CASE
    )

    private val SEARCH = Regex(
        "(ابحث|بحث|أحدث|احدث|آخر|اخر|الآن|حاليا|حالياً|سعر|أسعار|" +
            "search|latest|newest|current|today|news|price|who is|من هو|متى|when)",
        RegexOption.IGNORE_CASE
    )

    /** سطر يحمل بصمة خطأ حقيقية (مجموعة الالتقاط الأولى تُستخرج كسؤال مركّز). */
    private val ERROR_LINE = Regex(
        "(?im)^.*?(?:caused by|exception|error:|failed|failure|fatal|e/\\w+\\s*:|\\.kt:\\d+|\\.java:\\d+).*$"
    )

    /** خوادم معروفة → الصيغ التي تخدمها. ما ليس هنا (خادم مضاف يدوياً) يبقى مرشّحاً عاماً. */
    private val SERVER_ASPECTS: Map<String, Set<McpAspect>> = mapOf(
        "context7" to setOf(McpAspect.DOCS, McpAspect.FIX, McpAspect.ANALYSIS),
        "deepwiki" to setOf(McpAspect.ANALYSIS, McpAspect.REVIEW, McpAspect.FIX),
        "gitmcp" to setOf(McpAspect.ANALYSIS, McpAspect.REVIEW),
        "mslearn" to setOf(McpAspect.DOCS, McpAspect.FIX),
        "aws" to setOf(McpAspect.DOCS, McpAspect.FIX, McpAspect.BUILD),
        "javadocs" to setOf(McpAspect.DOCS, McpAspect.FIX, McpAspect.BUILD),
        "cloudflare" to setOf(McpAspect.DOCS, McpAspect.BUILD),
        "svelte" to setOf(McpAspect.DOCS),
        "tanstack" to setOf(McpAspect.DOCS),
        "sequential-thinking" to setOf(McpAspect.ANALYSIS, McpAspect.REVIEW),
        "memory" to setOf(McpAspect.ANALYSIS, McpAspect.REVIEW),
        "sqlite" to setOf(McpAspect.ANALYSIS),
        "git" to setOf(McpAspect.REVIEW, McpAspect.ANALYSIS),
        "filesystem" to setOf(McpAspect.REVIEW, McpAspect.FIX)
    )

    private val GENERIC_SEARCH = setOf("exa", "tavily", "parallel", "keenable", "jina", "brave")

    /**
     * الصيغ المطلوبة. فارغة تعني «سؤال عادي» — نبقي السلوك السابق (بلا تضييق)
     * حتى لا نُسقط مصادر كانت تُجلب فعلاً.
     */
    fun detect(text: String): Set<McpAspect> {
        if (text.isBlank()) return emptySet()
        val t = text.lowercase(Locale.ROOT)
        val out = LinkedHashSet<McpAspect>()
        if (DOCS.containsMatchIn(t)) out.add(McpAspect.DOCS)
        if (FIX.containsMatchIn(t)) out.add(McpAspect.FIX)
        if (BUILD.containsMatchIn(t)) out.add(McpAspect.BUILD)
        if (REVIEW.containsMatchIn(t)) out.add(McpAspect.REVIEW)
        if (ANALYSIS.containsMatchIn(t)) out.add(McpAspect.ANALYSIS)
        if (SEARCH.containsMatchIn(t)) out.add(McpAspect.SEARCH)
        return out
    }

    /** صيغ خادم معروف (null للخادم المضاف يدوياً: عام بلا تقييد). */
    fun aspectsOf(serverId: String): Set<McpAspect>? =
        SERVER_ASPECTS[serverId.trim().lowercase(Locale.ROOT)]

    /**
     * هل يخدم هذا الخادم إحدى الصيغ المطلوبة؟
     * الخادم المجهول (مضاف يدوياً) يُعتبر خادماً عاماً فيُقبل دائمًا — الكشف التلقائي لا يُقيَّد بمعرّفات.
     */
    fun serves(serverId: String, aspects: Set<McpAspect>): Boolean {
        val id = serverId.trim().lowercase(Locale.ROOT)
        if (aspects.isEmpty()) return true
        if (id in GENERIC_SEARCH) return true
        val known = SERVER_ASPECTS[id] ?: return true
        return known.any { it in aspects }
    }

    /**
     * عدد المصادر المناسب: الإصلاح والبناء يحتاجان مرجعين متقابلين (الخطأ + الحل المعتمد)،
     * وبقية الصيغ تبقى على السقف السابق لئلا يتضخّم الطلب.
     */
    fun budget(aspects: Set<McpAspect>, default: Int = 3): Int = when {
        McpAspect.FIX in aspects || McpAspect.BUILD in aspects -> default + 1
        else -> default
    }

    /** عدد مهام البحث العام: خطأ/بناء يستحق محاولة إضافية لأن دقّة المصدر تحسم الجواب. */
    fun searchTaskLimit(aspects: Set<McpAspect>, base: Int): Int = when {
        McpAspect.FIX in aspects || McpAspect.BUILD in aspects -> base + 1
        else -> base
    }

    /**
     * سؤال مركّز يُرسل للخوادم العامة: عند وجود بصمة خطأ/فشل نُرسلها وحدها
     * (أدقّ بكثير من نص المستخدم كاملاً مع الحشو والكود)، وإلا نُنظّف النص ونقصّه.
     */
    fun focusQuery(text: String, aspects: Set<McpAspect>): String {
        val noFence = text.replace(Regex("```[\\s\\S]*?```"), " ").replace(Regex("\\s+"), " ").trim()
        if (McpAspect.FIX !in aspects && McpAspect.BUILD !in aspects) {
            return noFence.take(MAX_FOCUS_CHARS).trim()
        }
        val signature = ERROR_LINE.find(text)?.value
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(MAX_ERROR_CHARS)
        return when {
            signature != null && signature.length >= 8 -> signature
            else -> noFence.take(MAX_FOCUS_CHARS).trim()
        }
    }

    /** اسم الصيغة بالعربية — لسطر الحالة في «مدير الأدوات» وتشخيص لماذا استُدعي خادم. */
    fun label(aspect: McpAspect): String = when (aspect) {
        McpAspect.DOCS -> "توثيق"
        McpAspect.FIX -> "إصلاح"
        McpAspect.BUILD -> "بناء"
        McpAspect.REVIEW -> "مراجعة"
        McpAspect.ANALYSIS -> "تحليل"
        McpAspect.SEARCH -> "بحث"
    }
}

/** صيغ السؤال التي يخدمها خادم MCP. */
enum class McpAspect { DOCS, FIX, BUILD, REVIEW, ANALYSIS, SEARCH }
