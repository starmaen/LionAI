package com.lion.ai.tools

import android.content.Context
import com.lion.ai.data.SecurePrefs

/**
 * يُستدعى عند فتح التطبيق (من McpServerControl.autoStart):
 * 1) مرة واحدة فقط يضيف خوادم بعيدة مجانية بلا توكن حتى يجد المزوّد أدوات MCP جاهزة من أول تشغيل؛
 *    إن حذفها المستخدم لا تعود (العلم محفوظ).
 * 2) يسخّن فهرس الأدوات في الخلفية.
 * 3) يربط McpGrounding بإعدادات الخوادم ليُدخل نتائجها تلقائياً ضمن مصادر كل رد.
 */
object McpBootstrap {
    private const val FLAG = "mcp_defaults_seeded_v1"
    private val DEFAULT_IDS = listOf("context7", "deepwiki", "gitmcp")

    fun run(context: Context) {
        val prefs = SecurePrefs.get(context)
        McpGrounding.attach(prefs)
        if (!prefs.getBoolean(FLAG, false)) {
            val existing = McpClient.servers(prefs).map { it.id }.toSet()
            for (id in DEFAULT_IDS) {
                if (id in existing) continue
                val entry = McpCatalog.byId(id) ?: continue
                McpClient.addServer(prefs, McpServer(entry.id, entry.name, entry.target, "", true))
            }
            prefs.edit().putBoolean(FLAG, true).apply()
        }
        McpToolIndex.refreshAsync(prefs)
    }
}
