package com.lion.ai.ui

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.providerEnabled
import com.lion.ai.providers.providerInfo
import com.lion.ai.web.MediaPages

private val KINDS = listOf("image" to "صور", "video" to "فيديو", "audio" to "صوت")

private fun kindLabel(category: String): String = when (category) {
    "video" -> "فيديو"
    "audio" -> "صوت"
    "image" -> "صور"
    else -> category
}

/**
 * اختيار مزود وضع الميديا: صفحة وسائط واحدة تصبح هي المزود، أو «بدون صفحات الوسائط»
 * فتبقى الميديا على مزوداتك العادية مع يوتيوب والأدوات. الاختيار هنا خاص بوضع الميديا
 * ولا يغيّر مزود الدردشة العام.
 */
@Composable
internal fun MediaProviderPicker(prefs: SharedPreferences) {
    var active by remember { mutableStateOf(MediaPages.activeId(prefs)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            active = MediaPages.activeId(prefs)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val pages = PROVIDERS.filter { MediaPages.isPage(it) && providerEnabled(prefs, it.id) }

    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Text("مزود الوسائط", color = Color(0xFFEDEDED), fontSize = 13.sp, modifier = Modifier.padding(bottom = 2.dp))
        Text(
            "اختر صفحة وسائط تكون مزود وضع «الميديا». إن لم تختر شيئاً تبقى الميديا على مزوداتك العادية مع يوتيوب والأدوات والخدمات. الاختيار هنا لا يغيّر مزود الدردشة العام.",
            color = Color(0xFF9A9A9A), fontSize = 11.sp
        )
        Spacer(Modifier.padding(top = 4.dp))
        Row(
            Modifier.fillMaxWidth().clickable { MediaPages.setActive(prefs, null) }.padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = active.isBlank(), onClick = { MediaPages.setActive(prefs, null) })
            Column(Modifier.weight(1f)) {
                Text("بدون صفحات الوسائط", color = Color.White, fontSize = 13.sp)
                Text("يوتيوب والأدوات والخدمات تبقى كما هي", color = Color(0xFF9A9A9A), fontSize = 11.sp)
            }
        }
        pages.forEach { info ->
            val id = info.id
            val verified = prefs.getBoolean("web_session_verified_$id", false)
            Row(
                Modifier.fillMaxWidth().clickable { MediaPages.setActive(prefs, id) }.padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = active == id, onClick = { MediaPages.setActive(prefs, id) })
                Column(Modifier.weight(1f)) {
                    Text(info.label, color = Color.White, fontSize = 13.sp)
                    Text(
                        kindLabel(info.category) + " · " + (if (verified) "متصل" else "غير مفحوص — افحصه من بطاقة Lion Chat"),
                        color = if (verified) Color(0xFF3FB950) else Color(0xFF9A9A9A), fontSize = 11.sp
                    )
                }
            }
        }
        if (pages.isEmpty()) {
            Text("لا توجد صفحات وسائط مفعّلة؛ فعّل واحدة أو أضف صفحة أدناه.", color = Color(0xFF9A9A9A), fontSize = 11.sp)
        }
        Text(
            if (active.isBlank()) "مزود الميديا الآن: بلا صفحات الوسائط (يوتيوب والأدوات والخدمات)"
            else "مزود الميديا الآن: ${providerInfo(active).shortName}",
            color = if (active.isBlank()) Color(0xFF9A9A9A) else Color(0xFF3FB950), fontSize = 11.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/** إضافة صفحة وسائط جديدة بالرابط. بقية الخيارات (اختيار كمزود للميديا، فحص، جلسة، محددات، مهلة) في بطاقة Lion Chat نفسها. */
@Composable
internal fun MediaPagesSection(prefs: SharedPreferences) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("image") }
    var message by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth()) {
        MediaProviderPicker(prefs)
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
                        "✅ أُضيفت «${it.label}» — تظهر الآن في بطاقة Lion Chat أعلاه."
                    },
                    { "❌ ${it.message}" }
                )
            }) { Text("➕ إضافة", fontSize = 11.sp) }
        }
        if (message.isNotBlank()) Text(message, color = Color(0xFFD8D8D8), fontSize = 11.sp)
    }
}
