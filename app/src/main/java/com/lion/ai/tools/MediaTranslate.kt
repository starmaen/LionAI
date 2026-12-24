package com.lion.ai.tools

import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.MediaStore
import com.lion.ai.providers.LlmClient
import org.json.JSONObject
import java.io.File

/**
 * أداة `media_translate`: ترجمة النصوص وملفات الترجمة (SRT/VTT) إلى أي لغة عبر المزود النشط،
 * مع دبلجة اختيارية: تحويل النص المترجم إلى ملف صوتي بمحرك النطق في الجهاز، ودمجه في فيديو
 * عبر ffmpeg عند تمرير video. الأصل لا يُمسّ.
 */
object MediaTranslate {
    private const val MAX_CHARS = 12_000
    private const val CHUNK = 4_000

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
        if (text.length <= CHUNK) {
            val reply = ask(ctx, "ترجم النص التالي إلى $target:\n\n$text", prompt(target, subtitle = false))
            if (LlmClient.isErrorReply(reply)) return reply
            return cleanReply(reply)
        }
        val parts = splitChunks(text, CHUNK)
        val out = ArrayList<String>()
        for (part in parts) {
            val reply = ask(ctx, "ترجم النص التالي إلى $target:\n\n$part", prompt(target, subtitle = false))
            if (LlmClient.isErrorReply(reply)) return reply
            out += cleanReply(reply)
        }
        return out.joinToString("\n\n")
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

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun run(ctx: ToolContext, args: JSONObject): String {
        val target = args.optString("to").trim()
        require(target.isNotEmpty()) { "حدّد to: اللغة الهدف (مثل ar أو en أو fr)" }
        val path = args.optString("path").trim()
        val inline = args.optString("text").trim()
        require(path.isNotEmpty() || inline.isNotEmpty()) { "حدّد text للترجمة أو path لملف نص/ترجمة" }

        val file = if (path.isNotEmpty()) AiTools.resolveWorkspace(ctx, path) else null
        if (file != null) require(file.isFile) { "غير موجود: $path" }
        if (file != null && file.length() > MAX_CHARS * 4L) {
            return "⚠️ الملف كبير جداً للترجمة في طلب واحد (الحد ${MAX_CHARS} حرف). قسّمه إلى أجزاء أصغر."
        }
        val source = inline.ifEmpty { file?.readText().orEmpty() }
        if (source.isBlank()) return "⚠️ الملف فارغ أو لا نص فيه: $path"
        val subtitle = file != null && MediaText.isSubtitlePath(file.name)

        val translated: String
        if (subtitle) {
            if (source.length > MAX_CHARS) return "⚠️ ملف الترجمة أكبر من $MAX_CHARS حرف. ترجمه على أجزاء."
            val reply = ask(ctx, "ترجم ملف الترجمة التالي إلى $target:\n\n$source", prompt(target, subtitle = true))
            if (LlmClient.isErrorReply(reply)) return reply
            val clean = cleanReply(reply)
            if (!MediaText.sameTiming(source, clean)) {
                return "⚠️ الترجمة لم تحافظ على أوقات الملف (أسطر التوقيت تغيّرت). أعد المحاولة بجزء أقصر أو ملف أصغر."
            }
            translated = clean
        } else {
            translated = translatePlain(ctx, source, target)
            if (translated.startsWith("⚠️")) return translated
        }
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
                MediaStore.record(ctx.context, rel, MediaLibrary.Source.GENERATED, originUrl = path, note = "ترجمة إلى $target")
                sb.append("✅ تُرجم الملف ($target) وحُفظ في $rel\n").append("الأصل لم يتغيّر: $path\n")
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
            val spoken = if (subtitle) MediaText.plainText(translated) else translated
            if (spoken.isBlank()) {
                sb.append("⚠️ لا نص جاهز للدبلجة.\n")
            } else if (!ctx.allowWrite) {
                sb.append("⚠️ الدبلجة تحتاج السماح بالكتابة.\n")
            } else {
                val wav = File(dir, "dub-$baseName-${System.currentTimeMillis() % 100000}.wav")
                val lang = args.optString("lang", "").trim().ifBlank { target }
                val ok = runCatching { speakToFile(ctx, spoken, lang, wav) }.getOrDefault(false)
                if (!ok || wav.length() <= 0L) {
                    sb.append("⚠️ تعذّر توليد الصوت من محرك النطق على هذا الجهاز (قد لا يدعم حفظ النطق إلى ملف). الترجمة أعلاه جاهزة.\n")
                } else {
                    val rel = MediaRunner.relative(ctx.context, wav)
                    MediaStore.record(ctx.context, rel, MediaLibrary.Source.GENERATED, note = "دبلجة إلى $target")
                    sb.append("🔊 وُلِّدت الدبلجة الصوتية: $rel\n").append(FileDelivery.marker(rel)).append('\n')
                    val videoArg = args.optString("video").trim()
                    if (videoArg.isNotEmpty()) {
                        val video = runCatching { AiTools.resolveWorkspace(ctx, videoArg) }.getOrNull()?.takeIf { it.isFile }
                        if (video == null) {
                            sb.append("⚠️ الفيديو غير موجود للدمج: $videoArg\n")
                        } else {
                            val out = MediaRunner.uniqueOutput(ctx.context, video.nameWithoutExtension + "-dubbed", "mp4")
                            val cmd = MediaText.dubMuxCommand(video.absolutePath, wav.absolutePath, out.absolutePath)
                            val r = MediaRunner.run(ctx.context, cmd, MediaRunner.FFMPEG, 900)
                            if (r.ok && MediaRunner.verifyOutput(out)) {
                                val vrel = MediaRunner.relative(ctx.context, out)
                                MediaStore.record(
                                    ctx.context, vrel, MediaLibrary.Source.EDITED, originUrl = videoArg,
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
