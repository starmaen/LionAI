package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.connectors.GitHubClient
import com.lion.ai.tools.AiTools

/**
 * LION-WAITFIX-758: فشل متابعة الوكيل للبناء كان سببه الفلترة الزمنية الصمّاء
 * `createdAt >= afterMs` بين ساعتين مختلفتين (الجهاز/GitHub). [AiTools.selectBuildRun]
 * يجب أن تلحق بأحدث عملية نشطة أو حديثة بدل أن تعيد «لا بناء».
 */
class SelectBuildRunTest {

    private fun run(
        id: Long, createdAt: String, status: String = "completed",
        conclusion: String = "success", branch: String = "feat/x"
    ) = GitHubClient.WorkflowRun(
        id = id, number = 750 + id.toInt(), name = "Build Lion AI APK", workflowId = 1,
        status = status, conclusion = conclusion, branch = branch, event = "push",
        htmlUrl = "https://github.com/o/r/actions/runs/$id", createdAt = createdAt, headSha = "sha$id"
    )

    /** عملية أحدث من afterMs تُختار مباشرة بلا fallback. */
    @Test
    fun picksRunInsideWindowWithoutFallback() {
        val now = 1_000_000_000_000L
        val runs = listOf(run(1, "1970-01-01T00:00:00Z"), run(2, "2001-09-09T01:46:40Z"))
        val picked = AiTools.selectBuildRun(runs, now - 60_000L, now)
        assertNotNull(picked)
        assertEquals(2L, picked!!.first.id)
        assertTrue(!picked.second)
    }

    /** انحراف الساعة: البناء أقدم من النافذة بثوانٍ لكنه نشط (in_progress) — نلحقه بعلم fallback. */
    @Test
    fun clockSkewAttachesActiveRun() {
        val now = 1_000_000_000_000L
        val skewedAfter = now + 300_000L // ساعة الجهاز متقدمة 5 دقائق عن خادم GitHub
        val created = "2001-09-09T01:46:40Z" // = now - 20s تقريباً
        val runs = listOf(run(3, created, status = "in_progress", conclusion = ""))
        val picked = AiTools.selectBuildRun(runs, skewedAfter, now)
        assertNotNull(picked)
        assertEquals(3L, picked!!.first.id)
        assertTrue(picked.second)
    }

    /** عملية مكتملة أقدم من النافذة لكن داخل مهلة الرأفة (10 دقائق) — fallback موسوم. */
    @Test
    fun completedRunWithinGraceIsFallback() {
        val now = 1_000_000_000_000L
        val after = now + 60_000L
        val createdIso = java.time.Instant.ofEpochMilli(now - 120_000L).toString()
        val picked = AiTools.selectBuildRun(listOf(run(4, createdIso)), after, now)
        assertNotNull(picked)
        assertEquals(4L, picked!!.first.id)
        assertTrue(picked.second)
    }

    /** عملية قديمة فقط (قبل مهلة الرأفة) — لا مرشح، ويبقى خطأ «لا بناء» صادقاً. */
    @Test
    fun staleCompletedRunIsRejected() {
        val now = 1_000_000_000_000L
        val createdIso = java.time.Instant.ofEpochMilli(now - 3_600_000L).toString() // ساعة
        assertNull(AiTools.selectBuildRun(listOf(run(5, createdIso)), now - 60_000L, now))
    }

    /** قائمة فارغة → null بلا استثناء. */
    @Test
    fun emptyRunsYieldNull() {
        assertNull(AiTools.selectBuildRun(emptyList(), 0L, 1L))
    }
}
