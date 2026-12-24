package com.lion.ai.tools

import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaRunner
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** تحويل الكلام إلى نص موقوت (VTT) عبر Whisper لدى مزود أضاف المستخدم مفتاحه (Groq ثم OpenAI). */
object MediaTranscribe {
    private const val MAX_BYTES = 25L * 1024 * 1024
    private val DIRECT = setOf("mp3", "m4a", "wav", "ogg", "flac", "mp4", "webm", "mpeg", "mpga")

    private class Service(val id: String, val url: String, val model: String)

    private val SERVICES = listOf(
        Service("groq", "https://api.groq.com/openai/v1/audio/transcriptions", "whisper-large-v3-turbo"),
        Service("openai", "https://api.openai.com/v1/audio/transcriptions", "whisper-1")
    )

    /** نتيجة التفريغ: نص VTT، أو سبب عدم توفره. */
    class Result(val vtt: String?, val error: String)

    fun toVtt(ctx: ToolContext, file: File): Result {
        val ready = SERVICES.filter {
            !ctx.prefs.getString("api_key_${it.id}", "").isNullOrBlank() &&
                com.lion.ai.agent.AutoProviderPool.allows(ctx.prefs, it.id)
        }
        if (ready.isEmpty()) return Result(null, "تفريغ الصوت يحتاج مفتاح Groq أو OpenAI")

        var temp: File? = null
        var input = file
        // استخراج صوت خفيف يصغّر الرفع ويقبل صيغ الفيديو كلها.
        if (ctx.allowWrite && (file.length() > MAX_BYTES || file.extension.lowercase() !in DIRECT)) {
            val out = File(MediaRunner.outputDir(ctx.context), "caption-stt-${System.currentTimeMillis()}.mp3")
            val cmd = "ffmpeg -y -hide_banner -loglevel error -i " + MediaOps.quote(file.absolutePath) +
                " -vn -ac 1 -ar 16000 -b:a 32k " + MediaOps.quote(out.absolutePath)
            val run = MediaRunner.run(ctx.context, cmd, MediaRunner.FFMPEG, 900)
            if (run.ok && out.length() > 0) {
                temp = out
                input = out
            }
        }
        try {
            if (input.length() > MAX_BYTES || input.extension.lowercase() !in DIRECT) {
                return Result(null, "الملف أكبر من 25MB أو صيغته غير مدعومة للتفريغ")
            }
            val errors = ArrayList<String>()
            for (service in ready) {
                val key = ctx.prefs.getString("api_key_${service.id}", "").orEmpty().trim()
                val attempt = runCatching { upload(service, key, input) }
                attempt.getOrNull()?.let { return Result(it, "") }
                errors.add("${service.id}: ${attempt.exceptionOrNull()?.message?.take(80) ?: "لا كلام"}")
            }
            return Result(null, errors.joinToString(" | "))
        } finally {
            temp?.delete()
        }
    }

    private fun upload(service: Service, key: String, file: File): String? {
        val boundary = "lion${System.currentTimeMillis()}"
        val conn = (URL(service.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 300_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        return try {
            conn.outputStream.use { os ->
                fun text(s: String) = os.write(s.toByteArray(Charsets.UTF_8))
                listOf("model" to service.model, "response_format" to "verbose_json").forEach { (name, value) ->
                    text("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
                }
                text("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; ")
                text("filename=\"audio.${file.extension.lowercase()}\"\r\n")
                text("Content-Type: application/octet-stream\r\n\r\n")
                file.inputStream().use { it.copyTo(os) }
                text("\r\n--$boundary--\r\n")
            }
            val code = conn.responseCode
            check(code in 200..299) { "HTTP $code" }
            vttFromVerbose(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    internal fun vttFromVerbose(body: String): String? {
        val segments = JSONObject(body).optJSONArray("segments") ?: return null
        val out = StringBuilder("WEBVTT\n")
        for (i in 0 until segments.length()) {
            val s = segments.optJSONObject(i) ?: continue
            val text = s.optString("text").trim()
            if (text.isEmpty()) continue
            out.append('\n').append(time(s.optDouble("start", 0.0))).append(" --> ")
                .append(time(s.optDouble("end", 0.0))).append('\n').append(text).append('\n')
        }
        return out.toString().takeIf { it.contains("-->") }
    }

    private fun time(seconds: Double): String {
        val ms = (seconds * 1000).toLong()
        return String.format(
            Locale.US, "%02d:%02d:%02d.%03d",
            ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000
        )
    }
}
