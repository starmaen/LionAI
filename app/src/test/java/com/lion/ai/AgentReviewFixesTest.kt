package com.lion.ai

import com.lion.ai.agent.AgentInterrupt
import com.lion.ai.agent.ToolCall
import com.lion.ai.core.RiskPolicy
import com.lion.ai.tools.CloneMarker
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** اختبارات مراجعة الوكيل (2026-11-25): الإيقاف الكاذب، حالة الاستنساخ عبر الجولات، ومفتاح بطاقة الإذن. */
class AgentReviewFixesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun call(name: String, args: String) = ToolCall(name, JSONObject(args))

    @Test fun ordinaryArabicSentencesAreNotStopOrDenial() {
        listOf(
            "المشكلة لا تحدث الان",
            "لا مسار للملف في المشروع",
            "لا دفع للرسوم هنا",
            "لا بدل ولا حذف في هذا الجزء",
            "لا مشكلة أكمل",
            "لا تعديل مطلوب في هذا الملف"
        ).forEach {
            assertFalse(it, AgentInterrupt.isHardStop(it))
            assertFalse(it, AgentInterrupt.deniesChanges(it))
        }
    }

    @Test fun realDenialsStillStop() {
        listOf("لا تعدل", "لاترفع تعديلات", "قلت لاتعدل اي شيء", "لا تمس الملف", "لا تحذف شيئاً", "لا تتابع", "لا تدفع").forEach {
            assertTrue(it, AgentInterrupt.deniesChanges(it))
        }
        listOf("لا تعدل", "لا تتابع", "لا تدفع").forEach { assertTrue(it, AgentInterrupt.isHardStop(it)) }
    }

    @Test fun cloneMarkerSurvivesAcrossTurnsAndCoversNestedPaths() {
        val root = tmp.newFolder("workspace")
        val clone = File(root, "repos/o/r").apply { mkdirs() }
        File(clone, "app/src").mkdirs()
        val file = File(clone, "app/src/Main.kt").apply { writeText("x") }
        assertFalse(CloneMarker.insideClone(root, file))
        CloneMarker.write(clone, "o/r", "main", now = 1L)
        assertTrue(CloneMarker.insideClone(root, file))
        assertTrue(CloneMarker.insideClone(root, File(clone, "app/src/NewFile.kt")))
        assertEquals("o/r", CloneMarker.read(clone)?.optString("repo"))
        // مجلد خارج النسخة لا يُعدّ مستنسخاً
        assertFalse(CloneMarker.insideClone(root, File(root, "notes/a.txt")))
    }

    @Test fun mergeInvalidatesOnlyThatRepoMarker() {
        val root = tmp.newFolder("workspace2")
        val a = File(root, "repos/o/a").apply { mkdirs() }
        val b = File(root, "repos/o/b").apply { mkdirs() }
        CloneMarker.write(a, "o/a", "main")
        CloneMarker.write(b, "o/b", "main")
        assertEquals(1, CloneMarker.invalidate(root, "o/a"))
        assertFalse(CloneMarker.exists(a))
        assertTrue(CloneMarker.exists(b))
    }

    @Test fun riskKeyDoesNotDependOnArgumentOrderOrExtraParams() {
        val k1 = RiskPolicy.assess(call("file_delete", """{"path":"app/old","recursive":true}"""))!!.key
        val k2 = RiskPolicy.assess(call("file_delete", """{"recursive":true,"path":"app/old","note":"again"}"""))!!.key
        assertEquals(k1, k2)
        val m1 = RiskPolicy.assess(call("shell_exec", """{"command":"rm  -rf   build"}"""))
        val m2 = RiskPolicy.assess(call("shell_exec", """{"command":"rm -rf build","cwd":"."}"""))
        assertNotNull(m1); assertNotNull(m2)
        assertEquals(m1!!.key, m2!!.key)
    }
}
