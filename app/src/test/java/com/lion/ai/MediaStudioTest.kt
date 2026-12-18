package com.lion.ai

import com.lion.ai.agent.ToolAgent
import com.lion.ai.media.MediaKit
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.MediaStudio
import com.lion.ai.web.WebToolBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-MEDIA-STUDIO: بُناة أوامر استوديو الوسائط (فيديو/صوت) وأدواته المسجّلة.
 * الاختبارات نقية بلا أندرويد ولا ffmpeg — تتحقق من شكل الأمر وثبات الأدوات في السجل.
 */
class MediaStudioTest {

    @Test
    fun atempoStaysWithinSingleStageRange() {
        assertEquals("atempo=2.0,atempo=1.500", MediaStudio.atempo(3.0))
        assertEquals("atempo=0.5,atempo=0.600", MediaStudio.atempo(0.3))
        assertEquals("atempo=1.250", MediaStudio.atempo(1.25))
    }

    @Test
    fun concatListLineQuotesSingleQuotes() {
        assertEquals("file '/w/a'\\''b.mp4'", MediaStudio.concatListLine("/w/a'b.mp4"))
    }

    @Test
    fun frameCommandTakesOneFrameAtTimestamp() {
        val cmd = MediaStudio.frameCommand("/w/clip.mp4", 1500, "/w/out.jpg")
        assertEquals(
            "ffmpeg -y -hide_banner -loglevel error -ss 1.500 -i '/w/clip.mp4' -frames:v 1 -q:v 2 '/w/out.jpg'",
            cmd
        )
    }

    @Test
    fun videoCommandCombinesCropRotateSpeedAndAudio() {
        val cmd = MediaStudio.videoCommand(
            MediaStudio.VideoSpec(
                input = "/w/in.mp4", output = "/w/out.mp4", format = "mp4",
                crop = "640:360:10:10", rotate = 90, speed = 2.0
            )
        )
        assertTrue(cmd.contains("-filter_complex '[0:v]crop=640:360:10:10,transpose=1,setpts=PTS/2.0000[vout]"))
        assertTrue(cmd.contains("[0:a]atempo=2.000[aout]'"))
        assertTrue(cmd.contains("-map '[vout]' -map '[aout]'"))
        assertTrue(cmd.contains("-c:v libx264 -preset veryfast -c:a aac"))
        assertTrue(cmd.endsWith("'/w/out.mp4'"))
    }

    @Test
    fun videoCommandAddsWatermarkOverlay() {
        val cmd = MediaStudio.videoCommand(
            MediaStudio.VideoSpec(
                input = "/w/in.mp4", output = "/w/out.mp4",
                watermark = "/w/wm.png", watermarkPos = "bottom-right", mute = true
            )
        )
        assertTrue(cmd.contains("-i '/w/wm.png'"))
        assertTrue(cmd.contains("[2:v]scale=iw*0.22:-1:flags=lanczos[wm]"))
        assertTrue(cmd.contains("[v0][wm]overlay=W-w-24:H-h-24[vout]"))
        assertTrue(cmd.contains("-map '[vout]' -an"))
    }

    @Test
    fun videoCommandReplacesAudioOrMixesIt() {
        val replaced = MediaStudio.videoCommand(
            MediaStudio.VideoSpec(
                input = "/w/in.mp4", output = "/w/out.mp4", audio = "/w/song.mp3", audioVolume = 0.6
            )
        )
        assertTrue(replaced.contains("[1:a]volume=0.6000[aout]"))
        assertTrue(replaced.contains("-map '0:v' -map '[aout]'"))

        val mixed = MediaStudio.videoCommand(
            MediaStudio.VideoSpec(
                input = "/w/in.mp4", output = "/w/out.mp4", audio = "/w/song.mp3", mixOriginal = true
            )
        )
        assertTrue(mixed.contains("[0:a][1:a]amix=inputs=2:duration=first:dropout_transition=0[aout]"))
        assertTrue(mixed.contains("-map '0:v' -map '[aout]'"))
    }

    @Test
    fun videoCommandBuildsGifWithFpsAndScale() {
        val cmd = MediaStudio.videoCommand(
            MediaStudio.VideoSpec(input = "/w/in.mp4", output = "/w/out.gif", format = "gif")
        )
        assertTrue(cmd.contains("[0:v]fps=12,scale=640:-1:flags=lanczos[vout]"))
        assertTrue(cmd.endsWith("-an -loop 0 '/w/out.gif'"))
    }

    @Test
    fun audioCommandAppliesVolumeTempoAndNormalize() {
        val cmd = MediaStudio.audioCommand(
            MediaStudio.AudioSpec(
                inputs = listOf("/w/a.mp3"), output = "/w/out.mp3", format = "mp3",
                startMs = 1000, endMs = 5000, volume = 2.0, speed = 2.0, normalize = true
            )
        )
        assertTrue(cmd.contains("-ss 1.000 -i '/w/a.mp3' -t 4.000"))
        assertTrue(cmd.contains("-af 'volume=2.0000,atempo=2.000,loudnorm=I=-16:TP=-1.5:LRA=11'"))
        assertTrue(cmd.contains("-vn -c:a libmp3lame -b:a 192k"))
        assertTrue(cmd.endsWith("'/w/out.mp3'"))
    }

    @Test
    fun multiAudioCommandConcatenatesOrMixes() {
        val seq = MediaStudio.multiAudioCommand(listOf("/w/a.mp3", "/w/b.mp3"), "/w/out.mp3", "mp3", mix = false, bitrate = "")
        assertTrue(seq.contains("[a0][a1]concat=n=2:v=0:a=1[out]"))
        assertTrue(seq.contains("-map '[out]'"))

        val mix = MediaStudio.multiAudioCommand(listOf("/w/a.mp3", "/w/b.mp3"), "/w/out.mp3", "mp3", mix = true, bitrate = "")
        assertTrue(mix.contains("[a0][a1]amix=inputs=2:duration=longest:dropout_transition=0[out]"))
    }

    @Test
    fun audioCodecArgsFollowsFormatRules() {
        assertEquals(
            listOf("-vn", "-c:a", "libmp3lame", "-b:a", "192k"),
            MediaStudio.audioCodecArgs("mp3", "")
        )
        assertEquals(listOf("-vn", "-c:a", "flac"), MediaStudio.audioCodecArgs("flac", "320k"))
    }

    @Test
    fun studioToolsAreRegisteredAlwaysVisibleAndWritable() {
        listOf("video_edit", "audio_edit").forEach { name ->
            val def = AiTools.byName[name]
            assertNotNull("أداة استوديو غير مسجلة: $name", def)
            assertTrue("$name يجب أن تكون write=true", def!!.write)
            assertTrue("$name يجب أن تبقى في TOPK_ALWAYS", name in AiTools.TOPK_ALWAYS)
            assertTrue("$name يجب أن تصل المزود المقيّد", name in ToolAgent.LEAN_TOOLS)
            assertTrue("$name يجب أن تصل مزودات الويب", name in WebToolBridge.COMMON_TOOLS)
        }
        assertEquals("video_edit", MediaKit.op("edit_video")?.tools?.firstOrNull())
        assertEquals("audio_edit", MediaKit.op("edit_audio")?.tools?.firstOrNull())
        assertTrue("image_edit يجب أن تبقى في TOPK_ALWAYS", "image_edit" in AiTools.TOPK_ALWAYS)
    }
}
