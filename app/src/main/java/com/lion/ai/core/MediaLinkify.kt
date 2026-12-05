package com.lion.ai.core

import com.lion.ai.media.MediaLinks

/**
 * يحوّل روابط الوسائط التي يكتبها المزود بصيغ غير قياسية إلى صيغ العرض التي يرسمها الشات:
 * `[نص](رابط.jpg)` و`<img src>` وروابط مجردة وسط نص أو في بند قائمة وروابط CDN بلا امتداد.
 * قبل هذا كانت تظهر «روابط للتنزيل» لا صوراً، لأن المعالج القديم يقبل فقط رابطاً بامتداد في سطر وحده.
 * لا يلمس كتل الكود (```). التحويل idempotent: `![](url)` الموجودة لا تُعاد معالجتها.
 */
internal object MediaLinkify {
    private const val IMG = "png|jpe?g|gif|webp|avif|heic|heif|bmp"
    private const val VID = "mp4|webm|m4v|mov|mkv|m3u8|mpd|ts"
    private const val AUD = "mp3|m4a|aac|ogg|oga|opus|wav|flac|weba"

    /** مضيفات صور معروفة تُقدّم صوراً بلا امتداد في المسار. */
    private val IMAGE_HOSTS = Regex(
        "^https?://(?:[\\w-]+\\.)*(?:i\\.guim\\.co\\.uk|ichef\\.bbci\\.co\\.uk|images\\.unsplash\\.com|upload\\.wikimedia\\.org|" +
            "pbs\\.twimg\\.com|i\\.ytimg\\.com|img\\.youtube\\.com|i\\.imgur\\.com|images\\.pexels\\.com|cdn\\.pixabay\\.com|" +
            "i\\.redd\\.it|s\\.yimg\\.com|media\\.gettyimages\\.com|static\\.dw\\.com|images\\.ctfassets\\.net|" +
            "fbcdn\\.net|googleusercontent\\.com|gstatic\\.com)/",
        RegexOption.IGNORE_CASE
    )
    private val FORMAT_PARAM = Regex("[?&](?:format|fm|f|output)=(?:jpe?g|png|webp|avif)\\b", RegexOption.IGNORE_CASE)

    fun kindOf(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase()
        return when {
            Regex("^($IMG)$").matches(ext) -> "image"
            Regex("^($VID)$").matches(ext) -> "video"
            Regex("^($AUD)$").matches(ext) -> "audio"
            FORMAT_PARAM.containsMatchIn(url) -> "image"
            IMAGE_HOSTS.containsMatchIn(url) -> "image"
            else -> null
        }
    }

    /** مناطق محمية لا تُحوَّل: كتل الكود وعلامات [[VIDEO:..]] و[[MEDIA:..]] و[[AUDIO:..]] و[[FILE:..]] الجاهزة. */
    private val FENCE = Regex("```[\\s\\S]*?```|\\[\\[[A-Z]+:[^\\]]*\\]\\]")
    private val MD_LINK = Regex("(?<!!)\\[([^\\]\\n]*)\\]\\((https?://(?:[^()\\s]|\\([^()\\s]*\\))+)\\)")
    private val IMG_TAG = Regex("<img\\b[^>]*?\\bsrc=[\"'](https?://[^\"']+)[\"'][^>]*>", RegexOption.IGNORE_CASE)
    private val BARE_URL = Regex("(?<![(\\[\\]\"'=<>/])(https?://[^\\s<>()\\[\\]\"']+)")
    private const val TRAILING = ".,;:!?،؛؟»)"

    private fun embed(url: String, alt: String, kind: String): String = when (kind) {
        "audio" -> "\n" + MediaLinks.marker(url) + "\n"
        else -> "\n![" + alt.replace(']', ')').replace('\n', ' ') + "](" + url + ")\n"
    }

    private fun process(chunk: String): String {
        var s = IMG_TAG.replace(chunk) { embed(it.groupValues[1], "", "image") }
        s = MD_LINK.replace(s) { m ->
            val text = m.groupValues[1]
            val url = m.groupValues[2]
            val kind = kindOf(url)
            if (kind != null) embed(url, text, kind) else m.value
        }
        s = BARE_URL.replace(s) { m ->
            var url = m.groupValues[1]
            var tail = ""
            while (url.isNotEmpty() && url.last() in TRAILING) {
                tail = url.last() + tail
                url = url.dropLast(1)
            }
            val kind = kindOf(url)
            // الصوت المجرد داخل جملة يُترك رابطاً («حمّل الملف … من الرابط»)؛ الصور والفيديو تُعرض دائماً.
            if (kind != null && kind != "audio") embed(url, "", kind) + tail else m.value
        }
        return s
    }

    fun apply(text: String): String {
        if (!text.contains("http", ignoreCase = true)) return text
        val out = StringBuilder(text.length + 32)
        var cursor = 0
        for (m in FENCE.findAll(text)) {
            out.append(process(text.substring(cursor, m.range.first))).append(m.value)
            cursor = m.range.last + 1
        }
        out.append(process(text.substring(cursor)))
        return out.toString()
    }
}
