package com.lion.ai.media

import com.lion.ai.data.ContextHolder
import com.lion.ai.tools.ShellTools
import java.net.URLEncoder

/**
 * ساوند كلاود خياراً ثانياً بعد يوتيوب. البحث بـ yt-dlp إن كان مثبّتاً (لا يُثبَّت أثناء الرد)،
 * وإلا يبقى رابط البحث في الرد.
 */
object SoundCloudSearch {
    fun searchUrl(query: String): String =
        "https://soundcloud.com/search/sounds?q=" + URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")

    internal fun command(query: String): String =
        "yt-dlp --flat-playlist --no-warnings --print '%(webpage_url)s|%(title)s' " + MediaOps.quote("scsearch3:$query")

    internal fun parse(output: String): List<MediaAutoBlock.Pick> =
        output.lineSequence().mapNotNull { line ->
            val url = line.substringBefore('|').trim()
            if (!url.startsWith("https://soundcloud.com/")) return@mapNotNull null
            val title = line.substringAfter('|', "").trim().takeIf { it.isNotBlank() && it != "NA" }
                ?: url.substringAfterLast('/').replace('-', ' ')
            MediaAutoBlock.Pick("☁️ $title", url, false)
        }.toList()

    fun search(query: String): List<MediaAutoBlock.Pick> {
        val context = runCatching { ContextHolder.require() }.getOrNull() ?: return emptyList()
        if (query.isBlank()) return emptyList()
        return runCatching {
            if (!MediaRunner.has(context, MediaRunner.YTDLP)) return emptyList()
            parse(ShellTools.exec(context, command(query), 9).output)
        }.getOrDefault(emptyList())
    }
}
