package com.lion.ai

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.lion.ai.agent.NetworkFailure
import com.lion.ai.agent.TaskRequestStore
import com.lion.ai.connectors.GitHubClient
import com.lion.ai.connectors.GitHubException

class CiRecoveryTest {
    /** رد GitHub الحقيقي لملاحظات بناء فاشل: مصفوفة مباشرة، وفيها خطأ الترجمة بملفه وسطره وعموده. */
    private val sample = """[
      {"path":".github","start_line":2,"end_line":2,"annotation_level":"warning","title":"","message":"Node.js 20 is deprecated."},
      {"path":".github","start_line":258,"end_line":258,"annotation_level":"failure","title":"","message":"Process completed with exit code 1."},
      {"path":".github","start_line":257,"end_line":257,"annotation_level":"failure","title":"","message":"app/src/main/java/com/lion/ai/CiProbe.kt:2:44 Initializer type mismatch: expected 'kotlin.Int', actual 'kotlin.String'."}
    ]"""

    @Test fun annotationsAreParsedFromATopLevelArray() {
        val list = GitHubClient.parseAnnotations(sample)
        assertEquals(3, list.size)
        assertEquals("failure", list[2].level)
        assertTrue(list[2].message!!.contains("CiProbe.kt:2:44"))
    }

    @Test fun legacyObjectShapeAndGarbageDoNotCrash() {
        val wrapped = GitHubClient.parseAnnotations("""{"annotations":[{"message":"x","annotation_level":"failure"}]}""")
        assertEquals(1, wrapped.size)
        assertTrue(GitHubClient.parseAnnotations("not json").isEmpty())
        assertTrue(GitHubClient.parseAnnotations("").isEmpty())
    }

    @Test fun digestKeepsOnlyRealFailures() {
        val text = GitHubClient.formatAnnotations(GitHubClient.parseAnnotations(sample))
        assertTrue(text.contains("Initializer type mismatch"))
        assertFalse(text.contains("Node.js"))
        assertFalse(text.contains("Process completed"))
    }

    @Test fun genericExitCodeIsKeptWhenItIsTheOnlyFailure() {
        val only = """[{"annotation_level":"failure","message":"Process completed with exit code 2."}]"""
        assertTrue(GitHubClient.formatAnnotations(GitHubClient.parseAnnotations(only)).contains("exit code 2"))
    }

    @Test fun retriesUnsentFailuresThenSucceeds() {
        var calls = 0
        val slept = mutableListOf<Long>()
        val out = GitHubClient.retryUnsent(longArrayOf(10, 20, 30), { slept.add(it) }) {
            calls++
            if (calls < 3) throw UnknownHostException("Unable to resolve host \"api.github.com\"")
            "ok"
        }
        assertEquals("ok", out)
        assertEquals(3, calls)
        assertEquals(listOf(10L, 20L), slept)
    }

    @Test fun givesUpWithAClearMessageAfterTheLastRetry() {
        var calls = 0
        try {
            GitHubClient.retryUnsent<String>(longArrayOf(1, 1), { }) {
                calls++
                throw UnknownHostException("No address associated with hostname")
            }
            fail("expected GitHubException")
        } catch (e: GitHubException) {
            assertEquals(0, e.status)
            assertTrue(e.message!!.contains("تعذر الاتصال بالشبكة") && e.message!!.contains("No address associated"))
        }
        assertEquals(3, calls)
        assertTrue(NetworkFailure.matches("تعذر الاتصال بالشبكة بعد 3 محاولات: Unable to resolve host"))
    }

    @Test fun nonNetworkAndSentFailuresAreNeverRetried() {
        var calls = 0
        try {
            GitHubClient.retryUnsent<String>(longArrayOf(1, 1), { }) {
                calls++
                throw SocketTimeoutException("read timed out")
            }
            fail("expected IOException")
        } catch (e: IOException) {
            assertEquals(1, calls)
        }
        assertFalse(GitHubClient.isUnsentFailure(SocketTimeoutException()))
        assertTrue(GitHubClient.isUnsentFailure(UnknownHostException()))
    }

    @Test fun networkFailureMatchesDnsButNotToolTimeouts() {
        assertTrue(NetworkFailure.matches("Unable to resolve host \"api.github.com\": No address associated with hostname"))
        assertFalse(NetworkFailure.matches("انتهت مهلة التنفيذ (timed out)"))
        assertFalse(NetworkFailure.matches("exit 1 Cannot find module"))
    }
}

class TaskRequestStoreTest {
    @Test fun shortContinuationsAreFollowUps() {
        listOf("تابع لايوجد بناء", "تابع", "أكمل", "اكمل من فضلك", "كمّل", "continue", "go on please").forEach {
            assertTrue(it, TaskRequestStore.isFollowUp(it))
        }
    }

    @Test fun realTasksAreNotFollowUps() {
        assertFalse(TaskRequestStore.isFollowUp("تابع هذه المهمة: أنشئ فرعاً جديداً واضف ملفاً فيه خطأ مقصود ثم أصلحه وأعد البناء"))
        assertFalse(TaskRequestStore.isFollowUp("أنشئ ملف a.js"))
        assertFalse(TaskRequestStore.isFollowUp("ما حالة البناء؟"))
    }

    @Test fun combineKeepsTheOriginalIntent() {
        val merged = TaskRequestStore.combine("أنشئ فرعاً وادفع ملفاً ثم أصلحه", "تابع لايوجد بناء")
        assertTrue(merged.startsWith("أنشئ فرعاً") && merged.contains(TaskRequestStore.FOLLOW_MARK) && merged.endsWith("تابع لايوجد بناء"))
        assertEquals("تابع", TaskRequestStore.combine("", "تابع"))
    }
}
