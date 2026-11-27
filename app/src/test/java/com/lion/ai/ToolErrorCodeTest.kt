package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import com.lion.ai.connectors.GitHubException
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.McpException
import com.lion.ai.tools.ToolResult

/**
 * LION-TOOL-FIX-5: رموز الأخطاء المهيكلة — نتائج الفشل تحمل errorCode/retryable
 * مع بقاء الرسالة العربية كما هي (صيغة بروتوكول النص غير متأثرة)،
 * وretryable=true للفئات العابرة (شبكة/مهلة/حصة/429/5xx) وfalse للقاطعة.
 */
class ToolErrorCodeTest {

    @Test fun failingToolResultCarriesErrorCode() {
        val (code, retryable) = AiTools.classifyFailure(IllegalArgumentException("معاملات غير صالحة"))
        assertEquals("E_BAD_ARGS", code)
        assertEquals(false, retryable)
    }

    @Test fun transientFailuresAreMarkedRetryable() {
        assertEquals("E_NET_TRANSIENT" to true, AiTools.classifyFailure(java.net.SocketTimeoutException("انتهت المهلة")))
        assertEquals("E_NET_TRANSIENT" to true, AiTools.classifyFailure(java.io.IOException("connection reset by peer")))
        assertEquals("E_GITHUB_HTTP" to true, AiTools.classifyFailure(GitHubException(429, "rate limit exceeded")))
        assertEquals("E_GITHUB_HTTP" to true, AiTools.classifyFailure(GitHubException(502, "bad gateway")))
    }

    @Test fun decisiveFailuresAreNotRetryable() {
        assertEquals("E_GITHUB_HTTP" to false, AiTools.classifyFailure(GitHubException(404, "not found")))
        assertEquals("E_DB" to false, AiTools.classifyFailure(RuntimeException("sqlite disk I/O error")))
        assertEquals("E_BAD_ARGS" to false, AiTools.classifyFailure(IllegalArgumentException("وسيط ناقص")))
    }

    @Test fun mcpAndFileErrorsGetTheirOwnCodes() {
        assertEquals("E_MCP", AiTools.classifyFailure(McpException("الخادم أغلق الاتصال")).first)
        assertEquals("E_FILE_IO", AiTools.classifyFailure(java.io.IOException("الملف مقفول")).first)
    }

    @Test fun toolResultFieldsStayOptionalAndDoNotChangeTextProtocol() {
        val ok = ToolResult("file_read", "تمت القراءة", true)
        assertNull(ok.errorCode)
        assertNull(ok.retryable)
        val failed = ToolResult(
            "file_read", "❌ «path» مطلوب", false, executed = false,
            errorCode = "E_INVALID_ARGS", retryable = false
        )
        assertEquals("E_INVALID_ARGS", failed.errorCode)
        assertEquals(false, failed.retryable)
        assertFalse(failed.ok)
    }
}
