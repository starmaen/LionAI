package com.lion.ai.media

/** خطة استخراج بث يوتيوب عبر yt-dlp — منطق نقي يُختبر على JVM. */
object YouTubeStreams {

    /** المدمجة أولاً، ثم صورة وصوت منفصلان يدمجهما المشغّل (الغالب في يوتيوب اليوم)؛ البث المباشر يأتي HLS فلا نشترط بروتوكول http. */
    const val FORMAT = "b[height<=720]/bv*[height<=720]+ba/b/18"

    /** يوتيوب يفرض تحديات جافاسكربت: بدون مشغّل JS وسكربت الحل لا تبقى أي صيغة. */
    private const val SOLVER = "--js-runtimes node --remote-components ejs:github "

    /** بالترتيب؛ الأخيرة بلا خيارات جديدة لنسخ yt-dlp القديمة التي ترفضها. */
    val ATTEMPTS: List<String> = listOf(
        SOLVER,
        SOLVER + "--extractor-args youtube:player_client=web_safari,android_vr,tv ",
        // عميل لا يحتاج فك تحديات جافاسكربت: ينجو إن تعذّر Node أو سكربت الحل.
        "--extractor-args youtube:player_client=android_vr ",
        ""
    )

    fun command(extra: String, quotedUrl: String): String =
        "yt-dlp -g --no-warnings --no-playlist --no-progress -f '$FORMAT' " + extra + quotedUrl

    /** رابط واحد، أو رابطان بسطرين (صورة ثم صوت) حين تكون الصيغة منفصلة. */
    fun pickUrl(output: String): String? =
        output.lineSequence().map { it.trim() }.filter { it.startsWith("http") }.take(2)
            .joinToString("\n").ifEmpty { null }

    fun isHls(url: String): Boolean =
        url.substringBefore('?').contains(".m3u8") || url.contains("/manifest/hls")

    fun isDash(url: String): Boolean =
        url.substringBefore('?').contains(".mpd") || url.contains("/manifest/dash")
}
