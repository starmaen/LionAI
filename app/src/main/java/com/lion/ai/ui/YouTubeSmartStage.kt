package com.lion.ai.ui

import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.lion.ai.media.MediaRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * مسرح يوتيوب بسلسلة احتياط: تضمين WebView أولاً، وإن لم يستجب أو منعه صاحب الفيديو يُستخرج بثّ مباشر
 * عبر yt-dlp ويُشغَّل بـExoPlayer (صورة وصوت وتحكم كامل وخلفية وأي حجم)، وأخيراً «افتح في يوتيوب».
 *
 * السبب: شاشة «مشغّل يوتيوب لم يستجب» سوداء كانت نهاية الطريق؛ لا يمكن ضمان أن WebView ينفّذ سكربت يوتيوب
 * على كل جهاز/شبكة، فالتطبيق لا يعتمد عليه وحده.
 */
@Composable
internal fun YouTubeSmartStage(
    url: String,
    title: String,
    startSec: Int,
    autoPlay: Boolean,
    onOpenLink: (String) -> Unit,
    onReady: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 0 = تضمين، 1 = استخراج جارٍ، 2 = بث مباشر، 3 = فشل
    var phase by remember(url) { mutableStateOf(0) }
    var status by remember(url) { mutableStateOf("") }
    var embedError by remember(url) { mutableStateOf(0) }

    fun startDirect() {
        if (phase == 1 || phase == 2) return
        phase = 1
        status = "تعذّر تشغيل التضمين — أنتقل إلى التشغيل المباشر…"
        scope.launch {
            val stream = withContext(Dispatchers.IO) {
                runCatching { MediaRunner.resolveStream(context, url) { msg -> status = msg } }.getOrNull()
            }
            if (stream != null && MediaPlayback.playStream(context, url, stream, title, startSec)) {
                phase = 2
                onReady()
            } else {
                phase = 3
                if (status.isBlank() || status.startsWith("جارٍ")) status = "تعذّر استخراج البث المباشر."
                if (embedError != 0) status += "\n[كود التضمين $embedError]"
            }
        }
    }

    fun openInYouTube() {
        val id = MediaLinks.youtubeId(url)
        val watch = if (id.isNotBlank()) MediaLinks.watchUrl(id, startSec) else url
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(watch)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // بث قناة (/live) بلا معرّف فيديو لا يُضمَّن: استخرج البث مباشرة.
    val embeddable = MediaLinks.youtubeId(url).isNotBlank() || MediaLinks.playlistId(url).isNotBlank()
    LaunchedEffect(url) { if (!embeddable) startDirect() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when (phase) {
            0 -> if (embeddable) YouTubeStage(
                url = url,
                startSec = startSec,
                autoPlay = autoPlay,
                onOpenLink = onOpenLink,
                onReady = onReady,
                onFailed = { code -> embedError = code; startDirect() }
            )
            2 -> {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(R.layout.lion_texture_player, null, false) as PlayerView).apply {
                            player = MediaPlayback.player()
                            useController = true
                            controllerShowTimeoutMs = 2500
                            setBackgroundColor(android.graphics.Color.BLACK)
                        }
                    },
                    update = { view -> if (view.player !== MediaPlayback.player()) view.player = MediaPlayback.player() }
                )
            }
            else -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (phase == 1) CircularProgressIndicator(color = Color(0xFFEDEDED), modifier = Modifier.padding(bottom = 10.dp))
                Text(status, color = Color(0xFFEDEDED), fontSize = 13.sp)
                if (phase == 3) {
                    TextButton(onClick = { startDirect() }) {
                        Text("إعادة المحاولة", color = Color(0xFFB0B0B0), fontSize = 13.sp)
                    }
                }
                TextButton(onClick = { openInYouTube() }) {
                    Text("فتح في يوتيوب", color = Color(0xFF8AB4F8), fontSize = 14.sp)
                }
            }
        }
    }
}
