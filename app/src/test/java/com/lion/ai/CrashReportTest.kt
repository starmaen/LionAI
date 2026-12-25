package com.lion.ai

import com.lion.ai.core.CrashReport
import org.junit.Assert.assertEquals
import org.junit.Test

class CrashReportTest {
    @Test fun keepsOnlyTheMainThreadOfAnAnrTrace() {
        val trace = "x\n\n\"main\" prio=5\n  at a.b(C.kt:1)\n\n\"other\" prio=5\n"
        assertEquals("\"main\" prio=5\n  at a.b(C.kt:1)", CrashReport.mainThread(trace))
    }
}
