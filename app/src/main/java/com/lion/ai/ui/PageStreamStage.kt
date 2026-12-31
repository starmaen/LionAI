package com.lion.ai.ui

import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import com.lion.ai.R
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaPlayback
import com.lion.ai.media.MediaPlaybackService
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.StreamEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * مسرح «صفحة موقع بث»: يستخرج رابط البث الحقيقي (m3u8/mpd) من HTML الصفحة ويشغّله
 * في المشغّل الموحّد داخل التطبيق.
 *
 * لماذا: عند طلب «بث مباشر لمباراة» يعيد site_search رابط صفحة المباراة، وكانت تُفتح
 * كصفحة ويب كاملة داخل متصفح (ملاحة وإعلانات بدل المباراة). هنا: استخراج أولاً
 * عبر [StreamExtract]، والمتصفح الداخلي يبقى الاحتياط عند فشل الاستخراج أو رفض الموقع.
 *
 * المراحل: استخراج (سطر حالة قصير) ← بث حي في [MediaPlayback] ← متصفح عند الفشل.
 * لا شبكة في مسار الرسم نفسه — الجلب كله في [LaunchedEffect] عبر Dispatchers.IO.
 */
@Composable
internal fun PageStreamStage(
    startUrl: String,
    title: String,
    onOpenLink: (String) -> Unit,
    onReady: () -> Unit
) {
    val context = LocalContext.current
    var phase by remember(startUrl) { mutableStateOf(PageStreamPhase.EXTRACTING) }
    var state by remember { mutableStateOf(MediaPlayback.state()) }
    // LION-STREAM-KIT: تشخيص صريح عند فشل الاستخراج (403/iframe/صفحة خطأ) بدل الانتقال الأعمى للمتصفح.
    var diag by remember(startUrl) { mutableStateOf("") }

    DisposableEffect(Unit) {
        MediaPlaybackService.install(context)
        val stop = MediaPlayback.observe { state = it }
        onDispose { stop() }
    }

    LaunchedEffect(startUrl) {
        val soundCloud = MediaLinks.soundCloudEmbed(startUrl) != null
        if (soundCloud) {
            // ساوند كلاود: نستخرج رابط الصوت بـyt-dlp ونشغّله في المشغّل الموحّد (تحكم وخلفية)،
            // ومشغّل الويب المضمّن يبقى احتياطاً إن فشل الاستخراج.
            var reason = ""
            val link = withContext(Dispatchers.IO) {
                runCatching { MediaRunner.resolveSoundCloud(context, startUrl) { reason = it } }.getOrNull()
            }
            val started = link != null && MediaPlayback.playStream(context, startUrl, link, title)
            diag = if (link == null) reason else ""
            phase = if (started) PageStreamPhase.STREAM else PageStreamPhase.BROWSER
            onReady()
            return@LaunchedEffect
        }
        // الاستخراج الجديد: base64/atob/hex/packer + iframes + تأكيد HLS/DASH فعلي قبل التشغيل،
        // بترويسات Referer/Origin المطلوبة من CDN (كانت 403 تُترجم إلى شاشة سوداء صامتة).
        val resolved = withContext(Dispatchers.IO) { StreamEngine.resolve(startUrl, 25_000) }
        val started = resolved.ok && MediaPlayback.playStream(context, startUrl, resolved.streamUrl, title)
        diag = if (resolved.ok) "" else resolved.diag
        phase = if (started) PageStreamPhase.STREAM else PageStreamPhase.BROWSER
        onReady()
    }

    when (phase) {
        PageStreamPhase.EXTRACTING ->
            Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0A)), contentAlignment = Alignment.Center) {
                Text(
                    "🔎 استخراج رابط البث المباشر من الصفحة…",
                    color = Color(0xFF9A9A9A), fontSize = 11.sp
                )
            }
        PageStreamPhase.STREAM -> {
            val mine = state.url == startUrl
            // فشل التشغيل بعد نجاح الاستخراج؟ سبب واضح وزر المتصفح بدل شاشة سوداء صامتة.
            if (mine && state.error.isNotBlank()) {
                Box(Modifier.fillMaxSize().background(Color(0xFF0A0A0A)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            state.error, color = Color(0xFFFFB4AB), fontSize = 11.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                        TextButton(onClick = { phase = PageStreamPhase.BROWSER }) {
                            Text("فتح في المتصفح الداخلي", color = Color(0xFF9FD3FF), fontSize = 11.sp)
                        }
                    }
                }
            } else if (mine && MediaPlayback.player() != null) {
                // بث حيّ (TextureView كي لا يسودّ المسرح أثناء التمرير — نفس خيار البطاقة).
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(R.layout.lion_texture_player, null, false) as PlayerView)
                            .apply {
                                player = MediaPlayback.player()
                                setBackgroundColor(android.graphics.Color.BLACK)
                            }
                    },
                    update = { view -> view.player = MediaPlayback.player() }
                )
            } else {
                // الاستخراج نجح والمشغّل يجهّز البث: صندوق حتى تصل حالة التشغيل.
                Box(Modifier.fillMaxSize().background(Color.Black))
            }
        }
        PageStreamPhase.BROWSER -> Column(Modifier.fillMaxSize()) {
            // سبب الانتقال للمتصفح ظاهر مرة واحدة (لا شاشة صامتة): ما جُرِّب ولماذا فشل.
            // height ثابت: المتصفح يحتاج ارتفاعاً محدداً داخل Column ولا يقبل fillMaxSize بحرية.
            if (diag.isNotBlank()) {
                Text(
                    "⚠️ تعذّر استخراج بث مباشر من هذه الصفحة: " + diag.take(300),
                    color = Color(0xFFFFB4AB), fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            Box(Modifier.fillMaxSize()) {
                BrowserStage(startUrl = MediaLinks.soundCloudEmbed(startUrl) ?: startUrl, onOpenLink = onOpenLink, onReady = {})
            }
        }
    }
}

/** مراحل مسرح صفحة البث: استخراج ← بث حي ← متصفح احتياطي. */
private enum class PageStreamPhase { EXTRACTING, STREAM, BROWSER }
