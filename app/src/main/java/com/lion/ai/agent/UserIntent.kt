package com.lion.ai.agent
/**
 * نية رسالة المستخدم: سؤال قدرة أو معرفة يُجاب مباشرة، أم طلب تنفيذ.
 */
object UserIntent {
    enum class Kind { CAPABILITY, QUESTION, REQUEST }

    private val INTERROGATIVE = Regex(
        "^(?:و|ف)?(?:هل|ايمكن|اليس|ما|ماذا|كيف|لماذا|لما|متي|اين|كم|ايش|شو|ليش|اشرح|وضح|لخص|فسر|عرف|الفرق|الفروق|فرق|قارن|مقارنة|مقارنه|معنى|معني|تعريف|شرح|اخبرني|حدثني|ايهما|" +
            "what|how|why|when|where|which|who|can|could|do|does|is|are|will|would|explain|difference|compare|define|tell)(?:\\s|$)"
    )

    private val CAPABILITY = Regex(
        "^(?:و|ف)?(?:هل\\s+)?(?:انت\\s+)?(?:قادر|بامكانك|يمكنك|تستطيع|تقدر|تعرف|تدعم|تجيد|عندك|لديك|تقوم|ممكن|من الممكن|" +
            "can you|could you|are you able|do you)(?:\\s|$)"
    )

    /** هدف محدد (مسار/ملف بامتداد/رابط صريح) يحوّل «هل تستطيع…؟» إلى طلب تنفيذ. */
    private val SPECIFIC_TARGET = Regex(
        "[\\w-]+/[\\w./-]+|" +
            "[\\w-]+\\.(?:kt|kts|java|py|js|ts|tsx|json|xml|ya?ml|md|gradle|sh|zip|pdf|txt|apk)\\b|" +
            "github\\.com|https?://|" +
            "(?:^|\\s)(?:هذا|هذه|هذي|ذلك|تلك)(?:\\s|$)"
    )

    fun classify(text: String): Kind {
        val t = TextNorm.forMatch(text)
        if (t.isBlank()) return Kind.REQUEST
        val specific = SPECIFIC_TARGET.containsMatchIn(t)
        if (CAPABILITY.containsMatchIn(t)) return if (specific) Kind.REQUEST else Kind.CAPABILITY
        val question = t.endsWith("؟") || t.endsWith("?") || INTERROGATIVE.containsMatchIn(t)
        // «ما زال لا يعمل؟ أصلحه» / «المشكلة كذا. عدّل X»: جملة لاحقة بصيغة أمر تجعل الرسالة طلب تنفيذ لا سؤالاً.
        if (question && laterImperative(text)) return Kind.REQUEST
        return if (question) Kind.QUESTION else Kind.REQUEST
    }

    private val CLAUSE_SPLIT = Regex("[.،,؛;!؟?\\n]+")

    /** هل في أي جملة بعد الأولى فعل أمر صريح (أصلح/عدّل/أنشئ/شغّل…)؟ */
    internal fun laterImperative(text: String): Boolean =
        text.split(CLAUSE_SPLIT).drop(1).any { clause ->
            val n = TextNorm.forMatch(clause).trim()
            // «أصلحه» «عدّلها»: نزيل ضمير المفعول من الفعل الأول قبل فحص صيغة الأمر.
            n.isNotBlank() && (WriteIntent.startsImperative(n) || WriteIntent.startsImperative(PRONOUN_TAIL.replace(n, "\$1")))
        }

    private val PRONOUN_TAIL = Regex("^(?:و|ف)?(\\p{L}{3,}?)(?:ها|هم|ه)(?=\\s|$)")

    fun isCapabilityQuestion(text: String): Boolean = classify(text) == Kind.CAPABILITY
}
