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

    // LION-UNIFIED-SOURCES: الوضع العام مربوط بمواقع المستخدم وخوادم MCP أيضاً (المباشر وحده بلا بحث).
    @Test fun resourcesAndMcpAssistCoverGeneralMediaAndCodeExceptDirect() {
        assertTrue(SearchPaths.resourcesGround(ChatMode.GENERAL))
        assertTrue(SearchPaths.resourcesGround(ChatMode.MEDIA))
        assertTrue(SearchPaths.resourcesGround(ChatMode.CODE))
        assertFalse(SearchPaths.resourcesGround(ChatMode.DIRECT))
        assertTrue(SearchPaths.toolResources(ChatMode.GENERAL))
        assertTrue(SearchPaths.toolResources(ChatMode.MEDIA))
        assertTrue(SearchPaths.toolResources(ChatMode.CODE))
        assertFalse(SearchPaths.toolResources(ChatMode.DIRECT))
        // مساعدة MCP: رابط صريح يُقرأ، أو بحث ويب عاد فارغاً فيُسأل MCP بدل الاعتذار.
        assertTrue(SearchPaths.mcpAssist(ChatMode.GENERAL, hasLink = true, searchEmpty = false))
        assertTrue(SearchPaths.mcpAssist(ChatMode.GENERAL, hasLink = false, searchEmpty = true))
        assertFalse(SearchPaths.mcpAssist(ChatMode.GENERAL, hasLink = false, searchEmpty = false))
        assertFalse(SearchPaths.mcpAssist(ChatMode.DIRECT, hasLink = true, searchEmpty = true))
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
        // سقف جدرّي: المسار العام (محركات + أخبار + مواقع + MCP معاً) لا يتجاوز 8 ثوانٍ مهما تعطّل مصدر.
        assertTrue(WebGrounding.FAST_SEARCH_BUDGET_MS <= 8_000L)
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

    // ===== حزمة الوضع العام: ويب + مواقع + MCP، بلا أدوات وسائط =====

    @Test fun generalProfileHasWebSitesAndMcpButNoMediaTools() {
        val prefs = FakePrefs().apply {
            edit().putBoolean("agent_tools", true).putBoolean("tools_everywhere", true).apply()
        }
        // حتى مع ذكر صريح لكلمات الوسائط لا تُفتح مجموعة MEDIA في الوضع العام، لكن MCP مفتوحة.
        val play = ContextProfiles.of(ChatMode.GENERAL, prefs, "شغلي اغنية ويوتيوب")
        assertFalse(ToolGroup.MEDIA in play.groups)
        assertTrue(ToolGroup.MCP in play.groups)
        assertTrue(ToolGroup.WEB in play.groups)
        // محادثة عادية: أساس الويب + MCP (وعي الخوادم المختصة يظهر حسب المجال).
        val plain = ContextProfiles.of(ChatMode.GENERAL, prefs, "كيف حالك اليوم")
        assertTrue(ToolGroup.WEB in plain.groups && ToolGroup.META in plain.groups && ToolGroup.MCP in plain.groups)
        assertFalse(ToolGroup.MEDIA in plain.groups)
        // وضع الميديا والمطوّر لا يتغيّران.
        val media = ContextProfiles.of(ChatMode.MEDIA, prefs, "شغلي اغنية")
        assertTrue(ToolGroup.MEDIA in media.groups && ToolGroup.MCP in media.groups)
        val code = ContextProfiles.of(ChatMode.CODE, prefs, "أصلح البناء")
        assertTrue(ToolGroup.MEDIA in code.groups && ToolGroup.MCP in code.groups)
    }

    @Test fun generalPromptDescribesFastPathSourcesAndMediaRedirect() {
        val prefs = FakePrefs().apply {
            edit().putBoolean("agent_tools", true).putBoolean("tools_everywhere", true).apply()
        }
        val suffix = ContextProfiles.of(ChatMode.GENERAL, prefs, "ما هي عاصمة فرنسا").promptSuffix
        assertTrue(suffix.contains("المسار العام السريع"))
        assertTrue(suffix.contains("وضع «الميديا»"))
        assertTrue(suffix.contains("خوادم MCP"))
        assertTrue(suffix.contains("مواقع المستخدم"))
    }

    // LION-INFO-GUARD: سؤال مواعيد/نتائج/أخبار ليس طلب تشغيل وسائط في أي وضع.
    @Test fun infoQueriesAboutMatchesAreNotPlaybackRequests() {
        val info = listOf(
            "ما مواعيد مباريات اليوم في دوري أبطال أوروبا؟",
            "أريد مواعيد مباريات اليوم بكرة القدم",
            "نتائج مباريات اليوم",
            "جدول ترتيب الدوري الإنجليزي",
            "أخبار مباراة ريال مدريد اليوم"
        )
        val prefs = FakePrefs()
        for (q in info) {
            assertFalse("info: $q", com.lion.ai.media.MediaAutoBlock.shouldBuild(q))
            assertFalse("media-direct: $q", SearchPaths.mediaAnswersDirectly(ChatMode.MEDIA, hasImage = false, prompt = q))
            assertFalse("hint: $q", SearchPaths.mediaHint(ChatMode.GENERAL, false, q, "جواب"))
            // سؤال المواعيد يُبحث في العام والميديا معاً (أخبار + محركات + مواقع + MCP).
            assertTrue("search-general: $q", com.lion.ai.agent.CentralBrain.shouldSearch(prefs, com.lion.ai.agent.TaskKind.GENERAL, ChatMode.GENERAL, q, central = true))
            assertTrue("search-media: $q", com.lion.ai.agent.CentralBrain.shouldSearch(prefs, com.lion.ai.agent.TaskKind.GENERAL, ChatMode.MEDIA, q, central = true))
        }
        // وأفعال التشغيل الصريحة تبقى طلب وسائط.
        listOf("شغّل أغنية أم كلثوم", "شاهد ملخص المباراة", "شغّل مباراة ريال مدريد", "فيلم العائدون").forEach {
            assertTrue("play: $it", com.lion.ai.media.MediaAutoBlock.shouldBuild(it))
        }
    }
}
