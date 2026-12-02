package com.lion.ai.agent

/**
 * قرار المتابعة التلقائية بعد توقف الوكيل دون اكتمال: بدل أن تنتهي الجلسة وينتظر المستخدم كلمة «تابع»،
 * يُعاد التشغيل من النقطة نفسها (الخطة والإيصالات محفوظة). منطق نقي بلا Android فيُختبر بوحدة اختبار.
 * لا تتابع عند: سؤال معلّق، إيقاف/مقاطعة من المستخدم، انقطاع شبكة، غياب الإذن، سقف مضبوط يدوياً،
 * أو تعطّل بلا تقدّم (فشلت كل أدوات الدورة — المتابعة لن تصلح شيئاً).
 * سقف الدورات المتتالية 12: المهمة الطويلة تكمل نفسها بلا تدخل المستخدم في كل دقيقة.
 */
internal object AutoResume {
    const val MAX_CONSECUTIVE = 12

    private val NO_AUTO = Regex(
        "بسبب الشبكة|انقطاع الشبكة|انقطاع الاتصال|أستمع لملاحظتك|لا يوجد إذن|الكتابة معطّلة|سقف الخطوات المحدد|3 ساعات|دون نجاح أي أداة جديدة"
    )

    fun shouldContinue(
        agentRan: Boolean,
        standalone: Boolean,
        complete: Boolean,
        asked: Boolean,
        usedTools: Boolean,
        stopRequested: Boolean,
        replyText: String,
        doneSoFar: Int
    ): Boolean = agentRan && !standalone && !complete && !asked && usedTools && !stopRequested &&
        doneSoFar < MAX_CONSECUTIVE && !NO_AUTO.containsMatchIn(replyText)
}
