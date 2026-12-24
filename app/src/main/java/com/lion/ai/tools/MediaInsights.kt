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
 * - `media_summarize`: تلخيص فيديو/ملف صوتي أو رابط يوتيوب وتوليد فصول. المصدر النصي:
 *   نص مباشر أو ملف ترجمة SRT/VTT أو ترجمة يوتيوب التلقائية (yt-dlp) أو تحليل إطارات الفيديو
 *   عبر video_read إن لم توجد ترجمة.
 * - `media_shorts`: قص فيديو إلى مقاطع قصيرة (Shorts/Reels) بمقاطع تلقائية أو محددة،
 *   مع خيار القص العمودي 9:16 وكتابة عنوان على المقطع. الأصل لا يُمسّ.
 */
object MediaInsights {
    internal data class Segment(val startMs: Long, val endMs: Long, val title: String)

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

    /** يحمّل ترجمة يوتيوب التلقائية عبر yt-dlp إن توفرت. يعيد النص أو null. */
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

    private fun siblingSubtitle(ctx: ToolContext, file: File): String? {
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
        val inline = args.optString("text").trim()
        val chapters = args.optInt("chapters", 5).coerceIn(2, 15)
        require(raw.isNotEmpty() || inline.isNotEmpty()) { "حدّد path لملف فيديو/صوت/ترجمة أو url ليوتيوب أو text" }

        var sourceName = "text"
        var transcript = inline
        var timed = false

        if (transcript.isBlank() && (raw.startsWith("http://") || raw.startsWith("https://"))) {
            val subs = fetchYouTubeSubtitle(ctx, raw) ?: return buildString {
                append("⚠️ لم أجد ترجمة نصية جاهزة لهذا الرابط (قد تكون الترجمة معطلة أو تحتاج yt-dlp).\n")
                append("جرّب: نزّل الفيديو ثم media_summarize بالمسار، أو مرّر ملف ترجمة SRT/VTT في path.\n")
                append(MediaLinks.marker(raw))
            }
            transcript = MediaText.plainText(subs)
            timed = MediaText.parse(subs).isNotEmpty()
            sourceName = "ترجمة الفيديو"
        } else if (transcript.isBlank() && raw.startsWith("http")) {
            // رابط مباشر: ننزّله أولاً ثم نكمل كملف محلي.
            val saved = runCatching { MediaRunner.download(ctx.context, raw) }.getOrNull()
                ?: return "⚠️ تعذّر تنزيل الرابط للتلخيص: $raw"
            return summarize(ctx, JSONObject(args.toString()).put("path", MediaRunner.relative(ctx.context, saved)).put("url", ""))
        }

        var mediaFile: File? = null
        if (transcript.isBlank()) {
            val file = runCatching { AiTools.resolveWorkspace(ctx, raw) }.getOrNull()
                ?: return "❌ الملف غير موجود: $raw"
            if (!file.isFile) return "❌ ليس ملفاً: $raw"
            mediaFile = file
            sourceName = file.name
            when {
                MediaText.isTextSourcePath(file.name) -> {
                    val text = file.readText()
                    timed = MediaText.parse(text).isNotEmpty()
                    transcript = if (timed) MediaText.plainText(text) else text
                }
                else -> {
                    val sib = siblingSubtitle(ctx, file)
                    if (sib != null) {
                        timed = MediaText.parse(sib).isNotEmpty()
                        transcript = MediaText.plainText(sib)
                        sourceName = "${file.name} (ترجمة مرافقة)"
                    }
                }
            }
        } else if (MediaText.isTextSourcePath(raw)) {
            val file = runCatching { AiTools.resolveWorkspace(ctx, raw) }.getOrNull()
            if (file != null && file.isFile) {
                val parsed = MediaText.parse(transcript)
                timed = parsed.isNotEmpty()
                transcript = if (timed) MediaText.plainText(transcript) else transcript
            }
        }

        if (transcript.isBlank() && mediaFile != null) {
            // لا ترجمة: حلّل إطارات الفيديو (vision/OCR) ثم لخّص ما فُهم.
            val frames = runCatching {
                VideoTools.read(
                    ctx,
                    JSONObject().put("path", raw).put("frames", 8).put("mode", "auto")
                        .put("question", "استخرج موضوع الفيديو وأهم مشاهده ونصوصه الظاهرة بالترتيب الزمني")
                )
            }.getOrNull()
            if (frames.isNullOrBlank()) {
                return "⚠️ لا توجد ترجمة نصية لهذا الملف ولم أستطع تحليل إطاراته. مرّر ملف ترجمة SRT/VTT إلى جانبه أو في path."
            }
            transcript = frames
            sourceName = "${mediaFile.name} (تحليل إطارات)"
        }
        if (transcript.isBlank()) return "⚠️ لا يوجد محتوى نصي كافٍ للتلخيص."

        val clipped = transcript.take(24_000)
        val system = summaryPrompt(chapters, timed)
        val prompt = if (timed) {
            // نحافظ على العلامات الزمنية عند وجودها لتوليد فصول حقيقية.
            val cues = MediaText.parse(transcript).take(400).joinToString("\n") { "[${it.timing.substringBefore("-->").trim()}] ${it.text.replace('\n', ' ')}" }
            val body = cues.ifBlank { clipped }
            "المحتوى (مصدره: $sourceName):\n$body"
        } else {
            "المحتوى (مصدره: $sourceName):\n$clipped"
        }
        val reply = ask(ctx, prompt, system)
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
            segments = autoSegments(total, count, durationSec)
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
