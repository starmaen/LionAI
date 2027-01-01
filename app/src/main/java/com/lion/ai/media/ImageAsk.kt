package com.lion.ai.media

import com.lion.ai.agent.TextNorm

/** طلب توليد صورة في وضع الميديا: ينفّذه التطبيق بنفسه بدل انتظار أن يستدعي المزود الأداة. */
object ImageAsk {
    // الأنماط على النص المطبّع (ة→ه، أ→ا، ى→ي).
    private val VERB = Regex(
        "(?<![\\p{L}])(?:و)?(?:ال)?(?:انشاء|انشئ|انشي|انشا|اصنع|اعمل|ولد|توليد|صمم|تصميم|ارسم|generate|create|draw|make|design)" +
            "(?:ي)?(?:\\s?لي)?(?![\\p{L}])"
    )
    private val NOUN = Regex(
        "(?<![\\p{L}])(?:و)?(?:ال|ل)?(?:صوره|صورا|غلاف|خلفيه|شعار|بوستر|ملصق|رسمه|image|picture|cover|logo|poster|wallpaper)(?![\\p{L}])"
    )
    private val NOT_A_REQUEST = Regex("(?<![\\p{L}])(?:كيف|كود|برمج|برنامج|ابحث|how|code)(?![\\p{L}])")

    fun isGenerate(text: String): Boolean {
        val t = TextNorm.forMatch(text)
        return VERB.containsMatchIn(t) && NOUN.containsMatchIn(t) && !NOT_A_REQUEST.containsMatchIn(t)
    }

    /** الطلب الحالي مع آخر وصفين سابقين عن الصورة، كي تفهم «أعد إنشاء الصورة». */
    fun context(request: String, earlier: List<String>): String =
        (earlier.filter { NOUN.containsMatchIn(TextNorm.forMatch(it)) }.takeLast(2) + request)
            .joinToString("\n") { it.take(600) }

    /** غلاف عريض، وإلا مربع. */
    fun size(context: String): Pair<Int, Int> =
        if (TextNorm.forMatch(context).contains("غلاف") || context.contains("cover", true)) 1500 to 576
        else 1024 to 1024

    fun instruction(context: String): String =
        "Write one concise English prompt for an image generator that fulfils these user requests " +
            "(the last one wins). Reply with the prompt only, no quotes, no explanation:\n$context"

    /** وصف المزود إن كان صالحاً، وإلا طلب المستخدم كما هو. */
    fun pick(answer: String, context: String): String {
        val clean = answer.trim().trim('"')
        val usable = clean.length in 8..600 && !clean.startsWith("⚠") && !clean.contains("](") &&
            clean.any { it in 'a'..'z' }
        return if (usable) clean else context
    }
}
