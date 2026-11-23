package com.lion.ai

import com.lion.ai.agent.TaskContinuity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteUncertainTest {
    @Test fun remoteUncertainResolvedByRemoteRead() {
        val m = TaskContinuity()
        val key = m.key("github_push_workspace", JSONObject().put("path", "repos/a/b"))
        m.beginMutation(key)
        m.recordMutation(key, "Software caused connection abort", ok = false, definite = false, path = "repos/a/b", remote = true)
        assertTrue(m.hasUncertainMutation())
        assertEquals(1, m.resolveUncertainRemote())
        assertFalse(m.hasUncertainMutation())
    }

    @Test fun localUncertainNotResolvedByRemoteRead() {
        val m = TaskContinuity()
        val key = m.key("shell_exec", JSONObject().put("command", "x"))
        m.beginMutation(key)
        m.recordMutation(key, "timeout", ok = false, definite = false, path = "", remote = false)
        assertEquals(0, m.resolveUncertainRemote())
        assertTrue(m.hasUncertainMutation())
    }
}
