package com.lion.ai.web

import com.lion.ai.FakePrefs
import com.lion.ai.agent.AgentGate
import com.lion.ai.agent.CentralBrain
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.TaskKind
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ToolGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * شكوى المستخدم: سؤال عن أخبار الرياضة أو السياسة يردّ عليه المزود بـ«لا أملك أدوات» لأن فتح الأدوات
 * كان مرتبطاً بكلمات ضيقة. هذه الاختبارات تثبّت أن المعلومة الحيّة بأي صياغة تفتح البوابة والمجموعات في كل الأوضاع.
 */
class LiveInfoTest {
    private val live = listOf(
        "ما آخر أخبار الدوري الإنجليزي؟",
        "كيف انتهت مباراة ريال مدريد أمس؟",
        "من فاز بكأس العالم؟",
        "ماذا يحدث في مفاوضات وقف إطلاق النار؟",
        "what is happening in the election today",
        "who won the champions league final",
        "أخبار السينما والمهرجانات هذا الأسبوع",
        "latest oscar nominations",
        "سعر الذهب اليوم",
        "طقس دمشق غداً",
        "من هو رئيس الوزراء الحالي في بريطانيا؟",
        // LION-SEARCH-QA: شكوى المستخدم «حتى معلومة بسيطة عن عادل إمام: عايش ولا ميت».
        "هل عادل امام عايش ولا ميت؟"
    )

    private val plain = listOf(
        "مرحبا",
        "ما هي عاصمة فرنسا؟",
        "ما هو العدل؟",
        "اكتب لي رسالة شكر لصديقي",
        "اشرح لي الرياضيات للصف الخامس",
        "ما هدف هذا التطبيق؟",
        "عدّل هذه الفقرة لتكون أقصر",
        "اكتب قصة عن فيلم قديم"
    )

    @Test fun liveInfoQuestionsAreDetected() {
        live.forEach { assertTrue("لم تُكتشف: $it", LiveInfo.matches(it)) }
    }

    @Test fun ordinaryChatIsNotLiveInfo() {
        plain.forEach { assertFalse("اكتُشفت خطأً: $it", LiveInfo.matches(it)) }
    }

    @Test fun pricesAndWeatherAreFactsNotNews() {
        assertEquals(LiveInfo.Kind.FACT, LiveInfo.kindOf("سعر الذهب اليوم"))
        assertFalse(LiveInfo.isNews("طقس دمشق غداً"))
        assertTrue(LiveInfo.isNews("آخر أخبار الدوري"))
    }

    @Test fun gateOpensToolsInEveryModeForLiveInfo() {
        for (mode in ChatMode.values().filter { it != ChatMode.DIRECT }) {
            live.forEach { assertTrue("$mode: $it", AgentGate.shouldUseAgent(it, false, mode)) }
            listOf("مرحبا", "ما هي عاصمة فرنسا؟", "ما هو العدل؟", "اكتب لي رسالة شكر لصديقي").forEach {
                assertFalse("$mode: $it", AgentGate.shouldUseAgent(it, false, mode))
            }
        }
    }

    @Test fun generalNewsIsAnsweredDirectlyWithoutAgentLoop() {
        listOf("ما آخر أخبار الدوري الإنجليزي؟", "كيف انتهت مباراة ريال مدريد أمس؟", "ماذا يحدث في المفاوضات؟").forEach {
            assertTrue(it, AgentGate.answersLiveDirectly(it, ChatMode.GENERAL, false))
            assertFalse("المطوّر يبقى وكيلياً: $it", AgentGate.answersLiveDirectly(it, ChatMode.CODE, false))
            assertFalse("مهمة مفتوحة: $it", AgentGate.answersLiveDirectly(it, ChatMode.GENERAL, true))
        }
        // LION-SEARCH-QA: الأسعار والطقس صارت تُجاب مباشرة مؤسَّسة — كانت تُشغّل حلقة أدوات
        // كاملة فتتأخر دقائق (جزء من شكوى «البحث بطيء جداً في كل الأوضاع»).
        assertTrue(AgentGate.answersLiveDirectly("سعر الذهب اليوم", ChatMode.GENERAL, false))
        assertFalse(AgentGate.answersLiveDirectly("افحص أخبار المشروع في github.com/a/b", ChatMode.GENERAL, false))
    }

    @Test fun personStatusQuestionsAreGroundedNotAnsweredFromMemory() {
        // شكوى المستخدم: «حتى الحصول على معلومة بسيطة عن عادل إمام: عايش ولا ميت» كان يُجاب
        // من ذاكرة النموذج بلا بحث — الآن معلومة حيّة: يُكتشف ويُبحث ويُجاب مباشرة.
        assertTrue(LiveInfo.matches("هل عادل امام عايش ولا ميت؟"))
        assertEquals(LiveInfo.Kind.NEWS, LiveInfo.kindOf("هل عادل امام عايش ولا ميت؟"))
        assertTrue(WebGrounding.shouldSearch(TaskKind.FAST, "هل عادل امام عايش ولا ميت؟"))
        assertTrue(AgentGate.answersLiveDirectly("هل عادل امام عايش ولا ميت؟", ChatMode.GENERAL, false))
        // مواعيد البطولات: تُبحث مهما صُنّفت (FAST لا يُعفى منها).
        assertTrue(WebGrounding.shouldSearch(TaskKind.GENERAL, "مواعيد مباريات أبطال أوروبا"))
        assertTrue(WebGrounding.shouldSearch(TaskKind.FAST, "مواعيد مباريات أبطال أوروبا"))
    }

    @Test fun liveInfoIsGroundedInMediaModeAndStableKnowledgeIsNot() {
        val prefs = FakePrefs()
        // وضع الميديا كان يرفض التأريض للمعلومة الحيّة فتُجاب من الذاكرة.
        assertTrue(
            CentralBrain.shouldSearch(prefs, TaskKind.GENERAL, ChatMode.MEDIA, "مواعيد مباريات أبطال أوروبا", central = false)
        )
        assertTrue(
            CentralBrain.shouldSearch(prefs, TaskKind.FAST, ChatMode.GENERAL, "هل عادل امام عايش ولا ميت", central = false)
        )
        // المعرفة المستقرة تبقى بلا بحث (لا تتغير): سلامة مسار «جواب فوري بلا شبكة».
        assertFalse(
            CentralBrain.shouldSearch(prefs, TaskKind.GENERAL, ChatMode.GENERAL, "ما هي عاصمة فرنسا", central = false)
        )
    }

    @Test fun groupsOpenWebAndMediaForLiveInfo() {
        val prefs = FakePrefs().apply { edit().putBoolean("agent_tools", true).apply() }
        live.forEach {
            val g = AiTools.groupsFor(it, prefs)
            assertTrue("WEB: $it", ToolGroup.WEB in g)
            assertTrue("MEDIA: $it", ToolGroup.MEDIA in g)
        }
    }

    @Test fun webBridgeAdvertisesSearchAndFetch() {
        listOf("web_search", "web_fetch", "web_images", "media_present").forEach {
            assertTrue("$it غير معلن لمزودات الويب", it in WebToolBridge.COMMON_TOOLS)
        }
    }

    @Test fun newsTopicsGetMultiSourceFeeds() {
        val sports = WebNews.topicFeeds(WebNews.Topic.SPORTS, false).map { it.first }
        assertTrue("ESPN" in sports && "BBC Sport" in sports && "Sky Sports" in sports)
        val arts = WebNews.topicFeeds(WebNews.Topic.ARTS, true).map { it.first }
        assertTrue("Variety" in arts && "The Guardian Culture" in arts)
        val world = WebNews.topicFeeds(WebNews.Topic.WORLD, true).map { it.first }
        assertTrue("DW Arabic" in world && "France 24" in world && "Sky News Arabia" in world)
        assertEquals(WebNews.Topic.ARTS, WebNews.topicOf("آخر أخبار السينما"))
        assertEquals(WebNews.Topic.SPORTS, WebNews.topicOf("نتيجة المباراة"))
    }

    @Test fun specificQueryFallsBackToTopicFeeds() {
        val specific = WebNews.feedsFor("نتيجة مباراة الهلال", WebNews.Topic.SPORTS)
        assertTrue(specific.all { it.first.startsWith("Google News") })
        val fallback = WebNews.feedsFor("نتيجة مباراة الهلال", WebNews.Topic.SPORTS, ignoreSpecific = true)
        assertTrue(fallback.size > specific.size)
    }

    @Test fun toolFormatKeepsNewsImageAsMarkdownLine() {
        val src = WebSource(
            "عنوان الخبر", "https://example.com/a",
            "قبل ساعة · BBC — " + "ملخص ".repeat(60) + " 🖼 https://img.example.com/p.jpg",
            origin = "news"
        )
        val out = WebNews.formatForTool(listOf(src))
        assertTrue(out.contains("![عنوان الخبر](https://img.example.com/p.jpg)"))
        assertFalse(out.contains("🖼"))
    }
}
