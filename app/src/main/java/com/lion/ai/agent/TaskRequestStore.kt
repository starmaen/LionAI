package com.lion.ai.agent
import android.content.SharedPreferences

/**
 * الطلب الأصلي للمهمة: رسالة قصيرة مثل «تابع لا يوجد بناء» لا تحمل نيّة المهمة، فكانت بوابات الاكتمال
 * (التدقيق الختامي، «لم يُنفَّذ أي تعديل»…) تتعطل ويُعلَن الاكتمال وهي ناقصة. نحفظ الطلب الأصلي لكل محادثة
 * ونضمّه إلى رسالة المتابعة القصيرة، ويُمحى عند اكتمال المهمة فعلاً.
 */
internal object TaskRequestStore {
    const val FOLLOW_MARK = "[متابعة من المستخدم]"
    private const val KEY = "task_request_"
    private const val FOLLOW_MAX = 60
    private const val MIN_TASK = 25
    private const val MAX_SAVED = 4000
    private val FOLLOW_UP = Regex(
        "^\\s*(?:تابع|[أا]كمل|كم\u0651?ل|استمر|واصل|continue|go on|proceed|resume)(?=[\\s،,.!؟?]|$)",
        RegexOption.IGNORE_CASE
    )

    /** رسالة متابعة قصيرة («تابع…», «أكمل…») لا تصف مهمة جديدة. */
    fun isFollowUp(text: String): Boolean = text.trim().length <= FOLLOW_MAX && FOLLOW_UP.containsMatchIn(text)

    /** الطلب الفعلي لرسالة متابعة: الأصل المحفوظ ثم رسالة المستخدم؛ وإن لم يوجد أصل فالرسالة كما هي. */
    fun combine(original: String, text: String): String =
        if (original.isBlank()) text else original.trim() + "\n\n" + FOLLOW_MARK + ": " + text.trim()

    /** يحفظ الطلب الأصلي (للرسائل الجديدة الطويلة) ويُرجع الطلب الفعلي الذي تُبنى عليه بوابات الاكتمال. */
    fun resolve(prefs: SharedPreferences, chatId: String, text: String): String {
        if (chatId.isBlank()) return text
        if (isFollowUp(text)) return combine(prefs.getString(KEY + chatId, "").orEmpty(), text)
        if (text.trim().length >= MIN_TASK) prefs.edit().putString(KEY + chatId, text.trim().take(MAX_SAVED)).apply()
        return text
    }

    fun clear(prefs: SharedPreferences, chatId: String) {
        if (chatId.isNotBlank()) prefs.edit().remove(KEY + chatId).apply()
    }
}

/** أخطاء انقطاع الشبكة/DNS (لا تشمل مهلات الأدوات العامة): خطوة فشلت بها لا تُعدّ منجزة. */
internal object NetworkFailure {
    private val PATTERN = Regex(
        "Unable to resolve host|UnknownHost|No address associated|Network is unreachable|failed to connect|" +
            "Connection refused|تعذر الاتصال بالشبكة",
        RegexOption.IGNORE_CASE
    )

    fun matches(text: String): Boolean = PATTERN.containsMatchIn(text)
}
