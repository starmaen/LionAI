package com.lion.ai.agent

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.lion.ai.data.SecurePrefs

/** يستقبل نتيجة الإرسال والتسليم من الشبكة ويحدّث السجل بالحالة الحقيقية. */
class SmsStatusReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SENT = "com.lion.ai.SMS_SENT"
        const val ACTION_DELIVERED = "com.lion.ai.SMS_DELIVERED"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val logId = intent.getIntExtra("logId", 0)
        if (logId == 0) return
        val prefs = SecurePrefs.get(context)
        when (intent.action) {
            ACTION_SENT -> when (resultCode) {
                Activity.RESULT_OK ->
                    ActionLog.update(prefs, logId, LogStatus.SENT, "قبلتها شبكة الهاتف")
                SmsManager.RESULT_ERROR_RADIO_OFF ->
                    ActionLog.update(prefs, logId, LogStatus.FAILED, "الهاتف في وضع الطيران")
                SmsManager.RESULT_ERROR_NO_SERVICE ->
                    ActionLog.update(prefs, logId, LogStatus.FAILED, "لا توجد شبكة")
                SmsManager.RESULT_ERROR_NULL_PDU ->
                    ActionLog.update(prefs, logId, LogStatus.FAILED, "خطأ في بناء الرسالة")
                else ->
                    ActionLog.update(prefs, logId, LogStatus.FAILED, "رفضت الشبكة إرسال الرسالة")
            }

            ACTION_DELIVERED -> {
                if (resultCode == Activity.RESULT_OK) {
                    ActionLog.update(prefs, logId, LogStatus.DELIVERED, "أكّدت الشبكة وصولها")
                }
            }
        }
    }
}
