package com.lion.ai.core

/**
 * كاشف واحد لنية الدمج في طلب المستخدم، يستعمله الحارسان معاً:
 *  - [requested]: أمر دمج صريح يُلزم الوكيل بإكمال الدمج بعد نجاح البناء (WorkPhase).
 *  - [permits]: المستخدم أجاز الدمج فلا تظهر بطاقة موافقة عليه (RiskPolicy).
 *
 * كان لكل حارس تعبير خاص به: الأول لا يلتقط «ادمجها» و«وادمج»، فيختم الوكيل دون دمج طلبه المستخدم صراحةً؛
 * والثاني يطابق أي نص يحوي «دمج» حتى «لا تدمج» و«المتصفح المدمج»، فيمرّر دمجاً منهياً عنه بلا بطاقة.
 * هنا النفي الصريح للدمج يُلغي الطلب دائماً، و«طلب دمج» (= Pull Request) ليس أمراً بالدمج.
 */
internal object MergeIntent {
    private fun norm(t: String) = t.lowercase()
        .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه')

    // «طلب دمج» و pull/merge request اسمٌ للـPR لا أمرٌ بالدمج.
    private val PR_NAME = Regex("طلب\\s*(?:ال)?دمج|(?:pull|merge)\\s*requests?")

    private val NEGATED = Regex(
        "(?<![\\p{L}])(?:لا|لن|ولا|فلا)\\s*(?:[تني]دمج|[تن]قم\\s*ب(?:ال)?دمج|داعي\\s*(?:ل|ب)?(?:ال)?دمج)(?:ه|ها|هم)?(?![\\p{L}])" +
            "|(?<![\\p{L}])(?:بدون|دون|بلا|من\\s*غير)\\s*(?:ال)?دمج(?![\\p{L}])" +
            "|(?:do\\s*not|don'?t|never|without|no)\\s+merg(?:e|ing)\\b"
    )

    private val IMPERATIVE = Regex("(?<![\\p{L}])[وف]?ادمج(?:ه|ها|هم|ما|وا)?(?![\\p{L}])")
    private val CHAINED_NOUN = Regex("(?:(?<![\\p{L}])ثم|(?<![\\p{L}])و|من\\s*ثم)\\s*(?:ال)?دمج(?![\\p{L}])")
    private val PRESENT = Regex("(?<![\\p{L}])[وف]?[يت]دمج(?:ه|ها|هم)?(?![\\p{L}])")
    private val EN_VERB = Regex("\\bmerge\\b(?!\\s+conflict)")
    private val NOUN = Regex("(?<![\\p{L}])(?:[وفبل]?(?:ال)?|لل)دمج(?![\\p{L}])")

    private fun clean(request: String): String = norm(request).replace(PR_NAME, " ")

    /** المستخدم نهى عن الدمج صراحةً (نفي بلا أمر): لا تُعرض بطاقة الدمج ولا يُطلب منه. */
    fun forbidden(request: String): Boolean {
        val t = clean(request)
        return t.isNotBlank() && NEGATED.containsMatchIn(t)
    }

    /** أمر دمج صريح (فعل أمر أو «ثم الدمج» أو merge) بلا نفي. */
    fun requested(request: String): Boolean {
        val t = clean(request)
        if (t.isBlank() || NEGATED.containsMatchIn(t)) return false
        return IMPERATIVE.containsMatchIn(t) || PRESENT.containsMatchIn(t) || CHAINED_NOUN.containsMatchIn(t) || EN_VERB.containsMatchIn(t)
    }

    /** المستخدم ذكر الدمج بما يجيزه (أمر صريح أو اسم الدمج) بلا نفي؛ «المدمج» لا يطابق. */
    fun permits(request: String): Boolean {
        val t = clean(request)
        if (t.isBlank() || NEGATED.containsMatchIn(t)) return false
        return requested(request) || NOUN.containsMatchIn(t) || request.contains("ضمّ")
    }
}
