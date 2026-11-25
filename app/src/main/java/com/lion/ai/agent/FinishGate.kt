package com.lion.ai.agent

/**
 * بوابة الإنهاء الموحّدة + ميزانية التذكيرات المشتركة.
 *
 * المشكلة: كانت حلقة الوكيل تمرّ بعد كل ردّ بلا أدوات على نحو 12 بوابة متتالية، لكل منها عدّاد مستقل وتذكير
 * مستقل: بوابة ترفض فيستجيب النموذج، فتأتي التالية برفض آخر… كل رفض دورة مزود كاملة وسجل يتضخم،
 * ومع مزود ضعيف تصير الحلقة «دوراناً أعمى» بلا حدّ مشترك ولا كشف لعدم التقدّم.
 *
 * الحل:
 *  - [Unmet]: كل بوابة تُبلغ عن بندها المتبقي (لا تُرجع دورة)، فتُجمع كل البنود في **رسالة واحدة** تُرسل مرة واحدة.
 *  - [NudgeBudget]: سقف مشترك لكل أنواع التذكير (متتالٍ وكلي)، ويُمنع تكرار التذكير نفسه إن لم يتخلله أي تقدّم
 *    (أي لم يُنفَّذ استدعاء أداة): النموذج تجاهله مرة، وتكراره عمى. عندئذ يتوقف الوكيل بتقرير صادق بما بقي.
 * منطق نقي بلا Android فيُختبر بوحدة اختبار عادية.
 */
internal data class Unmet(
    val kind: String,
    /** نص يُرسل للمزود ضمن الرسالة المجمّعة. */
    val prompt: String,
    /** سطر موجز للمستخدم في تقرير التوقف. */
    val summary: String,
    /** بند ناعم: يُذكَّر به ما دامت الميزانية تسمح، ولا يمنع إعلان الاكتمال إن نفدت. */
    val soft: Boolean = false,
    /** توقفه يُعدّ فشل مزود فيتابع بديل بالسياق نفسه. */
    val stalls: Boolean = false,
    val protocol: Boolean = false
)

internal class NudgeBudget(private val consecutiveCap: Int = 4, private val totalCap: Int = 14) {
    private val perKind = mutableMapOf<String, Int>()
    private var consecutive = 0
    private var total = 0
    private var lastKind = ""
    private var progressSinceLast = true

    /**
     * هل يُسمح بتذكير من هذا النوع الآن؟ يستهلك الميزانية عند السماح.
     * يُرفض عند: سقف متتالٍ بلا تقدّم، أو سقف كلي، أو سقف النوع، أو تكرار النوع نفسه بلا تقدّم بين المرتين.
     */
    fun allow(kind: String, cap: Int): Boolean {
        if (total >= totalCap || consecutive >= consecutiveCap) return false
        val used = perKind[kind] ?: 0
        if (used >= cap) return false
        if (kind == lastKind && !progressSinceLast) return false
        perKind[kind] = used + 1
        consecutive++
        total++
        lastKind = kind
        progressSinceLast = false
        return true
    }

    /** نُفِّذ استدعاء أداة بعد التذكير: النموذج استجاب، فيُصفَّر العدّ المتتالي وتُفتح فرصة تذكير جديد عند الحاجة. */
    fun progress() {
        consecutive = 0
        progressSinceLast = true
    }

    val pushes: Int get() = total
}

internal object FinishReport {
    /** رسالة واحدة تجمع كل البنود المتبقية، بدل رفض متتابع بند بعد بند. */
    fun pushPrompt(unmet: List<Unmet>): String = buildString {
        append("قبل أن تُنهي بقيت ").append(unmet.size).append(if (unmet.size == 1) " نقطة" else " نقاط")
        append(". نفّذها كلها في ردّك التالي دفعة واحدة (يمكنك إرسال عدة استدعاءات أدوات معاً)، ")
        append("ولا تكتب ملخصاً ولا اعتذاراً قبل أن تنتهي:\n")
        unmet.forEachIndexed { i, u -> append(i + 1).append(") ").append(u.prompt.trim()).append('\n') }
        append("إن تعذّر بند فاذكر سببه الفعلي بجملة واحدة؛ سيصل للمستخدم كما هو ولن أكرر الطلب.")
    }

    /** تقرير التوقف الصادق عند نفاد الميزانية: ما بقي بالضبط، بلا إعلان اكتمال. */
    fun stopText(hard: List<Unmet>): String = buildString {
        append("⚠️ لم أعتبر المهمة مكتملة. المتبقي:\n")
        hard.forEach { append("• ").append(it.summary.trim()).append('\n') }
        append("حُفظت الجلسة؛ أرسل «تابع» لأكمل من النقطة نفسها، أو غيّر المزود.")
    }
}
