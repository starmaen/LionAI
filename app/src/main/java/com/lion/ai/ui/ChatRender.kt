package com.lion.ai.ui
import androidx.compose.ui.platform.LocalContext
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.lion.ai.core.AnswerGuard
import com.lion.ai.core.Glyphs
import com.lion.ai.data.FileDelivery
import com.lion.ai.tools.CodeRunner
import com.lion.ai.tools.FileTools
import com.lion.ai.tools.ShellResult


/** أجزاء الرد بالترتيب: نص، كتلة كود، بطاقة ملف، صورة، فيديو، صوت. */
internal sealed interface Seg {
    data class Text(val text: String) : Seg
    data class Code(val lang: String, val code: String) : Seg
    data class FileRef(val path: String) : Seg
    data class Image(val url: String) : Seg
    data class Video(val url: String) : Seg
    /** صوت (أغنية/تسجيل/بودكاست): مشغّل صوت حقيقي داخل الدردشة. */
    data class Audio(val url: String) : Seg
    /** وسيط يُفتح في شاشة التلفزيون الموحّدة (يوتيوب/صوت/بث/ملف). */
    data class Tv(val url: String) : Seg
}

/**
 * المجموعات: 1-2 كتلة كود، 3 علامة [[FILE:..]]، 4 رابط صورة/فيديو/صوت بصيغة ![](..)
 * (http/https وdata:image وdata:video وdata:audio وfile://)، 5 علامة [[VIDEO:..]]،
 * 6 علامة [[AUDIO:..]]، 7 علامة [[MEDIA:..]] لشاشة التلفزيون.
 */
private val SEG_PATTERN = Regex(
    "```([\\w+#.-]*)[ \\t]*\\r?\\n([\\s\\S]*?)```|\\[\\[FILE:([^\\]|]+)(?:\\|[^\\]]*)?\\]\\]|!\\[(?:.*?)\\]\\(((?:https?://|data:image/|data:video/|data:audio/|file://|(?:\\./)?(?:media|uploads|gen)/)(?:[^()\\s]|\\([^()\\s]*\\))+)\\)|\\[\\[VIDEO:([^\\]|]+)(?:\\|[^\\]]*)?\\]\\]|\\[\\[AUDIO:([^\\]|]+)(?:\\|[^\\]]*)?\\]\\]|\\[\\[MEDIA:([^\\]]+)\\]\\]"
)

/** بقايا ترقيم/نقاط قائمة تبقى بعد استخراج رابط الوسيط من بند («- » أو «1.»): لا تُعرض نصاً. */
private val STRAY_MARKS = Regex("^[\\s\\-*•·:>.()\\d]*$")

internal fun parseSegments(rawText: String): List<Seg> {
    val text = com.lion.ai.core.MediaGuide.normalizeBareMedia(rawText)
    val out = mutableListOf<Seg>()
    var cursor = 0
    SEG_PATTERN.findAll(text).forEach { m ->
        if (m.range.first > cursor) {
            val chunk = text.substring(cursor, m.range.first).trim()
            if (chunk.isNotBlank() && !STRAY_MARKS.matches(chunk)) out.add(Seg.Text(chunk))
        }
        val filePath = m.groups[3]?.value
        val mediaUrl = m.groups[4]?.value
        val videoUrl = m.groups[5]?.value
        val audioUrl = m.groups[6]?.value
        val tvUrl = m.groups[7]?.value
        if (tvUrl != null) {
            if (tvUrl.isNotBlank()) out.add(Seg.Tv(tvUrl.trim()))
        } else if (filePath != null) {
            if (filePath.isNotBlank()) out.add(Seg.FileRef(filePath.trim()))
        } else if (audioUrl != null) {
            if (audioUrl.isNotBlank()) out.add(Seg.Audio(audioUrl.trim()))
        } else if (videoUrl != null) {
            if (videoUrl.isNotBlank()) out.add(Seg.Video(videoUrl.trim()))
        } else if (mediaUrl != null) {
            val clean = mediaUrl.trim()
            out.add(
                when {
                    isAudioUrl(clean) -> Seg.Audio(clean)
                    isVideoUrl(clean) -> Seg.Video(clean)
                    else -> Seg.Image(clean)
                }
            )
        } else {
            out.add(Seg.Code(m.groupValues[1].ifBlank { "code" }, m.groupValues[2].trimEnd()))
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        val tail = text.substring(cursor).trim()
        if (tail.isNotBlank() && !STRAY_MARKS.matches(tail)) out.add(Seg.Text(tail))
    }
    return out
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "تم النسخ", Toast.LENGTH_SHORT).show()
}

private fun mdInline(line: String): AnnotatedString = Glyphs.tint(mdInlineRaw(line))

private fun mdInlineRaw(line: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < line.length) {
        if (line.startsWith("**", i)) {
            val end = line.indexOf("**", i + 2)
            if (end > 0) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.substring(i + 2, end)) }
                i = end + 2
                continue
            }
        }
        if (line[i] == '`') {
            val end = line.indexOf('`', i + 1)
            if (end > 0) {
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = Color(0xFF2A2A2A),
                        color = Color(0xFFEDEDED)
                    )
                ) { append(line.substring(i + 1, end)) }
                i = end + 1
                continue
            }
        }
        append(line[i])
        i++
    }
}

/** نص Markdown خفيف: عناوين، قوائم، **غامق**، `كود مضمّن`. */
@Composable
internal fun MdText(text: String, color: Color, size: Int = 15) {
    val lineH = (size * 1.65f).sp
    val dir = TextStyle(textDirection = TextDirection.Content)
    val lines = text.lines()
    Column {
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            val numbered = MD_NUMBERED.find(trimmed)
            when {
                trimmed.isBlank() -> { Spacer(Modifier.height(8.dp)); i++ }
                trimmed == "---" -> { Spacer(Modifier.height(4.dp)); i++ }
                isMdTableRow(trimmed) -> {
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size && isMdTableRow(lines[i].trim())) {
                        val cells = lines[i].trim().trim('|').split('|').map { it.trim() }
                        val separator = cells.all { c -> c.isNotEmpty() && c.all { ch -> ch == '-' || ch == ':' } }
                        if (!separator) rows.add(cells)
                        i++
                    }
                    MdTable(rows, color, size)
                }
                trimmed.startsWith("#") -> {
                    val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 3)
                    val body = trimmed.drop(level).trim()
                    val headSize = size + 4 - level
                    Text(
                        mdInline(body), color = color, fontSize = headSize.sp,
                        fontWeight = FontWeight.Bold, lineHeight = (headSize * 1.5f).sp, style = dir,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                    )
                    i++
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                    Row(Modifier.padding(start = 4.dp, top = 2.dp)) {
                        Text("•", color = Color(0xFF9A9A9A), fontSize = size.sp, lineHeight = lineH, modifier = Modifier.width(18.dp))
                        Text(mdInline(trimmed.drop(2).trim()), color = color, fontSize = size.sp, lineHeight = lineH, style = dir, modifier = Modifier.weight(1f))
                    }
                    i++
                }
                numbered != null -> {
                    Row(Modifier.padding(start = 4.dp, top = 2.dp)) {
                        Text(numbered.groupValues[1] + ".", color = Color(0xFF9A9A9A), fontSize = size.sp, lineHeight = lineH, modifier = Modifier.width(26.dp))
                        Text(mdInline(numbered.groupValues[2]), color = color, fontSize = size.sp, lineHeight = lineH, style = dir, modifier = Modifier.weight(1f))
                    }
                    i++
                }
                else -> {
                    Text(mdInline(trimmed), color = color, fontSize = size.sp, lineHeight = lineH, style = dir)
                    i++
                }
            }
        }
    }
}

private val MD_NUMBERED = Regex("^(\\d{1,2})[.)]\\s+(.+)$")

private fun isMdTableRow(s: String): Boolean = s.startsWith("|") && s.count { it == '|' } >= 2

@Composable
private fun MdTable(rows: List<List<String>>, color: Color, size: Int) {
    if (rows.isEmpty()) return
    val cols = rows.maxOf { it.size }
    Column(
        Modifier
            .padding(vertical = 6.dp)
            .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(8.dp))
            .horizontalScroll(rememberScrollState())
    ) {
        rows.forEachIndexed { r, cells ->
            Row(Modifier.background(if (r == 0) Color(0xFF1E1E1E) else Color.Transparent)) {
                for (c in 0 until cols) {
                    Text(
                        mdInline(cells.getOrElse(c) { "" }), color = color, fontSize = (size - 2).sp,
                        fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal,
                        style = TextStyle(textDirection = TextDirection.Content),
                        modifier = Modifier.width(130.dp).padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun CodeCard(lang: String, code: String, context: Context) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ShellResult?>(null) }
    val runnable = remember(lang) { CodeRunner.plan(lang) != null }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF161616),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF202020))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(lang, color = Color(0xFF9A9A9A), fontSize = 12.sp, modifier = Modifier.weight(1f))
                if (runnable) {
                    TextButton(enabled = !running, onClick = {
                        scope.launch {
                            running = true
                            result = withContext(Dispatchers.IO) { CodeRunner.run(context, lang, code, 30) }
                            running = false
                        }
                    }) { Text(if (running) "…" else "▶ تشغيل", color = Color(0xFFEDEDED), fontSize = 12.sp) }
                }
                IconButton(
                    onClick = {
                        val name = "code." + FileDelivery.extensionFor(lang)
                        val saved = FileDelivery.saveText(context, name, code)
                        Toast.makeText(
                            context,
                            if (saved != null) "حُفظ في $saved" else "تعذّر الحفظ",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Filled.Download, contentDescription = "حفظ كملف", tint = Color(0xFF9A9A9A), modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = { copyToClipboard(context, "code", code) },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "نسخ", tint = Color(0xFF9A9A9A), modifier = Modifier.size(18.dp))
                }
            }
            Text(
                code,
                color = Color(0xFFE6E6E6),
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            )
            result?.let {
                Text(
                    it.output,
                    color = if (it.ok) Color(0xFFEDEDED) else Color(0xFFEDEDED),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF101010)).padding(12.dp)
                )
            }
        }
    }
}

// ImageCard وVideoCard وFileOrMediaCard معرّفة في MediaCards.kt (عرض + تكبير + تنزيل + مشاركة).

/** بطاقة ملف/مجلد قابلة للتنزيل والمشاركة (المجلد يصل كملف ZIP). */
@Composable
internal fun FileCard(path: String, context: Context) {
    val file = remember(path) { FileDelivery.file(context, path) }
    val name = path.substringAfterLast('/')
    val ext = name.substringAfterLast('.', "").uppercase()
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF1E1E1E),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
    ) {
        Column {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF2B2B2B)),
                contentAlignment = Alignment.Center
            ) {
                Text(if (ext == "ZIP") "🗂️" else "📄", fontSize = 22.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    name,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (file == null) "الملف لم يعد متاحاً" else
                        (if (ext.isBlank()) "ملف" else ext) + " · " + FileTools.formatSize(file.length()),
                    color = Color(0xFF9A9A9A),
                    fontSize = 12.sp
                )
            }
            if (file != null) {
                IconButton(onClick = {
                    val saved = FileDelivery.saveFile(context, file)
                    if (saved != null) {
                        Toast.makeText(context, "حُفظ في $saved", Toast.LENGTH_LONG).show()
                    } else if (!FileDelivery.share(context, file)) {
                        Toast.makeText(context, "تعذّر الحفظ", Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Icon(Icons.Filled.Download, contentDescription = "تنزيل", tint = Color(0xFFEDEDED))
                }
                IconButton(onClick = { FileDelivery.share(context, file) }) {
                    Icon(Icons.Filled.Share, contentDescription = "مشاركة", tint = Color(0xFF9A9A9A))
                }
            }
        }
        if (file != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
                TextButton(onClick = {
                    if (!FileDelivery.open(context, file)) Toast.makeText(context, "لا يوجد تطبيق مناسب للفتح", Toast.LENGTH_SHORT).show()
                }) { Text(if (ext == "APK") "تثبيت" else "فتح", color = Color(0xFFEDEDED), fontSize = 11.sp) }
                TextButton(onClick = {
                    val uri = FileDelivery.contentUri(context, file)
                    if (uri != null) copyToClipboard(context, "رابط ملف محلي", uri)
                }) { Text("نسخ الرابط", color = Color(0xFF9A9A9A), fontSize = 11.sp) }
                if (FileDelivery.canRunInTermux(file)) {
                    TextButton(onClick = {
                        val ok = FileDelivery.runInTermux(context, file)
                        Toast.makeText(context, if (ok) "أُرسل إلى Termux" else "فعّل Allow External Apps في Termux ثم أعد المحاولة", Toast.LENGTH_LONG).show()
                    }) { Text(if (ext == "APK") "تثبيت عبر Termux" else "تنفيذ عبر Termux", color = Color(0xFFEDEDED), fontSize = 11.sp) }
                }
            }
        }
        }
    }
}

internal const val ASK_MARK = "— 💬 أنتظر ردك"

/** بطاقة قرار/صلاحية: شرح نصي غير قابل للتحديد + زرّا القرار الثابتان [موافق] و[رفض] + ملاحظات اختيارية. */
@Composable
internal fun AskCard(body: String, enabled: Boolean, onSend: (String) -> Unit) {
    var note by remember(body) { mutableStateOf("") }
    fun send(decision: String) {
        onSend(decision + if (note.isNotBlank()) "\nملاحظات: ${note.trim()}" else "")
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF171717),
        border = BorderStroke(1.dp, Color(0xFF3A3A3A)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("يحتاج العمل قرارك للمتابعة", color = Color(0xFFEDEDED), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            if (body.isNotBlank()) MdText(body, Color(0xFFE9E9E9))
            Spacer(Modifier.height(10.dp))
            // زرّا القرار مثبّتان دائماً أسفل البطاقة: إرادة المستخدم هي المحدّد، ولا يُرسل نص الشرح أبداً كردّ.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { send("✅ موافق، تابع") },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED), contentColor = Color(0xFF121212))
                ) { Text("✅ موافق", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = { send("⛔ لا تنفّذ") },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF131313), contentColor = Color(0xFFEDEDED)),
                    border = BorderStroke(1.dp, Color(0xFF3A3A3A))
                ) { Text("⛔ رفض", fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                enabled = enabled,
                placeholder = { Text("ملاحظات للتنفيذ (اختياري)", color = Color(0xFF8A8A8A), fontSize = 12.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFFEDEDED),
                    unfocusedBorderColor = Color(0xFF1A1A1A),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Color(0xFFEDEDED)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** محتوى الرسالة مرتّباً: نص منسّق، أكواد قابلة للنسخ والحفظ، بطاقات ملفات، صور وفيديو، وبطاقة قرار عند انتظار الرد. */
@Composable
internal fun MessageContent(
    text: String,
    isUser: Boolean,
    context: Context,
    askEnabled: Boolean = false,
    onAskReply: (String) -> Unit = {}
) {
    val askAt = if (!isUser) text.indexOf(ASK_MARK) else -1
    val shown = if (askAt >= 0) text.substring(0, askAt).trim() else text
    val segs = remember(shown) { shown.split("[[SPLIT]]").flatMap { parseSegments(it.trim()) } }
    val color = if (isUser) Color(0xFFF2F2F2) else Color(0xFFE9E9E9)
    Column {
        segs.forEach { seg ->
            when (seg) {
                is Seg.Text -> if (askAt >= 0 && seg === segs.last()) {
                    // فقرات الشرح (لماذا أسأل/نطاق الموافقة/لو رفضت…) تبقى نصاً غير قابل للتحديد؛
                    // القرار عبر زرّي «موافق/رفض» الثابتين في AskCard بدل تحويلها إلى خيارات ◉/○.
                    AskCard(AnswerGuard.sanitizeForDisplay(seg.text.trim()), askEnabled, onAskReply)
                } else {
                    // المستخدم: نصه كما هو. المزود: نصه يُنقّى للعرض فقط داخل AssistantTextWithReport بعد فصل
                    // خلاصة النظام القديمة (كان التنقية قبل الفصل تحذف علامة ** فلا يُعثر على عنوان الخلاصة أبداً).
                    if (isUser) MdText(seg.text, color) else AssistantTextWithReport(seg.text, color)
                }
                is Seg.Code -> CodeCard(seg.lang, seg.code, context)
                is Seg.FileRef -> FileOrMediaCard(seg.path, context)
                is Seg.Image -> ImageCard(com.lion.ai.media.MediaPaths.resolve(LocalContext.current, seg.url))
                is Seg.Video -> VideoCard(com.lion.ai.media.MediaPaths.resolve(LocalContext.current, seg.url))
                is Seg.Audio -> AudioCard(com.lion.ai.media.MediaPaths.resolve(LocalContext.current, seg.url))
                is Seg.Tv -> TvMediaCard(seg.url)
            }
        }
        if (askAt >= 0 && (segs.isEmpty() || segs.last() !is Seg.Text)) {
            AskCard("", askEnabled, onAskReply)
        }
    }
}

private val STATUS_REPORT_HEADING = Regex("(?m)^\\*\\*(?:ملخص العمل|تقرير مرحلي)\\*\\*")

private fun displayForm(text: String): String = Glyphs.modernize(AnswerGuard.sanitizeForDisplay(text))

@Composable
private fun AssistantTextWithReport(rawText: String, color: Color) {
    // الفصل على النص الخام (قبل التنقية): رسائل قديمة ما زالت تحمل «ملخص العمل» داخل نص المزود.
    val heading = STATUS_REPORT_HEADING.find(rawText)
    if (heading == null) {
        MdText(displayForm(rawText), color)
        return
    }
    val before = rawText.substring(0, heading.range.first).trimEnd().removeSuffix("---").trimEnd()
    if (before.isNotEmpty()) {
        MdText(displayForm(before), color)
        Spacer(Modifier.height(18.dp))
        SystemReportSeparator()
        Spacer(Modifier.height(12.dp))
    }
    StatusReportCard(displayForm(rawText.substring(heading.range.first).trim()), color)
}

@Composable
private fun SystemReportSeparator() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalAlignment = Alignment.End
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xFF3A4046))
        )
        Text(
            text = "📋 تقرير النظام — منفصل عن رد الوكيل",
            color = Color(0xFF8A9199),
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun StatusReportCard(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF1B1D20),
        border = BorderStroke(1.dp, Color(0xFF34383D)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            MdText(text, color)
        }
    }
}
