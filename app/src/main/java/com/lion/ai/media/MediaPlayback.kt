package com.lion.ai.media

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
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
        val error: String = ""
    ) {
        val progress: Float
            get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val active: Boolean get() = url.isNotBlank()
    }

    private const val FLUSH_MS = 400

    @Volatile private var player: ExoPlayer? = null
    @Volatile private var app: Context? = null
    @Volatile private var state = State()
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()
    private var lastFlush = 0L

    fun state(): State = state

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
        val created = ExoPlayer.Builder(context.applicationContext).build().apply {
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
        created.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                flush(force = true)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                flush(force = true)
                if (isPlaying) MediaPlaybackService.ensureRunning(context.applicationContext, state())
            }

            override fun onPlayerError(error: PlaybackException) {
                state = state.copy(
                    playing = false,
                    buffering = false,
                    error = "تعذّر التشغيل (${error.errorCodeName}). جرّب التنزيل ثم التشغيل من المكتبة."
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
    fun play(context: Context, url: String, title: String = "", startSec: Int = 0): Boolean {
        // حلّ المسارات النسبية (media/song.mp3 وغيرها) إلى file:// قبل أي قرار — بلا هذا
        // يفشل ExoPlayer بصمت على كل ما تنتجه أدوات الوسائط أو يكتبه المزود من مساحة العمل.
        val resolved = MediaPaths.resolve(context, url)
        val plan = MediaEngine.plan(resolved, startSec)
        if (plan.engine != MediaEngine.Kind.EXO) return false
        val exo = ensure(context)
        if (state.url == plan.url) {
            // نفس الرابط: استئناف لا إعادة تحميل (يحفظ الموضع والسرعة).
            if (!exo.isPlaying) exo.play()
            state = state.copy(title = title.ifBlank { state.title }, error = "")
            flush(force = true)
            return true
        }
        exo.setMediaItem(MediaItem.fromUri(plan.url))
        if (plan.startSec > 0) exo.seekTo(plan.startSec * 1000L)
        exo.prepare()
        exo.playWhenReady = true
        state = State(
            title = title.ifBlank { plan.url.substringAfterLast('/') },
            url = plan.url,
            playing = true,
            buffering = true,
            speed = 1f
        )
        flush(force = true)
        MediaPlaybackService.ensureRunning(context.applicationContext, state)
        return true
    }

    fun toggle() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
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
        MediaPlaybackService.update(snapshot)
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
