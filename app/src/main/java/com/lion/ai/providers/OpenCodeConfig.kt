package com.lion.ai.providers
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.lion.ai.data.LinuxEnv
import com.lion.ai.tools.FileTools

/**
 * إعداد OpenCode العام (opencode.json) داخل بيئة Alpine: خوادم MCP والوكلاء المخصصون.
 * الدوال النقية (بلا ملفات) قابلة للاختبار؛ التطبيق على القرص يمر دائماً عبر [applyAndVerify]
 * الذي يعيد تشغيل الخادم ويستعيد النسخة السابقة تلقائياً إن رفض OpenCode الإعداد الجديد.
 */
object OpenCodeConfig {
    private const val SCHEMA = "https://opencode.ai/config.json"
    private val NAME = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")

    /** OpenCode يبدأ MCP المحلي بـ 5ث فقط افتراضياً، وهذا لا يكفي لـ npx/node تحت proot. */
    const val LOCAL_MCP_TIMEOUT_MS = 90_000
    const val REMOTE_MCP_TIMEOUT_MS = 30_000

    /**
     * داخل proot لا يوجد إلا /workspace؛ مسار الهاتف الحقيقي (/data/user/0/<pkg>/files/workspace)
     * غير موجود هناك فيفشل تشغيل الخادم بصمت. نحوّله إلى مسار البيئة.
     */
    private val HOST_WORKSPACE = Regex("(?:/d)?/data/(?:user/\\d+|data)/[A-Za-z0-9_.]+/files/+workspace")

    internal fun guestPath(text: String): String = HOST_WORKSPACE.replace(text, "/workspace")

    data class McpEntry(val name: String, val type: String, val target: String, val enabled: Boolean)
    data class AgentEntry(val name: String, val description: String)
    data class ProviderEntry(val id: String, val name: String, val baseUrl: String, val models: List<String>, val hasKey: Boolean)

    fun validName(name: String): Boolean = NAME.matches(name.trim().lowercase())

    // ───────────── دوال نقية ─────────────

    /**
     * رابط http(s) = خادم بعيد، وإلا أمر محلي يُقسَّم على المسافات.
     * extras اختياري: سطر لكل عنصر. للبعيد ترويسات «Authorization: Bearer xxx»،
     * وللمحلي متغيرات بيئة «KEY=قيمة» (تُكتب في environment فلا حاجة لحيلة env داخل الأمر).
     */
    fun addMcp(config: JSONObject, name: String, target: String, extras: String = ""): JSONObject {
        val id = name.trim().lowercase()
        require(validName(id)) { "اسم غير صالح: أحرف إنجليزية صغيرة وأرقام و - _ فقط" }
        val clean = target.trim()
        require(clean.isNotBlank()) { "أدخل الأمر أو الرابط" }
        val entry = JSONObject().put("enabled", true)
        if (clean.startsWith("http://") || clean.startsWith("https://")) {
            entry.put("type", "remote").put("url", clean).put("timeout", REMOTE_MCP_TIMEOUT_MS)
            val headers = parsePairs(extras, ':', '=')
            if (headers.length() > 0) entry.put("headers", headers).put("oauth", false)
        } else {
            val parts = clean.split(Regex("\\s+")).filter { it.isNotBlank() }.map(::guestPath)
            entry.put("type", "local").put("command", JSONArray(parts)).put("timeout", LOCAL_MCP_TIMEOUT_MS)
            val env = parsePairs(guestPath(extras), '=', ':')
            if (env.length() > 0) entry.put("environment", env)
        }
        return withSection(config, "mcp") { it.put(id, entry) }
    }

    /** يحوّل أسطراً «مفتاح<فاصل>قيمة» إلى JSON؛ الفاصل الأول المطابق هو المعتمد. */
    internal fun parsePairs(text: String, primary: Char, secondary: Char): JSONObject {
        val out = JSONObject()
        text.lines().map { it.trim() }.filter { it.isNotBlank() }.forEach { line ->
            val at = line.indexOf(primary).takeIf { it > 0 } ?: line.indexOf(secondary)
            require(at > 0) { "سطر غير صالح (استخدم مفتاح$primary قيمة): $line" }
            val key = line.substring(0, at).trim()
            require(key.isNotBlank()) { "اسم فارغ في السطر: $line" }
            out.put(key, line.substring(at + 1).trim())
        }
        return out
    }

    /** يصلح الإدخالات القديمة: مسارات الهاتف → /workspace، وإضافة مهلة تشغيل كافية إن غابت. */
    fun normalizeMcp(config: JSONObject): JSONObject {
        val out = copyOf(config)
        val mcp = out.optJSONObject("mcp") ?: return out
        mcp.keys().asSequence().toList().forEach { name ->
            val e = mcp.optJSONObject(name) ?: return@forEach
            e.optJSONArray("command")?.let { cmd ->
                val fixed = JSONArray()
                for (i in 0 until cmd.length()) fixed.put(guestPath(cmd.optString(i)))
                e.put("command", fixed)
            }
            e.optJSONObject("environment")?.let { env ->
                env.keys().asSequence().toList().forEach { k -> env.put(k, guestPath(env.optString(k))) }
            }
            if (e.optString("type", "local") == "remote") {
                val url = e.optString("url")
                if (url.startsWith("/http")) e.put("url", url.trimStart('/'))
                if (e.has("headers") && !e.has("oauth")) e.put("oauth", false)
            }
            if (!e.has("timeout")) {
                e.put("timeout", if (e.optString("type", "local") == "remote") REMOTE_MCP_TIMEOUT_MS else LOCAL_MCP_TIMEOUT_MS)
            }
        }
        return out
    }

    data class LocalMcpSpec(val name: String, val command: List<String>, val env: Map<String, String>)

    fun localMcpSpecs(config: JSONObject): List<LocalMcpSpec> {
        val mcp = config.optJSONObject("mcp") ?: return emptyList()
        return mcp.keys().asSequence().sorted().mapNotNull { key ->
            val e = mcp.optJSONObject(key) ?: return@mapNotNull null
            if (e.optString("type", "local") == "remote") return@mapNotNull null
            val cmd = e.optJSONArray("command") ?: return@mapNotNull null
            val env = e.optJSONObject("environment")
            LocalMcpSpec(
                key,
                (0 until cmd.length()).map { cmd.optString(it) },
                env?.keys()?.asSequence()?.associateWith { env.optString(it) }.orEmpty()
            )
        }.toList()
    }

    /** الإعداد الفعلي لخادم معيّن للعرض، مع إخفاء قيم الترويسات والمتغيرات (يبقى ظاهراً نوعها فقط). */
    fun describeMcp(config: JSONObject, name: String): String {
        val e = config.optJSONObject("mcp")?.optJSONObject(name) ?: return "لا يوجد إعداد باسم $name"
        val out = JSONObject(e.toString())
        out.optJSONObject("headers")?.let { h ->
            h.keys().asSequence().toList().forEach { k -> h.put(k, h.optString(k).take(7) + "***") }
        }
        out.optJSONObject("environment")?.let { env ->
            env.keys().asSequence().toList().forEach { k -> env.put(k, "***") }
        }
        return out.toString(2)
    }

    fun removeMcp(config: JSONObject, name: String): JSONObject = withoutKey(config, "mcp", name.trim().lowercase())

    fun mcpList(config: JSONObject): List<McpEntry> {
        val mcp = config.optJSONObject("mcp") ?: return emptyList()
        return mcp.keys().asSequence().sorted().map { key ->
            val e = mcp.optJSONObject(key) ?: JSONObject()
            val type = e.optString("type", "local")
            val target = if (type == "remote") e.optString("url") else {
                val cmd = e.optJSONArray("command")
                if (cmd == null) "" else (0 until cmd.length()).joinToString(" ") { cmd.optString(it) }
            }
            McpEntry(key, type, target, e.optBoolean("enabled", true))
        }.toList()
    }

    /** منصة OpenAI-Compatible مخصصة داخل OpenCode (قسم provider في opencode.json). */
    fun addProvider(config: JSONObject, id: String, name: String, baseUrl: String, apiKey: String, models: String): JSONObject {
        val pid = id.trim().lowercase()
        require(validName(pid)) { "المعرّف: أحرف إنجليزية صغيرة وأرقام و - _ فقط" }
        var url = baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions").trimEnd('/')
        require(url.startsWith("https://") || url.startsWith("http://")) { "الرابط يجب أن يبدأ بـ https://" }
        val list = models.split(',', '\n', '،').map { it.trim() }.filter { it.isNotBlank() }.distinct()
        require(list.isNotEmpty()) { "اكتب موديلاً واحداً على الأقل (مفصولة بفواصل)" }
        val options = JSONObject().put("baseURL", url)
        if (apiKey.isNotBlank()) options.put("apiKey", apiKey.trim())
        val modelsJson = JSONObject()
        list.forEach { modelsJson.put(it, JSONObject().put("name", it)) }
        val entry = JSONObject()
            .put("npm", "@ai-sdk/openai-compatible")
            .put("name", name.trim().ifBlank { pid })
            .put("options", options)
            .put("models", modelsJson)
        return withSection(config, "provider") { it.put(pid, entry) }
    }

    fun removeProvider(config: JSONObject, id: String): JSONObject = withoutKey(config, "provider", id.trim().lowercase())

    fun providerList(config: JSONObject): List<ProviderEntry> {
        val providers = config.optJSONObject("provider") ?: return emptyList()
        return providers.keys().asSequence().sorted().map { key ->
            val e = providers.optJSONObject(key) ?: JSONObject()
            val opts = e.optJSONObject("options")
            ProviderEntry(
                key, e.optString("name", key), opts?.optString("baseURL").orEmpty(),
                e.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty(),
                opts?.optString("apiKey").orEmpty().isNotBlank()
            )
        }.toList()
    }

    fun addAgent(config: JSONObject, name: String, description: String, prompt: String): JSONObject {
        val id = name.trim().lowercase()
        require(validName(id)) { "اسم غير صالح: أحرف إنجليزية صغيرة وأرقام و - _ فقط" }
        require(description.isNotBlank()) { "اكتب وصفاً قصيراً للوكيل" }
        require(prompt.isNotBlank()) { "اكتب تعليمات الوكيل" }
        val entry = JSONObject()
            .put("description", description.trim())
            .put("mode", "subagent")
            .put("prompt", prompt.trim())
        return withSection(config, "agent") { it.put(id, entry) }
    }

    fun removeAgent(config: JSONObject, name: String): JSONObject = withoutKey(config, "agent", name.trim().lowercase())

    fun agentList(config: JSONObject): List<AgentEntry> {
        val agents = config.optJSONObject("agent") ?: return emptyList()
        return agents.keys().asSequence().sorted().map {
            AgentEntry(it, agents.optJSONObject(it)?.optString("description").orEmpty())
        }.toList()
    }

    private fun copyOf(config: JSONObject): JSONObject = JSONObject(config.toString())

    private fun withSection(config: JSONObject, section: String, edit: (JSONObject) -> Unit): JSONObject {
        val out = copyOf(config)
        if (!out.has("\$schema")) out.put("\$schema", SCHEMA)
        val sec = out.optJSONObject(section) ?: JSONObject()
        edit(sec)
        out.put(section, sec)
        return out
    }

    private fun withoutKey(config: JSONObject, section: String, key: String): JSONObject {
        val out = copyOf(config)
        out.optJSONObject(section)?.let { sec ->
            sec.remove(key)
            if (sec.length() == 0) out.remove(section) else out.put(section, sec)
        }
        return out
    }

    // ───────────── القرص والتحقق ─────────────

    fun file(context: Context): File =
        File(LinuxEnv.rootfs(context), "root/.config/opencode/opencode.json")

    fun load(context: Context): JSONObject {
        val f = file(context)
        if (!f.exists()) return JSONObject()
        return runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
    }

    /**
     * يكتب الإعداد، يعيد تشغيل الخادم، ويتحقق أنه يعمل. إن فشل يستعيد الإعداد السابق ويعيد التشغيل.
     * يُستدعى من خيط خلفي (قد يستغرق حتى دقيقتين تحت proot).
     */
    fun applyAndVerify(context: Context, mutate: (JSONObject) -> JSONObject): String {
        val f = file(context)
        val previous = if (f.exists()) f.readText() else null
        val next = normalizeMcp(mutate(load(context)))
        f.parentFile?.mkdirs()
        f.writeText(next.toString(2))
        OpenCodeLocal.stop()
        if (OpenCodeLocal.isRunning()) {
            return "✅ حُفظ الإعداد، لكن خادم OpenCode يعمل خارج التطبيق (الطرفية): أعد تشغيله ليقرأ التغيير."
        }
        val failure = runCatching { OpenCodeLocal.start() }.exceptionOrNull()
        if (failure == null) {
            runCatching { OpenCodeLocal.syncModels() }
            return "✅ حُفظ الإعداد وأعيد تشغيل الخادم بنجاح."
        }
        if (previous == null) f.delete() else f.writeText(previous)
        runCatching { OpenCodeLocal.stop(); OpenCodeLocal.start() }
        return "❌ رفض OpenCode الإعداد الجديد فاستُعيد السابق:\n" + (failure.message ?: failure.javaClass.simpleName).take(600)
    }

    // ───────────── قواعد المشروع AGENTS.md ─────────────

    private fun rulesFile(context: Context) = File(FileTools.root(context), "AGENTS.md")

    fun loadRules(context: Context): String = rulesFile(context).takeIf { it.exists() }?.readText().orEmpty()

    fun saveRules(context: Context, text: String) {
        val f = rulesFile(context)
        if (text.isBlank()) f.delete() else f.writeText(text)
    }
}
