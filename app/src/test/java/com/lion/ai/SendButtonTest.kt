package com.lion.ai

import android.content.SharedPreferences
import com.lion.ai.data.CachedPreferences
import com.lion.ai.ui.acceptsStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SendButtonTest {
    private var reads = 0

    private fun prefs(): CachedPreferences {
        val base = FakePrefs(linkedMapOf("k" to "v"))
        return CachedPreferences(object : SharedPreferences by base {
            override fun getString(key: String, defValue: String?): String? {
                reads++
                return base.getString(key, defValue)
            }
        })
    }

    @Test fun repeatedReadsDecryptOnce() {
        val p = prefs()
        repeat(100) { assertEquals("v", p.getString("k", "")) }
        assertEquals(1, reads)
    }

    @Test fun writesAndRemovalsAreSeenAtOnce() {
        val p = prefs()
        p.getString("k", "")
        p.edit().putString("k", "new").apply()
        assertEquals("new", p.getString("k", ""))
        p.edit().remove("k").apply()
        assertEquals("d", p.getString("k", "d"))
    }

    @Test fun missingKeyKeepsEachCallersDefault() {
        val p = prefs()
        assertEquals("a", p.getString("none", "a"))
        assertEquals("b", p.getString("none", "b"))
    }

    @Test fun quickSecondTapDoesNotStop() {
        assertFalse(acceptsStop(1_200, 1_000))
        assertTrue(acceptsStop(2_000, 1_000))
        assertTrue(acceptsStop(10, 0))
    }
}
