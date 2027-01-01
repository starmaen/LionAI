package com.lion.ai.web

import com.lion.ai.FakePrefs
import com.lion.ai.data.UserWebSites
import com.lion.ai.providers.BUILTIN_PROVIDERS
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.providerInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPagesTest {
    @Test
    fun parsesOnlySafeMediaItems() {
        val reply = MediaPages.PREFIX +
            """[{"kind":"video","url":"https://a.test/v.mp4"},{"kind":"image","url":"file:///etc/x"}]"""
        assertEquals(listOf(MediaPages.Item("video", "https://a.test/v.mp4")), MediaPages.parse(reply))
        assertTrue(MediaPages.parse("رد نصي").isEmpty())
    }

    @Test
    fun markersMatchChatRenderer() {
        assertEquals("[[VIDEO:u]]", MediaPages.marker("video", "u"))
        assertEquals("[[AUDIO:u]]", MediaPages.marker("audio", "u"))
        assertTrue(MediaPages.marker("image", "u").startsWith("!["))
    }

    @Test
    fun builtinMediaPagesGetMediaAdapters() {
        val pages = BUILTIN_PROVIDERS.filter { MediaPages.isPage(it) }
        val adapters = WebSiteAdapters.build(pages, emptyList())
        assertTrue(adapters.isNotEmpty())
        assertTrue(adapters.all { it.media in setOf("image", "video", "audio") })
    }

    @Test
    fun mediaPageIsSelectableForChatLikeWebPage() {
        val info = providerInfo("deepai_img")
        assertTrue(info.supportsAppChat)
        assertTrue(WebChatRuntime.isWeb("deepai_img"))
        assertEquals("web-session", WebChatRuntime.model(FakePrefs(), "deepai_img"))
    }

    @Test
    fun checkPromptMatchesMediaKind() {
        assertTrue(MediaPages.testPrompt(providerInfo("deepai_img")).isNotBlank())
        assertTrue(MediaPages.testPrompt(providerInfo("suno_web")).isNotBlank())
    }

    @Test
    fun disabledMediaPageCheckFailsCleanly() {
        val prefs = FakePrefs()
        prefs.edit().putBoolean("enabled_deepai_img", false).apply()
        assertTrue(MediaPages.check(prefs, "deepai_img").contains("معطّلة"))
    }

    @Test
    fun activeMediaProviderIsStoredAndCleared() {
        val prefs = FakePrefs()
        assertEquals("", MediaPages.activeId(prefs))
        MediaPages.setActive(prefs, "deepai_img")
        assertEquals("deepai_img", MediaPages.activeId(prefs))
        assertEquals("deepai_img", MediaPages.linked(prefs).first().id)
        MediaPages.setActive(prefs, null)
        assertEquals("", MediaPages.activeId(prefs))
    }

    @Test
    fun disabledMediaProviderIsNotActive() {
        val prefs = FakePrefs()
        MediaPages.setActive(prefs, "deepai_img")
        prefs.edit().putBoolean("enabled_deepai_img", false).apply()
        assertEquals("", MediaPages.activeId(prefs))
    }

    @Test
    fun userPageKeepsItsMediaCategory() {
        val entry = UserWebSites.Entry("web_clip", "Clip", "https://clip.test/create", category = "video")
        val restored = UserWebSites.parse(UserWebSites.serialize(listOf(entry))).single()
        assertEquals("video", restored.category)
        assertEquals(ProviderGroup.MEDIA, UserWebSites.toInfo(restored).group)
    }
}
