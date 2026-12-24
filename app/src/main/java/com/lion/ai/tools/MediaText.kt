package com.lion.ai.tools

import com.lion.ai.media.MediaOps

/**
 * أدوات نصية للوسائط (نقية بلا أندرويد، تُختبر على JVM):
 * قراءة ملفات الترجمة SRT/VTT وإعادة بنائها، التحقق من بقاء الأوقات كما هي بعد الترجمة،
 * تحويلها إلى نص عادي للتلخيص، وأمر دمج الدبلجة الصوتية مع الفيديو.
 */
object MediaText {
    data class Cue(val timing: String, val text: String)

    private val TIMING = Regex("-->")

    fun isSubtitlePath(path: String): Boolean {
        val ext = path.substringBefore('?').substringAfterLast('.', "").lowercase()
        return ext == "srt" || ext == "vtt"
    }

    fun isTextSourcePath(path: String): Boolean {
        val ext = path.substringBefore('?').substringAfterLast('.', "").lowercase()
        return ext == "srt" || ext == "vtt" || ext == "txt" || ext == "md"
    }

    /** يحلّل SRT أو VTT إلى مكوّنات (سطر الوقت + نص المكوّن متعدد الأسطر). */
    fun parse(text: String): List<Cue> {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n').removePrefix("\uFEFF")
        val lines = clean.split('\n')
        val cues = ArrayList<Cue>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (TIMING.containsMatchIn(line)) {
                val timing = line
                i++
                val body = StringBuilder()
                while (i < lines.size && lines[i].isNotBlank() && !TIMING.containsMatchIn(lines[i])) {
                    if (body.isNotEmpty()) body.append('\n')
                    body.append(lines[i].trim())
                    i++
                }
                cues += Cue(timing, body.toString())
            } else {
                i++
            }
        }
        return cues
    }

    /** أسطر التوقيت فقط (للتحقق أن الترجمة لم تغيّر الأوقات). */
    fun timingLines(text: String): List<String> =
        text.replace("\r\n", "\n").lines().map { it.trim() }.filter { TIMING.containsMatchIn(it) }

    /** هل أبقت الترجمة كل أسطر التوقيت مطابقة للأصل؟ */
    fun sameTiming(original: String, translated: String): Boolean {
        val a = timingLines(original)
        return a.isNotEmpty() && a == timingLines(translated)
    }

    /** نص المكوّنات بلا أرقام أو أوقات (للتلخيص أو للدبلجة الصوتية). */
    fun plainText(text: String): String {
        val cues = parse(text)
        return if (cues.isEmpty()) text.trim()
        else cues.joinToString("\n") { it.text }.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** إعادة بناء ملف ترجمة من الرد المترجم (يُحفظ كما هو بعد تنظيف الأغلفة). */
    fun cleanReply(raw: String): String {
        var s = raw.trim()
        if (s.startsWith("```")) {
            val firstNl = s.indexOf('\n')
            s = if (firstNl >= 0) s.substring(firstNl + 1) else s.removePrefix("```")
            s = s.trimEnd().removeSuffix("```").trimEnd()
        }
        return s.replace("\r\n", "\n").trim()
    }

    /** أمر ffmpeg: يأخذ فيديو أصلياً وصوت دبلجة فينتج فيديو بمسار صوتي جديد (بلا إعادة ترميز الفيديو). */
    fun dubMuxCommand(video: String, audio: String, output: String): String =
        listOf(
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-i", MediaOps.quote(video), "-i", MediaOps.quote(audio),
            "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-c:a", "aac", "-shortest",
            MediaOps.quote(output)
        ).joinToString(" ")
}
