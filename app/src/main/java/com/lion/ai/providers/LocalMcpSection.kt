package com.lion.ai.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.lion.ai.tools.LocalMcp
import com.lion.ai.tools.McpCatalog
import com.lion.ai.tools.McpServerControl

private val LG_GOLD = Color(0xFFEDEDED)
private val LG_MUTED = Color(0xFF9A9A9A)

/** قائمة خوادم MCP المحلية: تشغيل وإيقاف وحذف، وإضافة خادم جديد يبدأ فوراً. */
@Composable
fun LocalMcpSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(emptyList<LocalMcp>()) }
    var running by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newCommand by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val list = McpServerControl.list(context)
                val alive = list.filter { McpServerControl.isRunning(it) }
                McpServerControl.syncRegistered(context, alive)
                list to alive.map { it.name }.toSet()
            }
            entries = snapshot.first
            running = snapshot.second
        }
    }

    fun act(work: () -> String) {
        scope.launch {
            busy = true
            status = "⏳ جارٍ التنفيذ…"
            status = withContext(Dispatchers.IO) { work() }
            reload()
            busy = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    val colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = LG_GOLD,
        unfocusedBorderColor = Color(0xFF2A2A2A),
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        cursorColor = LG_GOLD
    )

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1A1A1A), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("🧩 خوادم MCP المحلية", color = LG_GOLD, fontWeight = FontWeight.Bold)
        Text(
            "كل خادم على منفذه الخاص، ويُشغَّل تلقائياً عند فتح التطبيق. الخادم المضاف هنا يبدأ فوراً.",
            color = LG_MUTED, fontSize = 11.sp
        )
        entries.forEach { entry ->
            val on = entry.name in running
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (on) "🟢 " else "⚪ ") + entry.name + " · المنفذ " + entry.port,
                        color = Color.White, fontSize = 12.sp
                    )
                    Text(entry.command, color = LG_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 2)
                }
                Button(
                    enabled = !busy && !on,
                    onClick = { act { McpServerControl.start(context, entry) } },
                    colors = ButtonDefaults.buttonColors(containerColor = LG_GOLD)
                ) { Text("تشغيل", color = Color(0xFF0D0D0D), fontSize = 11.sp) }
                Spacer(Modifier.width(4.dp))
                Button(
                    enabled = !busy && on,
                    onClick = { act { McpServerControl.stop(context, entry) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
                ) { Text("إيقاف", color = LG_GOLD, fontSize = 11.sp) }
                TextButton(
                    enabled = !busy && !on,
                    onClick = { act { McpServerControl.remove(context, entry.name) } }
                ) { Text("حذف", color = LG_GOLD, fontSize = 11.sp) }
            }
        }
        if (entries.isEmpty()) Text("لا خوادم محلية بعد.", color = LG_MUTED, fontSize = 11.sp)
        if (status.isNotBlank()) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(status, color = if (status.startsWith("✅")) LG_GOLD else LG_MUTED, fontSize = 11.sp)
            }
        }
        TextButton(enabled = !busy, onClick = { reload() }) { Text("🔄 تحديث", color = LG_GOLD, fontSize = 11.sp) }

        McpCatalogPicker(
            added = entries.map { it.name }.toSet(),
            busy = busy,
            onAdd = { id, command -> act { McpServerControl.add(context, id, command) } }
        )

        Text("➕ إضافة خادم محلي جديد", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        OutlinedTextField(
            value = newName,
            onValueChange = { newName = it.trim() },
            singleLine = true,
            label = { Text("اسم الخادم (إنجليزي صغير)") },
            colors = colors,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = newCommand,
            onValueChange = { newCommand = it },
            maxLines = 3,
            label = { Text("الأمر (مثل: npx -y @modelcontextprotocol/server-memory)") },
            colors = colors,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            enabled = !busy && newName.isNotBlank() && newCommand.isNotBlank(),
            onClick = {
                val n = newName
                val c = newCommand
                newName = ""
                newCommand = ""
                act { McpServerControl.add(context, n, c) }
            },
            colors = ButtonDefaults.buttonColors(containerColor = LG_GOLD)
        ) { Text("إضافة وتشغيل", color = Color(0xFF0D0D0D)) }
    }
}

/** خوادم جاهزة من الدليل المدمج: ضغطة واحدة تضيف الخادم وتشغّله بدل كتابة الأمر يدوياً. */
@Composable
private fun McpCatalogPicker(added: Set<String>, busy: Boolean, onAdd: (String, String) -> Unit) {
    val available = McpCatalog.LOCAL.filter { it.id !in added }
    if (available.isEmpty()) return
    Text("📚 خوادم جاهزة (ضغطة واحدة)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    available.forEach { e ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.name, color = Color.White, fontSize = 12.sp)
                Text(e.description, color = LG_MUTED, fontSize = 10.sp, maxLines = 3)
            }
            Button(
                enabled = !busy,
                onClick = { onAdd(e.id, e.target) },
                colors = ButtonDefaults.buttonColors(containerColor = LG_GOLD)
            ) { Text("إضافة", color = Color(0xFF0D0D0D), fontSize = 11.sp) }
        }
    }
}
