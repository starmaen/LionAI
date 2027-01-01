package com.lion.ai.ui

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.data.UserWebSites
import com.lion.ai.web.MediaPages

private val KINDS = listOf("image" to "صور", "video" to "فيديو", "audio" to "صوت")

/** لوحة صفحات الوسائط الواحدة: قائمة منسدلة لكل صفحة (كصفحات الويب) ثم إضافة بالرابط. */
@Composable
internal fun MediaProvidersPanel(prefs: SharedPreferences, onOpenSession: () -> Unit = {}) {
    LionChatSettingsCard(
        prefs,
        title = "صفحات الوسائط",
        initiallyExpanded = true,
        mediaMode = true,
        filter = { MediaPages.isPage(it) },
        onOpenSession = onOpenSession
    )
    MediaPagesSection(prefs)
}

/** إضافة صفحة وسائط جديدة بالرابط. بقية الخيارات (اختيار كمزود للميديا، فحص، جلسة، محددات، مهلة) في قائمة كل صفحة. */
@Composable
internal fun MediaPagesSection(prefs: SharedPreferences) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("image") }
    var message by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth()) {
        Text("إضافة صفحة وسائط بالرابط", color = Color(0xFF9A9A9A), fontSize = 11.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
        OutlinedTextField(
            value = name, onValueChange = { name = it }, singleLine = true,
            label = { Text("اسم الصفحة (اختياري)", fontSize = 11.sp) }, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = url, onValueChange = { url = it }, singleLine = true,
            label = { Text("رابط صفحة التوليد https://", fontSize = 11.sp) }, modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            KINDS.forEach { (id, label) -> HubPill(label, kind == id) { kind = id } }
            TextButton(onClick = {
                message = runCatching { UserWebSites.add(prefs, name, url, kind) }.fold(
                    {
                        name = ""
                        url = ""
                        "✅ أُضيفت «${it.label}» — تظهر الآن في القائمة أعلاه."
                    },
                    { "❌ ${it.message}" }
                )
            }) { Text("➕ إضافة", fontSize = 11.sp) }
        }
        if (message.isNotBlank()) Text(message, color = Color(0xFFD8D8D8), fontSize = 11.sp)
    }
}
