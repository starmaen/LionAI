package com.lion.ai

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.TaskContinuity

class RerunAfterChangeTest {
    /** نتيجة تشغيل تصبح قديمة فقط بعد كتابة لاحقة؛ التكرار المتتالي بلا تغيير يبقى محمياً. */
    @Test fun runReceiptIsStaleOnlyAfterALaterMutation() {
        val m = TaskContinuity()
        m.beginMutation("run"); m.recordMutation("run", "ok", ok = true)
        assertFalse(m.changedSince(m.receipt("run")!!))
        m.beginMutation("edit"); m.recordMutation("edit", "✅ عُدِّل", ok = true, definite = true, path = "lion_test/ping.js")
        assertTrue(m.changedSince(m.receipt("run")!!))
        assertFalse(m.changedSince(m.receipt("edit")!!))
    }

    @Test fun legacyReceiptWithoutEpochStaysProtected() {
        val m = TaskContinuity()
        m.beginMutation("x"); m.recordMutation("x", "o", ok = true)
        assertFalse(m.changedSince(JSONObject().put("state", "done")))
    }
}
