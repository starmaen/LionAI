package com.lion.ai.ui
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.data.SecurePrefs
import com.lion.ai.data.UserWebSites
import com.lion.ai.providers.LlmClient
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.ProviderInfo
import com.lion.ai.providers.ProviderProbe
import com.lion.ai.providers.ProviderHealth
import com.lion.ai.agent.AutoProviderPool
import com.lion.ai.providers.UserPlatforms
import com.lion.ai.providers.providerInfo
import com.lion.ai.web.supportsAppChat

/** أقسام القائمة: لون واحد هادئ لكل تصنيف بدل لون عشوائي لكل منصة. */
private enum class PickerSection(val icon: String, val title: String, val color: Color) {
    LION("🦁", "Lion Chat", Color(0xFFEDEDED)),
    API("🔑", "مزودات API", Color(0xFFEDEDED)),
    WEB("🌐", "دردشات الويب", Color(0xFFEDEDED)),
    MEDIA("🎨", "الوسائط", Color(0xFFEDEDED))
}

private fun sectionOf(info: ProviderInfo): PickerSection = when (info.group) {
    ProviderGroup.LION -> PickerSection.LION
    ProviderGroup.WEB -> PickerSection.WEB
    ProviderGroup.MEDIA -> PickerSection.MEDIA
    ProviderGroup.API -> PickerSection.API
}

@Composable
private fun PickerSectionHeader(section: PickerSection, count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("${section.icon} ${section.title}", color = section.color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        Text("$count", color = Color(0xFF7A7A7A), fontSize = 11.sp)
        Spacer(Modifier.width(10.dp))
        Spacer(Modifier.weight(1f).height(1.dp).background(section.color.copy(alpha = 0.25f)))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerSheet(
    sheetState: SheetState,
    autoRoute: Boolean,
    selectedProvider: String,
    enabled: (String) -> Boolean,
    modelFor: (ProviderInfo) -> String,
    modelsFor: (ProviderInfo) -> List<String>,
    onDismiss: () -> Unit,
    onChooseAuto: () -> Unit,
    onChooseProvider: (ProviderInfo) -> Unit,
    onChooseModel: (ProviderInfo, String) -> Unit,
    onOpenPage: (ProviderInfo) -> Unit = {},
    onOpenSettings: () -> Unit,
    canProbe: (ProviderInfo) -> Boolean = { it.group == ProviderGroup.API || it.group == ProviderGroup.WEB }
) {
    val context = LocalContext.current
    val prefs = remember { SecurePrefs.get(context) }
    val muted = Color(0xFFAAAAAA)
    var refresh by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var pool by remember { mutableStateOf(AutoProviderPool.selected(prefs)) }
    val results = remember { mutableStateMapOf<String, ProviderProbe.Result>() }
    val checking = remember { mutableStateMapOf<String, Boolean>() }
    val scope = rememberCoroutineScope()
    val providers = remember(refresh) {
        PROVIDERS.filter { it.supportsAppChat }
            .sortedBy { sectionOf(it).ordinal }
    }
    val existingIds = remember(providers) { providers.filter(AutoProviderPool::eligible).map { it.id }.toSet() }
    val eligibleIds = remember(providers) { providers.filter { AutoProviderPool.eligible(it) && enabled(it.id) }.map { it.id }.toSet() }
    LaunchedEffect(existingIds) {
        // Removed providers cannot be unchecked in the UI; drop only those obsolete IDs.
        val remaining = pool.intersect(existingIds)
        if (remaining != pool && AutoProviderPool.save(prefs, remaining)) pool = remaining
    }
    val visiblePool = pool.intersect(eligibleIds)
    val validCount = visiblePool.size in AutoProviderPool.MIN..AutoProviderPool.MAX

    // Load prior results on IO; opening the sheet never starts dozens of paid network requests.
    LaunchedEffect(providers) {
        val cached = withContext(Dispatchers.IO) {
            providers.mapNotNull { info -> ProviderProbe.cached(prefs, info.id)?.let { info.id to it } }
        }
        cached.forEach { (id, result) -> if (checking[id] != true && results[id] == null) results[id] = result }
    }

    fun toggle(id: String, checked: Boolean) {
        val next = if (checked) pool + id else pool - id
        if (AutoProviderPool.save(prefs, next)) pool = next
    }

    fun probe(info: ProviderInfo) {
        if (checking[info.id] == true) return
        checking[info.id] = true
        scope.launch {
            try {
                ProviderProbe.checkAll(prefs, listOf(info),
                    onStart = { checking[it] = true },
                    onResult = { id, result -> results[id] = result; checking.remove(id) })
            } finally {
                checking.remove(info.id)
            }
        }
    }

    if (showAdd) {
        AddPlatformDialog(prefs = prefs, onDismiss = { showAdd = false }, onAdded = { refresh++ })
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = Color(0xFF1A1A1A)) {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 680.dp)) {
            item(key = "header") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("اختيار المزود والموديل", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("اضغط المزود لعرض موديلاته. زر فحص يرسل طلباً قصيراً وقد يستهلك من الحصة؛ النتيجة آخر فحص وليست ضماناً دائماً.",
                        color = muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = validCount, onClick = onChooseAuto)) {
                        RadioButton(selected = autoRoute, onClick = null,
                            enabled = validCount, colors = RadioButtonDefaults.colors(selectedColor = Color.White))
                        Column(Modifier.weight(1f)) {
                            Text("الوضع التلقائي · ${visiblePool.size}/10", color = Color.White, fontWeight = FontWeight.Bold)
                            Text(if (validCount) "يستخدم المحددين فقط. اضغط لتفعيل التلقائي."
                                else "ضع علامة على 5 إلى 10 مزودين؛ الاختيار لا يعني الجاهزية (مفتاح أو جلسة ويب مفعّلة ومتحقق منها).",
                                color = if (validCount) muted else Color(0xFFFFC66D), fontSize = 11.sp)
                        }
                    }
                }
            }
            var last: PickerSection? = null
            providers.forEach { info ->
                val section = sectionOf(info)
                if (section != last) {
                    last = section
                    item(key = "section_${section.name}") {
                        PickerSectionHeader(section, providers.count { sectionOf(it) == section })
                    }
                }
                item(key = "provider_${info.id}") {
                    val result = results[info.id]
                    val status = when {
                        !enabled(info.id) -> "معطّل في الإعدادات"
                        checking[info.id] == true -> "جارٍ الفحص…"
                        result == null -> "لم يُفحص"
                        else -> {
                            val state = when (result.state) {
                                ProviderProbe.State.OK -> "نجح آخر فحص"
                                ProviderProbe.State.LIMITED -> "حصة محدودة"
                                ProviderProbe.State.FAIL -> "فشل آخر فحص"
                            }
                            state + " · " + ProviderHealth.ageLabel(result.atMs) +
                                (if (result.model.isNotBlank()) " · " + result.model else "") +
                                (if (!ProviderProbe.isFresh(result)) " · قديم" else "") +
                                (if (result.note.isNotBlank()) " · " + result.note.take(100) else "")
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(12.dp)).background(Color(0xFF242424))) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            if (AutoProviderPool.eligible(info)) {
                                Checkbox(checked = info.id in pool,
                                    onCheckedChange = { toggle(info.id, it) },
                                    enabled = info.id in pool || (enabled(info.id) && pool.size < AutoProviderPool.MAX))
                            } else Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f).clickable {
                                expanded = if (expanded == info.id) null else info.id
                            }.padding(vertical = 10.dp, horizontal = 4.dp)) {
                                Text(info.shortName + if (!autoRoute && selectedProvider == info.id) " ✓" else "",
                                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(status, color = when (result?.state) {
                                    ProviderProbe.State.OK -> Color(0xFF8ED6A4)
                                    ProviderProbe.State.FAIL -> Color(0xFFFF9C9C)
                                    ProviderProbe.State.LIMITED -> Color(0xFFFFC66D)
                                    null -> muted
                                }, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (checking[info.id] == true) {
                                CircularProgressIndicator(modifier = Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                            } else if (canProbe(info) && enabled(info.id)) {
                                TextButton(onClick = { probe(info) }) { Text("فحص", fontSize = 12.sp) }
                            } else {
                                Text("غير مدعوم", color = muted, fontSize = 10.sp)
                            }
                            Text(if (expanded == info.id) "▴" else "▾", color = Color.White,
                                modifier = Modifier.clickable { expanded = if (expanded == info.id) null else info.id }
                                    .padding(horizontal = 12.dp, vertical = 14.dp))
                        }
                    }
                }
                if (expanded == info.id) {
                    val models = modelsFor(info)
                    val configured = modelFor(info)
                    val options = if (models.isEmpty()) listOf(configured.ifBlank { info.shortName })
                        else (listOf(configured) + models).distinct().filter { it.isNotBlank() }
                    items(options, key = { "model_${info.id}_$it" }) { model ->
                        Row(Modifier.fillMaxWidth().clickable {
                            if (models.isEmpty()) onChooseProvider(info) else onChooseModel(info, model)
                        }.padding(start = 32.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = !autoRoute && selectedProvider == info.id && model == configured,
                                onClick = { if (models.isEmpty()) onChooseProvider(info) else onChooseModel(info, model) })
                            Text(model, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (info.webviewUrl != null) {
                        item(key = "open_page_${info.id}") {
                            Row(Modifier.fillMaxWidth().clickable { onOpenPage(info) }
                                .padding(start = 32.dp, end = 12.dp, top = 2.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("فتح الصفحة مستقلة ↗", color = Color(0xFF8AB4F8), fontSize = 12.sp)
                            }
                        }
                    }
                    if (info.id.startsWith(UserPlatforms.PREFIX)) {
                        item(key = "delete_${info.id}") {
                            if (deleteId == info.id) {
                                Row {
                                    TextButton(onClick = {
                                        UserPlatforms.remove(prefs, info.id)
                                        runCatching { LlmClient.reloadOverrides(prefs) }
                                        pool = pool - info.id
                                        AutoProviderPool.save(prefs, pool)
                                        expanded = null
                                        deleteId = null
                                        refresh++
                                    }) { Text("تأكيد حذف المنصة") }
                                    TextButton(onClick = { deleteId = null }) { Text("إلغاء") }
                                }
                            } else TextButton(onClick = { deleteId = info.id }) { Text("حذف هذه المنصة") }
                        }
                    }
                }
            }
            item(key = "footer") {
                Button(onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))) {
                    Text("إضافة منصة أو مزود", color = Color(0xFF0D0D0D))
                }
                HorizontalDivider(color = Color(0xFF2A2A2A))
                TextButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Text("الإعدادات والمفاتيح وحدود الاستخدام")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebPickerSheet(
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit
) {
val sheetContext = LocalContext.current
val sheetPrefs = remember { SecurePrefs.get(sheetContext) }
var showAdd by remember { mutableStateOf(false) }
var webRefresh by remember { mutableIntStateOf(0) }
// القائمة تُقرأ من PROVIDERS: ما يُضاف بالرابط هنا يظهر فيها وفي الإعدادات والجسر بلا أي خطوة ثانية.
val webSites = remember(webRefresh) { PROVIDERS.filter { it.group == ProviderGroup.WEB } }
ModalBottomSheet(
onDismissRequest = onDismiss,
sheetState = sheetState,
containerColor = Color(0xFF1A1A1A)
        ) {
Column(
    modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(bottom = 12.dp)
) {
    if (showAdd) {
        AddWebSiteDialog(prefs = sheetPrefs, onDismiss = { showAdd = false }, onAdded = { webRefresh++ })
    }
    Text(
        "دردشات الويب المجانية (بدون مفتاح)",
        color = Color(0xFFEDEDED),
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
    webSites.forEach { info ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onDismiss(); info.webviewUrl?.let(onOpen) }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(if (info.id.startsWith(UserWebSites.PREFIX)) "➕" else "🌐", fontSize = 18.sp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(info.label, color = Color.White, fontSize = 14.sp)
                Text(info.tagline, color = Color(0xFF9A9A9A), fontSize = 11.sp, maxLines = 1)
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "صفحة أخرى؟ ألصق رابطها فتُضاف مزود ويب كاملاً ويُقرن زر إرسالها وحقل كتابتها بما في الصفحة.",
            color = Color(0xFF9A9A9A), fontSize = 11.sp, modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { showAdd = true }) { Text("إضافة صفحة", color = Color(0xFFEDEDED), fontSize = 12.sp) }
    }
}
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaPickerSheet(
    sheetState: SheetState,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
    onPlayUrl: (String) -> Unit = {},
    onOpenLibrary: () -> Unit = {}
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<com.lion.ai.media.MediaLibrary.Entry>>(emptyList()) }

    // أحدث ما في المكتبة يُعرض هنا مباشرة: التشغيل بضغطة واحدة.
    LaunchedEffect(Unit) {
        entries = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.lion.ai.media.MediaStore.syncFromDisk(context)
        }
    }
    val hits = remember(entries, query) {
        com.lion.ai.media.MediaLibrary.smartSearch(entries, query).take(12)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF1A1A1A)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp)
        ) {
            Text(
                "🎬 شاشة الوسائط",
                color = Color(0xFFEDEDED),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
            Text(
                "شغّل أغنية أو فيلماً أو مقطعاً في مشغّل كامل (تكبير/ملء شاشة/تنزيل)، واستعرض ما حفظته.",
                color = Color(0xFF9A9A9A), fontSize = 10.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.material3.OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = {
                        Text("اسم أغنية/فيلم أو رابط يوتيوب…", color = Color(0xFF7A7A7A), fontSize = 11.sp)
                    },
                    modifier = Modifier.weight(1f).height(52.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color(0xFFEDEDED), fontSize = 11.sp)
                )
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = {
                        val text = query.trim()
                        if (text.isEmpty()) return@Button
                        onDismiss()
                        onPlayUrl(
                            if (com.lion.ai.media.MediaLinks.classify(text) != null) text
                            else com.lion.ai.media.MediaLinks.youTubeSearchUrl(text)
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED)),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("تشغيل", color = Color(0xFF0D0D0D), fontSize = 11.sp) }
            }

            Text(
                "مكتبتك (${entries.size})",
                color = Color(0xFFEDEDED), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)
            )
            if (entries.isEmpty()) {
                Text(
                    "لا وسائط محفوظة بعد — نزّل أو ولّد أو حوّل شيئاً فسيظهر هنا تلقائياً.",
                    color = Color(0xFF9A9A9A), fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)
                )
            } else {
                hits.forEach { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onDismiss(); onPlayUrl(entry.path) }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(entry.kindOf.icon, fontSize = 15.sp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.name, color = Color.White, fontSize = 12.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${entry.source.icon} ${entry.source.label} · " +
                                    com.lion.ai.media.MediaLibrary.humanSize(entry.bytes) +
                                    if (entry.details.isNotBlank()) " · ${entry.details}" else "",
                                color = Color(0xFF9A9A9A), fontSize = 9.sp, maxLines = 1
                            )
                        }
                        Text("▶", color = Color(0xFFEDEDED), fontSize = 13.sp)
                    }
                    HorizontalDivider(color = Color(0xFF262626))
                }
            }
            if (entries.isNotEmpty()) {
                TextButton(
                    onClick = { onDismiss(); onOpenLibrary() },
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) { Text("فتح المكتبة كاملة", color = Color(0xFFEDEDED), fontSize = 11.sp) }
            }

            Text(
                "استوديو الوسائط المجاني (بدون مفتاح)",
                color = Color(0xFFEDEDED), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            listOf(
                "توليد وتعديل الصور" to "image",
                "فيديو وأنيميشن" to "video",
                "صوت وموسيقى" to "audio"
            ).forEach { (sectionTitle, category) ->
                val items = PROVIDERS.filter { it.category == category }
                if (items.isNotEmpty()) {
                    Text(
                        sectionTitle, color = Color(0xFF9A9A9A), fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)
                    )
                    items.forEach { info ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onDismiss(); info.webviewUrl?.let(onOpen) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("▫️", fontSize = 14.sp)
                            Spacer(Modifier.width(9.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(info.label, color = Color.White, fontSize = 12.sp)
                                Text(info.tagline, color = Color(0xFF9A9A9A), fontSize = 9.sp, maxLines = 1)
                            }
                        }
                    }
                    HorizontalDivider(color = Color(0xFF2A2A2A))
                }
            }
        }
    }
}
