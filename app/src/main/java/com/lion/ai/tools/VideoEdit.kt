package com.lion.ai.tools

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.lion.ai.data.FileDelivery
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer

/**
 * أداة `video_trim`: قص مقطع من فيديو mp4 بلا إعادة ترميز (سريع وبلا فقد جودة) وحفظه في media/.
 * القص يبدأ من أقرب إطار مفتاحي قبل start_ms، فقد يتقدّم المقطع قليلاً. الأصل لا يُمسّ.
 */
object VideoEdit {
    private const val MAX_BYTES = 200L * 1024 * 1024

    /** حدود القص بالميكروثانية؛ end=0 يعني حتى النهاية. تتحقق من start<end. نقية بلا Android. */
    fun rangeUs(startMs: Long, endMs: Long): Pair<Long, Long> {
        require(startMs >= 0) { "start_ms لا يكون سالباً" }
        require(endMs == 0L || endMs > startMs) { "end_ms يجب أن يكون أكبر من start_ms (أو 0 حتى النهاية)" }
        return startMs * 1000L to endMs * 1000L
    }

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun trim(ctx: ToolContext, args: JSONObject): String {
        val path = args.optString("path").trim()
        require(path.isNotEmpty()) { "حدّد path لفيديو في مساحة العمل (مثل uploads/clip.mp4)" }
        val file = AiTools.resolveWorkspace(ctx, path)
        require(file.isFile) { "غير موجود: $path" }
        require(file.length() <= MAX_BYTES) { "الفيديو كبير جداً — الحد ${MAX_BYTES / 1024 / 1024}MB" }
        val (startUs, endUs) = rangeUs(args.optLong("start_ms", 0), args.optLong("end_ms", 0))

        val dir = File(FileTools.root(ctx.context).toString(), "media").apply { mkdirs() }
        val out = File(dir, "trim-${System.currentTimeMillis()}.mp4")
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(file.absolutePath)
            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackMap = HashMap<Int, Int>()
            var bufSize = 1 shl 20
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                extractor.selectTrack(i)
                trackMap[i] = muxer.addTrack(format)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) bufSize = maxOf(bufSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            check(trackMap.isNotEmpty()) { "لا توجد مسارات صوت/فيديو قابلة للقص في $path" }
            runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(file.absolutePath)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?.let { muxer.setOrientationHint(it) }
                } finally { r.release() }
            }
            muxer.start()
            started = true
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(bufSize)
            val info = android.media.MediaCodec.BufferInfo()
            var base = -1L
            var written = 0
            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val t = extractor.sampleTime
                if (endUs > 0 && t > endUs) break
                if (base < 0) base = t
                info.offset = 0
                info.size = size
                info.presentationTimeUs = (t - base).coerceAtLeast(0)
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                val track = trackMap[extractor.sampleTrackIndex]
                if (track != null) { muxer.writeSampleData(track, buffer, info); written++ }
                extractor.advance()
            }
            check(written > 0) { "المجال المطلوب لا يحوي بيانات (تحقق من start_ms/end_ms ومدة الفيديو)." }
        } catch (e: Exception) {
            runCatching { out.delete() }
            throw IllegalStateException("تعذر قص الفيديو: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { if (started) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
        val rel = FileTools.relative(ctx.context, out)
        return "✅ قُصّ المقطع وحُفظ في $rel (${out.length() / 1024}KB) — الأصل لم يتغيّر\n" + FileDelivery.marker(rel)
    }
}
