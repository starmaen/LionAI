package com.lion.ai.media

import java.net.HttpURLConnection
import java.net.URL

/**
 * استخراج رابط البث الحقيقي (m3u8 / mpd) من صفحة موقع بث.
 *
 * لماذا: عند طلب «بث مباشر لمباراة» يعيد site_search رابط صفحة المباراة في الموقع المضاف،
 * وكانت الصفحة تُفتح في متصفح داخلي — ملاحة وإعلانات بدل المباراة نفسها. هنا نجلب HTML
 * الصفحة ونستخرج رابط البث الفعلي ليُشغَّل في ExoPlayer داخل التطبيق، والمتصفح الداخلي
 * يصير احتياطاً فقط عند فشل الاستخراج.
 *
 * طبقتان:
 *  - [pick]/[candidates]/[iframes]: منطق نقي على نص HTML — يُختبر على JVM في CI.
 *  - [extract]: جلب شبكة (الصفحة ثم صفحات iframe إن لزم) — يُستدعى من Dispatchers.IO.
 */
object StreamExtract {

    /** روابط البث المطلقة (أو بروتوكول-نسبية //) داخل النص، حتى نهاية الاقتباس/الوسم. */
    private val ABSOLUTE = Regex(
        """(?:https?:)?//[^"'\\\s<>]+?\.(?:m3u8|mpd)(?:\?[^"'\\\s<>]*)?""",
        RegexOption.IGNORE_CASE
    )

    /** روابط نسبية داخل الموقع تنتهي بامتداد بث، بين علامتي اقتباس. */
    private val RELATIVE = Regex(
        """(?<=["'])/\S+?\.(?:m3u8|mpd)(?:\?\S+?)?(?=["'])""",
        RegexOption.IGNORE_CASE
    )

    /** iframe داخلية قد تحوي مشغّل البث الفعلي (تُجلب كطبقة ثانية في [extract]). */
    private val IFRAME = Regex(
        """<iframe[^>]+?src\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE
    )

    /** ملفات فيديو مباشرة (احتياط لما لا يبث HLS/DASH أصلاً). */
    private val DIRECT_VIDEO = Regex(
        """(?:https?:)?//[^"'\\\s<>]+?\.(?:mp4|webm)(?:\?[^"'\\\s<>]*)?""",
        RegexOption.IGNORE_CASE
    )

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /**
     * يفكّ التهريب الشائع لروابط البث داخل سكربتات الصفحات (LION-LIVE-EXTRACT-2):
     * `https:\/\/cdn.example.com\/live\/a.m3u8` في JavaScript تُكتب `\/` و`\u002F` أحياناً،
     * وبلا فكّها تفلت كل روابط البث من المسح فتذهب الصفحة للمتصفح بدل البث الحيّ.
     * فكّ `\/` آمن هنا لأننا نمسح الروابط فقط ولا نعيد HTML للمستخدم.
     */
    internal fun unescapeJs(html: String): String =
        html.replace("\\u002F", "/").replace("\\u002f", "/").replace("\\/", "/")

    /**
     * كل روابط البث المرشّحة في الصفحة: مطلقة ثم نسبية (تحلّ على مضيف الصفحة) ثم ملفات
     * مباشرة — بترتيب الظهور وبلا تكرار. الرابط غير الصالح يُسقَط.
     * يُمسح نص الصفحة بعد فكّ تهريب JavaScript ([unescapeJs]) كي لا تفلت روابط البث المكتوبة
     * داخل السكربتات بصيغة `\/`.
     */
    fun candidates(pageUrl: String, html: String): List<String> {
        val text = unescapeJs(html)
        val out = LinkedHashSet<String>()
        ABSOLUTE.findAll(text).forEach { out += normalize(it.value, pageUrl) }
        RELATIVE.findAll(text).forEach { out += normalize(it.value, pageUrl) }
        DIRECT_VIDEO.findAll(text).forEach { out += normalize(it.value, pageUrl) }
        return out.filter { it.startsWith("http") }.take(24).toList()
    }

    /** أفضل مرشّح: HLS/DASH أولاً (بث حي)، ثم مضيف الصفحة نفسه، ثم مؤشرات «لايف/ستريم». */
    fun pick(pageUrl: String, html: String): String? =
        candidates(pageUrl, html).maxByOrNull { score(pageUrl, it) }

    /** صفحات iframe الداخلية المرشّحة لجلبها كطبقة ثانية (سطران كحد أقصى حفاظاً على الزمن). */
    fun iframes(pageUrl: String, html: String): List<String> =
        IFRAME.findAll(html).map { normalize(it.groupValues[1], pageUrl) }
            .filter { it.startsWith("http") }
            .distinct().take(2).toList()

    private fun score(pageUrl: String, link: String): Int {
        val lower = link.lowercase()
        val host = Regex("""https?://([^/]+)""").find(pageUrl)?.groupValues?.get(1)?.lowercase().orEmpty()
        var s = 0
        if (lower.contains(".m3u8") || lower.contains(".mpd")) s += 3
        if (lower.contains(".mp4") || lower.contains(".webm")) s += 1
        if (host.isNotBlank() && lower.contains(host)) s += 1
        if (lower.contains("/live") || lower.contains("stream") || lower.contains("playlist")) s += 1
        return s
    }

    /**
     * يجلب الصفحة ويستخرج أفضل رابط بث. إن لم يجد شيئاً يجرّب صفحات iframe الداخلية
     * (مصادر البث الشائعة تضع المشغّل في إطار مستقل). يُستدعى من Dispatchers.IO.
     */
    fun extract(pageUrl: String, timeoutMs: Int = 12_000): String? {
        val html = fetch(pageUrl, timeoutMs) ?: return null
        pick(pageUrl, html)?.let { return it }
        iframes(pageUrl, html).forEach { frame ->
            val inner = fetch(frame, timeoutMs) ?: return@forEach
            pick(frame, inner)?.let { return it }
        }
        return null
    }

    private fun normalize(link: String, pageUrl: String): String {
        val full = when {
            link.startsWith("http") -> link
            link.startsWith("//") -> "https:" + link
            else -> (Regex("""https?://[^/]+""").find(pageUrl)?.value ?: "") + link
        }
        // إلغاء تهريب HTML (&amp;) الذي تتركه بعض الصفحات في روابطها.
        return full.replace("&amp;", "&")
    }

    private fun fetch(url: String, timeoutMs: Int): String? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        // Referer من مضيف الصفحة نفسه: خوادم البث كثيرة ترفض الطلب بلا مُحيل (403).
        conn.setRequestProperty("Referer", (Regex("""https?://[^/]+""").find(url)?.value ?: url) + "/")
        if (conn.responseCode !in 200..299) return@runCatching null
        val type = conn.contentType.orEmpty().lowercase()
        if (type.isNotBlank() && !type.contains("html") && !type.contains("text") &&
            !type.contains("javascript") && !type.contains("json")
        ) return@runCatching null
        conn.inputStream.use { input ->
            java.io.BufferedReader(java.io.InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                reader.readText()
            }
        }
    }.getOrNull()
}
