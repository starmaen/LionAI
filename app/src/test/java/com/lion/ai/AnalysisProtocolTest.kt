package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.ToolAgent
import com.lion.ai.core.AnalysisGrounding
import com.lion.ai.core.AnalysisProtocol
import com.lion.ai.tools.CodeRunner
import com.lion.ai.ui.LionApp

class AnalysisProtocolTest {
    @Test fun analysisRequestsAreRecognised() {
        listOf(
            "حلل لماذا يبطؤ التطبيق عند فتح المحادثة",
            "افحص ملف ToolAgent.kt وأخبرني بالمشاكل",
            "راجع الكود وشخّص سبب التعليق",
            "review the retry logic",
            "why does the login fail?"
        ).forEach { assertTrue(it, AnalysisProtocol.isAnalysis(it, readOnly = false)) }
    }

    @Test fun executionRequestsKeepTheExecutionMethod() {
        listOf(
            "أصلح الخطأ في a.js ثم شغّله",
            "حلل ثم أصلح الملف",
            "أنشئ فرعاً وأضف ملفاً",
            "fix the bug and push"
        ).forEach { assertFalse(it, AnalysisProtocol.isAnalysis(it, readOnly = false)) }
    }

    @Test fun evidenceModeIsAlwaysAnalysis() {
        assertTrue(AnalysisProtocol.isAnalysis("اجمع الأدلة", readOnly = true))
    }

    @Test fun protocolMentionsTheKeyHabits() {
        val p = AnalysisProtocol.PROMPT
        assertTrue(p.contains("الفرضيات") && p.contains("ملف:سطر") && p.contains("لم أتحقق منه") && p.contains("الخلاصة أولاً"))
    }
}

class AnalysisGroundingTest {
    @Test fun extractsDistinctCitationsInOrder() {
        val text = "السبب في LionApp.kt:120 وكذلك app/src/ToolAgent.kt:45-60 وأيضاً LionApp.kt:120 و`build.gradle.kts:7`."
        assertEquals(listOf("LionApp.kt:120", "app/src/ToolAgent.kt:45", "build.gradle.kts:7"), AnalysisGrounding.citations(text))
    }

    @Test fun ignoresHostsPortsAndVersions() {
        assertTrue(AnalysisGrounding.citations("api.github.com:443 و localhost:8080 و v1.2.3:4").isEmpty())
    }

    @Test fun readFilesAreGrounded() {
        val out = AnalysisGrounding.ungrounded("الخطأ في ToolAgent.kt:50", listOf("app/src/main/java/com/lion/ai/ToolAgent.kt"), "")
        assertTrue(out.isEmpty())
    }

    @Test fun unreadFilesAreFlagged() {
        val out = AnalysisGrounding.ungrounded(
            "المشكلة في CodeRunner.kt:88 وفي Ghost.kt:3",
            listOf("ToolAgent.kt"),
            "لا شيء هنا"
        )
        assertEquals(listOf("CodeRunner.kt:88", "Ghost.kt:3"), out)
    }

    @Test fun searchResultsAndUserMentionsCountAsSeen() {
        val corpus = "نتائج البحث:\napp/src/CodeRunner.kt:88: val x = 1\nوالمستخدم قال: الخطأ عند Ghost.kt:3"
        assertTrue(AnalysisGrounding.ungrounded("CodeRunner.kt:88 و Ghost.kt:3", emptyList(), corpus).isEmpty())
    }

    @Test fun aNameInTheCorpusWithoutALineIsNotEnough() {
        val corpus = "app/\n  CodeRunner.kt\n  ToolAgent.kt"
        assertEquals(listOf("CodeRunner.kt:10"), AnalysisGrounding.ungrounded("CodeRunner.kt:10", emptyList(), corpus))
    }
}
