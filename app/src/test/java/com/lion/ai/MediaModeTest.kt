package com.lion.ai

import com.lion.ai.agent.AgentGate
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.ContextProfiles
import com.lion.ai.tools.ToolGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** وضع «الميديا»: خيار محادثة ثالث بوصول كامل للوسائط والويب بلا أدوات الملفات/الصدفة. */
class MediaModeTest {
    @Test fun mediaIsAThirdChatModeAndRoundTripsById() {
        assertEquals(listOf("general", "code", "media"), ChatMode.entries.map { it.id })
        assertEquals(ChatMode.MEDIA, ChatMode.fromId("media"))
        assertEquals(ChatMode.GENERAL, ChatMode.fromId("unknown"))
    }

    @Test fun mediaProfileHasFullMediaAndWebAccessButNoDevTools() {
        val p = ContextProfiles.of(ChatMode.MEDIA, FakePrefs(), "اعرض لي صورة لبرج إيفل")
        assertTrue(p.allowTools)
        assertTrue(ToolGroup.MEDIA in p.groups && ToolGroup.WEB in p.groups && ToolGroup.MCP in p.groups)
        assertFalse(ToolGroup.SHELL in p.groups || ToolGroup.FILES in p.groups || ToolGroup.GITHUB in p.groups)
        assertFalse(p.injectProjectContext)
        assertTrue(p.promptSuffix.contains("image_generate") && p.promptSuffix.contains("[[MEDIA:"))
    }

    @Test fun mediaModeWorksEvenWhenToolsEverywhereIsOff() {
        val prefs = FakePrefs().apply { edit().putBoolean("tools_everywhere", false).apply() }
        assertTrue(ContextProfiles.of(ChatMode.MEDIA, prefs, "شغّل أغنية").allowTools)
        assertFalse(ContextProfiles.of(ChatMode.GENERAL, prefs, "شغّل أغنية").allowTools)
    }

    @Test fun filmSongAndClipRequestsOpenToolsInAnyMode() {
        val asks = listOf("شغّل لي فيلم معبودة الجماهير", "ابحث عن أغنية لعبد الحليم", "اعرض مقطع من مسلسل باب الحارة", "أريد صور برج إيفل")
        for (mode in ChatMode.entries) asks.forEach { assertTrue("$mode: $it", AgentGate.shouldUseAgent(it, false, mode)) }
    }

    @Test fun ordinaryQuestionsStillAnswerDirectlyInMediaMode() {
        assertFalse(AgentGate.shouldUseAgent("مرحبا", false, ChatMode.MEDIA))
        assertFalse(AgentGate.shouldUseAgent("ما هو العدل؟", false, ChatMode.MEDIA))
    }
}
