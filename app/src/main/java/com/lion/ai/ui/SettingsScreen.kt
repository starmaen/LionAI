package com.lion.ai.ui
import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.telephony.SmsManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.lion.ai.ArenaActivity
import com.lion.ai.agent.ActionKind
import com.lion.ai.agent.AnswerMode
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.Notifier
import com.lion.ai.agent.RoutePolicy
import com.lion.ai.agent.ScheduledItem
import com.lion.ai.agent.Scheduler
import com.lion.ai.agent.VoiceCallAgent
import com.lion.ai.connectors.GitHubClient
import com.lion.ai.connectors.SettingsTabsBar
import com.lion.ai.data.SecurePrefs
import com.lion.ai.providers.ImportedProviders
import com.lion.ai.providers.ModelCatalog
import com.lion.ai.providers.PROVIDERS
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.providerInfo
import com.lion.ai.web.supportsAppChat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    prefs: android.content.SharedPreferences,
    autoSpeak: Boolean,
    onAutoSpeakChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onOpenGitHub: () -> Unit = {},
    onOpenDevTools: () -> Unit = {},
    onOpenConnectors: () -> Unit = {},
    quickModeLabel: String = "",
        onOpenMode: () -> Unit = {},
    currentChatMode: ChatMode = ChatMode.GENERAL,
    onSelectMode: (ChatMode) -> Unit = {},
    onOpenMedia: () -> Unit = {},
    onOpenMediaLibrary: () -> Unit = {}
) {
    val uriHandler = LocalUriHandler.current
    val ctx = LocalContext.current
    var provider by remember {
        mutableStateOf(
            (prefs.getString("provider", "gemini") ?: "gemini").let {
                if (providerInfo(it).supportsAppChat) it else "gemini"
            }
        )
    }
    val keys = remember {
        mutableStateMapOf<String, String>().apply {
            PROVIDERS.filter { it.group == ProviderGroup.API }.forEach { info ->
                put(info.id, prefs.getString("api_key_${info.id}", "") ?: "")
            }
        }
    }
    val models = remember {
        mutableStateMapOf<String, String>().apply {
            PROVIDERS.filter { it.group == ProviderGroup.API }.forEach { info ->
                put(info.id, prefs.getString("model_${info.id}", "") ?: "")
            }
        }
    }
    var accountId by remember {
        mutableStateOf(prefs.getString("cf_account_id", "") ?: "")
    }
    var smartTitles by remember { mutableStateOf(prefs.getBoolean("smart_titles", true)) }
    var autoRouteSetting by remember { mutableStateOf(prefs.getBoolean("auto_route", true)) }
    var manualAssist by remember { mutableStateOf(prefs.getBoolean("manual_assist", false)) }
    val settingsScope = rememberCoroutineScope()
    val endpoints = remember {
        mutableStateMapOf<String, String>().apply {
            PROVIDERS.filter { it.group == ProviderGroup.API }.forEach { info ->
                put(info.id, prefs.getString("endpoint_" + info.id, "") ?: "")
            }
        }
    }
    val modelCache = remember {
        mutableStateMapOf<String, List<String>>().apply {
            PROVIDERS.filter { it.group == ProviderGroup.API }.forEach { info ->
                put(info.id, ModelCatalog.cached(prefs, info.id))
            }
        }
    }
    var confirmActions by remember { mutableStateOf(prefs.getBoolean("confirm_actions", false)) }
    var principalName by remember {
        mutableStateOf(prefs.getString("agent_principal", "السيد معن إبراهيم") ?: "السيد معن إبراهيم")
    }
    var voiceCall by remember { mutableStateOf(prefs.getBoolean("voice_call_enabled", true)) }
    var hangUpAfter by remember { mutableStateOf(prefs.getBoolean("voice_call_hangup", true)) }
    var waitSec by remember { mutableStateOf(VoiceCallAgent.waitSeconds(prefs)) }
    var answerMode by remember { mutableStateOf(AnswerMode.read(prefs).id) }
    var answerLength by remember {
        mutableStateOf(prefs.getString("answer_length", "normal") ?: "normal")
    }
    var webGrounding by remember { mutableStateOf(prefs.getBoolean("web_grounding", true)) }
    var consensus by remember { mutableStateOf(prefs.getBoolean("consensus", false)) }
    var githubToken by remember { mutableStateOf(prefs.getString("github_token", "") ?: "") }
    var githubAgent by remember { mutableStateOf(prefs.getBoolean("agent_tools", true)) }
    var githubWrite by remember { mutableStateOf(prefs.getBoolean("agent_write", true)) }
    var autoGrantWrite by remember { mutableStateOf(prefs.getBoolean("auto_grant_write", false)) }
    var githubRepo by remember { mutableStateOf(prefs.getString("github_default_repo", "") ?: "") }
    var githubStatus by remember { mutableStateOf("") }
    var githubTesting by remember { mutableStateOf(false) }

    val current = providerInfo(provider)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    fun notificationPermissionGranted(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    fun ensureNotificationPermission() {
        if (!notificationPermissionGranted()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val versionName = remember {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "1.4.0"
    }

    fun persist() {
        val editor = prefs.edit()
        val previous = (prefs.getString("provider", "gemini") ?: "gemini").trim()
        val savedBackend = (prefs.getString("local_proxy_backend", "") ?: "").trim()
        if (provider == "local_proxy" && savedBackend.isBlank() &&
            previous != "local_proxy" && previous != "custom"
        ) {
            editor.putString("local_proxy_backend", previous)
        }
        editor.putString("provider", provider)
        keys.forEach { (id, value) -> editor.putString("api_key_$id", value.filterNot { it.isWhitespace() }) }
        endpoints.forEach { (id, value) -> editor.putString("endpoint_$id", value.trim()) }
        models.forEach { (id, value) -> editor.putString("model_$id", value) }
        editor.putString("cf_account_id", accountId)
        editor.putBoolean("auto_speak", autoSpeak)
        editor.putBoolean("smart_titles", smartTitles)
        editor.putBoolean("auto_route", autoRouteSetting)
        editor.putBoolean("manual_assist", manualAssist)
        editor.putBoolean("confirm_actions", confirmActions)
        editor.putString("agent_principal", principalName.trim().ifBlank { "السيد معن إبراهيم" })
        editor.putBoolean("voice_call_enabled", voiceCall)
        editor.putBoolean("voice_call_hangup", hangUpAfter)
        editor.putInt("voice_call_wait_seconds", waitSec)
        editor.putString("answer_mode", answerMode)
        editor.putString("answer_length", answerLength)
        editor.putBoolean("web_grounding", webGrounding)
        editor.putBoolean("consensus", consensus)
        editor.putString("github_token", githubToken.filterNot { it.isWhitespace() })
        editor.putBoolean("agent_tools", githubAgent)
        editor.putBoolean("agent_write", githubWrite)
        editor.putString("github_default_repo", githubRepo.trim())
        editor.apply()
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = Color(0xFF0D0D0D),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "الإعدادات",
                        color = Color(0xFFEDEDED),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { persist(); onBack() }) {
                        Icon(Icons.Filled.ArrowBack, "رجوع", tint = Color(0xFFEDEDED))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF1A1A1A)
                )
            )
        },
        bottomBar = {
            Surface(color = Color(0xFF1A1A1A), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        persist()
                        onSave()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
                ) {
                    Text("حفظ", color = Color(0xFF0D0D0D), fontWeight = FontWeight.Bold)
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                "المفاتيح تُحفظ مشفّرة على الجهاز ولا تُرسل إلا إلى مزود الخدمة.",
                color = Color(0xFFB0B0B0),
                fontSize = 12.sp
            )
            if (SecurePrefs.usingPlaintextFallback) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "⚠️ تعذّر تشغيل التخزين المشفّر على هذا الجهاز؛ المفاتيح محفوظة مؤقتاً بدون تشفير. " +
                        "أعد فتح التطبيق أو أعد تثبيته فوق النسخة الحالية لتفعيل التشفير.",
                    color = Color(0xFFD0D0D0),
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(16.dp))

            // ما كان شريطاً تحت صندوق الكتابة صار هنا: وضع المحادثة والميديا. (التوجيه تلقائي/يدوي أدناه.)
            var settingsTab by rememberSaveable { mutableStateOf(0) }
            var hubVersion by remember { mutableStateOf(0) }
            SettingsTabsBar(settingsTab) { settingsTab = it }
            Spacer(Modifier.height(4.dp))
            SettingsSection(
                title = "الوسائط والمكتبة",
                subtitle = "شاشة التشغيل الكاملة ومكتبة الوسائط هنا فقط. للتحكم بالوسائط عبر المزودين اختر وضع «الميديا» من خيارات المحادثة.",
                initiallyExpanded = false
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { persist(); onOpenMedia() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
                    ) { Text("▶ شاشة الوسائط", color = Color(0xFFE0E0E0), fontSize = 12.sp) }
                    Button(
                        onClick = { persist(); onOpenMediaLibrary() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
                    ) { Text("📂 المكتبة", color = Color(0xFFE0E0E0), fontSize = 12.sp) }
                }
            }
            SettingsSection(
                title = "خيارات المحادثة",
                subtitle = "الوضع: عام أو المطوّر أو الميديا · المزود: يدوي (تختاره أنت) أو تلقائي (العقل المركزي يختاره)",
                initiallyExpanded = true
            ) {
                Text("وضع المحادثة", color = Color(0xFFB0B0B0), fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChatMode.entries.forEach { m ->
                        val on = m == currentChatMode
                        Button(
                            onClick = { persist(); onSelectMode(m) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = if (on) Color(0xFFEDEDED) else Color(0xFF2A2A2A))
                        ) { Text("${m.icon} ${m.short}", color = if (on) Color.Black else Color(0xFFE0E0E0), fontSize = 12.sp) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("اختيار المزود", color = Color(0xFFB0B0B0), fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            // التلقائي لا يغيّر مزودك المحفوظ؛ العقل المركزي يختار الأنسب ويبدّل فقط عند انقطاع المزود.
                            autoRouteSetting = true
                            prefs.edit().putBoolean("auto_route", true).commit()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (autoRouteSetting) Color(0xFFEDEDED) else Color(0xFF2A2A2A)
                        )
                    ) {
                        Text("تلقائي", color = if (autoRouteSetting) Color.Black else Color(0xFFE0E0E0), fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            // اليدوي: مزودك فقط، ولا علاقة للعقل المركزي بأي مرحلة.
                            autoRouteSetting = false
                            prefs.edit().putBoolean("auto_route", false).commit()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (!autoRouteSetting) Color(0xFFEDEDED) else Color(0xFF2A2A2A)
                        )
                    ) {
                        Text("يدوي", color = if (!autoRouteSetting) Color.Black else Color(0xFFE0E0E0), fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (autoRouteSetting)
                        "تلقائي: العقل المركزي يختار المزود حسب الكفاءة والحاجة، ولا يبدّله ما دام يعمل، ويبدّله عند انقطاع الاتصال به."
                    else
                        "يدوي: تعمل بالمزود الذي تختاره من قائمة المزودات (${RoutePolicy.shortName(provider)}) دون أي تدخل من العقل المركزي، والتبديل بين المزودات بيدك.",
                    color = Color(0xFFB0B0B0),
                    fontSize = 11.sp
                )
            }

            LionChatSettingsCard(prefs = prefs, onActivate = { id ->
                provider = id
                autoRouteSetting = false
            })

            if (settingsTab == 0) {
            SettingsSection(
                title = "المزودات الأساسية (API)",
                subtitle = "اضغط على المزود لفتح مفتاحه وموديله وزر الاختبار. الدائرة ● = المزود النشط",
                badge = "${PROVIDERS.count { it.group == ProviderGroup.API && it.id != "local_proxy" }} مزود",
                initiallyExpanded = true
            ) {
                val apiProviders = PROVIDERS.filter {
                    it.group == ProviderGroup.API && it.id != "local_proxy"
                }
                listOf(
                    "مخصص (Gateway / LiteLLM)" to apiProviders.filter { it.custom },
                    "🆓 بدون مفتاح" to apiProviders.filter { !it.custom && it.keyless },
                    "مجانية بمفتاح" to apiProviders.filter { !it.custom && !it.keyless && it.free },
                    "مدفوعة أو برصيد" to apiProviders.filter { !it.custom && !it.keyless && !it.free }
                ).forEach { (groupTitle, list) ->
                    if (list.isNotEmpty()) {
                        SettingsSection(
                            title = groupTitle,
                            badge = "${list.size}",
                            nested = true,
                            initiallyExpanded = list.any { it.id == provider }
                        ) {
                            list.forEach { info ->
                                ProviderCard(
                                    info = info,
                                    active = provider == info.id,
                                    onActivate = {
                                        // اختيار مزود محدد = وضع يدوي صريح، فلا يتجاوزه العقل المركزي.
                                        val previous = (prefs.getString("provider", "") ?: "").trim()
                                        provider = info.id
                                        autoRouteSetting = false
                                        val editor = prefs.edit()
                                            .putString("provider", info.id)
                                            .putBoolean("auto_route", false)
                                        // اختيار البروكسي بعد مزود مباشر يحفظ ذلك المزود كخادم خلفي.
                                        if (info.id == "local_proxy" && previous.isNotBlank() &&
                                            previous != "local_proxy" && previous != "custom"
                                        ) {
                                            editor.putString("local_proxy_backend", previous)
                                        }
                                        editor.apply()
                                    },
                                    keys = keys,
                                    models = models,
                                    endpoints = endpoints,
                                    modelCache = modelCache,
                                    accountId = accountId,
                                    onAccountIdChange = { accountId = it },
                                    prefs = prefs,
                                    scope = settingsScope
                                )
                            }
                        }
                    }
                }
            }
            }

            if (settingsTab == 1) {
                ServersSection(prefs, onChanged = { hubVersion++ })
                SettingsSection(
                    title = "استيراد مزود/منصة (OpenAI-Compatible JSON)",
                    subtitle = "يُضاف المزود إلى قائمة المزودات المشتركة",
                    nested = true
                ) {
                    var importJson by remember { mutableStateOf("") }
                    var importNote by remember { mutableStateOf("") }
                    OutlinedTextField(
                        value = importJson,
                        onValueChange = { importJson = it },
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                        placeholder = {
                            Text(
                                """[{"label":"Gateway","baseUrl":"https://host/v1","model":"hf/deepseek-ai/DeepSeek-V4.1-Flash-1017","apiKey":"..."}]""",
                                color = Color(0xFF707070),
                                fontSize = 10.sp
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFFEDEDED),
                            unfocusedBorderColor = Color(0xFF3A3A3A),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            val added = ImportedProviders.importFrom(prefs, importJson)
                            importNote = if (added > 0) {
                                "✅ أُضيف $added مزود."
                            } else {
                                "⚠️ لم يُضف شيء — تحقق من JSON (baseUrl مطلوب)."
                            }
                            importJson = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
                    ) { Text("استيراد", color = Color(0xFF0D0D0D), fontSize = 12.sp) }
                    if (importNote.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(importNote, color = Color(0xFFB0B0B0), fontSize = 11.sp)
                    }
                }
            }

            if (settingsTab == 0) {
            listOf(ProviderGroup.WEB, ProviderGroup.MEDIA).forEach { group ->
                val groupProviders = PROVIDERS.filter { it.group == group }
                if (groupProviders.isNotEmpty()) {
                    SettingsSection(
                        title = if (group == ProviderGroup.WEB) "مزودات صفحات الويب" else "مزودات الوسائط",
                        subtitle = if (group == ProviderGroup.MEDIA)
                            "اختر صفحة كمزود لوضع الميديا أدناه، أو اتركها بلا صفحات لتبقى الميديا مع يوتيوب والأدوات. اضغط أي موقع لفتحه."
                        else "هذا مزود ويب: يُفتح داخل التطبيق من هنا أو من زر 🌐، ولا يحتاج مفتاحاً.",
                        badge = "${groupProviders.size} موقع"
                    ) {
                        if (group == ProviderGroup.MEDIA) {
                            MediaProviderPicker(prefs)
                            Spacer(Modifier.height(6.dp))
                        }
                        groupProviders.forEach { info ->
                            val openPage: () -> Unit = {
                                info.webviewUrl?.let { url ->
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(ctx, ArenaActivity::class.java).putExtra("ARENA_URL", url)
                                        )
                                    }
                                }
                                Unit
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { openPage() }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        info.label + "  " + (if (group == ProviderGroup.MEDIA) "🎨" else "🌐"),
                                        color = Color.White
                                    )
                                    Text(
                                        info.tagline + " — يُفتح داخل التطبيق",
                                        color = Color(0xFFB0B0B0),
                                        fontSize = 12.sp
                                    )
                                }
                                ProviderToggle(prefs = prefs, id = info.id)
                                Spacer(Modifier.width(6.dp))
                                TextButton(onClick = { openPage() }) {
                                    Text("فتح ↗", color = Color(0xFFEDEDED), fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            UserPlatformsSection(prefs)
            UserWebSitesSection(prefs)

            ProviderManagerSection(prefs)
            }

            if (settingsTab == 3) {
            SettingsSection(
                title = "الإعدادات العامة والعقل المركزي",
                subtitle = "القراءة التلقائية، عناوين المحادثات، التأكيدات، واختيار النموذج تلقائياً"
            ) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = autoSpeak,
                        onCheckedChange = onAutoSpeakChange,
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("قراءة الردود تلقائياً", color = Color.White)
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = smartTitles,
                        onCheckedChange = { smartTitles = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("عناوين ذكية للمحادثات", color = Color.White)
                        Text("طلب قصير للنموذج بعد أول رد لتسمية المحادثة بموضوعها", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = confirmActions,
                        onCheckedChange = { confirmActions = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("تأكيد قبل إرسال الرسائل والاتصال", color = Color.White)
                        Text("أطفئه ليعمل الإرسال والاتصال آلياً بلا سؤال", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text("اسم صاحب الطلب في المكالمة الآلية:", color = Color.White, fontSize = 13.sp)
                OutlinedTextField(
                    value = principalName,
                    onValueChange = { principalName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                )
                Text(
                    "يقول الوكيل: «أنا وكيل ${principalName.ifBlank { "السيد معن إبراهيم" }}، وهو يريد منكم…»",
                    color = Color(0xFF9A9A9A),
                    fontSize = 11.sp
                )

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = voiceCall,
                        onCheckedChange = { voiceCall = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("المكالمة الآلية تقرأ الطلب بصوت عالٍ", color = Color.White)
                        Text("محاولة نطق محلي فقط؛ لا يُضمن وصول الصوت للمستلم أو تسجيل صوت المكالمة", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = hangUpAfter,
                        onCheckedChange = { hangUpAfter = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("إنهاء المكالمة بعد قراءة الطلب", color = Color.White)
                        Text("أطفئه إن أردت أن تكمل أنت الحديث بعد الرسالة", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text("الوقت قبل بدء الكلام في المكالمة:", color = Color.White, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { if (waitSec > 5) waitSec -= 5 }) { Text("−5") }
                    Text(
                        "  $waitSec ثانية  ",
                        color = Color(0xFFEDEDED),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Button(onClick = { if (waitSec < 120) waitSec += 5 }) { Text("+5") }
                }
                Text(
                    "مدة انتظار تقديرية بعد الطلب، ولا تعني أن الطرف الآخر قد رد. تشغيل النص محلي ولا يضمن وصوله إلى المكالمة الخلوية.",
                    color = Color(0xFF9A9A9A),
                    fontSize = 11.sp
                )

            }
            }

            if (settingsTab == 2) {
            SettingsSection(
                title = "جودة الإجابات والمصادر",
                subtitle = "وضع الإجابة وطولها والبحث بالويب وإجماع النماذج"
            ) {
                Text(
                    "اختر مقدار الدقة مقابل السرعة. «دقيق» يمنع النماذج السريعة الضعيفة من الإجابة عن الأسئلة المعرفية.",
                    color = Color(0xFFB0B0B0),
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(6.dp))
                Text("وضع الإجابة:", color = Color.White, fontSize = 13.sp)
                AnswerMode.values().forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { answerMode = mode.id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = answerMode == mode.id,
                            onClick = { answerMode = mode.id },
                            colors = RadioButtonDefaults.colors(selectedColor = Color(0xFFEDEDED))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mode.label, color = Color.White, fontSize = 14.sp)
                            Text(mode.hint, color = Color(0xFF9A9A9A), fontSize = 11.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("طول الرد:", color = Color.White, fontSize = 13.sp)
                listOf(
                    Triple("short", "مختصر", "أهم النقاط فقط"),
                    Triple("normal", "عادي", "الطول الافتراضي المتوازن"),
                    Triple("long", "مفصّل", "شرح أوسع وأمثلة")
                ).forEach { (id, label, hint) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { answerLength = id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = answerLength == id,
                            onClick = { answerLength = id },
                            colors = RadioButtonDefaults.colors(selectedColor = Color(0xFFEDEDED))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(label, color = Color.White, fontSize = 14.sp)
                            Text(hint, color = Color(0xFF9A9A9A), fontSize = 11.sp)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { webGrounding = !webGrounding }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = webGrounding,
                        onCheckedChange = { webGrounding = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("بحث ويب تلقائي للمعلومات", color = Color.White, fontSize = 14.sp)
                        Text(
                            "للأسئلة المعرفية والبرمجية: يجلب مقتطفات من ويكيبيديا والبحث العام، ومن GitHub وStack Overflow وXDA عند الحاجة، ثم يعرض المصادر أسفل الرد. يرسل نص سؤالك إلى خدمات البحث، ولا يعمل مع المرفقات.",
                            color = Color(0xFF9A9A9A),
                            fontSize = 11.sp
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { consensus = !consensus }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = consensus,
                        onCheckedChange = { consensus = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("إجماع النماذج للأسئلة المعرفية", color = Color.White, fontSize = 14.sp)
                        Text(
                            "يسأل نموذجين قويين، يقارن إجابتيهما محلياً، ثم يدمجهما في إجابة واحدة مع نسبة الاتفاق. يضاعف الطلبات والزمن، ويتطلب توفر مزودين قويين.",
                            color = Color(0xFF9A9A9A),
                            fontSize = 11.sp
                        )
                    }
                }
            }

            SettingsSection(
                title = "أدوات الذكاء والتطوير",
                subtitle = "GitHub والملفات والموصلات (Drive/Gmail/Calendar...)"
            ) {
                Text(
                    "تتيح للنموذج استخدام أدوات GitHub والويب والملفات وقواعد البيانات ومحلل الكود والموصلات (Drive/Gmail/Calendar/Notion/Slack) عند الحاجة، مع الحفاظ على كل ميزات المحادثة والوسائط.",
                    color = Color(0xFFB0B0B0),
                    fontSize = 12.sp
                )
                Text(
                    "أفضل إعداد: اترك «تشغيل الأدوات» و«السماح بالكتابة» مفعّلين. المستودع الافتراضي اختياري ويسهّل أوامر مثل «عدّل README». " +
                        "أزرار الفتح روابط اختصار فقط. لبناء Actions أضف صلاحية Actions (أو workflow) للتوكن.",
                    color = Color(0xFF8F8F8F),
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { githubAgent = !githubAgent }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = githubAgent,
                        onCheckedChange = { githubAgent = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("تشغيل أدوات الوكيل تلقائياً", color = Color.White, fontSize = 14.sp)
                        Text("يجعل النموذج يفحص ويعدّل ويبحث بدلاً من الإجابة النظرية فقط.", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { githubWrite = !githubWrite }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = githubWrite,
                        onCheckedChange = { githubWrite = it },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("السماح للذكاء بالكتابة والحذف والدفع", color = Color.White, fontSize = 14.sp)
                        Text("يشمل ملفات مساحة العمل وتعديل GitHub. أوقفه إن أردت وضع القراءة فقط.", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        autoGrantWrite = !autoGrantWrite
                        prefs.edit().putBoolean("auto_grant_write", autoGrantWrite).apply()
                    }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = autoGrantWrite,
                        onCheckedChange = {
                            autoGrantWrite = it
                            prefs.edit().putBoolean("auto_grant_write", it).apply()
                        },
                        colors = SwitchDefaults.colors()
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("إذن كتابة مفتوح لكل المحادثات والمزودات", color = Color.White, fontSize = 14.sp)
                        Text("لا تظهر بطاقة إذن: ينفّذ الوكيل التعديلات مباشرة (يبقى الفحص والقراءة فقط محمياً عند طلبه صراحةً).", color = Color(0xFF9A9A9A), fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                // سقف خطوات الأدوات + التمديد التلقائي + انتظار إجابة الأسئلة داخل الحلقة.
                AgentStepBudgetSetting(prefs)
                Spacer(Modifier.height(8.dp))
                Text("توكن GitHub (Personal Access Token)", color = Color.White, fontSize = 13.sp)
                OutlinedTextField(
                    value = githubToken,
                    onValueChange = { githubToken = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("github_pat_... أو ghp_...", color = Color(0xFF707070)) },
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFEDEDED),
                        unfocusedBorderColor = Color(0xFF2A2A2A),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Color(0xFFEDEDED)
                    )
                )
                Text(
                    "الصلاحيات المقترحة: repo + workflow (أو Contents + Issues + Pull requests + Actions) وread:user. يُخزَّن التوكن مشفّراً على الجهاز فقط.",
                    color = Color(0xFF9A9A9A),
                    fontSize = 11.sp
                )
                Spacer(Modifier.height(8.dp))
                Text("المستودع الافتراضي (owner/repo) — اختياري", color = Color.White, fontSize = 13.sp)
                OutlinedTextField(
                    value = githubRepo,
                    onValueChange = { githubRepo = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("starmaen/LionAI", color = Color(0xFF707070)) },
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFEDEDED),
                        unfocusedBorderColor = Color(0xFF2A2A2A),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Color(0xFFEDEDED)
                    )
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = !githubTesting,
                        onClick = {
                            githubTesting = true
                            githubStatus = "⏳ أختبر الاتصال..."
                            val tokenNow = githubToken
                            settingsScope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { GitHubClient.whoAmI(tokenNow) }
                                }
                                val user = result.getOrNull()
                                githubStatus = if (user != null) {
                                    "✅ متصل بحساب ${user.optString("login")} (${user.optInt("public_repos")} مستودع عام)"
                                } else {
                                    "⚠️ " + (result.exceptionOrNull()?.message ?: "فشل الاتصال")
                                }
                                githubTesting = false
                            }
                        }
                    ) { Text("اختبار اتصال GitHub", color = Color(0xFFEDEDED), fontSize = 12.sp) }
                    TextButton(onClick = { persist(); onOpenGitHub() }) {
                        Text("فتح GitHub", color = Color(0xFFEDEDED), fontSize = 12.sp)
                    }
                }
                if (githubStatus.isNotBlank()) {
                    Text(githubStatus, color = Color(0xFFB0B0B0), fontSize = 12.sp)
                }
                TextButton(onClick = { persist(); onOpenDevTools() }) {
                    Text("فتح أدوات المطوّر ومساحة العمل", color = Color(0xFFEDEDED), fontSize = 12.sp)
                }
                TextButton(onClick = { persist(); onOpenConnectors() }) {
                    Text("ربط الحسابات: Drive · Gmail · Calendar · Notion · Slack", color = Color(0xFFEDEDED), fontSize = 12.sp)
                }
            }
            }

            if (settingsTab == 3) {
            SettingsSection(
                title = "التنبيهات والتذكيرات",
                subtitle = "اختبار الإشعارات والمنبه والأذونات"
            ) {
                var alarmStatus by remember { mutableStateOf("") }
                Text(
                    if (Notifier.enabled(ctx)) "الإشعارات: مفعّلة في النظام ✅" else "الإشعارات: معطّلة في النظام ❌ — فعّلها من الزر أدناه",
                    color = Color(0xFFB0B0B0),
                    fontSize = 12.sp
                )
                TextButton(onClick = {
                    if (!notificationPermissionGranted()) {
                        ensureNotificationPermission()
                        alarmStatus = "اسمح بالإشعارات من النافذة الظاهرة ثم اضغط «اختبار إشعار الآن» مرة أخرى."
                    } else {
                        val ok = Notifier.show(ctx, 7001, "اختبار", "إذا ظهر لك هذا الإشعار فالتنبيهات تعمل بشكل سليم.")
                        alarmStatus = if (ok) "تم إرسال إشعار تجريبي. هل ظهر؟" else "⚠️ تعذر إرسال الإشعار (تحقق من صلاحية الإشعارات)."
                    }
                }) { Text("اختبار إشعار الآن", color = Color(0xFFEDEDED), fontSize = 13.sp) }
                TextButton(onClick = {
                    ensureNotificationPermission()
                    val err = Scheduler.add(
                        ctx, prefs,
                        ScheduledItem(Scheduler.newId(), ActionKind.REMINDER, System.currentTimeMillis() + 15_000L, "", "", "حان موعد اختبار المنبه ✅")
                    )
                    alarmStatus = if (err == null) {
                        "سيصلك تذكير تجريبي بعد 15 ثانية. أغلق التطبيق أو اقفل الشاشة لاختبار الخلفية."
                    } else {
                        "⚠️ تعذرت الجدولة: $err"
                    }
                }) { Text("⏱ اختبار المنبه بعد 15 ثانية (صوت + شاشة)", color = Color(0xFFEDEDED), fontSize = 13.sp) }
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        )
                    }
                }) { Text("إعدادات إشعارات التطبيق", color = Color(0xFFEDEDED), fontSize = 13.sp) }
                if (Build.VERSION.SDK_INT >= 34) {
                    TextButton(onClick = {
                        runCatching {
                            ctx.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                    Uri.parse("package:" + ctx.packageName)
                                )
                            )
                        }
                    }) { Text("السماح بالمنبه بملء الشاشة", color = Color(0xFFEDEDED), fontSize = 13.sp) }
                }
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + ctx.packageName)
                            )
                        )
                    }
                }) { Text("استثناء التطبيق من توفير البطارية", color = Color(0xFFEDEDED), fontSize = 13.sp) }
                if (alarmStatus.isNotBlank()) {
                    Text(alarmStatus, color = Color(0xFFB0B0B0), fontSize = 12.sp)
                }
            }
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = Color(0xFF2A2A2A))
            Spacer(Modifier.height(12.dp))
            Text(
                "الإصدار $versionName",
                color = Color(0xFFB0B0B0),
                fontSize = 13.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "تطوير star syria",
                color = Color(0xFFEDEDED),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "starsyria2500@gmail.com",
                color = Color(0xFFEDEDED),
                fontSize = 13.sp,
                modifier = Modifier.clickable {
                    runCatching { uriHandler.openUri("mailto:starsyria2500@gmail.com") }
                }
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
