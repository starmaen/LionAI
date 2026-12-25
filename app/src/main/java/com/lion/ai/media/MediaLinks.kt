package com.lion.ai.media

import java.net.URLDecoder

/**
 * تحليل روابط الوسائط: يوتيوب (فيديو/قائمة/شورتس/بث)، صوت، صور، روابط مباشرة، ومسار مساحة العمل.
 *
 * ملف **نقي** بلا أندرويد، فتُختبر كل قراراته على JVM ويعمل مع كل المزودات (API أو نموذج محلي
 * ضعيف أو صفحات ويب). هنا تُتخذ مرة واحدة قرارات مثل: أي رابط يُفتح في إطار يوتيوب وأيهما في
 * مشغّل ملفات، وأين يبدأ التشغيل، وأي امتداد صوت/صورة.
 */
object MediaLinks {

    enum class Kind(val label: String, val icon: String) {
        YOUTUBE("يوتيوب", "▶️"),
        YOUTUBE_PLAYLIST("قائمة يوتيوب", "📃"),
        YOUTUBE_LIVE("بث يوتيوب", "🔴"),
        VIDEO("فيديو", "🎞️"),
        AUDIO("صوت", "🎵"),
        IMAGE("صورة", "🖼️"),
        PAGE("صفحة", "🌐")
    }

    data class Ref(
        val kind: Kind,
        val url: String,
        val id: String = "",
        val startSec: Int = 0
    ) {
        val isYouTube: Boolean get() = kind == Kind.YOUTUBE || kind == Kind.YOUTUBE_LIVE
        val isPlaylist: Boolean get() = kind == Kind.YOUTUBE_PLAYLIST
        val needsEmbed: Boolean get() = isYouTube || isPlaylist
        val isDirect: Boolean get() = kind == Kind.VIDEO || kind == Kind.AUDIO
    }

    val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    val VIDEO_EXT = setOf("mp4", "webm", "mov", "m4v", "3gp", "mkv", "ts", "m3u8", "mpd")
    val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "weba", "amr")

    /** علامة العرض التي يفهمها الراسم في الدردشة فتفتح شاشة التلفزيون. */
    const val MARKER_OPEN = "[[MEDIA:"

    fun marker(url: String): String = MARKER_OPEN + url.trim() + "]]"

    private val YT_HOSTS = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com",
        "youtu.be", "youtube-nocookie.com", "www.youtube-nocookie.com"
    )

    fun extensionOf(url: String): String =
        url.trim().substringBefore('?').substringBefore('#')
            .substringAfterLast('/').substringAfterLast('.', "").lowercase()

    private fun queryParam(url: String, key: String): String? = runCatching {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isBlank()) return@runCatching null
        query.split('&').forEach { pair ->
            val k = pair.substringBefore('=')
            if (k == key) return@runCatching URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
        }
        null
    }.getOrNull()

    /** معرّف فيديو يوتيوب من watch/youtu.be/shorts/live/embed، أو "" . */
    fun youtubeId(url: String): String {
        val clean = url.trim()
        if (clean.isEmpty()) return ""
        val rawHost = clean.substringAfter("://").substringBefore('/').lowercase()
        if (rawHost !in YT_HOSTS && rawHost.removePrefix("www.") !in YT_HOSTS) return ""
        if (rawHost.endsWith("youtu.be")) {
            val id = clean.substringAfter("youtu.be/").substringBefore('?').substringBefore('/')
            return if (isVideoId(id)) id else ""
        }
        queryParam(clean, "v")?.let { if (isVideoId(it)) return it }
        listOf("/shorts/", "/embed/", "/live/", "/v/").forEach { prefix ->
            val at = clean.indexOf(prefix)
            if (at >= 0) {
                val id = clean.substring(at + prefix.length).substringBefore('?').substringBefore('&').substringBefore('/')
                if (isVideoId(id)) return id
            }
        }
        return ""
    }

    fun isVideoId(id: String): Boolean =
        id.length == 11 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    /** ثواني البدء من ?t= / ?start= / #t= بأشكاله (90 / 1m30s / 2h1m). */
    fun startSeconds(url: String): Int {
        val raw = queryParam(url, "t") ?: queryParam(url, "start")
            ?: url.substringAfter("#t=", "").substringBefore('&').takeIf { it.isNotBlank() }
            ?: return 0
        return parseClock(raw)
    }

    fun parseClock(raw: String): Int {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return 0
        if (text.all { it.isDigit() }) return text.toIntOrNull() ?: 0
        var total = 0
        val hours = Regex("(\\d+)h").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minutes = Regex("(\\d+)m").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val seconds = Regex("(\\d+)s").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        total = hours * 3600 + minutes * 60 + seconds
        return total.coerceAtLeast(0)
    }

    fun playlistId(url: String): String =
        queryParam(url, "list")?.takeIf { it.isNotBlank() } ?: ""

    /** رابط المشغل الرسمي لمقطع ساوند كلاود، أو null لغيره. */
    fun soundCloudEmbed(url: String): String? {
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        if (host != "soundcloud.com" || uri.path.orEmpty().trim('/').split('/').size < 2) return null
        if (uri.path.startsWith("/search")) return null
        return "https://w.soundcloud.com/player/?auto_play=true&url=" + java.net.URLEncoder.encode(url.trim(), "UTF-8")
    }

    fun youTubeSearchUrl(query: String): String =
        "https://www.youtube.com/results?search_query=" +
            java.net.URLEncoder.encode(query.trim(), "UTF-8")

    fun watchUrl(videoId: String, startSec: Int = 0): String =
        "https://www.youtube.com/watch?v=$videoId" + if (startSec > 0) "&t=${startSec}s" else ""

    fun thumbUrl(videoId: String): String =
        if (videoId.isBlank()) "" else "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    /** رابط التضمين بلا كوكيز (سياسة الخصوصية) مع بداية التشغيل. */
    fun embedUrl(videoId: String, startSec: Int = 0, autoplay: Boolean = false): String {
        val base = "https://www.youtube-nocookie.com/embed/$videoId?playsinline=1&rel=0&modestbranding=1"
        val withTime = if (startSec > 0) "$base&start=$startSec" else base
        return if (autoplay) "$withTime&autoplay=1" else withTime
    }

    fun playlistEmbedUrl(listId: String, autoplay: Boolean = false): String {
        val base = "https://www.youtube-nocookie.com/embed/videoseries?list=$listId&playsinline=1&rel=0"
        return if (autoplay) "$base&autoplay=1" else base
    }

    /**
     * أصل صفحة التضمين = معرّف التطبيق (شرط يوتيوب لهوية العميل عبر Referer)، لا youtube.com.
     * يوتيوب يشترط مُحيلاً (Referer) صالحاً لكل مشغّل مضمّن، وإلا أظهر «خطأ 153»
     * وبقيت الساحة سوداء. تحميل رابط /embed/ مباشرة بـloadUrl لا يُرسل أي مُحيل،
     * فنحمّل صفحة محلية بـloadDataWithBaseURL بهذا الأصل.
     */
    const val EMBED_BASE = "https://com.lion.ai"

    private val SAFE_EMBED_ID = Regex("[A-Za-z0-9_-]+")

    /** معرّف آمن لحقنه داخل سكربت الصفحة (حروف/أرقام/-/_ فقط)، وإلا "". */
    fun safeEmbedId(raw: String): String = if (SAFE_EMBED_ID.matches(raw)) raw else ""

    /**
     * صفحة HTML تضمّن مشغّل يوتيوب عبر IFrame API. تنادي `LionYT.ready(0)` عند جاهزية المشغّل
     * و`LionYT.error(كود)` عند أي خطأ (101/150/153 = منع التضمين، 100 = محذوف/خاص، -1 = تعذّر تحميل المكتبة)
     * فيتمكن التطبيق من إظهار سبب الفشل بدل شاشة سوداء صامتة.
     * المعرّفات تُنقّى قبل الحقن فلا يمكن لرابط خبيث أن ينفّذ كوداً في الصفحة.
     */
    fun embedPage(
        videoId: String,
        listId: String = "",
        startSec: Int = 0,
        autoplay: Boolean = false
    ): String {
        val id = safeEmbedId(videoId)
        val list = safeEmbedId(listId)
        val vars = buildString {
            append("playsinline:1,rel:0,modestbranding:1,origin:'").append(EMBED_BASE).append("'")
            append(",autoplay:").append(if (autoplay) 1 else 0)
            if (startSec > 0 && id.isNotEmpty()) append(",start:").append(startSec)
            if (list.isNotEmpty()) append(",listType:'playlist',list:'").append(list).append("'")
        }
        val video = if (id.isNotEmpty()) "videoId:'$id'," else ""
        return """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;padding:0;height:100%;background:#000;overflow:hidden}#p{width:100%;height:100%}</style>
</head><body><div id="p"></div>
<script>
function lionCall(n,a){try{LionYT[n](a)}catch(e){}}
var t=document.createElement('script');
t.src='https://www.youtube.com/iframe_api';
t.onerror=function(){lionCall('error',-1)};
document.head.appendChild(t);
function onYouTubeIframeAPIReady(){
  new YT.Player('p',{width:'100%',height:'100%',$video playerVars:{$vars},
    events:{onReady:function(e){lionCall('ready',0);var p=e.target;setInterval(function(){if(p.getPlayerState()!==1)return;var c=p.getCurrentTime();lionCall('time',p.getDuration()-c<5?0:Math.floor(c))},5000)},onError:function(e){lionCall('error',e.data)}}});
}
</script></body></html>"""
    }

    /** هل الرابط مضيف يوتيوب؟ (يُستخدم لالتقاط التنقل داخل المتصفح الداخلي). */
    fun isYouTubeHost(url: String): Boolean {
        val host = url.substringAfter("://").substringBefore('/').lowercase().removePrefix("www.")
        return host in YT_HOSTS || host.endsWith(".youtube.com")
    }

    fun isChannelLive(url: String): Boolean {
        if (!isYouTubeHost(url)) return false
        val path = url.substringAfter("://").substringBefore('?').substringBefore('#').trimEnd('/')
        return path.endsWith("/live") && path.count { it == '/' } >= 2
    }

    /** التصنيف الكامل. يعيد null للنص غير الرابطي. */
    fun classify(url: String): Ref? {
        val clean = url.trim()
        if (clean.isEmpty()) return null
        if (clean.startsWith("file://")) {
            val ext = extensionOf(clean)
            val kind = when (ext) {
                in IMAGE_EXT -> Kind.IMAGE
                in AUDIO_EXT -> Kind.AUDIO
                in VIDEO_EXT -> Kind.VIDEO
                else -> return null
            }
            return Ref(kind, clean)
        }
        // مسار مساحة عمل نسبي (media/song.mp3)
        if (!clean.contains("://")) {
            val ext = extensionOf(clean)
            val kind = when (ext) {
                in IMAGE_EXT -> Kind.IMAGE
                in AUDIO_EXT -> Kind.AUDIO
                in VIDEO_EXT -> Kind.VIDEO
                else -> return null
            }
            return Ref(kind, clean)
        }
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null

        val videoId = youtubeId(clean)
        val list = playlistId(clean)
        if (videoId.isNotBlank()) {
            val live = clean.contains("/live/")
            return Ref(if (live) Kind.YOUTUBE_LIVE else Kind.YOUTUBE, clean, videoId, startSeconds(clean))
        }
        if (isYouTubeHost(clean)) {
            // بث قناة: /@name/live أو /channel/ID/live — بلا معرّف فيديو، ويحلّه yt-dlp مباشرة.
            if (isChannelLive(clean)) return Ref(Kind.YOUTUBE_LIVE, clean)
            if (list.isNotBlank()) return Ref(Kind.YOUTUBE_PLAYLIST, clean, list)
            return Ref(Kind.PAGE, clean)
        }
        return when (extensionOf(clean)) {
            in IMAGE_EXT -> Ref(Kind.IMAGE, clean)
            in AUDIO_EXT -> Ref(Kind.AUDIO, clean, startSec = startSeconds(clean))
            in VIDEO_EXT -> Ref(Kind.VIDEO, clean, startSec = startSeconds(clean))
            else -> Ref(Kind.PAGE, clean)
        }
    }

    /** هل يبدو النص رابطاً مباشراً قابلاً للتنزيل؟ */
    fun looksDownloadable(url: String): Boolean {
        val ref = classify(url) ?: return false
        return ref.kind == Kind.VIDEO || ref.kind == Kind.AUDIO || ref.kind == Kind.IMAGE || ref.needsEmbed
    }

    /** نص وصفي قصير للمشغّل: 3:41 */
    fun clock(totalSec: Long): String {
        val s = totalSec.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /**
     * قاعدة تُلحق بتعليمات كل مزود (API أو محلي أو صفحة ويب) حتى لا يعتذر عن التشغيل.
     * صغيرة عن قصد: المزود الضعيف يحفظ سطراً واحداً.
     * LION-LIVE-REQUESTS: البث المباشر للمباريات/القنوات/الأحداث يعمل من طلب المزود:
     * site_search (category=sports) على مواقع المستخدم ثم [[MEDIA:رابط صفحة البث]] —
     * يستخرج التطبيق رابط البث الحقيقي (HLS/DASH) ويشغّله حيّاً في شاشة التلفزيون.
     */
    const val PROMPT_RULE =
        "\n\n🎬 الوسائط: لتشغيل أغنية أو فيلم أو مقطع أو يوتيوب اكتب [[MEDIA:الرابط]] في سطر مستقل " +
            "(يقبل youtu.be و/watch و/shorts و/live والقوائم)، أو نادِ media_present. " +
            "🔴 البث المباشر للمباريات والقنوات والاحداث: ابحث في مواقع المستخدم المفعّلة بـ site_search " +
            "(category=sports للمباريات، category=movies للأفلام) ثم اكتب [[MEDIA:رابط صفحة البث]] في سطر مستقل — " +
            "يستخرج التطبيق رابط البث الحقيقي (HLS/DASH) من الصفحة ويشغّله حيّاً في شاشة التلفزيون مثل اليوتيوب. " +
            "وللقنوات المجانية: iptv_search، ولصفحة بث بعينها: live_play (يستخرج البث ويؤكده قبل العرض). " +
            "للبحث عن رابط وسائط: media_search (يجرب مواقع المستخدم المضافة أولاً ثم يوتيوب). " +
            "لصورة: web_images أو image_generate، ولتعديل صورة image_edit، وللصوت والفيديو: media_fetch وmedia_convert " +
            "وmedia_extract_audio وvideo_trim وvideo_read، ولعرض صوت [[AUDIO:رابط]]. " +
            "لمعلومات أي وسيط: media_info. لكل عمليات الوسائط هناك media_do الموجّه. " +
            "لا تعتذر عن تشغيل وسيط أو بث مباشر."
}
