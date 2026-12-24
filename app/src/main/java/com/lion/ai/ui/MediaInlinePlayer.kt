package com.lion.ai.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.Toast
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.lion.ai.R
import com.lion.ai.media.MediaEngine
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.MediaPlayback
import com.lion.ai.media.MediaPlaybackService
import com.lion.ai.media.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * مشغّل داخل الدردشة يعمل فعلاً — صوت وصورة وحركة، ويتابع العمل بعد مغادرة البطاقة.
 *
 * الأعراض التي شكا منها المستخدم وأسبابها الحقيقية (LION-MEDIA-INLINE):
 *  1. «الساحة فارغة ولا تظهر صورة المقطع»: يوتيوب كان يُركّب WebView فوراً بلا غلاف،
 *     ويحمّل رابط /embed/ بلا مُحيل فيردّ يوتيوب بخطأ 153 وتبقى الساحة سوداء. الآن: غلاف من i.ytimg.com
 *     أولاً، وعند الضغط تُحمّل صفحة تضمين بأصل صالح داخل نفس البطاقة، مع رسالة سبب واضحة
 *     وزر «افتح في يوتيوب» إن منع صاحب المقطع التضمين.
 *  2. الصوت كان يُعرض بشاشة سوداء لأن مسرح الفيديو نفسه كان يُستخدم للصوت. الآن يظهر غلاف الأغنية
 *     (المدمج في الملف إن وُجد).
 *  3. الفيديو المباشر يُرسم على TextureView (انظر lion_texture_player.xml) لأن SurfaceView داخل قائمة
 *     قابلة للتمرير يظهر أسود أو يختفي.
 *  4. لا شيء يفتح شاشة كاملة تلقائياً: المشاهدة تتم داخل الدردشة، و«كامل» خيار اختياري فقط.
 *  5. (LION-MEDIA-GEAR) صندوق «حجم / حفظ / كامل» كان يغطي أعلى الفيديو دائماً؛ صار مطويّاً
 *     داخل زر إعدادات صغير ⚙ بزاوية الفيديو، وتظهر خياراته في قائمة منسدلة عند الضغط عليه.
 *
 * التشغيل يمرّ عبر [MediaPlayback] المشترك + [MediaPlaybackService]، فيستمر بالخلفية
 * ويظهر عنصر تحكم مصغّر أسفل الشاشة ([MiniPlayerBar]) بعد التمرير بعيداً.
 */
@Composable
internal fun InlineMediaPlayer(
    url: String,
    title: String,
    compact: Boolean = false,
    onFullScreen: () -> Unit
) {
    val context = LocalContext.current
    // حلّ المسار النسبي (media/x.mp3 وغيره) إلى file:// مطلق قبل أي قرار تشغيل.
    val resolvedUrl = remember(url) { MediaPaths.resolve(context, url) }
    val plan = remember(resolvedUrl) { MediaEngine.plan(resolvedUrl) }
    val isAudio = remember(plan.url) { MediaLinks.classify(plan.url)?.kind == MediaLinks.Kind.AUDIO }
    var state by remember { mutableStateOf(MediaPlayback.state()) }
    // يوتيوب: الغلاف أولاً، ولا يُركّب WebView إلا بعد ضغطة المستخدم (توفير بيانات وذاكرة).
    var embedStarted by remember(plan.url) { mutableStateOf(false) }
    // حجم العرض يختاره المستخدم: صغير / عادي / كبير (يبقى للبطاقة).
    var sizeMode by remember(plan.url) { mutableStateOf(1) }
    // قائمة الإعدادات المنسدلة (⚙): تحوي الحجم والحفظ والشاشة الكاملة بدل صندوق دائم فوق الفيديو.
    var menuOpen by remember(plan.url) { mutableStateOf(false) }
    val saveScope = rememberCoroutineScope()
    var saving by remember(plan.url) { mutableStateOf(false) }

    DisposableEffect(Unit) {
        MediaPlaybackService.install(context)
        val stop = MediaPlayback.observe { state = it }
        onDispose { stop() }
    }

    // متابعة تلقائية: يحفظ موضع كل وسيط أثناء التشغيل ويستأنفه عند العودة للبطاقة.
    DisposableEffect(plan.url) {
        onDispose {
            val s = MediaPlayback.state()
            if (s.url == plan.url && s.positionMs > 1500 && s.durationMs > 0 && s.positionMs < s.durationMs - 800) {
                MediaStore.rememberPosition(context, s.url, s.positionMs)
            }
        }
    }

    LaunchedEffect(state.playing) {
        var ticks = 0
        while (state.playing) {
            MediaPlayback.tick()
            if (state.url == plan.url && state.positionMs > 1500 && state.durationMs > 0 &&
                state.positionMs < state.durationMs - 800
            ) {
                ticks++
                if (ticks % 10 == 0) MediaStore.rememberPosition(context, state.url, state.positionMs)
            }
            delay(500)
        }
    }

    // يستأنف من آخر موضع محفوظ (إن كان الاستئناف مفعلاً) بدل البدء من الصفر.
    fun playHere() {
        val saved = if (MediaStore.playerSettings(context).resume) MediaStore.positionFor(context, plan.url) else 0L
        val resume = saved.coerceAtLeast(plan.startSec * 1000L)
        if (!MediaPlayback.play(context, plan.url, title, plan.startSec, resume)) onFullScreen()
    }

    val isThis = state.url == plan.url
    // نسبة الفيديو الحقيقية: بدل حشر كل مقطع في 16:9 (تُقصّ الصورة الرأسية وتبدو مشوّهة/غير واضحة)،
    // يقيس المشغّل أبعاد الفيديو الفعلية وتتكيف البطاقة عليها مع تحجيم fit بلا تشويه.
    var videoAspect by remember(plan.url) { mutableStateOf(0f) }
    DisposableEffect(isThis) {
        val exo = if (isThis) MediaPlayback.player() else null
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val w = videoSize.width * videoSize.pixelWidthHeightRatio
                val h = videoSize.height.toFloat()
                if (w > 0f && h > 0f) {
                    val swapped = videoSize.unappliedRotationDegrees % 180 != 0
                    videoAspect = (if (swapped) h / w else w / h).coerceIn(0.5f, 2.4f)
                }
            }
        }
        if (exo != null) {
            exo.addListener(listener)
            runCatching { listener.onVideoSizeChanged(exo.videoSize) }
        }
        onDispose { runCatching { exo?.removeListener(listener) } }
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF101010),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column {
            val naturalRatio = when {
                plan.engine == MediaEngine.Kind.EXO && isAudio -> 16f / 9f
                // بثّ يوتيوب المباشر (yt-dlp) يُسجَّل بنفس الرابط فيُقاس بعده الحقيقي أيضاً.
                videoAspect > 0f && isThis -> videoAspect
                else -> 16f / 9f
            }
            val stageRatio = if (sizeMode == 2) minOf(naturalRatio, 1.1f) else naturalRatio
            val widthFraction = if (sizeMode == 0) 0.6f else 1f
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Box(
                Modifier
                    .fillMaxWidth(widthFraction)
                    .aspectRatio(stageRatio)
                    .background(Color.Black)
            ) {
                when (plan.engine) {
                    MediaEngine.Kind.IMAGE -> ImageStage(url = plan.url, title = title)
                    MediaEngine.Kind.EMBED ->
                        if (embedStarted) {
                            YouTubeSmartStage(
                                url = plan.url,
                                title = title,
                                startSec = plan.startSec,
                                autoPlay = true,
                                onOpenLink = { MediaScreenHost.play(it) },
                                onReady = { }
                            )
                        } else {
                            CoverWithPlay(url = plan.url, title = title) {
                                // لا صوتان معاً: نؤقّت أي ملف يعمل قبل بدء يوتيوب.
                                MediaPlayback.pause()
                                embedStarted = true
                            }
                        }
                    MediaEngine.Kind.BROWSER -> PageStreamStage(
                        startUrl = plan.url,
                        title = title,
                        onOpenLink = { MediaScreenHost.play(it) },
                        onReady = { }
                    )
                    MediaEngine.Kind.EXO ->
                        if (isThis && MediaPlayback.player() != null) {
                            if (isAudio) {
                                // الصوت: غلاف الأغنية لا شاشة فيديو سوداء.
                                AudioArtwork(url = plan.url, modifier = Modifier.fillMaxSize())
                            } else {
                                // فيديو حيّ في البطاقة نفسها (TextureView لكي لا تسود أثناء التمرير)
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx ->
                                        (LayoutInflater.from(ctx).inflate(R.layout.lion_texture_player, null, false) as PlayerView).apply {
                                            player = MediaPlayback.player()
                                            setBackgroundColor(android.graphics.Color.BLACK)
                                        }
                                    },
                                    update = { view -> view.player = MediaPlayback.player() }
                                )
                            }
                        } else {
                            CoverWithPlay(url = plan.url, title = title) {
                                playHere()
                            }
                        }
                }
                if (state.error.isNotBlank() && isThis) {
                    Text(
                        state.error, color = Color(0xFFFFB4AB), fontSize = 10.sp,
                        modifier = Modifier.align(Alignment.BottomCenter).background(Color(0xCC000000))
                            .fillMaxWidth().padding(6.dp), maxLines = 2
                    )
                }
                // LION-MEDIA-GEAR: زر إعدادات صغير بدل الصندوق العريض (حجم/حفظ/كامل) الذي كان يغطي الفيديو.
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x99000000))
                            .clickable { menuOpen = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("⚙", color = Color.White, fontSize = 15.sp)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        // الحجم يتبدّل دوّارياً والقائمة تبقى مفتوحة لرؤية التغيير مباشرة.
                        DropdownMenuItem(
                            text = { Text("⤢ الحجم: " + listOf("صغير", "عادي", "كبير")[sizeMode]) },
                            onClick = { sizeMode = (sizeMode + 1) % 3 }
                        )
                        // الجودة (دقة العرض): سقف ارتفاع الفيديو على ExoPlayer — كان التحكم بالدقة
                        // غير موجود في التطبيق كله (LION-MEDIA-QUALITY). التلقائي يعيد التكيف بالشبكة.
                        DropdownMenuItem(
                            text = { Text("🎚 الجودة: " + state.quality) },
                            onClick = { MediaPlayback.cycleQuality() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (saving) "… جارٍ الحفظ" else "⬇ حفظ على الهاتف") },
                            onClick = {
                                menuOpen = false
                                if (!saving) {
                                    saving = true
                                    Toast.makeText(context, "يُنزَّل ثم يُحفظ على الهاتف…", Toast.LENGTH_SHORT).show()
                                    saveScope.launch {
                                        val saved = saveMediaToPhone(context, plan.url)
                                        saving = false
                                        Toast.makeText(
                                            context,
                                            saved?.let { "حُفظ في $it" } ?: "تعذّر الحفظ — تأكد من تثبيت yt-dlp والشبكة",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("⛶ شاشة كاملة") },
                            onClick = {
                                menuOpen = false
                                onFullScreen()
                            }
                        )
                    }
                }
            }
            }

            if (plan.engine == MediaEngine.Kind.EXO) {
                InlineControls(
                    title = title,
                    state = state,
                    mine = isThis,
                    onPlay = { playHere() },
                    onToggle = { MediaPlayback.toggle() },
                    onSeek = { MediaPlayback.seekTo(it) },
                    onSkip = { MediaPlayback.skip(it) },
                    onSpeed = { MediaPlayback.cycleSpeed() },
                    onMute = { MediaPlayback.setMuted(!state.muted) },
                    onStop = { MediaPlayback.stop() }
                )
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        title.ifBlank { plan.url.substringAfterLast('/') },
                        color = Color(0xFFEDEDED), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onFullScreen) { Text("فتح الشاشة", color = Color(0xFF9FD3FF), fontSize = 11.sp) }
                }
                if (plan.engine == MediaEngine.Kind.EMBED) {
                    Text(
                        if (isThis) "تشغيل مباشر: يستمر الصوت في الخلفية ويظهر الشريط المصغّر."
                        else "يوتيوب يعمل داخل البطاقة، وإن لم يستجب ينتقل تلقائياً للتشغيل المباشر عبر yt-dlp.",
                        color = Color(0xFF8A8A8A), fontSize = 9.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

/** تحكم كامل داخل البطاقة: تقديم، تشغيل، ±10، سرعة، كتم، إيقاف. */
@Composable
private fun InlineControls(
    title: String,
    state: MediaPlayback.State,
    mine: Boolean,
    onPlay: () -> Unit,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onSpeed: () -> Unit,
    onMute: () -> Unit,
    onStop: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title.ifBlank { "وسيط" },
                color = Color(0xFFEDEDED), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            if (mine && state.buffering) Text("… تحميل", color = Color(0xFF8A8A8A), fontSize = 9.sp)
        }
        if (mine) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(MediaLinks.clock(state.positionMs / 1000), color = Color(0xFF9A9A9A), fontSize = 9.sp)
                Slider(
                    value = state.progress,
                    onValueChange = { fraction ->
                        if (state.durationMs > 0) onSeek((fraction * state.durationMs).toLong())
                    },
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp).height(28.dp)
                )
                Text(MediaLinks.clock(state.durationMs / 1000), color = Color(0xFF9A9A9A), fontSize = 9.sp)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = if (mine) onToggle else onPlay) {
                Text(if (mine && state.playing) "⏸" else "▶", color = Color(0xFFEDEDED), fontSize = 15.sp)
            }
            if (mine) {
                TextButton(onClick = { onSkip(-10_000) }) { Text("⏪10", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                TextButton(onClick = { onSkip(10_000) }) { Text("10⏩", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                TextButton(onClick = onSpeed) { Text("${state.speed}×", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                TextButton(onClick = onMute) { Text(if (state.muted) "🔇" else "🔊", color = Color(0xFFEDEDED), fontSize = 11.sp) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onStop) { Text("⏹", color = Color(0xFF9A9A9A), fontSize = 11.sp) }
            } else {
                Text("اضغط لتشغيل الصوت والصورة هنا", color = Color(0xFF8A8A8A), fontSize = 9.sp)
            }
        }
    }
}

/**
 * معاينة محلية لملف صوت/فيديو على الجهاز: غلاف مدمج إن وُجد وإلا إطار من الثانية الأولى.
 * يختص بالملفات المحلية فقط: فتح رابط شبكي بـMediaMetadataRetriever قد ينزّل الملف كله.
 */
private fun localPreview(url: String): Bitmap? = runCatching {
    val path = Uri.parse(url).path ?: return@runCatching null
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(path)
        val art = retriever.embeddedPicture
        if (art != null) {
            BitmapFactory.decodeByteArray(art, 0, art.size)
        } else {
            retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    } finally {
        runCatching { retriever.release() }
    }
}.getOrNull()

/**
 * غلاف + زر تشغيل: كل المساحة قابلة للضغط.
 * يوتيوب: صورة المقطع من i.ytimg.com. ملف محلي: غلاف/إطار من الملف نفسه. صورة: نفسها.
 */
@Composable
private fun CoverWithPlay(url: String, title: String, onPlay: () -> Unit) {
    var thumb by remember(url) { mutableStateOf<Any?>(null) }
    LaunchedEffect(url) {
        val ref = MediaLinks.classify(url)
        thumb = when {
            ref != null && ref.needsEmbed && ref.id.isNotBlank() -> MediaLinks.thumbUrl(ref.id)
            ref?.kind == MediaLinks.Kind.IMAGE -> url
            ref != null && url.startsWith("file://") -> withContext(Dispatchers.IO) { localPreview(url) }
            else -> null
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF232323), Color(0xFF0B0B0B))))
            .clickable(onClick = onPlay)
    ) {
        if (thumb != null) {
            // Fit لا Crop: الغلاف يظهر كاملاً بلا قصّ أو تمطيط (كان Crop يشوّه إطارات الملفات الرأسية).
            AsyncImage(
                model = thumb, contentDescription = title, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x22000000), Color(0xBB000000)))))
        }
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(58.dp).clip(RoundedCornerShape(50)).background(Color(0xCC000000)),
                contentAlignment = Alignment.Center
            ) {
                Text("▶", color = Color.White, fontSize = 24.sp)
            }
            if (title.isNotBlank()) {
                Text(
                    title, color = Color.White, fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp, start = 8.dp, end = 8.dp)
                )
            }
        }
    }
}

/**
 * شريط تشغيل مصغّر أسفل المحادثة: يظهر ما دام هناك صوت/فيديو يعمل، فتعرف دائماً ما يُسمع وتتحكم به
 * بضغطة واحدة دون مغادرة المحادثة.
 */
@Composable
internal fun MiniPlayerBar(
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var state by remember { mutableStateOf(MediaPlayback.state()) }
    DisposableEffect(Unit) {
        val stop = MediaPlayback.observe { state = it }
        onDispose { stop() }
    }
    if (!state.active) return
    Surface(
        color = Color(0xFF141414),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp)) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF242424))
                        .clickableNoRipple { onOpen(state.url) },
                    contentAlignment = Alignment.Center
                ) { Text("♪", color = Color(0xFFFFD54F), fontSize = 16.sp) }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).clickableNoRipple { onOpen(state.url) }) {
                    Text(
                        state.title.ifBlank { state.url.substringAfterLast('/') },
                        color = Color(0xFFEDEDED), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        (if (state.playing) "يعمل الآن" else "متوقف") +
                            if (state.durationMs > 0) " · ${MediaLinks.clock(state.positionMs / 1000)}" else "",
                        color = Color(0xFF9A9A9A), fontSize = 9.sp, maxLines = 1
                    )
                }
                TextButton(onClick = { MediaPlayback.skip(-10_000) }) { Text("⏪", color = Color(0xFFEDEDED), fontSize = 13.sp) }
                TextButton(onClick = { MediaPlayback.toggle() }) {
                    Text(if (state.playing) "⏸" else "▶", color = Color(0xFFEDEDED), fontSize = 15.sp)
                }
                TextButton(onClick = { MediaPlayback.skip(10_000) }) { Text("⏩", color = Color(0xFFEDEDED), fontSize = 13.sp) }
                TextButton(onClick = { MediaPlayback.stop() }) { Text("✕", color = Color(0xFF9A9A9A), fontSize = 12.sp) }
            }
            Slider(
                value = state.progress,
                onValueChange = { fraction -> if (state.durationMs > 0) MediaPlayback.seekTo((fraction * state.durationMs).toLong()) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(18.dp)
            )
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = MutableInteractionSource(),
        indication = null,
        onClick = onClick
    )
