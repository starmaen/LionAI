package com.lion.ai.web
import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.webkit.CookieManager
import com.lion.ai.data.ContextHolder
import com.lion.ai.data.FileDelivery
import com.lion.ai.data.ImageAttachment
import com.lion.ai.media.MediaPaths
import com.lion.ai.data.UserWebSites
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.ProviderInfo
import com.lion.ai.providers.providerEnabled
import com.lion.ai.providers.providerInfo
import com.lion.ai.tools.FileTools
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** صفحات الوسائط (صور/فيديو/صوت) كمزودات محادثة: الجسر يكتب الوصف ويلتقط الملف الناتج لا النص. */
object MediaPages {
    /** بادئة رد الجسر حين يكون الناتج قائمة وسائط (تطابق web-session.js). */
    const val PREFIX = "__LION_MEDIA__"
    private const val MAX_BYTES = 40L * 1024 * 1024
    private const val MAX_UPLOAD_BASE64 = 6_000_000
    private const val MAX_UPLOAD_BYTES = 4_500_000L

    data class Item(val kind: String, val url: String)

    fun isPage(info: ProviderInfo): Boolean = info.group == ProviderGroup.MEDIA && info.webviewUrl != null

    fun isMediaPage(id: String): Boolean = PROVIDERS.any { it.id == id && isPage(it) }

    fun parse(reply: String): List<Item> {
        if (!reply.startsWith(PREFIX)) return emptyList()
        return runCatching {
            val array = JSONArray(reply.removePrefix(PREFIX))
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url")
                if (url.startsWith("https://") || url.startsWith("data:")) Item(o.optString("kind", "image"), url) else null
            }
        }.getOrDefault(emptyList())
    }

    /** علامة العرض في الدردشة: صورة بصيغة Markdown، والفيديو/الصوت بعلامتيهما. */
    fun marker(kind: String, ref: String): String = when (kind) {
        "video" -> "[[VIDEO:$ref]]"
        "audio" -> "[[AUDIO:$ref]]"
        else -> "![نتيجة]($ref)"
    }

    fun extension(mime: String, kind: String): String = when (mime.lowercase().substringBefore(';').trim()) {
        "image/png" -> "png"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/ogg" -> "ogg"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        else -> if (kind == "video") "mp4" else if (kind == "audio") "mp3" else "png"
    }

    /** المرفقات التي تُرفع للصفحة: الصور، وملفات الصوت/الفيديو الصغيرة من مساحة العمل. */
    fun uploads(context: Context, image: ImageAttachment?, paths: List<String>): List<WebSessionTransport.WebFile> {
        val images = image?.all()?.take(10)?.map { WebSessionTransport.WebFile(it.name, it.mime, it.base64) }.orEmpty()
        return images + paths.map { path ->
            val resolved = MediaPaths.resolve(context, path)
            require(resolved.startsWith("file://")) { "لا يمكن رفع هذا المرفق للصفحة: $path" }
            val file = File(resolved.removePrefix("file://"))
            require(file.length() <= MAX_UPLOAD_BYTES) { "الملف أكبر من حد الرفع الآلي (4.5MB): ${file.name}" }
            WebSessionTransport.WebFile(
                file.name, FileDelivery.mime(file.name), Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
            )
        }
    }

    /** يرسل الوصف (ومعه ملفات التعديل) إلى الصفحة ويعيد علامات العرض. حاجب: من خيط خلفي. */
    fun run(
        prefs: SharedPreferences, id: String, prompt: String,
        files: List<WebSessionTransport.WebFile> = emptyList(), chatId: String = "", timeoutMs: Int = 0
    ): String {
        if (!providerEnabled(prefs, id)) return "⚠️ صفحة الوسائط معطّلة؛ فعّلها من نافذة «ميديا»."
        if (files.sumOf { it.base64.length } > MAX_UPLOAD_BASE64) {
            return "⚠️ الملف أكبر من حد الرفع الآلي (نحو 4.5MB). صغّره أو ارفعه يدوياً بزر «فتح»."
        }
        UserWebSites.setBridgeEnabled(prefs, id, true)
        val floor = if (providerInfo(id).category == "image") 180_000L else 360_000L
        val timeout = maxOf(timeoutMs.toLong(), WebChatRuntime.timeoutMs(prefs, id), floor).toInt()
        val reply = WebSessionTransport.exchange(id, prompt.trim(), timeout, chatId = chatId, files = files)
        prefs.edit().putBoolean("web_session_verified_$id", reply.success).apply()
        if (!reply.success) return if (reply.text.startsWith("⚠️")) reply.text else "⚠️ ${reply.text}"
        val items = parse(reply.text)
        if (items.isEmpty()) return "⚠️ لم تُلتقط أي وسائط من الصفحة؛ افتحها بزر «فتح» للتأكد من النتيجة."
        return items.joinToString("\n") { marker(it.kind, save(it)) }
    }

    /** يحفظ الناتج في media/؛ عند تعذّر التنزيل يبقى الرابط الأصلي كما هو. */
    private fun save(item: Item): String = runCatching {
        val root = FileTools.root(ContextHolder.require()).toString()
        val dir = File(root, "media").apply { mkdirs() }
        val stamp = "page-${System.currentTimeMillis()}-${Integer.toHexString(item.url.hashCode())}"
        val file: File
        if (item.url.startsWith("data:")) {
            val mime = item.url.substringAfter("data:").substringBefore(',').substringBefore(';')
            file = File(dir, "$stamp.${extension(mime, item.kind)}")
            file.writeBytes(Base64.decode(item.url.substringAfter(','), Base64.DEFAULT))
        } else {
            val conn = URL(item.url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 20_000
                conn.readTimeout = 90_000
                CookieManager.getInstance().getCookie(item.url)?.let { conn.setRequestProperty("Cookie", it) }
                require(conn.responseCode in 200..299)
                val mime = conn.contentType.orEmpty()
                require(!mime.startsWith("text/"))
                require(conn.contentLengthLong <= MAX_BYTES)
                file = File(dir, "$stamp.${extension(mime, item.kind)}")
                var total = 0L
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) { file.delete(); error("too large") }
                            out.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        "file://" + file.absolutePath
    }.getOrDefault(item.url)

    /** فحص بلا توليد (لا يستهلك الحصة): يحمّل الصفحة ويتأكد من ظهور حقل الوصف. */
    fun check(prefs: SharedPreferences, id: String): String {
        val name = providerInfo(id).shortName
        UserWebSites.setBridgeEnabled(prefs, id, true)
        prefs.edit().remove("web_session_dom_$id").apply()
        WebSessionTransport.inspect(id)
        val until = System.currentTimeMillis() + 45_000L
        while (System.currentTimeMillis() < until) {
            val raw = prefs.getString("web_session_dom_$id", "").orEmpty()
            if (raw.isNotBlank()) {
                val inputs = runCatching { JSONObject(raw).optJSONArray("inputs")?.length() ?: 0 }.getOrDefault(0)
                prefs.edit().putBoolean("web_session_verified_$id", inputs > 0).apply()
                return if (inputs > 0) "✅ $name: الصفحة جاهزة وحقل الوصف ظاهر (لم يُرسل شيء)."
                else "❌ $name: لم يظهر حقل الوصف؛ افتح الصفحة وسجّل الدخول أو أكمل التحقق."
            }
            Thread.sleep(500)
        }
        return "❌ $name: لم يكتمل الفحص (الجلسة مشغولة أو الصفحة لم تُحمّل)."
    }

    /** الصفحات التي ربطها المستخدم فعلاً (اختارها أو فحصها)، الموثّقة أولاً. */
    fun linked(prefs: SharedPreferences, kind: String = ""): List<ProviderInfo> =
        PROVIDERS.filter {
            isPage(it) && providerEnabled(prefs, it.id) && prefs.getBoolean("web_chat_enabled_${it.id}", false) &&
                (kind.isBlank() || it.category == kind)
        }.sortedByDescending { prefs.getBoolean("web_session_verified_${it.id}", false) }
}
