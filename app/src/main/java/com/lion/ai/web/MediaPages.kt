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
import com.lion.ai.agent.Channel
import com.lion.ai.agent.Route
import com.lion.ai.agent.SmartRouter
import com.lion.ai.providers.LlmClient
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

    /** مفتاح مزود الوسائط: معرّف الصفحة المختارة لوضع الميديا، أو غير موجود = بلا صفحات الوسائط. */
    const val PREF = "media_provider"

    data class Item(val kind: String, val url: String)

    fun isPage(info: ProviderInfo): Boolean = info.group == ProviderGroup.MEDIA && info.webviewUrl != null

    fun isMediaPage(id: String): Boolean = PROVIDERS.any { it.id == id && isPage(it) }

    /** الصفحة المختارة كمزود لوضع الميديا (فارغ = الميديا تعمل بمزودك العادي مع يوتيوب والأدوات). */
    fun activeId(prefs: SharedPreferences): String {
        val id = (prefs.getString(PREF, "") ?: "").trim()
        if (id.isEmpty() || !isMediaPage(id) || !providerEnabled(prefs, id)) return ""
        return id
    }

    fun active(prefs: SharedPreferences): ProviderInfo? =
        activeId(prefs).takeIf { it.isNotBlank() }?.let { providerInfo(it) }

    /** تعيين الصفحة كمزود للميديا؛ تمرير null أو فراغ يعيد الميديا بلا صفحات وسائط. */
    fun setActive(prefs: SharedPreferences, id: String?) {
        if (id.isNullOrBlank() || !isMediaPage(id)) {
            prefs.edit().remove(PREF).apply()
            return
        }
        UserWebSites.setBridgeEnabled(prefs, id, true)
        prefs.edit().putString(PREF, id)
            .putBoolean("web_chat_enabled_$id", true)
            .putBoolean(WebChatRuntime.ENABLED, true)
            .apply()
        WebChatRuntime.load(prefs)
    }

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

    /** وصف اختبار صغير يُرسل فعلاً للصفحة أثناء الفحص (مثل اختبار صفحات الويب). */
    fun testPrompt(info: ProviderInfo): String = when (info.category) {
        "video" -> "a red ball rolling on a white table, simple short clip"
        "audio" -> "a single soft piano note"
        else -> "a red circle on a white background"
    }

    /**
     * فحص الصفحة بنفس طريقة صفحات الويب: أولاً تحميل الصفحة والتأكد من حقل الوصف (بلا توليد)،
     * ثم اختبار حقيقي بطلب صغير يتأكد أن الصفحة تُنتج وسائط فعلاً. النجاح يعني أن الملف وصل.
     */
    fun check(prefs: SharedPreferences, id: String, timeoutOverrideMs: Long? = null): String {
        val info = providerInfo(id)
        val name = info.shortName
        if (!providerEnabled(prefs, id)) {
            val msg = "❌ $name: الصفحة معطّلة؛ فعّلها أولاً."
            prefs.edit().putBoolean("web_session_verified_$id", false)
                .putString("web_session_status_$id", msg).apply()
            return msg
        }
        UserWebSites.setBridgeEnabled(prefs, id, true)
        prefs.edit().putBoolean("web_chat_enabled_$id", true)
            .remove("web_session_dom_$id")
            .putString("web_session_status_$id", "أفحص تحميل $name وحقل الوصف…").apply()
        // 1) فحص الصفحة بلا توليد (لا يستهلك الحصة)
        WebSessionTransport.inspect(id)
        val until = System.currentTimeMillis() + 30_000L
        var raw = ""
        while (System.currentTimeMillis() < until) {
            raw = prefs.getString("web_session_dom_$id", "").orEmpty()
            if (raw.isNotBlank()) break
            Thread.sleep(500)
        }
        if (raw.isBlank()) {
            val msg = "❌ $name: لم يكتمل فحص الصفحة (الجلسة مشغولة أو الصفحة لم تُحمّل)."
            prefs.edit().putBoolean("web_session_verified_$id", false)
                .putString("web_session_status_$id", msg).apply()
            return msg
        }
        val inputs = runCatching { JSONObject(raw).optJSONArray("inputs")?.length() ?: 0 }.getOrDefault(0)
        if (inputs <= 0) {
            val msg = "❌ $name: لم يظهر حقل الوصف؛ افتح الصفحة وسجّل الدخول أو أكمل التحقق."
            prefs.edit().putBoolean("web_session_verified_$id", false)
                .putString("web_session_status_$id", msg).apply()
            return msg
        }
        // 2) اختبار فعلي: طلب صغير حقيقي يتأكد أن الصفحة تعمل وتُنتج وسائط.
        prefs.edit().putString("web_session_status_$id", "أختبر $name بطلب صغير فعلي…").apply()
        WebChatRuntime.load(prefs)
        val floor = if (info.category == "image") 180_000L else 360_000L
        val timeout = maxOf(timeoutOverrideMs ?: 0L, WebChatRuntime.timeoutMs(prefs, id), floor)
        val started = System.currentTimeMillis()
        val reply = runCatching {
            LlmClient.ask(
                testPrompt(info), "", id, emptyList(),
                systemPrompt = "", readTimeoutMs = timeout.coerceAtMost(900_000L).toInt()
            )
        }.getOrElse { "⚠️ ${it.message ?: it.javaClass.simpleName}" }
        val ok = reply.contains("![نتيجة](") || reply.contains("[[VIDEO:") || reply.contains("[[AUDIO:")
        SmartRouter.record(Route(id, "web-session", Channel.WEB), ok, System.currentTimeMillis() - started)
        val msg = if (ok) "✅ $name: متصل — الاختبار الفعلي أنتج وسائط من الصفحة."
        else "❌ $name: فشل الاختبار الفعلي — " + reply.lineSequence().first().take(200)
        prefs.edit().putBoolean("web_session_verified_$id", ok)
            .putString("web_session_status_$id", msg).apply()
        return msg
    }

    /** الصفحات التي ربطها المستخدم فعلاً (اختارها أو فحصها)، الموثّقة أولاً. */
    fun linked(prefs: SharedPreferences, kind: String = ""): List<ProviderInfo> {
        val active = activeId(prefs)
        return PROVIDERS.filter {
            isPage(it) && providerEnabled(prefs, it.id) && prefs.getBoolean("web_chat_enabled_${it.id}", false) &&
                (kind.isBlank() || it.category == kind)
        }.sortedWith(
            compareByDescending<ProviderInfo> { it.id == active }
                .thenByDescending { prefs.getBoolean("web_session_verified_${it.id}", false) }
        )
    }
}
