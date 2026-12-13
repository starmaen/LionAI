package com.lion.ai.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.lion.ai.data.SecurePrefs

/** يحفظ رد جهة الاتصال على الرسائل الصادرة داخل السجل المحلي. */
class SmsInboxReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return
        val from = messages.firstOrNull()?.originatingAddress.orEmpty()
        if (from.isBlank()) return
        val body = messages.joinToString("") { it.messageBody.orEmpty() }.trim()
        if (body.isEmpty()) return
        ActionLog.attachReply(SecurePrefs.get(context), from, body, System.currentTimeMillis())
    }
}
