package com.lion.ai.tools

import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.MediaStore
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * أداة `video_fx`: عمليات مستوحاة من مزايا محرر FilmCraft (storytold/filmcraft) منفّذة بـ ffmpeg.
 * لا يُنقل أي كود من FilmCraft؛ الأفكار فقط. بُناة الأوامر نقية تُختبر على JVM.
 */
internal object FilmTools {

    val OPS = listOf(
        "grade", "lut", "chroma", "transition", "fade", "subtitles",
        "stabilize", "denoise", "sharpen", "reverse", "duck", "loudness", "scopes", "contact_sheet"
    )

    private val LOOKS = mapOf(
        "cinematic" to "colorbalance=rs=-0.08:bs=0.10:rh=0.08:bh=-0.08,eq=contrast=1.08:saturation=1.05",
        "warm" to "colorbalance=rm=0.10:bm=-0.10",
        "cool" to "colorbalance=rm=-0.08:bm=0.10",
        "vintage" to "curves=preset=vintage",
        "bw" to "hue=s=0",
        "vivid" to "eq=saturation=1.35:contrast=1.06"
    )

    /** معاملات عملية واحدة. [extra] ملف ثانٍ: LUT أو خلفية أو مقطع تالٍ أو ترجمة أو موسيقى. */
    data class Spec(
        val op: String,
        val input: String,
        val output: String,
        val extra: String = "",
        val look: String = "",
        val brightness: Double = 0.0,
        val contrast: Double = 1.0,
        val saturation: Double = 1.0,
        val gamma: Double = 1.0,
        val keyColor: String = "0x00FF00",
        val similarity: Double = 0.18,
        val blend: Double = 0.08,
        val transition: String = "fade",
        val seconds: Double = 1.0,
        val durationSec: Double = 0.0,
        val width: Int = 0,
        val height: Int = 0,
        val hasAudio: Boolean = true
    )

    private fun num(v: Double): String = "%.3f".format(Locale.US, v)

    fun command(s: Spec): String {
        val base = "ffmpeg -y -hide_banner -loglevel error"
        val i = "-i ${MediaOps.quote(s.input)}"
        val x = MediaOps.quote(s.extra)
        val out = MediaOps.quote(s.output)
        val enc = "-c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac"
        fun vf(filter: String) = "$base $i -vf ${MediaOps.quote(filter)} $enc $out"
        fun complex(inputs: String, graph: String, maps: String) =
            "$base $inputs -filter_complex ${MediaOps.quote(graph)} $maps $enc $out"
        fun needExtra() = require(s.extra.isNotEmpty()) { "العملية ${s.op} تحتاج ملفاً ثانياً" }

        return when (s.op) {
            "grade" -> {
                require(s.look.isEmpty() || s.look in LOOKS) { "look المتاح: ${LOOKS.keys.joinToString()}" }
                val eq = "eq=brightness=${num(s.brightness.coerceIn(-1.0, 1.0))}" +
                    ":contrast=${num(s.contrast.coerceIn(0.0, 3.0))}" +
                    ":saturation=${num(s.saturation.coerceIn(0.0, 3.0))}" +
                    ":gamma=${num(s.gamma.coerceIn(0.1, 5.0))}"
                vf(listOfNotNull(LOOKS[s.look], eq).joinToString(","))
            }
            "lut" -> { needExtra(); vf("lut3d=file=" + MediaStudio.filterEscape(s.extra)) }
            "subtitles" -> { needExtra(); vf("subtitles=filename=" + MediaStudio.filterEscape(s.extra)) }
            "stabilize" -> vf("deshake")
            "denoise" -> vf("hqdn3d")
            "sharpen" -> vf("unsharp=5:5:1.0")
            "reverse" -> {
                require(s.durationSec <= 60) { "reverse للمقاطع حتى 60 ثانية فقط؛ قصّ المقطع أولاً بـ video_trim" }
                "$base $i -vf reverse ${if (s.hasAudio) "-af areverse " else ""}$enc $out"
            }
            "fade" -> {
                require(s.durationSec > 0) { "تعذرت قراءة مدة الفيديو" }
                val d = s.seconds.coerceIn(0.1, s.durationSec / 2)
                val end = num(s.durationSec - d)
                val v = "fade=t=in:d=${num(d)},fade=t=out:st=$end:d=${num(d)}"
                val a = if (s.hasAudio) "-af ${MediaOps.quote("afade=t=in:d=${num(d)},afade=t=out:st=$end:d=${num(d)}")} " else ""
                "$base $i -vf ${MediaOps.quote(v)} $a$enc $out"
            }
            "chroma" -> {
                needExtra()
                val color = s.keyColor.filter { it.isLetterOrDigit() || it == '#' }.ifEmpty { "0x00FF00" }
                val still = s.extra.substringAfterLast('.').lowercase(Locale.US) in setOf("jpg", "jpeg", "png", "webp")
                val bg = (if (still) "-loop 1 " else "-stream_loop -1 ") + "-i $x"
                require(s.width > 0 && s.height > 0) { "تعذرت قراءة أبعاد الفيديو" }
                complex(
                    "$i $bg",
                    "[1:v]scale=${s.width}:${s.height}:force_original_aspect_ratio=increase,crop=${s.width}:${s.height},setsar=1[bg];" +
                        "[0:v]chromakey=$color:${num(s.similarity.coerceIn(0.01, 1.0))}:${num(s.blend.coerceIn(0.0, 1.0))}[fg];" +
                        "[bg][fg]overlay=shortest=1[v]",
                    "-map '[v]' -map '0:a?' -shortest"
                )
            }
            "transition" -> {
                needExtra()
                require(s.durationSec > 0 && s.width > 0 && s.height > 0) { "تعذرت قراءة المقطع الأول" }
                val d = s.seconds.coerceIn(0.1, s.durationSec / 2)
                val kind = s.transition.filter { it.isLetter() }.ifEmpty { "fade" }
                val norm = "scale=${s.width}:${s.height}:force_original_aspect_ratio=decrease," +
                    "pad=${s.width}:${s.height}:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=30,format=yuv420p,settb=AVTB"
                val video = "[0:v]$norm[a];[1:v]$norm[b];[a][b]xfade=transition=$kind:duration=${num(d)}:offset=${num(s.durationSec - d)}[v]"
                if (s.hasAudio) complex("$i -i $x", "$video;[0:a][1:a]acrossfade=d=${num(d)}[au]", "-map '[v]' -map '[au]'")
                else complex("$i -i $x", video, "-map '[v]'")
            }
            "duck" -> {
                needExtra()
                require(s.hasAudio) { "الفيديو بلا صوت؛ استعمل video_edit مع audio لإضافة موسيقى" }
                "$base $i -stream_loop -1 -i $x -filter_complex " + MediaOps.quote(
                    "[0:a]asplit=2[voice][key];[1:a][key]sidechaincompress=threshold=0.03:ratio=8:attack=20:release=400[music];" +
                        "[voice][music]amix=inputs=2:duration=first:normalize=0[au]"
                ) + " -map '0:v?' -map '[au]' -c:v copy -c:a aac $out"
            }
            "loudness" -> "$base $i -af loudnorm=I=-16:TP=-1.5:LRA=11 -c:v copy -c:a aac -ar 48000 $out"
            "scopes" -> "$base -ss ${num(s.seconds)} $i -filter_complex " + MediaOps.quote(
                "[0:v]scale=640:360,format=yuv444p,split=3[a][b][c];[b]waveform=mode=column,scale=640:360,format=yuv444p[w];" +
                    "[c]vectorscope=mode=color3,scale=360:360,pad=640:360:140:0,format=yuv444p[s];[a][w][s]vstack=inputs=3[v]"
            ) + " -map '[v]' -frames:v 1 $out"
            "contact_sheet" -> {
                require(s.durationSec > 0) { "تعذرت قراءة مدة الفيديو" }
                "$base $i -vf ${MediaOps.quote("fps=12/${num(s.durationSec)},scale=320:-2,tile=4x3")} -frames:v 1 $out"
            }
            else -> throw IllegalArgumentException("op غير معروف. المتاح: ${OPS.joinToString()}")
        }
    }

    fun run(ctx: ToolContext, args: JSONObject): String {
        if (!ctx.allowWrite) return "⚠️ تعديل الفيديو يحتاج السماح بالكتابة. فعّل «السماح بالكتابة» ثم أعد المحاولة."
        val op = args.optString("op").trim().lowercase(Locale.US)
        require(op in OPS) { "حدّد op من: ${OPS.joinToString()}" }
        fun file(key: String): File? {
            val raw = args.optString(key).trim()
            if (raw.isEmpty()) return null
            val f = AiTools.resolveWorkspace(ctx, raw)
            require(f.isFile) { "غير موجود: $raw" }
            return f
        }
        val input = requireNotNull(file("path")) { "حدّد path لفيديو في مساحة العمل" }
        val extra = file("with")

        var duration = 0.0
        var width = 0
        var height = 0
        var audio = true
        val meta = android.media.MediaMetadataRetriever()
        try {
            meta.setDataSource(input.absolutePath)
            fun int(k: Int) = meta.extractMetadata(k)?.toIntOrNull() ?: 0
            duration = int(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION) / 1000.0
            width = int(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            height = int(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (int(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0) {
                width = height.also { height = width }
            }
            audio = meta.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null
        } catch (e: RuntimeException) {
            // ملف لا يقرأه النظام: العمليات التي لا تحتاج البيانات تعمل، والبقية تعلن السبب.
        } finally {
            meta.release()
        }

        val image = op == "scopes" || op == "contact_sheet"
        val out = MediaRunner.uniqueOutput(ctx.context, input.nameWithoutExtension + "-" + op, if (image) "jpg" else "mp4")
        val spec = Spec(
            op = op, input = input.absolutePath, output = out.absolutePath, extra = extra?.absolutePath.orEmpty(),
            look = args.optString("look").trim().lowercase(Locale.US),
            brightness = args.optDouble("brightness", 0.0),
            contrast = args.optDouble("contrast", 1.0),
            saturation = args.optDouble("saturation", 1.0),
            gamma = args.optDouble("gamma", 1.0),
            keyColor = args.optString("key_color", "0x00FF00"),
            similarity = args.optDouble("similarity", 0.18),
            blend = args.optDouble("blend", 0.08),
            transition = args.optString("transition", "fade"),
            seconds = args.optDouble("seconds", 1.0).coerceAtLeast(0.0),
            durationSec = duration,
            width = width - width % 2, height = height - height % 2,
            hasAudio = audio
        )
        val r = MediaRunner.run(ctx.context, command(spec), MediaRunner.FFMPEG, 900)
        if (!r.ok || !MediaRunner.verifyOutput(out)) {
            return "❌ فشلت عملية $op.\n" + r.output.takeLast(1200) +
                if (MediaOps.looksMissingTool(r.output, MediaRunner.FFMPEG)) "\n" + MediaOps.missingToolHint(MediaRunner.FFMPEG) else ""
        }
        val relative = MediaRunner.relative(ctx.context, out)
        MediaStore.record(
            ctx.context, relative, MediaLibrary.Source.EDITED, originUrl = args.optString("path"),
            note = "video_fx $op", details = MediaLibrary.humanSize(out.length())
        )
        val show = if (image) "" else "للتشغيل: ${MediaLinks.marker(relative)}\n"
        return "✅ $op: ${out.name} — الأصل لم يتغيّر\n$show${FileDelivery.marker(relative)}"
    }
}
