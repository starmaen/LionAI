package com.lion.ai.ui
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.ensureActive
import com.lion.ai.ArenaActivity
import com.lion.ai.agent.ToolSelfTest
import com.lion.ai.data.UserWebSites
import com.lion.ai.data.editPage
import com.lion.ai.providers.LlmClient
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.ProviderInfo
import com.lion.ai.providers.providerInfo
import com.lion.ai.web.MediaPages
import com.lion.ai.web.WebChatRuntime
import com.lion.ai.web.WebSessionTransport
import com.lion.ai.web.WebSiteAdapters
import com.lion.ai.web.WebToolBridge

private val PANEL = Color(0xFF111111)
private val ITEM = Color(0xFF181818)
private val BORDER = Color(0xFF2A2A2A)
private val MUTED = Color(0xFF9A9A9A)
private val OK = Color(0xFF3FB950)
private val BAD = Color(0xFFF85149)
private val WARN = Color(0xFFD29922)
private val IDLE = Color(0xFF6E7681)

private data class PAction(val label: String, val enabled: Boolean = true, val danger: Boolean = false, val onClick: () -> Unit)

/** شبكة أزرار من عمودين: لا نص عمودي ولا تزاحم، وكل زر يملك عرضاً متساوياً. */
@Composable
private fun ActionGroup(title: String, actions: List<PAction>) {
    Text(title, color = MUTED, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    actions.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { a ->
                OutlinedButton(
                    onClick = a.onClick,
                    enabled = a.enabled,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, if (a.danger) BAD.copy(alpha = 0.6f) else BORDER),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = if (a.danger) BAD else Color.White)
                ) { Text(a.label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** بطاقة مزود: الاسم فقط ظاهر، والإجراءات كلها داخل قائمة منسدلة لا تظهر إلا بالضغط على الاسم. */
@Composable
private fun ProviderCard(
    name: String,
    summary: String,
    dot: Color,
    selected: Boolean,
    expanded: Boolean,
    switchOn: Boolean,
    switchEnabled: Boolean,
    onToggle: () -> Unit,
    onSwitch: (Boolean) -> Unit,
    selectedText: String = "للشات",
    body: @Composable ColumnScope.() -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
            .background(ITEM).border(1.dp, if (expanded) Color(0xFF3A3A3A) else BORDER, RoundedCornerShape(14.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(summary, color = MUTED, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (selected) {
                Text(
                    selectedText, color = Color.Black, fontSize = 10.sp,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFEDEDED)).padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            Switch(switchOn, onSwitch, enabled = switchEnabled)
            Spacer(Modifier.width(6.dp))
            Text(if (expanded) "▴" else "▾", color = MUTED, fontSize = 16.sp)
        }
        if (expanded) {
            HorizontalDivider(color = BORDER)
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), content = body)
        }
    }
}

@Composable
fun LionChatSettingsCard(
    prefs: SharedPreferences,
    onActivate: (String) -> Unit = {},
    filter: (ProviderInfo) -> Boolean = { it.group == ProviderGroup.WEB },
    title: String = "Lion Chat",
    initiallyExpanded: Boolean = false,
    mediaMode: Boolean = false,
    onOpenSession: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var openId by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val results = remember { mutableStateMapOf<String, String>() }
    var testingId by remember { mutableStateOf<String?>(null) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    val busy = testingId != null
    var consent by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var configure by remember { mutableStateOf<String?>(null) }
    var timeoutEditor by remember { mutableStateOf<String?>(null) }
    var editTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var pendingLink by remember { mutableStateOf<String?>(null) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener); testJob?.cancel() }
    }
    val rev = revision
    val enabled = remember(rev) { prefs.getBoolean(WebChatRuntime.ENABLED, false) }
    val userIds = remember(rev) { runCatching { UserWebSites.list(prefs).map { it.id }.toSet() }.getOrDefault(emptySet()) }
    val all = PROVIDERS.filter { (it.group == ProviderGroup.WEB || MediaPages.isPage(it)) && filter(it) }
    val hidden = all.filter { prefs.getBoolean("web_card_hidden_${it.id}", false) }
    val providers = all.filterNot { prefs.getBoolean("web_card_hidden_${it.id}", false) }
    val selectedId = if (mediaMode) MediaPages.activeId(prefs) else (prefs.getString("provider", "gemini") ?: "gemini")

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun copy(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        toast("تم النسخ")
    }
    fun activate(id: String) {
        if (mediaMode) {
            // صفحة الوسائط تصبح مزود وضع الميديا فقط؛ مزود الدردشة العام لا يتغير.
            MediaPages.setActive(prefs, id)
        } else {
            prefs.edit().putString("provider", id).putBoolean("auto_route", false)
                .putBoolean(WebChatRuntime.ENABLED, true)
                .putBoolean("web_chat_enabled_$id", true).apply()
            LlmClient.reloadOverrides(prefs)
        }
        onActivate(id)
    }
    fun testOneTools(id: String) {
        testJob?.cancel()
        prefs.edit().putBoolean("web_chat_enabled_$id", true).apply()
        testJob = scope.launch {
            testingId = id
            val name = providerInfo(id).shortName
            results[id] = "أختبر دورة الأدوات الكاملة على جلسة $name (4 مراحل آمنة)…"
            try {
                ensureActive()
                val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    ToolSelfTest.run(
                        context = context,
                        prefs = prefs,
                        provider = id,
                        onStage = { stage -> scope.launch { results[id] = stage } }
                    )
                }
                results[id] = res.detailedText()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                results[id] = "❌ تعذّر اختبار أدوات $name: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                testingId = null
            }
        }
    }
    fun testOne(id: String) {
        testJob?.cancel()
        prefs.edit().putBoolean("web_chat_enabled_$id", true).apply()
        testJob = scope.launch {
            testingId = id
            results[id] = "فحص ${providerInfo(id).shortName} فقط — لن تُفحص مواقع أخرى."
            try {
                ensureActive()
                results[id] = runInterruptible(Dispatchers.IO) { WebChatRuntime.test(prefs, id) }
            } finally { testingId = null }
        }
    }
    /** فتح صفحة الموقع في متصفح كامل (يدعم نوافذ الدخول المنبثقة)؛ عند العودة يُفحص الربط تلقائياً. */
    fun link(id: String, info: com.lion.ai.providers.ProviderInfo) {
        val url = WebSiteAdapters.get(id, prefs)?.url ?: info.webviewUrl ?: return
        pendingLink = id
        context.startActivity(Intent(context, ArenaActivity::class.java).putExtra(ArenaActivity.EXTRA_URL, url))
    }
    fun openInBrowser(id: String, info: com.lion.ai.providers.ProviderInfo) {
        val url = WebSiteAdapters.get(id, prefs)?.url ?: info.webviewUrl ?: return
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }.onFailure { toast("لا يوجد متصفح على الجهاز") }
    }
    /** فتح الصفحة وحدها في متصفح مستقل بلا ربطها بالشات. */
    fun openStandalone(id: String, info: com.lion.ai.providers.ProviderInfo) {
        val url = WebSiteAdapters.get(id, prefs)?.url ?: info.webviewUrl ?: return
        runCatching {
            context.startActivity(Intent(context, ArenaActivity::class.java).putExtra(ArenaActivity.EXTRA_URL, url))
        }
    }
    val lifecycleOwner = remember(context) {
        var c: Context? = context
        var found: LifecycleOwner? = null
        while (c != null && found == null) {
            found = c as? LifecycleOwner
            c = (c as? ContextWrapper)?.baseContext
        }
        found
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val id = pendingLink
                if (id != null) { pendingLink = null; testOne(id) }
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = PANEL)) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
                Text("$title  ${if (expanded) "▴" else "▾"}", color = Color(0xFFEDEDED), fontSize = 20.sp, modifier = Modifier.weight(1f))
                Switch(enabled, { value ->
                    if (value) consent = true
                    else prefs.edit().putBoolean(WebChatRuntime.ENABLED, false).apply()
                })
            }
            val selectedInList = providers.any { it.id == selectedId }
            Text(
                when {
                    mediaMode && selectedId.isNotBlank() ->
                        "مزود الميديا: ${providerInfo(selectedId).shortName} • جلسات المواقع نفسها • دون API أو Cloudflare"
                    mediaMode -> "مزود الميديا: بلا صفحات الوسائط — الميديا والمزود العادي ويوتيوب والأدوات • جلسات المواقع نفسها"
                    selectedInList -> "المختار للشات: ${providerInfo(selectedId).shortName} • جلسات المواقع نفسها • دون API أو Cloudflare"
                    else -> "جلسات المواقع نفسها • دون API أو Cloudflare"
                },
                color = if (selectedInList) OK else MUTED, fontSize = 12.sp
            )
            if (expanded) {
                Text(
                    when {
                        mediaMode && selectedId.isNotBlank() -> "مزود الميديا: ${providerInfo(selectedId).shortName}"
                        mediaMode -> "مزود الميديا: بلا صفحات الوسائط"
                        else -> "المختار للشات: ${providerInfo(selectedId).shortName}"
                    },
                    color = Color(0xFFEDEDED), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)
                )
                TextButton(onClick = { showHelp = !showHelp }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (showHelp) "إخفاء الشرح" else "كيف تعمل الصفحات؟", fontSize = 12.sp, color = MUTED)
                }
                if (showHelp) {
                    Text("التفعيل يتيح الموقع فقط؛ اضغط اسمه ثم «اختيار للشات» لتوجيه الرسائل إليه. اختيار موقع يمنع الرجوع إلى مزود API.", color = Color.LightGray, fontSize = 12.sp)
                    Text("يكتب التطبيق في صفحة الموقع ويقرأ جوابه الجديد. إن طلب الموقع تسجيل دخول فاضغط «ربط / تسجيل الدخول» وأكمل الدخول، وعند الرجوع يُفحص الربط تلقائياً. فتح الصفحة لا يعني نجاح الربط؛ العلامة الخضراء لا تظهر إلا بعد استلام جواب مكتمل.", color = Color.LightGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
                if (!mediaMode) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Text("إتاحة المواقع المختبَرة للعقل المركزي", color = Color.White, modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Switch(prefs.getBoolean(WebChatRuntime.CENTRAL, true), {
                        prefs.edit().putBoolean(WebChatRuntime.CENTRAL, it).apply()
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("أدوات المطور عبر الجسر (تنفيذ المهام من داخل التطبيق)", color = Color.White, modifier = Modifier.weight(1f), fontSize = 14.sp)
                    Switch(WebToolBridge.enabled(prefs), {
                        prefs.edit().putBoolean(WebToolBridge.PREF_ENABLED, it).apply()
                    })
                }
                Text(
                    "مفعّل: صفحة الموقع تنفّذ المهام بأدوات التطبيق (ملفات/GitHub/أوامر) عبر الجسر مثل أي مزود فردي. " +
                        "معطّل: الصفحة للدردشة فقط بلا دورة أدوات.",
                    color = MUTED, fontSize = 11.sp
                )
                }
                if (mediaMode) Text(
                    "تسجيل الدخول من «ربط / تسجيل الدخول» أو «فتح داخل الشات» يحفظه التطبيق. الدخول من المتصفح لا ينتقل إلى التطبيق. «فحص الاتصال» يولّد عينة صغيرة.",
                    color = MUTED, fontSize = 11.sp
                )
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, BORDER), onClick = {
                        val edit = prefs.edit()
                        providers.forEach { edit.putBoolean("web_chat_enabled_${it.id}", true) }
                        edit.apply()
                    }) { Text("تفعيل الكل", fontSize = 12.sp, color = Color.White) }
                    OutlinedButton(enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, BORDER), onClick = {
                        val edit = prefs.edit()
                        providers.forEach { edit.putBoolean("web_chat_enabled_${it.id}", false) }
                        edit.apply()
                    }) { Text("تعطيل الكل", fontSize = 12.sp, color = Color.White) }
                    if (busy) OutlinedButton(modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, BAD.copy(alpha = 0.6f)),
                        onClick = { testJob?.cancel(); testingId = null }) { Text("إيقاف الفحص", fontSize = 12.sp, color = BAD) }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                Spacer(Modifier.height(8.dp))

                providers.forEach { info ->
                    val id = info.id
                    val isOpen = openId == id
                    val isUser = id in userIds
                    val verified = prefs.getBoolean("web_session_verified_$id", false)
                    val statusRaw = prefs.getString("web_session_status_$id", "").orEmpty()
                    val testing = testingId == id
                    val statusText = when {
                        testing -> "جارٍ الفحص…"
                        statusRaw.isBlank() -> "لم يُختبر الاتصال بالصفحة بعد"
                        else -> statusRaw
                    }
                    val dot = when {
                        testing -> WARN
                        verified -> OK
                        statusRaw.startsWith("⚠") || statusRaw.startsWith("❌") || statusRaw.contains("فشل") ||
                            statusRaw.contains("تعذّر") || statusRaw.contains("تحتاج") -> BAD
                        else -> IDLE
                    }
                    val isEnabled = prefs.getBoolean("web_chat_enabled_$id", false)
                    ProviderCard(
                        name = info.shortName,
                        summary = (if (verified) "متصل • " else "") + statusText.lineSequence().first().take(70),
                        dot = dot,
                        selected = selectedId == id,
                        expanded = isOpen,
                        switchOn = isEnabled,
                        switchEnabled = !busy,
                        selectedText = if (mediaMode) "مزود الميديا" else "للشات",
                        onToggle = { openId = if (isOpen) null else id },
                        onSwitch = { prefs.edit().putBoolean("web_chat_enabled_$id", it).apply() }
                    ) {
                        val pageHost = com.lion.ai.web.hostOf(WebSiteAdapters.get(id, prefs)?.url ?: info.webviewUrl.orEmpty())
                        if (pageHost.isNotBlank()) Text(pageHost, color = MUTED, fontSize = 11.sp)
                        Text(statusText, color = Color.LightGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        results[id]?.takeIf { it.isNotBlank() && it != statusText }?.let { r ->
                            Text(
                                r, color = Color.White, fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF0D0D0D)).padding(8.dp)
                            )
                        }
                        val idle = !busy
                        ActionGroup("الاتصال", buildList {
                            if (mediaMode) {
                                add(PAction("اختيار كمزود للميديا", enabled = idle) { activate(id) })
                                if (selectedId == id) add(PAction("إلغاء كمزود الميديا", enabled = idle) {
                                    MediaPages.setActive(prefs, null)
                                })
                            } else {
                                add(PAction("اختيار للشات", enabled = idle) { activate(id) })
                            }
                            add(PAction("فحص الاتصال", enabled = (enabled || mediaMode) && idle) { testOne(id) })
                            add(PAction("ربط / تسجيل الدخول", enabled = idle) { link(id, info) })
                            add(PAction("فتح داخل الشات", enabled = idle) {
                                WebSessionTransport.open(id)
                                onOpenSession()
                            })
                            add(PAction("فتح خارجي", enabled = idle) { openStandalone(id, info) })
                            add(PAction("فتح بالمتصفح", enabled = idle) { openInBrowser(id, info) })
                            if (!mediaMode) add(PAction("اختبار الأدوات", enabled = enabled && idle) { testOneTools(id) })
                            add(PAction("نسخ نتيجة الفحص") { copy("LionAI check", (results[id] ?: statusText)) })
                        })
                        ActionGroup("المطور", listOf(
                            PAction("تشخيص الصفحة", enabled = idle) { WebSessionTransport.inspect(id) },
                            PAction("نسخ التشخيص", enabled = prefs.contains("web_session_dom_$id")) {
                                copy("LionAI DOM", prefs.getString("web_session_dom_$id", "").orEmpty())
                                results[id] = "نُسخ تقرير محددات الصفحة دون نص المحادثة أو الكوكيز. راجعه قبل مشاركته."
                            },
                            PAction("محددات المطور", enabled = idle) { configure = id },
                            PAction("مهلة الرد ${WebChatRuntime.timeoutSeconds(prefs, id)}ث", enabled = idle) { timeoutEditor = id }
                        ))
                        ActionGroup("الإدارة", buildList {
                            if (isUser) add(PAction("تعديل", enabled = idle) { editTarget = id })
                            add(PAction(if (isUser) "حذف" else "إخفاء", enabled = idle, danger = true) { deleteTarget = id })
                        })
                        Spacer(Modifier.height(4.dp))
                    }
                }
                if (hidden.isNotEmpty()) {
                    TextButton(onClick = { showHidden = !showHidden }) {
                        Text("صفحات مخفية (${hidden.size}) ${if (showHidden) "▴" else "▾"}", color = MUTED, fontSize = 12.sp)
                    }
                    if (showHidden) hidden.forEach { info ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(info.shortName, color = Color.LightGray, modifier = Modifier.weight(1f), fontSize = 13.sp)
                            TextButton(onClick = { prefs.edit().remove("web_card_hidden_${info.id}").apply() }) { Text("إظهار", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
    if (consent) AlertDialog(onDismissRequest = { consent = false }, title = { Text("تفعيل جلسات المواقع") },
        text = { Text("عند الإرسال سيصل نص رسالتك فقط إلى الموقع المختار داخل WebView، باستخدام حسابك هناك. قد يستهلك ذلك حصتك. زر فحص بجانب كل موقع يختبر ذلك الموقع وحده. لن تُنقل الكوكيز إلى خادم خارجي.") },
        confirmButton = { TextButton(onClick = { prefs.edit().putBoolean(WebChatRuntime.ENABLED, true).apply(); consent = false }) { Text("أوافق وأفعّل") } },
        dismissButton = { TextButton(onClick = { consent = false }) { Text("إلغاء") } })
    configure?.let { id ->
        WebSelectorDialog(id, prefs, onClose = { configure = null })
    }
    timeoutEditor?.let { id ->
        TimeoutDialog(id, prefs, onClose = { timeoutEditor = null })
    }
    editTarget?.let { id ->
        val entry = remember(id) { UserWebSites.list(prefs).firstOrNull { it.id == id } }
        if (entry != null) EditPageDialog(entry, onClose = { editTarget = null }) { name, url ->
            runCatching { UserWebSites.editPage(prefs, id, name, url) }.exceptionOrNull()?.let { it.message ?: "تعذّر الحفظ" }
        }
    }
    deleteTarget?.let { id ->
        val isUser = id in userIds
        val name = providerInfo(id).shortName
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(if (isUser) "حذف $name؟" else "إخفاء $name؟") },
            text = {
                Text(
                    if (isUser) "تُحذف الصفحة وإعداداتها ومحدداتها نهائياً من التطبيق."
                    else "تُعطَّل الصفحة وتختفي من هذه القائمة، ويمكنك إظهارها لاحقاً من «صفحات مخفية»."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (isUser) UserWebSites.remove(prefs, id)
                    else prefs.edit().putBoolean("web_card_hidden_$id", true)
                        .putBoolean("web_chat_enabled_$id", false).putBoolean("enabled_$id", false).apply()
                    if (openId == id) openId = null
                    results.remove(id)
                    deleteTarget = null
                }) { Text(if (isUser) "حذف" else "إخفاء", color = BAD) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("إلغاء") } }
        )
    }
}

/** تعديل اسم صفحة أضافها المستخدم ورابطها؛ [onSave] يعيد رسالة الخطأ أو null عند النجاح. */
@Composable
private fun EditPageDialog(entry: UserWebSites.Entry, onClose: () -> Unit, onSave: (String, String) -> String?) {
    var name by remember(entry.id) { mutableStateOf(entry.label) }
    var url by remember(entry.id) { mutableStateOf(entry.url) }
    var error by remember(entry.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("تعديل الصفحة") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("الاسم") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("رابط الصفحة") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("تغيير الرابط يعيد كشف محددات الصفحة وفحصها تلقائياً.", fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                error?.let { Text(it, color = BAD, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val problem = onSave(name, url)
                if (problem == null) onClose() else error = problem
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("إلغاء") } }
    )
}

@Composable
private fun TimeoutDialog(id: String, prefs: SharedPreferences, onClose: () -> Unit) {
    var value by remember(id) { mutableStateOf(WebChatRuntime.timeoutSeconds(prefs, id).toString()) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text("مهلة الرد • ${providerInfo(id).shortName}") },
        text = {
            Column {
                Text("عدد الثواني الذي ينتظر التطبيق جواب الموقع قبل الاستسلام. مواقع التفكير العميق (Claude وGrok وGemini) تحتاج 180-240ث، والانتظار يتجدد تلقائياً بينما الصفحة تكتب فعلاً.", fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.filter(Char::isDigit).take(3) },
                    label = { Text("ثوانٍ (${WebChatRuntime.MIN_TIMEOUT_MS / 1000}-${WebChatRuntime.MAX_TIMEOUT_MS / 1000})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                value.toLongOrNull()?.let { WebChatRuntime.setTimeoutSeconds(prefs, id, it) }
                onClose()
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("إلغاء") } })
}

@Composable
private fun WebSelectorDialog(id: String, prefs: SharedPreferences, onClose: () -> Unit) {
    val adapter = remember(id) { requireNotNull(WebSiteAdapters.get(id, prefs)) }
    val fields = remember(id) { mutableStateMapOf("input" to adapter.input, "send" to adapter.send,
        "answer" to adapter.answer, "stop" to adapter.stop, "complete" to adapter.complete) }
    val labels = mapOf("input" to "حقل الكتابة", "send" to "زر الإرسال", "answer" to "رسالة المساعد فقط",
        "stop" to "زر إيقاف التوليد", "complete" to "زر نسخ/اكتمال داخل رسالة المساعد")
    AlertDialog(onDismissRequest = onClose, title = { Text("CSS • ${providerInfo(id).shortName}") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("لا تستخدم body أو حاوية المحادثة كاملة لالتقاط الرد. تغيير المحددات يلغي حالة النجاح السابقة.", fontSize = 12.sp)
                labels.forEach { (key, label) ->
                    OutlinedTextField(value = fields[key].orEmpty(), onValueChange = { fields[key] = it },
                        label = { Text(label) }, modifier = Modifier.fillMaxWidth())
                }
                TextButton(onClick = {
                    val edit = prefs.edit()
                    labels.keys.forEach { edit.remove("web_dom_${id}_$it") }
                    edit.putBoolean("web_session_verified_$id", false)
                        .remove("web_session_status_$id").apply()
                    onClose()
                }) { Text("استعادة المحددات المبدئية") }
            }
        }, confirmButton = { TextButton(onClick = {
            val edit = prefs.edit()
            fields.forEach { (key, value) -> edit.putString("web_dom_${id}_$key", value.trim()) }
            edit.putBoolean("web_session_verified_$id", false).remove("web_session_status_$id").apply()
            onClose()
        }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}
