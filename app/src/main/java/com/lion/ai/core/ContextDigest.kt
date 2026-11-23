package com.lion.ai.core
import com.lion.ai.agent.FindingsLedger
/**
 * ملخص حالة المهمة المثبّت عند ضغط السياق: بعد ضغط مخرجات الأدوات القديمة يبقى في
 * مقدمة سجل المحادثة دور واحد قصير يحفظ الملفات المعدّلة والمقروءة والخطوات الفاشلة
 * وما توصّل إليه الفحص — فلا يفقد الوكيل قراراته النشطة مع توفّر مساحة السياق.
 */
internal object ContextDigest {
    internal const val MARKER = "[ملخص حالة المهمة — مثبّت عند ضغط السياق، لا تعد ما أنجز سابقاً]"

    fun build(
        writtenFiles: List<String>,
        readFiles: List<String>,
        failedSteps: List<String>,
        ledger: FindingsLedger,
        okCount: Int,
        failCount: Int
    ): String = buildString {
        append(MARKER).append('\n')
        if (writtenFiles.isNotEmpty()) {
            append("- ملفات عُدّلت: ").append(writtenFiles.takeLast(8).distinct().joinToString("، ")).append('\n')
        }
        if (readFiles.isNotEmpty()) {
            append("- ملفات قُرئت: ").append(readFiles.takeLast(6).distinct().joinToString("، ")).append('\n')
        }
        if (failedSteps.isNotEmpty()) {
            append("- خطوات تعذّرت: ").append(failedSteps.takeLast(4).distinct().joinToString("، ")).append('\n')
        }
        append("- الحصيلة: نجح ").append(okCount).append("، تعذّر ").append(failCount).append('\n')
        ledger.render().take(1_200).let { if (it.isNotBlank()) append(it).append('\n') }
    }.trimEnd()
}
