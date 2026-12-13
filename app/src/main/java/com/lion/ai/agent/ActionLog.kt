package com.lion.ai.agent

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** حالة عنصر في سجل الرسائل والاتصالات، بنص عربي جاهز للعرض. */
object LogStatus {
    const val SENDING = "جارٍ الإرسال"
    const val SENT = "أُرسلت إلى الشبكة"
    const val DELIVERED = "وصلت إلى المستلم"
    const val FAILED = "فشل الإرسال"
    const val DELIVERY_FAILED = "فشل التسليم"
    const val UNCONFIRMED = "النتيجة غير مؤكدة"
    const val CALLING = "جارٍ الاتصال"
    const val TALKING = "قُرئ الطلب"
    const val DONE = "تمت المكالمة"
    const val NO_ANSWER = "لم يُرد"
    const val INCOMING = "رد وارد"
}

object LogDirection {
    const val OUT = "out"
    const val IN = "in"
}

data class ActionLogEntry(
    val id: Int = 0,
    val kind: ActionKind = ActionKind.SMS,
    val name: String = "",
    val number: String = "",
    val message: String = "",
    val at: Long = 0L,
    val status: String = "",
    val note: String = "",
    val reply: String = "",
    val replyAt: Long = 0L,
    val direction: String = LogDirection.OUT,
    val durationSec: Long = 0L,
    val smsSentParts: String = "",
    val smsDeliveredParts: String = ""
)

/**
 * سجل محلي لكل رسالة ومكالمة: الحالة الفعلية (أُرسلت/وصلت/فشلت/تمت)،
 * والرد الوارد من جهة الاتصال. كل شيء على الجهاز، ويمكن حذفه من الشاشة.
 */
object ActionLog {
    private const val KEY = "action_log_v1"
    private const val REPLY_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    /** يقارن رقمين بالاعتبار آخر 9 أرقام، فيتطابق +967771234567 مع 0771234567. */
    fun sameNumber(a: String, b: String): Boolean {
        val x = a.filter { it.isDigit() }
        val y = b.filter { it.isDigit() }
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        if (x.length < 9 || y.length < 9) return false
        return x.takeLast(9) == y.takeLast(9)
    }

    fun list(prefs: SharedPreferences): List<ActionLogEntry> {
        val raw = prefs.getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val out = mutableListOf<ActionLogEntry>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                out.add(
                    ActionLogEntry(
                        id = o.optInt("id"),
                        kind = ActionKind.fromKey(o.optString("kind", "sms")),
                        name = o.optString("name", ""),
                        number = o.optString("number", ""),
                        message = o.optString("text", ""),
                        at = o.optLong("at", 0L),
                        status = o.optString("status", ""),
                        note = o.optString("note", ""),
                        reply = o.optString("reply", ""),
                        replyAt = o.optLong("reply_at", 0L),
                        direction = o.optString("dir", LogDirection.OUT),
                        durationSec = o.optLong("dur", 0L),
                        smsSentParts = o.optString("sms_sent_parts", ""),
                        smsDeliveredParts = o.optString("sms_delivered_parts", "")
                    )
                )
            }
        } catch (_: Exception) {
            // سجل تالف لا يكسر الشاشة: تُتخطى العناصر غير المقروءة
        }
        return out.sortedByDescending { it.at }
    }

    private fun write(prefs: SharedPreferences, items: List<ActionLogEntry>) {
        val array = JSONArray()
        items.sortedByDescending { it.at }.forEach { e ->
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("kind", e.kind.key)
                    .put("name", e.name)
                    .put("number", e.number)
                    .put("text", e.message)
                    .put("at", e.at)
                    .put("status", e.status)
                    .put("note", e.note)
                    .put("reply", e.reply)
                    .put("reply_at", e.replyAt)
                    .put("dir", e.direction)
                    .put("dur", e.durationSec)
                    .put("sms_sent_parts", e.smsSentParts)
                    .put("sms_delivered_parts", e.smsDeliveredParts)
            )
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    fun newId(): Int = (System.currentTimeMillis() % 1_000_000_000L).toInt()

    /** يضيف عنصراً ويعيد معرّفه. */
    @Synchronized
    fun add(prefs: SharedPreferences, entry: ActionLogEntry): Int {
        val used = list(prefs).map { it.id }.toHashSet()
        var id = if (entry.id != 0) entry.id else newId().coerceAtLeast(1)
        while (id in used || id == 0) id = if (id == Int.MAX_VALUE) 1 else id + 1
        val saved = entry.copy(id = id, at = if (entry.at > 0) entry.at else System.currentTimeMillis())
        write(prefs, list(prefs) + saved)
        return id
    }

    @Synchronized
    fun update(
        prefs: SharedPreferences,
        id: Int,
        status: String? = null,
        note: String? = null,
        durationSec: Long? = null
    ) {
        if (id == 0) return
        val items = list(prefs)
        if (items.none { it.id == id }) return
        write(
            prefs,
            items.map {
                if (it.id != id) it else it.copy(
                    status = status ?: it.status,
                    note = note ?: it.note,
                    durationSec = durationSec ?: it.durationSec
                )
            }
        )
    }

    /** Initialize before calling SmsManager so even immediate callbacks have a durable state. */
    @Synchronized
    fun initSmsParts(prefs: SharedPreferences, id: Int, count: Int) {
        if (count <= 0) return
        val state = SmsPartState.initial(count)
        write(prefs, list(prefs).map {
            if (it.id == id) it.copy(smsSentParts = state.sent, smsDeliveredParts = state.delivered) else it
        })
    }

    @Synchronized
    fun recordSmsPart(prefs: SharedPreferences, id: Int, part: Int, delivery: Boolean, success: Boolean, note: String) {
        val items = list(prefs)
        val entry = items.firstOrNull { it.id == id } ?: return
        // Old pending intents did not contain a part number: do not claim a multipart outcome.
        if (entry.smsSentParts.isEmpty() || entry.smsDeliveredParts.length != entry.smsSentParts.length) return
        if (part !in entry.smsSentParts.indices) return
        val state = SmsPartState(entry.smsSentParts, entry.smsDeliveredParts).record(part, delivery, success)
        val status = state.status()
        val summary = when (status) {
            LogStatus.FAILED, LogStatus.DELIVERY_FAILED -> if (entry.status == status) entry.note else note
            LogStatus.DELIVERED -> "أكدت الشبكة تسليم جميع الأجزاء"
            LogStatus.SENT -> "قبلت الشبكة جميع الأجزاء؛ التسليم غير مكتمل أو غير مؤكد"
            else -> "أكدت الشبكة إرسال ${state.sent.count { it == '1' }} من ${state.sent.length} جزء"
        }
        write(prefs, items.map {
            if (it.id == id) it.copy(status = status, note = summary,
                smsSentParts = state.sent, smsDeliveredParts = state.delivered) else it
        })
    }

    /**
     * يربط رسالة واردة بآخر رسالة صادرة إلى نفس الرقم خلال أسبوع.
     * لا تُخزّن الرسائل الواردة غير المرتبطة برسالة صادرة من التطبيق.
     */
    @Synchronized
    fun attachReply(prefs: SharedPreferences, number: String, text: String, at: Long): Boolean {
        val items = list(prefs)
        val match = items.firstOrNull {
            it.direction == LogDirection.OUT && it.kind == ActionKind.SMS &&
                sameNumber(it.number, number) && at - it.at in 0..REPLY_WINDOW_MS
        }
        if (match != null) {
            write(prefs, items.map { if (it.id == match.id) it.copy(reply = text, replyAt = at) else it })
            // Preserve every incoming reply as its own entry, not only the latest one.
            add(prefs, ActionLogEntry(kind = ActionKind.SMS, name = match.name,
                number = number, message = text, at = at, status = LogStatus.INCOMING,
                direction = LogDirection.IN))
            return true
        }
        // Ignore unrelated incoming SMS; this log is for AI-originated communications.
        return false
    }

    @Synchronized
    fun delete(prefs: SharedPreferences, id: Int) {
        write(prefs, list(prefs).filter { it.id != id })
    }

    @Synchronized
    fun clear(prefs: SharedPreferences) {
        prefs.edit().remove(KEY).apply()
    }
}
