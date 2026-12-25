package com.lion.ai.agent
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** خطة مهام قصيرة يكتبها المزود لتتبّع التقدّم في المهام الطويلة (مثل TodoWrite في Claude Code). */
internal object TodoPlan {
    data class Item(val text: String, val status: String)

    private const val MAX_ITEMS = 20
    private const val MAX_TEXT = 160

    private fun status(raw: String): String = when (raw.trim().lowercase()) {
        "done", "completed", "complete", "finished", "✓", "✅", "منجز", "تم" -> "done"
        "in_progress", "in-progress", "active", "doing", "current", "جارٍ", "جاري" -> "in_progress"
        else -> "pending"
    }

    fun parse(items: JSONArray?): List<Item> {
        if (items == null || items.length() == 0) {
            throw IllegalArgumentException("items مطلوب: مصفوفة خطوات، كل عنصر {\"text\":\"...\",\"status\":\"pending|in_progress|done\"}")
        }
        val out = mutableListOf<Item>()
        for (i in 0 until minOf(items.length(), MAX_ITEMS)) {
            when (val e = items.opt(i)) {
                is JSONObject -> {
                    val t = e.optString("text").ifBlank { e.optString("content") }.trim()
                    if (t.isNotBlank()) out.add(Item(t.take(MAX_TEXT), status(e.optString("status"))))
                }
                is String -> if (e.isNotBlank()) out.add(Item(e.trim().take(MAX_TEXT), "pending"))
            }
        }
        if (out.isEmpty()) throw IllegalArgumentException("لا توجد خطوات صالحة في items")
        return out
    }

    fun render(list: List<Item>): String {
        val done = list.count { it.status == "done" }
        return buildString {
            append("📋 الخطة (").append(done).append('/').append(list.size).append(" منجزة)\n")
            list.forEach {
                append(when (it.status) { "done" -> "✅ "; "in_progress" -> "🔄 "; else -> "⬜ " }).append(it.text).append('\n')
            }
        }.trimEnd()
    }

    fun save(prefs: SharedPreferences, chatId: String, list: List<Item>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("text", it.text).put("status", it.status)) }
        prefs.edit().putString("todo_" + chatId, arr.toString()).apply()
    }

    fun load(prefs: SharedPreferences, chatId: String): List<Item> = runCatching {
        parse(JSONArray(prefs.getString("todo_" + chatId, "[]")))
    }.getOrDefault(emptyList())


    /**
     * بوابة الخطة: تعديل بلا خطة مكتوبة = تنفيذ أعمى. تُفحص قبل أول أداة تعديل في المهمة،
     * فإن لم تكن هناك خطة محفوظة لهذه المحادثة ولم يكتبها المزود بعد، تُعاد رسالة توجيه واحدة
     * إلى todo_write بدل تنفيذ التعديل. لا تُمنع القراءة ولا الأسئلة ولا المهام القصيرة التي
     * كتب المزود خطتها فعلاً. وضع الوسائط بلا خطة إطلاقاً.
     *
     * @return نص التوجيه إن لزم المنع، أو null إن كان التنفيذ مسموحاً.
     */
    fun gate(prefs: SharedPreferences, chatId: String, mutationRequested: Boolean, planWritten: Boolean, suggest: String = ""): String? {
        if (!mutationRequested || planWritten || chatId.isBlank()) return null
        val mode = prefs.getString("chat_mode_$chatId", null) ?: prefs.getString("default_chat_mode", null)
        if (mode == ChatMode.MEDIA.id) return null
        if (load(prefs, chatId).isNotEmpty()) return null
        return "⛔ لا تعديل قبل خطة مكتوبة. استدعِ todo_write أولاً بخطوات المهمة " +
            "(بند لكل مطلوب، وحالة أول بند in_progress)، ثم أعد المحاولة. " +
            "الخطة شرط مسبق لأول أداة تعديل في المهمة، لا اختيار." +
            (if (suggest.isBlank()) "" else "\nانسخ هذه الخطة كما هي (احذف ما لا يلزم طلبك فقط):\n$suggest")
    }
}
