package com.lion.ai.tools

import com.lion.ai.data.FileDelivery
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * أداة `image_generate`: توليد صورة من وصف نصي بخدمة مجانية بلا مفتاح، وحفظها في <workspace>/media
 * وإعادة علامة [[FILE:..]] فتُعرض في الدردشة بطاقة صورة (تكبير + تنزيل + مشاركة).
 * لا تُذكر أسماء المزودات في أي نتيجة. توليد الفيديو غير متاح: لا توجد خدمة مجانية بلا مفتاح موثوقة له.
 */
object MediaGen {
    private const val MAX_BYTES = 12L * 1024 * 1024
    private const val MAX_PROMPT = 600

    /** الامتداد الحقيقي من أول بايتات الملف (JPEG/PNG/WebP) أو null إن لم يكن صورة. */
    fun sniffExtension(b: ByteArray): String? = when {
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg"
        b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() &&
            b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte() -> "png"
        b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
        else -> null
    }

    fun requestUrl(prompt: String, width: Int, height: Int, seed: Int): String {
        val encoded = URLEncoder.encode(prompt.take(MAX_PROMPT), "UTF-8").replace("+", "%20")
        return "https://image.pollinations.ai/prompt/$encoded?width=$width&height=$height&seed=$seed&nologo=true&model=flux"
    }

    fun clampSide(value: Int): Int = value.coerceIn(256, 1536)

    /** توليد بلا مفتاح (المسار المجاني القديم). يعيد بايتات الصورة. حاجب: من خيط الأدوات. */
    internal fun fetchKeyless(prompt: String, width: Int, height: Int, seed: Int): ByteArray {
        val conn = (URL(requestUrl(prompt, width, height, seed)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 90_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "LionAI/1.0")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("تعذر توليد الصورة (HTTP $code). جرّب وصفاً أقصر أو أعد المحاولة بعد قليل.")
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) throw IllegalStateException("الصورة الناتجة أكبر من الحد المسموح.")
                }
            }
            out.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    /** يحفظ بايتات صورة صالحة في media/ ويعيد الملف (الامتداد من المحتوى لا من الاسم). */
    internal fun saveImageFile(ctx: ToolContext, bytes: ByteArray, prefix: String = "gen"): File {
        val ext = sniffExtension(bytes)
            ?: throw IllegalStateException("الاستجابة ليست صورة صالحة. أعد المحاولة بوصف مختلف.")
        val dir = File(FileTools.root(ctx.context).toString(), "media").apply { mkdirs() }
        val file = File(dir, "$prefix-${System.currentTimeMillis()}.$ext")
        file.writeBytes(bytes)
        return file
    }

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun generateImage(ctx: ToolContext, args: JSONObject): String {
        val prompt = args.optString("prompt").trim()
        require(prompt.isNotEmpty()) { "حدّد prompt: وصفاً للصورة المطلوبة" }
        val width = clampSide(args.optInt("width", 1024))
        val height = clampSide(args.optInt("height", 1024))
        val seed = if (args.has("seed") && args.optInt("seed", 0) != 0) args.optInt("seed") else (System.currentTimeMillis() % 1_000_000).toInt()

        val bytes = fetchKeyless(prompt, width, height, seed)
        val file = saveImageFile(ctx, bytes)
        val relative = FileTools.relative(ctx.context, file)
        return "✅ وُلِّدت الصورة ($width×$height) وحُفظت في $relative\n![صورة]($relative)\n" + FileDelivery.marker(relative)
    }
}
