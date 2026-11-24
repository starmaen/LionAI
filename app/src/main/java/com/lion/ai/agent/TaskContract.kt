package com.lion.ai.agent

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * عقد الإنهاء الصريح: لا تُعتبر مهمة تنفيذية مكتملة لمجرد أن النموذج كتب نصاً بلا أداة.
 * يستدعي المزود `task_complete` مرة واحدة في الختام مع بنود المهمة وحالة كل بند ودليله،
 * فيقرأ التطبيق الحقيقة من هذا العقد بدل تخمين الاكتمال بالتعابير النمطية.
 */
internal object TaskContract {
    const val TOOL = "task_complete"
    private const val MAX_ITEMS = 20
    private const val MAX_TEXT = 200

    data class Item(val text: String, val status: String, val evidence: String)
    data class Contract(val summary: String, val items: List<Item>) {
        val open: List<Item> get() = items.filter { it.status != "done" }
        val allDone: Boolean get() = items.isNotEmpty() && open.isEmpty()
    }

    private fun status(raw: String): String = when (raw.trim().lowercase()) {
        "done", "completed", "complete", "ok", "تم", "منجز", "✅" -> "done"
        "failed", "fail", "error", "فشل" -> "failed"
        else -> "skipped"
    }

    /** يحلّل معاملات الأداة؛ يرمي IllegalArgumentException برسالة عربية واضحة عند الخلل. */
    fun parse(summary: String, items: JSONArray?): Contract {
        val out = mutableListOf<Item>()
        if (items != null) {
            for (i in 0 until minOf(items.length(), MAX_ITEMS)) {
                val e = items.opt(i)
                if (e is JSONObject) {
                    val text = e.optString("text").ifBlank { e.optString("item") }.trim()
                    if (text.isBlank()) continue
                    val st = status(e.optString("status", "done"))
                    val ev = e.optString("evidence").ifBlank { e.optString("proof") }.trim()
                    out.add(Item(text.take(MAX_TEXT), st, ev.take(MAX_TEXT)))
                } else if (e is String && e.isNotBlank()) {
                    out.add(Item(e.trim().take(MAX_TEXT), "done", ""))
                }
            }
        }
        if (out.isEmpty()) {
            throw IllegalArgumentException(
                "items مطلوب: بنود المهمة، كل بند {\"text\":\"...\",\"status\":\"done|skipped|failed\",\"evidence\":\"ملف/أداة/نتيجة\"}"
            )
        }
        // بند «منجز» بلا دليل لا يُقبل: يُعاد للنموذج ليذكر الدليل أو يغيّر حالته بصدق.
        val noProof = out.filter { it.status == "done" && it.evidence.isBlank() }
        if (noProof.isNotEmpty()) {
            throw IllegalArgumentException(
                "كل بند منجز يحتاج evidence (اسم الملف أو الأداة أو نتيجتها). ينقص: " +
                    noProof.take(5).joinToString("؛ ") { it.text.take(50) }
            )
        }
        return Contract(summary.trim().take(600), out)
    }

    fun render(c: Contract): String = buildString {
        append("🧾 عقد الإنهاء (").append(c.items.count { it.status == "done" }).append('/').append(c.items.size).append(" منجزة)\n")
        c.items.forEach {
            append(when (it.status) { "done" -> "✅ "; "failed" -> "❌ "; else -> "⏭️ " }).append(it.text)
            if (it.evidence.isNotBlank()) append(" — ").append(it.evidence)
            append('\n')
        }
    }.trimEnd()

    private fun key(chatId: String) = "contract_$chatId"

    fun save(prefs: SharedPreferences, chatId: String, c: Contract) {
        if (chatId.isBlank()) return
        val arr = JSONArray()
        c.items.forEach { arr.put(JSONObject().put("text", it.text).put("status", it.status).put("evidence", it.evidence)) }
        prefs.edit().putString(key(chatId), JSONObject().put("summary", c.summary).put("items", arr).toString()).apply()
    }

    fun load(prefs: SharedPreferences, chatId: String): Contract? {
        if (chatId.isBlank()) return null
        return runCatching {
            val o = JSONObject(prefs.getString(key(chatId), null) ?: return null)
            parse(o.optString("summary"), o.optJSONArray("items"))
        }.getOrNull()
    }

    fun clear(prefs: SharedPreferences, chatId: String) {
        if (chatId.isNotBlank()) prefs.edit().remove(key(chatId)).apply()
    }

    /** هل تحتاج هذه المهمة عقداً؟ مهمة تنفيذية بأدوات؛ الأسئلة والقراءة وحدها لا. */
    fun required(answerOnly: Boolean, readOnly: Boolean, toolsUsed: Boolean, mutationIntent: Boolean, okMutations: Int): Boolean =
        !answerOnly && !readOnly && toolsUsed && (mutationIntent || okMutations > 0)

    /** نص الختام المعتمد على العقد: ما تم وما لم يتم، من الحقيقة المسجلة لا من إنشاء النموذج. */
    fun closing(c: Contract): String = buildString {
        if (c.summary.isNotBlank()) append(c.summary).append("\n\n")
        append(render(c))
        if (c.open.isNotEmpty()) {
            append("\n\nلم يتم: ").append(c.open.joinToString("؛ ") { it.text.take(60) + if (it.evidence.isNotBlank()) " (" + it.evidence.take(60) + ")" else "" })
        }
    }
}
