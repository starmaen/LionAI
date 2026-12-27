package com.lion.ai.web

import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.TextNorm
import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.MediaLinks
import com.lion.ai.tools.ToolGroup

/**
 * LION-PATH-SPLIT: فصل ثلاثة مسارات البحث، كل واحد بقنواته وميزانيته.
 *
 * المشكلة التي يحلّها (شكوى المستخدم: «البحث العام بطيء جداً»): مسار السؤال العادي كان يمرّ
 * من نفس مسار الميديا (يوتيوب + مواقع المستخدم + MediaAutoBlock) ومسار المطوّر (خوادم MCP
 * ومصادر GitHub/StackOverflow والقراءة العميقة) معاً، فينتظر أثقلها فيتأخر الجواب دقائق.
 *
 * القاعدة (LION-UNIFIED-SOURCES):
 *  - [ChatMode.GENERAL] ← المسار العام **السريع**: محركات البحث وويكيبيديا وخلاصات الأخبار
 *    **ومواقع المستخدم المفعّلة وخوادم MCP المختصة** في تأريض واحد بميزانية قصيرة، يُنسّقها المزود.
 *  - [ChatMode.MEDIA] ← مسار الميديا: يوتيوب والصور والفيديو والبث ومواقع المستخدم وخوادمها وأدواتها
 *    (MediaAutoBlock وmedia_search…) مع الويب والأخبار والمعلومات الحيّة؛ طلبات التشغيل وحدها
 *    لا تمرّ ببحث الويب.
 *  - [ChatMode.CODE] ← مسار المطوّر: يبقى كاملاً (أدوات وملفات وGit وخوادم MCP ومواقع وقراءة عميقة).
 *
 * كل دالة هنا نقية بلا شبكة ولا أندرويد (قابلة للاختبار): المستدعون في LionApp وAgentGate
 * وToolRunConnectors يقرؤون هذه القرارات من مكان واحد فلا يتفرّق التوجيه بين الشاشات.
 */
object SearchPaths {

    /**
     * رسالة يُلحقها التطبيق برد «عام» حين يكتشف طلب تشغيل: مسار الميديا منفصل، فالانتقال
     * إلى وضعها أنجع من كتلة وسائط ثقيلة تُبطئ كل سؤال عام.
     */
    const val MEDIA_MODE_HINT =
        "💡 هذا طلب تشغيل وسائط، ومسار الميديا منفصل عن المسار العام: انتقل إلى وضع «الميديا» " +
            "(كبسولة 💬 أسفل صندوق الكتابة) لأبحث في يوتيوب ومواقعك عن نتائج قابلة للتشغيل وأشغّلها مباشرة."

    /** هل يُجرى تأريض السؤال في المسار العام السريع؟ */
    fun groundingFast(mode: ChatMode, deep: Boolean): Boolean = mode == ChatMode.GENERAL && !deep

    /** جلب موارد إضافية (مواقع المستخدم + خوادم MCP): في كل المسارات ما عدا المباشر (بلا بحث). */
    fun resourcesGround(mode: ChatMode): Boolean = mode != ChatMode.DIRECT

    /** كتلة الوسائط التلقائية (MediaAutoBlock): مسار الميديا فقط. */
    fun mediaAuto(mode: ChatMode): Boolean = mode == ChatMode.MEDIA

    /**
     * LION-MEDIA-DIRECT: طلب تشغيل وسائط في وضع الميديا يُجاب به نتائج التطبيق نفسه مباشرة
     * (يوتيوب + مواقع المستخدم) — بلا حلقة أدوات ولا انتظار مزوّد. كان الطلب يدخل حلقة
     * ToolAgent (حتى 4 دقائق) مع أن النتائج القابلة للتشغيل كانت تُجلب تلقائياً قبلها.
     */
    fun mediaAnswersDirectly(mode: ChatMode, hasImage: Boolean, prompt: String): Boolean =
        !hasImage && MediaAutoBlock.isPlainPlayCommand(prompt) &&
            (mode == ChatMode.MEDIA || (mode == ChatMode.GENERAL && MediaAutoBlock.asksYouTube(prompt)))

    /**
     * مساعدة MCP التلقائية (قراءة روابط الرسالة + الاسترجاع): تعمل في كل المسارات ما عدا
     * المباشر — رابط صريح في الرسالة، أو عندما يعود البحث فارغاً فيُسأل MCP بدل الاعتذار.
     */
    fun mcpAssist(mode: ChatMode, hasLink: Boolean, searchEmpty: Boolean): Boolean =
        mode != ChatMode.DIRECT && (hasLink || searchEmpty)

    /** أداة web_search/news_search: المسار السريع في الوضع العام (بلا يوتيوب). */
    fun toolSearchFast(mode: ChatMode): Boolean = mode == ChatMode.GENERAL

    /** أداة web_search تستشير مواقع المستخدم وخوادم MCP: كل المسارات ما عدا المباشر. */
    fun toolResources(mode: ChatMode): Boolean = mode != ChatMode.DIRECT

    /**
     * أفعال جلب صفحة صريحة: طلبها يحتاج أداة web_fetch (حلقة أدوات) لا جواباً مباشراً.
     * الصيغ مكتوبة كما يُطبّعها TextNorm.forMatch (أ/إ→ا، بلا تشكيل): «اقرأ» ← «اقرا»، «شغّل» ← «شغل».
     * لا حدّ بعد الفعل كي تُلتقط الصيغ الملتصقة («شغلي/شغله/شغلك»)؛ الحدّ قبله يكفي لمنع
     * التطابق داخل كلمة («مشغول/مُشغل» لا يبدأ فعلاً). الزائد يُرسَل إلى الوكيل — آمن.
     */
    private val FETCH_ACTION = Regex(
        "(?<![\\p{L}])(?:افتح|اقرا|اجلب|احمل|انزل|انسخ|ارسل|اتصل|شغل|اعرض)",
        RegexOption.IGNORE_CASE
    )

    /**
     * طلب صور (توليد/بحث صور): أدواته في مجموعة الويب ويحتاجها المزود فعلياً — لا يُجاب مباشرة.
     * تُفحص على النص الخام كي تلتقط «ولّد/شغّل» مشدّدة قبل أن يزيلها التطبيع.
     */
    private val IMAGE_WORDS = Regex(
        "(?<![\\p{L}])(?:صورة|صور|صوره|صوري|image|photo|picture|ارسم|ارسملي|ولّد|توليد|تصميم|design|logo|poster)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    /**
     * في الوضع العام: طلب البحث الويب الصريح يُجاب مباشرة من التأريض السريع ويُنسّقه المزود
     * من المحركات الأساسية — بلا حلقة أدوات بطيئة. لا يستثناه إلا ما يحتاج تنفيذاً فعلياً:
     * رابط ملصوق، أفعال جلب/تشغيل، طلب صور، مهمة مفتوحة، أو كشفت المحادثة أدوات محلية
     * (ملفات/كود/موصلات…) فتحتاج دور الوكيل.
     *
     * @param groups مجموعات الأدوات الفعلية لهذه المحادثة بعد مرشّح [ContextProfiles].
     */
    fun searchAnswersDirectly(
        mode: ChatMode,
        prompt: String,
        groups: Set<ToolGroup>,
        hasWork: Boolean = false
    ): Boolean {
        if (mode != ChatMode.GENERAL || hasWork) return false
        if (prompt.contains("http") || prompt.contains("```")) return false
        if (!WebGrounding.explicitlyRequested(prompt)) return false
        val norm = TextNorm.forMatch(prompt)
        if (FETCH_ACTION.containsMatchIn(norm)) return false
        if (IMAGE_WORDS.containsMatchIn(prompt)) return false
        // أي مجموعة خارج (الإدارة/الويب/MCP) تعني عملاً محلياً: مكانه حلقة الوكيل.
        return groups.all { it == ToolGroup.META || it == ToolGroup.WEB || it == ToolGroup.MCP }
    }

    /**
     * هل يُلحق التطبيق [MEDIA_MODE_HINT] برد «عام»؟ طلب تشغيل بلا بطاقة وسائط ولا علامة
     * [[MEDIA:]] (أي أن مسار الميديا لم يُستدعَ) وردٌ لا خطأ.
     */
    fun mediaHint(mode: ChatMode, hasImage: Boolean, prompt: String, reply: String): Boolean =
        mode == ChatMode.GENERAL && !hasImage &&
            MediaAutoBlock.shouldBuild(prompt) &&
            !reply.contains(MediaLinks.MARKER_OPEN) &&
            !reply.trimStart().startsWith("⚠️")
}
