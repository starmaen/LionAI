package com.lion.ai.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import coil.compose.AsyncImage
import com.lion.ai.media.MediaBrowser
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.MediaProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * بوابة الشاشة الموحّدة من داخل الواجهة.
 *
 * [MediaScreenHost]: مقبض واحد يُركَّب في LionApp؛ أي بطاقة أو زر يطلب عرضاً فيصل الطلب إلى
 *   الشاشة نفسها — نسخة واحدة فقط من المشغّل، لا تكرار ولا حالة ضائعة.
 * [TvMediaCard]: بطاقة تشبه نافذة تلفزيون مصغّرة لأي `[[MEDIA:..]]` يكتبه المزود، بغلاف وعنوان
 *   وزر تشغيل، فالمزود الضعيف يحتاج سطراً واحداً فقط ليمنح المستخدم مشغّلاً كاملاً.
 * [UpNextQueue]: طابور «التالي» ليحفظ المستخدم ما يريد مشاهدته لاحقاً بضغطة.
 */
object MediaScreenHost {

    @Volatile private var openHandler: ((MediaRequest) -> Unit)? = null
    @Volatile private var libraryHandler: (() -> Unit)? = null

    fun attach(open: (MediaRequest) -> Unit, openLibrary: () -> Unit) {
        openHandler = open
        libraryHandler = openLibrary
    }

    fun detach() {
        openHandler = null
        libraryHandler = null
    }

    /** يفتح رابطاً/ملفاً في الشاشة. يعيد false إن لم تكن الشاشة مثبّتة في هذه الواجهة. */
    fun play(url: String, title: String = "", startSec: Int = 0): Boolean {
        val request = MediaScreenRoutes.request(url, title, startSec) ?: return false
        val handler = openHandler ?: return false
        handler(request)
        return true
    }

    fun openLibrary(): Boolean {
        val handler = libraryHandler ?: return false
        handler()
        return true
    }

    fun attached(): Boolean = openHandler != null
}

/** طابور «التالي»: بسيط، محفوظ، ويُستهلك بالترتيب. */
object UpNextQueue {
    private const val KEY = "media_up_next_v1"
    private const val MAX = 30

    fun items(context: android.content.Context): List<String> =
        com.lion.ai.media.MediaStore.prefsOf(context).getString(KEY, "").orEmpty()
            .split('\n').map { it.trim() }.filter { it.isNotBlank() }

    fun add(context: android.content.Context, url: String) {
        val clean = url.trim()
        if (clean.isBlank()) return
        val updated = (items(context).filterNot { it == clean } + clean).takeLast(MAX)
        com.lion.ai.media.MediaStore.prefsOf(context).edit().putString(KEY, updated.joinToString("\n")).apply()
    }

    fun addAll(context: android.content.Context, urls: List<String>) = urls.forEach { add(context, it) }

    fun pop(context: android.content.Context): String? {
        val current = items(context)
        if (current.isEmpty()) return null
        com.lion.ai.media.MediaStore.prefsOf(context).edit().putString(KEY, current.drop(1).joinToString("\n")).apply()
        return current.first()
    }

    fun clear(context: android.content.Context) {
        com.lion.ai.media.MediaStore.prefsOf(context).edit().remove(KEY).apply()
    }
}

/** عناوين يوتيوب في الذاكرة: لا نعيد الطلب لكل ظهور للبطاقة. */
internal object TvTitles {
    private val cache = HashMap<String, MediaBrowser.YouTubeInfo>()

    fun peek(id: String): MediaBrowser.YouTubeInfo? = cache[id]

    suspend fun load(id: String): MediaBrowser.YouTubeInfo {
        cache[id]?.let { return it }
        val info = withContext(Dispatchers.IO) { MediaBrowser.youTubeInfo(id) }
        if (info.title.isNotBlank()) cache[id] = info
        return info
    }
}

/**
 * بطاقة وسيط في الدردشة: غلاف + عنوان + شارة «شاشة التلفزيون» + تشغيل/التالي/يوتيوب.
 * لا تشغّل شيئاً داخل الدردشة تلقائياً (توفير بيانات وحرارة) — التشغيل في الشاشة.
 */
@Composable
internal fun TvMediaCard(url: String) {
    val context = LocalContext.current
    // حلّ المسار النسبي (media/song.mp3…) إلى file:// مطلق — بلا هذا يفشل التشغيل بصمت.
    val resolved = remember(url) { MediaPaths.resolve(context, url) }
    val ref = remember(resolved) { MediaLinks.classify(resolved) }
    var title by remember(url) { mutableStateOf("") }
    var subtitle by remember(url) { mutableStateOf("") }

    LaunchedEffect(url) {
        when {
            ref == null -> title = url.substringAfterLast('/')
            ref.needsEmbed -> {
                subtitle = "يوتيوب"
                val id = ref.id
                if (id.isNotBlank()) {
                    val info = TvTitles.peek(id) ?: TvTitles.load(id)
                    title = info.titleOrId
                    if (info.author.isNotBlank()) subtitle = "يوتيوب · ${info.author}"
                } else {
                    title = "قائمة تشغيل يوتيوب"
                }
            }
            else -> {
                title = url.substringAfterLast('/').substringBefore('?').ifBlank { "وسيط" }
                subtitle = ref.kind.label
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF151515),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
    ) {
        Column {
            // مشغّل حقيقي داخل المحادثة: صوت + صورة + حركة + تحكم كامل بلا مغادرة الدردشة.
            // سابقاً كانت البطاقة غلافاً فقط، والضغط يفتح شاشة كاملة، والصوت يُحرَّر عند المغادرة.
            InlineMediaPlayer(
                url = resolved,
                title = title,
                compact = true,
                onFullScreen = { MediaScreenHost.play(resolved, title) }
            )
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle, color = Color(0xFF9A9A9A), fontSize = 9.sp,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
            }
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { MediaScreenHost.play(resolved, title) }) {
                    Text("⛶ شاشة كاملة", color = Color(0xFFEDEDED), fontSize = 11.sp)
                }
                TextButton(onClick = {
                    UpNextQueue.add(context, resolved)
                    Toast.makeText(context, "أُضيف إلى «التالي»", Toast.LENGTH_SHORT).show()
                }) { Text("⏭ التالي", color = Color(0xFF9A9A9A), fontSize = 11.sp) }
                if (ref != null && ref.isYouTube && ref.id.isNotBlank()) {
                    TextButton(onClick = {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(MediaLinks.watchUrl(ref.id, ref.startSec))
                        )
                        runCatching { context.startActivity(intent) }
                    }) { Text("↗ يوتيوب", color = Color(0xFF9A9A9A), fontSize = 11.sp) }
                }
            }
            // زرّا التنزيل والمشاركة ظاهران دائماً في بطاقة يوتيوب/الوسيط، لا في قائمة ⚙ وحدها.
            MediaActions(resolved, compact = true)
        }
    }
}

@Composable
internal fun UpNextCard(onPlay: (String) -> Unit) {
    val context = LocalContext.current
    var items by remember { mutableStateOf(UpNextQueue.items(context)) }
    if (items.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF141414),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(Modifier.padding(10.dp)) {
            Text(
                "⏭ التالي (${items.size})",
                color = Color(0xFFEDEDED), fontSize = 12.sp, fontWeight = FontWeight.Bold
            )
            items.take(3).forEachIndexed { index, url ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPlay(url) }.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${index + 1}.", color = Color(0xFF9A9A9A), fontSize = 11.sp, modifier = Modifier.width(18.dp))
                    Text(
                        url, color = Color(0xFFD0D0D0), fontSize = 10.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row {
                TextButton(onClick = {
                    val next = UpNextQueue.pop(context)
                    if (next != null) onPlay(next)
                    items = UpNextQueue.items(context)
                }) { Text("▶ التالي", color = Color(0xFFEDEDED), fontSize = 11.sp) }
                TextButton(onClick = {
                    UpNextQueue.clear(context)
                    items = emptyList()
                }) { Text("مسح", color = Color(0xFF9A9A9A), fontSize = 11.sp) }
            }
        }
    }
}
