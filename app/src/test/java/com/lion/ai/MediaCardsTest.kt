package com.lion.ai

import com.lion.ai.media.MediaAutoBlock
import com.lion.ai.media.MediaAutoBlock.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCardsTest {
    private val yt = listOf(Pick("فيلم A", "https://www.youtube.com/watch?v=aaaaaaaaaaa", true),
        Pick("فيلم B", "https://www.youtube.com/watch?v=bbbbbbbbbbb", true))
    private val sites = listOf(Pick("موقع 1", "https://s1.example/x", false),
        Pick("موقع 2", "https://s2.example/y", false), Pick("موقع 3", "https://s3.example/z", false))

    @Test fun youtubeIsAlwaysFirstThenTwoSites() {
        val p = MediaAutoBlock.pickCards(yt, sites)
        assertEquals(3, p.size)
        assertTrue(p[0].fromYouTube)
        assertEquals(listOf(false, false), p.drop(1).map { it.fromYouTube })
    }

    @Test fun fillsFromYoutubeWhenNoSites() {
        val p = MediaAutoBlock.pickCards(yt, emptyList())
        assertEquals(2, p.size)
        assertTrue(p.all { it.fromYouTube })
    }

    @Test fun fillsFromSitesWhenNoYoutube() {
        assertEquals(3, MediaAutoBlock.pickCards(emptyList(), sites).size)
    }

    @Test fun ensureCardsAddsMarkersWhenProviderWroteNone() {
        val out = MediaAutoBlock.ensureCards("لا أستطيع التشغيل", MediaAutoBlock.pickCards(yt, sites))
        assertEquals(3, Regex("\\[\\[MEDIA:").findAll(out).count())
    }

    @Test fun ensureCardsKeepsProviderMarkersAndErrors() {
        val own = "هذا [[MEDIA:https://x.example/a]]"
        assertEquals(own, MediaAutoBlock.ensureCards(own, yt))
        assertFalse(MediaAutoBlock.ensureCards("⚠️ خطأ", yt).contains("[[MEDIA:"))
    }

    // LION-MEDIA-DIRECT: رد محلي جاهز لطلب تشغيل — بلا مزوّد، وبعلامات [[MEDIA:]] تُشغّل مباشرة.
    @Test fun directReplyCarriesPlayableMarkersForEveryPick() {
        val picks = MediaAutoBlock.pickCards(yt, sites)
        val out = MediaAutoBlock.directReply("شغّل لي أغنية", picks)
        assertTrue(out.contains("[[MEDIA:https://www.youtube.com/watch?v=aaaaaaaaaaa]]"))
        assertTrue(out.contains("[[MEDIA:https://s1.example/x]]"))
        assertEquals(3, Regex("\\[\\[MEDIA:").findAll(out).count())
        // بلا نتائج: نص فارغ حتى يسلك المسار العادي (المزوّد).
        assertEquals("", MediaAutoBlock.directReply("شغّل لي أغنية", emptyList()))
    }

    @Test fun broadcastPhrasingsTriggerMedia() {
        assertTrue(MediaAutoBlock.shouldBuild("انقل لي مباراة ريال مدريد"))
        assertTrue(MediaAutoBlock.shouldBuild("ابث لي مباراة الهلال والنصر"))
        assertTrue(MediaAutoBlock.shouldBuild("نقل مباشر مباراة برشلونة"))
    }
}
