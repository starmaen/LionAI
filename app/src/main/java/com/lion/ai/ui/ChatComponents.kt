package com.lion.ai.ui
import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.telephony.SmsManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.lion.ai.Contact
import com.lion.ai.Message
import com.lion.ai.agent.ActionKind
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.PendingAction
import com.lion.ai.agent.Recipient
import com.lion.ai.agent.RepeatFmt
import com.lion.ai.agent.ScheduledItem
import com.lion.ai.agent.TimeFmt
import com.lion.ai.data.ChatMeta
import com.lion.ai.data.FileDelivery
import com.lion.ai.media.MediaLinks

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(
    contacts: List<Contact>,
    onBack: () -> Unit,
    onRequestPermission: () -> Unit,
    onSelect: (Contact) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "جهات الاتصال (${contacts.size})",
                        color = Color(0xFFEDEDED)
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "رجوع", tint = Color(0xFFEDEDED))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1A1A1A))
            )
        }
    ) { padding ->
        if (contacts.isEmpty()) {
            Box(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("لا توجد جهات اتصال.", color = Color.White)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onRequestPermission) {
                        Text("منح صلاحية جهات الاتصال", color = Color(0xFFEDEDED))
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .background(Color(0xFF0D0D0D))
            ) {
                items(contacts) { contact ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(contact) }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("👤", fontSize = 24.sp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                contact.name,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(contact.number, color = Color(0xFFB0B0B0), fontSize = 13.sp)
                        }
                    }
                    HorizontalDivider(color = Color(0xFF2A2A2A))
                }
            }
        }
    }
}


// استخراج كتل الكود من النص (Markdown style: ```lang ... ```)

// استخراج الروابط من النص
private fun extractLinks(text: String): List<String> {
    val links = mutableListOf<String>()
    val pattern = Regex("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+")
    pattern.findAll(text).forEach { match ->
        val url = match.value.trimEnd(')', ']', '}', ',', '.', ';', ':', '!')
        if (url !in links) links.add(url)
    }
    return links
}

// إزالة كتل الكود من النص للعرض العادي

/**
 * روابط الوسائط التي وصلت أصلاً بصيغة عرض (علامات [[MEDIA:]] و[[VIDEO:]] و![]()) —
 * تُرسم بطاقاتها من MessageContent، فلا نكررها أسفل الفقاعة كأزرار فتح خارجي.
 */
private fun embeddedMediaUrls(text: String): Set<String> {
    val out = mutableSetOf<String>()
    Regex("""\[\[MEDIA:([^\]]+)\]\]""").findAll(text).forEach { out.add(it.groupValues[1].trim()) }
    Regex("""\[\[VIDEO:([^\]|]+)""").findAll(text).forEach { out.add(it.groupValues[1].trim()) }
    Regex("""!\[[^\]]*\]\(([^)]+)\)""").findAll(text).forEach { out.add(it.groupValues[1].trim()) }
    return out
}

@Composable
private fun ActionIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(34.dp)) {
        Icon(icon, contentDescription = description, tint = Color(0xFF8A8A8A), modifier = Modifier.size(18.dp))
    }
}

@Composable
fun Bubble(
    message: Message,
    context: Context,
    tts: TextToSpeech?,
    index: Int,
    onPendingChoice: (Int, PendingAction, Recipient?, String) -> Unit,
    canRegenerate: Boolean = false,
    onRegenerate: () -> Unit = {},
    onReply: () -> Unit = {},
    askEnabled: Boolean = false,
    onAskReply: (String) -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (message.isUser) Color(0xFF2B2B2B) else Color.Transparent
            ),
            shape = RoundedCornerShape(if (message.isUser) 18.dp else 0.dp),
            modifier = (if (message.isUser) Modifier.widthIn(max = 300.dp) else Modifier.fillMaxWidth())
                .pointerInput(message.text) {
                    detectTapGestures(onLongPress = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Lion AI", FileDelivery.strip(message.text)))
                    })
                }
        ) {
            Column(modifier = Modifier.padding(if (message.isUser) 12.dp else 4.dp)) {
                val links = if (!message.isUser) extractLinks(message.text) else emptyList()
                                if (message.text.isNotBlank()) {
                    MessageContent(message.text, message.isUser, context, askEnabled, onAskReply)
                }

                // خلاصة النظام تُعرض مستقلة عن رد المزود: لا تُدمج في نصه ولا تقطعه،
                // وتبقى للقراءة فقط (لا تُنسخ مع الرد ولا تُرسل للنموذج).
                if (!message.isUser && message.systemNote.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF161616), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            "خلاصة النظام",
                            color = Color(0xFF7A7A7A),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            com.lion.ai.core.AnswerGuard.sanitizeForDisplay(message.systemNote),
                            color = Color(0xFFB0B0B0),
                            fontSize = 11.sp
                        )
                    }
                }


                if (message.replyTo?.isNotBlank() == true) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "رد على رسالة سابقة",
                        color = Color(0xFFEDEDED),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // عرض الروابط في بطاقات منفصلة — الروابط القابلة للتشغيل (يوتيوب/صوت/فيديو/صورة)
                // تُرسم كمشغّل حقيقي داخل الدردشة بدل زر يخرج من التطبيق: هذا هو علاج «الأغنية
                // تُقدَّم كرابط بلا صوت ولا تفاعل».
                if (links.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    val embedded = remember(message.text) { embeddedMediaUrls(message.text) }
                    links.forEach { url ->
                        val alreadyShown = embedded.any { e -> e == url || e.contains(url) || url.contains(e) }
                        if (alreadyShown) return@forEach
                        val ref = MediaLinks.classify(url)
                        when {
                            ref != null && ref.kind == MediaLinks.Kind.IMAGE -> ImageCard(url)
                            ref != null && (ref.needsEmbed || ref.isDirect) -> TvMediaCard(url)
                            else -> TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(url.removePrefix("https://").removePrefix("http://").removePrefix("www."), color = Color(0xFFEDEDED), fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
                if (message.ytUrl != null || message.ytmUrl != null || message.anghamiUrl != null || message.browserUrl != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        if (message.ytUrl != null) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(message.ytUrl))
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2E2E2E)
                                ),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("▶ يوتيوب", color = Color.White, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        if (message.ytmUrl != null) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(message.ytmUrl))
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2E2E2E)
                                ),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("YT Music", color = Color.White, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        if (message.anghamiUrl != null) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(message.anghamiUrl))
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2E2E2E)
                                ),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("أنغامي", color = Color.White, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                        if (message.browserUrl != null) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(message.browserUrl))
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2E2E2E)
                                ),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("المتصفح", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (!message.isUser && message.sources.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("المصادر", color = Color(0xFFEDEDED), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    message.sources.forEachIndexed { sourceIndex, source ->
                        val host = runCatching { Uri.parse(source.url).host }.getOrNull()
                            ?.removePrefix("www.") ?: ""
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url)))
                                    }
                                }
                                .padding(vertical = 3.dp)
                        ) {
                            Text(
                                "${sourceIndex + 1}. ${source.title}",
                                color = Color(0xFFEDEDED),
                                fontSize = 11.sp,
                                maxLines = 2
                            )
                            Text(
                                if (host.isBlank()) source.url else host,
                                color = Color(0xFF7A7A7A),
                                fontSize = 9.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
                val pending = message.pending
                if (message.isUser) {
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        ActionIcon(Icons.Filled.ContentCopy, "نسخ") {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Lion AI", message.text))
                        }
                    }
                }
                if (pending != null) {
                    Spacer(Modifier.height(8.dp))
                    pending.candidates.forEach { r ->
                        Column(modifier = Modifier.padding(vertical = 3.dp)) {
                            Text("${r.name} • ${r.number}", color = Color(0xFFB0B0B0), fontSize = 12.sp)
                            Row {
                                Button(
                                    onClick = { onPendingChoice(index, pending, r, "sms") },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED)),
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        if (pending.kind == ActionKind.CALL) "اتصال" else "SMS",
                                        color = Color(0xFF0D0D0D),
                                        fontSize = 12.sp
                                    )
                                }
                                if (pending.kind == ActionKind.SMS && pending.triggerAt == null && r.waNumber != null) {
                                    Spacer(Modifier.width(6.dp))
                                    Button(
                                        onClick = { onPendingChoice(index, pending, r, "whatsapp") },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E)),
                                        shape = RoundedCornerShape(20.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("واتساب", color = Color.White, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    TextButton(onClick = { onPendingChoice(index, pending, null, "") }) {
                        Text("✖ إلغاء", color = Color(0xFFD0D0D0), fontSize = 12.sp)
                    }
                }
                if (!message.isUser) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ActionIcon(Icons.Filled.ContentCopy, "نسخ") {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Lion AI", FileDelivery.strip(message.text)))
                        }
                        if (canRegenerate) {
                            ActionIcon(Icons.Filled.Refresh, "إعادة", onRegenerate)
                        }
                        ActionIcon(Icons.AutoMirrored.Filled.Reply, "رد على هذا الرد", onReply)
                        ActionIcon(Icons.AutoMirrored.Filled.VolumeUp, "استماع") {
                            tts?.speak(FileDelivery.strip(message.text).take(500), TextToSpeech.QUEUE_FLUSH, null, null)
                        }
                        ActionIcon(Icons.Filled.Stop, "إيقاف") { tts?.stop() }
                    }
                }
            }
        }
    }
}

@Composable
fun ChatRow(
    meta: ChatMeta,
    selected: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onAutoTitle: () -> Unit,
    onArchiveToggle: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit = {},
    onHandoff: () -> Unit = {},
    onContinue: () -> Unit = {}
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .background(
                if (selected) Color(0xFF1A1A1A) else Color.Transparent,
                RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onOpen)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChatModeBadge(ChatMode.fromId(meta.mode))
        Spacer(Modifier.width(4.dp))
        Text(
            meta.title,
            color = if (selected) Color(0xFFEDEDED) else Color.White,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, "خيارات", tint = Color(0xFF9A9A9A))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("تغيير الاسم") },
                    onClick = {
                        menu = false
                        onRename()
                    }
                )
                DropdownMenuItem(
                    text = { Text("مشاركة المحادثة") },
                    onClick = {
                        menu = false
                        onShare()
                    }
                )
                DropdownMenuItem(
                    text = { Text("ترحيل المحادثة (ملخص)") },
                    onClick = {
                        menu = false
                        onHandoff()
                    }
                )
                DropdownMenuItem(
                    text = { Text("متابعة في محادثة جديدة") },
                    onClick = {
                        menu = false
                        onContinue()
                    }
                )
                DropdownMenuItem(
                    text = { Text("عنوان تلقائي") },
                    onClick = {
                        menu = false
                        onAutoTitle()
                    }
                )
                DropdownMenuItem(
                    text = { Text(if (meta.archived) "إلغاء الأرشفة" else "أرشفة") },
                    onClick = {
                        menu = false
                        onArchiveToggle()
                    }
                )
                DropdownMenuItem(
                    text = { Text("حذف", color = Color(0xFFD0D0D0)) },
                    onClick = {
                        menu = false
                        onDelete()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduledScreen(
    items: List<ScheduledItem>,
    onBack: () -> Unit,
    onDelete: (Int) -> Unit
) {
    Scaffold(
        containerColor = Color(0xFF0D0D0D),
        topBar = {
            TopAppBar(
                title = { Text("المجدولات (${items.size})", color = Color(0xFFEDEDED)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "رجوع", tint = Color(0xFFEDEDED))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1A1A1A))
            )
        }
    ) { padding ->
        if (items.isEmpty()) {
            Box(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "لا توجد تذكيرات أو رسائل مجدولة.\nجرّب: ذكرني بعد نصف ساعة أن أتصل بأحمد",
                    color = Color(0xFFB0B0B0)
                )
            }
        } else {
            LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
                items(items, key = { it.id }) { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val label = when (item.kind) {
                                ActionKind.REMINDER -> "تذكير"
                                ActionKind.SMS -> "رسالة إلى ${item.name}"
                                ActionKind.CALL -> "اتصال بـ ${item.name}"
                            }
                            Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                TimeFmt.whenText(item.whenMillis) +
                                    if (item.repeatMs > 0) "  ${RepeatFmt.label(item.repeatMs)}" else "",
                                color = Color(0xFFEDEDED),
                                fontSize = 12.sp
                            )
                            if (item.text.isNotBlank()) {
                                Text(item.text, color = Color(0xFFB0B0B0), fontSize = 13.sp, maxLines = 3)
                            }
                        }
                        IconButton(onClick = { onDelete(item.id) }) {
                            Icon(Icons.Filled.Delete, "حذف", tint = Color(0xFFD0D0D0))
                        }
                    }
                    HorizontalDivider(color = Color(0xFF2A2A2A))
                }
            }
        }
    }
}

