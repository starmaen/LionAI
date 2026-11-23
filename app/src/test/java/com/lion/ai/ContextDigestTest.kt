package com.lion.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.FindingsLedger
import com.lion.ai.core.ContextDigest

class ContextDigestTest {
    @Test
    fun digestContainsMarkerAndCountsEvenWhenListsEmpty() {
        val digest = ContextDigest.build(emptyList(), emptyList(), emptyList(), FindingsLedger(), 0, 0)
        assertTrue(digest.contains(ContextDigest.MARKER))
        assertTrue(digest.contains("نجح 0"))
        assertTrue(digest.contains("تعذّر 0"))
    }

    @Test
    fun digestPreservesEditedAndReadFilesAndFailures() {
        val ledger = FindingsLedger()
        ledger.record("file_read", "src/Main.kt", true, "(الأسطر 1-100 من 100)\n12: fun main() {")
        val digest = ContextDigest.build(
            writtenFiles = listOf("app/src/main/java/Main.kt", "README.md"),
            readFiles = listOf("docs/spec.md"),
            failedSteps = listOf("github_wait_run"),
            ledger = ledger,
            okCount = 7,
            failCount = 2
        )
        assertTrue(digest.contains("Main.kt"))
        assertTrue(digest.contains("README.md"))
        assertTrue(digest.contains("docs/spec.md"))
        assertTrue(digest.contains("github_wait_run"))
        assertTrue(digest.contains("نجح 7"))
        assertTrue(digest.contains("التغطية"))
        // ترتيب الحفظ محفوظ: الملف المعدّل أولاً يظهر قبل أقرأه لاحقاً.
        assertTrue(digest.indexOf("Main.kt") < digest.indexOf("README.md"))
    }
}
