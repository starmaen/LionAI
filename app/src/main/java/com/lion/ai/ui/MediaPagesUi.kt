package com.lion.ai.ui

import android.content.SharedPreferences
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.data.UserWebSites
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.providerEnabled
import com.lion.ai.providers.setProviderEnabled
import com.lion.ai.web.MediaPages

private val KINDS = listOf("image" to "صور", "video" to "فيديو", "audio" to "صوت")

/** صفحات الوسائط: ربط بالشات، فتح مستقل، فحص، وإضافة صفحة جديدة بالرابط. */
@Composable
internal fun MediaPagesSection(
    prefs: SharedPreferences,
    selectedProvider: String,
    onLink: (String) -> Unit,
    onOpen: (String) -> Unit,
    onCheck: (String) -> Unit
) {
    var refresh by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("image") }
    var message by remember { mutableStateOf("") }
    val pages = remember(refresh) { PROVIDERS.filter { MediaPages.isPage(it) } }

    Column(Modifier.fillMaxWidth()) {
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
                        refresh++
                        "✅ أُضيفت «${it.label}»"
                    },
                    { "❌ ${it.message}" }
                )
            }) { Text("➕ إضافة", fontSize = 11.sp) }
        }
        if (message.isNotBlank()) Text(message, color = Color(0xFFD8D8D8), fontSize = 11.sp)

        pages.forEach { info ->
            var on by remember(info.id, refresh) { mutableStateOf(providerEnabled(prefs, info.id)) }
            val selected = selectedProvider == info.id
            fun choose() {
                on = true
                setProviderEnabled(prefs, info.id, true)
                onLink(info.id)
            }
            Surface(
                color = Color(0xFF1E1E1E),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .border(1.dp, Color(if (selected) 0xFFEDEDED else 0xFF2A2A2A), RoundedCornerShape(16.dp))
                    .clickable { choose() }
            ) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(info.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(info.tagline, color = Color(0xFF9A9A9A), fontSize = 10.sp, maxLines = 1)
                        }
                        Switch(checked = on, onCheckedChange = {
                            on = it
                            setProviderEnabled(prefs, info.id, it)
                        })
                    }
                    Row {
                        TextButton(onClick = { choose() }) {
                            Text(if (selected) "مختارة للشات ✔" else "استخدام في الشات", fontSize = 11.sp)
                        }
                        TextButton(onClick = { info.webviewUrl?.let(onOpen) }) { Text("فتح مستقل ↗", fontSize = 11.sp) }
                        TextButton(onClick = { onCheck(info.id) }) { Text("فحص", fontSize = 11.sp) }
                        if (info.id.startsWith(UserWebSites.PREFIX)) {
                            TextButton(onClick = {
                                UserWebSites.remove(prefs, info.id)
                                refresh++
                            }) { Text("حذف", fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }
}
