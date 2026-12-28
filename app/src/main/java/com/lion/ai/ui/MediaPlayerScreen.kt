package com.lion.ai.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebChromeClient.CustomViewCallback
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.MediaPlayback
import com.lion.ai.media.MediaPlaybackService
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaProbe
import com.lion.ai.media.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * شاشة التلفزيون: مشغّل واحد موحّد لكل أنواع الوسائط.
 *
 * المسارح:
 *  - **يوتيوب**: WebView بتضمين `youtube-nocookie` (بلا كوكيز تتبّع)، مع تكبير حقيقي للتضمين
 *    (onShowCustomView) ودعم ملء الشاشة، وقوائم تشغيل وبث مباشر.
 *  - **ملف مباشر (فيديو)**: ExoPlayer داخل PlayerView مع تحكم كامل (تقديم، ±10، سرعة، كتم، تكرار)
 *    واستئناف من الموضع المحفوظ سابقاً.
 *  - **صوت**: نفس ExoPlayer مع غلاف وعنوان، ويستمر أثناء التنقل داخل الشاشة.
 *  - **صورة**: عرض بملء الشاشة مع تكبير/تحريك بإيماءتين وأزرار +/- وحفظ ومشاركة.
 *  - **متصفح داخلي**: بحث يوتيوب وصفحات المصادر الحيّة، وأي رابط فيديو يُلتقط ليُشغَّل هنا.
 *
 * التحكم العام: تصغير/تكبير (صغيرة/عريضة/ملء الشاشة)، رجوع متدرّج، إبقاء الشاشة مضاءة، وتحويل
 * الشاشة تلقائياً للأفقي في الفيديو (ويُعاد كما كان عند الإغلاق).
 */
@Composable
fun MediaPlayerScreen(
    request: MediaRequest,
    onClose: () -> Unit,
    onOpenLibrary: (() -> Unit)? = null,
    onRecord: (String, String, String) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val activity = context as? Activity
        var window by remember(request) { mutableStateOf(MediaWindowSize.FULL) }
    // تحكم حرّ بحجم المسرح داخل التطبيق (نسبة من العرض/الارتفاع) بدل ثلاث حالات ثابتة فقط.
    var stageW by remember(request) { mutableFloatStateOf(1f) }
    var stageH by remember(request) { mutableFloatStateOf(1f) }
    // ملاءمة الصورة: fit (كاملة بلا قصّ) / zoom (ملء مع قصّ) / stretch (تمطيط).
    var fitMode by remember(request) { mutableStateOf(MediaFitMode.FIT) }
    // الجودة المعتمدة حالياً (تُحدّث من شرائح التحكم وتُطبّق على المشغّل الموحّد).
    var qualityLabel by remember { mutableStateOf(MediaPlayback.state().quality) }
    var mode by remember(request) { mutableStateOf(request.mode) }
    // حلّ المسار النسبي (media/… uploads/…) إلى file:// مطلق عند الدخول — بلا هذا لا يُشغّل
    // ملف المكتبة/الأدوات في الشاشة المستقلة أيضاً.
    var url by remember(request) { mutableStateOf(MediaPaths.resolve(context, request.url)) }
    var title by remember(request) { mutableStateOf(request.title) }
    // مؤشر التحميل معنون ليوتيوب فقط (WebView يصير جاهزاً عبر onReady)؛ مشغّل الملفات/الصوت
    // والصور يظهر فوراً وكان السبينر يغطيه لأن loading لا يُصفَّر أبداً لهذه المسرحات.
    var loading by remember(request) { mutableStateOf(request.mode == MediaScreenMode.YOUTUBE) }
    var probeText by remember { mutableStateOf("") }
    var showLibrary by remember { mutableStateOf(false) }
    var startSec by remember(request) { mutableStateOf(request.startSec) }
    val scope = rememberCoroutineScope()
    val settings = remember { MediaStore.playerSettings(context) }
    val resumeMs = remember(request) {
        // المطابقة على المسار المحلول: المكتبة تعيد مساراً نسبياً والتشغيل يحفظ file:// مطلق.
        val resolvedUrl = MediaPaths.resolve(context, request.url)
        if (settings.resume) MediaStore.positionFor(context, resolvedUrl) else 0L
    }

    // عرضي (افتراضي) أو طولي في ملء الشاشة؛ النافذتان الصغيرة والعريضة تتبعان الجهاز.
    var portraitFull by remember(request) { mutableStateOf(false) }
    DisposableEffect(mode, window, portraitFull) {
        val previous = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        runCatching {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            // الأفقي للفيديو فقط (يوتيوب/ملف). الصوت والصورة تبقى عمودياً — كان الصوت
            // يقلب الشاشة أفقياً بلا داعٍ فيبدو المشغل مكسوراً.
            if (window == MediaWindowSize.FULL &&
                (mode == MediaScreenMode.DIRECT || mode == MediaScreenMode.YOUTUBE)
            ) {
                activity?.requestedOrientation = if (portraitFull) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
        onDispose {
            runCatching {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity?.requestedOrientation = previous
            }
        }
    }

    BackHandler {
        when {
            showLibrary -> showLibrary = false
            window != MediaWindowSize.SMALL -> window = MediaWindowSize.SMALL
            else -> onClose()
        }
    }

    fun open(next: String, nextTitle: String = "", start: Int = 0) {
        val resolved = MediaScreenRoutes.request(MediaPaths.resolve(context, next), nextTitle, start) ?: return
        url = resolved.url
        mode = resolved.mode
        title = resolved.title
        startSec = resolved.startSec
        loading = resolved.mode == MediaScreenMode.YOUTUBE
        probeText = ""
        showLibrary = false
        if (resolved.mode == MediaScreenMode.DIRECT || resolved.mode == MediaScreenMode.AUDIO) {
            scope.launch {
                val probe = withContext(Dispatchers.IO) { MediaProbe.check(resolved.url) }
                probeText = probe.summary()
            }
        }
        onRecord(objectUrlForRecord(resolved.url), resolved.url, resolved.title)
    }

    Surface(color = Color(0xFF070707), modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // ==== شريط العنوان والتحكم بالحجم ====
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onClose) { Text("✕", color = Color(0xFFEDEDED), fontSize = 16.sp) }
                Column(Modifier.weight(1f).clickable { window = window.next() }) {
                    Text(
                        title.ifBlank { url.substringAfterLast('/').ifBlank { "شاشة التلفزيون" } },
                        color = Color(0xFFEDEDED), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${modeLabel(mode)} · ${window.label} · اضغط للتبديل",
                        color = Color(0xFF8A8A8A), fontSize = 9.sp, maxLines = 1
                    )
                }
                if (window == MediaWindowSize.FULL &&
                    (mode == MediaScreenMode.DIRECT || mode == MediaScreenMode.YOUTUBE)
                ) {
                    TextButton(onClick = { portraitFull = !portraitFull }) {
                        Text("⟳", color = Color(0xFFEDEDED), fontSize = 16.sp)
                    }
                }
                TextButton(onClick = { window = window.next() }) {
                    Text(window.icon, color = Color(0xFFEDEDED), fontSize = 16.sp)
                }
                if (onOpenLibrary != null) {
                    TextButton(onClick = { showLibrary = !showLibrary }) {
                        Text("📂", color = Color(0xFFEDEDED), fontSize = 15.sp)
                    }
                }
                TextButton(onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    runCatching { context.startActivity(intent) }
                }) { Text("↗", color = Color(0xFF8A8A8A), fontSize = 14.sp) }
            }

            // ==== المسرح ====
                        // النسبة المختارة من المستخدم تُضرب في حجم الحالة الأساسية، فيتوسّع المسرح أفقياً
            // أو رأسياً جزئياً داخل التطبيق بلا تدوير الشاشة ولا الخروج منها.
            val stageModifier = when (window) {
                MediaWindowSize.FULL -> Modifier.fillMaxWidth(stageW).fillMaxHeight(stageH)
                MediaWindowSize.WIDE -> Modifier.fillMaxWidth(stageW).aspectRatio(16f / 9f)
                MediaWindowSize.SMALL -> Modifier.fillMaxWidth(stageW).aspectRatio(16f / 9f).fillMaxHeight(0.45f * stageH)
            }
            Box(Modifier.fillMaxWidth().then(if (window == MediaWindowSize.FULL) Modifier.fillMaxSize() else Modifier)) {
                if (showLibrary) {
                    MediaLibrarySheet(
                        onPick = { entry -> open(entry.path, entry.name) },
                        onClose = { showLibrary = false }
                    )
                } else {
                    Box(stageModifier.background(Color.Black)) {
                        when (mode) {
                            MediaScreenMode.YOUTUBE -> YouTubeSmartStage(
                                url = url,
                                title = title,
                                startSec = startSec,
                                autoPlay = request.autoPlay,
                                onOpenLink = { link -> open(link) },
                                onReady = { loading = false }
                            )
                            MediaScreenMode.DIRECT -> DirectStage(
                                url = url,
                                title = title,
                                resumeMs = resumeMs,
                                muted = settings.muted,
                                speed = settings.speed,
                                                                audioOnly = false,
                                autoPlay = request.autoPlay,
                                fitMode = fitMode,
                                probeText = probeText,
                                onPosition = { ms -> MediaStore.rememberPosition(context, url, ms) },
                                onError = { message -> probeText = message },
                                onSave = { saveToDevice(context, url) }
                            )
                            MediaScreenMode.AUDIO -> DirectStage(
                                url = url,
                                title = title,
                                resumeMs = resumeMs,
                                muted = settings.muted,
                                speed = settings.speed,
                                                                audioOnly = true,
                                autoPlay = request.autoPlay,
                                fitMode = fitMode,
                                probeText = probeText,
                                onPosition = { ms -> MediaStore.rememberPosition(context, url, ms) },
                                onError = { message -> probeText = message },
                                onSave = { saveToDevice(context, url) }
                            )
                            MediaScreenMode.IMAGE -> ImageStage(url = url, title = title)
                            MediaScreenMode.BROWSER -> PageStreamStage(
                                startUrl = url,
                                title = title,
                                onOpenLink = { link -> open(link) },
                                onReady = { loading = false }
                            )
                        }
                        if (loading && mode == MediaScreenMode.YOUTUBE) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Color(0xFFEDEDED))
                            }
                        }
                    }
                }
            }

                        // ==== تحكم بحجم الصورة داخل التطبيق (عرض/ارتفاع/ملاءمة) ====
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("عرض", color = Color(0xFF8A8A8A), fontSize = 9.sp)
                Slider(
                    value = stageW,
                    onValueChange = { stageW = it },
                    valueRange = MediaStageSize.MIN_W..1f,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                )
                Text("ارتفاع", color = Color(0xFF8A8A8A), fontSize = 9.sp)
                Slider(
                    value = stageH,
                    onValueChange = { stageH = it },
                    valueRange = MediaStageSize.MIN_H..1f,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
                )
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = {
                    stageW = MediaStageSize.FULL.widthFraction
                    stageH = MediaStageSize.FULL.heightFraction
                    window = MediaWindowSize.FULL
                }) { Text("⛶ كامل", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                TextButton(onClick = {
                    stageW = MediaStageSize.WIDE.widthFraction
                    stageH = MediaStageSize.WIDE.heightFraction
                    window = MediaWindowSize.WIDE
                }) { Text("▬ عريض", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                TextButton(onClick = {
                    stageW = MediaStageSize.SMALL.widthFraction
                    stageH = MediaStageSize.SMALL.heightFraction
                    window = MediaWindowSize.SMALL
                }) { Text("▭ صغير", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                TextButton(onClick = { fitMode = fitMode.next() }) {
                    Text(fitMode.label, color = Color(0xFFEDEDED), fontSize = 10.sp)
                }
                // الجودة (دقة العرض): نفس سقف ExoPlayer في البطاقة والشاشة — القائمة التي كانت
                // تحمل الحجم فقط لم تكن تتحكم بالدقة إطلاقاً (LION-MEDIA-QUALITY).
                TextButton(onClick = { qualityLabel = MediaPlayback.cycleQuality() }) {
                    Text("🎚 الجودة: " + qualityLabel, color = Color(0xFFEDEDED), fontSize = 10.sp)
                }
            }

            // ==== بحث/رابط سريع داخل الشاشة (يعمل مع أي مزود) ====
            var searchText by remember { mutableStateOf("") }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    singleLine = true,
                    placeholder = { Text("اسم أغنية/فيلم أو رابط…", color = Color(0xFF6A6A6A), fontSize = 11.sp) },
                    modifier = Modifier.weight(1f).height(48.dp),
                    textStyle = TextStyle(color = Color(0xFFEDEDED), fontSize = 11.sp)
                )
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = {
                    val text = searchText.trim()
                    if (text.isEmpty()) return@TextButton
                    if (MediaLinks.classify(text) != null) open(text)
                    else open(MediaLinks.youTubeSearchUrl(text), text)
                }) { Text("▶", color = Color(0xFFEDEDED), fontSize = 15.sp) }
            }
        }
    }
}

private fun modeLabel(mode: MediaScreenMode): String = when (mode) {
    MediaScreenMode.YOUTUBE -> "يوتيوب"
    MediaScreenMode.DIRECT -> "فيديو"
    MediaScreenMode.AUDIO -> "صوت"
    MediaScreenMode.IMAGE -> "صورة"
    MediaScreenMode.BROWSER -> "متصفح"
}

private fun objectUrlForRecord(url: String): String = if (url.contains("://")) url else ""

/** حفظ وسيط في تنزيلات الجهاز (من الشاشة مباشرة). */
private fun saveToDevice(context: android.content.Context, url: String) {
    val file = if (url.startsWith("file://")) java.io.File(Uri.parse(url).path ?: "") else null
    if (file != null && file.isFile) {
        val saved = com.lion.ai.data.FileDelivery.saveFile(context, file)
        android.widget.Toast.makeText(
            context,
            saved?.let { "حُفظ في $it" } ?: "تعذّر الحفظ",
            android.widget.Toast.LENGTH_LONG
        ).show()
    } else {
        // رابط شبكي: الجلب عبر [MediaDownloader] (مُحيل متصفح + كوكيز + تحويلات + سقف فيديو)
        // ثم الحفظ في التنزيلات — كان openStream() الخام يُرَدّ بـ403 من أغلب خوادم الفيديو.
        android.widget.Toast.makeText(context, "يُنزَّل ثم يُحفظ…", android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            val target = com.lion.ai.data.MediaDownloader.toWorkspace(context, url)
            val saved = target?.let { com.lion.ai.data.FileDelivery.saveFile(context, it) }
            // النسخة في media/ تبقى ضمن المكتبة (المزودون يرجعون إليها بأدوات الوسائط).
            android.widget.Toast.makeText(
                context,
                saved?.let { "حُفظ في $it" } ?: "تعذّر تنزيل الملف",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }.start()
    }
}

// ===== مسرح يوتيوب =====

@Composable
internal fun YouTubeStage(
    url: String,
    startSec: Int,
    autoPlay: Boolean,
    onOpenLink: (String) -> Unit,
    onReady: () -> Unit,
    /** إن مُرِّر: يتولى المستدعي الفشل (تحويل تلقائي للتشغيل المباشر) ولا تُعرض لوحة الخطأ هنا. */
    onFailed: ((Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var holder by remember { mutableStateOf<FrameLayout?>(null) }
    var fullscreenView by remember { mutableStateOf<android.view.View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    fun exitFullscreen() {
        val view = fullscreenView ?: return
        fullscreenView = null
        runCatching { (activity?.window?.decorView as? FrameLayout)?.removeView(view) }
        runCatching { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN) }
        runCatching { fullscreenCallback?.onCustomViewHidden() }
        fullscreenCallback = null
    }

    // زر الرجوع يخرج من التكبير أولاً.
    BackHandler(enabled = fullscreenView != null) { exitFullscreen() }
    val embed = remember(url, startSec) {
        val id = MediaLinks.youtubeId(url)
        val list = MediaLinks.playlistId(url)
        when {
            id.isNotBlank() && list.isNotBlank() ->
                MediaLinks.embedUrl(id, startSec, autoPlay) + "&list=$list"
            id.isNotBlank() -> MediaLinks.embedUrl(id, startSec, autoPlay)
            list.isNotBlank() -> MediaLinks.playlistEmbedUrl(list, autoPlay)
            else -> url
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // لا صوت يبقى يعمل ولا عرض مكبَّر يبقى عالقاً بعد إغلاق الشاشة.
            exitFullscreen()
        }
    }

    LaunchedEffect(embed) { onReady() }

    // آخر تضمين طُلب تحميله، وكود خطأ مشغّل يوتيوب (0 = سليم). سابقاً كان التحميل بـloadUrl على /embed/
    // بلا Referer فيرفضه يوتيوب بخطأ 153 وتبقى الساحة سوداء بلا أي رسالة (شكوى «شاشة سوداء لا صوت ولا صورة»).
    var requested by remember { mutableStateOf("") }
    var ytError by remember { mutableStateOf(0) }
    var ytReady by remember { mutableStateOf(false) }
    val webViewVersion = remember {
        runCatching { android.webkit.WebView.getCurrentWebViewPackage()?.versionName }.getOrNull().orEmpty()
    }
    // مؤقّت كشف الصمت: إن لم يرد مشغّل يوتيوب بنجاح ولا بخطأ خلال 10 ثوانٍ (سكربت محجوب، WebView قديم، الشبكة)
    // نُظهر ذلك صراحةً بدل شاشة سوداء بلا رسالة.
    LaunchedEffect(ytError) { if (ytError != 0) onFailed?.invoke(ytError) }
    LaunchedEffect(requested) {
        ytReady = false
        kotlinx.coroutines.delay(10_000)
        if (!ytReady && ytError == 0) ytError = -3
    }

    /** فيديو/قائمة يوتيوب: صفحة IFrame API بأصل يوتيوب (مُحيل صالح)؛ غير ذلك رابط عادي. */
    fun loadEmbed(web: WebView, target: String, auto: Boolean, start: Int) {
        val id = MediaLinks.youtubeId(target)
        val list = MediaLinks.playlistId(target)
        if (id.isBlank() && list.isBlank()) {
            web.loadUrl(target)
            return
        }
        ytError = 0
        val saved = if (MediaStore.playerSettings(context).resume) (MediaStore.positionFor(context, target) / 1000).toInt() else 0
        val from = if (start > 0) start else saved
        web.loadDataWithBaseURL(
            MediaLinks.EMBED_BASE,
            MediaLinks.embedPage(id, list, from, auto),
            "text/html", "utf-8", null
        )
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    holder = this
                    val web = WebView(ctx).apply {
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun ready(code: Int) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    ytReady = true
                                    ytError = 0
                                }
                            }

                            @android.webkit.JavascriptInterface
                            fun time(sec: Int) {
                                MediaStore.rememberPosition(context, url, sec * 1000L)
                            }

                            @android.webkit.JavascriptInterface
                            fun error(code: Int) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    ytError = if (code == 0) -2 else code
                                }
                            }
                        }, "LionYT")
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.loadsImagesAutomatically = true
                        setBackgroundColor(android.graphics.Color.BLACK)
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowCustomView(view: android.view.View?, callback: CustomViewCallback?) {
                                if (view == null) return
                                val decor = activity?.window?.decorView as? FrameLayout ?: return
                                fullscreenView = view
                                fullscreenCallback = callback
                                view.layoutParams = FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                                decor.addView(view)
                                runCatching {
                                    activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                                }
                            }

                            override fun onHideCustomView() {
                                exitFullscreen()
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                if (target.isBlank()) return false
                                if (target.startsWith("intent:") || target.startsWith("vnd.youtube") || target.startsWith("market:")) {
                                    return true
                                }
                                // التنقل إلى فيديو آخر داخل الشاشة يبقى هنا (بلا فتح متصفح خارجي).
                                if (MediaLinks.youtubeId(target).isNotBlank() || MediaLinks.playlistId(target).isNotBlank()) {
                                    view?.let { loadEmbed(it, target, true, MediaLinks.startSeconds(target)) }
                                    return true
                                }
                                if (!MediaLinks.isYouTubeHost(target)) {
                                    onOpenLink(target)
                                    return true
                                }
                                return false
                            }

                            @Deprecated("Deprecated in Java")
                            override fun shouldOverrideUrlLoading(view: WebView?, target: String?): Boolean {
                                val link = target.orEmpty()
                                if (MediaLinks.youtubeId(link).isNotBlank()) {
                                    view?.let { loadEmbed(it, link, true, MediaLinks.startSeconds(link)) }
                                    return true
                                }
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                // إخفاء الهيكل العلوي لتجربة أقرب لشاشة تلفزيون.
                                view?.evaluateJavascript(
                                    "(function(){try{var s=document.createElement('style');" +
                                        "s.innerHTML='.ytp-chrome-top,.ytp-watermark,.ytp-share-button{opacity:0 !important}';" +
                                        "document.head.appendChild(s);}catch(e){}})();",
                                    null
                                )
                            }
                        }
                        requested = embed
                        loadEmbed(this, url, autoPlay, startSec)
                    }
                    addView(web)
                }
            },
            update = { frame ->
                // إعادة التحميل عند تغيّر الرابط دون إعادة بناء الـWebView (يحفظ الحالة).
                val web = frame.getChildAt(0) as? WebView ?: return@AndroidView
                if (requested != embed && embed.isNotBlank()) {
                    requested = embed
                    loadEmbed(web, url, autoPlay, startSec)
                }
            }
        )
        if (ytError != 0 && onFailed == null) {
            val reason = when (ytError) {
                101, 150, 153 -> "صاحب الفيديو يمنع تشغيله داخل التطبيقات"
                100 -> "الفيديو محذوف أو خاص"
                -1 -> "تعذّر الاتصال بيوتيوب (تحقق من الإنترنت)"
                -3 -> "مشغّل يوتيوب لم يستجب خلال 10 ثوانٍ (سكربت محجوب أو WebView قديم أو شبكة بطيئة)"
                else -> "تعذّر تشغيل الفيديو (كود $ytError)"
            } + "\n[كود $ytError · WebView ${webViewVersion.ifBlank { "؟" }}]"
            Column(
                Modifier.fillMaxSize().background(Color(0xE6000000)).padding(20.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(reason, color = Color(0xFFEDEDED), fontSize = 14.sp)
                TextButton(onClick = {
                    val watch = MediaLinks.youtubeId(url).takeIf { it.isNotBlank() }
                        ?.let { MediaLinks.watchUrl(it, startSec) } ?: url
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(watch)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }) { Text("فتح في يوتيوب", color = Color(0xFF8AB4F8), fontSize = 14.sp) }
                TextButton(onClick = {
                    holder?.let { f -> (f.getChildAt(0) as? WebView)?.let { loadEmbed(it, url, true, startSec) } }
                }) { Text("إعادة المحاولة", color = Color(0xFFB0B0B0), fontSize = 13.sp) }
            }
        }
    }

    DisposableEffect(holder) {
        onDispose {
            runCatching {
                val frame = holder ?: return@runCatching
                val web = frame.getChildAt(0) as? WebView
                web?.loadUrl("about:blank")
                web?.stopLoading()
                frame.removeAllViews()
                web?.destroy()
            }
        }
    }
}

// ===== مسرح الملفات (فيديو/صوت) =====

@Composable
internal fun DirectStage(
    url: String,
    title: String,
    resumeMs: Long,
    muted: Boolean,
    speed: Float,
        audioOnly: Boolean,
    autoPlay: Boolean = true,
    /** ملاءمة الصورة داخل المسرح: fit / zoom / stretch — يختارها المستخدم من الشاشة. */
    fitMode: MediaFitMode = MediaFitMode.FIT,
    probeText: String,
    onPosition: (Long) -> Unit,
    onError: (String) -> Unit,
    onSave: () -> Unit
) {
    val context = LocalContext.current
    var state by remember { mutableStateOf(MediaPlayback.state()) }
    var errorText by remember(url) { mutableStateOf("") }

    // الربط بالمشغّل المشترك: التشغيل يستمر بعد مغادرة الشاشة (خدمة أمامية + مشغّل واحد).
    DisposableEffect(url) {
        MediaPlaybackService.install(context)
        val stop = MediaPlayback.observe { st ->
            state = st
            if (st.url == url && st.error.isBlank()) errorText = ""
            if (st.url == url && st.error.isNotBlank() && errorText.isBlank()) {
                errorText = st.error
                onError(st.error)
            }
            if (st.url == url && st.positionMs > 0) onPosition(st.positionMs)
        }
        // موضع مستأنَف من الجلسة السابقة — يُطبَّق مرة واحدة عند أول تشغيل.
        if (resumeMs > 0 && MediaPlayback.state().url != url) {
            MediaPlayback.play(context, url, title)
            MediaPlayback.seekTo(resumeMs)
        }
        onDispose {
            stop()
            val last = MediaPlayback.state()
            if (MediaPlayback.stillWanted(last.url, url) && last.positionMs > 0) onPosition(last.positionMs)
        }
    }

    // تشغيل تلقائي عند فتح الشاشة من الدردشة/المكتبة/الكبسولة — كان المستخدم يضغط ▶ مجدداً
    // داخل الشاشة رغم أنه طلب التشغيل أصلاً. الاستئناف المحفوظ يُطبّق في الـDisposableEffect أعلاه.
    LaunchedEffect(url, autoPlay) {
        if (autoPlay && resumeMs <= 0L && MediaPlayback.state().url != url) {
            MediaPlayback.play(context, url, title)
        }
    }

    LaunchedEffect(state.playing) {
        while (MediaPlayback.state().active) {
            MediaPlayback.tick()
            delay(1000)
        }
    }

    val mine = state.url == url
    Column(Modifier.fillMaxSize()) {
        if (errorText.isNotBlank() || probeText.isNotBlank()) {
            Text(
                errorText.ifBlank { probeText },
                color = Color(0xFFEF9A9A), fontSize = 10.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (!audioOnly && mine) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = MediaPlayback.player()
                            useController = true
                            // fit صريح: الفيديو يُحجَّم بنسبته الحقيقية داخل المساحة بلا تمطيط أو قصّ
                            // (كانت الشاشة تبدو «مشوّهة» مع مقاطع لا تناسب 16:9).
                                                        resizeMode = fitMode.toResizeMode()
                            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                            setBackgroundColor(android.graphics.Color.BLACK)
                        }
                    },
                                        update = { view ->
                        view.player = MediaPlayback.player()
                        view.resizeMode = fitMode.toResizeMode()
                    }
                )
            } else if (audioOnly) {
                AudioArtwork(url = url, modifier = Modifier.fillMaxSize())
            } else {
                // لم يبدأ التشغيل بعد: زر واحد صريح بدل صورة جامدة تبدو «واجهة شكلية».
                Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0B)), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { MediaPlayback.play(context, url, title, resumeMs.toInt() / 1000) }) {
                        Text("▶ تشغيل", color = Color(0xFFEDEDED), fontSize = 18.sp)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(MediaLinks.clock(state.positionMs / 1000), color = Color(0xFF9A9A9A), fontSize = 10.sp)
            Slider(
                value = state.progress,
                onValueChange = { fraction ->
                    if (state.durationMs > 0) MediaPlayback.seekTo((fraction * state.durationMs).toLong())
                },
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
            )
            Text(MediaLinks.clock(state.durationMs / 1000), color = Color(0xFF9A9A9A), fontSize = 10.sp)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = {
                if (!mine) MediaPlayback.play(context, url, title, resumeMs.toInt() / 1000)
                else MediaPlayback.toggle()
            }) { Text(if (mine && state.playing) "⏸" else "▶", color = Color(0xFFEDEDED), fontSize = 15.sp) }
            TextButton(onClick = { MediaPlayback.skip(-10_000) }) { Text("⏪ 10", color = Color(0xFFEDEDED), fontSize = 11.sp) }
            TextButton(onClick = { MediaPlayback.skip(10_000) }) { Text("10 ⏩", color = Color(0xFFEDEDED), fontSize = 11.sp) }
            TextButton(onClick = { MediaPlayback.cycleSpeed() }) { Text("${state.speed}×", color = Color(0xFFEDEDED), fontSize = 11.sp) }
            TextButton(onClick = { MediaPlayback.setMuted(!state.muted) }) {
                Text(if (state.muted) "🔇" else "🔊", color = Color(0xFFEDEDED), fontSize = 13.sp)
            }
            TextButton(onClick = onSave) { Text("⬇️ حفظ", color = Color(0xFFB0B0B0), fontSize = 11.sp) }
            TextButton(onClick = { MediaPlayback.stop() }) { Text("⏹ إيقاف", color = Color(0xFFB0B0B0), fontSize = 11.sp) }
        }
    }
}

/** تحويل اختيار المستخدم للملاءمة إلى وضع PlayerView الفعلي. */
internal fun MediaFitMode.toResizeMode(): Int = when (this) {
    MediaFitMode.FIT -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
    MediaFitMode.ZOOM -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    MediaFitMode.STRETCH -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
}

/** غلاف الصوت: صورة مدمجة إن وُجدت، وإلا لوحة أنيقة بالاسم. */
@Composable
internal fun AudioArtwork(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val artwork = remember(url) {
        runCatching {
            val file = if (url.startsWith("file://")) java.io.File(Uri.parse(url).path ?: "") else null
            if (file == null || !file.isFile) return@runCatching null
            val retriever = android.media.MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val bytes = retriever.embeddedPicture
            retriever.release()
            bytes
        }.getOrNull()
    }
    Box(
        modifier.background(Brush.verticalGradient(listOf(Color(0xFF1C1C1C), Color(0xFF080808)))),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (artwork != null) {
                AsyncImage(
                    model = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(150.dp).clip(RoundedCornerShape(14.dp))
                )
            } else {
                Box(
                    Modifier.size(120.dp).clip(RoundedCornerShape(50)).background(Color(0xFF262626)),
                    contentAlignment = Alignment.Center
                ) { Text("🎵", fontSize = 46.sp) }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                url.substringAfterLast('/').substringBefore('?').ifBlank { "صوت" },
                color = Color(0xFFEDEDED), fontSize = 12.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
    }
}

// ===== مسرح الصور =====

@Composable
internal fun ImageStage(url: String, title: String) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = url,
            contentDescription = title,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY
                )
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        if (scale > 1f) {
                            offsetX += pan.x
                            offsetY += pan.y
                        } else {
                            offsetX = 0f
                            offsetY = 0f
                        }
                    }
                }
        )
        Column(Modifier.align(Alignment.BottomCenter)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { scale = (scale - 0.5f).coerceAtLeast(1f) }) {
                    Text("−", color = Color(0xFFEDEDED), fontSize = 18.sp)
                }
                TextButton(onClick = { scale = (scale + 0.5f).coerceAtMost(6f) }) {
                    Text("＋", color = Color(0xFFEDEDED), fontSize = 16.sp)
                }
                TextButton(onClick = { scale = 1f; offsetX = 0f; offsetY = 0f }) {
                    Text("ملاءمة", color = Color(0xFFB0B0B0), fontSize = 11.sp)
                }
                TextButton(onClick = { saveToDevice(context, url) }) {
                    Text("⬇️ حفظ", color = Color(0xFFB0B0B0), fontSize = 11.sp)
                }
                TextButton(onClick = { scope.launch(Dispatchers.IO) { shareImage(context, url) } }) {
                    Text("🔗 مشاركة", color = Color(0xFFB0B0B0), fontSize = 11.sp)
                }
            }
        }
    }
}

private fun shareImage(context: android.content.Context, url: String) {
    runCatching {
        val file = if (url.startsWith("file://")) java.io.File(Uri.parse(url).path ?: "") else null
        if (file != null) com.lion.ai.data.FileDelivery.share(context, file)
    }
}

// ===== المتصفح الداخلي =====

@Composable
internal fun BrowserStage(startUrl: String, onOpenLink: (String) -> Unit, onReady: () -> Unit) {
    var holder by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(startUrl) {
        onReady()
        val web = holder
        if (web != null && web.url != startUrl) web.loadUrl(startUrl)
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                holder?.loadUrl("about:blank")
                holder?.stopLoading()
                holder?.removeAllViews()
                holder?.destroy()
            }
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                holder = this
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                setBackgroundColor(android.graphics.Color.BLACK)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url?.toString().orEmpty()
                        if (target.isBlank()) return false
                        val ref = MediaLinks.classify(target)
                        return if (ref != null && (ref.needsEmbed || ref.isDirect || ref.kind == MediaLinks.Kind.IMAGE)) {
                            onOpenLink(target)
                            true
                        } else {
                            false
                        }
                    }
                }
                loadUrl(startUrl)
            }
        }
    )
}

// ===== ورقة المكتبة داخل الشاشة =====

@Composable
internal fun MediaLibrarySheet(onPick: (MediaLibrary.Entry) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<MediaLibrary.Entry>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<MediaLibrary.Kind?>(null) }
    LaunchedEffect(Unit) {
        entries = withContext(Dispatchers.IO) { MediaStore.syncFromDisk(context) }
    }
    val shown = remember(entries, query, kind) { MediaLibrary.smartSearch(MediaLibrary.ofKind(entries, kind), query) }
    Column(Modifier.fillMaxSize().background(Color(0xFF101010)).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📂 مكتبة الوسائط", color = Color(0xFFEDEDED), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("إغلاق", color = Color(0xFFB0B0B0), fontSize = 11.sp) }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QuickChip("الكل", kind == null) { kind = null }
            MediaLibrary.Kind.values().forEach { k ->
                QuickChip("${k.icon} ${k.label}", kind == k) { kind = k }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(shown, key = { it.path }) { entry ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(entry) }.padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(entry.kindOf.icon, fontSize = 15.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            entry.name, color = Color(0xFFEDEDED), fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${entry.source.icon} ${entry.source.label} · ${MediaLibrary.humanSize(entry.bytes)}",
                            color = Color(0xFF8A8A8A), fontSize = 9.sp, maxLines = 1
                        )
                    }
                    Text("▶", color = Color(0xFFEDEDED), fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun QuickChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) Color(0xFFEDEDED) else Color(0xFF232323),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF0D0D0D) else Color(0xFFD0D0D0),
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}
