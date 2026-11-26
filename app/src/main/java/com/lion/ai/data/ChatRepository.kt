package com.lion.ai.data
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import com.lion.ai.Message
import com.lion.ai.agent.AgentSessions
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.ContextStore
import com.lion.ai.agent.PermissionStore

/**
 * titleSource: none = لا عنوان بعد، auto = من أول سطر في الرسالة،
 * ai = عنوان ذكي من النموذج، user = اسم كتبه المستخدم (لا يُستبدل أبداً).
 */
data class ChatMeta(
    val id: String,
    val title: String,
    val titleSource: String,
    val archived: Boolean,
    val updatedAt: Long,
    val count: Int,
    val mode: String = ChatMode.GENERAL.id
)

object ChatRepository {
    private const val KEY_META = "chats_meta_v2"
    const val DEFAULT_TITLE = "محادثة جديدة"

    /** كاش في الذاكرة: يمنع فك تشفير/تحليل JSON كامل عند كل رسالة أو تبديل محادثة. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, List<Message>>()

    fun newId(): String = "chat_" + System.currentTimeMillis()

    fun load(prefs: SharedPreferences, id: String): List<Message> =
        cache[id] ?: ChatStore.decode(prefs.getString("chat_$id", "") ?: "")
            .also { if (it.isNotEmpty()) cache[id] = it }

    fun all(prefs: SharedPreferences): List<ChatMeta> =
        read(prefs).sortedByDescending { it.updatedAt }

    fun get(prefs: SharedPreferences, id: String): ChatMeta? =
        read(prefs).firstOrNull { it.id == id }

    fun save(prefs: SharedPreferences, id: String, messages: List<Message>) {
        if (messages.isEmpty()) {
            cache.remove(id)
            return
        }
        cache[id] = messages
        lastPrefs = prefs
        pendingChats.add(id)
        schedulePersist()
        val list = read(prefs)
        val index = list.indexOfFirst { it.id == id }
        val old = list.getOrNull(index)
        var title = old?.title ?: DEFAULT_TITLE
        var source = old?.titleSource ?: "none"
        if (source == "none" || source == "auto") {
            val fallback = fallbackTitle(messages)
            if (fallback != null) {
                title = fallback
                source = "auto"
            }
        }
        val meta = ChatMeta(
            id = id,
            title = title,
            titleSource = source,
            archived = old?.archived ?: false,
            updatedAt = System.currentTimeMillis(),
            count = messages.size,
            mode = ContextStore.read(prefs, id).id
        )
        if (index >= 0) list[index] = meta else list.add(meta)
        write(prefs, list)
    }

    fun rename(prefs: SharedPreferences, id: String, newTitle: String): Boolean {
        val clean = newTitle.trim().replace(Regex("\\s+"), " ").take(60)
        if (clean.isEmpty()) return false
        val list = read(prefs)
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return false
        list[index] = list[index].copy(title = clean, titleSource = "user")
        write(prefs, list)
        return true
    }

    fun setAiTitle(prefs: SharedPreferences, id: String, title: String) {
        val list = read(prefs)
        val index = list.indexOfFirst { it.id == id }
        if (index < 0 || list[index].titleSource == "user") return
        list[index] = list[index].copy(title = title.take(60), titleSource = "ai")
        write(prefs, list)
    }

    fun setArchived(prefs: SharedPreferences, id: String, archived: Boolean) {
        val list = read(prefs)
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return
        list[index] = list[index].copy(archived = archived)
        write(prefs, list)
    }

    /** يمسح بيانات محادثة واحدة (بلا لمس قائمة الميتا) — يُستدعى من delete وdeleteAll. */
    private fun purge(prefs: SharedPreferences, id: String) {
        cache.remove(id)
        runCatching { ContextStore.remove(prefs, id) }
        runCatching { ManifestStore.delete(prefs, id) }
        runCatching { PipelineStore.delete(prefs, id) }
        runCatching { CheckpointStore.delete(prefs, id) }
        runCatching { PermissionStore.clear(prefs, id) }
        runCatching { AgentSessions.clear(id) }
        prefs.edit()
            .remove("chat_$id")
            .remove("chat_title_$id")
            .apply()
    }

    fun delete(prefs: SharedPreferences, id: String) {
        purge(prefs, id)
        val list = read(prefs).filter { it.id != id }
        val legacyIds = (prefs.getString("chat_ids", "") ?: "")
            .split(",")
            .filter { it.isNotBlank() && it != id }
            .joinToString(",")
        prefs.edit().putString("chat_ids", legacyIds).apply()
        write(prefs, list)
    }

    /**
     * حذف كل المحادثات دفعة واحدة (مع الأرشيف اختيارياً). تُستدعى من خيط الخلفية.
     * @return عدد المحادثات المحذوفة.
     */
    fun deleteAll(prefs: SharedPreferences, includeArchived: Boolean = true): Int {
        val all = read(prefs)
        val doomed = all.filter { includeArchived || !it.archived }
        doomed.forEach { purge(prefs, it.id) }
        val doomedIds = doomed.map { it.id }.toSet()
        val legacy = (prefs.getString("chat_ids", "") ?: "")
            .split(",")
            .filter { it.isNotBlank() && it !in doomedIds }
            .joinToString(",")
        prefs.edit().putString("chat_ids", legacy).apply()
        write(prefs, all.filter { it.id !in doomedIds })
        return doomed.size
    }

    fun setMode(prefs: SharedPreferences, id: String, mode: ChatMode): Boolean {
        ContextStore.write(prefs, id, mode)
        val list = read(prefs)
        val index = list.indexOfFirst { it.id == id }
        if (index >= 0) {
            list[index] = list[index].copy(mode = mode.id)
            write(prefs, list)
        }
        return true
    }

    fun modeOf(prefs: SharedPreferences, id: String): ChatMode = ContextStore.read(prefs, id)

    fun fallbackTitle(messages: List<Message>): String? {
        val first = messages.firstOrNull { it.isUser }?.text ?: return null
        val line = first.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.removePrefix("📎")
            ?.removePrefix("🖼️")
            ?.trim()
            .orEmpty()
        if (line.isEmpty()) return null
        return if (line.length > 40) line.take(40).trimEnd() + "…" else line
    }

    // ===== حفظ غير حاجب للواجهة =====
    // السبب: ترميز JSON + تشفير كل المحادثة + قائمة الميتا كان يجري على الخيط الرئيسي عند كل رسالة/رمز بث،
    // فتتأخر الأزرار. الآن: الذاكرة هي المرجع الفوري، والكتابة المشفّرة مجمّعة في خيط خلفية (400ms).
    private val persistLock = Any()
    private val pendingChats = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val persistScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var pendingMeta = false
    @Volatile private var metaCache: List<ChatMeta>? = null
    @Volatile private var lastPrefs: SharedPreferences? = null
    private val saver by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "lion-chat-saver").apply { isDaemon = true }
        }
    }

    private fun schedulePersist() {
        if (persistScheduled.compareAndSet(false, true)) {
            runCatching { saver.schedule({ drain() }, 400, java.util.concurrent.TimeUnit.MILLISECONDS) }
                .onFailure { persistScheduled.set(false); drain() }
        }
    }

    /** يُستدعى عند خروج التطبيق للخلفية كي لا يضيع شيء معلّق. */
    fun flushPending() = drain()

    private fun drain() { synchronized(persistLock) {
        persistScheduled.set(false)
        val p = lastPrefs ?: return@synchronized
        val ids = pendingChats.toList()
        ids.forEach { pendingChats.remove(it) }
        ids.forEach { id ->
            val msgs = cache[id] ?: return@forEach
            runCatching { p.edit().putString("chat_$id", ChatStore.encode(msgs)).apply() }
        }
        if (pendingMeta) {
            pendingMeta = false
            metaCache?.let { runCatching { p.edit().putString(KEY_META, encode(it)).apply() } }
        }
    } }

    private fun read(prefs: SharedPreferences): MutableList<ChatMeta> {
        metaCache?.let { return it.toMutableList() }
        if (!prefs.contains(KEY_META)) migrate(prefs)
        val list = decode(prefs.getString(KEY_META, "") ?: "").map { meta ->
            meta.copy(mode = ContextStore.read(prefs, meta.id).id)
        }
        if (metaCache == null) metaCache = list
        return (metaCache ?: list).toMutableList()
    }

    private fun write(prefs: SharedPreferences, list: List<ChatMeta>) {
        metaCache = list.toList()
        lastPrefs = prefs
        pendingMeta = true
        schedulePersist()
    }

    private fun migrate(prefs: SharedPreferences) {
        val ids = (prefs.getString("chat_ids", "") ?: "")
            .split(",")
            .filter { it.isNotBlank() }
            .toMutableList()
        if ("default" !in ids && !(prefs.getString("chat_default", "") ?: "").isBlank()) {
            ids.add(0, "default")
        }
        val now = System.currentTimeMillis()
        val distinct = ids.distinct()
        val list = distinct.mapIndexedNotNull { index, id ->
            val messages = load(prefs, id)
            if (messages.isEmpty()) return@mapIndexedNotNull null
            val stored = (prefs.getString("chat_title_$id", "") ?: "").trim()
            val good = stored.isNotEmpty() && stored != "محادثة" && stored != DEFAULT_TITLE
            ChatMeta(
                id = id,
                title = if (good) stored else (fallbackTitle(messages) ?: DEFAULT_TITLE),
                titleSource = "auto",
                archived = false,
                updatedAt = now - (distinct.size - index) * 1000L,
                count = messages.size,
                mode = ContextStore.read(prefs, id).id
            )
        }
        prefs.edit().putString(KEY_META, encode(list)).apply()
    }

    private fun encode(list: List<ChatMeta>): String {
        val array = JSONArray()
        list.forEach {
            array.put(
                JSONObject()
                    .put("id", it.id)
                    .put("title", it.title)
                    .put("src", it.titleSource)
                    .put("arch", it.archived)
                    .put("ts", it.updatedAt)
                    .put("n", it.count)
                    .put("m", it.mode)
            )
        }
        return array.toString()
    }

    private fun decode(raw: String): MutableList<ChatMeta> {
        val result = mutableListOf<ChatMeta>()
        if (raw.isBlank()) return result
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id", "")
                if (id.isEmpty()) continue
                result.add(
                    ChatMeta(
                        id = id,
                        title = item.optString("title", DEFAULT_TITLE).ifBlank { DEFAULT_TITLE },
                        titleSource = item.optString("src", "auto"),
                        archived = item.optBoolean("arch", false),
                        updatedAt = item.optLong("ts", 0L),
                        count = item.optInt("n", 0),
                        mode = item.optString("m", ChatMode.GENERAL.id)
                    )
                )
            }
        } catch (_: Exception) {
            // أفضل جهد: سجل تالف يُتخطى بصمت ويبقى بقية السجل صالحاً
        }
        return result
    }
}
