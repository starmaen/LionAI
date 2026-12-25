package com.lion.ai.media

/**
 * أوامر ffmpeg / yt-dlp / ffprobe كسلاسل نصية نقية.
 *
 * لماذا هنا: بناء الأمر في الواجهة كان يعني تكراره في كل أداة وتضخيم احتمال حقن مسار أو علم
 * خاطئ. هنا كل أمر يُبنى بتهريب صريح (اقتباس مفرد) ويُختبر على JVM، فيعمل نفسه في الطرفية
 * وفي الأدوات.
 */
object MediaOps {

    /** تهريب آمن لمسار/نص داخل أمر شل. */
    fun quote(raw: String): String = "'" + raw.replace("'", "'\\''") + "'"

    fun safeName(raw: String, fallback: String = "media"): String {
        val base = raw.trim().substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.replace(Regex("[\\u0000-\\u001f<>:\"/\\\\|?*]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        return cleaned.ifBlank { fallback }
    }

    fun extensionFor(format: String, fallback: String): String {
        val f = format.trim().lowercase().removePrefix(".")
        return when (f) {
            "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac" -> f
            "mp4", "webm", "mkv", "mov", "gif" -> f
            "jpg", "jpeg", "png", "webp" -> if (f == "jpeg") "jpg" else f
            else -> fallback
        }
    }

    fun isAudioFormat(format: String): Boolean =
        format.trim().lowercase().removePrefix(".") in setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")

    private fun sanitizeBitrate(raw: String): String =
        raw.trim().lowercase().takeIf { Regex("^\\d{2,4}k?$").matches(it) }?.let { if (it.endsWith("k")) it else "${it}k" } ?: ""

    private fun codecFor(format: String): String = when (format) {
        "mp4" -> "-c:v libx264 -preset veryfast -c:a aac"
        "webm" -> "-c:v libvpx-vp9 -b:v 0 -crf 34 -c:a libopus"
        "mkv" -> "-c:v libx264 -preset veryfast -c:a aac"
        "gif" -> "-an"
        else -> ""
    }

    /** -t بالميلي ثانية (يقبل 0 = حتى النهاية). */
    fun seconds(ms: Long): String = "%.3f".format(ms.coerceAtLeast(0) / 1000.0)

    /**
     * أمر تحويل/ضغط/قص فيديو.
     * [startMs]/[endMs] قصّ، [maxSide] تصغير أطول ضلع، [mute] إسقاط الصوت.
     */
    fun convertCommand(
        input: String,
        output: String,
        format: String,
        maxSide: Int = 0,
        bitrate: String = "",
        startMs: Long = 0,
        endMs: Long = 0,
        mute: Boolean = false
    ): String {
        val outFormat = extensionFor(format, "mp4")
        val parts = mutableListOf("ffmpeg", "-y", "-hide_banner", "-loglevel", "error")
        if (startMs > 0) {
            parts += listOf("-ss", seconds(startMs))
        }
        parts += listOf("-i", quote(input))
        if (endMs > startMs) {
            parts += listOf("-t", seconds(endMs - startMs))
        }
        val scale = if (maxSide > 0) {
            // -2 يحافظ على النسبة ويجعل البعد زوجياً (متطلب ترميز الفيديو)
            listOf("-vf", quote("scale='min($maxSide,iw)':-2"))
        } else {
            emptyList()
        }
        if (outFormat == "gif") {
            parts += listOf("-vf", quote("fps=12,scale='min(${if (maxSide > 0) maxSide else 640},iw)':-2:flags=lanczos"))
        } else {
            parts += scale
            codecFor(outFormat).takeIf { it.isNotBlank() }?.let { parts += it.split(" ") }
        }
        sanitizeBitrate(bitrate).takeIf { it.isNotBlank() }?.let { parts += listOf("-b:a", it) }
        if (mute) parts += "-an"
        parts += quote(output)
        return parts.joinToString(" ")
    }

    /** استخراج صوت نظيف (بلا أعلام فيديو مثل +faststart التي تُفسد ملفات الصوت). */
    fun extractAudioCommandClean(input: String, output: String, format: String, bitrate: String = "192k"): String {
        val outFormat = extensionFor(format, "mp3")
        val parts = mutableListOf("ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-i", quote(input), "-vn")
        when (outFormat) {
            "mp3" -> parts += listOf("-c:a", "libmp3lame")
            "m4a", "aac" -> parts += listOf("-c:a", "aac")
            "ogg", "opus" -> parts += listOf("-c:a", "libopus")
            "flac" -> parts += listOf("-c:a", "flac")
            "wav" -> parts += listOf("-c:a", "pcm_s16le")
        }
        sanitizeBitrate(bitrate).takeIf { it.isNotBlank() && it != "flac" }?.let { parts += listOf("-b:a", it) }
        parts += quote(output)
        return parts.joinToString(" ")
    }

    /** أمر ffprobe لإخراج حقول مفتاح=قيمة سهلة القراءة بلا JSON. */
    fun probeCommand(path: String): String =
        "ffprobe -v error -select_streams v:0 -show_entries stream=width,height,codec_name -show_entries format=duration,size,format_name " +
            "-of default=noprint_wrappers=1 " + quote(path)

    /** أمر yt-dlp: تنزيل فيديو أو صوت من يوتيوب/روابط الاستضافة. playlist=true ينزّل القائمة كاملة. */
    fun ytDlpCommand(url: String, outputTemplate: String, audioOnly: Boolean, format: String = "", playlist: Boolean = false, maxItems: Int = 0): String {
        val parts = mutableListOf(
            "yt-dlp", if (playlist) "--yes-playlist" else "--no-playlist", "--no-warnings", "--no-progress", "-o", quote(outputTemplate)
        )
        if (playlist && maxItems > 0) parts += listOf("--playlist-end", maxItems.toString())
        if (audioOnly) {
            parts += listOf("-x", "--audio-format", extensionFor(format.ifBlank { "mp3" }, "mp3"), "--audio-quality", "0")
        } else {
            val maxHeight = format.trim().takeIf { Regex("^\\d{3,4}$").matches(it) }
            parts += if (maxHeight != null) {
                listOf("-f", quote("bv*[height<=$maxHeight]+ba/b[height<=$maxHeight]/b"))
            } else {
                listOf("-f", quote("bv*+ba/b"))
            }
            parts += listOf("--merge-output-format", extensionFor(format.ifBlank { "mp4" }, "mp4"))
        }
        parts += quote(url)
        return parts.joinToString(" ")
    }

    /** تحليل مخرجات ffprobe بصيغة key=value → خريطة. */
    fun parseProbe(output: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        output.lineSequence().forEach { line ->
            val at = line.indexOf('=')
            if (at <= 0) return@forEach
            val key = line.substring(0, at).trim()
            val value = line.substring(at + 1).trim()
            if (key.isNotBlank() && value.isNotBlank() && value != "N/A" && !map.containsKey(key)) map[key] = value
        }
        return map
    }

    /** ملخص عربي مقروء من مخرجات ffprobe. */
    fun describeProbe(info: Map<String, String>): String {
        val parts = mutableListOf<String>()
        info["duration"]?.toDoubleOrNull()?.let { parts += MediaLinks.clock(it.toLong()) }
        val w = info["width"].orEmpty()
        val h = info["height"].orEmpty()
        if (w.isNotBlank() && h.isNotBlank()) parts += "${w}×${h}"
        info["codec_name"]?.let { parts += it.uppercase() }
        info["format_name"]?.let { parts += it.replace(",", "/") }
        info["bit_rate"]?.toLongOrNull()?.let { if (it > 0) parts += "${it / 1000} kbps" }
        info["size"]?.toLongOrNull()?.let { if (it > 0) parts += humanSize(it) }
        return parts.joinToString(" · ")
    }

    fun humanSize(bytes: Long): String = when {
        bytes >= 1_073_741_824 -> "%.1f GB".format(bytes / 1_073_741_824.0)
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    /** هل الخطأ يعني أداة غير مثبّتة؟ */
    fun looksMissingTool(output: String, tool: String): Boolean {
        val text = output.lowercase()
        return text.contains("command not found") || text.contains("not found") && text.contains(tool) ||
            text.contains("no such file") && text.contains(tool) || text.contains("permission denied")
    }

    fun missingToolHint(tool: String, alternative: String = ""): String = buildString {
        append("الأداة «$tool» غير مثبّتة على هذا الجهاز بعد؛ تُثبَّت تلقائياً عند أول استخدام ")
        append("(أو من شاشة مكتبة الوسائط بزر «تثبيت»).")
        if (alternative.isNotBlank()) append("\nبديل فوري متاح الآن: $alternative")
    }

    const val RECOMMENDED_TOOLS_HINT =
        "ffmpeg للتحويل والضغط واستخراج الصوت، وyt-dlp لتنزيل يوتيوب."

    val RECOMMENDED_TOOLS: List<Pair<String, String>> = listOf(
        "ffmpeg" to "ضغط/تحويل الفيديو واستخراج الصوت وتحويله",
        "yt-dlp" to "تنزيل فيديو/صوت يوتيوب وروابط الوسائط المستضافة"
    )

    private val AUDIO_BITRATES = listOf("64k", "128k", "192k", "256k", "320k")

    /** أفضل بت ريت مسموح، أو 192k افتراضاً. */
    fun normalizeBitrate(raw: String): String {
        val clean = raw.trim().lowercase()
        return if (clean in AUDIO_BITRATES) clean else "192k"
    }
}
