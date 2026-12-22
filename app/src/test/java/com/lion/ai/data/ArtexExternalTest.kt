package com.lion.ai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtexExternalTest {
    private fun request(path: String, body: String) =
        ("POST $path HTTP/1.1\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body").byteInputStream()

    @Test
    fun reportIsReadOnlyWithTheSecretPath() {
        assertEquals("P|تشغيل", ArtexExternal.readReport(request("/abc", "P|تشغيل"), "abc"))
        assertNull(ArtexExternal.readReport(request("/wrong", "OK|"), "abc"))
    }

    @Test
    fun shellValuesAreQuoted() {
        assertEquals("'a'\\''b'", ArtexExternal.shellQuote("a'b"))
    }

    @Test
    fun longReportBodyIsNotTruncatedBelowTwentyThousandBytes() {
        val long = "D|" + "x".repeat(19_000)
        assertEquals(long, ArtexExternal.readReport(request("/abc", long), "abc"))
    }
}

class ArtexScanGoalTest {
    @Test
    fun goalNamesTheTargetAndIsLongEnough() {
        val goal = ArtexLocal.scanGoal("example.test", "")
        org.junit.Assert.assertTrue(goal.length >= 80 && goal.contains("example.test"))
    }
}
