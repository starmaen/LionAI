package com.lion.ai.tools

import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.MediaStore
import com.lion.ai.providers.LlmClient
import org.json.JSONObject
import java.io.File

/**
 * أداة `media_translate`: ترجمة النصوص وملفات الترجمة (SRT/VTT) إلى أي لغة عبر المزود النشط،
 * مع دبلجة اختيارية: تحويل النص المترجم كاملاً إلى صوت بمحرك النطق (بتوقيت الترجمة إن وُجد)،
 * ودمجه في فيديو عبر ffmpeg عند تمرير video. الأصل لا يُمسّ.
 */
object MediaTranslate {
    private const val MAX_CHARS = 200_000
    private const val CHUNK = 4_000
    private const val SPEECH_CHUNK = 3_900

    internal fun prompt(target: String, subtitle: Boolean): String = buildString {
        append("أنت مترجم محترف دقيق. ترجم النص المرفق إلى اللغة: $target.\n")
        append("قواعد إلزامية:\n")
        append("1) ترجم كامل النص بأسلوب طبيعي مناسب للغة الهدف، بلا اختصار أو حذف.\n")
        append("2) لا تضف شرحاً ولا مقدمة ولا خاتمة؛ أعد الترجمة فقط.\n")
        if (subtitle) {
            append("3) هذا ملف ترجمة: أبقِ أرقام المكوّنات وأسطر التوقيت (التي تحوي -->) كما هي حرفياً، وترجم نص المكوّنات فقط.\n")
            append("4) لا تدمج مكوّنين ولا تحذف أي مكوّن، وأبقِ الترقيم والأسطر كما هي.\n")
        } else {
            append("3) حافظ على فواصل الأسطر والفقرات قدر الإمكان.\n")
        }
    }.trim()

    internal fun cleanReply(raw: String): String = MediaText.cleanReply(raw)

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

    /** ترجمة نص عادي على دفعات لتجاوز حدود الطول. */
    internal fun translatePlain(ctx: ToolContext, text: String, target: String): String {
        if (text.isBlank()) return ""
        val out = ArrayList<String>()
        for (part in splitChunks(text, CHUNK)) {
            val reply = ask(ctx, "ترجم النص التالي إلى $target:\n\n$part", prompt(target, subtitle = false))
            if (LlmClient.isErrorReply(reply)) return reply
            out += cleanReply(reply)
        }
        return out.joinToString("\n\n")
    }

    /** يجمع مكوّنات الترجمة في دفعات دون قطع أي مكوّن. */
    internal fun subtitleChunks(source: String, limit: Int): List<String> {
        val blocks = source.replace("\r\n", "\n").trim().split(Regex("\n[ \t]*\n"))
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (block in blocks) {
            if (cur.isNotEmpty() && cur.length + block.length + 2 > limit) {
                out += cur.toString()
                cur.setLength(0)
            }
            if (cur.isNotEmpty()) cur.append("\n\n")
            cur.append(block)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** ترجمة ملف ترجمة كامل على دفعات مع التحقق من الأوقات في كل دفعة (بمحاولة ثانية). */
    private fun translateSubtitle(ctx: ToolContext, source: String, target: String): String {
        val out = ArrayList<String>()
        for (part in subtitleChunks(source, CHUNK)) {
            if (MediaText.timingLines(part).isEmpty()) {
                out += part
                continue
            }
            var done: String? = null
            var tries = 0
            while (done == null && tries < 2) {
                tries++
                val reply = ask(ctx, "ترجم ملف الترجمة التالي إلى $target:\n\n$part", prompt(target, subtitle = true))
                if (LlmClient.isErrorReply(reply)) return reply
                done = cleanReply(reply).takeIf { MediaText.sameTiming(part, it) }
            }
            out += done ?: return "⚠️ الترجمة لم تحافظ على أوقات الملف (أسطر التوقيت تغيّرت). أعد المحاولة أو استعمل مزوداً آخر."
        }
        val joined = out.joinToString("\n\n")
        return if (source.trimStart('\uFEFF').startsWith("WEBVTT") && !joined.startsWith("WEBVTT")) {
            "WEBVTT\n\n$joined"
        } else {
            joined
        }
    }

    /** تقسيم نص طويل عند الأسطر إلى قطع لا تتجاوز [limit] حرفاً (نقي وقابل للاختبار). */
    internal fun splitChunks(text: String, limit: Int): List<String> {
        if (text.length <= limit) return listOf(text)
        val out = ArrayList<String>()
        val cur = StringBuilder()
        text.split('\n').forEach { line ->
            if (cur.length > 0 && cur.length + line.length + 1 > limit) {
                out += cur.toString()
                cur.setLength(0)
            }
            if (line.length > limit) {
                var rest = line
                while (rest.length > limit) {
                    out += rest.take(limit)
                    rest = rest.drop(limit)
                }
                cur.append(rest)
            } else {
                if (cur.isNotEmpty()) cur.append('\n')
                cur.append(line)
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    internal fun speakToFile(ctx: ToolContext, text: String, lang: String, out: File): Boolean =
        SpeechTools.synthesizeToFile(ctx, text, lang, out)

    /** جلب ترجمة يوتيوب التلقائية (VTT) عبر yt-dlp؛ يعيد (النص، اسم الملف) أو null. */
    private fun fetchYouTubeSubtitle(ctx: ToolContext, url: String): Pair<String, String>? {
        val id = MediaLinks.youtubeId(url)
        val dir = File(FileTools.root(ctx.context), "media/subs").apply { mkdirs() }
        val since = System.currentTimeMillis() - 1500L
        val template = File(dir, "%(id)s.%(ext)s").absolutePath
        val cmd = "yt-dlp --skip-download --write-subs --write-auto-subs --sub-langs " +
            MediaOps.quote("ar.*,en.*,ar,en") + " --sub-format vtt --no-playlist --no-warnings -o " +
            MediaOps.quote(template) + " " + MediaOps.quote(url)
        runCatching { MediaRunner.run(ctx.context, cmd, MediaRunner.YTDLP, 240) }
        val fresh = dir.listFiles()?.filter {
            it.isFile && it.length() > 0 && it.lastModified() >= since - 5000L &&
                (id.isBlank() || it.name.startsWith(id))
        }.orEmpty()
        val best = fresh.maxByOrNull { it.length() } ?: return null
        val text = runCatching { best.readText() }.getOrNull().orEmpty()
        return if (text.isBlank()) null else text to best.name
    }

    /** ملف ترجمة (SRT/VTT) بنفس اسم الفيديو بجانبه إن وُجد. */
    private fun siblingSubtitle(video: File): File? {
        val dir = video.parentFile ?: return null
        val base = video.nameWithoutExtension
        return listOf("srt", "vtt").map { File(dir, "$base.$it") }.firstOrNull { it.isFile && it.length() > 0L }
    }

    private fun notTextHint(name: String): String =
        "⚠️ «$name» ليس ملف نص أو ترجمة (SRT/VTT/TXT). media_translate لا يفرّغ صوت الفيديو تلقائياً ولا يقرأ الفيديو كنص.\n" +
            "الحل: مرّر ملف ترجمة SRT/VTT بجانب الفيديو في path، أو النص في text، أو رابط يوتيوب في url لجلب ترجمته التلقائية."

    /** ينطق النص كاملاً: كل مكوّن عند وقته للترجمات، وعلى دفعات للنص العادي. */
    private fun dubToFile(ctx: ToolContext, translated: String, subtitle: Boolean, lang: String, out: File): Boolean {
        val parts: List<Pair<Long, String>> = if (subtitle) {
            MediaText.parse(translated).map {
                MediaInsights.startMs(it.timing) to it.text.replace(Regex("<[^>]+>"), "").trim()
            }
        } else {
            splitChunks(translated, SPEECH_CHUNK).map { -1L to it }
        }
        val temp = File(out.parentFile, "caption-dub-part-${System.currentTimeMillis()}.wav")
        var spoken = 0
        try {
            WavJoiner(out).use { joiner ->
                for ((start, text) in parts) {
                    if (text.isBlank()) continue
                    temp.delete()
                    for (piece in splitChunks(text, SPEECH_CHUNK).withIndex()) {
                        if (!speakToFile(ctx, piece.value, lang, temp)) return false
                        if (!joiner.add(temp, if (piece.index == 0) start else -1L)) return false
                        spoken++
                    }
                }
            }
        } finally {
            temp.delete()
        }
        return spoken > 0
    }

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun run(ctx: ToolContext, args: JSONObject): String {
        val target = args.optString("to").trim()
        require(target.isNotEmpty()) { "حدّد to: اللغة الهدف (مثل ar أو en أو fr)" }
        val path = args.optString("path").trim()
        val urlArg = args.optString("url").trim()
        val videoArg = args.optString("video").trim()
        val inline = args.optString("text").trim()
        require(path.isNotEmpty() || inline.isNotEmpty() || urlArg.isNotEmpty() || videoArg.isNotEmpty()) {
            "حدّد text للترجمة، أو path لملف نص/ترجمة، أو url لرابط يوتيوب، أو video لدمج الدبلجة"
        }

        val tooBig = "⚠️ الملف أكبر من $MAX_CHARS حرف. قسّمه إلى أجزاء."
        var file: File? = null
        var source = inline
        var subtitle = false
        var originUrl = if (inline.isNotEmpty() && videoArg.isNotBlank()) videoArg else path
        var muxVideo = videoArg
        if (inline.isEmpty()) {
            val rawPath = path.ifBlank { urlArg }
            val rawIsUrl = rawPath.startsWith("http://") || rawPath.startsWith("https://")
            val rawIsText = !rawIsUrl && MediaText.isTextSourcePath(rawPath)
            when {
                rawIsUrl -> {
                    val subs = fetchYouTubeSubtitle(ctx, rawPath)
                        ?: return "⚠️ لم أجد ترجمة نصية لهذا الرابط (الترجمة التلقائية معطلة أو غير متاحة). نزّل الفيديو مع ملف ترجمة SRT/VTT ثم مرّر ملف الترجمة في path."
                    source = subs.first
                    subtitle = true
                    originUrl = rawPath
                    file = File(File(FileTools.root(ctx.context), "media"), "subs/${subs.second}")
                }
                rawPath.isNotEmpty() && !rawIsText || (rawPath.isEmpty() && muxVideo.isNotEmpty()) -> {
                    // مسار فيديو/صوت: نبحث عن ترجمة SRT/VTT مرافقة فقط؛ لا نقرأ الفيديو كنص.
                    val mediaPath = rawPath.ifBlank { muxVideo }
                    if (mediaPath.startsWith("http")) return "⚠️ مرّر رابط يوتيوب في url (لا path) لجلب ترجمته التلقائية."
                    val media = runCatching { AiTools.resolveWorkspace(ctx, mediaPath) }.getOrNull()
                    val sib = media?.let { siblingSubtitle(it) }
                    if (sib == null) return notTextHint(media?.name ?: mediaPath)
                    file = sib
                    source = sib.readText()
                    subtitle = true
                    originUrl = mediaPath
                    if (muxVideo.isBlank()) muxVideo = mediaPath
                }
                rawPath.isNotEmpty() -> {
                    val f = runCatching { AiTools.resolveWorkspace(ctx, rawPath) }.getOrNull()
                        ?: return "❌ الملف غير موجود: $rawPath"
                    if (!f.isFile) return "❌ ليس ملفاً: $rawPath"
                    if (!MediaText.isTextSourcePath(f.name)) {
                        val sib = siblingSubtitle(f)
                        if (sib == null) return notTextHint(f.name)
                        file = sib
                        source = sib.readText()
                        subtitle = true
                        originUrl = f.name
                        if (muxVideo.isBlank()) muxVideo = f.name
                    } else {
                        if (f.length() > MAX_CHARS * 4L) return tooBig
                        file = f
                        source = f.readText()
                        subtitle = MediaText.isSubtitlePath(f.name)
                    }
                }
            }
        } else if (videoArg.isNotBlank()) {
            muxVideo = videoArg
        }
        if (source.isBlank()) return "⚠️ الملف فارغ أو لا نص فيه: ${path.ifBlank { urlArg }}"
        if (source.length > MAX_CHARS) return tooBig

        val translated = if (subtitle) translateSubtitle(ctx, source, target) else translatePlain(ctx, source, target)
        if (translated.startsWith("⚠️")) return translated
        if (translated.isBlank()) return "⚠️ لم يُرجع المزود ترجمة."

        val sb = StringBuilder()
        val dir = MediaRunner.outputDir(ctx.context)
        var baseName = "translation"

        if (ctx.allowWrite) {
            if (file != null) {
                baseName = file.nameWithoutExtension
                val ext = if (subtitle) file.extension.ifBlank { "srt" } else "txt"
                val out = File(dir, "translated-$baseName.${System.currentTimeMillis() % 100000}.$ext")
                out.writeText(translated)
                val rel = MediaRunner.relative(ctx.context, out)
                MediaStore.record(ctx.context, rel, MediaLibrary.Source.GENERATED, originUrl = originUrl, note = "ترجمة إلى $target")
                sb.append("✅ تُرجم الملف ($target) وحُفظ في $rel\n").append("الأصل لم يتغيّر: ${originUrl.ifBlank { path }}\n")
                sb.append(FileDelivery.marker(rel)).append('\n')
            } else if (args.optBoolean("save", false)) {
                val out = File(dir, "translation-${System.currentTimeMillis() % 100000}.txt")
                out.writeText(translated)
                val rel = MediaRunner.relative(ctx.context, out)
                MediaStore.record(ctx.context, rel, MediaLibrary.Source.GENERATED, note = "ترجمة إلى $target")
                sb.append("✅ حُفظت الترجمة في $rel\n").append(FileDelivery.marker(rel)).append('\n')
            }
        }

        if (args.optBoolean("dub", false)) {
            if (!ctx.allowWrite) {
                sb.append("⚠️ الدبلجة تحتاج السماح بالكتابة.\n")
            } else {
                val wav = File(dir, "dub-$baseName-${System.currentTimeMillis() % 100000}.wav")
                val lang = args.optString("lang", "").trim().ifBlank { target }
                val ok = runCatching { dubToFile(ctx, translated, subtitle, lang, wav) }.getOrDefault(false)
                if (!ok || wav.length() <= 0L) {
                    wav.delete()
                    val why = SpeechTools.lastTtsError.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    sb.append("⚠️ تعذّر توليد الصوت من محرك النطق على هذا الجهاز$why. الترجمة أدناه جاهزة.\n")
                } else {
                    val rel = MediaRunner.relative(ctx.context, wav)
                    MediaStore.record(ctx.context, rel, MediaLibrary.Source.GENERATED, note = "دبلجة إلى $target")
                    sb.append("🔊 وُلِّدت الدبلجة الصوتية: $rel\n").append(FileDelivery.marker(rel)).append('\n')
                    if (muxVideo.isNotEmpty()) {
                        val video = runCatching { AiTools.resolveWorkspace(ctx, muxVideo) }.getOrNull()?.takeIf { it.isFile }
                        if (video == null) {
                            sb.append("⚠️ الفيديو غير موجود للدمج: $muxVideo\n")
                        } else {
                            val out = MediaRunner.uniqueOutput(ctx.context, video.nameWithoutExtension + "-dubbed", "mp4")
                            // بلا -shortest حتى لا يُقص آخر الفيديو حين ينتهي الكلام قبله.
                            val cmd = MediaText.dubMuxCommand(video.absolutePath, wav.absolutePath, out.absolutePath)
                                .replace(" -shortest", "")
                            val r = MediaRunner.run(ctx.context, cmd, MediaRunner.FFMPEG, 900)
                            if (r.ok && MediaRunner.verifyOutput(out)) {
                                val vrel = MediaRunner.relative(ctx.context, out)
                                MediaStore.record(
                                    ctx.context, vrel, MediaLibrary.Source.EDITED, originUrl = muxVideo,
                                    note = "دبلجة إلى $target", details = MediaLibrary.humanSize(out.length())
                                )
                                sb.append("🎬 دُمجت الدبلجة مع الفيديو في $vrel\n").append(MediaLinks.marker(vrel)).append('\n')
                            } else {
                                sb.append("⚠️ تعذّر دمج الدبلجة مع الفيديو (ffmpeg):\n").append(r.output.takeLast(400)).append('\n')
                            }
                        }
                    }
                }
            }
        }

        sb.append("\n📝 الترجمة إلى $target:\n").append(translated.take(8000))
        return sb.toString().trim()
    }
}
