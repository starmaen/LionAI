package com.lion.ai.agent
import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import com.lion.ai.AlarmActivity
import com.lion.ai.MainActivity
import com.lion.ai.data.SecurePrefs
import com.lion.ai.ReminderActionReceiver
import com.lion.ai.ScheduledActionReceiver

object SmsSender {
    @Suppress("DEPRECATION")
    fun send(context: Context, phone: String, text: String): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) return false
        return try {
            val sms = (if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(SmsManager::class.java)
            } else {
                null
            }) ?: SmsManager.getDefault()
            val parts = sms.divideMessage(text)
            if (parts.size > 1) {
                sms.sendMultipartTextMessage(phone, null, parts, null, null)
            } else {
                sms.sendTextMessage(phone, null, text, null, null)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * يرسل الرسالة ويسجّل حالتها الحقيقية: أُرسلت إلى الشبكة، وصلت، أو فشلت.
     * يعيد معرّف السجل، أو 0 إذا لم تُرسل.
     */
    @Suppress("DEPRECATION")
    fun sendTracked(
        context: Context,
        prefs: SharedPreferences,
        phone: String,
        name: String,
        text: String,
        at: Long = System.currentTimeMillis(),
        subId: Int = -1
    ): Int {
        val logId = ActionLog.add(
            prefs,
            ActionLogEntry(
                kind = ActionKind.SMS,
                name = name.ifBlank { phone },
                number = phone,
                message = text,
                at = at,
                status = LogStatus.SENDING
            )
        )
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActionLog.update(prefs, logId, LogStatus.FAILED, "صلاحية إرسال الرسائل غير ممنوحة")
            return 0
        }
        return try {
            val selected = SimCards.resolve(context, subId)
            val sms = SimCards.smsManager(context, selected)
            ActionLog.update(prefs, logId, note = "طلب عبر ${SimCards.nameOf(context, selected)}؛ بانتظار الشبكة")
            val parts = sms.divideMessage(text)
            require(parts.isNotEmpty()) { "الرسالة فارغة" }
            ActionLog.initSmsParts(prefs, logId, parts.size)
            val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            // تقرير التسليم يحتاج PendingIntent قابلاً للتعديل من النظام (أندرويد 12+)
            val mutable = if (Build.VERSION.SDK_INT >= 31) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            val deliveryIntents = ArrayList<PendingIntent>(parts.size)
            for (i in parts.indices) {
                sentIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        0,
                        Intent(context, SmsStatusReceiver::class.java)
                            .setAction(SmsStatusReceiver.ACTION_SENT)
                            .setData(Uri.parse("lion-sms://sent/$logId/$i"))
                            .putExtra("logId", logId)
                            .putExtra("part", i),
                        immutable
                    )
                )
                deliveryIntents.add(
                    PendingIntent.getBroadcast(
                        context,
                        0,
                        Intent(context, SmsStatusReceiver::class.java)
                            .setAction(SmsStatusReceiver.ACTION_DELIVERED)
                            .setData(Uri.parse("lion-sms://delivery/$logId/$i"))
                            .putExtra("logId", logId)
                            .putExtra("part", i),
                        mutable
                    )
                )
            }
            if (parts.size > 1) {
                sms.sendMultipartTextMessage(phone, null, parts, sentIntents, deliveryIntents)
            } else {
                sms.sendTextMessage(phone, null, text, sentIntents[0], deliveryIntents[0])
            }
            logId
        } catch (e: Exception) {
            ActionLog.update(prefs, logId, LogStatus.FAILED, e.message ?: "خطأ غير معروف")
            0
        }
    }
}

object AlarmIntents {
    fun forReminder(context: Context, id: Int, text: String, at: Long): Intent =
        Intent(context, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("id", id)
            .putExtra("text", text)
            .putExtra("at", at)
}

object Notifier {
    // قناتان جديدتان: قناة منبّه بصوت المنبه الحقيقي، وقناة عادية للإشعارات الأخرى
    private const val CHANNEL_ALARM = "lion_alarm_v3"
    private const val CHANNEL_GENERAL = "lion_general_v3"

    fun enabled(context: Context): Boolean =
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun ensureChannels(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val alarm = NotificationChannel(CHANNEL_ALARM, "منبه التذكيرات", NotificationManager.IMPORTANCE_HIGH)
        alarm.description = "تذكيرات بصوت منبه وإشعار ظاهر على الشاشة"
        alarm.enableVibration(true)
        alarm.vibrationPattern = longArrayOf(0, 700, 400, 700, 400, 700)
        alarm.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        alarm.setSound(
            alarmUri,
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        manager.createNotificationChannel(alarm)

        val general = NotificationChannel(CHANNEL_GENERAL, "إشعارات Lion AI", NotificationManager.IMPORTANCE_HIGH)
        general.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        manager.createNotificationChannel(general)
    }

    /**
     * alarmIntent != null يعني تذكيراً بصوت منبه: إشعار يظهر منبثقاً ويكرر الصوت،
     * وعند قفل الشاشة تُفتح شاشة المنبه كاملة.
     */
    fun show(
        context: Context,
        id: Int,
        title: String,
        text: String,
        contentIntent: PendingIntent? = null,
        snoozeText: String? = null,
        alarmIntent: Intent? = null
    ): Boolean {
        return try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            ensureChannels(manager)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val alarmPending = alarmIntent?.let { PendingIntent.getActivity(context, id, it, flags) }
            val content = contentIntent ?: alarmPending ?: PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java).apply {
                    this.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                flags
            )
            val builder = NotificationCompat.Builder(
                context,
                if (alarmIntent != null) CHANNEL_ALARM else CHANNEL_GENERAL
            )
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(text.lineSequence().firstOrNull().orEmpty())
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(if (alarmIntent != null) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(content)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setAutoCancel(true)
            if (alarmPending != null) {
                builder.setFullScreenIntent(alarmPending, true)
                builder.setTimeoutAfter(60_000L)
            }
            if (snoozeText != null) {
                fun action(code: Int, act: String, minutes: Int): PendingIntent =
                    PendingIntent.getBroadcast(
                        context,
                        id * 4 + code,
                        Intent(context, ReminderActionReceiver::class.java)
                            .setAction(act)
                            .putExtra("id", id)
                            .putExtra("text", snoozeText)
                            .putExtra("minutes", minutes),
                        flags
                    )
                builder.addAction(android.R.drawable.ic_menu_recent_history, "بعد 10 دقائق", action(1, ReminderActionReceiver.ACTION_SNOOZE, 10))
                builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "✔ تم", action(2, ReminderActionReceiver.ACTION_DONE, 0))
            }
            val notification = builder.build()
            if (alarmIntent != null) {
                // يكرر الصوت حتى يتفاعل المستخدم أو تنتهي المهلة
                notification.flags = notification.flags or Notification.FLAG_INSISTENT
            }
            manager.notify(id, notification)
            true
        } catch (e: Exception) {
            false
        }
    }
}

/**
 * قدرة التطبيق على فتح شاشة الاتصال من الخلفية بلا لمس:
 * إشعار ملء الشاشة، أو صلاحية «الظهور فوق التطبيقات».
 */
object BgStart {
    fun canFullScreen(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        return runCatching { manager.canUseFullScreenIntent() }.getOrDefault(false)
    }

    fun canOverlay(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    /** null إن كانت المكالمات المجدولة ستبدأ وحدها. وإلا يفتح الإعداد المناسب ويعيد نص المساعدة. */
    fun ensure(context: Context): String? {
        if (canFullScreen(context) || canOverlay(context)) return null
        val overlay = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + context.packageName)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(overlay) }
        return "⚠️ اسمح بـ«الظهور فوق التطبيقات» لـ Lion مرة واحدة، لتبدأ المكالمات المجدولة من نفسها بلا لمس."
    }
}

/** Persist claims before executing paid actions. A crash leaves an uncertain claim, not an automatic retry. */
object FiredTracker {
    private const val KEY = "scheduled_claims_v1"

    @Synchronized
    fun mark(prefs: SharedPreferences, id: Int, at: Long): Boolean {
        if (id == 0 || at <= 0L) return false
        val key = "$id:$at"
        val claims = prefs.getStringSet(KEY, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (key in claims) return false
        claims.add(key)
        return prefs.edit().putStringSet(KEY, claims).commit()
    }

    @Synchronized
    fun markCallStart(prefs: SharedPreferences, id: Int, at: Long): Boolean {
        val key = "call:$id:$at"
        val claims = prefs.getStringSet(KEY, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (key in claims) return false
        claims.add(key)
        return prefs.edit().putStringSet(KEY, claims).commit()
    }

    @Synchronized
    fun isMarked(prefs: SharedPreferences, id: Int, at: Long): Boolean =
        prefs.getStringSet(KEY, emptySet())?.contains("$id:$at") == true
}

object ActionRunner {
    fun fire(context: Context, item: ScheduledItem) {
        when (item.kind) {
            ActionKind.REMINDER -> {
                val task = item.text.ifBlank { "حان موعد التذكير" }
                Notifier.show(
                    context, item.id, "حان موعد التذكير",
                    task + "\n🕐 الموعد: " + TimeFmt.clock(item.whenMillis),
                    snoozeText = task,
                    alarmIntent = AlarmIntents.forReminder(context, item.id, task, item.whenMillis)
                )
            }

            ActionKind.SMS -> {
                val prefs = SecurePrefs.get(context)
                val logId = SmsSender.sendTracked(
                    context, prefs, item.number, item.name, item.text, item.whenMillis, item.subId
                )
                Notifier.show(
                    context,
                    item.id,
                    if (logId != 0) "📨 قُدّم طلب إرسال رسالة إلى ${item.name}" else "⚠️ تعذر إرسال الرسالة إلى ${item.name}",
                    item.text
                )
            }

            ActionKind.CALL -> {
                // المكالمة الآلية تحتاج شاشة نشاط، ولا يُسمح بذلك من الخلفية على أندرويد 10+.
                // نفتح إشعار منبّه ملء الشاشة، والتطبيق يبدأ الاتصال ويقرأ الطلب فور فتحه.
                // ومع صلاحية «الظهور فوق التطبيقات» تُفتح الشاشة مباشرة بلا لمس.
                val prefs = SecurePrefs.get(context)
                val open = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra("voice_call_number", item.number)
                    .putExtra("voice_call_name", item.name)
                    .putExtra("voice_call_text", item.text)
                    .putExtra("voice_call_hangup", prefs.getBoolean("voice_call_hangup", true))
                    .putExtra("voice_call_sub", item.subId)
                    .putExtra("voice_call_schedule_id", item.id)
                    .putExtra("voice_call_schedule_at", item.whenMillis)
                if (!BgStart.canFullScreen(context) && BgStart.canOverlay(context)) {
                    val started = runCatching { context.startActivity(open) }.isSuccess
                    if (started) return
                }
                val pending = PendingIntent.getActivity(
                    context, item.id, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                Notifier.show(
                    context, item.id,
                    "📞 اتصال مجدول بـ ${item.name}",
                    "افتح الإشعار لمتابعة طلب الاتصال؛ وصول الصوت غير مضمون: ${item.text}",
                    pending,
                    alarmIntent = open
                )
            }
        }
    }

    fun missed(context: Context, item: ScheduledItem) {
        val label = when (item.kind) {
            ActionKind.REMINDER -> "فاتك تذكير"
            ActionKind.SMS -> "⚠️ لم تُرسل الرسالة المجدولة إلى ${item.name} (فات موعدها)"
            ActionKind.CALL -> "⚠️ فاتك الاتصال المجدول بـ ${item.name}"
        }
        Notifier.show(context, item.id, label, item.text.ifBlank { item.name })
    }
}

object Scheduler {
    private const val KEY = "scheduled_items_v1"

    fun newId(): Int = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()

    fun list(prefs: SharedPreferences): List<ScheduledItem> {
        val raw = prefs.getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val result = mutableListOf<ScheduledItem>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                result.add(
                    ScheduledItem(
                        id = o.optInt("id"),
                        kind = ActionKind.fromKey(o.optString("kind")),
                        whenMillis = o.optLong("at"),
                        name = o.optString("name"),
                        number = o.optString("number"),
                        text = o.optString("text"),
                        repeatMs = o.optLong("rep", 0L),
                        subId = o.optInt("sub", -1)
                    )
                )
            }
        } catch (_: Exception) {
            // أفضل جهد: إدخال مجدول تالف يُتخطى ويبقى البقية صالحة
        }
        return result.sortedBy { it.whenMillis }
    }

    private fun write(prefs: SharedPreferences, items: List<ScheduledItem>) {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("kind", it.kind.key)
                    .put("at", it.whenMillis)
                    .put("name", it.name)
                    .put("number", it.number)
                    .put("text", it.text)
                    .put("rep", it.repeatMs)
                    .put("sub", it.subId)
            )
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    /** يعيد null عند النجاح أو نص الخطأ. */
    fun add(context: Context, prefs: SharedPreferences, item: ScheduledItem): String? {
        write(prefs, list(prefs) + item)
        val error = schedule(context, item)
        if (error != null) removeFromStore(prefs, item.id)
        return error
    }

    fun cancel(context: Context, prefs: SharedPreferences, id: Int) {
        val item = list(prefs).firstOrNull { it.id == id }
        if (item != null) {
            runCatching {
                val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                manager.cancel(pendingFor(context, item))
            }
        }
        removeFromStore(prefs, id)
    }

    fun removeFromStore(prefs: SharedPreferences, id: Int) {
        write(prefs, list(prefs).filter { it.id != id })
    }

    /** بعد تنفيذ عنصر: التكراري يُجدول لموعده القادم، وغير التكراري يُحذف. */
    fun afterFire(context: Context, prefs: SharedPreferences, item: ScheduledItem) {
        if (item.repeatMs <= 0) {
            removeFromStore(prefs, item.id)
            return
        }
        val now = System.currentTimeMillis()
        val steps = ((now + 1000 - item.whenMillis) / item.repeatMs) + 1
        val updated = item.copy(whenMillis = item.whenMillis + steps * item.repeatMs)
        write(prefs, list(prefs).filter { it.id != item.id } + updated)
        schedule(context, updated)
    }

    fun rescheduleAll(context: Context, prefs: SharedPreferences) {
        val now = System.currentTimeMillis()
        list(prefs).forEach { item ->
            if (item.whenMillis > now) {
                schedule(context, item)
            } else if (FiredTracker.mark(prefs, item.id, item.whenMillis)) {
                if (now - item.whenMillis <= 10 * 60_000L) {
                    ActionRunner.fire(context, item)
                    if (item.kind != ActionKind.CALL) afterFire(context, prefs, item)
                } else {
                    // Keep missed entries visible; stale paid actions must not be sent silently.
                    ActionRunner.missed(context, item)
                }
            }
            // Claimed but unfinished: keep for user inspection; do not automatically duplicate it.
        }
    }

    private fun pendingFor(context: Context, item: ScheduledItem): PendingIntent {
        val intent = Intent(context, ScheduledActionReceiver::class.java)
            .putExtra("id", item.id)
            .putExtra("kind", item.kind.key)
            .putExtra("name", item.name)
            .putExtra("number", item.number)
            .putExtra("text", item.text)
            .putExtra("at", item.whenMillis)
            .putExtra("rep", item.repeatMs)
            .putExtra("sub", item.subId)
        return PendingIntent.getBroadcast(
            context,
            item.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun schedule(context: Context, item: ScheduledItem): String? {
        return try {
            val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = pendingFor(context, item)
            // setAlarmClock لا يحتاج صلاحية المنبهات الدقيقة، ولا يتأخر في وضع توفير الطاقة
            val show = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(item.whenMillis, show), pending)
            null
        } catch (e: Exception) {
            try {
                val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.whenMillis, pendingFor(context, item))
                null
            } catch (e2: Exception) {
                e2.message ?: e2.javaClass.simpleName
            }
        }
    }
}
