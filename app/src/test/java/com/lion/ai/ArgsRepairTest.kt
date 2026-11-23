package com.lion.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.lion.ai.agent.ArgRepair

class ArgsRepairTest {
    @Test
    fun emptyArgsDetection() {
        assertTrue(ArgRepair.isEmptyArgs(JSONObject()))
        assertTrue(ArgRepair.isEmptyArgs(JSONObject("""{"_unparsed_arguments":"{\"path\""}""")))
        assertFalse(ArgRepair.isEmptyArgs(JSONObject("""{"path":"src/Main.kt"}""")))
    }

    @Test
    fun carryArgsCopiesFromLastSuccessfulCall() {
        val target = JSONObject()
        val source = JSONObject("""{"path":"docs/report.md","query":"الميزانية"}""")
        assertTrue(ArgRepair.carryArgs(target, source))
        assertEquals("docs/report.md", target.optString("path"))
        assertEquals("الميزانية", target.optString("query"))
        // لا يُعد النقل مرتين: الهدف لم يعد فارغاً بعد أول نقل.
        assertFalse(ArgRepair.carryArgs(target, JSONObject("""{"path":"other.md"}""")))
    }

    @Test
    fun carryArgsRemovesUnparsedMarkerAndRefusesEmptySource() {
        val target = JSONObject("""{"_unparsed_arguments":"{\"path\""}""")
        assertFalse(ArgRepair.carryArgs(target, JSONObject()))
        assertTrue(ArgRepair.carryArgs(target, JSONObject("""{"url":"https://example.com"}""")))
        assertEquals("https://example.com", target.optString("url"))
        assertFalse(target.has(ArgRepair.UNPARSED))
    }
}
