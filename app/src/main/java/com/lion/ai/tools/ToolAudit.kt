package com.lion.ai.tools
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import com.lion.ai.data.ContextHolder
import com.lion.ai.data.SecurePrefs

data class ToolAuditEntry(
    val at: Long,
    val name: String,
    val ok: Boolean,
    val summary: String,
    /** تفصيل اختياري للاستدعاءات المركّبة (mcp_call: خادم/أداة · زمن الاستجابة). */
    val detail: String = ""
)

/**
 * سجل مختصر لآخر عمليات الأدوات لعرضه في شاشة أدوات المطوّر.
 *
 * كان الاعتماد على الذاكرة فقط: يُمسح السجل كلما أُعيد تشغيل التطبيق أو الهاتف،
 * فيضيع أثر آخر فشل للأدوات بالضبط حين يحتاجه المستخدم للتشخيص. الآن يُحفظ في
 * prefs (حتى 60 سجلاً كحد أدنى للترميز) ويُحمّل عند أول وصول بعد كل تشغيل.
 * الكتابة بعد كل استدعاء رخيصة (سلسلة صغيرة، apply)، والقراءة من الذاكرة دائماً.
 */
object ToolAudit {
    private const val KEY = "tool_audit_json"
    private const val LIMIT = 60
    private val entries = ArrayDeque<ToolAuditEntry>()
    @Volatile private var loaded = false

    private fun prefs(): SharedPreferences? =
        runCatching { ContextHolder.peek()?.let { SecurePrefs.get(it) } }.getOrNull()

    private fun deserialize(raw: String): List<ToolAuditEntry> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ToolAuditEntry(
                    at = o.optLong("at"),
                    name = o.optString("name"),
                    ok = o.optBoolean("ok"),
                    summary = o.optString("summary"),
                    detail = o.optString("detail")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun serialize(): String {
        val arr = JSONArray()
        synchronized(entries) {
            entries.forEach { e ->
                arr.put(
                    JSONObject().put("at", e.at).put("name", e.name)
                        .put("ok", e.ok).put("summary", e.summary)
                        .put("detail", e.detail)
                )
            }
        }
        return arr.toString()
    }

    fun add(name: String, ok: Boolean, output: String) {
        addEntry(ToolAuditEntry(System.currentTimeMillis(), name, ok, output.replace(Regex("\\s+"), " ").trim().take(220)))
    }

    /**
     * تسجيل استدعاءات mcp_call بتفصيلها الكامل: الخادم والأداة وزمن الاستجابة والنتيجة.
     * كان mcp_call يُسجَّل باسم الأداة فقط دون معرفة الخادم ولا الزمن، فتعذّر تحليل
     * «أي خادم قدّم المعلومة الدقيقة فعلاً» من شاشة أدوات المطوّر.
     */
    fun addMcp(server: String, tool: String, ok: Boolean, ms: Long, output: String) {
        addEntry(
            ToolAuditEntry(
                System.currentTimeMillis(),
                "mcp_call",
                ok,
                output.replace(Regex("\\s+"), " ").trim().take(220),
                "$server/$tool · ${ms}ms"
            )
        )
    }

    private fun addEntry(entry: ToolAuditEntry) {
        synchronized(entries) {
            if (!loaded) {
                loaded = true
                prefs()?.let { p ->
                    val raw = runCatching { p.getString(KEY, "") ?: "" }.getOrDefault("")
                    deserialize(raw).forEach { entries.addLast(it) }
                }
            }
            entries.addFirst(entry)
            while (entries.size > LIMIT) entries.removeLast()
        }
        prefs()?.let { p -> runCatching { p.edit().putString(KEY, serialize()).apply() } }
    }

    fun recent(limit: Int = 20): List<ToolAuditEntry> = synchronized(entries) {
        entries.take(limit.coerceIn(1, LIMIT))
    }

    /** أسماء آخر [n] أدوات مستدعاة (لأجل ترجيح Top-K: الأداة المستخدمة حديثاً تسبق غيرها). */
    fun recentNames(n: Int = 10): Set<String> = synchronized(entries) {
        entries.take(n).map { it.name }.toSet()
    }

    fun clear() {
        synchronized(entries) { entries.clear(); loaded = true }
        prefs()?.let { p -> runCatching { p.edit().remove(KEY).apply() } }
    }
}
