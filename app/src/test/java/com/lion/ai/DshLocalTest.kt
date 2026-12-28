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
    fun configStripsChatPath() {
        val yaml = DshLocal.config("https://x.test/v1/chat/completions", "m")
        assertTrue(yaml.contains("apiKeyEnv: LION_DSH_KEY"))
        assertFalse(yaml.contains("chat/completions"))
    }

    @Test
    fun readsFinalEvent() {
        val out = DshLocal.parse(listOf("noise", """{"type":"final","sessionId":"s1","reason":{"kind":"completed"},"text":"PONG"}"""))
        assertEquals("s1", out?.sessionId)
        assertEquals("PONG", out?.text)
    }
}
