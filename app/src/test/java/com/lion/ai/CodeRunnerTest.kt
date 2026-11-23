package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.ToolCall
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.CodeRunner

class CodeRunnerTest {
    @Test
    fun supportedLanguagesUseTheirExpectedRuntimes() {
        assertEquals("node", CodeRunner.plan("javascript")?.command)
        assertEquals("ts", CodeRunner.plan("TypeScript")?.extension)
        assertTrue(CodeRunner.plan("bash")?.command?.contains("busybox") == true)
        assertTrue(CodeRunner.plan("sql")?.command?.startsWith("sqlite3") == true)
    }

    @Test
    fun arbitraryLanguagesAreNotExecuted() {
        assertNull(CodeRunner.plan("python; rm -rf /"))
        assertNull(CodeRunner.plan("kotlin"))
    }
}

class CodeRunPathTest {
    @org.junit.Test fun languageIsInferredFromExtension() {
        org.junit.Assert.assertEquals("javascript", CodeRunner.languageOf("lion_test/ping.js"))
        org.junit.Assert.assertEquals("javascript", CodeRunner.languageOf("a/b.MJS"))
        org.junit.Assert.assertEquals("typescript", CodeRunner.languageOf("x.ts"))
        org.junit.Assert.assertEquals("shell", CodeRunner.languageOf("run.sh"))
        org.junit.Assert.assertEquals("", CodeRunner.languageOf("README"))
        org.junit.Assert.assertEquals("", CodeRunner.languageOf("a.py"))
    }

    /** code_run بـ path فقط (ما كان يكرره النموذج) مقبول؛ بدون path تبقى language وcode مطلوبتين. */
    @org.junit.Test fun codeRunAcceptsPathAsAlternativeToCode() {
        val withPath = AiTools.validateArgs(ToolCall("code_run", org.json.JSONObject().put("path", "lion_test/ping.js")))
        org.junit.Assert.assertNull(withPath)
        val neither = AiTools.validateArgs(ToolCall("code_run", org.json.JSONObject().put("timeout_sec", 5)))
        org.junit.Assert.assertNotNull(neither)
        org.junit.Assert.assertTrue(neither!!.contains("language") && neither.contains("code"))
        val inline = AiTools.validateArgs(
            ToolCall("code_run", org.json.JSONObject().put("language", "javascript").put("code", "console.log(1)"))
        )
        org.junit.Assert.assertNull(inline)
    }
}
