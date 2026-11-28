package com.lion.ai.tools

import com.lion.ai.FakePrefs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** منطق قائمة الخوادم في McpClient على JVM: حفظ/قراءة/بحث/إخفاء توكن. */
class McpClientTest {

    @Test
    fun addThenListRoundTrip() {
        val prefs = FakePrefs()
        McpClient.addServer(prefs, McpServer("github", "GitHub", "https://api.githubcopilot.com/mcp", "tok", true))
        val list = McpClient.servers(prefs)
        assertEquals(1, list.size)
        assertEquals("github", list[0].id)
        assertEquals("https://api.githubcopilot.com/mcp", list[0].url)
        assertEquals("tok", list[0].token)
    }

    @Test
    fun addServerReplacesSameId() {
        val prefs = FakePrefs()
        McpClient.addServer(prefs, McpServer("a", "A", "https://a.example.com/mcp"))
        McpClient.addServer(prefs, McpServer("a", "A2", "https://b.example.com/mcp"))
        val list = McpClient.servers(prefs)
        assertEquals(1, list.size)
        assertEquals("A2", list[0].name)
    }

    @Test
    fun removeServerDeletesOnlyTarget() {
        val prefs = FakePrefs()
        McpClient.addServer(prefs, McpServer("a", "A", "https://a.example.com/mcp"))
        McpClient.addServer(prefs, McpServer("b", "B", "https://b.example.com/mcp"))
        assertTrue(McpClient.removeServer(prefs, "a"))
        assertFalse(McpClient.removeServer(prefs, "a"))
        val remaining = McpClient.servers(prefs)
        assertEquals(1, remaining.size)
        assertEquals("b", remaining[0].id)
    }

    @Test
    fun findMatchesIdOrName() {
        val prefs = FakePrefs()
        McpClient.addServer(prefs, McpServer("gh", "GitHub", "https://api.githubcopilot.com/mcp"))
        assertEquals("gh", McpClient.find(prefs, "gh")?.id)
        assertEquals("gh", McpClient.find(prefs, "GitHub")?.id)
        assertNull(McpClient.find(prefs, "missing"))
        assertNull(McpClient.find(prefs, "  "))
    }

    @Test
    fun malformedJsonYieldsEmptyList() {
        val prefs = FakePrefs()
        prefs.edit().putString(McpConfig.KEY, "not json{").commit()
        assertTrue(McpClient.servers(prefs).isEmpty())
    }

    @Test
    fun entriesWithoutUrlAreDropped() {
        val prefs = FakePrefs()
        prefs.edit().putString(
            McpConfig.KEY,
            """[{"id":"x","name":"X","url":""},{"id":"y","name":"Y","url":"https://y.example.com/mcp"}]"""
        ).commit()
        val list = McpClient.servers(prefs)
        assertEquals(1, list.size)
        assertEquals("y", list[0].id)
    }

    @Test
    fun maskHidesTokenAndShowsState() {
        val on = McpClient.servers(
            FakePrefs().also { p ->
                McpClient.addServer(p, McpServer("gh", "GitHub", "https://api.githubcopilot.com/mcp", "secret"))
            }
        )[0]
        val masked = McpConfig.mask(on)
        assertTrue("يجب إخفاء التوكن", "secret" !in masked)
        assertTrue("مخفي" in masked)
        assertFalse(masked.contains("⚪"))
    }

    @Test
    fun enabledFlagSurvivesRoundTrip() {
        val prefs = FakePrefs()
        McpClient.addServer(prefs, McpServer("a", "A", "https://a.example.com/mcp", enabled = false))
        assertFalse(McpClient.servers(prefs)[0].enabled)
    }

    @Test
    fun savedJsonIsWellFormed() {
        val prefs = FakePrefs()
        McpClient.addServer(prefs, McpServer("gh", "GitHub", "https://api.githubcopilot.com/mcp", "tok", false))
        val raw = prefs.getString(McpConfig.KEY, "")
        val array = JSONObject("""{"v":$raw}""").getJSONArray("v")
        assertEquals(1, array.length())
        assertEquals("gh", array.getJSONObject(0).optString("id"))
    }
}
