package com.lion.ai.agent

import android.content.SharedPreferences
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.ProviderInfo
import com.lion.ai.providers.providerEnabled
import com.lion.ai.web.supportsAppChat

/** Explicit allow-list for automatic chat routing. Never silently widens on failure. */
object AutoProviderPool {
    const val MIN = 5
    const val MAX = 10
    private const val KEY = "auto_provider_pool_v1"

    fun eligible(info: ProviderInfo): Boolean =
        info.supportsAppChat && (info.group == ProviderGroup.API || info.group == ProviderGroup.WEB) &&
            info.id != "local_proxy" && info.id != "lion1"

    fun selected(prefs: SharedPreferences): Set<String> =
        prefs.getStringSet(KEY, emptySet())?.toSet() ?: emptySet()

    /** Count only providers still present and eligible (deleted providers cannot satisfy the minimum). */
    fun validIds(prefs: SharedPreferences): Set<String> {
        val ids = selected(prefs)
        val eligible = PROVIDERS.asSequence().filter { eligible(it) && providerEnabled(prefs, it.id) }.map { it.id }.toSet()
        return ids.intersect(eligible)
    }

    fun isValid(prefs: SharedPreferences): Boolean = validIds(prefs).size in MIN..MAX

    fun allows(prefs: SharedPreferences, id: String): Boolean =
        RoutePolicy.isManual(prefs) || (isValid(prefs) && id in validIds(prefs))

    /** Saves a draft with fewer than five; execution remains blocked until it is complete. */
    fun save(prefs: SharedPreferences, ids: Set<String>): Boolean {
        if (ids.size > MAX) return false
        prefs.edit().putStringSet(KEY, ids.toSet()).apply()
        return true
    }
}
