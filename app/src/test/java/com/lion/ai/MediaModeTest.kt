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
        assertEquals(listOf("direct", "general", "code", "media"), ChatMode.entries.map { it.id })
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

    @Test fun filmSongAndClipRequestsOpenToolsInMediaAndDevButNotInGeneral() {
        val plays = listOf("شغّل لي فيلم معبودة الجماهير", "ابحث عن أغنية لعبد الحليم", "اعرض مقطع من مسلسل باب الحارة")
        // LION-PATH-SPLIT: مسار الميديا يعمل في وضعَي الميديا والمطوّر.
        for (mode in listOf(ChatMode.MEDIA, ChatMode.CODE)) {
            plays.forEach { assertTrue("$mode: $it", AgentGate.shouldUseAgent(it, false, mode)) }
        }
        // في الوضع العام لا تُفتح حلقة أدوات لطلب تشغيل — جواب مباشر مع إشارة الانتقال لوضع الميديا.
        plays.forEach { assertFalse("GENERAL: $it", AgentGate.shouldUseAgent(it, false, ChatMode.GENERAL)) }
        // طلب الصور يبقى في العام: أدواته (image_generate/web_images) في مجموعة الويب.
        assertTrue(AgentGate.shouldUseAgent("أريد صور برج إيفل", false, ChatMode.GENERAL))
    }

    @Test fun ordinaryQuestionsStillAnswerDirectlyInMediaMode() {
        assertFalse(AgentGate.shouldUseAgent("مرحبا", false, ChatMode.MEDIA))
        assertFalse(AgentGate.shouldUseAgent("ما هو العدل؟", false, ChatMode.MEDIA))
    }

    @Test fun mediaEditingToolsLiveInMediaGroupNotInFilesGroup() {
        // LION-MEDIA-LINK: تعديل الصورة والفيديو وقراءتهما ضمن الوسائط نفسها، فيراها مزوّد
        // وضع الوسائط (حتى مزوّد function-calling المقيّد) من دون فتح مجموعات الملفات.
        val edits = listOf("image_edit", "image_read", "image_info", "video_trim", "video_read")
        edits.forEach { name ->
            assertEquals("$name يجب أن يكون في مجموعة الوسائط", ToolGroup.MEDIA, com.lion.ai.tools.AiTools.byName.getValue(name).group)
        }
        val p = ContextProfiles.of(ChatMode.MEDIA, FakePrefs(), "عدّل الصورة وقصّ الفيديو")
        assertTrue(ToolGroup.MEDIA in p.groups)
        assertFalse(ToolGroup.FILES in p.groups)
        // وصف الوسائط يوجّه إلى كل فروع الوسائط لا إلى يوتيوب وحده.
        listOf("live_play", "iptv_search", "image_edit", "video_trim", "media_convert", "site_search", "[[AUDIO:").forEach {
            assertTrue("ناقص من تعليمات الوسائط: $it", p.promptSuffix.contains(it))
        }
    }
}
