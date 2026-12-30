package com.lion.ai.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lion.ai.providers.DshLocal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** زر يشغّل واجهة DeepSeek Harness الأصلية ويعرضها داخل التطبيق. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun DshWebButton(start: () -> String) {
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    TextButton(enabled = !busy, onClick = {
        busy = true
        status = "⏳ أشغّل الواجهة…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(start).getOrElse { "⚠️ " + it.message } }
            busy = false
            if (result.startsWith("http")) { link = result; status = "" } else status = result
        }
    }) { Text("فتح واجهة Harness", color = Color(0xFFEDEDED), fontSize = 12.sp) }
    if (status.isNotBlank()) Text(status, color = Color(0xFFB0B0B0), fontSize = 12.sp)

    if (link.isNotBlank()) {
        val close = {
            link = ""
            pageError = ""
            DshLocal.stopWeb()
        }
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
                TextButton(onClick = close) { Text("✕ إغلاق وإيقاف", color = Color.White) }
                // بديل حين يعجز WebView الهاتف عن رسم الواجهة: نفس الرابط في المتصفح.
                val uriHandler = LocalUriHandler.current
                TextButton(onClick = { runCatching { uriHandler.openUri(link) } }) {
                    Text("فتح في المتصفح", color = Color.White)
                }
                if (loading || pageError.isNotBlank()) {
                    Text(
                        if (pageError.isNotBlank()) pageError else "⏳ تُفتح واجهة Harness…",
                        color = if (pageError.isNotBlank()) Color(0xFFFF8A80) else Color(0xFFB0B0B0),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                        pageError = "⚠️ " + message.message().take(200)
                                    }
                                    return true
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    loading = true
                                    pageError = ""
                                }
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    loading = false
                                }
                                override fun onReceivedError(
                                    view: WebView?, request: WebResourceRequest?, error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        loading = false
                                        pageError = "⚠️ تعذر فتح واجهة Harness: " + (error?.description?.toString() ?: "")
                                    }
                                }
                            }
                            loadUrl(link)
                        }
                    },
                    onRelease = { it.destroy() }
                )
            }
        }
    }
}
