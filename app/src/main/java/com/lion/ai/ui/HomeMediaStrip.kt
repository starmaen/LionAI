package com.lion.ai.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaLinks
import com.lion.ai.media.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * شريط الوسائط على الشاشة الرئيسية (فوق قائمة الرسائل مباشرة).
 *
 * لماذا: أفلام/فيديو المكتبة ومصادر البث المباشر كانت موجودة في التطبيق لكنها مدفونة في ورقة
 * «مكتبة الوسائط» ولم تظهر على الشاشة الرئيسية إطلاقاً (طلب المستخدم: «ربط عرض الأفلام والبث
 * المباشر للميديا على الشاشة الرئيسية إن لم تكن متوفرة»). هذا الشريط يجعلها ظاهرة دائماً:
 *
 *  - صف «أفلام وفيديو»: أحدث عناصر المكتبة من نوع فيديو (شريحة لكل عنصر).
 *  - صف «بث مباشر»: العناصر التي تبدو مصدر بث (HLS .m3u8 / DASH .mpd / رابط لايف يوتيوب).
 *  - الضغط على شريحة يشغّل الوسيط في شاشة المشغّل الموحّدة — لا تشغيل داخل الشريط إطلاقاً
 *    (توفير بيانات وحرارة، والتحكم الكامل يبقى في مكان واحد).
 *  - لا عناصر؟ سطر واحد قصير يوجّه للمكتبة أو للصق رابط، بدل أن يختفي كل شيء بصمت.
 */
@Composable
internal fun HomeMediaStrip(
    onPlay: (String, String) -> Unit,
    onOpenLibrary: () -> Unit
) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<MediaLibrary.Entry>>(emptyList()) }
    LaunchedEffect(Unit) {
        entries = withContext(Dispatchers.IO) { MediaStore.syncFromDisk(context) }
    }
    val videos = entries.filter { it.kindOf == MediaLibrary.Kind.VIDEO }
    val live = entries.filter { isLiveEntry(it) }

    if (videos.isEmpty() && live.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF141414),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            ) {
                Text(
                    "🎬 لا أفلام أو بث مباشر بعد — الصق رابط فيديو/بث في الدردشة أو افتح المكتبة.",
                    color = Color(0xFF9A9A9A),
                    fontSize = 10.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenLibrary) {
                    Text("مكتبة الوسائط", color = Color(0xFFEDEDED), fontSize = 10.sp)
                }
            }
        }
        return
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF141414),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            ) {
                Text(
                    "🎬 الأفلام والفيديو (${videos.size})",
                    color = Color(0xFFEDEDED),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenLibrary) {
                    Text("المكتبة", color = Color(0xFF9A9A9A), fontSize = 10.sp)
                }
            }
            MediaChipRow(items = videos, icon = "🎞️", onPlay = onPlay)

            if (live.isNotEmpty()) {
                Text(
                    "🔴 البث المباشر (${live.size})",
                    color = Color(0xFFEDEDED),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
                MediaChipRow(items = live, icon = "🔴", onPlay = onPlay)
            }
        }
    }
}

/** صف شرائح أفقية قابل للتمرير: شريحة واحدة لكل وسيط، بالاسم أو الملاحظة المحفوظة. */
@Composable
private fun MediaChipRow(
    items: List<MediaLibrary.Entry>,
    icon: String,
    onPlay: (String, String) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(horizontal = 8.dp)
    ) {
        items(items) { entry -> MediaChip(entry, icon, onPlay) }
    }
}

@Composable
private fun MediaChip(
    entry: MediaLibrary.Entry,
    icon: String,
    onPlay: (String, String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF1F1F1F),
        modifier = Modifier.clickable { onPlay(entry.path, entry.note.ifBlank { entry.name }) }
    ) {
        Text(
            "$icon ${entry.note.ifBlank { entry.name }}",
            color = Color(0xFFEDEDED),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

/**
 * هل هذا العنصر مصدر بث مباشر؟ (HLS/DASH، أو مسار /live/، أو رابط لايف يوتيوب).
 * الحكم من الرابط النصي فقط — بلا شبكة ولا IO، فيصلح للتجميع الفوري.
 */
private fun isLiveEntry(entry: MediaLibrary.Entry): Boolean {
    val raw = (entry.originUrl.ifBlank { entry.path }).lowercase()
    if (raw.contains(".m3u8") || raw.contains(".mpd") || raw.contains("/live/")) return true
    return runCatching { MediaLinks.classify(raw)?.kind }.getOrNull() == MediaLinks.Kind.YOUTUBE_LIVE
}
