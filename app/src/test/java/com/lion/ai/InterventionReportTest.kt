package com.lion.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.lion.ai.agent.InterventionReport

class InterventionReportTest {
    @Test fun zerosAreDroppedAndOrderIsKept() {
        assertEquals(
            "ارتكاز الأدلة 1، ملاحظات مُدرجة 2",
            InterventionReport.format(listOf("تذكير التحقق" to 0, "ارتكاز الأدلة" to 1, "تكرار" to 0, "ملاحظات مُدرجة" to 2))
        )
    }

    @Test fun nothingToReportIsNull() {
        assertNull(InterventionReport.format(listOf("أ" to 0, "ب" to 0)))
        assertNull(InterventionReport.format(emptyList()))
    }
}
