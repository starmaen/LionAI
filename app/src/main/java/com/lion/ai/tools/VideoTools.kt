package com.lion.ai.tools

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * أداة `video_read`: تجعل الفيديو في متناول أي مزود (يرى الصور أو لا يراها، API أو ويب).
 * تستخرج إطارات موزعة بالتساوي من فيديو في مساحة العمل، تحفظها صوراً في media/frames/،
 * ثم تمرّرها إلى image_read فيعود تحليل نصي (وصف + OCR) يفهمه أي مزود.
 * الصوت لا يُحلَّل. لا تُذكر أسماء المزودات في النتيجة.
 */
object VideoTools {
    private const val MAX_FRAMES = 8
    private const val MAX_BYTES = 200L * 1024 * 1024

    /** مواضع الإطارات (ميكروثانية): منتصف كل شريحة زمنية متساوية. نقية بلا Android. */
    fun frameTimesUs(durationMs: Long, count: Int): List<Long> {
        val n = count.coerceIn(1, MAX_FRAMES)
        if (durationMs <= 0L || n == 1) return listOf(0L)
        return (0 until n).map { i -> durationMs * 1000L * (2 * i + 1) / (2 * n) }
    }

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun read(ctx: ToolContext, args: JSONObject): String {
        val path = args.optString("path").trim()
        require(path.isNotEmpty()) { "حدّد path لملف الفيديو (مثل uploads/clip.mp4)" }
        val file = AiTools.resolveWorkspace(ctx, path)
        require(file.isFile) { "غير موجود: $path" }
        require(file.length() <= MAX_BYTES) { "الفيديو كبير جداً (${file.length() / 1024 / 1024}MB) — الحد ${MAX_BYTES / 1024 / 1024}MB" }
        val requested = args.optInt("frames", 5).coerceIn(1, MAX_FRAMES)

        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<File>()
        var durationMs = 0L
        var size = ""
        try {
            retriever.setDataSource(file.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).orEmpty()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).orEmpty()
            if (w.isNotBlank() && h.isNotBlank()) size = "${w}x$h"
            val dir = File(FileTools.root(ctx.context).toString(), "media/frames").apply { mkdirs() }
            val stem = file.nameWithoutExtension.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(40).ifBlank { "video" }
            val stamp = System.currentTimeMillis()
            frameTimesUs(durationMs, requested).forEachIndexed { i, atUs ->
                val bmp = retriever.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return@forEachIndexed
                val out = File(dir, "$stem-$stamp-${i + 1}.jpg")
                out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                frames += out
            }
        } catch (e: Exception) {
            throw IllegalStateException("تعذر فتح الفيديو: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { retriever.release() }
        }
        check(frames.isNotEmpty()) { "تعذر استخراج أي إطار من $path (صيغة غير مدعومة أو ملف تالف)." }

        val rel = frames.map { FileTools.relative(ctx.context, it) }
        val imageArgs = JSONObject()
            .put("path", rel.first())
            .put("more", JSONArray(rel.drop(1)))
            .put("mode", args.optString("mode", "auto"))
            .put("engine", args.optString("engine", "auto"))
            .put("max_chars", args.optInt("max_chars", 12_000))
        args.optString("question").takeIf { it.isNotBlank() }?.let { imageArgs.put("question", it) }

        val header = buildString {
            append("[قراءة فيديو: ").append(path).append(" | المدة: ").append(durationMs / 1000).append("ث")
            if (size.isNotEmpty()) append(" | الدقة: ").append(size)
            append(" | الإطارات: ").append(frames.size).append(" موزعة بالتساوي بالترتيب الزمني؛ الصوت غير مُحلَّل]\n")
            append("الإطارات محفوظة في: ").append(rel.joinToString("، ")).append("\n\n")
        }
        return header + ImageTools.read(ctx, imageArgs)
    }
}
