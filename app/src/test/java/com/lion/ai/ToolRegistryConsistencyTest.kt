package com.lion.ai

import com.lion.ai.agent.ToolAgent
import com.lion.ai.tools.AiTools
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * LION-REGISTRY-GUARD: اختبارات اتساق سجل الأدوات — تحمي بوابات الصلاحيات من الانحراف الصامت.
 * أي أداة جديدة تُضاف دون تحديث القوائم الموازية تفشل هنا قبل أن تصل إلى CI أو المستخدم.
 */
class ToolRegistryConsistencyTest {

    @Test
    fun phaseListsReferenceOnlyRegisteredTools() {
        val known = AiTools.knownToolNames()
        for (name in AiTools.PUBLISH_NAMES + AiTools.VERIFY_NAMES + AiTools.DISCOVERY_NAMES) {
            assertTrue("قوائم المراحل تذكر اسماً غير مسجل في السجل: $name", name in known)
        }
    }

    @Test
    fun mcpFinderStaysInDiscoveryTopKAndLeanProviderToolset() {
        assertTrue("mcp_find must remain registered", "mcp_find" in AiTools.knownToolNames())
        assertTrue("mcp_find must be a discovery tool", "mcp_find" in AiTools.DISCOVERY_NAMES)
        assertTrue("mcp_find must survive Top-K reduction", "mcp_find" in AiTools.TOPK_ALWAYS)
        assertTrue("mcp_find must reach constrained API providers", "mcp_find" in ToolAgent.LEAN_TOOLS)
    }

    @Test
    fun requiredArgsExistInToolSignatures() {
        for (table in listOf(AiTools.REQUIRED_STRINGS, AiTools.REQUIRED_PRESENT, AiTools.REQUIRED_POSITIVE_LONG, AiTools.REQUIRED_ARRAYS)) {
            for ((name, keys) in table) {
                val def = AiTools.byName[name]
                assertTrue("جدول التحقق يذكر أداة غير مسجلة: $name", def != null)
                // بعض الأمثلة النموذجية (مثل db_import_json) تحوي JSON متداخلاً ليس صارماً؛
                // نفحص المفاتيح فقط عندما يكون التوقيع JSON قابلاً للتحليل.
                val sig = runCatching { JSONObject(def!!.signature) }.getOrNull()
                if (sig != null) {
                    for (key in keys) {
                        assertTrue(
                            "المفتاح المطلوب «$key» ليس ضمن توقيع الأداة «$name» (${def!!.signature})",
                            sig.has(key)
                        )
                    }
                }
            }
        }
    }

    @Test
    fun codeWriteToolsAreFlaggedAsWrite() {
        for (name in AiTools.CODE_WRITE_TOOLS) {
            val def = AiTools.byName[name]
            assertTrue("CODE_WRITE_TOOLS تذكر اسماً غير مسجل: $name", def != null)
            assertTrue("الأداة «$name» قادرة على الكتابة لكنها بلا write=true — تتخطى بوابة الصلاحيات", def!!.write)
        }
    }

    @Test
    fun dbQueryIsReadOnlyAndDbExecuteIsGated() {
        // LION-DB-SPLIT-1: قراءة قاعدة البيانات بلا علم كتابة، والكتابة عبر أداة مغلّفة صراحة.
        val query = AiTools.byName["db_query"]
        assertTrue(query != null)
        assertFalse("db_query يجب أن تبقى قراءة خالصة (write=false)", query!!.write)
        val execute = AiTools.byName["db_execute"]
        assertTrue(execute != null)
        assertTrue("db_execute يجب أن تكون write=true لتخضع لبوابات الكتابة", execute!!.write)
    }
}
