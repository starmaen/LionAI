package com.lion.ai.agent
/**
 * بنود الطلب المرقّمة (1) 2) 3)…) تُعامل كمعيار إنجاز: يراها المزود من أول خطوة، ويُنبَّه مرة واحدة
 * إن أعلن الانتهاء وعدد العمليات الناجحة أقل كثيراً من عدد البنود.
 */
internal object AcceptanceCriteria {
    private const val MIN_ITEMS = 3
    private const val MAX_ITEMS = 12
    private const val MAX_TEXT = 140
    private val ITEM = Regex("^\\s*([0-9٠-٩]{1,2})\\s*(?:[).:]|[-–](?=\\s))\\s*(.+?)\\s*$")

    private fun numberOf(text: String): Int? = text.fold(0) { acc, c -> acc * 10 + (c.digitToIntOrNull() ?: return null) }

    /** بنود متسلسلة 1،2،3… من الطلب؛ فارغة إن كانت أقل من ثلاثة. */
    fun parse(request: String): List<String> {
        var expected = 1
        val out = mutableListOf<String>()
        for (line in request.lineSequence()) {
            val m = ITEM.find(line) ?: continue
            if (numberOf(m.groupValues[1]) != expected) continue
            out.add(m.groupValues[2].take(MAX_TEXT))
            expected++
            if (out.size == MAX_ITEMS) break
        }
        return if (out.size >= MIN_ITEMS) out else emptyList()
    }

        /** أقل عدد عمليات ناجحة يُتوقع قبل إعلان الإنجاز: ٧٥% من البنود (أقل تساهلاً). */
    fun minExpectedOps(items: List<String>): Int = items.size * 3 / 4

    fun promptLine(items: List<String>): String =
        "[[معيار الإنجاز — ${items.size} بنود من طلب المستخدم]]\n" +
            items.mapIndexed { i, t -> "${i + 1}) $t" }.joinToString("\n") +
            "\nلا تُنهِ المهمة إلا وكل بند منها منفَّذ بدليل نتيجة أداة، واذكر في الختام دليل كل بند."
}
