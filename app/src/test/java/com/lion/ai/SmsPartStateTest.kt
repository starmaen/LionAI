package com.lion.ai

import com.lion.ai.agent.LogStatus
import com.lion.ai.agent.SmsPartState
import org.junit.Assert.assertEquals
import org.junit.Test

class SmsPartStateTest {
    @Test fun allPartsMustBeSentAndDelivered() {
        var s = SmsPartState.initial(2)
        s = s.record(1, delivery = true, success = true)
        s = s.record(0, delivery = false, success = true)
        assertEquals(LogStatus.SENDING, s.status())
        s = s.record(1, delivery = false, success = true)
        assertEquals(LogStatus.SENT, s.status())
        s = s.record(0, delivery = true, success = true)
        assertEquals(LogStatus.DELIVERED, s.status())
    }

    @Test fun failedPartCannotBeOverwrittenByLateSuccess() {
        var s = SmsPartState.initial(2).record(0, false, false)
        s = s.record(0, false, true).record(1, false, true)
        assertEquals(LogStatus.FAILED, s.status())
        assertEquals(s, s.record(4, false, true))
    }

    @Test fun deliveryFailureIsDifferentFromSendFailure() {
        val s = SmsPartState.initial(1).record(0, false, true).record(0, true, false)
        assertEquals(LogStatus.DELIVERY_FAILED, s.status())
    }
}
