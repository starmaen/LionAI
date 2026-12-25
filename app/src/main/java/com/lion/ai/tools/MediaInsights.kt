package com.lion.ai.tools

import android.media.MediaMetadataRetriever
import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.MediaStore
import com.lion.ai.providers.LlmClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ذكاء الوسائط:
 * - `media_summarize`: تلخيص فيديو/ملف صوتي أو رابط وتوليد فصول. المصدر النصي:
 *   نص مباشر أو ملف ترجمة SRT/VTT أو ترجمة يوتيوب (yt-dlp) أو تفريغ الصوت (Whisper)
 *   أو تحليل إطارات الفيديو عبر video_read.
 * - `media_shorts`: قص فيديو إلى مقاطع قصيرة (Shorts/Reels) بمقاطع تلقائية أو محددة،
 *   مع خيار القص العمودي 9:16 وكتابة عنوان على المقطع. الأصل لا يُمسّ.
 */
object MediaInsights {
    internal data class Segment(val startMs: Long, val endMs: Long, val title: String)

    private const val MAX_PROMPT = 24_000
    private val VIDEO_EXT = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp", "avi")
    private val AUDIO_EXT = setOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "opus", "wma")
    private val TEXT_EXT = setOf("srt", "vtt", "txt", "md")

    /** تقسيم المدة إلى مقاطع: بمدة ثابتة [durationSec] أو بعدد متساوٍ [count]. نقي وقابل للاختبار. */
    internal fun autoSegments(durationMs: Long, count: Int, durationSec: Int): List<Segment> {
        val total = durationMs.coerceAtLeast(0L)
        if (total <= 0L) return emptyList()
        val maxParts = count.coerceIn(1, 10)
        val segMs = if (durationSec > 0) (durationSec * 1000L).coerceAtMost(total) else total / maxParts
        if (segMs <= 0L) return emptyList()
        val out = ArrayList<Segment>()
        var start = 0L
        var i = 1
        while (start < total && out.size < maxParts) {
            val end = minOf(start + segMs, total)
            if (end - start >= 1000L) out += Segment(start, end, "مقطع $i")
            start = end
            i++
        }
        return out
    }

    /** يقرأ خرج ametadata إلى (الثانية، مستوى الصوت dB). */
    internal fun parseLoudness(text: String): List<Pair<Double, Double>> {
        var time: Double? = null
        val out = ArrayList<Pair<Double, Double>>()
        text.lineSequence().forEach { line ->
            if ("pts_time:" in line) time = line.substringAfter("pts_time:").trim().toDoubleOrNull()
            else if ("RMS_level=" in line) {
                val level = line.substringAfter('=').trim().toDoubleOrNull()
                val at = time
                if (at != null && level != null && level.isFinite()) out += at to level
            }
        }
        return out
    }

    /** أعلى النوافذ صوتاً دون تداخل، مرتبة زمنياً. مؤشر تقريبي للحظات المهمة لا فهم للمحتوى. */
    internal fun highlightSegments(samples: List<Pair<Double, Double>>, totalMs: Long, count: Int, durationSec: Int): List<Segment> {
        val len = (if (durationSec > 0) durationSec else 30) * 1000L
        if (samples.isEmpty() || totalMs <= len) return emptyList()
        val step = 5_000L
        val scored = (0L..(totalMs - len) step step).map { start ->
            val inside = samples.filter { it.first * 1000 >= start && it.first * 1000 < start + len }
            start to (inside.sumOf { maxOf(it.second + 90.0, 0.0) } / (len / 1000.0))
        }.sortedByDescending { it.second }
        val picked = ArrayList<Long>()
        for ((start, _) in scored) {
            if (picked.size >= count) break
            if (picked.none { kotlin.math.abs(it - start) < len }) picked += start
        }
        return picked.sorted().mapIndexed { i, s -> Segment(s, s + len, "لقطة ${i + 1}") }
    }

    private fun loudness(ctx: ToolContext, file: File): List<Pair<Double, Double>> {
        val log = File(MediaRunner.outputDir(ctx.context), "loudness-${System.currentTimeMillis()}.txt")
        val filter = "aresample=48000,asetnsamples=48000,astats=metadata=1:reset=1," +
            "ametadata=print:key=lavfi.astats.Overall.RMS_level:file=" + log.absolutePath
        MediaRunner.run(
            ctx.context,
            "ffmpeg -hide_banner -nostats -i " + MediaOps.quote(file.absolutePath) + " -vn -af " + MediaOps.quote(filter) + " -f null -",
            MediaRunner.FFMPEG, 600
        )
        val text = runCatching { log.readText() }.getOrDefault("")
        log.delete()
        return parseLoudness(text)
    }

    /** بداية المكوّن بالمللي ثانية من سطر توقيت SRT أو VTT. */
    internal fun startMs(timing: String): Long {
        val start = timing.substringBefore("-->").trim().replace(',', '.')
        val seconds = start.split(':').fold(0.0) { acc, p -> acc * 60 + (p.toDoubleOrNull() ?: 0.0) }
        return Math.round(seconds * 1000)
    }

    /** نص موقوت يغطي الملف كله: تُدمج المكوّنات في مجموعات إن تجاوز [limit] حرفاً. */
    internal fun timedBody(cues: List<MediaText.Cue>, limit: Int = MAX_PROMPT): String {
        var last = ""
        val lines = cues.mapNotNull { cue ->
            // ترجمة يوتيوب التلقائية تكرر الأسطر وتحمل وسوماً.
            val fresh = cue.text.replace(Regex("<[^>]+>"), "").lines()
                .map { it.trim() }.filter { it.isNotEmpty() && it != last }
            if (fresh.isEmpty()) return@mapNotNull null
            last = fresh.last()
            startMs(cue.timing) to fresh.joinToString(" ")
        }
        fun stamp(ms: Long) = "[${MediaLinks.clock(ms / 1000)}]"
        val full = lines.joinToString("\n") { "${stamp(it.first)} ${it.second}" }
        if (full.length <= limit) return full
        val windows = (limit / 200).coerceAtLeast(1)
        val size = (lines.size + windows - 1) / windows
        return lines.chunked(size.coerceAtLeast(1)).joinToString("\n") { group ->
            "${stamp(group.first().first)} " + group.joinToString(" ") { it.second }.take(180)
        }.take(limit)
    }

    private fun ask(ctx: ToolContext, message: String, system: String): String {
        if (ctx.provider.isBlank()) return "⚠️ لا يوجد مزود ذكاء اصطناعي نشط. اختر مزوداً من الإعدادات ثم أعد المحاولة."
        return LlmClient.ask(
            message = message,
            apiKey = ctx.apiKey,
            provider = ctx.provider,
            history = emptyList(),
            modelOverride = ctx.model,
            accountId = ctx.accountId,
            systemPrompt = system,
            readTimeoutMs = 120_000
        )
    }

    // ===================== التلخيص والفصول =====================

    /** يحمّل ترجمة الفيديو (يوتيوب وغيره) عبر yt-dlp إن توفرت. يعيد النص أو null. */
    private fun fetchYouTubeSubtitle(ctx: ToolContext, url: String): String? {
        val id = MediaLinks.youtubeId(url)
        val dir = File(FileTools.root(ctx.context).toString(), "media/subs").apply { mkdirs() }
        val since = System.currentTimeMillis() - 1500L
        val template = File(dir, "%(id)s.%(ext)s").absolutePath
        val langs = "ar.*,en.*,ar,en"
        val cmd = "yt-dlp --skip-download --write-subs --write-auto-subs --sub-langs " + MediaOps.quote(langs) +
            " --sub-format vtt --no-playlist --no-warnings -o " + MediaOps.quote(template) + " " + MediaOps.quote(url)
        runCatching { MediaRunner.run(ctx.context, cmd, MediaRunner.YTDLP, 240) }
        val fresh = dir.listFiles()?.filter {
            it.isFile && it.length() > 0 && it.lastModified() >= since - 5000L &&
                (id.isBlank() || it.name.startsWith(id))
        }.orEmpty()
        val best = fresh.maxByOrNull { it.length() } ?: return null
        val text = runCatching { best.readText() }.getOrNull().orEmpty()
        return text.takeIf { it.isNotBlank() }
    }

    private fun siblingSubtitle(file: File): String? {
        val dir = file.parentFile ?: return null
        val base = file.nameWithoutExtension
        for (ext in listOf("srt", "vtt", "txt")) {
            val sib = File(dir, "$base.$ext")
            if (sib.isFile && sib.length() in 1..2_000_000L) {
                val text = runCatching { sib.readText() }.getOrNull().orEmpty()
                if (text.isNotBlank()) return text
            }
        }
        return null
    }

    private fun summaryPrompt(chapters: Int, hasTimestamps: Boolean): String = buildString {
        append("أنت محلل وسائط دقيق. لخّص المحتوى النصي المرفق بالعربية.\n")
        append("أخرج:\n")
        append("1) ملخصاً عاماً في 3-6 نقاط قصيرة.\n")
        if (hasTimestamps) {
            append("2) فصولاً زمنية (${chapters.coerceIn(2, 15)} فصول تقريباً) بالشكل: [mm:ss] عنوان — وصف بسطر واحد.\n")
            append("استخدم الأوقات الموجودة في النص فقط ولا تخترع أوقاتاً.\n")
        } else {
            append("2) محاور رئيسية مرقمة (${chapters.coerceIn(2, 15)} محاور تقريباً) بعناوين قصيرة.\n")
            append("لا تخترع أوقاتاً؛ قل إن الأوقات تحتاج ملف ترجمة موقوتاً.\n")
        }
        append("اكتب بالعربية، بلا مقدمات ولا اعتذارات.\n")
    }.trim()

    /** حاجب: تلخيص فيديو/صوت/رابط. */
    fun summarize(ctx: ToolContext, args: JSONObject): String {
        val raw = args.optString("path").ifBlank { args.optString("url") }.trim()
        val chapters = args.optInt("chapters", 5).coerceIn(2, 15)
        var transcript = args.optString("text").trim()
        require(raw.isNotEmpty() || transcript.isNotEmpty()) { "حدّد path لملف فيديو/صوت/ترجمة أو url أو text" }

        var sourceName = "text"
        var note = ""

        if (transcript.isBlank() && (raw.startsWith("http://") || raw.startsWith("https://"))) {
            val ext = raw.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
            val direct = MediaLinks.youtubeId(raw).isBlank() &&
                (ext in VIDEO_EXT || ext in AUDIO_EXT || ext in TEXT_EXT)
            if (direct) {
                // رابط ملف مباشر: ننزّله ثم نكمل كملف محلي.
                if (!ctx.allowWrite) return "⚠️ تلخيص رابط مباشر يحتاج السماح بالكتابة لتنزيله."
                val saved = runCatching { MediaRunner.download(ctx.context, raw) }.getOrNull()
                    ?: return "⚠️ تعذّر تنزيل الرابط للتلخيص: $raw"
                val local = MediaRunner.relative(ctx.context, saved)
                return summarize(ctx, JSONObject(args.toString()).put("path", local).put("url", ""))
            }
            transcript = fetchYouTubeSubtitle(ctx, raw) ?: return buildString {
                append("⚠️ لم أجد ترجمة نصية جاهزة لهذا الرابط (قد تكون معطلة أو تحتاج yt-dlp).\n")
                append("جرّب: نزّل الفيديو ثم media_summarize بالمسار، أو مرّر ملف ترجمة SRT/VTT في path.\n")
                append(MediaLinks.marker(raw))
            }
            sourceName = "ترجمة الفيديو"
        }

        if (transcript.isBlank()) {
            val file = runCatching { AiTools.resolveWorkspace(ctx, raw) }.getOrNull()
                ?: return "❌ الملف غير موجود: $raw"
            if (!file.isFile) return "❌ ليس ملفاً: $raw"
            sourceName = file.name
            val ext = file.extension.lowercase()
            if (MediaText.isTextSourcePath(file.name)) {
                transcript = file.readText()
            } else {
                val sibling = siblingSubtitle(file)
                if (sibling != null) {
                    transcript = sibling
                    sourceName = "${file.name} (ترجمة مرافقة)"
                } else if (ext in VIDEO_EXT || ext in AUDIO_EXT) {
                    val heard = MediaTranscribe.toVtt(ctx, file)
                    if (heard.vtt != null) {
                        transcript = heard.vtt
                        sourceName = "${file.name} (تفريغ الصوت)"
                    } else {
                        note = heard.error
                    }
                }
            }
            if (transcript.isBlank() && ext in VIDEO_EXT) {
                // لا ترجمة ولا تفريغ: حلّل إطارات الفيديو (vision/OCR).
                val frames = runCatching {
                    VideoTools.read(
                        ctx,
                        JSONObject().put("path", raw).put("frames", 8).put("mode", "auto")
                            .put("question", "استخرج موضوع الفيديو وأهم مشاهده ونصوصه الظاهرة بالترتيب الزمني")
                    )
                }.getOrNull()
                if (!frames.isNullOrBlank()) {
                    transcript = frames
                    sourceName = "${file.name} (تحليل إطارات)"
                }
            }
        }
        if (transcript.isBlank()) {
            return "⚠️ لا يوجد محتوى نصي للتلخيص. $note\nمرّر ملف ترجمة SRT/VTT إلى جانب الملف أو في path."
        }

        // الأوقات تُقرأ من النص الأصلي قبل أي تنظيف.
        val cues = MediaText.parse(transcript)
        val timed = cues.isNotEmpty()
        val body = if (timed) timedBody(cues) else transcript.take(MAX_PROMPT)
        val reply = ask(ctx, "المحتوى (مصدره: $sourceName):\n$body", summaryPrompt(chapters, timed))
        if (reply.startsWith("⚠️") || LlmClient.isErrorReply(reply)) return reply
        val summary = MediaText.cleanReply(reply)
        if (summary.isBlank()) return "⚠️ لم يُرجع المزود ملخصاً."

        val sb = StringBuilder()
        sb.append("📋 ملخص ($sourceName):\n").append(summary)
        if (ctx.allowWrite) {
            val out = File(MediaRunner.outputDir(ctx.context), "summary-${System.currentTimeMillis() % 100000}.md")
            out.writeText("# ملخص $sourceName\n\n$summary\n")
            val rel = MediaRunner.relative(ctx.context, out)
            MediaStore.record(ctx.context, rel, MediaLibrary.Source.GENERATED, originUrl = if (raw.startsWith("http")) raw else "", note = "ملخص")
            sb.append("\n\n💾 حُفظ الملخص في $rel\n").append(FileDelivery.marker(rel))
        }
        return sb.toString()
    }

    // ===================== المقاطع القصيرة =====================

    private fun durationMs(file: File): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { r.release() }
        }
    }

    internal fun parseSegments(args: JSONObject): List<Segment> {
        val arr: JSONArray = args.optJSONArray("segments") ?: return emptyList()
        val out = ArrayList<Segment>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val start = o.optLong("start_ms", -1L)
            val end = o.optLong("end_ms", -1L)
            if (start < 0 || end <= start) continue
            out += Segment(start, end, o.optString("title").ifBlank { o.optString("text") }.ifBlank { "مقطع ${out.size + 1}" })
        }
        return out
    }

    /** حاجب: قص فيديو إلى مقاطع قصيرة (Shorts) مع عنوان اختياري وقص عمودي. */
    fun shorts(ctx: ToolContext, args: JSONObject): String {
        if (!ctx.allowWrite) return "⚠️ إنشاء المقاطع القصيرة يحتاج السماح بالكتابة. فعّل «السماح بالكتابة» ثم أعد المحاولة."
        val raw = args.optString("path").trim()
        require(raw.isNotEmpty()) { "حدّد path لفيديو في مساحة العمل (أو نزّله أولاً بـ media_fetch)" }
        val file = AiTools.resolveWorkspace(ctx, raw)
        if (!file.isFile) return "❌ الملف غير موجود: $raw"

        val vertical = args.optBoolean("vertical", true)
        val caption = args.optBoolean("caption", true)
        val maxSide = args.optInt("max_side", if (vertical) 720 else 0).coerceIn(0, 2160)
        val count = args.optInt("count", 3).coerceIn(1, 10)
        val durationSec = args.optInt("duration_sec", 0).coerceIn(0, 180)

        var segments = parseSegments(args)
        if (segments.isEmpty()) {
            val total = durationMs(file)
            if (total <= 0L) return "⚠️ تعذّر قراءة مدة الفيديو: $raw"
            segments = highlightSegments(loudness(ctx, file), total, count, durationSec)
                .ifEmpty { autoSegments(total, count, durationSec) }
        }
        if (segments.isEmpty()) return "⚠️ لا مقاطع صالحة لقصّها."

        val dir = MediaRunner.outputDir(ctx.context)
        val results = ArrayList<String>()
        var okCount = 0
        segments.forEachIndexed { i, seg ->
            val out = MediaRunner.uniqueOutput(ctx.context, file.nameWithoutExtension + "-short-${i + 1}", "mp4")
            var captionFile = ""
            if (caption && seg.title.isNotBlank()) {
                val tf = File(dir, "short-caption-${System.currentTimeMillis()}-${i + 1}.txt")
                tf.writeText(seg.title.take(120))
                captionFile = tf.absolutePath
            }
            val spec = MediaStudio.VideoSpec(
                input = file.absolutePath,
                output = out.absolutePath,
                format = "mp4",
                startMs = seg.startMs,
                endMs = seg.endMs,
                crop = if (vertical) "min(iw\\,ih*9/16):ih" else "",
                maxSide = maxSide,
                textFile = captionFile,
                textColor = "white",
                textSize = args.optInt("text_size", 42).coerceIn(12, 200)
            )
            val r = MediaRunner.run(ctx.context, MediaStudio.videoCommand(spec), MediaRunner.FFMPEG, 900)
            runCatching { if (captionFile.isNotEmpty()) File(captionFile).delete() }
            if (r.ok && MediaRunner.verifyOutput(out)) {
                okCount++
                val rel = MediaRunner.relative(ctx.context, out)
                MediaStore.record(
                    ctx.context, rel, MediaLibrary.Source.EDITED, originUrl = raw,
                    note = "مقطع قصير: ${seg.title}", details = MediaLibrary.humanSize(out.length())
                )
                results += "✅ ${seg.title} — ${MediaLinks.clock(seg.startMs / 1000)} إلى ${MediaLinks.clock(seg.endMs / 1000)} (${MediaLibrary.humanSize(out.length())})\n   المسار: $rel\n   " +
                    MediaLinks.marker(rel) + "\n   " + FileDelivery.marker(rel)
            } else {
                results += "❌ تعذّر إنشاء ${seg.title}: " + r.output.trim().takeLast(200)
            }
        }
        return buildString {
            append("🎬 المقاطع القصيرة ($okCount من ${segments.size}) — أصل الفيديو لم يتغيّر: $raw\n\n")
            append(results.joinToString("\n\n"))
            if (okCount == 0) append("\n\nإن كان السبب ffmpeg غير مثبت: toolchain_install {\"package\":\"ffmpeg\"}")
        }.trim()
    }
}
