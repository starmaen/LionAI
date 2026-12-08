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
    // v2: أُضيفت خوادم التوثيق البعيدة الجديدة (بلا توكن) ليكتمل ربط المزوّد بها من أول تشغيل؛
    // رفع رقم العلم يعيد البذر لمن سبق له فتح التطبيق دون إعادة إضافة ما حذفه سابقاً.
    private const val FLAG = "mcp_defaults_seeded_v3"
    private val DEFAULT_IDS = listOf(
        "context7", "deepwiki", "gitmcp",
        "mslearn", "aws", "javadocs", "cloudflare", "svelte", "tanstack",
        "jina", "keenable", "parallel"
    )

    fun run(context: Context) {
        val prefs = SecurePrefs.get(context)
                McpGrounding.attach(prefs)
        // مواقع المستخدم: تُثبَّت التفضيلات كي يعمل التأريض التلقائي من WebGrounding بلا تمريرها.
        runCatching { com.lion.ai.web.SiteRegistry.attach(prefs) }
        // تنظيف قبل الأرضاع: أدوات خادم حُذف/عُطّل كانت تبقى في التعليمات فيحاول المزوّد
        // استدعاءها ويفشل. التنظيف هنا لأن هذا هو المسار الذي يعمل في كل فتح للتطبيق.
        McpLink.prune(prefs)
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
