package com.lion.ai.web

import com.lion.ai.agent.TextNorm

/**
 * كاشف «المعلومة الحيّة»: أي سؤال جوابه الصحيح يأتي من الويب لا من ذاكرة النموذج —
 * أخبار، رياضة، سياسة، ثقافة وفن، أسعار، طقس، «من هو الحالي…».
 *
 * كان فتح الأدوات يعتمد على كلمات مفتاحية ضيقة (خبر/أخبار فقط)، فسؤال مثل «كيف انتهت مباراة الأمس؟»
 * أو «ماذا يحدث في المفاوضات؟» لا يفتح أي أداة فيعتذر المزود بأنه لا يملك أدوات.
 * هذا الملف مصدر واحد للقرار، تستعمله البوابة (AgentGate) وتفعيل المجموعات (AiTools.groupsFor)
 * وتأريض الأخبار (WebNews/WebGrounding) ومزودو الويب.
 *
 * كل الأنماط على النص المطبَّع بـ TextNorm.forMatch (بلا تشكيل، أ/إ→ا، ة→ه، ى→ي).
 *
 * إصلاح: الطلبات «الأمرية» بلا علامة استفهام ولا كلمة حداثة («قدّم جدول مباريات البطولات الأوروبية»،
 * «اعرض نتائج الدوري») كانت تُصنَّف NONE فلا تُفتح أدوات الويب. صار الموضوع + (كلمة بيانات أو فعل طلب) كافياً.
 */
internal object LiveInfo {
    enum class Kind { NONE, NEWS, FACT }

    // LION-RELEVANCE: كل الأنماط العربية بحدود كلمة (QueryGate.whole/lead) — كانت تُطابَق داخل الكلمات
    // فتجعل «اخبرني/الخبرة/تاخرت/الانترنت/رقمه» أسئلة أخبار وحداثة وتُطلق بحثاً لا علاقة له بالسؤال.
    private val NEWS_WORDS = Regex(
        QueryGate.whole("اخبار|خبر|عاجل|مستجدات|تطورات|احداث|ماذا حدث|ماذا يحدث|ما الجديد|ايش صار|شو صار") + "|" +
            QueryGate.latin("headlines|news|breaking|what happened|what is happening|what's happening|latest on|update on")
    )

    private val SPORTS = Regex(
        QueryGate.lead("رياضه|رياضيه|كره القدم|كوره|كره السله|مباراه|مباريات|بطوله|بطولات|ابطال|لاعب|لاعبين|مدرب المنتخب|انتقالات|ترتيب الفرق|ترتيب الدوري") + "|" +
            QueryGate.whole("دوري|دوريات|كاس") + "|" +
            QueryGate.latin("sport|football|soccer|nba|nfl|ufc|f1|tennis|cricket|fixture|standings|transfer|champions league|europa league|conference league|uefa|bundesliga|serie a|ligue 1|premier league|world cup|la liga|score of|final score")
    )

    private val POLITICS = Regex(
        QueryGate.lead("سياس|الرئيس|رئيس الوزراء|رئيس الجمهوريه|رئيس الحكومه|حكومه|انتخاب|حرب|وزير الخارجيه|برلمان|قمه|عقوبات|مفاوضات|وقف اطلاق|هدنه|احتجاج|مظاهرات") + "|" +
            QueryGate.latin("politic[a-z]*|election|president|prime minister|government|sanction|summit|ceasefire|negotiation|protest|parliament")
    )

    private val ARTS = Regex(
        QueryGate.lead("ثقاف|الفنون|فنان|فنانه|مسلسل|فيلم|افلام|سينما|مهرجان|جايز[هة]|اوسكار|معرض فني|معرض كتاب|روايه|حفل|البوم|مشاهير") + "|" +
            QueryGate.latin("culture|film|movie|cinema|festival|award|oscar|album|concert|box office|celebrity|exhibition|theatre|theater")
    )

    // «ذهب/عمله» حُذفتا: «ذهبت إلى السوق» و«عمله الجديد» ليستا سؤال أسعار («سعر الذهب» يغطيها «سعر»).
    private val ECON_WEATHER = Regex(
        QueryGate.whole("سعر|اسعار|دولار|يورو|نفط|بتكوين|بورصه|اسهم|سعر الصرف|اسعار الصرف|طقس|درجه الحراره|الجو|ارصاد") + "|" +
            QueryGate.latin("price|exchange rate|stock|bitcoin|crypto|weather|forecast|temperature")
    )

    /** «من هو الحالي…» و«هل ما زال…»: حقائق تتغير. */
    private val CURRENT_HOLDER = Regex(
        "(من هو|من هي|من يكون)\\s+(ال)?(رئيس|وزير|ملك|امير|مدرب|رئيسه|مدير|بطل|حامل)|" +
            "who is (the )?(current|new|president|prime minister|ceo|leader)|" +
            "(هل)\\s+ما زال|is .{1,40} still"
    )

    private val RECENCY = Regex(
        QueryGate.whole("اليوم|الان|حاليا|هذا الاسبوع|هذه الايام|الاخير|الاخيره|اخر|احدث|البارحه|امس|الليله|مؤخرا") + "|" +
            QueryGate.latin("currently|right now|today|tonight|yesterday|this week|recent(?:ly)?|latest|newest|live")
    )

    /** كلمات «بيانات حيّة» تتغير مع الزمن: جداول ومواعيد ونتائج وترتيب. */
    private val DATA_WORDS = Regex(
        QueryGate.lead("جدول|جداول|مواعيد|موعد|نتائج|نتيجه|ترتيب|هدافين|تشكيله|تشكيل|برنامج المباريات") + "|" +
            QueryGate.latin("schedule|fixtures?|results?|table|scores?|line-?ups?|kick-?off|matchday|matches")
    )

    /** أفعال طلب بيانات («قدّم/اعرض/اعطني/هات/ابحث…») بلا علامة استفهام. */
    private val REQUEST_VERB = Regex(
        "(?<![\\p{L}])(?:قدم|اعطني|اعطيني|هات|اريد|ابي|ابغي|اعرض|اعرضي|ارني|وريني|ابحث|دور|اظهر|لخص لي|" +
            "show|give|list|find|get|provide|tell)(?![\\p{L}])"
    )

    /** إنشاء/كتابة نص أو شرح مفهوم: لا يحتاج الويب ما لم يطلب حداثة صراحة. */
    private val CREATIVE = Regex(
        "(?<![\\p{L}])(?:اكتب|ترجم|لخص|صغ|اشرح|عرف|write|translate|summari[sz]e|compose|draft|define|explain)(?![\\p{L}])"
    )

    /**
     * حالة الشخص الحي/المتوفى: «هل عادل إمام عايش ولا ميت؟» — حقائق تتغير ولا يُعرف جوابها
     * من ذاكرة النموذج (شكوى المستخدم: «حتى معلومة بسيطة عن عادل إمام: عايش ولا ميت»).
     * الحدّ من الطرفين يمنع التطابق داخل كلمة («مباراة/ممتاز» لا يبدأ بفعل الحالة).
     */
    private val PERSON_STATUS = Regex(
        "(?<![\\p{L}])(?:عايش|عايشه|عاش|ميت|مات|توفي|توفى|وفاه|وفاة|موت|" +
            "حي ولا ميت|عايش ولا ميت|passed away|is (?:he|she|they) (?:dead|alive)|still alive|died)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    private fun hasTopic(n: String): Boolean =
        SPORTS.containsMatchIn(n) || POLITICS.containsMatchIn(n) || ARTS.containsMatchIn(n)

    fun kindOf(text: String): Kind {
        val raw = text.trim()
        if (raw.length < 4) return Kind.NONE
        val n = TextNorm.forMatch(raw)
        val news = NEWS_WORDS.containsMatchIn(n)
        val recent = RECENCY.containsMatchIn(n)
        val creative = CREATIVE.containsMatchIn(n)
        // طلب كتابة/ترجمة/شرح بلا طلب حداثة أو خبر: نص عادي.
        if (creative && !news && !recent) return Kind.NONE
        // حالة الشخص (عايش/مات/توفي): معلومة حيّة بحتة أياً كانت صياغة السؤال.
        if (news || PERSON_STATUS.containsMatchIn(n)) return Kind.NEWS
        if (hasTopic(n) && (
                recent || n.contains('؟') || n.contains('?') ||
                    TOPIC_QUESTION.containsMatchIn(n) ||
                    DATA_WORDS.containsMatchIn(n) ||
                    REQUEST_VERB.containsMatchIn(n)
                )
        ) return Kind.NEWS
        if (CURRENT_HOLDER.containsMatchIn(n)) return Kind.FACT
        if (ECON_WEATHER.containsMatchIn(n)) return Kind.FACT
        return Kind.NONE
    }

    /** صياغة استفهام بلا علامة ترقيم («كيف انتهت مباراة ريال»، «من فاز بالدوري»). */
    private val TOPIC_QUESTION = Regex(
        "(?<![\\p{L}])(?:كيف|من|متى|كم|ما|ماذا|هل|اين|لماذا|who|when|how|what|did|does|is|are)(?![\\p{L}])"
    )

    fun matches(text: String): Boolean = kindOf(text) != Kind.NONE

    /** أخبار/رياضة/سياسة/ثقافة (تُغذّى من خلاصات RSS) لا الأسعار والطقس. */
    fun isNews(text: String): Boolean = kindOf(text) == Kind.NEWS
}
