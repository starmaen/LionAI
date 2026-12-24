package com.lion.ai.tools

import android.util.Base64
import com.lion.ai.data.FileDelivery
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * أداة `image_ai`: توليد الصور وتعديلها ودمج عدة صور بالذكاء الاصطناعي بنموذج مفتوح المصدر
 * (FLUX.2 klein 4B، رخصة Apache-2.0): نص→صورة، صورة+نص (تغيير خلفية/عناصر/تفاصيل)،
 * وعدة صور+نص (دمج عناصر أو نقل أسلوب فني). النتيجة في media/ والأصل لا يتغيّر.
 *
 * التوليد بلا مفتاح يستخدم المسار المجاني القديم (MediaGen)؛
 * التعديل والدمج يحتاجان مفتاح مجاني يُحفظ في api_key_pollinations.
 */
object ImageAI {
    internal const val GENERATE_URL = "https://gen.pollinations.ai/v1/images/generations"
    internal const val EDIT_URL = "https://gen.pollinations.ai/v1/images/edits"
    internal const val MODEL = "black-forest-labs/flux.2-klein-4b"
    internal const val KEY_NAME = "api_key_pollinations"
    internal const val MAX_IMAGES = 8
    internal const val MAX_FILE_BYTES = 20L * 1024 * 1024
    private const val MAX_RESPONSE_BYTES = 40 * 1024 * 1024
    private const val MAX_PROMPT = 4000

    internal data class Entry(val kind: String, val mime: String, val value: String)

    internal fun apiKey(ctx: ToolContext): String =
        (ctx.prefs.getString(KEY_NAME, "") ?: "").trim()

    /** المسارات المرجعية: path أو image (صورة واحدة) وimages (قائمة) بلا تكرار. */
    internal fun imagePaths(args: JSONObject): List<String> {
        val out = LinkedHashSet<String>()
        args.optString("path").trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
        args.optString("image").trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
        args.optJSONArray("images")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
            }
        }
        return out.toList()
    }

    internal fun mimeOf(ext: String): String = when (ext.lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    /** يقرأ استجابة OpenAI للصور: b64_json أو url. */
    internal fun parseResponse(body: String): List<Entry> {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Entry>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val b64 = item.optString("b64_json").trim()
            val url = item.optString("url").trim()
            when {
                b64.isNotEmpty() -> out.add(Entry("b64", item.optString("mime_type").ifBlank { "image/png" }, b64))
                url.startsWith("https://") || url.startsWith("http://") -> out.add(Entry("url", "", url))
            }
        }
        return out
    }

    internal fun errorOf(body: String): String {
        val parsed = runCatching {
            val j = JSONObject(body)
            j.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: j.optString("message").takeIf { it.isNotBlank() }
                ?: j.optString("error").takeIf { it.isNotBlank() }
        }.getOrNull()
        return (parsed ?: body.trim()).take(240)
    }

    /** جسم multipart/form-data لواجهة التعديل: حقول نصية + صورة مرجعية لكل ملف. */
    internal fun buildMultipart(
        boundary: String,
        prompt: String,
        model: String,
        size: String,
        images: List<ByteArray>
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun text(name: String, value: String) {
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
            out.write(value.toByteArray(Charsets.UTF_8))
            out.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        text("prompt", prompt)
        text("model", model)
        if (size.isNotBlank()) text("size", size)
        images.forEachIndexed { i, bytes ->
            val ext = MediaGen.sniffExtension(bytes) ?: "jpg"
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"image\"; filename=\"ref$i.$ext\"\r\n".toByteArray(Charsets.UTF_8))
            out.write("Content-Type: ${mimeOf(ext)}\r\n\r\n".toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        out.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) throw IllegalStateException("استجابة الخدمة أكبر من الحد المسموح.")
        }
        return out.toByteArray()
    }

    private fun post(url: String, key: String, contentType: String, body: ByteArray): Pair<Int, ByteArray> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 180_000
            doOutput = true
            instanceFollowRedirects = true
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "LionAI/1.0")
        }
        return try {
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val data = stream?.use { readLimited(it, MAX_RESPONSE_BYTES) } ?: ByteArray(0)
            code to data
        } finally {
            conn.disconnect()
        }
    }

    private fun download(key: String, url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("User-Agent", "LionAI/1.0")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("تعذر تنزيل الصورة الناتجة (HTTP $code).")
            conn.inputStream.use { readLimited(it, MAX_RESPONSE_BYTES) }
        } finally {
            conn.disconnect()
        }
    }

    private fun bytesFromResponse(key: String, code: Int, data: ByteArray): ByteArray {
        val text = String(data, Charsets.UTF_8)
        if (code !in 200..299) {
            val hint = when (code) {
                401, 403 -> " المفتاح غير مقبول: تحقق من مفتاح Pollinations في الإعدادات ← المزودون ← Pollinations."
                402, 429 -> " الحصة المجانية انتهت أو الطلبات كثيرة: أعد المحاولة لاحقاً أو استخدم image_generate للتوليد."
                else -> ""
            }
            throw IllegalStateException("تعذر إتمام العملية (HTTP $code): ${errorOf(text)}.$hint")
        }
        val first = parseResponse(text).firstOrNull()
            ?: throw IllegalStateException("لم تعد الخدمة بصورة. أعد المحاولة بوصف مختلف.")
        val bytes = when (first.kind) {
            "url" -> download(key, first.value)
            else -> Base64.decode(first.value, Base64.DEFAULT)
        }
        MediaGen.sniffExtension(bytes)
            ?: throw IllegalStateException("الاستجابة ليست صورة صالحة. أعد المحاولة بوصف مختلف.")
        return bytes
    }

    private fun generateWithKey(prompt: String, width: Int, height: Int, seed: Int, key: String): ByteArray {
        val json = JSONObject()
            .put("model", MODEL)
            .put("prompt", prompt.take(MAX_PROMPT))
            .put("size", "${width}x$height")
            .put("seed", seed)
            .put("response_format", "b64_json")
        val (code, data) = post(GENERATE_URL, key, "application/json", json.toString().toByteArray(Charsets.UTF_8))
        return bytesFromResponse(key, code, data)
    }

    private fun editWithKey(ctx: ToolContext, paths: List<String>, prompt: String, width: Int, height: Int, key: String): ByteArray {
        val images = paths.map { path ->
            val file = AiTools.resolveWorkspace(ctx, path)
            require(file.isFile) { "غير موجود: $path" }
            require(file.length() <= MAX_FILE_BYTES) { "الصورة كبيرة جداً (${file.length() / 1024 / 1024}MB): $path — الحد 20MB لكل صورة" }
            val bytes = file.readBytes()
            val ext = MediaGen.sniffExtension(bytes)
            require(ext == "jpg" || ext == "png" || ext == "webp") {
                "صيغة غير مدعومة للتعديل بالذكاء الاصطناعي: $path — استخدم jpg أو png أو webp"
            }
            bytes
        }
        val boundary = "----LionAI" + java.util.UUID.randomUUID().toString().replace("-", "")
        val body = buildMultipart(boundary, prompt.take(MAX_PROMPT), MODEL, "${width}x$height", images)
        val (code, data) = post(EDIT_URL, key, "multipart/form-data; boundary=$boundary", body)
        return bytesFromResponse(key, code, data)
    }

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun run(ctx: ToolContext, args: JSONObject): String {
        val prompt = args.optString("prompt").trim()
        require(prompt.isNotEmpty()) { "حدّد prompt: وصف الصورة المطلوبة أو التعديل أو الدمج" }
        val width = MediaGen.clampSide(args.optInt("width", 1024))
        val height = MediaGen.clampSide(args.optInt("height", 1024))
        val seed = if (args.has("seed") && args.optInt("seed", 0) != 0) args.optInt("seed") else (System.currentTimeMillis() % 1_000_000).toInt()
        val paths = imagePaths(args)
        require(paths.size <= MAX_IMAGES) { "الحد الأقصى $MAX_IMAGES صور مرجعية في الطلب الواحد" }
        val key = apiKey(ctx)

        val bytes = when {
            paths.isEmpty() && key.isBlank() -> MediaGen.fetchKeyless(prompt, width, height, seed)
            paths.isEmpty() -> generateWithKey(prompt, width, height, seed, key)
            key.isBlank() -> throw IllegalStateException(
                "تعديل الصور ودمجها بالذكاء الاصطناعي يحتاج مفتاح Pollinations مجانياً: " +
                    "أضفه من الإعدادات ← المزودون ← Pollinations ثم أعد المحاولة. " +
                    "للتعديلات المحلية بلا إنترنت استخدم image_edit."
            )
            else -> editWithKey(ctx, paths, prompt, width, height, key)
        }
        val file = MediaGen.saveImageFile(ctx, bytes, "ai")
        val relative = FileTools.relative(ctx.context, file)
        val what = when {
            paths.isEmpty() -> "وُلِّدت الصورة"
            paths.size == 1 -> "عُدِّلت الصورة بالذكاء الاصطناعي"
            else -> "دُمجت ${paths.size} صور بالذكاء الاصطناعي"
        }
        return "✅ $what (${width}×${height}) وحُفظت في $relative\n" + FileDelivery.marker(relative)
    }
}
