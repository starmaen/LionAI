package com.lion.ai

import com.lion.ai.core.MediaLinkify
import com.lion.ai.ui.Seg
import com.lion.ai.ui.parseSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * شكوى المستخدم: «الصور تُقدَّم كروابط للتنزيل لا صوراً حقيقية». المزودون يكتبون الرابط بصيغ كثيرة؛
 * هذه الاختبارات تثبّت أن كل صيغة شائعة تصير بطاقة عرض فعلية.
 */
class MediaLinkifyTest {
    private fun images(text: String) = parseSegments(text).filterIsInstance<Seg.Image>().map { it.url }
    private fun videos(text: String) = parseSegments(text).filterIsInstance<Seg.Video>().map { it.url }

    @Test fun markdownLinkToImageBecomesImageCard() {
        assertEquals(listOf("https://example.com/a/photo.jpg"), images("هذه صورة الخبر: [صورة الخبر](https://example.com/a/photo.jpg)"))
    }

    @Test fun bareImageUrlInsideSentenceBecomesImageCard() {
        val segs = parseSegments("شاهد الصورة https://example.com/pic.png ثم تابع القراءة")
        assertEquals(listOf("https://example.com/pic.png"), segs.filterIsInstance<Seg.Image>().map { it.url })
        assertTrue(segs.filterIsInstance<Seg.Text>().any { it.text.contains("تابع القراءة") })
    }

    @Test fun bulletedImageUrlsLeaveNoStrayText() {
        val segs = parseSegments("- https://example.com/1.jpg\n- https://example.com/2.webp")
        assertEquals(2, segs.filterIsInstance<Seg.Image>().size)
        assertTrue(segs.none { it is Seg.Text })
    }

    @Test fun extensionlessCdnImageIsRecognizedByHostOrFormat() {
        assertEquals(1, images("https://i.guim.co.uk/img/media/abc/master/1000.jpg?width=620&s=x").size)
        assertEquals(1, images("https://i.guim.co.uk/img/media/abc/master/1000?width=620&s=x").size)
        assertEquals(1, images("[x](https://cdn.example.com/p/12345?format=jpg)").size)
    }

    @Test fun trailingPunctuationIsNotPartOfUrl() {
        assertEquals(listOf("https://example.com/p.jpg"), images("الصورة هنا https://example.com/p.jpg."))
    }

    @Test fun imgTagBecomesImage() {
        assertEquals(listOf("https://example.com/t.png"), images("""<img src="https://example.com/t.png" alt="x">"""))
    }

    @Test fun videoLinkInsideTextBecomesVideoCard() {
        assertEquals(listOf("https://example.com/clip.mp4"), videos("المقطع: https://example.com/clip.mp4 كاملاً"))
    }

    @Test fun markdownImageWithParenthesesInUrlStillImage() {
        assertEquals(listOf("https://example.com/a_(b).jpg"), images("![x](https://example.com/a_(b).jpg)"))
    }

    @Test fun ordinaryLinksAndCodeAreUntouched() {
        val text = "اقرأ [المقال](https://example.com/article) وانظر:\n```\ncurl https://example.com/x.png\n```"
        assertEquals(text, MediaLinkify.apply(text))
        assertTrue(images(text).isEmpty())
    }

    @Test fun readyMadeMarkersAreNotRewritten() {
        listOf("[[VIDEO:https://a.com/x.webm]]", "[[MEDIA:https://a.com/s.mp4]]", "[[AUDIO:https://a.com/s.mp3]]").forEach {
            assertEquals(it, MediaLinkify.apply(it))
        }
    }

    @Test fun applyIsIdempotent() {
        val once = MediaLinkify.apply("[a](https://example.com/p.jpg) و https://example.com/q.png")
        assertEquals(once, MediaLinkify.apply(once))
        assertTrue(once.contains("![a](https://example.com/p.jpg)"))
    }
}
