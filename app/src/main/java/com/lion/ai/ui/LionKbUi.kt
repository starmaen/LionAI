package com.lion.ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.knowledge.KbRow
import com.lion.ai.knowledge.LionKb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val KIND_LABELS = mapOf(
    "docs" to "📚 توثيق", "web" to "🌐 بحث", "qa" to "💬 أسئلة", "exp" to "🧪 تجارب",
    "lesson" to "🛠 دروس", "pkg" to "📦 حزم", "mcp" to "🔌 MCP"
)

/** إدارة قاعدة معرفة Lion-1: إحصاء لكل نوع، عرض آخر المحفوظ مع حذف فردي، ومسح التجارب أو الكل. */
@Composable
fun LionKbPanel(muted: Color) {
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var stats by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var rows by remember { mutableStateOf<List<KbRow>>(emptyList()) }
    var open by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }

    LaunchedEffect(version, open) {
        withContext(Dispatchers.IO) {
            val kb = LionKb.get()
            stats = kb?.stats().orEmpty()
            rows = if (open) kb?.recent(null, 15).orEmpty() else emptyList()
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text("🧠 قاعدة معرفة Lion-1", color = Color(0xFFEDEDED), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(
            if (stats.isEmpty()) "فارغة بعد — تمتلئ تلقائياً من أسئلتك وأعمالك الناجحة ومن المصادر."
            else stats.entries.joinToString("  ·  ") { (KIND_LABELS[it.key] ?: it.key) + " " + it.value },
            color = muted, fontSize = 11.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { open = !open }) { Text(if (open) "إخفاء" else "عرض آخر المحفوظ", fontSize = 11.sp) }
            TextButton(onClick = {
                scope.launch {
                    val n = withContext(Dispatchers.IO) { LionKb.get()?.clear(listOf("exp", "lesson", "qa")) ?: 0 }
                    note = "🗑 حُذف $n من التجارب والدروس والأسئلة"
                    version++
                }
            }) { Text("مسح التجارب والدروس", fontSize = 11.sp) }
            TextButton(onClick = {
                if (!confirmAll) {
                    confirmAll = true
                    note = "اضغط «مسح الكل» مرة ثانية للتأكيد"
                } else {
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { LionKb.get()?.clear(null) ?: 0 }
                        confirmAll = false
                        note = "🗑 حُذفت القاعدة كلها ($n)"
                        version++
                    }
                }
            }) { Text(if (confirmAll) "تأكيد مسح الكل" else "مسح الكل", fontSize = 11.sp) }
        }
        if (note.isNotBlank()) Text(note, color = muted, fontSize = 11.sp)
        if (open) {
            if (rows.isEmpty()) Text("لا محفوظات.", color = muted, fontSize = 11.sp)
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.title.take(70), color = Color(0xFFEDEDED), fontSize = 12.sp, maxLines = 1)
                        Text((KIND_LABELS[r.kind] ?: r.kind) + " · " + r.host.ifBlank { "محلي" }, color = muted, fontSize = 10.sp)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { LionKb.get()?.delete(r.id) }
                            version++
                        }
                    }) { Text("حذف", fontSize = 11.sp) }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
