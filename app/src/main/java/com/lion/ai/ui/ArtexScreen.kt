package com.lion.ai.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.lion.ai.data.ArtexExternal
import com.lion.ai.data.ArtexLocal
import com.lion.ai.data.SecurePrefs
import com.lion.ai.tools.McpServerControl
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ARTEX_CARD = Color(0xFF1A1A1A)
private val ARTEX_GOLD = Color(0xFFEDEDED)
private val ARTEX_MUTED = Color(0xFF9A9A9A)

/**
 * شاشة ARTEX: زرّا التشغيل والإيقاف (يُرسلان الأمر إلى Termux الخارجي عبر ArtexBridge)
 * + نافذة عائمة لواجهة ARTEX (127.0.0.1:8787) فوق بقية الشاشة: قابلة للسحب رأسياً لتغيير
 * ارتفاعها وللإخفاء، بدل أن تكون جزءاً من التمرير العادي فتضيق إلى زاوية صغيرة عندما يطول
 * نص أعلاها (كسجل التشخيص).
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

    val prefs = remember { SecurePrefs.get(context) }
    val clipboard = LocalClipboardManager.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var pending by remember { mutableStateOf(ArtexLocal.pending(prefs)) }
    var live by remember { mutableStateOf("") }

    LaunchedEffect(busy) {
        while (busy) {
            live = ArtexLocal.progress
            delay(700)
        }
        live = ""
    }

    fun refresh() {
        pending = ArtexLocal.pending(prefs)
        scope.launch {
            running = withContext(Dispatchers.IO) { ArtexLocal.isRunning() }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = ARTEX_CARD)) {
            Column(Modifier.padding(12.dp)) {
                Text("ARTEX — يعمل في Termux الخارجي", color = Color.White, fontWeight = FontWeight.Bold)
                Text(
                    if (running) "✅ يعمل على ${ArtexLocal.URL_BASE}" else "⚪ متوقف",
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
                                message = withContext(Dispatchers.IO) { ArtexLocal.startReport(context, prefs) }
                                running = withContext(Dispatchers.IO) { ArtexLocal.isRunning() }
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ARTEX_GOLD)
                    ) { Text(if (busy && !running) "جارٍ…" else "▶️ تشغيل", color = Color(0xFF121212)) }

                    Button(
                        enabled = true, // الإيقاف متاح دائماً، حتى أثناء التشغيل أو بعد فشله
                        onClick = {
                            scope.launch {
                                busy = true
                                message = "⏳ إرسال أمر الإيقاف إلى Termux…"
                                message = withContext(Dispatchers.IO) { ArtexLocal.stopReport(context) }
                                running = withContext(Dispatchers.IO) { ArtexLocal.isRunning() }
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ARTEX_CARD)
                    ) { Text("⏹️ إيقاف", color = ARTEX_GOLD) }

                    TextButton(enabled = !busy, onClick = { refresh() }) {
                        Text("🔄 تحديث", color = ARTEX_GOLD, fontSize = 12.sp)
                    }
                    TextButton(enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            message = "⏳ تشخيص…"
                            message = withContext(Dispatchers.IO) { ArtexLocal.diagnoseReport(context) }
                            busy = false
                        }
                    }) { Text("🩺 تشخيص", color = ARTEX_GOLD, fontSize = 12.sp) }
                }
                Text("مرة واحدة: امنح الإذن، ثم انسخ أمر الإعداد ونفّذه في Termux.", color = ARTEX_MUTED, fontSize = 11.sp)
                Row {
                    TextButton(onClick = { permission.launch(McpServerControl.PERMISSION) }) { Text("منح الإذن", color = ARTEX_GOLD, fontSize = 12.sp) }
                    TextButton(onClick = { clipboard.setText(AnnotatedString(ArtexExternal.SETUP_COMMAND)) }) { Text("نسخ أمر الإعداد", color = ARTEX_GOLD, fontSize = 12.sp) }
                    if (ArtexLocal.panelPassword(prefs).isNotBlank()) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString(ArtexLocal.panelPassword(prefs))) }) { Text("نسخ كلمة مرور اللوحة", color = ARTEX_GOLD, fontSize = 12.sp) }
                    }
                }
                pending?.let { p ->
                    Text("طلب فحص من الوكيل: ${p.target}\n${p.goal}", color = Color.White, fontSize = 12.sp)
                    Text("وافق فقط إن كنت تملك الهدف أو لديك إذن بفحصه.", color = ARTEX_MUTED, fontSize = 11.sp)
                    Row {
                        TextButton(enabled = !busy && running, onClick = {
                            scope.launch {
                                busy = true
                                message = withContext(Dispatchers.IO) { ArtexLocal.approveScan(prefs) }
                                pending = ArtexLocal.pending(prefs)
                                busy = false
                            }
                        }) { Text("موافقة وبدء", color = ARTEX_GOLD) }
                        TextButton(onClick = { ArtexLocal.rejectScan(prefs); pending = null }) { Text("رفض", color = ARTEX_GOLD) }
                    }
                }
                if (live.isNotBlank()) Text(live, color = ARTEX_MUTED, fontSize = 11.sp)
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
    }
        if (showWeb) {
            val configuration = LocalConfiguration.current
            val density = LocalDensity.current
            val maxHeight = configuration.screenHeightDp.dp * 0.95f
            val minHeight = 160.dp
            var panelHeight by remember { mutableStateOf(configuration.screenHeightDp.dp * 0.65f) }

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(panelHeight.coerceIn(minHeight, maxHeight)),
                color = Color(0xFF121212),
                shadowElevation = 16.dp,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            ) {
                Column(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .pointerInput(Unit) {
                                detectVerticalDragGestures { change, dragAmount ->
                                    change.consume()
                                    val deltaDp = with(density) { (-dragAmount).toDp() }
                                    panelHeight = (panelHeight + deltaDp).coerceIn(minHeight, maxHeight)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .width(44.dp)
                                .height(5.dp)
                                .background(Color(0xFF555555), RoundedCornerShape(3.dp))
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("ARTEX", color = ARTEX_GOLD, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        TextButton(onClick = { showWeb = false }) {
                            Text("✕ إخفاء", color = ARTEX_GOLD, fontSize = 12.sp)
                        }
                    }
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
                                loadUrl(ArtexLocal.URL_BASE)
                            }
                        }
                    )
                }
            }
        }
    }
}
