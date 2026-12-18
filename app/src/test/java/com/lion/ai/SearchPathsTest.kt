package com.lion.ai

import com.lion.ai.agent.AgentGate
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.ContextProfiles
import com.lion.ai.web.SearchPaths
import com.lion.ai.web.WebGrounding
import com.lion.ai.tools.ToolGroup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-PATH-SPLIT: فصل ثلاثة مسارات البحث —
 * العام السريع (محركات أساسية)، الميديا (يوتيوب/صور/فيديو وأدواتها)، المطوّر (كامل).
 * شكوى المستخدم: «البحث العام بطيء جداً» — هذا الاختبار يثبّت أن مسار السؤال العادي
 * لا يمرّ من قنوات الميديا ولا المطوّر ولا يفتح حلقة أدوات لطلب تشغيل.
 */
class SearchPathsTest {

    // ===== قرارات المسارات =====

    @Test fun generalGroundingIsFastUnlessDeepDevTask() {
        assertTrue(SearchPaths.groundingFast(ChatMode.GENERAL, deep = false))
        // سؤال تطوير في العام (قراءة عميقة) يبقى مساره الكامل — الأمور التقنية تحتاج أدواتها.
        assertFalse(SearchPaths.groundingFast(ChatMode.GENERAL, deep = true))
        assertFalse(SearchPaths.groundingFast(ChatMode.MEDIA, deep = false))
        assertFalse(SearchPaths.groundingFast(ChatMode.CODE, deep = false))
    }

    @Test fun resourcesAndMcpAssistAreOutsideTheGeneralPath() {
        assertFalse(SearchPaths.resourcesGround(ChatMode.GENERAL))
        assertTrue(SearchPaths.resourcesGround(ChatMode.MEDIA))
        assertTrue(SearchPaths.resourcesGround(ChatMode.CODE))
        assertFalse(SearchPaths.toolResources(ChatMode.GENERAL))
        assertTrue(SearchPaths.toolResources(ChatMode.CODE))
        // مساعدة MCP: رابط صريح يُقرأ في العام، وإلا لا تأخير بلا قيمة.
        assertTrue(SearchPaths.mcpAssist(ChatMode.GENERAL, hasLink = true, searchEmpty = false))
        assertFalse(SearchPaths.mcpAssist(ChatMode.GENERAL, hasLink = false, searchEmpty = true))
        assertFalse(SearchPaths.mcpAssist(ChatMode.GENERAL, hasLink = false, searchEmpty = false))
        assertTrue(SearchPaths.mcpAssist(ChatMode.CODE, hasLink = false, searchEmpty = true))
    }

    @Test fun mediaAutoBlockRunsOnlyInMediaMode() {
        assertTrue(SearchPaths.mediaAuto(ChatMode.MEDIA))
        assertFalse(SearchPaths.mediaAuto(ChatMode.GENERAL))
        assertFalse(SearchPaths.mediaAuto(ChatMode.CODE))
    }

    // LION-MEDIA-DIRECT: طلب التشغيل في وضع الميديا يُجاب مباشرة بلا حلقة أدوات ولا انتظار مزوّد.
    @Test fun playRequestsAnswerDirectlyFromMediaBlockInMediaMode() {
        val play = "شغلي أغنية ام كلثوم"
        assertTrue(SearchPaths.mediaAnswersDirectly(ChatMode.MEDIA, hasImage = false, prompt = play))
        assertFalse(SearchPaths.mediaAnswersDirectly(ChatMode.GENERAL, hasImage = false, prompt = play))
        assertFalse(SearchPaths.mediaAnswersDirectly(ChatMode.CODE, hasImage = false, prompt = play))
        // صورة مرفقة أو سؤال معرفي عن الفيلم: يبقى المسار العادي.
        assertFalse(SearchPaths.mediaAnswersDirectly(ChatMode.MEDIA, hasImage = true, prompt = play))
        assertFalse(SearchPaths.mediaAnswersDirectly(ChatMode.MEDIA, hasImage = false, prompt = "من هو مخرج فيلم العائدون؟"))
    }

    @Test fun toolSearchIsFastOnlyInGeneralMode() {
        assertTrue(SearchPaths.toolSearchFast(ChatMode.GENERAL))
        assertFalse(SearchPaths.toolSearchFast(ChatMode.MEDIA))
        assertFalse(SearchPaths.toolSearchFast(ChatMode.CODE))
    }

    @Test fun fastBudgetIsStrictlyShorterThanFullSearch() {
        // سقف جدرّي: المسار العام لا يتجاوز 5 ثوانٍ مهما تعطّل محرك.
        assertTrue(WebGrounding.FAST_SEARCH_BUDGET_MS <= 5_000L)
        assertTrue(WebGrounding.FAST_SEARCH_BUDGET_MS > 0L)
    }

    // ===== طلب البحث الصريح يُجاب مباشرة في العام =====

    @Test fun plainSearchRequestAnswersDirectlyInGeneralWithWebOnlyGroups() {
        val groups = setOf(ToolGroup.META, ToolGroup.WEB)
        assertTrue(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "ابحث عن أفضل الهواتف لعام 2026", groups))
        assertTrue(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "أعطني مصادر عن الذكاء الاصطناعي", groups))
        // غير العام أو مهمة مفتوحة أو أدوات محلية: يبقى الوكيل.
        assertFalse(SearchPaths.searchAnswersDirectly(ChatMode.CODE, "ابحث عن أفضل الهواتف", groups))
        assertFalse(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "ابحث عن أفضل الهواتف", groups, hasWork = true))
        assertFalse(
            SearchPaths.searchAnswersDirectly(
                ChatMode.GENERAL, "ابحث في ملفاتي عن كلمة",
                groups + ToolGroup.FILES
            )
        )
    }

    @Test fun searchDirectlySkipsLinksFetchActionsAndImages() {
        val groups = setOf(ToolGroup.META, ToolGroup.WEB)
        // رابط ملصوق أو أفعال جلب أو طلب صور: تحتاج أدوات فعلياً (web_fetch/image_generate).
        assertFalse(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "ابحث وافتح https://example.com/a", groups))
        assertFalse(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "اقرأ الرابط وابحث عن تفاصيله", groups))
        assertFalse(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "ابحث وولّد صورة لأسد", groups))
        assertFalse(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "ابحث عن صورة برج إيفل", groups))
        assertFalse(SearchPaths.searchAnswersDirectly(ChatMode.GENERAL, "ابحث عن أفضل الهواتف ```code```", groups))
    }

    // ===== إشارة الانتقال لوضع الميديا =====

    @Test fun mediaHintAppearsForPlayRequestsInGeneralOnly() {
        val play = "شغلي أغنية ام كلثوم"
        assertTrue(SearchPaths.mediaHint(ChatMode.GENERAL, hasImage = false, prompt = play, reply = "تفضل"))
        assertFalse(SearchPaths.mediaHint(ChatMode.MEDIA, hasImage = false, prompt = play, reply = "تفضل"))
        assertFalse(SearchPaths.mediaHint(ChatMode.GENERAL, hasImage = true, prompt = play, reply = "تفضل"))
        // رد يحمل علامة وسائط أو بطاقة أصلاً: لا إشارة.
        assertFalse(
            SearchPaths.mediaHint(ChatMode.GENERAL, false, play, "انظر [[MEDIA:https://y.tube/x]]")
        )
        assertFalse(SearchPaths.mediaHint(ChatMode.GENERAL, false, play, "⚠️ تعذّر"))
        // سؤال عادي بلا طلب تشغيل: لا إشارة.
        assertFalse(SearchPaths.mediaHint(ChatMode.GENERAL, false, "ما هو العدل؟", "جواب"))
    }

    @Test fun playRequestDoesNotOpenAgentLoopInGeneral() {
        assertFalse(AgentGate.shouldUseAgent("شغّل لي فيلم العائدون", false, ChatMode.GENERAL))
        assertFalse(AgentGate.shouldUseAgent("ابحث عن أغنية ام كلثوم", false, ChatMode.GENERAL))
        // الميديا والمطوّر يبقيان على مسارهما الكامل.
        assertTrue(AgentGate.shouldUseAgent("شغّل لي فيلم العائدون", false, ChatMode.MEDIA))
        assertTrue(AgentGate.shouldUseAgent("شغّل لي فيلم العائدون", false, ChatMode.CODE))
    }

    // ===== حزمة الوضع العام: بلا أدوات وسائط ولا خوادم =====

    @Test fun generalProfileExcludesMediaAndMcpToolGroups() {
        val prefs = FakePrefs().apply {
            edit().putBoolean("agent_tools", true).putBoolean("tools_everywhere", true).apply()
        }
        // حتى مع ذكر صريح لكلمات الوسائط لا تُفتح مجموعة MEDIA في الوضع العام.
        val play = ContextProfiles.of(ChatMode.GENERAL, prefs, "شغلي اغنية ويوتيوب")
        assertFalse(ToolGroup.MEDIA in play.groups)
        assertFalse(ToolGroup.MCP in play.groups)
        assertTrue(ToolGroup.WEB in play.groups)
        // محادثة عادية: أساس الويب فقط.
        val plain = ContextProfiles.of(ChatMode.GENERAL, prefs, "كيف حالك اليوم")
        assertTrue(ToolGroup.WEB in plain.groups && ToolGroup.META in plain.groups)
        assertFalse(ToolGroup.MEDIA in plain.groups)
        // وضع الميديا والمطوّر لا يتغيّران.
        val media = ContextProfiles.of(ChatMode.MEDIA, prefs, "شغلي اغنية")
        assertTrue(ToolGroup.MEDIA in media.groups && ToolGroup.MCP in media.groups)
        val code = ContextProfiles.of(ChatMode.CODE, prefs, "أصلح البناء")
        assertTrue(ToolGroup.MEDIA in code.groups && ToolGroup.MCP in code.groups)
    }

    @Test fun generalPromptDescribesFastPathAndMediaRedirect() {
        val prefs = FakePrefs().apply {
            edit().putBoolean("agent_tools", true).putBoolean("tools_everywhere", true).apply()
        }
        val suffix = ContextProfiles.of(ChatMode.GENERAL, prefs, "ما هي عاصمة فرنسا").promptSuffix
        assertTrue(suffix.contains("المسار العام السريع"))
        assertTrue(suffix.contains("وضع «الميديا»"))
        assertFalse(suffix.contains("خوادم MCP"))
    }
}
