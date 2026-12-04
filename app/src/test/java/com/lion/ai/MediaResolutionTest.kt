package com.lion.ai

import com.lion.ai.core.MediaGuide
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPaths
import com.lion.ai.ui.parseSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-MEDIA-FIX-2: العطل الثاني الذي رآه المستخدم — «طلبت أغنية فقدمها الخادم كواجهة
 * بلا صوت ولا تفاعل»، و«المقاطع لا تعمل داخل التطبيق ولا في الشاشة المستقلة».
 *
 * الجذور التي تثبّت هذه الاختبارات:
 *  - المسارات النسبية لمساحة العمل (media/song.mp3) لم تُحلّ قبل التشغيل — فشل صمت.
 *  - الروابط الصوتية المجردة (mp3/m4a…) لم تُحوَّل إلى علامة عرض — تبقى نصاً.
 *  - [[MEDIA:الرابط]] لا يصل للمشغّل الصحيح.
 */
class MediaResolutionTest {

    // ---- MediaPaths: قرار «هل هذا مسار نسبي؟» (نقي بلا أندرويد) ----

    @Test
    fun relativeWorkspacePathsAreDetected() {
        assertTrue(MediaPaths.isRelativePath("media/song.mp3"))
        assertTrue(MediaPaths.isRelativePath("uploads/clip.mp4"))
        assertTrue(MediaPaths.isRelativePath("gen-1.png"))
    }

    @Test
    fun absoluteSchemesAreNotRelative() {
        assertFalse(MediaPaths.isRelativePath("https://example.com/s.mp3"))
        assertFalse(MediaPaths.isRelativePath("http://example.com/v.mp4"))
        assertFalse(MediaPaths.isRelativePath("file:///data/user/0/x/files/workspace/media/s.mp3"))
        assertFalse(MediaPaths.isRelativePath("content://media/external/audio/1"))
        assertFalse(MediaPaths.isRelativePath("data:image/png;base64,AAAA"))
        assertFalse(MediaPaths.isRelativePath(""))
    }

    @Test
    fun audioAndVideoExtensionsAreClassified() {
        assertTrue(MediaPaths.isAudioPath("media/song.mp3"))
        assertTrue(MediaPaths.isAudioPath("a.m4a"))
        assertTrue(MediaPaths.isAudioPath("b.opus?x=1"))
        assertTrue(MediaPaths.isVideoPath("c.mp4"))
        assertTrue(MediaPaths.isVideoPath("d.m3u8"))
        assertFalse(MediaPaths.isAudioPath("e.pdf"))
    }

    // ---- الروابط الصوتية المجردة تتحول إلى علامة تلفزيون قابلة للتشغيل ----

    @Test
    fun bareAudioUrlBecomesTvMarker() {
        val out = MediaGuide.normalizeBareMedia("أغنية جميلة:\nhttps://cdn.test/a/song.mp3\nانتهى")
        assertTrue("الرابط الصوتي المجرد يجب أن يصبح [[MEDIA:…]]", out.contains("[[MEDIA:https://cdn.test/a/song.mp3]]"))
        val segs = parseSegments(out)
        assertTrue("علامة الوسائط تُرسم بطاقة تلفزيون (مشغّل حقيقي)", segs.any { it is com.lion.ai.ui.Seg.Tv })
    }

    @Test
    fun bareAudioUrlWithQueryIsHandled() {
        val out = MediaGuide.normalizeBareMedia("https://cdn.test/a/track.m4a?token=x")
        assertTrue(out.contains("[[MEDIA:https://cdn.test/a/track.m4a?token=x]]"))
    }

    @Test
    fun bareImageAndVideoUrlsStillBecomeMarkdown() {
        val out = MediaGuide.normalizeBareMedia("https://cdn.test/a/p.png\nhttps://cdn.test/a/v.webm")
        assertTrue(out.contains("![](https://cdn.test/a/p.png)"))
        assertTrue(out.contains("![](https://cdn.test/a/v.webm)"))
    }

    @Test
    fun inlineUrlsInsideSentenceAreUntouched() {
        val text = "حمّل الملف https://cdn.test/a/song.mp3 من الرابط"
        assertEquals(text, MediaGuide.normalizeBareMedia(text))
    }

    // ---- علامة MEDIA تُصنَّف وتُخطَّط صحيحاً: صوت → Exo بخلفية، يوتيوب → تضمين ----

    @Test
    fun audioMarkerPlansExoWithBackground() {
        val plan = com.lion.ai.media.MediaEngine.plan("https://cdn.test/a/song.mp3")
        assertEquals(com.lion.ai.media.MediaEngine.Kind.EXO, plan.engine)
        assertTrue(plan.background)
    }

    @Test
    fun relativeAudioPathClassifiesAsAudioRef() {
        val ref = MediaLinks.classify("media/song.mp3")
        assertTrue(ref != null && ref.kind == MediaLinks.Kind.AUDIO)
    }

    @Test
    fun workspaceAudioFileRequestOpensAudioMode() {
        val request = com.lion.ai.ui.MediaScreenRoutes.request("media/song.mp3", "أغنية")
        assertTrue(request != null && request.mode == com.lion.ai.ui.MediaScreenMode.AUDIO)
    }

    @Test
    fun fileUriAudioClassifiesAsAudio() {
        val ref = MediaLinks.classify("file:///data/user/0/com.lion.ai/files/workspace/media/song.mp3")
        assertTrue(ref != null && ref.kind == MediaLinks.Kind.AUDIO)
    }
}
