package com.lion.ai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtexExternalTest {
    private fun request(path: String, body: String) =
        ("POST $path HTTP/1.1\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body").byteInputStream()

    @Test
    fun reportIsReadOnlyWithTheSecretPath() {
        assertEquals("P|تشغيل", ArtexExternal.readReport(request("/abc", "P|تشغيل"), "abc"))
        assertNull(ArtexExternal.readReport(request("/wrong", "OK|"), "abc"))
    }

    @Test
    fun shellValuesAreQuoted() {
        assertEquals("'a'\\''b'", ArtexExternal.shellQuote("a'b"))
    }

    @Test
    fun longReportBodyIsNotTruncatedBelowTwentyThousandBytes() {
        val long = "D|" + "x".repeat(19_000)
        assertEquals(long, ArtexExternal.readReport(request("/abc", long), "abc"))
    }
}

class ArtexScanGoalTest {
    @Test
    fun goalNamesTheTargetAndIsLongEnough() {
        val goal = ArtexLocal.scanGoal("example.test", "")
        org.junit.Assert.assertTrue(goal.length >= 80 && goal.contains("example.test"))
    }
}

/**
 * التحقق من أن ARTEX يصل إلى أي مزود متوافق مع OpenAI في كتالوج التطبيق (ProviderInfo)،
 * لا الخمسة المكتوبة يدوياً فقط — هذا كان سبب رسالة «بلا نموذج ذكاء» مع مزود متصل فعلاً.
 */
class ArtexLlmEnvTest {
    @Test
    fun catalogProviderWithNoLegacyEntryStillResolves() {
        val p = com.lion.ai.FakePrefs(linkedMapOf("provider" to "mistral", "api_key_mistral" to "sk-test"))
        val env = ArtexLocal.llmEnvForTest(p).toMap()
        assertEquals("https://api.mistral.ai/v1", env["ARTEX_LLM_BASE_URL"])
        assertEquals("sk-test", env["OPENAI_API_KEY"])
    }

    @Test
    fun incompatibleNativeProviderYieldsNoEnv() {
        val p = com.lion.ai.FakePrefs(linkedMapOf("provider" to "gemini", "api_key_gemini" to "sk-test"))
        org.junit.Assert.assertTrue(ArtexLocal.llmEnvForTest(p).isEmpty())
    }

    @Test
    fun legacyHardcodedProviderStillResolves() {
        val p = com.lion.ai.FakePrefs(linkedMapOf("provider" to "groq", "api_key_groq" to "sk-test"))
        val env = ArtexLocal.llmEnvForTest(p).toMap()
        assertEquals("https://api.groq.com/openai/v1", env["ARTEX_LLM_BASE_URL"])
    }

    @Test
    fun userOverrideEndpointWins() {
        val p = com.lion.ai.FakePrefs(linkedMapOf(
            "provider" to "mistral", "api_key_mistral" to "sk-test",
            "endpoint_mistral" to "http://192.168.1.5:4000/v1/chat/completions"
        ))
        val env = ArtexLocal.llmEnvForTest(p).toMap()
        assertEquals("http://192.168.1.5:4000/v1", env["ARTEX_LLM_BASE_URL"])
    }
}
