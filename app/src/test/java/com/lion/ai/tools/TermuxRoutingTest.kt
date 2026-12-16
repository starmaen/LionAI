package com.lion.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** توجيه أوامر pkg/apt/dpkg وبادئة termux إلى بيئة Termux الاختيارية، وسلامة فهرس البحث. */
class TermuxRoutingTest {

    @Test
    fun packageManagerCommandsAreRoutedAsIs() {
        assertEquals("pkg install -y python", ShellTools.termuxScript("pkg install -y python"))
        assertEquals("apt update", ShellTools.termuxScript("apt update"))
        assertEquals("dpkg -l", ShellTools.termuxScript("dpkg -l"))
    }

    @Test
    fun termuxPrefixIsStripped() {
        assertEquals("pkg list-installed", ShellTools.termuxScript("termux pkg list-installed"))
        assertEquals("", ShellTools.termuxScript("termux"))
    }

    @Test
    fun otherCommandsAreNotRouted() {
        assertNull(ShellTools.termuxScript("git status"))
        assertNull(ShellTools.termuxScript("apk add git"))
        assertNull(ShellTools.termuxScript("ls -la"))
    }

    @Test
    fun termuxAndDpkgAreAllowedCommands() {
        assertTrue("termux" in ShellTools.ALLOWED)
        assertTrue("dpkg" in ShellTools.ALLOWED)
    }

    @Test
    fun searchHubIdsAreUniqueAndTemplatesAreHttpsWithPlaceholder() {
        val ids = SearchHubs.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (hub in SearchHubs.ALL) {
            assertTrue("${hub.id} يجب أن يستخدم https", hub.template.startsWith("https://"))
            assertTrue("${hub.id} يجب أن يحوي {q}", "{q}" in hub.template)
        }
    }

    @Test
    fun requestedEnginesAndCentersArePresent() {
        for (id in listOf("google", "yandex", "bing", "duckduckgo", "xda-forums", "android-docs", "stackoverflow")) {
            assertTrue("المركز $id غائب", SearchHubs.byId(id) != null)
        }
    }

    @Test
    fun urlEncodesQueryAndKeepsArabic() {
        val google = SearchHubs.byId("google")!!
        assertEquals("https://www.google.com/search?q=kotlin+coroutines", SearchHubs.url(google, " kotlin coroutines "))
        assertTrue("%" in SearchHubs.url(google, "بحث"))
    }

    @Test
    fun catalogDescriptionExposesSearchHubsToEveryProvider() {
        val text = McpCatalog.describe()
        assertTrue("yandex" in text)
        assertTrue("xda-forums" in text)
        // يبقى DuckDuckGo مركز بحث مباشراً، أما خادم MCP المكرر فمحذوف عمداً.
        assertTrue("duckduckgo" in text)
        assertTrue(SearchHubs.byId("duckduckgo") != null)
        assertNull(McpCatalog.byId("duckduckgo"))
        assertTrue(McpCatalog.deprecatedReason("duckduckgo") != null)
    }
}
