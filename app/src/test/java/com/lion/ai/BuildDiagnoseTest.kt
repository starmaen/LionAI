package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.BuildDiagnose

class BuildDiagnoseTest {
    private val ciLog = listOf(
        "2026-10-31T10:00:00.0000000Z > Task :app:compileDebugKotlin FAILED",
        "2026-10-31T10:00:01.0000000Z e: file:///home/runner/work/LionAI/LionAI/app/src/main/java/com/lion/ai/Foo.kt:(12, 5): Unresolved reference: bar",
        "2026-10-31T10:00:02.0000000Z FAILURE: Build failed with an exception.",
        "2026-10-31T10:00:02.0000000Z * What went wrong:",
        "2026-10-31T10:00:02.0000000Z Execution failed for task ':app:compileDebugKotlin'.",
        "2026-10-31T10:00:02.0000000Z > Compilation error. See log for more details"
    ).joinToString("\n")

    @Test
    fun cleanRemovesTimestamps() {
        assertTrue(BuildDiagnose.clean(ciLog).startsWith("> Task :app:compileDebugKotlin FAILED"))
    }

    @Test
    fun parsesKotlinErrorFromCiLog() {
        val report = BuildDiagnose.analyze(ciLog)
        assertEquals(":app:compileDebugKotlin", report.failedTask)
        assertTrue(report.cause.contains("Compilation error"))
        assertEquals("app/src/main/java/com/lion/ai/Foo.kt:12 — Unresolved reference: bar", report.errors.first())
    }

    @Test
    fun parsesFailedTests() {
        val log = "com.lion.ai.FooTest > bar FAILED\n    java.lang.AssertionError at FooTest.kt:10"
        val report = BuildDiagnose.analyze(log)
        assertEquals(listOf("com.lion.ai.FooTest > bar FAILED"), report.failedTests)
    }
    @Test fun parsesDetektAndModernKotlinWithoutColumnInMessage() {
        val log = listOf(
            "2026-11-24T17:41:21.7807151Z /home/runner/work/LionAI/LionAI/app/src/TextEdit.kt:81:58: This else block is empty. [EmptyElseBlock]",
            "2026-11-24T17:41:22.0000000Z e: file:///home/runner/work/LionAI/LionAI/app/src/Main.kt:12:5 Unresolved reference: foo",
            "2026-11-24T17:41:23.0000000Z /home/runner/work/LionAI/LionAI/app/src/TextEdit.kt:81:58: This else block is empty. [EmptyElseBlock]"
        ).joinToString("\n")
        val errors = BuildDiagnose.analyze(log).errors
        assertEquals(listOf(
            "app/src/TextEdit.kt:81 — This else block is empty. [EmptyElseBlock]",
            "app/src/Main.kt:12 — Unresolved reference: foo"
        ), errors)
    }

    // ── أدلة فشل الاختبارات: expected/actual لا تُقتطع بعد — المزود يرى الجذر الحرفي ──
    @Test
    fun capturesTestFailureEvidenceExpectedActual() {
        val log = listOf(
            "com.lion.ai.SiteRegistryTest > mapsCategoriesFromArabicAndEnglish FAILED",
            "    org.junit.ComparisonFailure: expected:<[music]> but was:<[general]>",
            "1 test completed, 1 failed"
        ).joinToString("\n")
        val report = BuildDiagnose.analyze(log)
        assertEquals(
            listOf("com.lion.ai.SiteRegistryTest > mapsCategoriesFromArabicAndEnglish FAILED"),
            report.failedTests
        )
        assertTrue(report.testEvidence.any { it.contains("expected:<[music]> but was:<[general]>") })
    }

    @Test
    fun evidenceIsDedupedAndCapped() {
        val log = (1..20).joinToString("\n") { "    expected:<[$it]> but was:<[$it]>" }
        val evidence = BuildDiagnose.analyze(log).testEvidence
        assertEquals(1, evidence.size)
    }
}
