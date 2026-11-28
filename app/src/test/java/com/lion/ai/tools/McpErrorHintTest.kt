package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** تلميحات أخطاء MCP: كل فئة فشل معروفة تعطي تشخيصاً وخطوة تالية، ولا تلميح لعبارات عادية. */
class McpErrorHintTest {

    @Test
    fun stdioCommandAddedAsUrlGetsBridgeHint() {
        val hint = McpErrorHint.explain("رابط MCP يجب أن يبدأ بـ http:// أو https://")
        assertTrue("يجب أن يوجه إلى supergateway/الخوادم المحلية", "supergateway" in hint)
        assertTrue("يجب أن يذكر mcp_catalog أو الخوادم المحلية", "mcp_catalog" in hint || "المحلية" in hint)
    }

    @Test
    fun authFailureGetsTokenHint() {
        val hint = McpErrorHint.explain("HTTP 401 من GitHub — تحقق من التوكن/الصلاحيات: {\"message\":\"Bad credentials\"}")
        assertTrue("يجب أن يطلب توكناً", "توكن" in hint)
        assertTrue("يجب أن يشير إلى نطاق github", "repo" in hint || "GitHub" in hint)
    }

    @Test
    fun notFoundGetsCorrectEndpointHint() {
        val hint = McpErrorHint.explain("HTTP 404 من GitHub: Not Found")
        assertTrue("يجب أن يعطي نقطة نهاية github الصحيحة", "https://api.githubcopilot.com/mcp" in hint)
    }

    @Test
    fun timeoutGetsRetryHint() {
        val hint = McpErrorHint.explain("انتهت مهلة الاتصال بخادم filesystem أثناء initialize")
        assertTrue("يجب أن يقترح mcp_ping بعد الانتظار", "mcp_ping" in hint)
    }

    @Test
    fun expiredSessionGetsReinitHint() {
        val hint = McpErrorHint.explain("انتهت جلسة MCP مع github ولم تنجح إعادة الاتصال")
        assertTrue("يجب أن يوضح إعادة التهيئة", "التهيئة" in hint || "إعادة" in hint)
    }

    @Test
    fun plainMessageGetsNoHint() {
        assertEquals("", McpErrorHint.explain("خادم files معطّل"))
    }

    @Test
    fun decorateAppendsHintAndTruncates() {
        val long = "x".repeat(2_000) + " HTTP 401 من GitHub"
        val out = McpErrorHint.decorate(long, limit = 800)
        assertTrue(out.length < 1_200)
        assertTrue("التلميح يجب أن يُلحق بالنص المقتطع", "توكن" in out)
    }

    @Test
    fun decorateWithoutHintKeepsMessageOnly() {
        val out = McpErrorHint.decorate("خادم files معطّل")
        assertEquals("خادم files معطّل", out)
    }
}
