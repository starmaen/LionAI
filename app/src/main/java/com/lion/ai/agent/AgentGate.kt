package com.lion.ai.agent
/**
 * بوابة قرار الأدوات: الجواب المباشر هو الأصل.
 * تُفتح دورة الأدوات فقط لعمل فعلي على ملف/مشروع/مستودع أو لأمر تنفيذي صريح،
 * فلا تُستدعى الأدوات لسؤال تافه أو مجاملة أو كلام عادي يحتوي كلمة مثل «بناء» أو «سجل».
 */
internal object AgentGate {
    private const val P = "(?<![\\p{L}])(?:و|ف)?"

    /** ملف بامتداد، أو مسار مشروع معروف، أو مسار فيه اسم ملف. */
    private val FILE_TARGET = Regex(
        "[\\w-]+\\.(?:kt|kts|java|py|js|ts|tsx|json|xml|ya?ml|md|gradle|sh|zip|apk|txt|pdf)\\b|" +
            "(?:^|[\\s(])(?:app|src|docs|scripts|model|\\.github|gradle)/[\\w./-]+|" +
            "[\\w-]+/[\\w-]+\\.\\w{1,5}\\b"
    )

    /** مستودع أو مشروع المستخدم نفسه (لا كلمة «ملف» أو «كود» وحدها). */
    private val REPO_TARGET = Regex(
        "github\\.com|مستودع|ريبو|repo\\b|repository|readme|" +
            "(?<![\\p{L}])(?:المشروع|مشروعي|مشروعنا|الملفات|المجلد|workflow)(?![\\p{L}])"
    )

    private val FAILURE = Regex("(?:فشل|فشلت|خطأ|خطا|أخطاء|اخطاء|error|failed|failure|crash|exception|stack\\s?trace)")
    private val BUILD_CONTEXT = Regex("(?:بناء|build|workflow|gradle|compile|apk|اختبار|test|logs?|لوج|سجل)")

    /** أفعال تنفيذية لا تحتاج هدفاً صريحاً في «المطوّر». */
    private val STRONG_ACTION = Regex(
        P + "(?:عدّل|عدل|أصلح|اصلح|أضف|اضف|ضيف|بدّل|بدل|غيّر|حدّث|حدث|صحّح|صحح|فعّل|فعل|عطّل|عطل|أزل|ازل|امسح|رتّب|رتب|حسّن|حسن|نفّذ|نفذ|شغّل|شغل|ثبّت|ثبت|احذف|أنشئ|انشئ|ابنِ|ابني|ادفع|اضغط|compress|extract|commit|push|build|install|execute)(?![\\p{L}])"
    )

    /** أفعال عامة تحتاج هدفاً (ملف/مستودع) كي لا تُفتح الأدوات لـ«اقرأ لي قصة». */
    private val TARGETED_ACTION = Regex(
        P + "(?:اقرأ|افحص|حلل|راجع|انسخ|انقل|احفظ|ارفع|اكتب|read|write|check|analyze)(?![\\p{L}])"
    )

    /** مادة نصية عادية: تعديل/كتابة نص لا ملف. */
    private val TEXT_OBJECT = Regex(
        "(?:الجملة|الفقرة|النص|الرسالة|الايميل|الإيميل|المقال|القصة|الترجمة|قصيدة|قصة|مقال|رسالة|إيميل|ايميل|تغريدة|منشور)"
    )

    private val GENERAL_REPO = Regex(
        "(?:مستودع|ريبو|repo\\b|repository|github|readme|" +
            "\\.(?:kt|kts|java|py|js|ts|tsx|json|xml|ya?ml|md|gradle|sh)\\b)"
    )

    /** مصطلحات برمجية صريحة: السؤال التقني في «المطوّر» يقرأ الواقع بالأدوات بدل جواب مباشر من الذاكرة. */
    private val TECH_QUESTION = Regex(
        "(?<![\\p{L}])(?:kotlin|java|python|gradle|android|compose|coroutines?|git|github|docker|api|sql|json|regex|" +
            "exception|stack\\s?trace|bug|crash|manifest|apk|npm|linux|bash|كوتلن|جافا|بايثون|برمجة|برمجي|كود|الكود|دالة|" +
            "اندرويد|أندرويد|كراش)(?![\\p{L}])"
    )

    /** كلمة تعليل: «لماذا/لما/ليه/ليش» أو «why». */
    private val WHY_WORD = Regex(
        "(?<![\\p{L}])(?:لماذا|لما|ليه|ليش|why)(?![\\p{L}])"
    )

    /**
     * إشارة أن سؤال «لماذا» موجّه للمزوّد نفسه (قدرته أو ما قام به في المحادثة)،
     * لا للواقع التقني للمشروع: «لماذا لم تستطع قراءة الملفات؟»، «لماذا بدأت بالرفع بدل الجواب؟»،
     * «لماذا رفعت التعديلات؟»، «why didn't you read the files?».
     * أفعال الماضي المنتهية بـ«ت» بعد «لماذا» هي خطاب للسائل عن تصرف المزوّد،
     * ونُستثنى أفعال الحالة («تعمل/تفتح/تشتغل») لأنها شكاوى واقع تُقرأ بالأدوات.
     */
    private val SELF_WHY = Regex(
        "(?<![\\p{L}])(?:" +
            "(?:لم|لا|لن)\\s*(?:تستطع|تستطيع|تستطيعين|تقدر|تقدرين|تعرف|تفعل|تقرا|تقراها|ترفع|ترفعها|ترفعه|تنفذ|تنفذها|تعدل|تعدله|تطبق|تطبقها)" +
            "|(?:فعلت|قرات|رفعت|بدات|نفذت|طبقت|حذفت|غيرت|نقلت|تجاهلت|تجاهلتي)" +
            "|بامكانك|يمكنك" +
            "|why[\\s\\S]{0,60}?\\byou\\b" +
            ")(?![\\p{L}])"
    )

    /**
     * أمر تنفيذي صريح بعد انتهاء السؤال يفتح الأدوات رغم سؤال التعليل:
     * «لماذا فشل البناء؟ اقرأ اللوج» — يُفحص ما يلي علامة نهاية السؤال فقط،
     * فلا تُخدع الحارس بأفعال داخل جملة السؤال نفسها
     * («لماذا بدأت بالقراءة والرفع **بدل** الجواب؟» ليست أمر «بدّل»،
     * و«why didn't you **read** the files?» ليست أمر «read»).
     */
    private fun hasExplicitCommand(t: String): Boolean {
        val idx = t.lastIndexOfAny(charArrayOf('؟', '?', '.', '\n', '!'))
        if (idx < 0) return false
        val tail = t.substring(idx + 1)
        if (tail.isBlank()) return false
        val normTail = TextNorm.forMatch(tail)
        return STRONG_ACTION.containsMatchIn(tail) ||
            TARGETED_ACTION.containsMatchIn(tail) ||
            WORK_VERB.containsMatchIn(normTail)
    }

    /**
     * سؤال تعليل موجّه للمزوّد نفسه («لماذا لم تستطع قراءة الملفات؟»، «لماذا بدأت بالقراءة والرفع بدل الجواب؟»):
     * جوابه شرح من السياق ولا يحتاج أدوات — حتى مع جلسة عمل مفتوحة —
     * فلا يبدأ التنفيذ قبل أن يُجاب السؤال ويُفهم.
     * أسئلة التعليل التقني عن الواقع («لماذا فشل البناء؟») تبقى تفتح الأدوات كما هي.
     */
    fun isSelfDirectedWhyQuestion(text: String): Boolean {
        val t = text.trim().lowercase()
        if (!WHY_WORD.containsMatchIn(t)) return false
        val n = TextNorm.forMatch(t)
        if (!SELF_WHY.containsMatchIn(n)) return false
        return !hasExplicitCommand(t)
    }

    /**
     * أفعال عمل عامة (على النص المطبَّع: أ/إ→ا، ة→ه، بلا تشكيل). في «المطوّر» تفتح الأدوات
     * حتى بلا ملف أو مستودع صريح («افحص الأدوات»، «اختبر البوابة»، «ابدء الاصلاح»)،
     * فلا يضطر المستخدم لتكرار الطلب حتى تصيب صياغته قاعدة. تشمل الأخطاء الإملائية الشائعة.
     */
    private val WORK_VERB = Regex(
        "(?<![\\p{L}])(?:و|ف)?(?:ابد[اءئ]|افحص|اختبر|جرب|تاكد|تحقق|دقق|راجع|شوف|شاهد|حلل|حسن|طور|اصلح|عدل|" +
            "نفذ|انفذ|شغل|ثبت|طبق|كمل|اكمل|تابع|استمر|ابحث|اعرض|ادرس|اكتشف|رتب|نظف|صحح|اضف|ضيف|ابن|ابني|اعمل|سوي)" +
            "(?![\\p{L}])"
    )

    /** هل الرسالة (في «المطوّر») أمر عمل يستوجب الأدوات؟ نص عادي («عدل الفقرة») يبقى مباشراً. */
    fun isWorkCommand(text: String, chatMode: ChatMode): Boolean {
        if (chatMode != ChatMode.CODE) return false
        val n = TextNorm.forMatch(text)
        if (!WORK_VERB.containsMatchIn(n)) return false
        // TEXT_OBJECT/DevTask مكتوبتان بالإملاء الأصلي (ة/أ)، فتُفحصان على النص الخام لا المطبَّع.
        val raw = text.trim().lowercase()
        return !(TEXT_OBJECT.containsMatchIn(raw) && !hasTarget(raw) && !DevTask.matches(raw))
    }

    fun hasTarget(text: String): Boolean =
        FILE_TARGET.containsMatchIn(text) || REPO_TARGET.containsMatchIn(text) || text.contains("github.com/")

    /** إشارة إلى مشروع/خطأ فعلي تستوجب قراءة الواقع (أضيق من القديم: بلا كلمات عامة مفردة). */
    fun projectReference(text: String, mode: ChatMode): Boolean {
        if (text.contains("github.com/")) return true
        return when (mode) {
            ChatMode.CODE -> hasTarget(text) ||
                (FAILURE.containsMatchIn(text) && BUILD_CONTEXT.containsMatchIn(text)) ||
                Regex("(?:stack\\s?trace|gradle|commit)").containsMatchIn(text)
            ChatMode.DIRECT, ChatMode.GENERAL, ChatMode.MEDIA -> GENERAL_REPO.containsMatchIn(text)
        }
    }

    fun isTrivial(prompt: String): Boolean {
        val t = prompt.trim()
        if (t.length < 2) return true
        return QuickReply.forText(t) != null || (t.length <= 40 && SmartRouter.isSmallTalk(t) && !hasTarget(t.lowercase()))
    }

    private val MEDIA_OR_WEB_OR_MCP = Regex(
        "(?:https?://|\\bmcp\\b|context7|deepwiki|\\bexa\\b|jina|keenable|parallel|" +
            "(?<![\\p{L}])(?:يوتيوب|youtube|youtu\\.be|فيديو|صوت|صوتيه|صوتي|صوره|صور|موسيقى|اغنيه|اغاني|اغنيات|فيلم|افلام|مسلسل|مسلسلات|مقطع|كليب|" +
            // LION-LIVE: طلب البث/القناة/المباراة يفتح أدوات الوسائط أيضاً، فإذا لم يجد المسار المباشر
            // نتيجة يستطيع المزوّد استدعاء media_search أو live_play أو iptv_search بدل الاعتذار.
            "بث|بث مباشر|مباشر|قناه|قنوات|مباراه|مباريات|دوري|كاس|iptv|stream|streaming|live|channel|tv|" +
            "توليد|ارسم|ولّد|ولد|استخراج|تحويل|تفريغ|ترجمه صوتيه|" +
            "audio|video|image|tts|stt|whisper|ffmpeg|media|news|اخبار|موجز|نشره)(?![\\p{L}]))"
    )

    fun needsWebMcpOrMedia(text: String): Boolean {
        val norm = TextNorm.forMatch(text)
        return com.lion.ai.web.WebGrounding.explicitlyRequested(text) ||
            com.lion.ai.web.WebNews.isNewsQuery(text) ||
            MEDIA_OR_WEB_OR_MCP.containsMatchIn(norm) ||
            com.lion.ai.tools.McpDomain.SOCIAL in com.lion.ai.tools.McpDomains.detect(text)
    }

    /**
     * سؤال معلومة حيّة (أخبار/رياضة/سياسة/ثقافة + أسعار/طقس/حاصل حالي): يُجاب مباشرة من
     * تأريض صامت يُحقن في الطلب (أخبار RSS + مقتطفات محركات البحث)، بلا حلقة أدوات ولا خطة
     * ولا «فهمت طلبك… أبدأ بالأدوات». كانت الأسعار والطقس والحاصل الحالي تُشغّل حلقة أدوات
     * كاملة فتتأخر دقائق (شكوى المستخدم). يبقى المسار الوكيلي لمهام المشروع والاستئناف
     * ووضع المطوّر.
     */
    fun answersLiveDirectly(prompt: String, chatMode: ChatMode, hasWork: Boolean): Boolean {
        if (chatMode == ChatMode.CODE || hasWork) return false
        if (!com.lion.ai.web.LiveInfo.matches(prompt)) return false
        val lower = prompt.trim().lowercase()
        if (projectReference(lower, chatMode) || hasTarget(lower)) return false
        return !WriteIntent.isContinuation(prompt)
    }

    fun shouldUseAgent(prompt: String, hasWork: Boolean, chatMode: ChatMode): Boolean {
        if (chatMode == ChatMode.DIRECT) return false
        val text = prompt.trim().lowercase()
        if (text.isBlank()) return false
        // المجاملة تُجاب مباشرة حتى لو كانت هناك جلسة عمل مفتوحة.
        if (isTrivial(text) && !WriteIntent.isContinuation(prompt) && !com.lion.ai.web.LiveInfo.matches(prompt)) return false
        val intent = UserIntent.classify(text)
        // سؤال القدرة/الاستفسار («هل تستطيع تنفيذها؟ اجب بنعم أولاً») جوابه كلمة: يُجاب مباشرة
        // حتى لو كانت هناك جلسة عمل مفتوحة، فلا تُشغَّل أدوات التطوير لسؤال لا يحتاجها.
        // الهدف المحدد («هل تستطيع إصلاح الملف Main.kt») يعيده UserIntent إلى REQUEST أصلاً.
        if (intent == UserIntent.Kind.CAPABILITY) return false
        if (UserIntent.isConversationMeta(text)) return false
        // سؤال التعليل الموجّه للمزوّد نفسه («لماذا لم تستطع قراءة الملفات؟») جوابه شرح مباشر
        // حتى مع جلسة عمل مفتوحة: لا تُشغَّل أدوات ولا يبدأ التنفيذ قبل أن يُجاب السؤال.
        if (isSelfDirectedWhyQuestion(text)) return false
        // LION-PATH-SPLIT: طلب تشغيل وسائط في «العام» لا يُشغّل حلقة أدوات — مسار الميديا منفصل
        // (يوتيوب/صور/فيديو وأدواتها في وضع الميديا). الجواب مباشرة مع إشارة انتقال لوضع الميديا.
        // LION-INFO-GUARD: أسئلة المواعيد/النتائج/الأخبار لا تعدّ طلب تشغيل فهي تصل هنا بحثاً حيّاً.
        if (chatMode == ChatMode.GENERAL && com.lion.ai.media.MediaAutoBlock.shouldBuild(prompt)) return false
        // معلومة حيّة (أخبار/رياضة/سياسة/ثقافة/فن/أسعار/طقس): جوابها من الويب لا من الذاكرة،
        // فتُفتح الأدوات في كل الأوضاع بلا اشتراط أمر صريح ولا مشروع. كان المزود يجيب «لا أملك أدوات».
        // المعلومات الحيّة الآن تشمل الطلبات الأمرية بلا علامة استفهام (LiveInfo: جداول/نتائج/ترتيب + فعل طلب)،
        // والويب (WEB) وMCP وMEDIA معلنة دائماً في سياق «العام» و«الميديا» (ContextProfiles)،
        // وإن اعتذر مزود عن عدم توفر الأدوات يعاد الدور تلقائياً عبر ToolAgent بمجموعات WEB+MEDIA+MCP كاملة.
        if (com.lion.ai.web.LiveInfo.matches(prompt)) return true
        if (hasWork) return true
        if (needsWebMcpOrMedia(prompt)) return true
        val projectRef = projectReference(text, chatMode)
        // سؤال/قدرة: جواب مباشر، إلا سؤالاً عن مشروع أو خطأ فعلي.
        if (intent != UserIntent.Kind.REQUEST) {
            // سؤال تقني في «المطوّر» لا يُجاب من الذاكرة وحدها: تُفتح الأدوات (الوكيل يقرر أيها يلزم).
            // أسئلة القدرة («هل تستطيع…؟») والأسئلة غير التقنية تبقى مباشرة.
            return projectRef ||
                (chatMode == ChatMode.CODE && intent == UserIntent.Kind.QUESTION && TECH_QUESTION.containsMatchIn(text)) ||
                // فهم ضمني: شكوى/سؤال تقدم/إشارة لشيء من المشروع بلا أمر صريح.
                IntentSense.impliesProjectWork(text, chatMode, TEXT_OBJECT.containsMatchIn(text) && !hasTarget(text))
        }
        val target = hasTarget(text)
        // «عدّل الفقرة» / «اكتب رسالة»: نص عادي لا أدوات.
        if (TEXT_OBJECT.containsMatchIn(text) && !target && !DevTask.matches(text)) return false
        return (STRONG_ACTION.containsMatchIn(text) && (target || chatMode == ChatMode.CODE)) ||
            (TARGETED_ACTION.containsMatchIn(text) && target) ||
            WriteIntent.isDirectCommand(text) && (target || chatMode == ChatMode.CODE) ||
            DevTask.matches(text) || projectRef || isWorkCommand(text, chatMode) ||
            (chatMode == ChatMode.CODE && TECH_QUESTION.containsMatchIn(text)) ||
            IntentSense.impliesProjectWork(text, chatMode, false)
    }
}
