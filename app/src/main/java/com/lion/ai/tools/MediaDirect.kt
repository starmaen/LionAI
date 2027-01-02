package com.lion.ai.tools

import com.lion.ai.data.FileDelivery
import com.lion.ai.media.AudioSource
import com.lion.ai.media.MediaAct
import com.lion.ai.media.MediaFetch
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.NativeMedia
import org.json.JSONObject
import java.io.File

/** عمليات الميديا المدمجة: نفسها للتطبيق (أمر مباشر) وللمزود (أداة). */
object MediaDirect {
    private fun input(ctx: ToolContext, ref: String): File {
        val resolved = MediaPaths.resolve(ctx.context, ref)
        require(resolved.startsWith("file://")) { "الملف غير موجود على الجهاز: $ref" }
        return File(resolved.removePrefix("file://"))
    }

    private fun output(ctx: ToolContext, prefix: String, ext: String): File {
        val dir = File(FileTools.root(ctx.context).toString(), "media").apply { mkdirs() }
        return File(dir, "$prefix-${System.currentTimeMillis()}.$ext")
    }

    fun extractAudio(ctx: ToolContext, video: String): String {
        val out = output(ctx, "audio", "m4a")
        NativeMedia.extractAudio(ctx.context, input(ctx, video), out)
        val rel = FileTools.relative(ctx.context, out)
        return "✅ استُخرج الصوت (m4a)\n[[AUDIO:$rel]]\n" + FileDelivery.marker(rel)
    }

    /** صوت من رابط أو اسم، مع ذكر ما اختير كي يتأكد المستخدم منه. */
    fun fetchAudio(ctx: ToolContext, url: String?, query: String?): Pair<String, String> {
        val got = MediaFetch.audio(ctx.context, url, query)
        return FileTools.relative(ctx.context, got.file) to got.title
    }

    fun deliverAudio(ctx: ToolContext, rel: String, title: String): String =
        "✅ الصوت: $title\n[[AUDIO:$rel]]\n" + FileDelivery.marker(rel)

    fun video(ctx: ToolContext, image: String, audio: String, seconds: Int): String {
        val out = output(ctx, "video", "mp4")
        val sound = if (audio.isBlank()) null else input(ctx, audio)
        val length = NativeMedia.stillVideo(ctx.context, input(ctx, image), sound, seconds, out)
        val rel = FileTools.relative(ctx.context, out)
        val with = if (sound == null) "" else " مع الصوت"
        return "✅ صُنع فيديو $length ثانية$with\n[[VIDEO:$rel]]\n" + FileDelivery.marker(rel)
    }

    fun textImage(ctx: ToolContext, text: String, image: String): String {
        val args = JSONObject().put("text", text).put("width", 1080).put("height", 1080)
        if (image.isNotBlank()) args.put("image", image).put("color", "#FFFFFF")
        return ArabicText.run(ctx, args)
    }

    /** أداة `image_video`. */
    fun tool(ctx: ToolContext, args: JSONObject): String {
        val image = args.optString("image").ifBlank { args.optString("path") }.trim()
        require(image.isNotEmpty() && MediaPaths.extensionOf(image) in MediaAct.IMAGES) { "حدّد image: مسار صورة" }
        var audio = args.optString("audio").trim()
        // رابط أو اسم أغنية بدل ملف: يُجلب أولاً.
        if (audio.isNotEmpty() && !MediaPaths.resolve(ctx.context, audio).startsWith("file://")) {
            val link = AudioSource.url(audio)
            audio = fetchAudio(ctx, link, if (link == null) audio else null).first
        }
        return video(ctx, image, audio, args.optInt("seconds", 0).coerceIn(0, 300))
    }
}
