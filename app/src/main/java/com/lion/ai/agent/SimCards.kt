package com.lion.ai.agent

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.ServiceState
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/** شريحة اتصال: المشغّل (Syriatel أو MTN) ورقم الشريحة. */
data class SimCard(
    val subId: Int,
    val slot: Int,
    val carrier: String,
    val label: String
) {
    val title: String
        get() = "شريحة $slot · " + carrier.ifBlank { "غير معروفة" }
}

/**
 * يقرأ شرائح الجهاز، ويختار الشريحة للرسائل والمكالمات.
 * كل تنفيذ يستخدم الشريحة المثبتة في العنصر، لا الشريحة الافتراضية.
 */
object SimCards {
    private const val KEY = "sim_sub_id"

    fun list(context: Context): List<SimCard> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) return emptyList()
        return runCatching {
            val manager = context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
            val subs = manager.activeSubscriptionInfoList ?: return emptyList()
            subs.map { info ->
                SimCard(
                    subId = info.subscriptionId,
                    slot = info.simSlotIndex + 1,
                    carrier = carrierOf(info),
                    label = labelOf(info)
                )
            }.sortedBy { it.slot }
        }.getOrDefault(emptyList())
    }

    private fun carrierOf(info: SubscriptionInfo): String {
        val name = (info.carrierName ?: "").toString().trim()
        val lower = name.lowercase()
        return when {
            lower.contains("syriatel") -> "Syriatel"
            lower.contains("mtn") -> "MTN"
            else -> name
        }
    }

    private fun labelOf(info: SubscriptionInfo): String {
        val label = runCatching { info.displayName?.toString().orEmpty() }.getOrDefault("")
        return label.trim()
    }

    /** -1 means automatic; an explicitly pinned SIM remains pinned even if it disappears. */
    fun preferred(context: Context, prefs: SharedPreferences): Int = prefs.getInt(KEY, -1)

    /** Select before making any paid request. Never retry after handing it to the modem. */
    fun resolve(context: Context, requested: Int): Int {
        val cards = list(context)
        if (requested >= 0) {
            if (cards.none { it.subId == requested })
                throw IllegalStateException("الشريحة المحددة غير متاحة أو صلاحية الهاتف غير ممنوحة")
            return requested
        }
        if (cards.isEmpty()) return -1 // System default; availability cannot be checked.
        val tm = context.getSystemService(TelephonyManager::class.java)
        val states = cards.map { card ->
            card to runCatching { tm?.createForSubscriptionId(card.subId)?.serviceState?.state }.getOrNull()
        }
        return (states.firstOrNull { it.second == ServiceState.STATE_IN_SERVICE || it.second == null }
            ?: throw IllegalStateException("لا توجد شريحة ذات شبكة متاحة")).first.subId
    }

    fun remember(prefs: SharedPreferences, subId: Int) {
        prefs.edit().putInt(KEY, subId).apply()
    }

    fun nameOf(context: Context, subId: Int): String {
        if (subId < 0) return "الشريحة الافتراضية"
        return list(context).firstOrNull { it.subId == subId }?.title ?: "شريحة $subId"
    }

    @Suppress("DEPRECATION")
    fun smsManager(context: Context, subId: Int): SmsManager {
        if (subId >= 0) {
            val specific = runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    context.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
                } else {
                    SmsManager.getSmsManagerForSubscriptionId(subId)
                }
            }.getOrNull()
            return specific ?: throw IllegalStateException("تعذر تحديد الشريحة للرسالة")
        }
        return SmsManager.getDefault()
    }

    fun phoneAccount(context: Context, subId: Int): PhoneAccountHandle? {
        if (subId < 0) return null
        return runCatching {
            val telecom = context.getSystemService(TelecomManager::class.java) ?: return null
            val accounts = telecom.callCapablePhoneAccounts
            if (Build.VERSION.SDK_INT >= 31) {
                val tm = context.getSystemService(TelephonyManager::class.java)
                accounts.firstOrNull { tm?.getSubscriptionId(it) == subId }
            } else {
                // Older Android versions cannot reliably map an arbitrary account to a subscription.
                if (list(context).size == 1 && accounts.size == 1) accounts.firstOrNull() else null
            }
        }.getOrNull()
    }

    /** مكالمة من الشريحة المحددة. يعيد false إن تعذر، فيستخدم المتصل المسار العادي. */
    fun placeCall(context: Context, number: String, subId: Int): Boolean {
        val handle = phoneAccount(context, subId) ?: return false
        return runCatching {
            val telecom = context.getSystemService(TelecomManager::class.java) ?: return false
            val extras = Bundle().apply {
                putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
            }
            telecom.placeCall(Uri.fromParts("tel", number, null), extras)
            true
        }.getOrDefault(false)
    }
}
