package com.lion.ai.tools

import android.content.SharedPreferences
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/**
 * الربط الفعلي لخادم MCP بعد إضافته — لا مجرد صف في الإعدادات.
 *
 * الفرق العملي: «الإضافة» وحدها كانت تكتب الخادم في `mcp_servers_v1` وتنتهي. المزوّد لا يرى
 * أدواته إلا إذا (أ) ضغط المستخدم «فحص»، ثم (ب) جاءت دورة تحديث الفهرس في الخلفية.
 * أي أن هناك نافذة — قد تطول — يعمل فيها الخادم «مضافاً» لكنه غير مربوط فعلياً.
 *
 * هذا الكائن يسدّ النافذة: فور الإضافة يبدأ فحص حقيقي (initialize + tools/list) في خيط خلفي،
 * ويصبّ النتيجة في [McpToolIndex] (ما يقرأه المزوّد في تعليماته) وفي تبريد/نجاح التأريض.
 *
 * الضمانات:
 *  - لا حجب: كل شيء في خيط daemon، وواجهة الإضافة تعود فوراً.
 *  - لا تكرار: خادم واحد لا يُفحص مرتين متزامنتين.
 *  - لا صمت: الفشل يُسجَّل في الفهرس، فيظهر للمزوّد «غير متاح الآن + السبب» بدل ادّعاء اتصال.
 *  - لا أسرار في السجل: الرسالة المنقولة هي رسالة الخطأ فقط، والتوكن لا يُطبع أبداً.
 */
object McpLink {

    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /** آخر نتيجة ربط لكل خادم — تُعرض في «مدير الأدوات» كدليل ربط لا كوعد. */
    private val lastLink = ConcurrentHashMap<String, String>()

    fun lastLinkLine(serverId: String): String? = lastLink[serverId]

    /**
     * يسجّل نجاح ربط فعلي (tools/list رجع بأدوات) من أي مسار: فحص يدوي، خيط الإضافة، فهرس الخلفية أو التأريض.
     * قبل ذلك كان النجاح يُسجَّل من [warmAsync] فقط، فيبقى سطر «🔐 يتطلب تسجيل دخول OAuth»
     * ظاهراً في «مدير الأدوات» حتى بعد نجاح المصادقة والفحص.
     */
    fun recordLinked(serverId: String, tools: JSONArray, elapsedMs: Long? = null) {
        val readOnly = runCatching {
            (0 until tools.length()).count { i ->
                val name = tools.optJSONObject(i)?.optString("name").orEmpty()
                McpToolIndex.isReadOnly(serverId, name)
            }
        }.getOrDefault(0)
        lastLink[serverId] = "✅ مربوط فعلياً — ${tools.length()} أداة (${readOnly} قراءة فقط)" +
            (elapsedMs?.let { " — ${it}ms" } ?: "")
    }

    /**
     * يفحص الخادم ويربط أدواته بالفهرس. غير محجوب، ولا يفعل شيئاً إن كان الخادم
     * معطّلاً أو الفحص جارياً بالفعل لنفس الخادم.
     */
    fun warmAsync(prefs: SharedPreferences, server: McpServer) {
        if (!server.enabled) return
        if (!inFlight.add(server.id)) return
        Thread {
            try {
                val started = System.currentTimeMillis()
                val tools = McpClient.listTools(prefs, server.id)
                McpToolIndex.update(server.id, tools)
                recordLinked(server.id, tools, System.currentTimeMillis() - started)
            } catch (e: Throwable) {
                // الفشل يصل المزوّد كحالة لا كاستثناء صامت: يرى «غير متاح» ولا يخمّن.
                McpToolIndex.fail(server.id, e.message ?: e.javaClass.simpleName)
                lastLink[server.id] = when (e) {
                    is McpOAuth.McpAuthRequiredException ->
                        "🔐 يتطلب تسجيل دخول OAuth — اضغط «فحص» وسيُفتح المتصفح تلقائياً"
                    else -> "❌ لم يُربط: " + (e.message ?: e.javaClass.simpleName)
                }
            } finally {
                inFlight.remove(server.id)
            }
        }.apply {
            name = "mcp-link-" + server.id
            isDaemon = true
            start()
        }
    }

    /**
     * يحذف الروابط التي لم يعد لها خادم مفعّل — كان الفهرس يحتفظ بلقطة أدوات خادم
     * حُذف أو عُطّل، فيرى المزوّد أدوات لا وجود لها ويحاول استدعاءها ويفشل.
     */
    fun prune(prefs: SharedPreferences) {
        val alive = runCatching { McpClient.servers(prefs) }
            .getOrDefault(emptyList())
            .filter { it.enabled }
            .map { it.id }
            .toSet()
        McpToolIndex.pruneTo(alive)
    }
}
