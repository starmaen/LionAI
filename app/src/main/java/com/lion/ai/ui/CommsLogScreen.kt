package com.lion.ai.ui

import android.content.SharedPreferences
import com.lion.ai.agent.Orchestrator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.agent.ActionKind
import com.lion.ai.agent.ActionLog
import com.lion.ai.agent.LogDirection
import com.lion.ai.agent.LogStatus
import com.lion.ai.agent.TimeFmt

/** سجل الرسائل والاتصالات: الحالة الفعلية، والرد الوارد، والحذف. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommsLogScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit
) {
    var entries by remember { mutableStateOf(ActionLog.list(prefs)) }
    var confirmClear by remember { mutableStateOf(false) }

    fun reload() {
        entries = ActionLog.list(prefs)
    }

    Scaffold(
        containerColor = Color(0xFF0D0D0D),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "سجل الرسائل والاتصالات (${entries.size})",
                        color = Color(0xFFEDEDED),
                        fontSize = 18.sp
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "رجوع", tint = Color(0xFFEDEDED))
                    }
                },
                actions = {
                    if (entries.isNotEmpty()) {
                        IconButton(onClick = { confirmClear = true }) {
                            Icon(Icons.Filled.Delete, "مسح السجل كله", tint = Color(0xFFD0D0D0))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1A1A1A))
            )
        }
    ) { padding ->
        if (entries.isEmpty()) {
            Box(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "لا توجد رسائل أو مكالمات بعد.\nجرّب: أرسل رسالة لأحمد أني سأتأخر عشر دقائق",
                    color = Color(0xFFB0B0B0)
                )
            }
        } else {
            LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
                // LION-ORCHESTRATOR: لوحة المراقبة المبسّطة أعلى السجل — إحصاء طبقة التنسيق
                // (المسارات، الحالات، متوسط الزمن، أكثر أسباب الفشل) من سجل التتبّع.
                val orch = Orchestrator.summary(prefs)
                if (orch.total > 0 || orch.running > 0) {
                    item(key = "orch-summary") {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text(
                                "📊 تنفيذ الطلبات: ${orch.total} مسجّل · ✅ ${orch.succeeded} · ❌ ${orch.failed}" +
                                    " · ⏳ ${orch.running} قيد التنفيذ · ⏱ متوسط ${orch.avgLatencyMs / 1000.0}s",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (orch.topFailures.isNotEmpty()) {
                                Text(
                                    "الأعطال المتكررة: " + orch.topFailures.joinToString(" · ") { "${it.first} ×${it.second}" },
                                    color = Color(0xFFE08A8A),
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider(color = Color(0xFF2A2A2A))
                        }
                    }
                }
                items(entries, key = { it.id }) { entry ->
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(
                            if (entry.kind == ActionKind.CALL) "📞" else if (entry.direction == LogDirection.IN) "📥" else "📨",
                            fontSize = 20.sp
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    entry.name.ifBlank { entry.number } +
                                        (if (entry.number.isNotBlank() && entry.name.isNotBlank()) " · ${entry.number}" else ""),
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    entry.status,
                                    color = if (entry.status == LogStatus.FAILED) Color(0xFFE08A8A) else Color(0xFF9AC7A0),
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                TimeFmt.whenText(entry.at),
                                color = Color(0xFF8A8A8A),
                                fontSize = 11.sp
                            )
                            if (entry.message.isNotBlank()) {
                                Text(
                                    entry.message,
                                    color = Color(0xFFD0D0D0),
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(top = 3.dp)
                                )
                            }
                            if (entry.note.isNotBlank()) {
                                Text(
                                    entry.note,
                                    color = Color(0xFF9A9A9A),
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            if (entry.reply.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Column(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF222222))
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text("رد جهة الاتصال:", color = Color(0xFFB0B0B0), fontSize = 10.sp)
                                    Text(entry.reply, color = Color(0xFFEDEDED), fontSize = 13.sp)
                                }
                            }
                        }
                        IconButton(onClick = {
                            ActionLog.delete(prefs, entry.id)
                            reload()
                        }) {
                            Icon(Icons.Filled.Delete, "حذف", tint = Color(0xFFD0D0D0))
                        }
                    }
                    HorizontalDivider(color = Color(0xFF2A2A2A))
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("مسح السجل كله", color = Color.White) },
            text = { Text("سيُحذف سجل الرسائل والمكالمات والردود من هذا الجهاز. لا يمكن التراجع.", color = Color.White) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    ActionLog.clear(prefs)
                    reload()
                }) { Text("مسح الكل", color = Color(0xFFD0D0D0)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("إلغاء", color = Color.White) }
            }
        )
    }
}
