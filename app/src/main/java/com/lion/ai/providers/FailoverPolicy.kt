package com.lion.ai.providers
import android.content.SharedPreferences
import com.lion.ai.agent.CentralBrain
import com.lion.ai.agent.Route
import com.lion.ai.agent.RoutePolicy
import com.lion.ai.agent.TaskKind
import com.lion.ai.web.WebChatRuntime

/**
 * التحويل عند الفشل: المزود (أو صفحة الويب) الذي اختاره المستخدم يبقى الأول دائماً،
 * ولا يتدخل أي بديل ما دام يرد. فإذا فشل (مشغول، حصة، مهلة، خطأ شبكة، رد فارغ)
 * تُجرَّب البدائل بالترتيب، وتبقى جلسة العمل وأدوات المطوّر تتابع من النقطة نفسها.
 *
 * مفتاح الإعداد [PREF] افتراضه مفعّل؛ تعطيله يعيد التثبيت اليدوي الصارم.
 */
object FailoverPolicy {
    const val PREF = "failover_on_failure"

    fun enabled(prefs: SharedPreferences): Boolean = prefs.getBoolean(PREF, true)

    /**
     * بدائل تأتي بعد [primary] فقط. تشمل مزودات API المتاحة وجلسات الويب الموثّقة،
     * وتستثني المزود نفسه والخادم المحلي/المخصص (لهما مسارهما).
     *
     * هوية الويب معزولة دائماً: إذا كان [primary] صفحة ويب مختارة (أو «Lion Chat»)
     * فلا بدائل إطلاقاً — صفحة الدخول مزود مستقل بذاته، وفشلها يُعرض للمستخدم
     * ولا يُنقل بصمت إلى مزود API (عزل WebRouteIsolationTest).
     */
    fun backupsFor(
        prefs: SharedPreferences,
        kind: TaskKind,
        primary: Route,
        limit: Int = 3
    ): List<Route> {
        if (WebChatRuntime.handles(primary.provider)) return emptyList()
        if (!enabled(prefs)) return emptyList()
        return CentralBrain.rescueRoutes(prefs, kind, emptyList(), image = false, limit = limit + 2)
            .filter {
                it.provider != primary.provider &&
                    it.provider != RoutePolicy.LOCAL_PROXY &&
                    it.provider != RoutePolicy.CUSTOM
            }
            .take(limit)
    }
}
