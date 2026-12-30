package com.lion.ai

import com.lion.ai.providers.DshLocal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DshLocalTest {
    @Test
    fun writeNeedsExplicitPermission() {
        assertTrue(DshLocal.canWrite("أصلح الخطأ ثم نفذ"))
        assertTrue(DshLocal.canWrite("أكمل التنفيذ"))
        assertFalse(DshLocal.canWrite("اشرح الملف"))
        assertFalse(DshLocal.canWrite("راجع ولا تنفذ"))
    }

    @Test
    fun geminiKeySelectsGeminiServer() {
        val base = DshLocal.baseFor("AIzaTest", DshLocal.DEFAULT_URL)
        assertTrue(base.contains("generativelanguage"))
        assertEquals("gemini-3.5-flash", DshLocal.modelFor(base, "deepseek-flash"))
        assertEquals("https://x.test/v1", DshLocal.baseFor("AIzaTest", "https://x.test/v1/"))
    }

    @Test
    fun htmlRefusalIsExplained() {
        assertTrue(DshLocal.explain(403, "<!DOCTYPE html>").contains("صفحة حجب"))
        assertTrue(DshLocal.explain(401, "{\"error\":\"bad key\"}").contains("bad key"))
    }

    @Test
    fun keyPrefixSelectsOwner() {
        assertEquals("groq", DshLocal.ownerOf("gsk_x")?.first)
        assertEquals("openrouter", DshLocal.ownerOf("sk-or-v1-x")?.first)
        assertEquals(null, DshLocal.ownerOf("sk-x"))
    }

    @Test
    fun deepseekModelIsNotSentToGroq() {
        assertEquals("openai/gpt-oss-120b", DshLocal.modelFor("https://api.groq.com/openai/v1", "deepseek-flash"))
    }

    @Test
    fun rateLimitWaitsOnlyWhenItCanHelp() {
        assertEquals(9L, DshLocal.retryAfter("RATE_LIMIT Limit 8000, Used 3951, Requested 4934. try again in 6.6375s"))
        assertEquals(null, DshLocal.retryAfter("RATE_LIMIT Limit 8000, Requested 9000"))
        assertEquals(null, DshLocal.retryAfter("401 bad key"))
    }

    @Test
    fun tooLargeRequestIsRecognized() {
        val err = "Request too large for model `qwen/qwen3.8-27b` ... Limit 7000, Requested 15970"
        assertTrue(DshLocal.requestTooLarge(err))
        assertTrue(DshLocal.requestTooLarge("\"code\":\"CONTEXT_WINDOW_EXCEEDED\""))
        assertFalse(DshLocal.requestTooLarge("RATE_LIMIT Limit 8000, Used 3951, Requested 4934"))
        assertFalse(DshLocal.requestTooLarge("401 bad key"))
    }

    @Test
    fun freeKiloIsAGatewayCandidate() {
        assertTrue("kilo" in DshLocal.GATEWAY_PROVIDERS)
        assertTrue(DshLocal.backendFailed("⚠️ جربت كل الخوادم"))
        assertFalse(DshLocal.backendFailed("جواب عادي"))
    }

    @Test
    fun describesToolSteps() {
        val line = """{"type":"tool_call","callId":"t1","tool":"read","input":{"file_path":"/a.txt"}}"""
        assertEquals("🔧 read /a.txt", DshLocal.describe(line))
        assertEquals(null, DshLocal.describe("""{"type":"status","phase":"turn_start"}"""))
    }

    @Test
    fun configStripsChatPath() {
        val yaml = DshLocal.config("https://x.test/v1/chat/completions", "m")
        assertTrue(yaml.contains("apiKeyEnv: LION_DSH_KEY"))
        assertFalse(yaml.contains("chat/completions"))
    }

    @Test
    fun readsWebLinkFromOutput() {
        assertEquals(
            "http://127.0.0.1:41234/?token=abc",
            DshLocal.webLink("dsh web: http://127.0.0.1:41234/?token=abc")
        )
        assertEquals("http://localhost:3080", DshLocal.webLink("dsh web: http://localhost:3080"))
        assertEquals(null, DshLocal.webLink("dsh web: no link yet"))
    }

    @Test
    fun koffiFixTargetsMuslBuild() {
        val script = DshLocal.KOFFI_FIX
        assertTrue(script.contains("koffi-3.6.0.tgz"))
        assertTrue(script.contains("koffi-linux-arm64"))
        assertTrue(script.contains("require('\$pkg')"))
    }

    @Test
    fun onlyInterruptedRoundsAutoContinue() {
        assertTrue(DshLocal.continuable("max-tokens"))
        assertTrue(DshLocal.continuable("interrupted"))
        assertFalse(DshLocal.continuable("completed"))
        assertFalse(DshLocal.continuable("error"))
        assertFalse(DshLocal.continuable("aborted"))
    }

    @Test
    fun readsFinalEvent() {
        val out = DshLocal.parse(listOf("noise", """{"type":"final","sessionId":"s1","reason":{"kind":"completed"},"text":"PONG"}"""))
        assertEquals("s1", out?.sessionId)
        assertEquals("PONG", out?.text)
    }
}
