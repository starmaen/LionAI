package com.lion.ai.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.data.FileDelivery
import com.lion.ai.data.MediaDownloader
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaOps
import com.lion.ai.media.MediaRunner
import com.lion.ai.media.MediaStore
import com.lion.ai.tools.FileTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * مكتبة الوسائط كخيار داخل المحادثة — لا صفحة مستقلة تبدو تطبيقاً مرفقاً.
 *
 * تُفتح كورقة سفلية فوق شاشة الدردشة الحالية فتبقى المحادثة مكانها: كل ما نزّله أو ولّده أو
 * حوّله المستخدم هنا قابل للبحث والتصفية، ولكل عنصر إجراءات: تشغيل في المشغّل المشترك،
 * **إرفاق للمحادثة** (يُدرج [[MEDIA:المسار]] في رسالة المستخدم فيشغّله أي مزود بضغطة)،
 * تنزيل، مشاركة، وحذف. وفي أعلاها حالة أدوات الوسائط (ffmpeg / yt-dlp) مع تثبيت بزر واحد.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaLibraryPickerSheet(
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onPlay: (String, String) -> Unit,
    onAttach: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<MediaLibrary.Entry>>(emptyList()) }
    var filter by remember { mutableStateOf<MediaLibrary.Kind?>(null) }
    var query by remember { mutableStateOf("") }
    var tools by remember { mutableStateOf<List<Triple<String, Boolean, String>>>(emptyList()) }
    var toolBusy by remember { mutableStateOf("") }
    var toolReport by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(tick) {
        entries = withContext(Dispatchers.IO) { MediaStore.syncFromDisk(context) }
        tools = withContext(Dispatchers.IO) { runCatching { MediaRunner.status(context) }.getOrDefault(emptyList()) }
    }

    val shown = remember(entries, filter, query) {
        MediaLibrary.smartSearch(MediaLibrary.ofKind(entries, filter), query)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF0D0D0D)
    ) {
        Column(Modifier.fillMaxWidth().heightIn(min = 320.dp, max = 680.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("🎬 مكتبة الوسائط", color = Color(0xFFEDEDED), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${entries.size} وسيطاً · ${shown.size} معروض · اضغط «إرفاق» ليصلك الملف مع رسالتك",
                        color = Color(0xFF9A9A9A), fontSize = 10.sp
                    )
                }
                TextButton(onClick = { tick++ }) { Text("↻", color = Color(0xFFEDEDED), fontSize = 15.sp) }
                TextButton(onClick = onDismiss) { Text("إغلاق", color = Color(0xFFB0B0B0), fontSize = 11.sp) }
            }

            // أدوات الوسائط
            Surface(
                color = Color(0xFF161616),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            ) {
                Column(Modifier.padding(9.dp)) {
                    Text(
                        "أدوات الوسائط (تثبيت تلقائي عند أول حاجة)",
                        color = Color(0xFFEDEDED), fontSize = 11.sp, fontWeight = FontWeight.Bold
                    )
                    tools.forEach { (name, ready, use) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (ready) "✅" else "⬇️", fontSize = 12.sp)
                            Spacer(Modifier.width(5.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, color = Color(0xFFEDEDED), fontSize = 11.sp)
                                Text(use, color = Color(0xFF8A8A8A), fontSize = 9.sp, maxLines = 1)
                            }
                            if (!ready) {
                                TextButton(
                                    enabled = toolBusy.isBlank(),
                                    onClick = {
                                        toolBusy = name
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) { MediaRunner.install(context, name) }
                                            toolBusy = ""
                                            toolReport = if (ok) "✅ ثُبّتت $name" else "❌ فشل تثبيت $name — جرّب لاحقاً أو من أدوات المطوّر"
                                            tick++
                                        }
                                    }
                                ) { Text("تثبيت", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                            }
                        }
                    }
                    if (tools.isEmpty()) {
                        Text("تُقرأ الحالة عند التحديث ↻", color = Color(0xFF8A8A8A), fontSize = 9.sp)
                    }
                    if (toolBusy.isNotBlank()) {
                        Text("⏳ يعمل: $toolBusy …", color = Color(0xFF9A9A9A), fontSize = 9.sp)
                    }
                    if (toolReport.isNotBlank()) {
                        Text(toolReport, color = Color(0xFFB0B0B0), fontSize = 9.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = toolBusy.isBlank(),
                            onClick = {
                                toolBusy = "كل الأدوات"
                                scope.launch {
                                    val report = withContext(Dispatchers.IO) { MediaRunner.installAll(context) }
                                    toolBusy = ""
                                    toolReport = report.take(300)
                                    tick++
                                }
                            }
                        ) { Text("تثبيت الكل", color = Color(0xFFEDEDED), fontSize = 10.sp) }
                        Text(
                            MediaOps.RECOMMENDED_TOOLS_HINT,
                            color = Color(0xFF8A8A8A), fontSize = 8.sp, maxLines = 2
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("بحث بالاسم أو المصدر…", color = Color(0xFF6A6A6A), fontSize = 11.sp) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                textStyle = TextStyle(color = Color(0xFFEDEDED), fontSize = 11.sp)
            )

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                FilterPill("الكل", filter == null) { filter = null }
                MediaLibrary.Kind.values().forEach { kind ->
                    FilterPill("${kind.icon} ${kind.label}", filter == kind) { filter = kind }
                }
            }
            HorizontalDivider(color = Color(0xFF262626))

            if (shown.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "لا وسائط هنا.\nكل صورة أو صوت أو فيديو ينزّله أو يولّده أو يحوّله التطبيق يُسجَّل هنا تلقائياً.",
                        color = Color(0xFF8A8A8A), fontSize = 11.sp
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(shown, key = { it.path }) { entry ->
                        MediaEntryRow(
                            entry = entry,
                            onPlay = { onPlay(localMediaUrl(context, entry.path), entry.name) },
                            onOrigin = { if (entry.originUrl.isNotBlank()) onPlay(entry.originUrl, entry.name) },
                            onAttach = { onAttach(entry.path) },
                            onDownload = {
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        // ملف محلي أولاً. عنصر مستورد من رابط (مساره هو الرابط نفسه):
                                        // كان التنزيل يفشل دائماً بـ«تعذّر الحفظ» لأن الملف ليس على القرص —
                                        // نجلبه الآن من رابطه الأصلي ثم نحفظه في Download/LionAI.
                                        val file = runCatching { FileTools.file(context, entry.path) }.getOrNull()
                                            ?.takeIf { it.isFile }
                                            ?: run {
                                                val src = entry.originUrl.ifBlank { entry.path }
                                                if (src.startsWith("http")) {
                                                    runCatching { MediaDownloader.toWorkspace(context, src) }.getOrNull()
                                                } else null
                                            }
                                        file?.let { FileDelivery.saveFile(context, it) }
                                    }
                                    Toast.makeText(
                                        context,
                                        saved?.let { "حُفظ في $it" } ?: "تعذّر الحفظ",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            onShare = {
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        val file = runCatching { FileTools.file(context, entry.path) }.getOrNull()
                                        file != null && FileDelivery.share(context, file)
                                    }
                                    if (!ok) Toast.makeText(context, "تعذّرت المشاركة", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDelete = {
                                MediaStore.remove(context, entry.path, deleteFile = true)
                                tick++
                            }
                        )
                        HorizontalDivider(color = Color(0xFF1E1E1E))
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaEntryRow(
    entry: MediaLibrary.Entry,
    onPlay: () -> Unit,
    onOrigin: () -> Unit,
    onAttach: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var confirmDelete by remember(entry.path) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF202020)),
                contentAlignment = Alignment.Center
            ) { Text(entry.kindOf.icon, fontSize = 18.sp) }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f).clickable { onPlay() }) {
                Text(
                    entry.name, color = Color(0xFFEDEDED), fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${entry.source.icon} ${entry.source.label} · ${MediaLibrary.humanSize(entry.bytes)}" +
                        if (entry.details.isNotBlank()) " · ${entry.details}" else "",
                    color = Color(0xFF9A9A9A), fontSize = 10.sp, maxLines = 1
                )
                if (entry.note.isNotBlank()) {
                    Text(
                        entry.note, color = Color(0xFF7A7A7A), fontSize = 9.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text("▶", color = Color(0xFFEDEDED), fontSize = 15.sp, modifier = Modifier.padding(horizontal = 6.dp).clickable { onPlay() })
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            TextButton(onClick = onPlay) { Text("▶ تشغيل", color = Color(0xFFEDEDED), fontSize = 10.sp) }
            TextButton(onClick = onAttach) { Text("📎 إرفاق للمحادثة", color = Color(0xFFFFD54F), fontSize = 10.sp) }
            TextButton(onClick = onDownload) { Text("⬇️ تنزيل", color = Color(0xFFB0B0B0), fontSize = 10.sp) }
            TextButton(onClick = onShare) { Text("🔗 مشاركة", color = Color(0xFFB0B0B0), fontSize = 10.sp) }
            if (entry.originUrl.isNotBlank()) {
                TextButton(onClick = onOrigin) { Text("↗ المصدر", color = Color(0xFFB0B0B0), fontSize = 10.sp) }
            }
            if (!confirmDelete) {
                TextButton(onClick = { confirmDelete = true }) { Text("🗑 حذف", color = Color(0xFFB0B0B0), fontSize = 10.sp) }
            } else {
                TextButton(onClick = onDelete) { Text("تأكيد الحذف", color = Color(0xFFE57373), fontSize = 10.sp) }
                TextButton(onClick = { confirmDelete = false }) { Text("إلغاء", color = Color(0xFFB0B0B0), fontSize = 10.sp) }
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) Color(0xFFEDEDED) else Color(0xFF232323),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF0D0D0D) else Color(0xFFD0D0D0),
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

/** مسار داخلي → file:// ليفتحه المشغّل مباشرة. */
internal fun localMediaUrl(context: android.content.Context, path: String): String {
    val clean = path.trim()
    if (clean.startsWith("file://") || clean.startsWith("http")) return clean
    val file = runCatching { FileTools.file(context, clean) }.getOrNull()
    return if (file != null && file.isFile) "file://" + file.absolutePath else clean
}
