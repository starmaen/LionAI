package com.lion.ai.web

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocsLookupTest {

    @Test
    fun allowsOnlyOfficialDocHttpsHosts() {
        assertTrue(DocsLookup.isAllowedDocUrl("https://developer.android.com/guide/topics"))
        assertTrue(DocsLookup.isAllowedDocUrl("https://docs.python.org/3/library/json.html"))
        assertFalse(DocsLookup.isAllowedDocUrl("http://developer.android.com/guide"))
        assertFalse(DocsLookup.isAllowedDocUrl("https://evil.example.com/developer.android.com"))
        assertFalse(DocsLookup.isAllowedDocUrl("https://192.168.1.10/docs"))
    }

    @Test
    fun matchesSourcesByEnglishTopicKeywords() {
        val labels = DocsLookup.matchSources("how to use compose state in android").map { it.label }
        assertTrue(labels.contains("Android Developers"))
        assertTrue(DocsLookup.matchSources("سؤال بالعربية فقط").isEmpty())
    }

    @Test
    fun picksLinksOnAllowedHostsRankedByTopicWords() {
        val links = listOf(
            "State in Compose" to "https://developer.android.com/develop/ui/compose/state",
            "Lists" to "https://developer.android.com/develop/ui/compose/lists",
            "Other site" to "https://example.com/compose/state"
        )
        val picked = DocsLookup.pickLinks(links, "compose state", setOf("developer.android.com"), 3)
        assertEquals("https://developer.android.com/develop/ui/compose/state", picked.first())
        assertFalse(picked.any { it.contains("example.com") })
    }

    @Test
    fun parsesLatestNpmVersionAndModifiedDate() {
        val json = JSONObject(
            """{"dist-tags":{"latest":"18.3.1"},"description":"React",""" +
                """"time":{"modified":"2024-04-26T00:00:00.000Z"}}"""
        )
        val out = DocsLookup.parseNpm(json, "react", "https://registry.npmjs.org/react")
        assertTrue(out.contains("18.3.1"))
        assertTrue(out.contains("2024-04-26"))
    }

    @Test
    fun parsesPypiVersion() {
        val json = JSONObject("""{"info":{"version":"2.31.0","summary":"HTTP library"}}""")
        val out = DocsLookup.parsePypi(json, "requests", "https://pypi.org/pypi/requests/json")
        assertTrue(out.contains("2.31.0"))
    }

    @Test
    fun parsesMavenReleaseAndFallsBackToLatest() {
        assertEquals(
            "1.9.0",
            DocsLookup.parseMavenVersion("<metadata><versioning><release>1.9.0</release></versioning></metadata>")
        )
        assertEquals(
            "2.0.0",
            DocsLookup.parseMavenVersion("<metadata><versioning><latest>2.0.0</latest></versioning></metadata>")
        )
        assertNull(DocsLookup.parseMavenVersion("<metadata/>"))
    }

    @Test
    fun rejectsInvalidPackageNamesBeforeAnyNetworkCall() {
        assertTrue(DocsLookup.packageInfo("npm", "Bad Name!").startsWith("❌"))
        assertTrue(DocsLookup.packageInfo("maven", "no-colon-here").startsWith("❌"))
        assertTrue(DocsLookup.packageInfo("cargo", "serde").startsWith("⛔"))
    }

    @Test
    fun cacheKeyIsStableSha256Hex() {
        val key = DocsLookup.cacheKey("https://kotlinlang.org/docs/home.html")
        assertEquals(64, key.length)
        assertEquals(key, DocsLookup.cacheKey("https://kotlinlang.org/docs/home.html"))
    }
}
