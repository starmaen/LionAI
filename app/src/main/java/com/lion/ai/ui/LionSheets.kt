package com.lion.ai.ui
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.CircularProgressIndicator
import kotlinx.coroutines.launch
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
import com.lion.ai.providers.UserPlatforms
import com.lion.ai.providers.providerInfo
import com.lion.ai.web.supportsAppChat

/** المنصة = العائلة: كل مزودي OpenCode منصة واحدة، وغيرها منصة لكل مزود. تظهر المنصات الجديدة تلقائياً. */
private fun platformKey(info: ProviderInfo): String =
    if (info.id.startsWith("opencode")) "opencode" else info.id

private fun platformName(key: String, members: List<ProviderInfo>): String =
    if (key == "opencode") "OpenCode" else members.first().label

/** أقسام القائمة: لون واحد هادئ لكل تصنيف بدل لون عشوائي لكل منصة. */
private enum class PickerSection(val icon: String, val title: String, val color: Color) {
    LION("🦁", "Lion Chat", Color(0xFFEDEDED)),
    API("🔑", "مزودات API", Color(0xFFEDEDED)),
    WEB("🌐", "دردشات الويب", Color(0xFFEDEDED)),
    MEDIA("🎨", "الوسائط", Color(0xFFEDEDED))
}

private fun sectionOf(members: List<ProviderInfo>): PickerSection = when (members.first().group) {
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
    onOpenSettings: () -> Unit,
    canProbe: (ProviderInfo) -> Boolean = { it.webviewUrl == null && it.group != ProviderGroup.LION }
) {
    val gold = Color(0xFFEDEDED)
    val muted = Color(0xFF9A9A9A)
    val sheetContext = LocalContext.current
    val sheetPrefs = remember { SecurePrefs.get(sheetContext) }
    var refresh by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    // قراءة مقصودة لحالة refresh: تجبر Compose على إعادة بناء القائمة بعد إضافة/حذف منصة
    @Suppress("UnusedPrivateProperty")
    val refreshTick = refresh
    val families = PROVIDERS
        .filter { it.supportsAppChat && enabled(it.id) }
        .groupBy { platformKey(it) }
    val initial: Set<String> =
        if (autoRoute) emptySet() else setOf(platformKey(providerInfo(selectedProvider)))
    var expanded by remember { mutableStateOf(initial) }

    // حالة الفحص: النتيجة المحفوظة تظهر فوراً، ثم يحدّثها الفحص التلقائي أو زر التحديث.
    val results = remember { mutableStateMapOf<String, ProviderProbe.Result>() }
    val checking = remember { mutableStateMapOf<String, Boolean>() }
    val probeScope = rememberCoroutineScope()
    val probeList = families.values.flatten().filter(canProbe)
    fun runProbe(force: Boolean) {
        val todo = probeList.filter { info ->
            checking[info.id] != true &&
                (force || !ProviderProbe.isFresh(results[info.id]))
        }
        if (todo.isEmpty()) return
        probeScope.launch {
            ProviderProbe.checkAll(
                sheetPrefs, todo,
                onStart = { checking[it] = true },
                onResult = { id, r -> results[id] = r; checking.remove(id) }
            )
        }
    }
    LaunchedEffect(Unit) {
        probeList.forEach { info -> ProviderProbe.cached(sheetPrefs, info.id)?.let { results[info.id] = it } }
        runProbe(force = false)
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
                .padding(bottom = 12.dp)
        ) {
            if (showAdd) {
                AddPlatformDialog(prefs = sheetPrefs, onDismiss = { showAdd = false }, onAdded = { refresh++ })
            }
            Text(
                "اختر المنصة والموديل",
                color = gold,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            Text(
                "اضغط اسم المنصة لعرض موديلاتها، ثم اختر الموديل مباشرة. اليدوي لا يبدّل مزودك إلا إذا فعّلت المساعدة من الإعدادات.",
                color = muted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
            val busy = checking.isNotEmpty()
            val okCount = probeList.count { results[it.id]?.state == ProviderProbe.State.OK }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (busy) "جارٍ الفحص… (${checking.size} متبقٍ)"
                    else "✔ $okCount يعمل من ${probeList.size} مزود",
                    color = muted,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { runProbe(force = true) }, enabled = !busy) {
                    Text("تحديث وفحص", color = gold, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (autoRoute) Color(0xFF1A1A1A) else Color(0xFF222222))
                    .clickable { onChooseAuto() }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = autoRoute,
                    onClick = onChooseAuto,
                    colors = RadioButtonDefaults.colors(selectedColor = gold)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("تلقائي (العقل المركزي)", color = gold, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "يختار الأنسب لكل سؤال ويجرّب بديلاً إذا فشل، والحوار يبقى واحداً",
                        color = muted,
                        fontSize = 11.sp
                    )
                }
            }
            val ordered = families.entries.sortedBy { sectionOf(it.value).ordinal }
            var lastSection: PickerSection? = null
            ordered.forEach { (key, members) ->
                val section = sectionOf(members)
                if (section != lastSection) {
                    lastSection = section
                    PickerSectionHeader(section, ordered.count { sectionOf(it.value) == section })
                }
                val color = section.color
                val open = key in expanded
                val selectedHere = !autoRoute && members.any { it.id == selectedProvider }
                val rowsCount = members.sumOf { info ->
                    val models = modelsFor(info)
                    if (models.isEmpty()) 1 else (listOf(modelFor(info)) + models).distinct().size
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF202020))
                        .animateContentSize()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expanded = if (open) expanded - key else expanded + key }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Spacer(
                            Modifier
                                .width(4.dp)
                                .height(22.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(color)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                platformName(key, members),
                                color = Color(0xFFEDEDED),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (selectedHere) "✓ مختارة · $rowsCount موديل" else "$rowsCount موديل",
                                color = if (selectedHere) color else muted,
                                fontSize = 11.sp
                            )
                            val probed = members.filter(canProbe)
                            val bad = probed.firstOrNull { results[it.id]?.state != ProviderProbe.State.OK && results[it.id] != null }
                            val anyOk = probed.any { results[it.id]?.state == ProviderProbe.State.OK }
                            if (!anyOk && bad != null && probed.none { checking[it.id] == true }) {
                                Text(
                                    results[bad.id]?.note.orEmpty().ifBlank { "فشل الفحص" }.take(70),
                                    color = if (results[bad.id]?.state == ProviderProbe.State.LIMITED)
                                        Color(0xFFEDEDED) else Color(0xFFEDEDED),
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        ProbeBadge(
                            probed = members.filter(canProbe),
                            results = results,
                            checking = checking
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (open) "▴" else "▾", color = color, fontSize = 16.sp)
                    }
                    if (open) {
                        members.forEach { info ->
                            val configured = modelFor(info)
                            val models = modelsFor(info)
                            val options = if (models.isEmpty()) {
                                listOf(configured)
                            } else {
                                (listOf(configured) + models).distinct().filter { it.isNotBlank() }
                            }
                            if (members.size > 1) {
                                Text(
                                    info.shortName,
                                    color = color.copy(alpha = 0.7f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 36.dp, end = 14.dp, top = 6.dp)
                                )
                            }
                            options.forEach { model ->
                                val picked = !autoRoute && selectedProvider == info.id && model == configured
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (models.isEmpty()) onChooseProvider(info) else onChooseModel(info, model)
                                        }
                                        .padding(start = 26.dp, end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = picked,
                                        onClick = {
                                            if (models.isEmpty()) onChooseProvider(info) else onChooseModel(info, model)
                                        },
                                        colors = RadioButtonDefaults.colors(selectedColor = color)
                                    )
                                    Text(
                                        model,
                                        color = if (picked) Color.White else Color(0xFFD0D0D0),
                                        fontSize = 13.sp,
                                        fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        if (key.startsWith(UserPlatforms.PREFIX)) {
                            if (deleteId == key) {
                                Row {
                                    TextButton(onClick = {
                                        UserPlatforms.remove(sheetPrefs, key)
                                        runCatching { LlmClient.reloadOverrides(sheetPrefs) }
                                        deleteId = null
                                        refresh++
                                    }) { Text("تأكيد حذف المنصة", color = Color(0xFFEDEDED), fontSize = 12.sp) }
                                    TextButton(onClick = { deleteId = null }) { Text("إلغاء", color = muted, fontSize = 12.sp) }
                                }
                            } else {
                                TextButton(onClick = { deleteId = key }) { Text("حذف هذه المنصة", color = Color(0xFFEDEDED), fontSize = 12.sp) }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            Button(
                onClick = { showAdd = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
            ) { Text("إضافة منصة أو مزود", color = Color(0xFF0D0D0D)) }
            HorizontalDivider(color = Color(0xFF2A2A2A), modifier = Modifier.padding(top = 8.dp))
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    "الإعدادات والمفاتيح وحدود الاستخدام",
                    color = gold,
                    fontSize = 13.sp
                )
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
        com.lion.ai.media.MediaLibrary.search(entries, query).take(12)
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


/** ✔ أخضر = ردّ فعلي ناجح، ✖ أحمر = فشل، ⏳ كهرماني = حد طلبات مؤقت، دائرة = قيد الفحص. */
@Composable
private fun ProbeBadge(
    probed: List<ProviderInfo>,
    results: Map<String, ProviderProbe.Result>,
    checking: Map<String, Boolean>
) {
    if (probed.isEmpty()) return
    val states = probed.mapNotNull { results[it.id]?.state }
    val isChecking = probed.any { checking[it.id] == true }
    when {
        isChecking -> CircularProgressIndicator(
            modifier = Modifier.width(18.dp).height(18.dp),
            strokeWidth = 2.dp,
            color = Color(0xFF9A9A9A)
        )
        ProviderProbe.State.OK in states -> Text("✔", color = Color(0xFFEDEDED), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        ProviderProbe.State.LIMITED in states -> Text("⏳", color = Color(0xFFEDEDED), fontSize = 18.sp)
        ProviderProbe.State.FAIL in states -> Text("✖", color = Color(0xFFD0D0D0), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        else -> Unit
    }
}
