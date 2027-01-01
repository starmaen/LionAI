package com.lion.ai.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.lion.ai.data.FileDelivery
import com.lion.ai.data.MediaDownloader
import com.lion.ai.data.MediaTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** بطاقات عرض الصور والفيديو والصوت في الدردشة: عرض، تكبير، تشغيل، تنزيل، ومشاركة. */

internal val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
internal val VIDEO_EXTS = setOf("mp4", "webm", "mov", "m4v", "3gp", "mkv", "ts", "mts", "m3u8", "mpd", "avi", "wmv", "flv", "vob", "mpg", "mpeg")
internal val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "weba", "amr", "aiff", "aif")

internal fun isVideoUrl(url: String): Boolean {
    if (url.startsWith("data:video/")) return true
    val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
    return ext in VIDEO_EXTS
}

internal fun isAudioUrl(url: String): Boolean {
    if (url.startsWith("data:audio/")) return true
    val ext = url.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
    return ext in AUDIO_EXTS
}

private var sharedLoader: ImageLoader? = null

/** محمّل صور واحد للتطبيق يدعم GIF المتحرك. */
private fun mediaImageLoader(context: Context): ImageLoader = synchronized(MediaCardsLock) {
    sharedLoader ?: ImageLoader.Builder(context.applicationContext)
        .components {
            if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }
        .build()
        .also { sharedLoader = it }
}

private const val BROWSER_UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

/**
 * طلب صورة بترويسات متصفح: أغلب CDN الأخبار وويكيميديا ترفض User-Agent الافتراضي لـOkHttp (403)
 * أو تشترط Referer من موقعها، فكانت الصور تفشل وتظهر كرابط بدل صورة.
 */
private fun imageRequest(context: Context, model: Any, url: String): ImageRequest {
    val builder = ImageRequest.Builder(context).data(model).crossfade(true)
    if (url.startsWith("http://") || url.startsWith("https://")) {
        builder.addHeader("User-Agent", BROWSER_UA)
        builder.addHeader("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
        runCatching { Uri.parse(url) }.getOrNull()?.let { u ->
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) builder.addHeader("Referer", u.scheme + "://" + u.host + "/")
        }
    }
    return builder.build()
}

private object MediaCardsLock

/** data: يُفك إلى ByteArray، وfile:// إلى File، وغير ذلك يبقى رابطاً. */
private fun mediaModel(url: String): Any = when {
    url.startsWith("data:") -> runCatching {
        Base64.decode(url.substringAfter("base64,", ""), Base64.DEFAULT)
    }.getOrNull() ?: url
    url.startsWith("file://") -> File(Uri.parse(url).path ?: url)
    else -> url
}

/**
 * شريط إجراءات كل وسيط: تنزيل حقيقي (مدير التنزيلات للروابط المباشرة، وyt-dlp ليوتيوب)
 * ومشاركة صريحة: الملف عبر ورقة مشاركة أندرويد، أو الرابط فوراً، أو نسخه.
 */
@Composable
internal fun MediaActions(source: String, compact: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val remote = source.startsWith("http://") || source.startsWith("https://")

    fun run(action: () -> MediaTransfer.Result) {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(action).getOrElse { MediaTransfer.Result.Failed("تعذّر تنفيذ الإجراء") } }
            busy = false
            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
        }
    }

    fun copyLink() {
        val text = MediaTransfer.shareableLink(context, source)
        val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clip.setPrimaryClip(ClipData.newPlainText("رابط الوسيط", text))
        Toast.makeText(context, "نُسخ الرابط", Toast.LENGTH_SHORT).show()
    }

    Row(Modifier.padding(horizontal = 6.dp)) {
        TextButton(enabled = !busy, onClick = { run { MediaTransfer.download(context, source) } }) {
            Text(if (busy) "…" else "⬇ تنزيل", color = Color(0xFFEDEDED), fontSize = if (compact) 11.sp else 12.sp)
        }
        Box {
            TextButton(enabled = !busy, onClick = { menu = true }) {
                Text("↗ مشاركة", color = Color(0xFF9A9A9A), fontSize = if (compact) 11.sp else 12.sp)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("📤 مشاركة الملف", fontSize = 12.sp) },
                    onClick = {
                        menu = false
                        run { MediaTransfer.shareFile(context, source) }
                    }
                )
                DropdownMenuItem(
                    text = { Text("🔗 مشاركة الرابط", fontSize = 12.sp) },
                    onClick = {
                        menu = false
                        val ok = MediaTransfer.shareLink(context, source)
                        Toast.makeText(context, if (ok) "فُتحت المشاركة" else "تعذّرت المشاركة", Toast.LENGTH_SHORT).show()
                    }
                )
                DropdownMenuItem(
                    text = { Text("📋 نسخ الرابط", fontSize = 12.sp) },
                    onClick = {
                        menu = false
                        copyLink()
                    }
                )
                if (remote && !compact) {
                    DropdownMenuItem(
                        text = { Text("🌐 فتح في المتصفح", fontSize = 12.sp) },
                        onClick = {
                            menu = false
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source))) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun ImageCard(url: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loader = remember { mediaImageLoader(context) }
    val baseModel = remember(url) { mediaModel(url) }
    var fallback by remember(url) { mutableStateOf<Any?>(null) }
    var triedFallback by remember(url) { mutableStateOf(false) }
    val model = fallback ?: baseModel
    val shownUrl = if (fallback != null) "file://" + (fallback as File).absolutePath else url
    var full by remember { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    val missing = com.lion.ai.media.MediaPaths.isRelativePath(url) && !url.startsWith("data:")
    // فشل التحميل المباشر (حجب/تحويلات/ترويسات): جلب الملف عبر المُنزِّل (مُحيل + كوكيز + تتبّع تحويلات) ثم عرضه محلياً.
    val onLoadError: () -> Unit = {
        if (!triedFallback && (url.startsWith("http://") || url.startsWith("https://"))) {
            triedFallback = true
            scope.launch {
                val file = withContext(Dispatchers.IO) { runCatching { MediaDownloader.toWorkspace(context, url) }.getOrNull() }
                if (file != null && file.isFile && file.length() > 0) fallback = file else failed = true
            }
        } else {
            failed = true
        }
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1E1E1E),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
    ) {
        Column {
            if (failed) {
                // فشل التحميل والمحاولة البديلة معاً: بطاقة واضحة بدل مربع أسود صامت،
                // والتنزيل/المشاركة يبقيان متاحين لأن الملف قد يكون سليماً على الخادم.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🖼️", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (missing) "لا يوجد ملف صورة: كتب المزود رابطاً دون توليدها. اطلب «أنشئ صورة…» من جديد."
                        else "تعذّر عرض الصورة — جرّب التنزيل أو افتح الرابط",
                        color = Color(0xFF9A9A9A), fontSize = 12.sp
                    )
                }
            } else {
                AsyncImage(
                    model = imageRequest(context, model, shownUrl),
                    contentDescription = "صورة من المحادثة",
                    imageLoader = loader,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { full = true },
                    contentScale = ContentScale.FillWidth,
                    onError = { onLoadError() }
                )
            }
            if (!missing) MediaActions(url)
        }
    }
    if (full) {
        Dialog(
            onDismissRequest = { full = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black).clickable { full = false },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = imageRequest(context, model, shownUrl),
                    contentDescription = "صورة بملء الشاشة",
                    imageLoader = loader,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }
}

/**
 * فيديو داخل الدردشة: مشغّل حقيقي بتحكم كامل عبر [InlineMediaPlayer] والمشغّل المشترك
 * [MediaPlayback] — سابقاً كان ExoPlayer خاصاً بالبطاقة يُحرَّر عند مغادرة الشاشة فيتوقف
 * الصوت/الصورة وينفصل عن الخدمة الأمامية والميني بلاير.
 */
@Composable
internal fun VideoCard(url: String) {
    Column {
        InlineMediaPlayer(
            url = url,
            title = url.substringAfterLast('/').substringBefore('?').ifBlank { "فيديو" },
            onFullScreen = { MediaScreenHost.play(url) }
        )
        MediaActions(url)
    }
}

/**
 * صوت داخل الدردشة: مشغّل صوت حقيقي بغرلاف وتحكم كامل (تشغيل/تقديم/سرعة/كتم) عبر
 * [InlineMediaPlayer] والمشغّل المشترك — لا شاشة سوداء ولا فتح صفحة منفصلة.
 * سابقاً لم يكن هناك أي عرض للصوتيات: الروابط الصوتية كانت تُصنيَّف صوراً فتظهر مكسورة.
 */
@Composable
internal fun AudioCard(url: String) {
    val title = url.substringAfterLast('/').substringBefore('?').ifBlank { "صوت" }
    Column {
        InlineMediaPlayer(
            url = url,
            title = title,
            compact = true,
            onFullScreen = { MediaScreenHost.play(url) }
        )
        MediaActions(url)
    }
}

/** [[FILE:path]]: الصور والفيديو والصوت تُعرض/تُشغَّل مباشرة، وغيرها بطاقة ملف عادية. */
@Composable
internal fun FileOrMediaCard(path: String, context: Context) {
    val file = remember(path) { FileDelivery.file(context, path) }
    val ext = path.substringAfterLast('.', "").lowercase()
    when {
        file != null && ext in IMAGE_EXTS -> ImageCard("file://" + file.absolutePath)
        file != null && ext in VIDEO_EXTS -> VideoCard("file://" + file.absolutePath)
        file != null && ext in AUDIO_EXTS -> AudioCard("file://" + file.absolutePath)
        else -> FileCard(path, context)
    }
}
