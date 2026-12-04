package com.lion.ai.ui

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
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.lion.ai.media.MediaEngine
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.MediaPlayback
import com.lion.ai.media.MediaPlaybackService
import kotlinx.coroutines.delay

/**
 * مشغّل داخل الدردشة يعمل فعلاً — صوت وصورة وحركة، ويتابع العمل بعد مغادرة البطاقة.
 *
 * الخلل الذي يعالجه هذا الملف (بلغة المستخدم):
 *  «اطلب يوتيوب/فيلم يظهر في شاشة المحادثة، وإذا ضغطت عليه لا يعمل إلا في وضع ملء الشاشة،
 *   كصورة فقط وعليها زر تشغيل، بلا صوت ولا حركة، وحتى لو اشتغل يوقف المحادثة نهائياً.»
 *
 * الأسباب الحقيقية:
 *  1. البطاقة كانت غلافاً (thumbnail) فقط، والضغط يفتح شاشة كاملة — لا تشغيل داخل المحادثة.
 *  2. المشغّل الكامل (ExoPlayer) كان يُنشأ داخل Composable ويُحرَّر عند مغادرة الشاشة،
 *     فتوقف الصوت بمجرد العودة إلى المحادثة.
 *  3. مسرح الصورة/الفيديو كان يعرض الصورة قبل التشغيل (يبدو «واجهة شكلية»).
 *
 * الحل:
 *  - [InlineMediaPlayer]: مسرح حقيقي داخل البطاقة (فيديو بـPlayerView / صوت بغلاف وتقدّم /
 *    يوتيوب بتضمين WebView) مع أزرار تحكم كاملة، بلا مغادرة المحادثة.
 *  - التشغيل يمرّ عبر [MediaPlayback] المشترك + [MediaPlaybackService]، فيستمر بالخلفية
 *    ويظهر عنصر تحكم مصغّر أسفل الشاشة ([MiniPlayerBar]) بعد التمرير بعيداً.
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
    var state by remember { mutableStateOf(MediaPlayback.state()) }
    var playerReady by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        MediaPlaybackService.install(context)
        val stop = MediaPlayback.observe { state = it }
        onDispose { stop() }
    }

    // لا نبدأ التشغيل تلقائياً بلا طلب المستخدم (توفير بيانات)، لكن إن كان نفس الرابط يعمل
    // الآن فالبطاقة تعرض حالته الحقيقية بدل غلاف جامد.
    LaunchedEffect(resolvedUrl) {
        if (state.url == plan.url) playerReady = true
    }
    LaunchedEffect(state.playing) {
        while (state.playing) {
            MediaPlayback.tick()
            delay(500)
        }
    }

    val isThis = state.url == plan.url
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF101010),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (plan.engine == MediaEngine.Kind.EXO) 16f / 9f else 16f / 9f)
                    .background(Color.Black)
            ) {
                when {
                    plan.engine == MediaEngine.Kind.IMAGE -> ImageStage(url = plan.url, title = title)
                    plan.engine == MediaEngine.Kind.EMBED ->
                        YouTubeStage(
                            url = plan.url,
                            startSec = plan.startSec,
                            autoPlay = playerReady,
                            onOpenLink = { MediaScreenHost.play(it) },
                            onReady = { }
                        )
                    plan.engine == MediaEngine.Kind.BROWSER -> BrowserStage(
                        startUrl = plan.url,
                        onOpenLink = { MediaScreenHost.play(it) },
                        onReady = { }
                    )
                    else -> if (isThis && MediaPlayback.player() != null) {
                        // فيديو حيّ في البطاقة نفسها
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = MediaPlayback.player()
                                    useController = false
                                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                    setBackgroundColor(android.graphics.Color.BLACK)
                                }
                            },
                            update = { view -> view.player = MediaPlayback.player() }
                        )
                    } else {
                        CoverWithPlay(url = plan.url, title = title) {
                            if (MediaPlayback.play(context, plan.url, title, plan.startSec)) {
                                playerReady = true
                            } else {
                                onFullScreen()
                            }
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
                Surface(
                    color = Color(0xAA000000), shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                ) {
                    TextButton(onClick = onFullScreen) {
                        Text("⛶ كامل", color = Color.White, fontSize = 10.sp)
                    }
                }
            }

            if (plan.engine == MediaEngine.Kind.EXO) {
                InlineControls(
                    title = title,
                    state = state,
                    mine = isThis,
                    onPlay = {
                        if (!MediaPlayback.play(context, plan.url, title, plan.startSec)) onFullScreen()
                    },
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
                        "يوتيوب يعمل داخل البطاقة. الصوت يتوقف إن غادرت التطبيق (قيد التضمين نفسه) — " +
                            "للاستماع في الخلفية: نزّل الملف من المكتبة أو استخدم رابطاً مباشراً.",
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

/** غلاف + زر تشغيل حقيقي (الصوت يبدأ فوراً من نفس البطاقة). */
@Composable
private fun CoverWithPlay(url: String, title: String, onPlay: () -> Unit) {
    var thumb by remember(url) { mutableStateOf("") }
    LaunchedEffect(url) {
        val ref = MediaLinks.classify(url)
        if (ref != null && ref.needsEmbed && ref.id.isNotBlank()) {
            // الغلاف يُجلب من يوتيوب مباشرة بلا انتظار بيانات العنوان (أسرع وأبسط).
            thumb = MediaLinks.thumbUrl(ref.id)
        } else if (ref?.kind == MediaLinks.Kind.IMAGE) {
            thumb = url
        }
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF232323), Color(0xFF0B0B0B))))) {
        if (thumb.isNotBlank()) {
            AsyncImage(
                model = thumb, contentDescription = title, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x22000000), Color(0xBB000000)))))
        }
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(58.dp).clip(RoundedCornerShape(50)).background(Color(0xCC000000)),
                contentAlignment = Alignment.Center
            ) {
                TextButton(onClick = onPlay) { Text("▶", color = Color.White, fontSize = 24.sp) }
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
 * شريط تشغيل مصغّر أسفل المحادثة: يظهر ما دام هناك صوت/فيديو يعمل، فتعرف دائماً ما يُسمع
 * وتتحكم به بضغطة واحدة دون مغادرة المحادثة.
 */
@Composable
internal fun MiniPlayerBar(
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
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
