package com.lion.ai.media

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * مشغّل واحد مشترك لعملية التطبيق بأكملها — «قلب» التشغيل الذي يعمل في الخلفية ويبقى حياً
 * عند الانتقال بين الشاشات.
 *
 * لماذا: كان `ExoPlayer` يُنشأ **داخل** `DirectStage` (Composable)، فيُحرَّر فور مغادرة الشاشة
 * (`onDispose { exo.release() }`). النتيجة التي شكا منها المستخدم:
 *  - التشغيل يتوقف عند العودة إلى الدردشة (لا استماع مع العمل).
 *  - عرض «الصورة فقط» بلا صوت/حركة في التشغيل داخل الدردشة.
 *  - تكرار المشغّل حالة ضائعة في كل شاشة.
 *
 * التصميم:
 *  - كائن واحد (singleton) بمشغّل واحد: من يعرض «المسرح» يربطه بـPlayerView، والصوت يستمر
 *    لأن الخدمة الأمامية ([MediaPlaybackService]) تمنع النظام من قتل العملية.
 *  - مستمعو حالة بسيطون (CopyOnWriteArrayList) لتحديث الواجهة بلا تسريب.
 *  - كل الطلبات تمرّ من هنا: التحميل، التشغيل، الإيقاف، التقديم، السرعة، الصوت، التكرار.
 *
 * قيد مقصود: يوتيوب لا يمرّ من هنا (تضمين WebView)، وتشغيله في الخلفية غير مدعوم لأن الصوت
 * يبقى داخل صفحة الويب.
 *
 * إصلاحات التشغيل الفعلي (LION-MEDIA-PLAY):
 *  - بعد خطأ تشغيل أو انتهاء المقطع كان الضغط على ▶ لا يفعل شيئاً (الحالة تبقى «نفس الرابط» فيُستأنف
 *    مشغّل ميّت). الآن الخطأ/الانتهاء يعيدان التحضير من البداية.
 *  - مصدر البيانات: User-Agent عادي (بعض الخوادم ترفض ExoPlayer)، وتحويلات http→https، ومهلات.
 *  - تحديث إشعار الخدمة كل ~5ث بدل كل نصف ثانية.
 */
object MediaPlayback {

    /** حالة مرئية للواجهة: كل ما تحتاجه لرسم عنصر تحكم صغير في الدردشة. */
    data class State(
        val title: String = "",
        val url: String = "",
        val playing: Boolean = false,
        val buffering: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val speed: Float = 1f,
        val muted: Boolean = false,
        val quality: String = MediaQuality.AUTO,
        val error: String = ""
    ) {
        val progress: Float
            get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val active: Boolean get() = url.isNotBlank()
    }

    private const val FLUSH_MS = 400
    private const val SERVICE_UPDATE_MS = 5_000L
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val fallbackTried = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val youTubeRetries = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile private var player: ExoPlayer? = null
    @Volatile private var sources: DefaultMediaSourceFactory? = null
    @Volatile private var app: Context? = null
    @Volatile private var state = State()
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()
    private var lastFlush = 0L
    private var lastServiceUpdate = 0L

    fun state(): State = state

    /** هل ما زال المشغّل على الرابط نفسه؟ */
    internal fun stillWanted(currentUrl: String, url: String): Boolean = currentUrl == url

    /** يستمع لتغيّر الحالة (يُعاد التمرير كل ~400ms لتفادي إرهاق الواجهة). */
    fun observe(listener: (State) -> Unit): () -> Unit {
        listeners += listener
        listener(state)
        return { listeners.remove(listener) }
    }

    fun attach(context: Context) {
        app = context.applicationContext
    }

    /** المشغّل الحالي أو null إن لم يُنشأ بعد. الشاشة تربطه بـPlayerView. */
    fun player(): ExoPlayer? = player

    private fun ensure(context: Context): ExoPlayer {
        attach(context)
        player?.let { return it }
        val appContext = context.applicationContext
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        // Referer من مضيف الرابط نفسه: خوادم وسائط كثيرة ترفض الطلب بلا مُحيل (403) فيظهر المشغّل ولا يعمل.
        val withReferer = ResolvingDataSource.Factory(http) { spec ->
            val uri = spec.uri
            val host = uri.host
            // خوادم بث يوتيوب وساوند كلاود لا تتوقع مُحيلاً؛ لا نضيفه لها.
            val noReferer = host != null &&
                listOf("googlevideo.com", "soundcloud.cloud", "sndcdn.com", "soundcloud.com").any { host.endsWith(it) }
            if ((uri.scheme == "http" || uri.scheme == "https") && !host.isNullOrBlank() && !noReferer) {
                spec.withAdditionalHeaders(mapOf("Referer" to uri.scheme + "://" + host + "/"))
            } else {
                spec
            }
        }
        val mediaSources = DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, withReferer))
        sources = mediaSources
        val created = ExoPlayer.Builder(appContext).setMediaSourceFactory(mediaSources).build().apply {
            setHandleAudioBecomingNoisy(true)   // فصل السماعات يوقف الصوت (سلوك متوقع)
            // التركيز الصوتي: الإيقاف المؤقت عند مكالمات/موسيقى تطبيق آخر، واستئناف بعدها —
            // بلا هذا يعمل الصوت فوق موسيقى التطبيقات الأخرى في الخلفية.
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true
            )
            playWhenReady = true
        }
        // الجودة اليدوية المعتمدة قبل إنشاء هذا المشغّل (بعد releaseAll مثلاً) تعاد تطبيقها هنا
        // كي لا يفقد الاختيار أثره على المشغّل الجديد.
        if (state.quality != MediaQuality.AUTO) {
            created.trackSelectionParameters = created.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(Int.MAX_VALUE, MediaQuality.heightOf(state.quality))
                .build()
        }
        created.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                flush(force = true)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                flush(force = true)
                if (isPlaying) MediaPlaybackService.ensureRunning(appContext, state())
            }

            override fun onPlayerError(error: PlaybackException) {
                // محاولة بديلة تلقائية مرة واحدة لكل رابط: جلب الملف عبر المُنزِّل (مُحيل/كوكيز/تحويلات)
                // ثم تشغيله محلياً، بدل ترك مشغّل بشريط خطأ.
                val failedUrl = state.url
                if (MediaLinks.isYouTubeHost(failedUrl) && recoverYouTube(appContext, failedUrl, error)) return
                if ((failedUrl.startsWith("http://") || failedUrl.startsWith("https://")) &&
                    !MediaLinks.isYouTubeHost(failedUrl) &&
                    failedUrl.substringBefore('?').substringAfterLast('.', "").lowercase() !in setOf("m3u8", "mpd", "ts") &&
                    fallbackTried.add(failedUrl)
                ) {
                    state = state.copy(buffering = true, error = "")
                    flush(force = true)
                    Thread {
                        val file = runCatching { com.lion.ai.data.MediaDownloader.toWorkspace(appContext, failedUrl) }.getOrNull()
                        if (file != null && file.isFile && file.length() > 0) {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                // المستخدم أوقف أو انتقل أثناء التنزيل: لا نقفز فوق اختياره.
                                if (stillWanted(state.url, failedUrl)) play(appContext, "file://" + file.absolutePath, state.title)
                            }
                        } else {
                            android.os.Handler(android.os.Looper.getMainLooper()).post { if (stillWanted(state.url, failedUrl)) reportError(error) }
                        }
                    }.start()
                    return
                }
                reportError(error)
            }

            /**
             * رابط بث يوتيوب مرفوض: رابط جديد بعميل آخر (مرتين)، ثم تنزيل الملف بـyt-dlp وتشغيله محلياً.
             */
            private fun recoverYouTube(context: Context, url: String, error: PlaybackException): Boolean {
                val attempt = youTubeRetries.merge(url, 1, Int::plus) ?: 1
                if (attempt > 3) {
                    youTubeRetries.remove(url)
                    return false
                }
                val title = state.title
                val startSec = (player?.currentPosition ?: 0L).div(1000L).toInt()
                state = state.copy(buffering = true, error = "")
                flush(force = true)
                Thread {
                    val link = runCatching {
                        if (attempt < 3) {
                            MediaRunner.forgetStream(url)
                            MediaRunner.resolveStream(context, url)
                        } else {
                            MediaRunner.fetchWithYtDlp(context, url, false)
                                ?.let { android.net.Uri.fromFile(it).toString() }
                        }
                    }.getOrNull()
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (!stillWanted(state.url, url)) return@post
                        if (link != null) playStream(context, url, link, title, startSec)
                        else {
                            youTubeRetries.remove(url)
                            reportError(error)
                        }
                    }
                }.start()
                return true
            }

            private fun reportError(error: PlaybackException) {
                state = state.copy(
                    playing = false,
                    buffering = false,
                    error = "تعذّر التشغيل (${error.errorCodeName}). اضغط ▶ لإعادة المحاولة، أو نزّل الملف ثم شغّله من المكتبة."
                )
                flush(force = true)
                MediaPlaybackService.stop(state())
            }
        })
        player = created
        return created
    }

    /**
     * يشغّل رابطاً مباشراً (ملف/بث صوت أو فيديو). إن كان الرابط نفسه يعمل الآن لا يعيد التحميل.
     * @param title عنوان يُعرض في الإشعار وعنصر التحكم.
     * @return false إن كان الرابط يحتاج تضميناً (يوتيوب) أو متصفحاً — يُترك للشاشة.
     */
    fun play(context: Context, url: String, title: String = "", startSec: Int = 0, startMs: Long = 0L): Boolean {
        // حلّ المسارات النسبية (media/song.mp3 وغيرها) إلى file:// قبل أي قرار — بلا هذا
        // يفشل ExoPlayer بصمت على كل ما تنتجه أدوات الوسائط أو يكتبه المزود من مساحة العمل.
        val resolved = MediaPaths.resolve(context, url)
        val plan = MediaEngine.plan(resolved, startSec)
        if (plan.engine != MediaEngine.Kind.EXO) return false
        val exo = ensure(context)
        // نفس الرابط وسليم: استئناف لا إعادة تحميل (يحفظ الموضع والسرعة).
        // بعد خطأ أو انتهاء أو إيقاف نهائي لا نستأنف مشغّلاً ميّتاً: نُعيد التحضير من الصفر.
        val healthy = state.url == plan.url &&
            exo.playerError == null &&
            exo.playbackState != Player.STATE_IDLE
        if (healthy) {
            if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0)
            if (!exo.isPlaying) exo.play()
            state = state.copy(title = title.ifBlank { state.title }, error = "")
            flush(force = true)
            return true
        }
        exo.setMediaItem(MediaItem.fromUri(plan.url))
        if (startMs > 0L) exo.seekTo(startMs) else if (plan.startSec > 0) exo.seekTo(plan.startSec * 1000L)
        exo.prepare()
        exo.playWhenReady = true
        state = State(
            title = title.ifBlank { plan.url.substringAfterLast('/') },
            url = plan.url,
            playing = true,
            buffering = true,
            speed = 1f,
            quality = state.quality
        )
        exo.setPlaybackSpeed(1f)
        exo.volume = 1f
        flush(force = true)
        MediaPlaybackService.ensureRunning(context.applicationContext, state)
        return true
    }

    /**
     * يشغّل بثاً مباشراً مستخرجاً من صفحة (يوتيوب عبر yt-dlp) ويُسجَّل باسم [key] (رابط الصفحة الأصلي)
     * ليتعرّف عليه الكرت نفسه ويعرض الفيديو الحيّ مع الشريط المصغّر والخلفية.
     */
    fun playStream(context: Context, key: String, streamUrl: String, title: String = "", startSec: Int = 0): Boolean {
        val exo = ensure(context)
        fun item(link: String) = androidx.media3.common.MediaItem.Builder().setUri(link).apply {
            // نوع المحتوى الصريح يمنع تشجّع المُختبِر على بثوث HLS/DASH المكتوبة بلا امتداد واضح.
            when {
                YouTubeStreams.isHls(link) -> setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                YouTubeStreams.isDash(link) -> setMimeType(androidx.media3.common.MimeTypes.APPLICATION_MPD)
            }
        }.build()
        val links = streamUrl.split('\n')
        val factory = sources
        if (links.size > 1 && factory != null) {
            exo.setMediaSource(
                androidx.media3.exoplayer.source.MergingMediaSource(
                    factory.createMediaSource(item(links[0])), factory.createMediaSource(item(links[1]))
                )
            )
        } else {
            exo.setMediaItem(item(links[0]))
        }
        if (startSec > 0) exo.seekTo(startSec * 1000L)
        exo.prepare()
        exo.playWhenReady = true
        state = State(
            title = title.ifBlank { key },
            url = key,
            playing = true,
            buffering = true,
            speed = 1f,
            quality = state.quality
        )
        exo.setPlaybackSpeed(1f)
        exo.volume = 1f
        flush(force = true)
        MediaPlaybackService.ensureRunning(context.applicationContext, state)
        return true
    }

    fun toggle() {
        val exo = player ?: return
        when {
            exo.playbackState == Player.STATE_ENDED -> {
                exo.seekTo(0)
                exo.play()
            }
            exo.playbackState == Player.STATE_IDLE -> {
                // خطأ سابق أو مشغّل متوقف: نعيد التحضير بدل ضغطة ▶ بلا أثر.
                state = state.copy(error = "")
                exo.prepare()
                exo.play()
            }
            exo.playWhenReady -> exo.pause()
            else -> exo.play()
        }
        flush(force = true)
    }

    fun pause() {
        player?.pause()
        flush(force = true)
    }

    fun seekTo(ms: Long) {
        player?.seekTo(ms.coerceAtLeast(0))
        flush(force = true)
    }

    fun skip(deltaMs: Long) {
        val exo = player ?: return
        exo.seekTo((exo.currentPosition + deltaMs).coerceAtLeast(0))
        flush(force = true)
    }

    fun setSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed.coerceIn(0.25f, 3f))
        state = state.copy(speed = speed)
        flush(force = true)
    }

    fun setMuted(muted: Boolean) {
        player?.volume = if (muted) 0f else 1f
        state = state.copy(muted = muted)
        flush(force = true)
    }

    /**
     * يطبّق الجودة المختارة يدوياً كسقف على أقصى ارتفاع للفيديو (trackSelectionParameters).
     * يعمل على HLS (m3u8) وDASH (mpd) والملفات معاً لأنه على مستوى اختيار المسارات،
     * و«تلقائي» يلغي السقف فيعود التكيف حسب الشبكة. عند غياب المشغّل تُحفظ الدرجة في
     * الحالة فقط، وتُعاد تطبيقها تلقائياً عند إنشاء مشغّل جديد في [ensure].
     */
    fun setQuality(label: String) {
        val exo = player
        if (exo != null) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(Int.MAX_VALUE, MediaQuality.heightOf(label))
                .build()
        }
        state = state.copy(quality = label)
        flush(force = true)
    }

    /** يدوّر الجودة للدرجة التالية ([MediaQuality.STEPS]) ويعيد تسميتها للعرض في الواجهة. */
    fun cycleQuality(): String {
        val next = MediaQuality.next(state.quality)
        setQuality(next)
        return next
    }

    fun cycleSpeed(): Float {
        val next = when {
            state.speed < 0.75f -> 1f
            state.speed < 1.25f -> 1.5f
            state.speed < 1.75f -> 2f
            else -> 0.5f
        }
        setSpeed(next)
        return next
    }

    /** إيقاف نهائي (زر «إيقاف» في الإشعار أو إغلاق صريح): يوقف الخدمة ويحرّر المشغّل. */
    fun stop() {
        runCatching { player?.stop() }
        state = State()
        flush(force = true)
        MediaPlaybackService.stop(state)
    }

    /** إعادة تحرير كاملة عند إنهاء التطبيق (يستدعى من onDestroy للنشاط الرئيسي). */
    fun releaseAll() {
        runCatching { player?.release() }
        player = null
        state = State()
        listeners.clear()
        MediaPlaybackService.stop(state)
    }

    /** تحديث دوري للموضع (تستدعيه الشاشة أو الخدمة كل ثانية أثناء التشغيل). */
    fun tick() {
        val exo = player ?: return
        val now = System.currentTimeMillis()
        if (now - lastFlush < FLUSH_MS) return
        lastFlush = now
        val duration = runCatching { exo.duration }.getOrDefault(0L)
        state = state.copy(
            playing = exo.isPlaying,
            buffering = exo.playbackState == Player.STATE_BUFFERING,
            positionMs = exo.currentPosition.coerceAtLeast(0),
            durationMs = duration.coerceAtLeast(0)
        )
        flush(force = false)
    }

    private fun flush(force: Boolean) {
        val exo = player
        if (exo != null) {
            val duration = runCatching { exo.duration }.getOrDefault(0L)
            state = state.copy(
                playing = exo.isPlaying,
                buffering = exo.playbackState == Player.STATE_BUFFERING,
                positionMs = exo.currentPosition.coerceAtLeast(0),
                durationMs = duration.coerceAtLeast(0)
            )
        }
        val snapshot = state
        listeners.forEach { runCatching { it(snapshot) } }
        // الإشعار: فور أي حدث فعلي، وإلا كل ~5ث (كان يُعاد بناؤه مرتين في الثانية أثناء التشغيل).
        val now = System.currentTimeMillis()
        if (force || now - lastServiceUpdate >= SERVICE_UPDATE_MS) {
            lastServiceUpdate = now
            MediaPlaybackService.update(snapshot)
        }
    }

    // ---------------------------------------------------------------- تنزيل مجزّأ قبل التشغيل

    /**
     * يجلب جزءاً من الملف إلى ذاكرة مؤقتة ويشغّل من هناك. السبب العملي: بعض الروابط تحفظ
     * الموضع بسرعة أو تقطع الاتصال عند التقديم؛ التخزين المؤقت الجزئي يجعل التقديم فورياً
     * ويسمح بالاستئناف بين الجلسات.
     *
     * @return ملف مؤقّت صالح أو null (يبقى التشغيل المباشر عندها).
     */
    fun cachePartial(context: Context, url: String, maxBytes: Long = 24L * 1024 * 1024): File? {
        if (!url.startsWith("http")) return null
        val dir = File(context.cacheDir, "media_stream").apply { mkdirs() }
        val target = MediaDownloadPolicy.cacheFile(dir, url)
        if (target.isFile && target.length() > 0) return target   // استئناف/إعادة استخدام
        return runCatching {
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "LionAI/1.0 (Android; media)")
            val total = conn.contentLengthLong
            if (MediaDownloadPolicy.reusable(target, total)) return target
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (written < maxBytes) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        written += read
                    }
                }
            }
            if (target.length() > 0) target else null
        }.getOrNull()
    }
}
