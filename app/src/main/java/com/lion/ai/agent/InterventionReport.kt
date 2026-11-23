package com.lion.ai.agent
/** سطر «التدخلات» في التقرير الأخير: كم مرة تدخلت كل بوابة في هذه المهمة (الأصفار تُحذف). */
internal object InterventionReport {
    fun format(counts: List<Pair<String, Int>>): String? {
        val shown = counts.filter { it.second > 0 }
        return if (shown.isEmpty()) null else shown.joinToString("، ") { "${it.first} ${it.second}" }
    }
}
