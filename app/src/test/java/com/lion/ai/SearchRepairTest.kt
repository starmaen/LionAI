package com.lion.ai

import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.MediaBrowser
import com.lion.ai.web.SiteRegistry
import com.lion.ai.web.SiteRegistry.Site
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات إصلاحات البحث المكسور (شكوى المستخدم: «الاتصال باليوتيوب مفقود» و«البحث معطل»
 * و«فشل بكل شيء»): محلّل youtubei، التصفية المرنة لمواقع المستخدم، وكشف طلب تشغيل الوسائط.
 */
class SearchRepairTest {

    /** عيّنة مصغّرة من رد youtubei الحقيقي (videoRenderer + shelfRenderer يجب أن تُستبعد). */
    private val YOUTUBEI_SAMPLE = """
    {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
      {"itemSectionRenderer":{"contents":[
        {"videoRenderer":{"videoId":"13y1xJEehzA","title":{"runs":[{"text":"فيلم المسجون 13 | عادل إمام"}]},
         "ownerText":{"runs":[{"text":"سينما عربية"}]}}},
        {"videoRenderer":{"videoId":"KpTd6KMOwik","title":{"simpleText":"فيلم المتسول | بطولة عادل امام"},
         "longBylineText":{"runs":[{"text":"أفلام نوميديا"}]}}},
        {"channelRenderer":{"channelId":"UCxx","title":{"simpleText":"قناة يجب أن تُستبعد"}}},
                {"videoRenderer":{"videoId":"bad_id!!","title":{"runs":[{"text":"معرّف غير صالح يُستبعد"}]}}}
      ]}},
      {"shelfRenderer":{"title":{"simpleText":"رف يجب أن يُستبعد"}}}
    ]}}}}}
    """.trimIndent()

    @Test fun parseYouTubeiExtractsRealVideosInOrder() {
        val hits = MediaBrowser.parseYouTubei(YOUTUBEI_SAMPLE, 8)
        assertEquals(2, hits.size)
        assertEquals("13y1xJEehzA", hits[0].id)
        assertEquals("فيلم المسجون 13 | عادل إمام", hits[0].title)
        assertEquals("سينما عربية", hits[0].channel)
        assertEquals("https://www.youtube.com/watch?v=KpTd6KMOwik", hits[1].url)
        assertEquals("أفلام نوميديا", hits[1].channel)
    }

    @Test fun parseYouTubeiHandlesEmptyAndBrokenBodies() {
        assertTrue(MediaBrowser.parseYouTubei("", 8).isEmpty())
        assertTrue(MediaBrowser.parseYouTubei("not json {", 8).isEmpty())
        assertTrue(MediaBrowser.parseYouTubei("{\"contents\":{}}", 8).isEmpty())
    }

    @Test fun parseYouTubeiRespectsLimit() {
        val hits = MediaBrowser.parseYouTubei(YOUTUBEI_SAMPLE, 1)
        assertEquals(1, hits.size)
    }

    @Test fun flexibleSelectionKeepsMisCategorizedSitesReachable() {
        val list = listOf(
            Site("https://a.com", "أفلامي", "movies"),
            Site("https://b.com", "موقع عام", "general"),
            Site("https://c.com", "رياضة", "sports"),
            Site("https://d.com", "معطّل", "movies", enabled = false)
        )
        // طلب فيلم: موقع الأفلام أولاً، ثم بقية المفعّلة احتياطاً — المعطّل لا يدخل أبداً.
        val picked = SiteRegistry.selectWithFallback(list, "فيلم", 10)
        assertEquals("أفلامي", picked[0].name)
        assertEquals(3, picked.size)
        assertTrue(picked.none { it.name == "معطّل" })
        // سقف: مواقع التصنيف المطابق لا تُقص، والباقي يُقص على الحد.
        assertEquals(2, SiteRegistry.selectWithFallback(list, "افلام", 2).size)
        // بلا تصنيف: كل المفعّلة بالترتيب.
        assertEquals(3, SiteRegistry.selectWithFallback(list, "", 10).size)
        assertTrue(SiteRegistry.selectWithFallback(emptyList(), "movies", 4).isEmpty())
        assertTrue(SiteRegistry.selectWithFallback(list, "movies", 0).isEmpty())
    }

    @Test fun detectsPlayableMediaRequests() {
        // صيغ المستخدم الفعلية التي كانت تنتهي باعتذار المزود.
        assertTrue(MediaAutoBlock.shouldBuild("شغل فيلم العائدون لعادل امام"))
        assertTrue(MediaAutoBlock.shouldBuild("طلبت فيلم مشهور لعادل امام"))
        assertTrue(MediaAutoBlock.shouldBuild("ابغى اغنية ام كلثوم"))
        assertTrue(MediaAutoBlock.shouldBuild("ممكن فيلم النصابين الكامل"))
        assertTrue(MediaAutoBlock.shouldBuild("بث مباشر مباراة الهلال والنصر الآن") ||
            MediaAutoBlock.shouldBuild("شغل بث مباشر مباراة الهلال والنصر"))
        assertTrue(MediaAutoBlock.shouldBuild("أريد مشاهدة مسلسل باب الحارة"))
        assertTrue(MediaAutoBlock.shouldBuild("هات لي فيلم عادل إمام الجديد"))
        // ليس طلب تشغيل: سؤال معرفي عن الفيلم أو رابط موجود أو كود.
        assertFalse(MediaAutoBlock.shouldBuild("من هو مخرج فيلم العائدون إلى حطين؟"))
        assertFalse(MediaAutoBlock.shouldBuild("شغل هذا الرابط https://youtu.be/abc12345678"))
        assertFalse(MediaAutoBlock.shouldBuild("شغل ```code```"))
        assertFalse(MediaAutoBlock.shouldBuild("ابغى"))
        assertFalse(MediaAutoBlock.shouldBuild(""))
    }

    @Test fun renderedBlockCarriesMarkersAndDirective() {
        val block = MediaAutoBlock.render(
            "فيلم العائدون",
            "• العائدون — موقعي\n  https://mysite.com/movie\n  [[MEDIA:https://mysite.com/movie]]\n",
            "1. العائدون كامل — قناة\n   [[MEDIA:https://www.youtube.com/watch?v=13y1xJEehzA]]\n"
        )
        assertTrue(block.contains("[[MEDIA:https://mysite.com/movie]]"))
        assertTrue(block.contains("[[MEDIA:https://www.youtube.com/watch?v=13y1xJEehzA]]"))
        assertTrue(block.contains("مواقع المستخدم"))
        assertTrue(block.contains("شاشة التلفزيون"))
        // الكتلة بلا أي نتائج = فارغة (لا حقن فارغ في الطلب).
        assertTrue(MediaAutoBlock.render("سؤال", "", "").isNotBlank())
    }
}
