package com.lion.ai.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.lion.ai.tools.ArtexBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ARTEX_CARD = Color(0xFF1A1A1A)
private val ARTEX_GOLD = Color(0xFFEDEDED)
private val ARTEX_MUTED = Color(0xFF9A9A9A)

/**
 * شاشة ARTEX: زرّا التشغيل والإيقاف (يُرسلان الأمر إلى Termux الخارجي عبر ArtexBridge)
 * + فتح واجهة ARTEX (127.0.0.1:8787) داخل WebView في التطبيق نفسه.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArtexScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var showWeb by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            running = withContext(Dispatchers.IO) { ArtexBridge.isRunning() }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = ARTEX_CARD)) {
            Column(Modifier.padding(12.dp)) {
                Text("ARTEX — خادم Termux الخارجي", color = Color.White, fontWeight = FontWeight.Bold)
                Text(
                    if (running) "✅ يعمل على ${ArtexBridge.ENDPOINT}" else "⚪ متوقف",
                    color = ARTEX_GOLD, fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        enabled = !busy && !running,
                        onClick = {
                            scope.launch {
                                busy = true
                                message = "⏳ إرسال أمر التشغيل إلى Termux…"
                                message = withContext(Dispatchers.IO) { ArtexBridge.start(context) }
                                running = withContext(Dispatchers.IO) { ArtexBridge.isRunning() }
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ARTEX_GOLD)
                    ) { Text(if (busy && !running) "جارٍ…" else "▶️ تشغيل", color = Color(0xFF121212)) }

                    Button(
                        enabled = !busy && running,
                        onClick = {
                            scope.launch {
                                busy = true
                                message = "⏳ إرسال أمر الإيقاف إلى Termux…"
                                message = withContext(Dispatchers.IO) { ArtexBridge.stop(context) }
                                running = withContext(Dispatchers.IO) { ArtexBridge.isRunning() }
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ARTEX_CARD)
                    ) { Text("⏹️ إيقاف", color = ARTEX_GOLD) }

                    TextButton(enabled = !busy, onClick = { refresh() }) {
                        Text("🔄 تحديث", color = ARTEX_GOLD, fontSize = 12.sp)
                    }
                }
                if (message.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(message, color = ARTEX_MUTED, fontSize = 11.sp)
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    enabled = running,
                    onClick = { showWeb = !showWeb },
                    colors = ButtonDefaults.buttonColors(containerColor = ARTEX_GOLD)
                ) {
                    Text(if (showWeb) "إخفاء الواجهة" else "🌐 فتح واجهة ARTEX", color = Color(0xFF121212))
                }
            }
        }
        if (showWeb) {
            Spacer(Modifier.height(8.dp))
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        setBackgroundColor(android.graphics.Color.BLACK)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean = false
                        }
                        loadUrl(ArtexBridge.ENDPOINT)
                    }
                }
            )
        }
    }
}
