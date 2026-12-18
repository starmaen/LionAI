package com.lion.ai.tools

import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * استوديو الوسائط (LION-MEDIA-STUDIO): تعديل كامل للفيديو والصوت بأداة واحدة لكل نوع،
 * مبني على ffmpeg المثبّت أصلاً مع أدوات الوسائط. النتيجة تُحفظ في media/ ولا يُمسّ الأصل.
 *
 * - [videoEdit] (`video_edit`): دمج مقاطع، قص، قص/تسريع، تدوير وقلب، قصّ إطار، نص، علامة مائية،
 *   إضافة موسيقى أو مزجها، كتم، مستوى الصوت، تحويل GIF، استخراج إطار صورة.
 * - [audioEdit] (`audio_edit`): قص، دمج، مزج، مستوى، تلاشي، تسريع، عكس، تنقية/تأثيرات، تسوية صوت.
 *
 * بُناة الأوامر دوال نقية تُختبر على JVM بلا أندرويد.
 */
internal object MediaStudio {

    /** معاملات تعديل فيديو واحد (تُبنى منها أوامر ffmpeg). */
    internal data class VideoSpec(
        val input: String,
        val output: String,
        val format: String = "mp4",
        val startMs: Long = 0,
        val endMs: Long = 0,
        val crop: String = "",
        val rotate: Int = 0,
        val flip: String = "",
        val speed: Double = 1.0,
        val maxSide: Int = 0,
        val textFile: String = "",
        val textColor: String = "white",
        val textSize: Int = 36,
        val watermark: String = "",
        val watermarkPos: String = "bottom-right",
        val audio: String = "",
        val audioVolume: Double = 1.0,
        val mixOriginal: Boolean = false,
        val mute: Boolean = false,
        val volume: Double = 1.0
    )

    internal data class AudioSpec(
        val inputs: List<String>,
        val output: String,
        val format: String = "mp3",
        val startMs: Long = 0,
        val endMs: Long = 0,
        val volume: Double = 1.0,
        val fadeInMs: Long = 0,
        val fadeOutMs: Long = 0,
        val totalSec: Double = 0.0,
        val speed: Double = 1.0,
        val normalize: Boolean = false,
        val reverse: Boolean = false,
        val effect: String = "",
        val bitrate: String = ""
    )

    private fun num(v: Double): String = "%.4f".format(Locale.US, v)

    private fun chain(vararg filters: String): String =
        filters.filter { it.isNotBlank() }.joinToString(",")

    /** سلسلة atempo لتسريع الصوت: ffmpeg يقبل 0.5–2.0 لكل مرحلة. */
    fun atempo(speed: Double): String {
        var s = speed.coerceIn(0.25, 4.0)
        val parts = mutableListOf<String>()
        while (s > 2.0) { parts += "atempo=2.0"; s /= 2.0 }
        while (s < 0.5) { parts += "atempo=0.5"; s /= 0.5 }
        parts += "atempo=" + "%.3f".format(Locale.US, s)
        return parts.joinToString(",")
    }

    /** تهريب مسار داخل قيمة فلتر ffmpeg (drawtext textfile). */
    fun filterEscape(path: String): String =
        path.replace("\\", "\\\\").replace(":", "\\:").replace("'", "\\'").replace(",", "\\,")

    /** سطر ملف concat الداخلي لـffmpeg. */
    fun concatListLine(absPath: String): String = "file '" + absPath.replace("'", "'\\''") + "'"

    /** أمر دمج مقاطع عبر concat demuxer (copy أولاً ثم إعادة ترميز كاحتياط). */
    fun concatVideoCommand(listFile: String, output: String, copy: Boolean): String {
        val p = mutableListOf(
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-f", "concat", "-safe", "0", "-i", MediaOps.quote(listFile)
        )
        if (copy) p += "-c copy"
        else p += listOf("-c:v", "libx264", "-preset", "veryfast", "-c:a", "aac")
        p += MediaOps.quote(output)
        return p.joinToString(" ")
    }

    /** أمر استخراج إطار صورة من فيديو عند زمن محدد. */
    fun frameCommand(input: String, atMs: Long, output: String): String =
        "ffmpeg -y -hide_banner -loglevel error -ss ${MediaOps.seconds(atMs)} -i ${MediaOps.quote(input)} " +
            "-frames:v 1 -q:v 2 ${MediaOps.quote(output)}"

    /** معاملات ترميز الصوت حسب الصيغة (نقية للاختبار). */
    fun audioCodecArgs(format: String, bitrate: String): List<String> {
        val outFmt = MediaOps.extensionFor(format, "mp3")
        val list = mutableListOf("-vn")
        when (outFmt) {
            "mp3" -> list += listOf("-c:a", "libmp3lame")
            "m4a", "aac" -> list += listOf("-c:a", "aac")
            "ogg", "opus" -> list += listOf("-c:a", "libopus")
            "flac" -> list += listOf("-c:a", "flac")
            "wav" -> list += listOf("-c:a", "pcm_s16le")
        }
        if (outFmt != "flac" && outFmt != "wav") {
            val br = MediaOps.normalizeBitrate(bitrate)
            if (br.isNotBlank()) list += listOf("-b:a", br)
        }
        return list
    }

    /** أمر تعديل فيديو واحد بكل عملياته الاختيارية في تمريرة ffmpeg واحدة. */
    fun videoCommand(spec: VideoSpec): String {
        val outFmt = MediaOps.extensionFor(spec.format, "mp4")
        val p = mutableListOf("ffmpeg", "-y", "-hide_banner", "-loglevel", "error")
        if (spec.startMs > 0) p += listOf("-ss", MediaOps.seconds(spec.startMs))
        p += listOf("-i", MediaOps.quote(spec.input))
        if (spec.audio.isNotBlank()) p += listOf("-i", MediaOps.quote(spec.audio))
        if (spec.watermark.isNotBlank()) p += listOf("-i", MediaOps.quote(spec.watermark))

        val fc = mutableListOf<String>()
        val vf = mutableListOf<String>()
        if (spec.crop.isNotBlank()) vf += "crop=" + spec.crop.trim()
        when (spec.rotate) {
            90 -> vf += "transpose=1"
            180 -> { vf += "hflip"; vf += "vflip" }
            270 -> vf += "transpose=2"
        }
        if (spec.flip.startsWith("h", ignoreCase = true)) vf += "hflip"
        else if (spec.flip.startsWith("v", ignoreCase = true)) vf += "vflip"
        if (outFmt == "gif") {
            vf += "fps=12"
            vf += "scale=${spec.maxSide.takeIf { it > 0 } ?: 640}:-1:flags=lanczos"
        } else if (spec.maxSide > 0) {
            vf += "scale='min(${spec.maxSide},iw)':-2"
        }
        val speed = spec.speed.coerceIn(0.25, 4.0)
        if (speed != 1.0) vf += "setpts=PTS/" + num(speed)
        if (spec.textFile.isNotBlank()) {
            val color = spec.textColor.filter { it.isLetterOrDigit() || it == '#' || it == '@' }.ifBlank { "white" }
            var dt = "drawtext=textfile=" + filterEscape(spec.textFile)
            val font = File("/system/fonts/Roboto-Regular.ttf").takeIf { it.isFile }?.absolutePath
            if (font != null) dt += ":fontfile=" + filterEscape(font)
            dt += ":fontcolor=$color:fontsize=${spec.textSize.coerceIn(10, 300)}:x=(w-text_w)/2:y=h-text_h-40"
            vf += dt
        }

        val vLabel: String
        if (spec.watermark.isNotBlank()) {
            fc += "[0:v]" + (if (vf.isEmpty()) "null" else vf.joinToString(",")) + "[v0]"
            fc += "[2:v]scale=iw*0.22:-1:flags=lanczos[wm]"
            val pos = when (spec.watermarkPos.lowercase(Locale.US)) {
                "top-left" -> "24:24"
                "top-right" -> "W-w-24:24"
                "bottom-left" -> "24:H-h-24"
                "center" -> "(W-w)/2:(H-h)/2"
                else -> "W-w-24:H-h-24"
            }
            fc += "[v0][wm]overlay=$pos[vout]"
            vLabel = "[vout]"
        } else if (vf.isNotEmpty()) {
            fc += "[0:v]" + vf.joinToString(",") + "[vout]"
            vLabel = "[vout]"
        } else {
            vLabel = "0:v"
        }

        var aLabel: String? = null
        if (outFmt != "gif" && !spec.mute) {
            val tempo = if (speed != 1.0) atempo(speed) else ""
            val origVol = spec.volume.coerceIn(0.0, 8.0)
            val origVolFilter = if (Math.abs(origVol - 1.0) > 0.001) "volume=" + num(origVol) else ""
            if (spec.audio.isNotBlank()) {
                val newVol = spec.audioVolume.coerceIn(0.0, 8.0)
                val newVolFilter = if (Math.abs(newVol - 1.0) > 0.001) "volume=" + num(newVol) else ""
                val origChain = chain(origVolFilter, tempo)
                val newChain = chain(newVolFilter, tempo)
                if (spec.mixOriginal) {
                    val origLabel = if (origChain.isEmpty()) "[0:a]" else {
                        fc += "[0:a]$origChain[a0]"
                        "[a0]"
                    }
                    val newLabel = if (newChain.isEmpty()) "[1:a]" else {
                        fc += "[1:a]$newChain[a1]"
                        "[a1]"
                    }
                    fc += "$origLabel$newLabel" + "amix=inputs=2:duration=first:dropout_transition=0[aout]"
                } else if (newChain.isEmpty()) {
                    fc += "[1:a]anull[aout]"
                } else {
                    fc += "[1:a]$newChain[aout]"
                }
                aLabel = "[aout]"
            } else {
                val af = chain(origVolFilter, tempo)
                if (af.isNotEmpty()) {
                    fc += "[0:a]$af[aout]"
                    aLabel = "[aout]"
                }
            }
        }

        val dropAudio = spec.mute || outFmt == "gif"
        if (spec.endMs > spec.startMs) p += listOf("-t", MediaOps.seconds(spec.endMs - spec.startMs))
        if (fc.isNotEmpty()) {
            p += listOf("-filter_complex", MediaOps.quote(fc.joinToString(";")))
            p += listOf("-map", MediaOps.quote(vLabel))
            if (aLabel != null) p += listOf("-map", MediaOps.quote(aLabel))
            else if (!dropAudio) p += listOf("-map", MediaOps.quote("0:a?"))
        }

        if (outFmt == "gif") {
            p += listOf("-an", "-loop", "0")
        } else {
            if (dropAudio && aLabel == null) p += "-an"
            when (outFmt) {
                "webm" -> p += listOf("-c:v", "libvpx-vp9", "-b:v", "0", "-crf", "34", "-c:a", "libopus")
                else -> p += listOf("-c:v", "libx264", "-preset", "veryfast", "-c:a", "aac")
            }
            if (outFmt == "mp4" || outFmt == "mov") p += listOf("-movflags", "+faststart")
        }
        p += MediaOps.quote(spec.output)
        return p.joinToString(" ")
    }

    /** أمر تعديل ملف صوتي واحد (أو صوت مأخوذ من فيديو). */
    fun audioCommand(spec: AudioSpec): String {
        val outFmt = MediaOps.extensionFor(spec.format, "mp3")
        val p = mutableListOf("ffmpeg", "-y", "-hide_banner", "-loglevel", "error")
        if (spec.startMs > 0) p += listOf("-ss", MediaOps.seconds(spec.startMs))
        p += listOf("-i", MediaOps.quote(spec.inputs.first()))
        if (spec.endMs > spec.startMs) p += listOf("-t", MediaOps.seconds(spec.endMs - spec.startMs))

        val filters = mutableListOf<String>()
        if (Math.abs(spec.volume - 1.0) > 0.001) filters += "volume=" + num(spec.volume.coerceIn(0.0, 8.0))
        if (spec.fadeInMs > 0) filters += "afade=t=in:st=0:d=" + MediaOps.seconds(spec.fadeInMs)
        if (spec.fadeOutMs > 0 && spec.totalSec > 0.0) {
            val d = spec.fadeOutMs / 1000.0
            val st = (spec.totalSec - d).coerceAtLeast(0.0)
            filters += "afade=t=out:st=" + num(st) + ":d=" + num(d)
        }
        if (spec.reverse) filters += "areverse"
        if (spec.speed != 1.0) filters += atempo(spec.speed)
        when (spec.effect) {
            "bass" -> filters += "bass=g=6"
            "treble" -> filters += "treble=g=6"
            "echo" -> filters += "aecho=0.8:0.88:60:0.4"
            "reverb" -> filters += "aecho=0.8:0.9:40|80:0.4|0.3"
            "clean", "denoise" -> filters += "highpass=f=80,lowpass=f=12000"
        }
        if (spec.normalize) filters += "loudnorm=I=-16:TP=-1.5:LRA=11"
        if (filters.isNotEmpty()) p += listOf("-af", MediaOps.quote(filters.joinToString(",")))
        p += audioCodecArgs(outFmt, spec.bitrate)
        p += MediaOps.quote(spec.output)
        return p.joinToString(" ")
    }

    /** أمر دمج عدة صوتيات تسلسلياً أو مزجها معاً. */
    fun multiAudioCommand(inputs: List<String>, output: String, format: String, mix: Boolean, bitrate: String): String {
        val outFmt = MediaOps.extensionFor(format, "mp3")
        val p = mutableListOf("ffmpeg", "-y", "-hide_banner", "-loglevel", "error")
        inputs.forEach { p += listOf("-i", MediaOps.quote(it)) }
        val fc = mutableListOf<String>()
        val labels = StringBuilder()
        inputs.indices.forEach { i ->
            fc += "[$i:a]aresample=48000[a$i]"
            labels.append("[a$i]")
        }
        fc += if (mix) {
            labels.toString() + "amix=inputs=${inputs.size}:duration=longest:dropout_transition=0[out]"
        } else {
            labels.toString() + "concat=n=${inputs.size}:v=0:a=1[out]"
        }
        p += listOf(
            "-filter_complex", MediaOps.quote(fc.joinToString(";")),
            "-map", MediaOps.quote("[out]")
        )
        p += audioCodecArgs(outFmt, bitrate)
        p += MediaOps.quote(output)
        return p.joinToString(" ")
    }

    // ===== التنفيذ داخل التطبيق =====

    private fun stringArray(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { i ->
            array.optString(i).trim().takeIf { it.isNotEmpty() }
        }

    private fun done(ctx: ToolContext, out: File, origin: String, label: String): String {
        val relative = MediaRunner.relative(ctx.context, out)
        MediaStore.record(
            ctx.context, relative, MediaLibrary.Source.EDITED, originUrl = origin,
            note = label, details = MediaLibrary.humanSize(out.length())
        )
        return buildString {
            append("✅ $label: ${out.name} (").append(MediaLibrary.humanSize(out.length())).append(")\n")
            append("الأصل لم يتغيّر: $origin\n")
            append("النتيجة في المكتبة: $relative\n")
            append("للتشغيل: ").append(MediaLinks.marker(relative)).append("\n")
            append(FileDelivery.marker(relative))
        }
    }

    private fun fail(r: ShellResult): String = buildString {
        append("❌ فشل تعديل الوسائط.\n")
        append(r.output.takeLast(1200)).append("\n")
        if (MediaOps.looksMissingTool(r.output, MediaRunner.FFMPEG)) append(MediaOps.missingToolHint(MediaRunner.FFMPEG))
        append("toolchain_install {\"package\":\"ffmpeg\"}")
    }.trim()

    /** أداة `video_edit`: كل عمليات المونتاج الأساسية بتمريرة ffmpeg واحدة. */
    fun videoEdit(ctx: ToolContext, args: JSONObject): String {
        if (!ctx.allowWrite) return "⚠️ تعديل الفيديو يحتاج السماح بالكتابة. فعّل «السماح بالكتابة» ثم أعد المحاولة."
        val paths = stringArray(args.optJSONArray("paths"))
        if (paths.size >= 2) return concatVideos(ctx, paths, args)

        val raw = args.optString("path").trim()
        if (raw.isEmpty()) throw IllegalArgumentException("حدّد path لمقطع فيديو في مساحة العمل (أو paths لدمج عدة مقاطع).")
        val input = AiTools.resolveWorkspace(ctx, raw)
        require(input.isFile) { "غير موجود: $raw" }

        if (args.has("frame_ms")) {
            val at = args.optLong("frame_ms", 0L).coerceAtLeast(0L)
            val out = MediaRunner.uniqueOutput(ctx.context, input.nameWithoutExtension + "-frame", "jpg")
            val r = MediaRunner.run(ctx.context, frameCommand(input.absolutePath, at, out.absolutePath), MediaRunner.FFMPEG, 300)
            if (!r.ok || !MediaRunner.verifyOutput(out)) return fail(r)
            return done(ctx, out, raw, "استخراج إطار")
        }

        val gif = args.optBoolean("gif", false)
        val format = MediaOps.extensionFor(args.optString("format").trim().ifBlank { if (gif) "gif" else "mp4" }, "mp4")
        val out = MediaRunner.uniqueOutput(ctx.context, input.nameWithoutExtension + "-edited", format)

        val text = args.optString("text").trim()
        var textFile = ""
        if (text.isNotEmpty()) {
            val tf = File(MediaRunner.outputDir(ctx.context), "caption-${System.currentTimeMillis()}.txt")
            tf.writeText(text)
            textFile = tf.absolutePath
        }
        fun resolveOptional(key: String): String {
            val value = args.optString(key).trim()
            if (value.isEmpty()) return ""
            return runCatching { AiTools.resolveWorkspace(ctx, value) }.getOrNull()?.takeIf { it.isFile }?.absolutePath.orEmpty()
        }
        val wmPath = resolveOptional("image")
        val audioPath = resolveOptional("audio")

        val spec = VideoSpec(
            input = input.absolutePath, output = out.absolutePath, format = format,
            startMs = args.optLong("start_ms", 0L).coerceAtLeast(0L),
            endMs = args.optLong("end_ms", 0L).coerceAtLeast(0L),
            crop = args.optString("crop").trim(),
            rotate = args.optInt("rotate", 0),
            flip = args.optString("flip").trim(),
            speed = args.optDouble("speed", 1.0),
            maxSide = args.optInt("max_side", 0).coerceIn(0, 4320),
            textFile = textFile,
            textColor = args.optString("text_color").trim().ifBlank { "white" },
            textSize = args.optInt("text_size", 36).coerceIn(10, 300),
            watermark = wmPath,
            watermarkPos = args.optString("watermark_pos").trim().ifBlank { "bottom-right" },
            audio = audioPath,
            audioVolume = args.optDouble("audio_volume", 1.0),
            mixOriginal = args.optBoolean("mix", false),
            mute = args.optBoolean("mute", false),
            volume = args.optDouble("volume", 1.0)
        )
        val r = MediaRunner.run(ctx.context, videoCommand(spec), MediaRunner.FFMPEG, 900)
        runCatching { if (textFile.isNotEmpty()) File(textFile).delete() }
        if (!r.ok || !MediaRunner.verifyOutput(out)) return fail(r)
        return done(ctx, out, raw, if (format == "gif") "تحويل إلى GIF" else "تعديل الفيديو")
    }

    private fun concatVideos(ctx: ToolContext, paths: List<String>, args: JSONObject): String {
        val files = paths.map { AiTools.resolveWorkspace(ctx, it) }
        val missing = paths.filterIndexed { i, _ -> !files[i].isFile }
        if (missing.isNotEmpty()) return "❌ ملفات غير موجودة: ${missing.joinToString("، ")}"
        val format = MediaOps.extensionFor(args.optString("format").trim().ifBlank { "mp4" }, "mp4")
        val out = MediaRunner.uniqueOutput(ctx.context, files.first().nameWithoutExtension + "-merged", format)
        val listFile = File(MediaRunner.outputDir(ctx.context), "concat-${System.currentTimeMillis()}.txt")
        listFile.writeText(files.joinToString("\n") { concatListLine(it.absolutePath) })
        var r = MediaRunner.run(ctx.context, concatVideoCommand(listFile.absolutePath, out.absolutePath, copy = true), MediaRunner.FFMPEG, 900)
        if (!r.ok || !MediaRunner.verifyOutput(out)) {
            runCatching { out.delete() }
            r = MediaRunner.run(ctx.context, concatVideoCommand(listFile.absolutePath, out.absolutePath, copy = false), MediaRunner.FFMPEG, 900)
        }
        runCatching { listFile.delete() }
        if (!r.ok || !MediaRunner.verifyOutput(out)) return fail(r)
        return done(ctx, out, paths.joinToString(" + "), "دمج الفيديو")
    }

    /** أداة `audio_edit`: قص، دمج، مزج، مستوى، تلاشي، تسريع، عكس، تنقية/تأثيرات، تسوية. */
    fun audioEdit(ctx: ToolContext, args: JSONObject): String {
        if (!ctx.allowWrite) return "⚠️ تعديل الصوت يحتاج السماح بالكتابة. فعّل «السماح بالكتابة» ثم أعد المحاولة."
        val paths = stringArray(args.optJSONArray("paths"))
        if (paths.size >= 2) return multiAudio(ctx, paths, args)

        val single = args.optString("path").trim()
        if (single.isEmpty()) throw IllegalArgumentException("حدّد path لملف صوت أو فيديو (أو paths لدمج/مزج عدة ملفات).")
        val input = AiTools.resolveWorkspace(ctx, single)
        require(input.isFile) { "غير موجود: $single" }

        val format = MediaOps.extensionFor(
            args.optString("format").trim().ifBlank { input.extension.ifBlank { "mp3" } },
            "mp3"
        )
        val out = MediaRunner.uniqueOutput(ctx.context, input.nameWithoutExtension + "-edited", format)
        val startMs = args.optLong("start_ms", 0L).coerceAtLeast(0L)
        val endMs = args.optLong("end_ms", 0L).coerceAtLeast(0L)
        val fadeIn = args.optLong("fade_in_ms", 0L).coerceAtLeast(0L)
        val fadeOut = args.optLong("fade_out_ms", 0L).coerceAtLeast(0L)
        var totalSec = 0.0
        if (fadeOut > 0) {
            val probe = runCatching { MediaRunner.info(ctx.context, MediaRunner.relative(ctx.context, input)) }.getOrDefault(emptyMap())
            val d = probe["duration"]?.toDoubleOrNull() ?: 0.0
            totalSec = (if (endMs > startMs) (endMs - startMs) / 1000.0
            else if (startMs > 0 && d > 0) d - startMs / 1000.0 else d).coerceAtLeast(0.0)
        }
        val spec = AudioSpec(
            inputs = listOf(input.absolutePath), output = out.absolutePath, format = format,
            startMs = startMs, endMs = endMs,
            volume = args.optDouble("volume", 1.0),
            fadeInMs = fadeIn, fadeOutMs = fadeOut, totalSec = totalSec,
            speed = args.optDouble("speed", 1.0),
            normalize = args.optBoolean("normalize", false),
            reverse = args.optBoolean("reverse", false),
            effect = args.optString("effect").trim().lowercase(Locale.US),
            bitrate = args.optString("bitrate").trim()
        )
        val r = MediaRunner.run(ctx.context, audioCommand(spec), MediaRunner.FFMPEG, 900)
        if (!r.ok || !MediaRunner.verifyOutput(out)) return fail(r)
        return done(ctx, out, single, "تعديل الصوت")
    }

    private fun multiAudio(ctx: ToolContext, paths: List<String>, args: JSONObject): String {
        val files = paths.map { AiTools.resolveWorkspace(ctx, it) }
        val missing = paths.filterIndexed { i, _ -> !files[i].isFile }
        if (missing.isNotEmpty()) return "❌ ملفات غير موجودة: ${missing.joinToString("، ")}"
        val format = MediaOps.extensionFor(
            args.optString("format").trim().ifBlank { files.first().extension.ifBlank { "mp3" } },
            "mp3"
        )
        val out = MediaRunner.uniqueOutput(ctx.context, files.first().nameWithoutExtension + "-merged", format)
        val mix = args.optBoolean("mix", false)
        val command = multiAudioCommand(files.map { it.absolutePath }, out.absolutePath, format, mix, args.optString("bitrate").trim())
        val r = MediaRunner.run(ctx.context, command, MediaRunner.FFMPEG, 900)
        if (!r.ok || !MediaRunner.verifyOutput(out)) return fail(r)
        return done(ctx, out, paths.joinToString(" + "), if (mix) "مزج الصوت" else "دمج الصوت")
    }
}
