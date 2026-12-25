package com.lion.ai.media

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** مصدر ثانٍ للأغاني بجانب يوتيوب: مقاطع معاينة رسمية (30 ثانية) من فهرس iTunes، بلا مفتاح. */
object SongPreviews {
    private val SONG = Regex("اغني|أغني|اغاني|أغاني|موسيق|\\bsong\\b|\\bmusic\\b", RegexOption.IGNORE_CASE)
    private val FILLER = Regex(
        "(?<![\\p{L}])(?:شغل|شغّل|اريد|أريد|بدي|هات|اسمعني|اسمع|لي|اغنية|أغنية|اغنيه|اغاني|أغاني|موسيقى|song|music|play)(?![\\p{L}])",
        RegexOption.IGNORE_CASE
    )

    fun wants(prompt: String): Boolean = SONG.containsMatchIn(prompt)

    internal fun term(query: String): String =
        query.replace(FILLER, " ").replace(Regex("\\s+"), " ").trim()

    internal fun parse(body: String): List<MediaAutoBlock.Pick> {
        val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val item = results.optJSONObject(i) ?: return@mapNotNull null
            val url = item.optString("previewUrl")
            if (!url.startsWith("https://")) return@mapNotNull null
            val title = item.optString("trackName") + " — " + item.optString("artistName")
            MediaAutoBlock.Pick("$title (مقطع 30 ثانية)", url, false)
        }
    }

    fun search(query: String): List<MediaAutoBlock.Pick> {
        val term = term(query).ifBlank { return emptyList() }
        return runCatching {
            val url = "https://itunes.apple.com/search?media=music&entity=song&limit=3&term=" +
                URLEncoder.encode(term, "UTF-8")
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 6_000
            conn.readTimeout = 6_000
            try {
                parse(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }
}
