package com.lion.ai.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * ويب داخل المحادثة: نافذة فوق شاشة الدردشة الحالية بدل نشاط متصفّح منفصل (ArenaActivity).
 *
 * شكوى المستخدم: صفحات الوسائط «كأنها علامة تبويب أو تطبيق مرفق ليس له علاقة بالتطبيق» —
 * كانت تُفتح في نشاط مستقل فتضيع المحادثة خلفها ويبدو كل شيء مفصولاً. الآن تبقى المحادثة
 * مكانها، والنافذة جزء منها، وزر «إدراج الرابط» يعيد نتيجة الصفحة إلى صندوق الكتابة مباشرة
 * (رابط وسيط يُدرَج بصيغة العرض [[MEDIA:..]] أو ![]()، ورابط صفحة مجرداً).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun WebOverlayDialog(
    url: String,
    onDismiss: () -> Unit,
    onInsert: (String) -> Unit
) {
    val context = LocalContext.current
    var currentUrl by remember(url) { mutableStateOf(url) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(color = Color(0xFF0B0B0B), modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("✕", color = Color(0xFFEDEDED), fontSize = 16.sp) }
                    Column(Modifier.weight(1f)) {
                        Text(
                            hostOf(currentUrl).ifBlank { "استوديو الوسائط" },
                            color = Color(0xFFEDEDED), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text("داخل المحادثة", color = Color(0xFF8A8A8A), fontSize = 9.sp)
                    }
                    TextButton(onClick = { webView?.goBack() }) { Text("→", color = Color(0xFF9A9A9A), fontSize = 15.sp) }
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(currentUrl)
                                )
                            )
                        }
                    }) { Text("↗", color = Color(0xFF9A9A9A), fontSize = 14.sp) }
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webView = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.loadsImagesAutomatically = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.setSupportMultipleWindows(true)
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
                            setBackgroundColor(android.graphics.Color.BLACK)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = false

                                override fun onPageFinished(view: WebView?, pageUrl: String?) {
                                    super.onPageFinished(view, pageUrl)
                                    if (!pageUrl.isNullOrBlank()) currentUrl = pageUrl
                                }

                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true) {
                                        Toast.makeText(context, "تعذّر تحميل الصفحة: ${error?.description ?: "خطأ غير معروف"}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            loadUrl(url)
                        }
                    }
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { onInsert(currentUrl) }) {
                        Text("📎 إدراج الرابط في المحادثة", color = Color(0xFFFFD54F), fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("رابط", currentUrl))
                        Toast.makeText(context, "تم النسخ", Toast.LENGTH_SHORT).show()
                    }) { Text("📋 نسخ الرابط", color = Color(0xFFB0B0B0), fontSize = 12.sp) }
                }
            }
        }
    }
}

private fun hostOf(url: String): String =
    url.substringAfter("://", "").substringBefore('/').removePrefix("www.")

/**
 * صيغة الإدراج في صندوق الكتابة: وسيط مباشر (صورة/صوت/فيديو) بصيغة العرض التي يرسمها التطبيق،
 * ورابط صفحة مجرداً كما هو. الهدف: نتيجة استوديو الوسائط تصل الرسالة بضغطة واحدة.
 */
internal fun insertFormFor(url: String): String {
    val clean = url.trim()
    val ref = com.lion.ai.media.MediaLinks.classify(clean) ?: return clean
    return when {
        ref.kind == com.lion.ai.media.MediaLinks.Kind.IMAGE -> "![]($clean)"
        ref.isDirect || ref.needsEmbed -> com.lion.ai.media.MediaLinks.marker(clean)
        else -> clean
    }
}
