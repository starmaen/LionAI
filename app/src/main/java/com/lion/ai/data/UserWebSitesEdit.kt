package com.lion.ai.data
import android.content.SharedPreferences
import com.lion.ai.web.WebSiteAdapter

private val EDIT_LOCK = Any()

/**
 * تعديل اسم صفحة ويب أضافها المستخدم ورابطها من بطاقة «Lion Chat».
 * تغيير الرابط يصفّر ما كُشف من محددات الصفحة وحالة التحقق القديمة ثم يعيد الكشف والفحص تلقائياً،
 * أما تغيير الاسم وحده فلا يمس شيئاً آخر. يرمي IllegalArgumentException برسالة عربية جاهزة للعرض.
 */
fun UserWebSites.editPage(prefs: SharedPreferences, id: String, name: String, url: String): UserWebSites.Entry {
    val clean = normalizeUrl(url)
    require(hostOf(clean).isNotBlank()) { "الرابط بلا اسم نطاق" }
    val label = name.trim().ifBlank { hostOf(clean).removePrefix("www.") }
    val updated: UserWebSites.Entry
    val urlChanged: Boolean
    synchronized(EDIT_LOCK) {
        val all = list(prefs)
        val current = all.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("هذه الصفحة لم تعد موجودة")
        require(all.none { it.id != id && it.url == clean }) { "هذه الصفحة مضافة من قبل." }
        urlChanged = clean != current.url
        updated = if (urlChanged)
            current.copy(label = label, url = clean, hosts = emptyList(), input = "", send = "", stop = "", answer = "")
        else current.copy(label = label)
        prefs.edit().putString(UserWebSites.KEY, serialize(all.map { if (it.id == id) updated else it })).apply()
        if (urlChanged) {
            prefs.edit()
                .putBoolean("web_session_verified_$id", false)
                .remove("web_session_status_$id")
                .remove("web_session_dom_$id")
                .remove("web_session_alt_$id")
                .remove("web_detect_at_$id")
                .apply()
            WebSiteAdapter.learnedHosts.remove(id)
        }
    }
    if (urlChanged) {
        detectAsync(prefs, id, clean)
        verifyAsync(prefs, id)
    }
    return updated
}
