package com.lion.ai.agent

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.telephony.TelephonyManager
import com.lion.ai.data.SecurePrefs

/** Aggregate per-part callbacks; an SMS is delivered only after every part is confirmed. */
class SmsStatusReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SENT = "com.lion.ai.SMS_SENT"
        const val ACTION_DELIVERED = "com.lion.ai.SMS_DELIVERED"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val logId = intent.getIntExtra("logId", 0)
        val part = intent.getIntExtra("part", -1)
        if (logId == 0 || part < 0) return
        val prefs = SecurePrefs.get(context)
        when (intent.action) {
            ACTION_SENT -> {
                val success = resultCode == Activity.RESULT_OK
                val note = when (resultCode) {
                    Activity.RESULT_OK -> "قبلت الشبكة جزءًا من الرسالة"
                    SmsManager.RESULT_ERROR_RADIO_OFF -> "الهاتف في وضع الطيران"
                    SmsManager.RESULT_ERROR_NO_SERVICE -> "لا توجد شبكة"
                    SmsManager.RESULT_ERROR_NULL_PDU -> "خطأ في بناء الرسالة"
                    else -> "تعذر إرسال جزء من الرسالة (رمز $resultCode)"
                }
                ActionLog.recordSmsPart(prefs, logId, part, false, success, note)
            }
            ACTION_DELIVERED -> {
                // A delivery callback is a status report, not by itself proof of delivery.
                // Only GSM status 0 confirms delivery; unknown formats/statuses remain pending.
                val pdu = intent.getByteArrayExtra("pdu") ?: return
                val format = intent.getStringExtra("format") ?: runCatching {
                    val phone = context.getSystemService(TelephonyManager::class.java)
                    if (phone?.phoneType == TelephonyManager.PHONE_TYPE_GSM) "3gpp" else null
                }.getOrNull() ?: return
                if (format != "3gpp") return
                val message = runCatching { SmsMessage.createFromPdu(pdu, format) }.getOrNull() ?: return
                if (!message.isStatusReportMessage) return
                val status = message.status
                when {
                    status == 0 -> ActionLog.recordSmsPart(prefs, logId, part, true, true, "تقرير تسليم لأحد الأجزاء")
                    status in 0x40..0x7f -> ActionLog.recordSmsPart(prefs, logId, part, true, false, "تعذر تسليم أحد الأجزاء (رمز $status)")
                }
            }
        }
    }
}
