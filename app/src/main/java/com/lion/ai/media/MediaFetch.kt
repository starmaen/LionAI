package com.lion.ai.media

import android.content.Context
import com.lion.ai.data.MediaDownloader
import java.io.File

/** يجلب صوتاً من رابط أو باسم أغنية إلى media/ دون رفع يدوي ودون ffmpeg. حاجب: من خيط خلفي. */
object MediaFetch {
    data class Fetched(val file: File, val title: String)

    fun audio(context: Context, url: String?, query: String?): Fetched {
        if (url != null) {
            val ext = MediaPaths.extensionOf(url)
            if (ext in MediaPaths.AUDIO_EXT || ext in setOf("mp4", "webm", "m4v", "mov")) {
                MediaDownloader.toWorkspace(context, url)?.let { return Fetched(it, it.name) }
            }
            return Fetched(ytDlp(context, url) ?: fail(), url)
        }
        val name = requireNotNull(query) { "اكتب اسم الأغنية أو الصق الرابط." }
        val hit = MediaBrowser.search(name, 5).firstOrNull()
        if (hit != null) ytDlp(context, hit.url)?.let { return Fetched(it, "${hit.title} (يوتيوب)") }
        SoundCloudSearch.search(name).firstOrNull()?.let { pick ->
            ytDlp(context, pick.url)?.let { return Fetched(it, "$name (ساوند كلاود)") }
        }
        fail()
    }

    private fun fail(): Nothing = error(
        "تعذّر جلب الصوت. " + MediaRunner.lastYtDlpOutput.takeLast(200).ifBlank { "جرّب رابطاً مباشراً أو اسماً أدق." }
    )

    private fun ytDlp(context: Context, url: String): File? {
        if (!MediaRunner.ensure(context, MediaRunner.YTDLP, 900)) error("تعذّر تثبيت yt-dlp — تحقق من الشبكة.")
        val dir = MediaRunner.outputDir(context)
        val prefix = "fetch-${System.currentTimeMillis()}"
        val youtube = url.contains("youtu")
        val extras = if (youtube) listOf(YouTubeStreams.ANDROID_VR, "") else listOf("")
        fun attempt(): File? {
            for (extra in extras) {
                val command = "yt-dlp --no-warnings --no-playlist --no-progress --max-filesize 80M " +
                    "-f 'ba[ext=m4a]/ba/b[height<=480]/b' " + extra +
                    "-o " + MediaOps.quote(File(dir, "$prefix.%(ext)s").absolutePath) + " " + MediaOps.quote(url)
                val result = MediaRunner.run(context, command, MediaRunner.YTDLP, 420)
                val file = dir.listFiles().orEmpty().firstOrNull {
                    it.name.startsWith("$prefix.") && it.length() > 0 && it.extension !in setOf("part", "ytdl")
                }
                if (result.ok && file != null) return file
                MediaRunner.noteYtDlp(result.output)
            }
            return null
        }
        return attempt() ?: if (MediaRunner.upgradeYtDlp(context, 300)) attempt() else null
    }
}
