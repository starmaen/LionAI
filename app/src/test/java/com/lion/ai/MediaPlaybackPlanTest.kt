package com.lion.ai

import com.lion.ai.media.MediaDownloadPolicy
import com.lion.ai.media.MediaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * LION-MEDIA-PLAYBACK: قرار «كيف نشغّل الرابط؟» قبل الرسم.
 *
 * سبب هذه الاختبارات: العطل الذي رآه المستخدم («صورة فقط، بلا صوت ولا حركة، ويتوقف عند المحادثة»)
 * لم يكن في الواجهة بل في غياب قرار صريح: كل رابط كان يمرّ إلى WebView/صورة. هنا نثبّت القرار:
 *  - يوتيوب → تضمين (ولا نَعِد بتشغيل خلفي كاذب).
 *  - mp4/mp3/HLS → ExoPlayer (صوت + صورة + تحكم + خلفية).
 *  - صورة → عرض فقط.
 *  - صفحة/مجهول → متصفح.
 */
class MediaEnginePlanTest {

    @Test
    fun youtubeUsesEmbedNotExoPlayer() {
        val plan = MediaEngine.plan("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42")
        assertEquals(MediaEngine.Kind.EMBED, plan.engine)
        assertEquals("dQw4w9WgXcQ", plan.youtubeId)
        assertEquals(42, plan.startSec)
        assertFalse("لا ندّعي تشغيلاً خلفياً ليوتيوب داخل WebView", plan.background)
    }

    @Test
    fun youtubePlaylistIsEmbedded() {
        val plan = MediaEngine.plan("https://www.youtube.com/playlist?list=PL1234567890")
        assertEquals(MediaEngine.Kind.EMBED, plan.engine)
        assertEquals("PL1234567890", plan.playlistId)
    }

    @Test
    fun directVideoUsesExoPlayerWithBackground() {
        val plan = MediaEngine.plan("https://cdn.example.com/movie.mp4", startSec = 90)
        assertEquals(MediaEngine.Kind.EXO, plan.engine)
        assertEquals(90, plan.startSec)
        assertTrue("الفيديو المباشر يستمر بالخلفية", plan.background)
    }

    @Test
    fun audioAlwaysPlaysInBackground() {
        assertEquals(true, MediaEngine.plan("https://cdn.example.com/song.mp3").background)
        assertEquals(MediaEngine.Kind.EXO, MediaEngine.plan("song.m4a").engine)
    }

    @Test
    fun hlsManifestIsExoPlayer() {
        assertEquals(MediaEngine.Kind.EXO, MediaEngine.plan("https://live.example.com/stream.m3u8").engine)
    }

    @Test
    fun imageIsDisplayOnly() {
        assertEquals(MediaEngine.Kind.IMAGE, MediaEngine.plan("https://x.test/photo.webp").engine)
    }

    @Test
    fun unknownPageFallsBackToBrowser() {
        assertEquals(MediaEngine.Kind.BROWSER, MediaEngine.plan("https://example.com/article").engine)
        assertEquals(MediaEngine.Kind.BROWSER, MediaEngine.plan("").engine)
    }

    @Test
    fun mimeAndSafeNames() {
        assertEquals("video/mp4", MediaEngine.mimeOf("a/b.mp4"))
        assertEquals("audio/mpeg", MediaEngine.mimeOf("song.mp3"))
        val name = MediaEngine.safeFileName("https://x.test/v/My Movie (2024).mp4?token=abc")
        assertFalse("لا محارف ممنوعة أو مسافات", name.contains(" ") || name.contains("/"))
        assertTrue("يحتفظ بالامتداد", name.endsWith(".mp4"))
    }

    @Test
    fun downloadPolicyDistinguishesLocalAndRemote() {
        assertEquals(MediaDownloadPolicy.Decision.PLAY_NOW, MediaDownloadPolicy.decide("/sdcard/a.mp4", true))
        // رابط فارغ: لا شيء لتشغيله. رابط صفحة عادية: متصفح مباشرة بلا تنزيل.
        assertEquals(MediaDownloadPolicy.Decision.REFUSE, MediaDownloadPolicy.decide("", false))
        assertEquals(MediaDownloadPolicy.Decision.PLAY_NOW, MediaDownloadPolicy.decide("https://x.test/page", false))
        assertEquals(
            MediaDownloadPolicy.Decision.DOWNLOAD_THEN_PLAY,
            MediaDownloadPolicy.decide("https://www.youtube.com/watch?v=dQw4w9WgXcQ", false)
        )
    }

    @Test
    fun cacheFileIsStableAndReusable() {
        val dir = File(System.getProperty("java.io.tmpdir"), "lion-media-test")
        val a = MediaDownloadPolicy.cacheFile(dir, "https://x.test/a.mp4?q=1")
        val b = MediaDownloadPolicy.cacheFile(dir, "https://x.test/a.mp4?q=2")
        assertEquals("نفس الملف لنفس المسار (يمنع تكرار التنزيل)", a, b)
        assertFalse(MediaDownloadPolicy.reusable(a, 100))
        assertFalse(MediaDownloadPolicy.showProgress(0))
        assertTrue(MediaDownloadPolicy.showProgress(1024))
    }
}
