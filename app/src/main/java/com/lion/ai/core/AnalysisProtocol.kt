package com.lion.ai.core
import com.lion.ai.agent.WriteIntent
/**
 * بروتوكول التحليل: طلبات الفحص والتشخيص والمراجعة (بلا تعديل) تحتاج منهجاً غير منهج التنفيذ:
 * نطاق ← خريطة ← فرضيات تُختبر بالأدلة ← مراجع ملف:سطر ← فصل المؤكد عن المستنتج ← خاتمة بالخلاصة أولاً.
 * يُحقن في تعليمات النظام لهذه الطلبات فقط، فلا جولات إضافية ولا كلفة تُذكر.
 */
internal object AnalysisProtocol {
    val PROMPT = "\n\n[ANALYSIS_PROTOCOL]\n" +
        "بروتوكول التحليل (لطلبات الفحص والتشخيص والمراجعة بلا تعديل):\n" +
        "1) النطاق: حدّد في سطر واحد ما سيُفحص وما سيُستبعد قبل البدء.\n" +
        "2) الخريطة: ابدأ بهيكل الملفات ذات الصلة (file_tree أو repo_map أو بحث)، ثم اقرأ الملفات المرشّحة معاً في رد واحد.\n" +
        "3) الفرضيات: ضع فرضية أو أكثر للسبب أو الإجابة، واختبر كل واحدة بدليل من الملفات؛ لا تكتفِ بأول تفسير معقول.\n" +
        "4) الأدلة: كل ادعاء عن الكود بمرجع «ملف:سطر» من ملف قرأته فعلاً في هذه المهمة؛ لا تذكر ملفاً أو سطراً لم تره.\n" +
        "5) التصنيف: ميّز بين «مؤكد بدليل» و«مستنتج» و«لم أتحقق منه»، واذكر مستوى ثقتك.\n" +
        "6) الخاتمة: الخلاصة أولاً، ثم الأدلة، ثم ما لم يُفحص والخطوة التالية المقترحة.\n" +
        "[/ANALYSIS_PROTOCOL]"

    private val ANALYSIS_WORDS = Regex(
        "(?:^|[\\s،,.:؛;(\"'])(?:حلل|تحليل|افحص|فحص|شخص|تشخيص|راجع|مراجعه|قيم|تقييم|لماذا|ليش|" +
            "review|analy[sz]e|analysis|investigate|diagnos\\w*|audit|root cause|why)(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE
    )

    private fun clean(s: String) = s.lowercase().replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')

    /** طلب تحليل: وضع جمع الأدلة، أو كلمات التحليل دون أي نية تعديل (مع «حلل ثم أصلح» يبقى منهج التنفيذ). */
    fun isAnalysis(request: String, readOnly: Boolean): Boolean {
        if (readOnly) return true
        if (WriteIntent.hasMutationIntent(request)) return false
        return ANALYSIS_WORDS.containsMatchIn(clean(request)) || WriteIntent.isReadOnlyRequest(request)
    }
}
