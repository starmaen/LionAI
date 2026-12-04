package com.lion.ai.ui

import android.content.Context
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
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.lion.ai.data.FileDelivery
import com.lion.ai.data.MediaDownloader
import com.lion.ai.tools.FileTools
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

private object MediaCardsLock

/** data: يُفك إلى ByteArray، وfile:// إلى File، وغير ذلك يبقى رابطاً. */
private fun mediaModel(url: String): Any = when {
    url.startsWith("data:") -> runCatching {
        Base64.decode(url.substringAfter("base64,", ""), Base64.DEFAULT)
    }.getOrNull() ?: url
    url.startsWith("file://") -> File(Uri.parse(url).path ?: url)
    else -> url
}

/** يجلب المصدر إلى مساحة العمل ثم ينفّذ الإجراء (تنزيل/مشاركة). */
@Composable
private fun MediaActions(source: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    fun withMedia(action: (File) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            val file = withContext(Dispatchers.IO) { MediaDownloader.toWorkspace(context, source) }
            busy = false
            if (file == null) {
                Toast.makeText(context, "تعذّر جلب الملف", Toast.LENGTH_SHORT).show()
            } else {
                action(file)
            }
        }
    }

    Row(Modifier.padding(horizontal = 6.dp)) {
        TextButton(enabled = !busy, onClick = {
            withMedia { f ->
                val saved = FileDelivery.saveFile(context, f)
                Toast.makeText(
                    context,
                    if (saved != null) "حُفظ في $saved" else "تعذّر الحفظ",
                    Toast.LENGTH_LONG
                ).show()
            }
        }) { Text(if (busy) "…" else "⬇ تنزيل", color = Color(0xFFEDEDED), fontSize = 12.sp) }
        TextButton(enabled = !busy, onClick = {
            withMedia { f ->
                if (!FileDelivery.share(context, f)) {
                    Toast.makeText(context, "تعذّرت المشاركة", Toast.LENGTH_SHORT).show()
                }
            }
        }) { Text("مشاركة", color = Color(0xFF9A9A9A), fontSize = 12.sp) }
    }
}

@Composable
internal fun ImageCard(url: String) {
    val context = LocalContext.current
    val loader = remember { mediaImageLoader(context) }
    val model = remember(url) { mediaModel(url) }
    var full by remember { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1E1E1E),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
    ) {
        Column {
            if (failed) {
                // فشل تحميل الصورة (رابط منتهي/محجوب): بطاقة واضحة بدل مربع أسود صامت،
                // والتنزيل/المشاركة يبقيان متاحين لأن الملف قد يكون سليماً على الخادم.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("🖼️", fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "تعذّر عرض الصورة — جرّب التنزيل أو افتح الرابط",
                        color = Color(0xFF9A9A9A), fontSize = 12.sp
                    )
                }
            } else {
                AsyncImage(
                    model = model,
                    contentDescription = "صورة من المحادثة",
                    imageLoader = loader,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { full = true },
                    contentScale = ContentScale.FillWidth,
                    onError = { failed = true }
                )
            }
            MediaActions(url)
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
                    model = model,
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
