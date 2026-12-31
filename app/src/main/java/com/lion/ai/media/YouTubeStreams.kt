package com.lion.ai.media

/** خطة استخراج بث يوتيوب عبر yt-dlp — منطق نقي يُختبر على JVM. */
object YouTubeStreams {

    /** المدمجة أولاً، ثم صورة وصوت منفصلان يدمجهما المشغّل (الغالب في يوتيوب اليوم)؛ البث المباشر يأتي HLS فلا نشترط بروتوكول http. */
    const val FORMAT = "b[height<=720]/bv*[height<=720]+ba/b/18"

    /** يوتيوب يفرض تحديات جافاسكربت: بدون مشغّل JS وسكربت الحل لا تبقى أي صيغة. */
    private const val SOLVER = "--js-runtimes node --remote-components ejs:github "

    /** عميل لا يحتاج فك تحديات جافاسكربت ولا تنزيل سكربت من GitHub: الأسرع والأوثق على الهاتف. */
    const val ANDROID_VR = "--extractor-args youtube:player_client=android_vr "

    /** بالترتيب؛ الأخيرة بلا خيارات جديدة لنسخ yt-dlp القديمة التي ترفضها. */
    val ATTEMPTS: List<String> = listOf(
        ANDROID_VR,
        SOLVER,
        SOLVER + "--extractor-args youtube:player_client=web_safari,android_vr,tv ",
        ""
    )

    /** هل تحتاج هذه المحاولة مشغّل جافاسكربت (node) وسكربت الحل من GitHub؟ */
    fun needsJs(extra: String): Boolean = extra.contains("--js-runtimes")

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
