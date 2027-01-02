package com.lion.ai.ui
import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.material.icons.filled.VolumeUp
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
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.lion.ai.agent.ImageIntent
import com.lion.ai.ArenaActivity
import com.lion.ai.Contact
import com.lion.ai.Message
import com.lion.ai.agent.ActionDetector
import com.lion.ai.agent.ActionKind
import com.lion.ai.agent.ActionResolver
import com.lion.ai.agent.ActionRunner
import com.lion.ai.agent.ActiveChat
import com.lion.ai.agent.AgentAsk
import com.lion.ai.agent.AgentGate
import com.lion.ai.agent.Orchestrator
import com.lion.ai.agent.AgentInterrupt
import com.lion.ai.agent.AutoResume
import com.lion.ai.agent.AgentSessions
import com.lion.ai.agent.AlarmIntents
import com.lion.ai.agent.AnswerAttempt
import com.lion.ai.agent.AnswerMode
import com.lion.ai.agent.CentralBrain
import com.lion.ai.agent.Channel
import com.lion.ai.agent.ChatMode
import com.lion.ai.agent.ContactMatcher
import com.lion.ai.agent.ContextProfiles
import com.lion.ai.agent.ContextStore
import com.lion.ai.agent.DevTask
import com.lion.ai.agent.FiredTracker
import com.lion.ai.agent.HandoffBuilder
import com.lion.ai.agent.IntentSense
import com.lion.ai.agent.LastRoute
import com.lion.ai.agent.LiveStream
import com.lion.ai.agent.ModeGuard
import com.lion.ai.agent.OperationsRoom
import com.lion.ai.agent.ParsedAction
import com.lion.ai.agent.PendingAction
import com.lion.ai.agent.PermissionStore
import com.lion.ai.agent.VoiceCallAgent
import com.lion.ai.agent.ProjectContext
import com.lion.ai.agent.ProviderStick
import com.lion.ai.agent.QuickReply
import com.lion.ai.agent.ToolsStatusReply
import com.lion.ai.agent.QuotaGuard
import com.lion.ai.agent.Recipient
import com.lion.ai.agent.RepeatFmt
import com.lion.ai.agent.Route
import com.lion.ai.agent.RoutePolicy
import com.lion.ai.agent.ScheduledItem
import com.lion.ai.agent.Scheduler
import com.lion.ai.agent.SmartRouter
import com.lion.ai.agent.SmsSender
import com.lion.ai.agent.TaskKind
import com.lion.ai.agent.TextNorm
import com.lion.ai.agent.TimeFmt
import com.lion.ai.agent.ToolAgent
import com.lion.ai.agent.ToolMarkup
import com.lion.ai.agent.UnderstandingEcho
import com.lion.ai.agent.UserIntent
import com.lion.ai.agent.WriteIntent
import com.lion.ai.agent.toRecipient
import com.lion.ai.connectors.ConnectorAuth
import com.lion.ai.connectors.Connectors
import com.lion.ai.core.AnswerGuard
import com.lion.ai.core.Consensus
import com.lion.ai.core.ContextBuilder
import com.lion.ai.core.LionLearn
import com.lion.ai.data.Attachment
import com.lion.ai.media.MediaLibrary
import com.lion.ai.media.MediaPaths
import com.lion.ai.media.MediaPlayback
import com.lion.ai.media.MediaStore
import com.lion.ai.data.Attachments
import com.lion.ai.data.ChatMeta
import com.lion.ai.data.ChatRepository
import com.lion.ai.data.CheckpointStore
import com.lion.ai.data.ContextHolder
import com.lion.ai.data.FileDelivery
import com.lion.ai.data.ImageAttachment
import com.lion.ai.data.SecurePrefs
import com.lion.ai.loadContactsFromDevice
import com.lion.ai.providers.ChatTurn
import com.lion.ai.providers.LLM_CAREFUL_PROMPT
import com.lion.ai.providers.LLM_CONSENSUS_PROMPT
import com.lion.ai.providers.LLM_DEV_PROMPT
import com.lion.ai.providers.LLM_FACT_PROMPT
import com.lion.ai.providers.LLM_FAST_PROMPT
import com.lion.ai.providers.LLM_GROUNDED_RULES
import com.lion.ai.providers.LLM_LENGTH_LONG
import com.lion.ai.providers.LLM_LENGTH_SHORT
import com.lion.ai.providers.LLM_SYSTEM_PROMPT
import com.lion.ai.providers.LLM_VERIFY_PROMPT
import com.lion.ai.providers.LlmClient
import com.lion.ai.providers.LocalAIProxy
import com.lion.ai.providers.ModelCatalog
import com.lion.ai.providers.ProviderGroup
import com.lion.ai.providers.ProviderRemoval
import com.lion.ai.providers.providerEnabled
import com.lion.ai.providers.providerInfo
import com.lion.ai.tools.AiTools
import com.lion.ai.tools.ImageEditorScreen
import com.lion.ai.tools.ImageToText
import com.lion.ai.tools.LocalRag
import com.lion.ai.tools.ServerRegistry
import com.lion.ai.tools.ToolContext
import com.lion.ai.tools.ToolGroup
import com.lion.ai.web.SearchPaths
import com.lion.ai.web.WebChatRuntime
import com.lion.ai.web.WebGateway
import com.lion.ai.tools.McpClient
import com.lion.ai.tools.McpGrounding
import com.lion.ai.tools.McpToolIndex
import com.lion.ai.web.WebGrounding
import com.lion.ai.web.WebMirrorFilter
import com.lion.ai.web.WebSessionMirror
import com.lion.ai.web.WebSessionTransport
import com.lion.ai.web.WebSource
import com.lion.ai.web.WebStatusDot
import com.lion.ai.web.WebToolBridge
import com.lion.ai.web.supportsAppChat

/**
 * سجل المحادثة المرسل للمزود عبر [ContextBuilder]: ملخص متدحرج للقديم + نافذة منزلقة للحديث،
 * مع حذف وسوم التفكير. الملخص يُحفظ لكل محادثة فيُشاركه أي مزود يكمل العمل.
 */
private fun contextHistory(messages: List<Message>, prefs: android.content.SharedPreferences, chatId: String): List<ChatTurn> {
    val turns = messages
        .filter { it.isUser || !LlmClient.isErrorReply(it.text) }
        .map { ChatTurn(if (it.isUser) "user" else "assistant", it.text) }
    val key = "ctxsum_$chatId"
    val built = ContextBuilder.build(turns, ContextBuilder.State.parse(prefs.getString(key, null)))
    runCatching {
        val stored = prefs.getString(key, null)
        val fresh = built.state?.toJson()
        if (fresh != stored) {
            prefs.edit().apply { if (fresh == null) remove(key) else putString(key, fresh) }.apply()
        }
    }
    return built.turns
}

/** أمر تنفيذي صريح (قراءة/تعديل/بناء/رفع...) يحتاج أدوات حتماً. */
private val ACTION_REQUEST = Regex(
    "(اقرأ\\s+الملف|افحص\\s+(الملف|المشروع)|حلل\\s+(الملف|المشروع)|راجع\\s+(الملف|المشروع)|" +
        "عدّل|عدل|أصلح|اصلح|نفّذ|نفذ|شغّل|شغل|ثبّت|ثبت|احذف|اكتب\\s+الملف|أنشئ|انشئ|ابنِ|ارفع|ادفع|اضغط|فك\\s+ضغط|انسخ|انقل|احفظ|اقرأ|افحص|حلل|" +
        "commit|push|build|install|execute|read\\s+file|write\\s+file)"
)

/** إشارة إلى مشروع/خطأ/مسار فعلي: الجواب الصحيح يحتاج قراءة الواقع لا التخمين (ملف أو كود وحدهما لا تكفي). */
private val PROJECT_REFERENCE = Regex(
    "(مشروع|مستودع|ريبو|خطأ|أخطاء|اخطاء|فشل|فشلت|بناء|سجل|لوج|workflow|build|error|log|stack|exception|repo|github|gradle|apk|commit|" +
        "\\.(?:kt|kts|java|py|js|ts|tsx|json|xml|ya?ml|md|gradle|sh)\\b|[\\w-]+/[\\w./-]+)"
)

/** إشارات صريحة إلى مستودع أو ملف مشروع في الدردشة العامة (أضيق من PROJECT_REFERENCE كي لا تُفتح الأدوات للكلام العادي). */
private val GENERAL_REPO_REFERENCE = Regex(
    "(مستودع|ريبو|repo\\b|repository|github|غيت\\s?هاب|جيت\\s?هاب|readme|" +
        "\\.(?:kt|kts|java|py|js|ts|tsx|json|xml|ya?ml|md|gradle|sh)\\b)"
)

/**
 * التنفيذ الإجباري (دفع النموذج لاستدعاء أداة): في «المطوّر» لا يُفرض على كل رسالة،
 * بل على الأوامر التنفيذية ومهام التطوير والاستئناف فقط؛ أسئلة المشروع تستخدم الأدوات عند الحاجة بلا إجبار.
 * عند تمرير prompt = null يبقى السلوك القديم (إجبار دائم في المطوّر).
 */
internal fun shouldForceExecution(chatMode: ChatMode, kind: TaskKind, hasWork: Boolean, prompt: String? = null): Boolean {
    // سؤال القدرة/الاستفسار («هل تستطيع تنفيذها؟ اجب بنعم») لا يُفرض عليه استدعاء أداة حتى مع مهمة
    // مفتوحة: جوابه كلمة، والإجبار يدفعه لتشغيل أدوات التطوير لسؤال استفساري. التنفيذ يأتي بأمر لاحق.
    if (prompt != null && UserIntent.classify(prompt.trim().lowercase()) == UserIntent.Kind.CAPABILITY) return false
    if (prompt != null && UserIntent.isConversationMeta(prompt)) return false
    // سؤال التعليل الموجّه للمزوّد نفسه («لماذا لم تستطع قراءة الملفات؟») يُجاب شرحاً مباشراً:
    // لا إجبار على استدعاء أداة حتى مع مهمة/جلسة عمل مفتوحة، فلا يبدأ التنفيذ قبل أن يُجاب السؤال.
    if (prompt != null && AgentGate.isSelfDirectedWhyQuestion(prompt.trim().lowercase())) return false
    if (kind == TaskKind.DEV || hasWork) return true
    if (chatMode != ChatMode.CODE) return false
    return prompt == null || ACTION_REQUEST.containsMatchIn(prompt.trim().lowercase()) ||
        AgentGate.isWorkCommand(prompt, chatMode) || IntentSense.strongSignal(prompt, chatMode)
}

/**
 * يقرر هل تُفتح دورة الأدوات. الأمر التنفيذي والاستئناف يفتحانها دائماً.
 * في «المطوّر» تُفتح أيضاً لأي سؤال يشير إلى مشروع/ملف/خطأ فعلي (يقرأ الواقع قبل أن يجيب).
 */
internal fun hasProjectReference(text: String, chatMode: ChatMode): Boolean =
    (chatMode == ChatMode.CODE && PROJECT_REFERENCE.containsMatchIn(text)) ||
        (chatMode == ChatMode.GENERAL && GENERAL_REPO_REFERENCE.containsMatchIn(text)) ||
        text.contains("github.com/")

internal fun shouldUseAgentForPrompt(prompt: String, hasWork: Boolean, chatMode: ChatMode = ChatMode.GENERAL): Boolean =
    AgentGate.shouldUseAgent(prompt, hasWork, chatMode)

private val PROVIDER_APOLOGY_RE = Regex(
    "(لا أملك وصول|لا يمكنني الوصول إلى الإنترنت|لا يتوفر لدي إنترنت|لا أستطيع تصفح|" +
        "لا تتوفر لدي أدوات|ليس لدي أدوات|لا أستطيع استخدام الأدوات|" +
        "don't have access to the internet|cannot access the internet|no internet access|" +
        "don't have access to tools|cannot browse|real-time information)",
    RegexOption.IGNORE_CASE
)

internal fun isProviderToolOrNetApology(answer: String): Boolean =
    answer.isNotBlank() && PROVIDER_APOLOGY_RE.containsMatchIn(answer)

/**
 * حاوية معالج الأدوار الملتقطة من صفحات الويب.
 * ليست Compose State عمداً: إسناد المعالج يحدث داخل التركيب، ولو كان State لأعاد التركيب بلا نهاية.
 */
internal class CapturedSink {
    var handler: ((chatId: String, provider: String, role: String, text: String) -> Unit)? = null
}


/**
 * LION-PREFLIGHT-BUDGET: مراحل التأريض (مواقع، MCP، أخبار، وسائط) كانت تُنتظر بالتسلسل بلا سقف كلي،
 * فيتأخر وصول السؤال للمزود دقائق إن تعطل موقع أو خادم. الآن لكل مرحلة سقف؛ وما لم يكتمل يُهمَل
 * (يُترك يُكمل في الخلفية دون أن يعطّل الرد) ويُستخدم الافتراضي. استعملنا async + await لأن الشبكة
 * الحاجبة لا تتجاوب مع إلغاء الكوروتين المباشر.
 */
private suspend fun <T> budgetedIo(ms: Long, default: T, block: suspend () -> T): T {
    val task = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + kotlinx.coroutines.SupervisorJob()).async {
        runCatching { block() }.getOrDefault(default)
    }
    return withTimeoutOrNull(ms) { task.await() } ?: default.also { task.cancel() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LionApp() {
    val context = LocalContext.current
    ContextHolder.install(context)
    val prefs = remember { SecurePrefs.get(context) }
    val scope = rememberCoroutineScope()
    // جلب مصادر التعلّم مرة كل 24 ساعة في الخلفية (إن كان التعلّم التلقائي مفعّلاً).
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { LionLearn.autoIngest(prefs) } }
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val listState = rememberLazyListState()

    var showSettings by remember { mutableStateOf(false) }
    var showGitHub by remember { mutableStateOf(false) }
    var showDevTools by remember { mutableStateOf(false) }
    var showConnectors by remember { mutableStateOf(false) }
    // الموصل الذي فُتح من القائمة المنسدلة: تفتح صفحة الربط الخاصة به مباشرة.
    var connectorFocus by remember { mutableStateOf<String?>(null) }
    var showContacts by remember { mutableStateOf(false) }
    var showScheduled by remember { mutableStateOf(false) }
    var showArchive by remember { mutableStateOf(false) }
    var messages by remember { mutableStateOf(listOf<Message>()) }
    // LION-INPUT-PERF: الحالة مؤجلة القراءة (MutableState) فتُحدّث كل ضغطة/حرف صندوق الكتابة
    // فقط بدل إعادة تركيب شاشة المحادثة كاملة — هذا هو سبب «زر/سهم الإدخال البطيء الذي يحتاج
    // ضغطات متعددة»: الكل يعيد التركيب مع كل ضغطة فتُفقد اللمسات في سقوط الإطارات.
    val inputState = remember { mutableStateOf("") }
    var input by inputState
    // ملاحظة مقاطعة تنتظر انتهاء توقف الوكيل لتُرسل بعده في المحادثة نفسها.
    var queuedAfterRun by remember { mutableStateOf<String?>(null) }
    var suppressUserBubble by remember { mutableStateOf(false) }
    val autoResumes = remember { mutableStateMapOf<String, Int>() }
    /** الرد الذي يستكمل المستخدم سياقه عبر زر "رد على هذا الرد". */
    var replyingTo by remember { mutableStateOf<Message?>(null) }
    val loadingChats = remember { mutableStateMapOf<String, Boolean>() }
    val toolStatus = remember { mutableStateMapOf<String, String>() }
    // هل الدور الجاري عمل تنفيذي بأدوات؟ ومتى بدأ؟ (الدردشة المباشرة لا تعرض مسار عمل ولا خطوات سابقة).
    val agentTurns = remember { mutableStateMapOf<String, Boolean>() }
    val turnStartedAt = remember { HashMap<String, Long>() }
    // سجل عمل الوكيل وحدث الصفحة الأخير يُدمجان معاً: حدث الصفحة لا يمحو سلسلة العمل (قراءة ← فحص ← متابعة ← بناء).
    val agentProgress = remember { HashMap<String, String>() }
    val pageEvents = remember { HashMap<String, String>() }
    fun composeProgress(id: String): String {
        val log = agentProgress[id].orEmpty()
        val event = pageEvents[id].orEmpty().trim()
        return if (event.isBlank()) log else if (log.isBlank()) event else "$log\n$event"
    }
    /** الرد الجزئي القادم من صفحة الويب لكل محادثة (بث حي). */
    val livePartial = remember { mutableStateMapOf<String, String>() }
    var currentChat by remember { mutableStateOf(prefs.getString("last_chat", "default") ?: "default") }
    var currentMode by remember { mutableStateOf(ChatRepository.modeOf(prefs, currentChat)) }
        var showModePicker by remember { mutableStateOf(false) }
    var promotionRequest by remember { mutableStateOf<String?>(null) }
    var chatMetas by remember { mutableStateOf(listOf<ChatMeta>()) }
    var scheduledItems by remember { mutableStateOf(listOf<ScheduledItem>()) }
    var renameTarget by remember { mutableStateOf<ChatMeta?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ChatMeta?>(null) }
    var showDeleteAll by remember { mutableStateOf(false) }
    var autoSendTrigger by remember { mutableStateOf(0) }
    var autoRoute by remember { mutableStateOf(prefs.getBoolean("auto_route", true)) }
    var editorInstruction by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var editorImage by remember { mutableStateOf<ImageAttachment?>(null) }
    var editAfterPick by remember { mutableStateOf(false) }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var autoSpeak by remember { mutableStateOf(prefs.getBoolean("auto_speak", false)) }
    /** خادم الذكاء الاصطناعي المحلي (Proxy) يعمل على 127.0.0.1 داخل التطبيق. */
    var localProxyUrl by remember { mutableStateOf("") }
    var localProxyStarted by remember { mutableStateOf(false) }
    var attachment by remember { mutableStateOf<Attachment?>(null) }
    var imageAttachment by remember { mutableStateOf<ImageAttachment?>(null) }
    // مرفقات وسائط قابلة للتشغيل داخل الدردشة (صوت/فيديو): مساراتها في مساحة العمل،
    // وتُدرج كعلامات [[MEDIA:]] في فقاعة المستخدم فتُشغَّل بضغطة بدل «📎 اسم ملف» جامد.
    var attachedMedia by remember { mutableStateOf<List<String>>(emptyList()) }

    // الخادم المحلي أداة توجيه اختيارية، لا يبدأ ولا يفرض نفسه على المزود المباشر.
    LaunchedEffect(Unit) {
        val wanted = RoutePolicy.channelEnabled(prefs, Channel.LOCAL) ||
            prefs.getString("provider", "") == RoutePolicy.LOCAL_PROXY
        if (wanted) {
            val p = withContext(Dispatchers.IO) { LocalAIProxy.start(context, prefs) }
            if (p > 0) {
                localProxyUrl = "http://127.0.0.1:$p/v1/chat/completions"
                localProxyStarted = true
            }
        }
    }
    var contacts by remember { mutableStateOf(listOf<Contact>()) }
    // صفحة الوسائط تُستعمل فقط للرسالة التي يفعّل لها المستخدم هذا الخيار.
    var useMediaPage by remember { mutableStateOf(false) }
    var selectedProvider by remember {
        mutableStateOf(ProviderRemoval.resolve(prefs.getString("provider", "gemini") ?: "gemini"))
    }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                "provider", "auto_route" -> {
                    selectedProvider = ProviderRemoval.resolve(prefs.getString("provider", "gemini") ?: "gemini")
                    autoRoute = prefs.getBoolean("auto_route", true)
                }
                "web_session_event" -> {
                    val id = prefs.getString("web_session_event_chat", "").orEmpty()
                    if (loadingChats[id] == true) {
                        pageEvents[id] = prefs.getString("web_session_event", "").orEmpty()
                        toolStatus[id] = composeProgress(id)
                    }
                }
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
            // حاوية تُعرَّف قبل المستمع لأن saveCurrent() تُعرَّف لاحقاً في هذا التركيب،
    // وهي ليست Compose State كي لا يُطلق الإسناد إعادة تركيب لا نهائية.
    val capturedSink = remember { CapturedSink() }
    // بث حي من صفحات الويب: النص يصل كاملاً ولحظياً إلى الشات بدل بطاقة تقدّم مقتطعة.
    DisposableEffect(Unit) {
        val mirror = object : WebSessionMirror.Listener {
            override fun onOutbound(chatId: String, provider: String, fullText: String) {
                if (loadingChats[chatId] == true)
                    toolStatus[chatId] = providerInfo(provider).shortName + " • أُرسل إلى الصفحة (" + fullText.length + " حرفاً)"
            }
            override fun onPartial(chatId: String, provider: String, fullText: String) {
                if (loadingChats[chatId] == true) livePartial[chatId] = ToolMarkup.strip(fullText)
            }
            override fun onStage(chatId: String, provider: String, note: String) {
                if (loadingChats[chatId] == true) toolStatus[chatId] = note
            }
                                    override fun onCapturedTurn(chatId: String, provider: String, role: String, text: String) {
                capturedSink.handler?.invoke(chatId, provider, role, text)
            }
        }
        WebSessionMirror.attach(mirror)
        onDispose { WebSessionMirror.detach(mirror) }
    }
    // بث حي لردود مزودات API: النص يظهر تدريجياً في فقاعة مباشرة بدل انتظار الرد كاملاً.
    DisposableEffect(Unit) {
        LiveStream.enabled = prefs.getBoolean("stream_replies", true)
        LiveStream.sink = { chatId, text ->
            if (loadingChats[chatId] == true) livePartial[chatId] = ToolMarkup.strip(text)
        }
        onDispose { LiveStream.sink = null }
    }
    var tabs by remember {
        mutableStateOf(
            TabsStore.load(prefs).map { tab ->
                if (providerInfo(tab.provider).supportsAppChat) tab
                else tab.copy(provider = "gemini", autoRoute = true)
            }
        )
    }
    var activeTabId by remember { mutableStateOf(TabsStore.loadActive(prefs)) }
    val tabDrafts = remember { mutableStateMapOf<String, String>() }
    val tabAttachments = remember { mutableStateMapOf<String, Attachment?>() }
    val tabImages = remember { mutableStateMapOf<String, ImageAttachment?>() }
    var showModelSheet by remember { mutableStateOf(false) }
    val modelSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showWebSheet by remember { mutableStateOf(false) }
    val webSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showMediaSheet by remember { mutableStateOf(false) }
    var showMediaLibrary by remember { mutableStateOf(false) }
    var showCommsLog by remember { mutableStateOf(false) }
    var showCommsSetup by remember { mutableStateOf(false) }
    var sims by remember { mutableStateOf(listOf<com.lion.ai.agent.SimCard>()) }
    // صفحات استوديو الوسائط داخل المحادثة (نافذة فوق الدردشة) — لا نشاط متصفّح منفصل.
    var webOverlayUrl by remember { mutableStateOf<String?>(null) }
    // الشاشة الموحّدة (تلفزيون): تُفتح من بطاقة في الدردشة أو المكتبة أو ورقة الوسائط.
    var mediaRequest by remember { mutableStateOf<MediaRequest?>(null) }
    val mediaScope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        MediaScreenHost.attach(
            open = { request -> mediaRequest = request },
            openLibrary = { showMediaLibrary = true }
        )
        onDispose { MediaScreenHost.detach() }
    }
    val mediaSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val mediaLibrarySheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var hubCategory by remember { mutableStateOf<HubCategory?>(null) }
    val hubSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var gatewayMode by remember { mutableStateOf(WebGateway.load(prefs).mode) }
    var gatewayEnabled by remember { mutableStateOf(providerEnabled(prefs, WebGateway.ENABLED_ID)) }
    val chatJobs = remember { hashMapOf<String, Job>() }

    // علامات التبويب: نضمن وجود علامة نشطة واحدة على الأقل عند الإقلاع
    if (tabs.isEmpty()) {
        tabs = listOf(
            ChatTab(
                id = TabsStore.newId(),
                name = "محادثة 1",
                chatId = currentChat,
                provider = if (providerInfo(selectedProvider).supportsAppChat) selectedProvider else "gemini",
                autoRoute = autoRoute
            )
        )
        activeTabId = tabs.first().id
        TabsStore.save(prefs, tabs)
        TabsStore.saveActive(prefs, activeTabId)
    }
    if (tabs.none { it.id == activeTabId }) {
        activeTabId = tabs.first().id
        TabsStore.saveActive(prefs, activeTabId)
    }
    val activeTab = tabs.first { it.id == activeTabId }

    fun refreshChats() {
        chatMetas = ChatRepository.all(prefs)
    }

                fun saveCurrent() {
        ChatRepository.save(prefs, currentChat, messages)
        refreshChats()
    }

    // أدوار صفحة الويب (بما فيها ما يكتبه المستخدم داخل الصفحة بنفسه) تظهر في الشات فوراً.
    // الفلتر في المضيف يمنع عكس ما أرسله التطبيق، فلا تتكرر الرسالة ولا تنشأ حلقة.
            capturedSink.handler = { chatId, provider, role, text ->
        // بروتوكول الأدوات ملك حلقة الوكيل، ولا يدخل سجل المحادثة (يفسد السياق والأدوات).
        if (chatId == currentChat && text.isNotBlank() && !WebMirrorFilter.isProtocol(text)) {
            val isUser = role == "user"
            val norm = text.trim()
            // لا تكرار أمام أي من آخر الرسائل (لا آخر رسالة فقط).
            val already = messages.takeLast(8).any { it.text.trim() == norm && it.isUser == isUser }
            if (!already) {
                messages = messages + Message(
                    text = text,
                    isUser = isUser,
                    via = providerInfo(provider).shortName
                )
                saveCurrent()
            }
        } else if (chatId.isNotBlank() && chatId != currentChat && text.isNotBlank() &&
            !WebMirrorFilter.isProtocol(text)
        ) {
            // المستخدم بدّل علامة التبويب أثناء الرد: كان الحدث يُسقَط فيضيع الرد الكامل. نحفظه في محادثته.
            val isUser = role == "user"
            val norm = text.trim()
            val stored = ChatRepository.load(prefs, chatId)
            if (stored.takeLast(8).none { it.text.trim() == norm && it.isUser == isUser }) {
                ChatRepository.save(
                    prefs, chatId,
                    stored + Message(text = text, isUser = isUser, via = providerInfo(provider).shortName)
                )
                refreshChats()
            }
        }
    }

    LaunchedEffect(selectedProvider) {
        if (com.lion.ai.web.MediaPages.isMediaPage(selectedProvider)) {
            com.lion.ai.web.MediaPages.setActive(prefs, selectedProvider)
            prefs.edit().putString("provider", "gemini").apply()
            selectedProvider = "gemini"
        }
    }

    fun syncActiveTab() {
        val tab = tabs.firstOrNull { it.id == activeTabId } ?: return
        val provider = if (providerInfo(selectedProvider).supportsAppChat) selectedProvider else tab.provider
        val updated = tab.copy(provider = provider, autoRoute = autoRoute)
        tabs = tabs.map { if (it.id == updated.id) updated else it }
        TabsStore.save(prefs, tabs)
    }

    fun stashStateFor(tabId: String) {
        tabDrafts[tabId] = input
        tabAttachments[tabId] = attachment
        tabImages[tabId] = imageAttachment
    }

    fun restoreStateFor(tabId: String) {
        input = tabDrafts[tabId] ?: ""
        attachment = tabAttachments[tabId]
        imageAttachment = tabImages[tabId]
    }

    fun switchTab(tabId: String) {
        if (tabId == activeTabId) return
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        stashStateFor(activeTabId)
        activeTabId = tabId
        TabsStore.saveActive(prefs, tabId)
        val provider = ProviderRemoval.resolve(if (providerInfo(tab.provider).supportsAppChat) tab.provider else "gemini")
        selectedProvider = provider
        autoRoute = tab.autoRoute
        prefs.edit().putString("provider", provider).putBoolean("auto_route", tab.autoRoute).apply()
        messages = ChatRepository.load(prefs, tab.chatId)
        currentChat = tab.chatId
        currentMode = ChatRepository.modeOf(prefs, tab.chatId)
        restoreStateFor(tabId)
        prefs.edit().putString("last_chat", tab.chatId).apply()
    }

    fun addTab() {
        if (tabs.size >= TabsStore.MAX_TABS) return
        val chatId = ChatRepository.newId()
        val provider = if (providerInfo(selectedProvider).supportsAppChat) selectedProvider else "gemini"
        val tab = ChatTab(
            id = TabsStore.newId(),
            name = if (autoRoute) "تلقائي" else providerInfo(provider).shortName,
            chatId = chatId,
            provider = provider,
            autoRoute = autoRoute
        )
        stashStateFor(activeTabId)
        tabs = tabs + tab
        activeTabId = tab.id
        TabsStore.save(prefs, tabs)
        TabsStore.saveActive(prefs, tab.id)
        messages = emptyList()
        currentChat = chatId
        currentMode = ContextStore.defaultMode(prefs)
        ContextStore.write(prefs, chatId, currentMode)
        input = ""
        attachment = null
        imageAttachment = null
        prefs.edit().putString("last_chat", chatId).apply()
    }

    fun closeTab(tabId: String) {
        if (tabs.size <= 1) return
        val index = tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return
        tabs = tabs.filterNot { it.id == tabId }
        tabDrafts.remove(tabId)
        tabAttachments.remove(tabId)
        tabImages.remove(tabId)
        TabsStore.save(prefs, tabs)
        if (activeTabId == tabId) {
            val target = tabs.getOrNull(index.coerceAtMost(tabs.size - 1)) ?: tabs.first()
            activeTabId = target.id
            TabsStore.saveActive(prefs, target.id)
            val provider = ProviderRemoval.resolve(if (providerInfo(target.provider).supportsAppChat) target.provider else "gemini")
            selectedProvider = provider
            autoRoute = target.autoRoute
            prefs.edit().putString("provider", provider).putBoolean("auto_route", target.autoRoute).apply()
            messages = ChatRepository.load(prefs, target.chatId)
            currentChat = target.chatId
            currentMode = ChatRepository.modeOf(prefs, target.chatId)
            restoreStateFor(target.id)
            prefs.edit().putString("last_chat", target.chatId).apply()
        }
    }

    fun detachChatFromTabs(chatId: String) {
        if (tabs.none { it.chatId == chatId }) return
        if (tabs.all { it.chatId == chatId }) {
            // كل العلامات كانت على هذه المحادثة: نربطها بالمحادثة الحالية الجديدة
            tabs = tabs.map { it.copy(chatId = currentChat) }
            TabsStore.save(prefs, tabs)
        } else {
            tabs.filter { it.chatId == chatId }.forEach { closeTab(it.id) }
        }
    }

    fun openChat(id: String) {
        messages = ChatRepository.load(prefs, id)
        currentChat = id
        currentMode = ChatRepository.modeOf(prefs, id)
        input = ""
        attachment = null
        imageAttachment = null
        prefs.edit().putString("last_chat", id).apply()
        val tab = tabs.firstOrNull { it.id == activeTabId }
        if (tab != null) {
            if (tab.chatId != id) {
                tabs = tabs.map { if (it.id == tab.id) it.copy(chatId = id) else it }
                TabsStore.save(prefs, tabs)
            }
            // نزامن مزود العلامة مع شاشة المحادثة حتى لا تظهر واجهة مزود ويُنفَّذ طلب مزود آخر.
            val provider = ProviderRemoval.resolve(if (providerInfo(tab.provider).supportsAppChat) tab.provider else "gemini")
            selectedProvider = provider
            autoRoute = tab.autoRoute
            prefs.edit().putString("provider", provider).putBoolean("auto_route", tab.autoRoute).apply()
        }
    }

    fun startNewChat(mode: ChatMode = ContextStore.defaultMode(prefs)) {
        val id = ChatRepository.newId()
        messages = emptyList()
        currentChat = id
        currentMode = mode
        ContextStore.write(prefs, id, mode)
        input = ""
        attachment = null
        imageAttachment = null
        prefs.edit().putString("last_chat", id).apply()
        val tab = tabs.firstOrNull { it.id == activeTabId }
        if (tab != null && tab.chatId != id) {
            tabs = tabs.map { if (it.id == tab.id) it.copy(chatId = id) else it }
            TabsStore.save(prefs, tabs)
        }
    }

    /** تبديل الوضع داخل المحادثة نفسها دون محادثة جديدة؛ runChat يقرأ الوضع من ChatRepository.modeOf. */
    fun chooseMode(selected: ChatMode) {
        if (selected == currentMode) return
        ChatRepository.setMode(prefs, currentChat, selected)
        currentMode = selected
        refreshChats()
    }

    fun appendToChat(chatId: String, message: Message) {
        // حارس أخير ضد تكرار الرد نفسه (مثلاً إن عكسته الصفحة قبل أن يضيفه التطبيق).
        val tail = if (chatId == currentChat) messages.lastOrNull()
            else ChatRepository.load(prefs, chatId).lastOrNull()
        if (tail != null && !tail.isUser && !message.isUser &&
            tail.text.trim().isNotEmpty() && tail.text.trim() == message.text.trim()
        ) return
        if (chatId == currentChat) {
            messages = messages + message
            saveCurrent()
        } else {
            ChatRepository.save(prefs, chatId, ChatRepository.load(prefs, chatId) + message)
            refreshChats()
        }
    }

    /** يستبدل رداً قديماً بنتيجة إعادة التوليد في نفس الموضع. */
    fun replaceInChat(chatId: String, index: Int, message: Message): Boolean {
        if (chatId == currentChat) {
            if (index !in messages.indices || messages[index].isUser) return false
            messages = messages.toMutableList().also { it[index] = message }
            saveCurrent()
            return true
        }
        val list = ChatRepository.load(prefs, chatId).toMutableList()
        if (index !in list.indices || list[index].isUser) return false
        list[index] = message
        ChatRepository.save(prefs, chatId, list)
        refreshChats()
        return true
    }

    fun keyOf(provider: String): String = prefs.getString("api_key_$provider", "") ?: ""

    fun accountId(): String = prefs.getString("cf_account_id", "") ?: ""

    /**
     * الوضع التلقائي: العقل المركزي يرتّب المسارات المتاحة.
     * الوضع اليدوي: مزود المستخدم أولاً ودون تبديل تلقائي، إلا إذا فعّل «مساعدة العقل المركزي».
     */
    fun planFor(
        kind: TaskKind,
        mode: AnswerMode? = null,
        chatMode: ChatMode = ChatMode.GENERAL
    ): List<Route> =
        RoutePolicy.appPlan(prefs, kind, mode ?: AnswerMode.read(prefs), chatMode = chatMode)

    /** طول الرد المختار من الإعدادات، يُضاف إلى تعليمات النظام. */
    fun answerLengthSuffix(): String = when (prefs.getString("answer_length", "normal")) {
        "short" -> LLM_LENGTH_SHORT
        "long" -> LLM_LENGTH_LONG
        else -> ""
    }

    fun generateTitle(chatId: String, force: Boolean) {
        if (!force && !prefs.getBoolean("smart_titles", true)) return
        val meta = ChatRepository.get(prefs, chatId) ?: return
        if (meta.titleSource == "user") return
        if (!force && meta.titleSource == "ai") return
        val list = ChatRepository.load(prefs, chatId)
        val firstUser = list.firstOrNull { it.isUser }?.text ?: return
        val firstReply = list.firstOrNull { !it.isUser && !LlmClient.isErrorReply(it.text) }?.text ?: return
        val route = planFor(TaskKind.FAST).firstOrNull() ?: return
        val apiKey = keyOf(route.provider)
        val account = accountId()
        scope.launch {
            val title = withContext(Dispatchers.IO) {
                LlmClient.generateTitle(firstUser, firstReply, apiKey, route.provider, route.model, account)
            }
            if (!title.isNullOrBlank()) {
                ChatRepository.setAiTitle(prefs, chatId, title)
                refreshChats()
            }
        }
    }

    fun toast(message: String) =
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()

    fun sendText(subject: String, text: String, chooserTitle: String) {
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(send, chooserTitle))
        }.onFailure { toast("تعذّرت المشاركة: ${it.message ?: it.javaClass.simpleName}") }
    }

    fun shareChat(meta: ChatMeta) {
        val body = buildString {
            ChatRepository.load(prefs, meta.id).forEach {
                val t = WebToolBridge.redact(ToolMarkup.strip(FileDelivery.strip(it.text)))
                if (t.isNotBlank()) append(if (it.isUser) "👤 " else "🦁 ").append(t).append("\n\n")
            }
        }
        // حد آمن لحمولة Intent؛ نحذف الأقدم ونُعلم بذلك بدل فشل صامت.
        val cap = 120_000
        val text = meta.title + "\n\n" + if (body.length > cap) "(اقتُطعت الرسائل الأقدم لضيق الحجم)\n\n" + body.takeLast(cap) else body
        sendText(meta.title, text, "مشاركة المحادثة")
    }

    fun handoffText(meta: ChatMeta): String {
        val messages = ChatRepository.load(prefs, meta.id).map { it.isUser to it.text }
        val block = runCatching { AgentSessions.of(prefs, meta.id).contextBlock(6_000) }.getOrDefault("")
        val now = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
        return HandoffBuilder.build(meta.title, messages, block, now)
    }

    /** ملخص ترحيل: يُنسخ للحافظة ويُشارك، لتلصقه في أي مزود أو صفحة ويب أو تطبيق آخر. */
    fun handoffChat(meta: ChatMeta) {
        val text = handoffText(meta)
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Lion handoff", text))
            toast("نُسخت حزمة الترحيل؛ الصقها في أي مزود أو تطبيق")
        }
        sendText("ترحيل: ${meta.title}", text, "ترحيل المحادثة")
    }

    /** محادثة جديدة تُعبّأ فيها الحزمة جاهزة للإرسال لأي مزود (اختر المزود ثم أرسل). */
    fun continueChat(meta: ChatMeta) {
        val text = handoffText(meta)
        val before = tabs.size
        addTab()
        if (tabs.size == before) {
            toast("وصلت الحد الأقصى للتبويبات؛ أغلق تبويباً ثم أعد المحاولة")
            return
        }
        input = text
        scope.launch { drawerState.close() }
        toast("جاهزة: اختر المزود ثم أرسل لمتابعة المحادثة")
    }

    fun requestContacts() {
        scope.launch {
            contacts = withContext(Dispatchers.IO) { loadContactsFromDevice(context) }
        }
    }

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    var pendingPermissionAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val action = pendingPermissionAction
        pendingPermissionAction = null
        val contactsAllowed = result[Manifest.permission.READ_CONTACTS] == true ||
            hasPermission(Manifest.permission.READ_CONTACTS)
        if (contactsAllowed && action == null) requestContacts()
        action?.invoke()
    }

    /** يطلب الصلاحيات الناقصة فقط، وينفّذ onDone بعد رد النظام (سواء مُنحت أو رُفضت). */
    fun requestPermissions(permissions: List<String>, onDone: (() -> Unit)? = null) {
        val missing = permissions.filterNot { hasPermission(it) }
        if (missing.isEmpty()) {
            onDone?.invoke()
            return
        }
        pendingPermissionAction = onDone
        permLauncher.launch(missing.toTypedArray())
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(listOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    /** جهات الاتصال تُطلب عند فتحها فقط، لا عند إقلاع التطبيق. */
    fun openContacts() {
        if (hasPermission(Manifest.permission.READ_CONTACTS)) {
            requestContacts()
            showContacts = true
            return
        }
        requestPermissions(listOf(Manifest.permission.READ_CONTACTS)) {
            if (hasPermission(Manifest.permission.READ_CONTACTS)) {
                requestContacts()
                showContacts = true
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val text = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!text.isNullOrBlank()) {
            input = text
            // الأمر الصوتي (رسالة/اتصال/تذكير) يُنفّذ مباشرة بعد التعرف عليه
            if (ActionDetector.looksLikeCommand(text)) autoSendTrigger += 1
        }
    }

    // منتقي موحّد في كل المحادثات والأوضاع: عدة ملفات، مع إمكانية إرفاق صورة وملف معاً.
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            scope.launch {
                val savedPaths = mutableListOf<String>()
                val extractedDirs = mutableListOf<String>()
                val saveErrors = mutableListOf<String>()
                // ملفات صوت/فيديو قابلة للتشغيل داخل الدردشة: نحتفظ بمساراتها.
                val mediaPaths = mutableListOf<String>()
                val results = withContext(Dispatchers.IO) {
                    uris.take(12).map { uri ->
                        val save = Attachments.saveToWorkspace(context, uri)
                        save.path?.let { savedPaths.add(it) }
                        save.extractedDir?.let { extractedDirs.add(it) }
                        save.error?.let { saveErrors.add(it) }
                        val ext = save.path?.substringAfterLast('.', "")?.lowercase().orEmpty()
                        if (save.path != null && (ext in com.lion.ai.media.MediaPaths.AUDIO_EXT || ext in com.lion.ai.media.MediaPaths.VIDEO_EXT)) {
                            mediaPaths.add(save.path!!)
                        }
                        val read = Attachments.read(context, uri)
                        // صورة خالصة محفوظة: نربط مسارها بها ليصل إليها أي مزود عبر image_read (الفيديو له video_read).
                        if (read.image != null && read.attachment == null && save.path != null) {
                            read.copy(image = read.image.copy(path = save.path))
                        } else read
                    }
                }
                if (mediaPaths.isNotEmpty()) {
                    attachedMedia = (attachedMedia + mediaPaths).distinct()
                }
                val documents = results.mapNotNull { it.attachment }
                val pickedImages = results.mapNotNull { it.image }
                if (documents.isNotEmpty()) {
                    // إرشاد صريح للمزود: الملفات محفوظة على الجهاز (ومفكوكة إن كانت أرشيفاً)،
                    // فلا يضيع وقتاً في البحث عنها في GitHub ولا يدّعي أنها غير موجودة.
                    val workspaceHint = if (savedPaths.isNotEmpty()) {
                        buildString {
                            append("\n\n[الملفات الأصلية محفوظة في مساحة العمل: ")
                            append(savedPaths.joinToString("، "))
                            if (extractedDirs.isNotEmpty())
                                append(" — ومفكوكة جاهزة للقراءة في: ").append(extractedDirs.joinToString("، "))
                            append(". الملفات على الجهاز محلياً: استخدم file_search/file_read عليها ولا تبحث في GitHub]")
                        }
                    } else ""
                    val added = Attachment(
                        documents.joinToString("، ") { it.name },
                        documents.joinToString("\n\n") { "=== ${it.name} ===\n${it.text}" } + workspaceHint
                    )
                    // الاختيار المتكرر يضيف إلى ما سبق بدل أن يستبدله.
                    attachment = attachment?.let { old -> Attachment(old.name + "، " + added.name, old.text + "\n\n" + added.text) } ?: added
                }
                val pickedImage = if (pickedImages.isNotEmpty())
                    ImageAttachment.merge(listOfNotNull(imageAttachment) + pickedImages) else null
                if (pickedImage != null) imageAttachment = pickedImage
                val errors = results.mapNotNull { it.error } + saveErrors
                if (documents.isEmpty() && pickedImage == null && errors.isEmpty()) {
                    messages = messages + Message("⚠️ تعذر قراءة الملفات المختارة.", false)
                    saveCurrent()
                } else if (errors.isNotEmpty()) {
                    messages = messages + Message(errors.joinToString("\n"), false)
                    saveCurrent()
                }
            }
        }
    }

    val imageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    val read = Attachments.readImage(context, uri)
                    // حفظ نسخة في مساحة العمل: أدوات أي مزود (image_read) تستطيع الوصول إليها بمسارها.
                    val savedPath = if (read.image != null) Attachments.saveToWorkspace(context, uri).path else null
                    if (read.image != null && savedPath != null) {
                        Attachments.ImageResult(read.image.copy(path = savedPath), null)
                    } else read
                }
                if (result.image != null && editAfterPick) {
                    editAfterPick = false
                    editorImage = result.image
                    showEditor = true
                } else if (result.image != null) {
                    imageAttachment = result.image
                } else {
                    editAfterPick = false
                    messages = messages + Message(
                        result.error ?: "⚠️ تعذر قراءة الصورة.",
                        false
                    )
                    saveCurrent()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                runCatching { engine?.language = Locale.forLanguageTag("ar") }
            }
        }
        tts = engine
        onDispose {
            runCatching { engine?.stop() }
            runCatching { engine?.shutdown() }
            if (tts === engine) tts = null
        }
    }

    LaunchedEffect(Unit) {
        LlmClient.reloadOverrides(prefs)
        refreshChats()
        scheduledItems = Scheduler.list(prefs)
        openChat(activeTab.chatId)

        // لا نطلب كل الصلاحيات عند الإقلاع. كل صلاحية تُطلب عند أول استخدام فعلي لها،
        // إلا إذا كان المستخدم منحها سابقاً فنجهّز جهات الاتصال مباشرة.
        if (hasPermission(Manifest.permission.READ_CONTACTS)) requestContacts()
    }

    fun startVoice() {
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(listOf(Manifest.permission.RECORD_AUDIO)) {
                if (hasPermission(Manifest.permission.RECORD_AUDIO)) startVoice()
            }
            return
        }
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA")
            }
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            // أفضل جهد: تعذّر تشغيل التعرف الصوتي لا يستحق إشعار المستخدم
        }
    }

    fun resolveRecipients(query: String): List<Recipient> {
        val q = TextNorm.digits(query).trim()
        if (Regex("^\\+?[0-9][0-9\\s\\-]{4,}$").matches(q)) {
            val n = q.replace(Regex("[\\s\\-]"), "")
            return listOf(Recipient(n, n, if (n.startsWith("+")) n.drop(1) else null))
        }
        val tries = listOfNotNull(
            q,
            if (q.length > 3 && (q.startsWith("ب") || q.startsWith("ل"))) q.substring(1) else null
        )
        for (t in tries) {
            val found = ContactMatcher.find(contacts, t)
            if (found.isNotEmpty()) return found.map { it.toRecipient() }
        }
        return emptyList()
    }

    fun openSmsComposer(phone: String, text: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", phone, null))
                    .putExtra("sms_body", text)
            )
        }
    }

    fun openWhatsApp(waNumber: String, text: String): Boolean = runCatching {
        val uri = Uri.parse(
            "https://wa.me/" + waNumber.filter { it.isDigit() } + "?text=" + Uri.encode(text)
        )
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        true
    }.getOrDefault(false)

    fun startCall(number: String) {
        runCatching {
            val action = if (hasPermission(Manifest.permission.CALL_PHONE)) {
                Intent.ACTION_CALL
            } else {
                Intent.ACTION_DIAL
            }
            context.startActivity(Intent(action, Uri.fromParts("tel", number, null)))
        }
    }

    /** مكالمة آلية: يتصل ثم يقرأ الطلب بصوت عالٍ، ويسجّل النتيجة. */
    fun startVoiceCall(r: Recipient, text: String, hangUp: Boolean, subId: Int = -1): String {
        if (!hasPermission(Manifest.permission.CALL_PHONE)) {
            requestPermissions(listOf(Manifest.permission.CALL_PHONE))
            return "⚠️ اسمح بصلاحية الاتصال ثم أعد المحاولة؛ لم يبدأ اتصال آلي."
        }
        if (!prefs.getBoolean("voice_call_enabled", true)) {
            startCall(r.number)
            return "📞 أتصل بـ ${r.name} (${r.number}). المكالمة الآلية مطفأة من الإعدادات."
        }
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) {
            requestPermissions(listOf(Manifest.permission.READ_PHONE_STATE))
        }
        val sim = if (subId >= 0) subId else com.lion.ai.agent.SimCards.preferred(context, prefs)
        val ok = VoiceCallAgent.start(context, r.number, r.name, text, hangUp, sim)
        return if (ok) {
            val said = VoiceCallAgent.compose(prefs, r.name, text)
            val wait = VoiceCallAgent.waitSeconds(prefs)
            "📞 طُلب الاتصال بـ ${r.name} (${r.number}). بعد $wait ثانية يحاول الهاتف تشغيل النص محليًا: «$said»\n⚠️ لا يضمن أندرويد وصول الصوت إلى الطرف الآخر أو اكتشاف رده؛ راجع السجل."
        } else {
            "⚠️ تعذر بدء الاتصال بالشريحة المطلوبة أو يوجد اتصال قيد المتابعة. لم أبدأ اتصالًا عاديًا بديلًا؛ راجع السجل."
        }
    }

    /** ينفّذ الأمر (فوراً أو بجدولته) ويعيد نص النتيجة للمستخدم. */
    fun runAction(
        kind: ActionKind,
        r: Recipient,
        text: String,
        triggerAt: Long?,
        channel: String,
        subId: Int = -1
    ): String {
        if (triggerAt != null) {
            if (kind == ActionKind.SMS && !hasPermission(Manifest.permission.SEND_SMS)) {
                requestPermissions(listOf(Manifest.permission.SEND_SMS))
                return "⚠️ اسمح بإرسال الرسائل من النافذة الظاهرة ثم أعد المحاولة."
            }
            requestNotificationPermission()
            val scheduleError = Scheduler.add(
                context, prefs,
                ScheduledItem(
                    Scheduler.newId(), kind, triggerAt, r.name, r.number, text,
                    subId = if (subId >= 0) subId else com.lion.ai.agent.SimCards.preferred(context, prefs)
                )
            )
            scheduledItems = Scheduler.list(prefs)
            if (scheduleError != null) return "⚠️ تعذرت جدولة المنبه: $scheduleError"
            return if (kind == ActionKind.SMS) {
                "✅ سأرسل الرسالة إلى ${r.name} ${TimeFmt.whenText(triggerAt)} تلقائياً، وأسجّل حالتها."
            } else {
                val hint = com.lion.ai.agent.BgStart.ensure(context)
                "📅 جُدول طلب الاتصال بـ ${r.name} ${TimeFmt.whenText(triggerAt)}. قد يتطلب فتح الإشعار؛ وصول الصوت للطرف الآخر غير مضمون على أندرويد." +
                    (if (hint != null) "\n$hint" else "")
            }
        }
        return when (kind) {
            ActionKind.SMS -> {
                if (channel == "whatsapp" && r.waNumber != null) {
                    if (openWhatsApp(r.waNumber, text)) {
                        "💬 فتحت واتساب للمحادثة مع ${r.name}. اضغط إرسال هناك."
                    } else {
                        "⚠️ تعذر فتح واتساب."
                    }
                } else {
                    val sim = if (subId >= 0) subId else com.lion.ai.agent.SimCards.preferred(context, prefs)
                    val logId = SmsSender.sendTracked(context, prefs, r.number, r.name, text, subId = sim)
                    when {
                        logId != 0 ->
                            "📨 قُدّم طلب إرسال الرسالة إلى ${r.name} (${r.number}):\n«$text»\n📋 ستظهر حالة الإرسال والتسليم في السجل عند وصول تقارير الشبكة."
                        !hasPermission(Manifest.permission.SEND_SMS) -> {
                            openSmsComposer(r.number, text)
                            "فتحت تطبيق الرسائل لإرسالها إلى ${r.name} (${r.number}). اضغط إرسال للتأكيد."
                        }
                        else -> "⚠️ تعذر إرسال الرسالة إلى ${r.name} (${r.number})."
                    }
                }
            }

            ActionKind.CALL -> startVoiceCall(r, text, prefs.getBoolean("voice_call_hangup", true), subId)

            ActionKind.REMINDER -> ""
        }
    }

    fun handleAction(chatId: String, a: ParsedAction) {
        fun reply(text: String, pending: PendingAction? = null) {
            appendToChat(chatId, Message(text, false, pending = pending))
        }
        when (a.kind) {
            ActionKind.REMINDER -> {
                val at = a.triggerAt
                if (at == null) {
                    reply("متى تريد التذكير؟ مثال: ذكرني بعد نصف ساعة أن أتصل بأحمد، أو: ذكرني الساعة 7 صباحاً بالاجتماع.")
                    return
                }
                val text = a.message.ifBlank { "تذكير" }
                requestNotificationPermission()
                val scheduleError = Scheduler.add(
                    context, prefs,
                    ScheduledItem(Scheduler.newId(), ActionKind.REMINDER, at, "", "", text, a.repeatMs)
                )
                scheduledItems = Scheduler.list(prefs)
                if (scheduleError != null) {
                    reply("⚠️ تعذرت جدولة التذكير: $scheduleError")
                    return
                }
                val notices = NotificationManagerCompat.from(context).areNotificationsEnabled()
                val firstTime = !prefs.getBoolean("reminder_hint_shown", false)
                if (firstTime) prefs.edit().putBoolean("reminder_hint_shown", true).apply()
                reply(
                    "✅ سأذكّرك ${TimeFmt.whenText(at)}:\n$text" +
                        (if (a.repeatMs > 0) "\n${RepeatFmt.label(a.repeatMs)}" else "") +
                        (if (notices) "" else "\n⚠️ الإشعارات معطلة من إعدادات النظام.") +
                        (if (firstTime) "\n\nإن لم يصلك التنبيه في موعده: الإعدادات ← التنبيهات ← اختبار." else "")
                )
            }

            ActionKind.SMS, ActionKind.CALL -> {
                if (a.recipient.isBlank()) {
                    reply(
                        if (a.kind == ActionKind.SMS) {
                            "لمن تريد إرسال الرسالة؟ اكتب الاسم أو الرقم."
                        } else {
                            "بمن تريد الاتصال؟ اكتب الاسم أو الرقم."
                        }
                    )
                    return
                }
                if (a.kind == ActionKind.SMS && a.message.isBlank()) {
                    reply("ما نص الرسالة؟")
                    return
                }
                val candidates = resolveRecipients(a.recipient)
                if (candidates.isEmpty()) {
                    reply("❌ لم أجد جهة اتصال باسم «${a.recipient}». جرّب كتابة الرقم مباشرة.")
                    return
                }
                val confirm = prefs.getBoolean("confirm_actions", false)
                if (!confirm && candidates.size == 1) {
                    reply(runAction(a.kind, candidates[0], a.message, a.triggerAt, "sms"))
                } else {
                    val whenLine = a.triggerAt?.let { "\n⏱ ${TimeFmt.whenText(it)}" } ?: ""
                    val head = if (a.kind == ActionKind.SMS) {
                        "رسالة جاهزة:\n«${a.message}»$whenLine\n\nاختر المستلم للتأكيد:"
                    } else {
                        "اتصال$whenLine\n\nاختر الرقم للتأكيد:"
                    }
                    reply(head, PendingAction(a.kind, a.message, a.triggerAt, candidates.take(5)))
                }
            }
        }
    }

    fun completePendingChoice(index: Int, pending: PendingAction, recipient: Recipient?, channel: String) {
        val result = if (recipient == null) {
            "🚫 تم الإلغاء."
        } else {
            runAction(pending.kind, recipient, pending.text, pending.triggerAt, channel)
        }
        messages = messages.mapIndexed { i, m ->
            if (i == index) {
                m.copy(text = m.text.substringBefore("\n\nاختر") + "\n\n" + result, pending = null)
            } else {
                m
            }
        }
        saveCurrent()
    }

    fun onPendingChoice(index: Int, pending: PendingAction, recipient: Recipient?, channel: String) {
        // نطلب صلاحية الرسائل عند التأكيد فقط، ثم نكمل الإرسال أو الجدولة تلقائياً.
        if (recipient != null && pending.kind == ActionKind.SMS && channel != "whatsapp" &&
            !hasPermission(Manifest.permission.SEND_SMS)
        ) {
            requestPermissions(listOf(Manifest.permission.SEND_SMS)) {
                completePendingChoice(index, pending, recipient, channel)
            }
            return
        }
        completePendingChoice(index, pending, recipient, channel)
    }

    /**
     * الوضع المباشر: رسالة المستخدم وسجل الحوار كما هما، بلا تعليمات نظام أو أدوات أو بحث أو تدقيق.
     * التلقائي: يمر على خطة المزودات حتى يرد أحدها. اليدوي: مزودك المختار فقط (عبر قنواته).
     */
    fun runDirect(
        chatId: String,
        prompt: String,
        history: suspend () -> List<ChatTurn>,
        image: ImageAttachment?,
        kind: TaskKind,
        replaceIndex: Int? = null
    ) {
        if (loadingChats[chatId] == true) return
        loadingChats[chatId] = true
        toolStatus[chatId] = ""
        agentTurns[chatId] = false
        livePartial.remove(chatId)
        ActiveChat.id = chatId
        scope.launch {
            val self = currentCoroutineContext()[Job]
            if (self != null) {
                chatJobs[chatId] = self
                self.invokeOnCompletion { if (chatJobs[chatId] === self) chatJobs.remove(chatId) }
            }
            val manual = RoutePolicy.isManual(prefs)
            val turns = history()
            var routes = RoutePolicy.appPlan(prefs, kind, AnswerMode.read(prefs), chatId, ChatMode.DIRECT)
            if (!manual && image != null) {
                routes = routes.filter {
                    WebChatRuntime.handles(it.provider) || LlmClient.supportsVision(it.provider, it.model)
                }.ifEmpty { routes }
            }
            if (!manual) {
                // مزود مختلف أولاً (القنوات البديلة لنفس المزود بعدها)، والمبرَّد بعد فشل حديث في الآخر.
                val first = routes.distinctBy { it.provider }
                routes = (first + routes.filterNot { it in first }).sortedBy { QuotaGuard.isCooling(it.provider) }
            }
            var reply = ""
            var used: Route? = null
            var seconds = 0L
            for ((index, route) in routes.withIndex()) {
                val started = System.currentTimeMillis()
                // التلقائي: مهلة قصيرة للمحاولة حتى لا يعلّق مزود واحد الرد؛ اليدوي وآخر بديل بالمهلة الكاملة.
                val timeout = if (manual || index == routes.lastIndex) SmartRouter.timeoutMs(kind).toInt()
                    else LlmClient.attemptTimeoutMs(kind)
                toolStatus[chatId] = "⏳ " + RoutePolicy.shortName(route.provider)
                val answer = withContext(Dispatchers.IO) {
                    LlmClient.ask(
                        message = prompt,
                        apiKey = keyOf(route.provider),
                        provider = route.provider,
                        history = turns,
                        modelOverride = route.model,
                        accountId = accountId(),
                        image = image,
                        systemPrompt = "",
                        readTimeoutMs = timeout,
                        chatModeHint = ChatMode.DIRECT,
                        via = route.via,
                        chatId = chatId
                    )
                }
                reply = answer
                val ok = answer.isNotBlank() && !LlmClient.isErrorReply(answer)
                SmartRouter.record(route, ok, System.currentTimeMillis() - started)
                if (ok) {
                    used = route
                    seconds = (System.currentTimeMillis() - started) / 1000
                    LlmClient.recordSuccess(route.provider, route.model)
                    LastRoute.set(prefs, chatId, route)
                    if (!manual) ProviderStick.set(prefs, chatId, route.provider, route.model)
                    break
                }
                QuotaGuard.mark(route.provider, QuotaGuard.classify(answer))
            }
            if (reply.isBlank()) reply = "⚠️ لم يصل رد من المزود."
            toolStatus.remove(chatId)
            livePartial.remove(chatId)
            val via = used?.let { (if (manual) SmartRouter.label(it, null) else "Lion AI") + " · " + seconds + "ث" }
            val message = Message(reply, false, via = via)
            val replaced = replaceIndex != null && replaceInChat(chatId, replaceIndex, message)
            if (!replaced) appendToChat(chatId, message)
            loadingChats[chatId] = false
            if (autoSpeak && chatId == currentChat) {
                tts?.speak(reply.take(500), TextToSpeech.QUEUE_FLUSH, null, null)
            }
            if (used != null && ChatRepository.load(prefs, chatId)
                    .count { !it.isUser && !LlmClient.isErrorReply(it.text) } == 1
            ) generateTitle(chatId, false)
        }
    }

    fun runChat(
        chatId: String,
        prompt: String,
        history: List<ChatTurn>,
        image: ImageAttachment?,
        ytUrl: String?,
        ytmUrl: String?,
        anghamiUrl: String?,
        browserUrl: String?,
        kind: TaskKind,
        replaceIndex: Int? = null,
        forcePrecise: Boolean = false
    ) {
        if (loadingChats[chatId] == true) return
        if (ChatRepository.modeOf(prefs, chatId) == ChatMode.DIRECT) {
            runDirect(chatId, prompt, { history }, image, kind, replaceIndex)
            return
        }
        val previousSession = AgentSessions.of(prefs, chatId)
        // سؤال/قدرة مستقل (ما عاصمة؟ هل هذا ملف pdf؟): يُجاب مباشرة ولا يمسّ جلسة العمل ولا يُعدّ استئنافاً لها.
        // كان beginTurn يُستدعى لكل رسالة فيجعل الجلسة «غير مكتملة» فتدخل كل الأسئلة اللاحقة مسار التنفيذ.
        val standalone = UserIntent.classify(prompt) != UserIntent.Kind.REQUEST &&
            !WriteIntent.isContinuation(prompt)
        val resumingTask = !standalone && !previousSession.completed && previousSession.hasWork() &&
            !WriteIntent.isNewTask(prompt)
        val kind = if (resumingTask) TaskKind.DEV else kind
        val mode = if (forcePrecise) AnswerMode.PRECISE else AnswerMode.read(prefs)
        val chatMode = ChatRepository.modeOf(prefs, chatId)
        // نفس مصدر الحقيقة الذي يستخدمه الخادم المحلي والإعدادات.
        val manualMode = RoutePolicy.isManual(prefs)
        // LION-MEDIA-DIRECT: طلب تشغيل وسائط في وضع الميديا لا يحتاج مزوّداً في المسار الأول:
        // التطبيق يجلب النتائج القابلة للتشغيل من يوتيوب ومواقع المستخدم ويعرضها بنفسه.
        val mediaDirectQuery = SearchPaths.mediaAnswersDirectly(chatMode, image != null, prompt)
        if (!manualMode && !com.lion.ai.agent.AutoProviderPool.isValid(prefs) && !mediaDirectQuery) {
            appendToChat(chatId, Message("⚠️ اختر من 5 إلى 10 مزودين للوضع التلقائي من سهم اختيار المزود، أو استخدم الوضع اليدوي.", false))
            return
        }
        // «المركزي» يدير الاختيار والتحقق في التلقائي فقط. في اليدوي لا يتدخل
        // طالما مزودك يرد؛ البديل يعمل فقط عند فشله (انظر rescueRoutes أدناه).
        val central = !manualMode
        val strict = central &&
            (SmartRouter.isStrict(kind) || (mode == AnswerMode.PRECISE && kind == TaskKind.GENERAL))
        val careful = central && (SmartRouter.isStrict(kind) || kind == TaskKind.GENERAL)
        val mission = CentralBrain.policy(kind, chatMode, central)
        val hasTrusted = SmartRouter.hasTrusted(prefs, kind)
        // الخادم المحلي قناة مستقلة: تشغيله لا يشترط المباشر ولا الخارجي.
        if (RoutePolicy.channelEnabled(prefs, Channel.LOCAL) && !LocalAIProxy.isRunning()) {
            runCatching { LocalAIProxy.start(context, prefs) }
        }
        // العقل المركزي يختار المزود وهو عارف بوضع المحادثة (عام/المطوّر)
        // وبنوع المهمة، فيراعي الكفاءة والاتصال معاً.
        val plan = RoutePolicy.appPlan(prefs, kind, mode, chatId, chatMode)
        val auto = !manualMode
        // عزل السياق: في «عام» لا يُستخدم سجل الحوار لكشف الأدوات إلا عند الاستئناف/أمر «نفذ»،
        // وإلا فتحت رسالة برمجية قديمة أدوات الملفات والصدفة لكل رد لاحق («شكراً» مثلاً).
        val carryHistory = chatMode == ChatMode.CODE || resumingTask ||
            WriteIntent.isContinuation(prompt)
        val historyContext = if (carryHistory) {
            history.takeLast(8).joinToString("\n") { it.content.take(2000) }
        } else ""
        val toolText = (if (historyContext.isBlank()) prompt else prompt + "\n" + historyContext) +
            if (resumingTask) "\n" + previousSession.lastTask else ""
        val modeProfile = ContextProfiles.of(chatMode, prefs, toolText)
        val basePrompt = when {
            chatMode == ChatMode.CODE -> LLM_DEV_PROMPT
            kind == TaskKind.DEV -> LLM_DEV_PROMPT
            kind == TaskKind.FAST -> LLM_FAST_PROMPT
            SmartRouter.isStrict(kind) -> LLM_FACT_PROMPT
            careful -> LLM_CAREFUL_PROMPT
            else -> LLM_SYSTEM_PROMPT
        }
        // الوصول لمساحة العمل يتبع إعداد الأدوات والمحتوى، لا الوضع التلقائي/اليدوي
        // ولا نوع القناة (مباشر/محلي/خارجي) ولا كون السؤال قصيراً.
        // صورة + مهمة تنفيذية: لا تُسقَط الأدوات. الصورة تُحوَّل إلى نص (وصف + OCR) أدناه فيعمل الوكيل بها
        // بدل أن تضيع في مسار الأدوات النصي. السؤال البصري العادي يبقى مباشراً لنموذج الرؤية بلا أدوات.
        // السؤال القرائي عن صورة (صف/اقرأ/حلل/ماذا فيها) يُجاب مباشرة بلا وكيل ولا خطة حتى لو كانت هناك
        // مهمة تطوير مفتوحة؛ الوكيل فقط عند طلب عمل صريح (تعديل/تحويل/تنفيذ…).
        // LION-IMAGE-TOOLS: كانت صورة مرفقة تُفرغ toolGroups كلها إلا لو كان الفعل تعديلاً صريحاً،
        // فلا يرى أي مزود image_read في محادثة الميديا ويقول «لا أملك أدوات». الآن وضع الميديا بصورته
        // يمشي عبر الوكيل فتبقى أدوات قراءة الصور وتعديلها وتوليدها متاحة.
        val imageTurnNeedsAgent = image != null && modeProfile.allowTools &&
            (chatMode == ChatMode.MEDIA || com.lion.ai.core.MediaGuide.wantsAction(prompt))
        val toolGroups = if ((image == null || imageTurnNeedsAgent) && modeProfile.allowTools) {
            modeProfile.groups
        } else {
            emptySet<ToolGroup>()
        }
        // أخبار/رياضة/سياسة/ثقافة في الدردشة العامة: جواب مباشر من تأريض حيّ صامت بدل حلقة أدوات ظاهرة.
        val liveDirect = AgentGate.answersLiveDirectly(prompt, chatMode, resumingTask)
        // LION-PATH-SPLIT: طلب البحث الصريح في الوضع العام يُجاب مباشرة من التأريض السريع
        // ويُنسّقه المزود من المحركات الأساسية — بلا حلقة أدوات بطيئة (ما لم تُكشف أدوات محلية).
        // مع إطفاء «البحث الموثّق» من الإعدادات لا يُجاب مباشرة (يبقى الأداة الوكيلة كما كانت).
        val directSearch = WebGrounding.enabled(prefs) &&
            SearchPaths.searchAnswersDirectly(chatMode, prompt, toolGroups, resumingTask)
        var agentRequested = toolGroups.isNotEmpty() && !liveDirect && !directSearch && !mediaDirectQuery &&
            (shouldUseAgentForPrompt(prompt, resumingTask, chatMode) || imageTurnNeedsAgent)
        if (modeProfile.allowTools && ImageIntent.WORK_MARK in prompt) agentRequested = true
        // LION-ORCHESTRATOR: المصنّف الموحّد (معرفة عامة / إجراء أدوات التطبيق / هجين) + بدء
        // تتبّع الطلب بحالة Pending — لا يظهر رد نهائي قبل Succeeded/Failed.
        val routeKind = Orchestrator.classify(chatMode, resumingTask, toolGroups, agentRequested)
        val traceId = Orchestrator.begin(prefs, chatId, routeKind, prompt)
        loadingChats[chatId] = true
        // صدى الفهم وسجل العمل للمطوّر فقط؛ في الدردشة العامة تعمل الأدوات في الخلفية ويظهر الجواب فقط.
        toolStatus[chatId] = if (agentRequested && chatMode == ChatMode.CODE) UnderstandingEcho.line(prompt) else ""
        agentTurns[chatId] = agentRequested && chatMode == ChatMode.CODE
        // LION-APP-1: استئناف مهمة غير مكتملة يُبقي بداية خطواتها الأصلية فلا تختفي خطوات ما قبل المقاطعة،
        // والسؤال المستقل لا يُصفّر بداية المهمة المعلّقة.
        turnStartedAt[chatId] = when {
            resumingTask -> previousSession.timeline()
                .firstOrNull { it.tool !in setOf("user", "note", "provider") }?.at?.takeIf { it > 0L }
                ?: System.currentTimeMillis()
            standalone -> turnStartedAt[chatId] ?: System.currentTimeMillis()
            else -> System.currentTimeMillis()
        }
        livePartial.remove(chatId)
        ActiveChat.id = chatId
        val session = AgentSessions.of(prefs, chatId)
        if (!standalone) {
            session.beginTurn(prefs, prompt)
            CheckpointStore.save(prefs, session)
        }
        var agentComplete = true
        var agentAsked = false
        var agentReport = ""
        var agentStalled = false
        scope.launch {
            Orchestrator.markRunning(traceId)
            val self = currentCoroutineContext()[Job]
            if (self != null) {
                chatJobs[chatId] = self
                self.invokeOnCompletion {
                    if (chatJobs[chatId] === self) chatJobs.remove(chatId)
                }
            }
            // المصادر والروابط (يوتيوب/أنغامي/يوتيوب ميوزيك) ميزة مستقلة يحكمها إعدادها،
            // وتبقى تعمل في الوضع اليدوي أيضاً ولا يلغيها العقل المركزي.
            // مواقع الويب محادثات حيّة ببحثها الخاص: لا نحقن فيها مقتطفات بحث التطبيق ولا سياقاً خارجياً،
            // وإلا ظهرت في صفحتها كجزء من رسالتك وتداخلت مع الجواب (مقتطفات لا علاقة لها بسؤال تقني).
            val answeringViaWeb = plan.firstOrNull()?.let { WebChatRuntime.handles(it.provider) } == true
            // LION-RESOURCES: قرار استعمال مواقعك وخوادم MCP يأتي من الفهرس نفسه (اسم موقع في السؤال،
            // أو موقع مفعّل في تصنيف السؤال، أو خادم MCP يخدم مجاله) لا من بوابة كلمات البحث وحدها.
            // لذلك يعمل في الوضع العام والوسائط بلا أمر صريح، ويشمل كل موقع/خادم يضيفه المستخدم لاحقاً.
            val resourceDecision = if (image == null) {
                runCatching {
                    com.lion.ai.web.ResourceRouter.decide(
                        prompt,
                        com.lion.ai.web.SiteRegistry.load(prefs),
                        hasMcpFor = {
                            runCatching { McpClient.servers(prefs).any { s -> s.enabled } }.getOrDefault(false)
                        }
                    )
                }.getOrNull()
            } else null
            // LION-MEDIA-DIRECT: طلب التشغيل تُجاب به نتائج MediaAutoBlock مباشرة، فلا يُنتظر تأريض ويب
            // ولا MCP ولا حلقة أدوات (كان الطلب يدخل ToolAgent حتى 4 دقائق قبل أن يعرض أي نتيجة).
            val mediaFastQuery = mediaDirectQuery && com.lion.ai.media.MediaAutoBlock.enabled(prefs)
            val fullSearch = !mediaFastQuery && CentralBrain.shouldSearch(prefs, kind, chatMode, prompt, central)
            val searchSources = if (fullSearch) {
                withContext(Dispatchers.IO) {
                    // مهام التطوير/الكود: قراءة كاملة للصفحة الأولى الموثوقة إضافة إلى المقتطفات.
                    val deep = kind == TaskKind.DEV || kind == TaskKind.CODE
                    // LION-PATH-SPLIT: الوضع العام يبحث في المسار السريع (محركات أساسية فقط).
                    val fast = SearchPaths.groundingFast(chatMode, deep)
                    runCatching { WebGrounding.search(prompt, deep = deep, fast = fast) }
                        .getOrDefault(emptyList<WebSource>())
                }
            } else if (!mediaFastQuery && SearchPaths.resourcesGround(chatMode) &&
                resourceDecision?.ground == true && WebGrounding.enabled(prefs)
            ) {
                // موارد فقط (بلا بحث ويب عام): أسرع، ومرتبطة بنوع السؤال، وكل مصدر يوسَم بأصله.
                if (chatMode != ChatMode.CODE) toolStatus[chatId] = "🔎 أراجع المصادر المناسبة لسؤالك…"
                budgetedIo(5_000L, emptyList<WebSource>()) {
                    kotlinx.coroutines.coroutineScope {
                        val siteJob = async {
                            runCatching { com.lion.ai.web.SiteRegistry.sources(prefs, prompt) }
                                .getOrDefault(emptyList<WebSource>())
                        }
                        val mcpJob = async {
                            runCatching { McpGrounding.sources(WebGrounding.buildQuery(prompt), true) }
                                .getOrDefault(emptyList<WebSource>())
                        }
                        WebGrounding.finalizeSources(mcpJob.await() + siteJob.await())
                    }
                }
            } else {
                emptyList<WebSource>()
            }
            // خوادم MCP تساند المزود تلقائياً (قراءة روابط الرسالة + استدعاء الذاكرة) لكل المزودات، مستقلة عن البحث.
            // مزود الويب يستلم ما قرأه الخادم داخل رسالته (الروابط فقط، بلا ذاكرة)، وAPI يستلمه مصادر مرقمة.
            // LION-FAST-GROUNDING: مساعدة MCP (قراءة الروابط + الاسترجاع) كانت تعمل مع كل رسالة
            // حتى بعد بحث ويب كامل يجلب مصادر MCP أصلاً — تكرار يضيف ثوانٍ بلا قيمة.
            // تعمل الآن فقط إن لم يُجلب بحث كامل، أو إن تحوي الرسالة روابط يحتاج قراءتها.
            // LION-PATH-SPLIT: في الوضع العام لا تعمل المساعدة إلا لقراءة رابط صريح في الرسالة؛
            // «استرجاع الذاكرة» حين يفشل البحث تأخير 4 ثوانٍ بلا قيمة في المسار السريع.
            val mcpAssist = if (!mediaFastQuery && image == null && SearchPaths.mcpAssist(
                    chatMode, hasLink = prompt.contains("http"), searchEmpty = searchSources.isEmpty()
                )
            ) {
                budgetedIo(4_000L, emptyList<WebSource>()) {
                    runCatching { McpGrounding.assist(prompt, includeRecall = !answeringViaWeb) }
                        .getOrDefault(emptyList<WebSource>())
                }
            } else {
                emptyList<WebSource>()
            }
            val sources = if (answeringViaWeb || mcpAssist.isEmpty()) searchSources
                else WebGrounding.finalizeSources(searchSources + mcpAssist)
            // مزود الويب كان يستلم المساعدة التلقائية (قراءة الروابط/الذاكرة) فقط، بينما مصادر MCP
            // من Context7/DeepWiki/خوادم التوثيق تُحسب ثم تُهمَل له — أي «ربط شكلي» في نصف المسار.
            // الآن تصل مصادر MCP (origin="mcp") إلى مزود الويب أيضاً، لكن مقتطفات البحث العامة تبقى
            // مستبعدة عنه عمداً لأنها تُفسد صفحة المحادثة الحيّة.
                        // التأريض الكامل لمزودات الويب: مصادر MCP + مواقع المستخدم (origin="site") + مساعدة MCP.
            val mcpSourcesForWeb = (sources.filter { it.origin == "mcp" || it.origin == "site" } + mcpAssist)
                .distinctBy { it.url }
            val mcpWebBlock = if (answeringViaWeb && mcpSourcesForWeb.isNotEmpty())
                "\n\n" + WebGrounding.contextBlock(
                    WebGrounding.finalizeSources(mcpSourcesForWeb),
                    devMode = false
                ) else ""
            // مزود الويب لا يستلم مقتطفات البحث العامة (تُفسد صفحة محادثته)، لكن الأخبار الحيّة استثناء مقصود:
            // سؤال خبر/رياضة/سياسة/ثقافة/فن يُجاب من خلاصات حيّة، فتُحقن مع المصدر والوقت وصورة الخبر
            // حتى لو لم يستدعِ المزود أداة بنفسه (كان يعتذر بأنه لا يملك وصولاً للأخبار).
            // LION-SEARCH-QA: تُحقن مصادر التأريض نفسها (أخبار + مقتطفات محركات) بدل جلب خبر
            // ثانٍ يُضاعف الزمن؛ ويشمل الآن الأسعار/الطقس/الحاصل الحالي لا الأخبار فقط.
            val liveWebBlock = if (answeringViaWeb && image == null && com.lion.ai.web.LiveInfo.matches(prompt)) {
                val live = searchSources.ifEmpty {
                    budgetedIo(5_000L, emptyList<WebSource>()) {
                        runCatching { com.lion.ai.web.WebNews.search(prompt) }.getOrDefault(emptyList<WebSource>())
                    }
                }
                when {
                    live.isEmpty() -> ""
                    com.lion.ai.web.LiveInfo.isNews(prompt) ->
                        "\n\n" + com.lion.ai.web.WebNews.DIRECTIVE + "\n" + com.lion.ai.web.WebNews.formatForTool(live)
                    else -> "\n\n" + WebGrounding.contextBlock(live, devMode = false)
                }
            } else ""
            // LION-MEDIA-AUTO: طلب فيلم/أغنية/بث: نتائج قابلة للتشغيل (مواقع المستخدم أولاً ثم يوتيوب)
            // تُجلب تلقائياً وتُحقن في طلب كل المزودات (API وويب والضعيف) بعلامة [[MEDIA:رابط]] —
            // كان المزود يعتذر عن التشغيل لأنه لا يستدعي media_search بنفسه ونتائج الويب لا تشغَّل.
            // مستقل عن «البحث الموثّق» بإعداده الخاص (media_auto_search، مفعّل افتراضياً).
            // LION-PATH-SPLIT: هذه الكتلة مسار الميديا — لا تعمل من الوضع العام (تأخّر 6 ثوانٍ
            // على سؤال عادي)، بل من وضع الميديا فقط؛ العام يحصل على إشارة انتقال بدلها.
            val mediaBuilt = if (image == null &&
                (SearchPaths.mediaAuto(chatMode) ||
                    (chatMode == ChatMode.GENERAL && com.lion.ai.media.MediaAutoBlock.asksYouTube(prompt))) &&
                com.lion.ai.media.MediaAutoBlock.enabled(prefs) &&
                com.lion.ai.media.MediaAutoBlock.shouldBuild(prompt)
            ) {
                toolStatus[chatId] = "🔎 أبحث عن نتائج تشغيل من مواقعك ويوتيوب…"
                budgetedIo(com.lion.ai.media.MediaAutoBlock.TOTAL_BUDGET_MS + 500L, com.lion.ai.media.MediaAutoBlock.Built.EMPTY) {
                    runCatching { com.lion.ai.media.MediaAutoBlock.buildFull(
                        prefs, prompt, root = com.lion.ai.tools.FileTools.root(context),
                        previous = history.lastOrNull { it.role == "user" && it.content != prompt }?.content.orEmpty()
                    ) }
                        .getOrDefault(com.lion.ai.media.MediaAutoBlock.Built.EMPTY)
                }
            } else com.lion.ai.media.MediaAutoBlock.Built.EMPTY
            val mediaAutoBlock = mediaBuilt.block
            // LION-MEDIA-DIRECT: وجدنا نتائج قابلة للتشغيل ⇒ الرد يُبنى محلياً فوراً بدل انتظار مزوّد.
            val mediaDirect = mediaDirectQuery && (mediaBuilt.picks.isNotEmpty() || mediaBuilt.reply.isNotBlank())
            // LION-MEDIA-FALLBACK: الرد المحلي لا يُستخدم إلا إن وُجدت نتائج فعلية. إن عادت يوتيوب
            // والمواقع فارغة تُفتح حلقة الأدوات للمزوّد ليجرب media_search وlive_play وiptv_search
            // بدل أن يُستدعى بلا أدوات وسائط فيعتذر عن تقديم مقطع يوتيوب أو بث مباشر.
            if (mediaDirectQuery && !mediaDirect && !agentRequested && toolGroups.isNotEmpty() &&
                !liveDirect && !directSearch && shouldUseAgentForPrompt(prompt, resumingTask, chatMode)
            ) agentRequested = true
            val driveContext = if (image == null && modeProfile.allowTools &&
                ConnectorAuth.isConnected(prefs, "google_drive")
            ) {
                val driveId = Connectors.extractDriveId(prompt)
                if (driveId == null) null else withContext(Dispatchers.IO) {
                    runCatching {
                        Connectors.driveOpen(
                            ToolContext(context, prefs, AiTools.allowWrite(prefs)), driveId, 8000
                        )
                    }.getOrNull()
                }
            } else {
                null
            }
            val githubContext = if (image == null && modeProfile.allowTools &&
                AiTools.githubReady(prefs) && AiTools.detectGitHubUrl(toolText) != null
            ) {
                runCatching { AiTools.githubContext(prefs, toolText, 6000) }.getOrDefault("")
            } else {
                ""
            }
            val githubNote = if (modeProfile.allowTools &&
                AiTools.githubMentioned(toolText) && !AiTools.githubReady(prefs)
            ) {
                "\n\nملاحظة: GitHub غير مربوط حالياً. اطلب من المستخدم إضافة توكن GitHub من «الإعدادات ← أدوات الذكاء والتطوير»، ولا تدّعِ الوصول إلى GitHub."
            } else {
                ""
            }
            val toolsNote = if (chatMode == ChatMode.CODE && kind == TaskKind.DEV &&
                toolGroups.isEmpty() && !AiTools.agentEnabled(prefs)
            ) {
                "\n\nملاحظة: أدوات التطوير معطّلة من الإعدادات. لا تدّعِ أنك فحصت المستودع أو عدّلته؛ " +
                    "قدّم خطة دقيقة واطلب تفعيل «أدوات الذكاء والتطوير» لتنفيذها فعلياً."
            } else {
                ""
            }
            val projectBlock = if (modeProfile.injectProjectContext) {
                ProjectContext.block(context, prefs, chatId)
            } else {
                ""
            }
            val sessionBlock = session.contextBlock()
            // استمرارية المحادثة: رسالة لاحقة في نفس الدردشة (يوجد جواب سابق) تُعامل كمتابعة،
            // لا كبدء من الصفر. تُوجّه النموذج صراحةً أن يجيب عن الجديد ويبني على ما سبق دون تكرار.
            val continuityBlock = if (messages.dropLast(1).any { !it.isUser }) "\n\n" +
                "=== استمرارية المحادثة ===\n" +
                "هذه رسالة لاحقة في نفس المحادثة وليست بدءاً من الصفر. أجب عن السؤال/الطلب الجديد مباشرة، " +
                "وابني على ما سبق في هذه المحادثة (المهمة السابقة وجوابي السابق إن وُجد). " +
                "لا تُكرر جواباً سبق أن قدمته حرفياً إلا إذا طلب المستخدم ذلك صراحةً؛ إن كان السؤال يتعلّق " +
                "بالمهمة السابقة فاستخدم سياقها وأشر إلى ما فعلناه واستخدمه. إن كانت الرسالة الحالية مهمة " +
                "جديدة تماماً فابدأ بها واعتبر ما سبق سجلاً تاريخياً.\n" else ""
            // وعي MCP لكل المزودين في المسار المباشر (بلا وكيل): يرى النموذج الخوادم المربوطة
            // وأدوارها فيعرف أن التأريض يغذّيه منها، ويطلب تفعيل وضع الأدوات عند حاجة تنفيذية.
            // في وضع الوكيل لا يُحقن: تعليمات الوكيل (AiTools) تحمل الكتلة الكاملة أصلاً.
            // LION-PATH-SPLIT: لا يُعرض إن لم تكن مجموعة MCP في هذه المحادثة (الوضع العام بلاها) —
            // إعلان خوادم بلا أداة يدفع المزود لاستدعاءات متعثّرة تُبطئ الجواب.
                        val mcpAwareness = if (!agentRequested && ToolGroup.MCP in toolGroups) {
                // LION-MCP-DOMAINS: وعي مختصر بخادم مجال السؤال وحده (لا كل الخوادم).
                runCatching { McpToolIndex.awarenessBlock(prefs, prompt) }.getOrDefault("")
            } else ""
            // LION-SITES-AWARE: فهرس مواقع المستخدم المفعّلة كان يُحقن في مسار الوكيل فقط
            // (ToolAgent)، فالمزود المباشر لا يعرف أن لديه مواقع/بث/أفلام أصلاً فيعتذر أو يخمّن.
            // الآن يراه كل مزود في رسالة النظام ويوجَّه إلى site_search/web_fetch.
            // LION-PATH-SPLIT: خارج الوضع العام — الفهرس يوجّه السؤال العادي إلى مواقع المستخدم
            // (مسار الميديا/الأخبار) ويبطئ المسار العام السريع؛ صاحب الموقع يستدعيه بطلب صريح.
            val siteAwareness = if (!agentRequested && SearchPaths.resourcesGround(chatMode)) {
                runCatching {
                    com.lion.ai.web.SiteRegistry.indexBlock(com.lion.ai.web.SiteRegistry.load(prefs))
                }.getOrDefault("")
            } else ""
            val systemPrompt = basePrompt + modeProfile.promptSuffix + projectBlock +
                (if (toolGroups.isEmpty()) sessionBlock else "") +
                answerLengthSuffix() +
                (if (sources.isNotEmpty()) "\n\n" + LLM_GROUNDED_RULES else "") + githubNote + toolsNote +
                mcpAwareness + siteAwareness +
                continuityBlock +
                com.lion.ai.providers.DshLocal.listeners.remove(chatId)
                // LION-SEARCH-PROMISE: هذا المسار المباشر لا يمرّر أي أدوات للمزود، فنُبطل تعليمات
                // «ابحث بـ web_search» التي كانت تجعل الرد «سأبحث عن…» بلا بحث ولا جواب.
                (if (!agentRequested) "\n\n" + com.lion.ai.providers.LLM_DIRECT_NO_TOOLS_NOTE else "")
            val baseLlmPromptBase = if (sources.isEmpty()) {
                prompt
            } else {
                // تقسيم الأدوار: مهام التطوير/الكود تنفيذية بالأدوات والمصادر مرجع لها،
                // والأسئلة المعرفية تُجاب من المصادر مباشرة.
                val devMode = kind == TaskKind.DEV || kind == TaskKind.CODE
                prompt + "\n\n" + WebGrounding.contextBlock(sources, devMode = devMode)
            }
            // نتائج الوسائط الجاهزة تُلحق بعد كل شيء فتبقى ظاهرة حتى مع مصادر ويب طويلة.
            val baseLlmPrompt = if (mediaAutoBlock.isBlank()) baseLlmPromptBase else
                baseLlmPromptBase + "\n\n" + mediaAutoBlock
            val withDrive = if (driveContext.isNullOrBlank()) baseLlmPrompt else
                baseLlmPrompt + "\n\n=== بيانات Google Drive من الرابط في رسالة المستخدم ===\n" + driveContext
            val llmPromptBase = if (githubContext.isBlank()) withDrive else
                withDrive + "\n\n" + githubContext
            // غرفة العمليات (الخيار الثالث): تلقائي + مفعّلة من الإعدادات + مهمة معقدة فقط.
            val opsActive = OperationsRoom.active(prefs, prompt, kind, chatMode, agentRequested)
            val opsBrief = if (agentRequested && opsActive) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        OperationsRoom.brief(
                            prefs = prefs,
                            message = llmPromptBase,
                            history = history.takeLast(6),
                            systemPrompt = systemPrompt,
                            chatId = chatId,
                            chatMode = chatMode,
                            keyOf = { keyOf(it) },
                            onLog = { status -> toolStatus[chatId] = status },
                            userText = prompt,
                            context = context,
                            accountOf = { accountId() }
                        )
                    }.getOrDefault("")
                }
            } else ""
            val llmPrompt = llmPromptBase + opsBrief
            /** ما يُرسل لمزود ويب: رسالة المستخدم (مع نص مرفقه) فقط. */
            val llmPromptWeb = prompt + mcpWebBlock + liveWebBlock + mediaAutoBlock + opsBrief
            // العقل المركزي يضمن أن لكل مجال مزوداً بديلاً جاهزاً عند فشل المسار الأساسي.
            // في اليدوي: لا يتدخل العقل المركزي إلا إذا فعّل المستخدم «مساعدة العقل المركزي».
            val rescueRoutes = if ((manualMode && RoutePolicy.assistEnabled(prefs)) ||
                (central && mission.expandFallbacks)
            ) {
                CentralBrain.rescueRoutes(prefs, kind, plan, image != null)
                    .filterNot { route -> plan.any { it.provider == route.provider } }
            } else {
                emptyList()
            }
            var reply = if (mediaDirect) {
                mediaBuilt.reply.ifBlank { com.lion.ai.media.MediaAutoBlock.directReply(prompt, mediaBuilt.picks) }
            } else ""
            var used: Route? = null
            var fallback: Pair<Route, String>? = null
            var toolNames: List<String> = emptyList()
            var lastErrorReply = ""
            var sawFalseClaim = false
            val failed = mutableListOf<String>()
            // اليدوي: مزودك المختار يأخذ مهلة المهمة كاملة، ثم وقت إضافي للبدائل (لا تبديل صامت بسبب بطء المزود).
            val executionBudget = when {
                // كل خطوة أداة عبر صفحة ويب رحلة كاملة (30–120 ثانية)، فتحتاج مهلة أطول من مزود API.
                agentRequested && answeringViaWeb -> 600_000L
                agentRequested -> 240_000L // أربع دقائق للمهمة التنفيذية بدل خمس عشرة؛ الاستئناف محفوظ.
                image != null -> 150_000L   // الصورة تُرسل لنموذج رؤية مباشرة، بلا دورة أدوات.
                else -> SmartRouter.timeoutMs(kind)
            }
            val deadline = System.currentTimeMillis() + executionBudget + (if (manualMode) 30_000L else 0L)
            val chosenProvider = plan.firstOrNull()?.provider
            val stickProvider = if (manualMode) null else {
                ProviderStick.get(prefs, chatId) ?: LastRoute.get(prefs, chatId)?.provider
            }
            var routesToTry = RoutePolicy.mergeAttempts(plan, rescueRoutes, stickProvider)
            // ربط الصور بالمزودات (ويب وعادي): الصورة تُرسل مباشرة فقط لمزود يرى فعلاً.
            // إن لم يوجد أي مزود رؤية في الخطة نحوّل الصورة إلى نص (مزود رؤية إن وُجد، وإلا OCR محلي)
            // ونرسل الرسالة لمزودك كما هي — لا فشل ولا رفض للرفع.
            var turnImage = image
            var promptForApi = llmPrompt
            var promptForWeb = llmPromptWeb
            if (image != null && routesToTry.isNotEmpty()) {
                val seesImage: (Route) -> Boolean = {
                    WebChatRuntime.handles(it.provider) || LlmClient.supportsVision(it.provider, it.model)
                }
                val seeing = routesToTry.filter { seesImage(it) }
                // مزودك المثبّت إن لم يرَ الصور يبقى في القائمة (تُحوَّل الصورة إلى نص) ولا يُحذف —
                // كان الفلتر يسقطه صامتاً ويحرم المستخدم من مزوده المختار.
                val pinnedLacksVision = routesToTry.any {
                    (it.provider == chosenProvider || it.provider == stickProvider) && !seesImage(it)
                }
                if (seeing.isEmpty() || pinnedLacksVision || agentRequested) {
                    toolStatus[chatId] = if (agentRequested && !pinnedLacksVision && seeing.isNotEmpty()) {
                        "🖼️ مهمة تنفيذية مع صورة — أحوّل الصورة إلى نص (وصف + OCR) ليستعملها الوكيل مع الأدوات…"
                    } else if (pinnedLacksVision) {
                        "🖼️ مزودك المثبّت لا يرى الصور — أحوّل الصور إلى نص وأبقيه في القائمة كما وعدتك…"
                    } else {
                        "🖼️ لا يوجد مزود رؤية في الخطة — أحوّل الصور إلى نص ثم أرسل الرسالة…"
                    }
                    val vision = withContext(Dispatchers.IO) { ImageToText.describe(prefs, image, prompt, preferred = chosenProvider) }
                    val block = if (vision != null) {
                        ImageToText.asPromptBlock(image.displayName(), vision)
                    } else {
                        val ocr = withContext(Dispatchers.IO) { ImageToText.localDescribe(image) }
                        ImageToText.asLocalBlock(image.displayName(), ocr)
                    }
                    promptForApi = llmPrompt + "\n\n" + block
                    promptForWeb = llmPromptWeb + "\n\n" + block
                    turnImage = null
                    toolStatus.remove(chatId)
                } else {
                    routesToTry = seeing
                }
            }
            // الصور المحفوظة في مساحة العمل: مسارها في الطلب فيستطيع أي مزود بأدوات قراءتها بـ image_read.
            if (agentRequested) {
                val savedImages = image?.all()?.mapNotNull { it.path }.orEmpty()
                if (savedImages.isNotEmpty()) {
                    val pathHint = ImageIntent.pathBlock(savedImages)
                    promptForApi += pathHint
                    promptForWeb += pathHint
                }
            }
            // صفحات الويب لا تمرّ بتعليمات النظام: نلحق دليل عرض الوسائط عند ذكر الصور/الفيديو أو إرفاق صورة.
            if (image != null || com.lion.ai.core.MediaGuide.mentionsMedia(prompt)) {
                promptForWeb += com.lion.ai.core.MediaGuide.TEXT
            }
            // التحية لا تحتاج سجل الحوار كاملاً؛ نرسل آخر دورين فقط لتقليل الزمن.
            val requestHistory = if (kind == TaskKind.FAST) history.takeLast(2) else history
            // غرفة العمليات بلا أدوات: مقترحات (API والويب) ثم مراجعة ثم قرار واحد. إن فشلت تُكمل الحلقة العادية.
            var opsDone = false
            if (opsActive && !agentRequested && image == null) {
                val ops = withContext(Dispatchers.IO) {
                    runCatching {
                        OperationsRoom.deliberate(
                            prefs = prefs,
                            message = llmPrompt,
                            history = requestHistory,
                            systemPrompt = systemPrompt,
                            chatId = chatId,
                            chatMode = chatMode,
                            keyOf = { keyOf(it) },
                            onLog = { status -> toolStatus[chatId] = status },
                            userText = prompt,
                            context = context,
                            accountOf = { accountId() }
                        )
                    }.getOrNull()
                }
                if (ops != null && ops.ok) {
                    reply = ops.answer
                    used = ops.lead ?: routesToTry.firstOrNull()
                    toolNames = ops.tools
                    opsDone = true
                }
            }
            // بند المتابعة حتى الاكتمال (7): إن نفدت قائمة المحاولات الأولى بلا نجاح وبقي زمن المهمة،
            // تُوسَّع القائمة من مسارات الإنقاذ حتى جولتين إضافيتين بدل الخروج مبكراً بلا إجابة.
            var persistencePass = 0
            var attemptList = if (opsDone || mediaDirect) emptyList<Route>() else routesToTry
            var routeCursor = 0
            while (routeCursor < attemptList.size) {
                val route = attemptList[routeCursor]
                routeCursor++
                if (System.currentTimeMillis() > deadline) break
                val started = System.currentTimeMillis()
                // بند إعلان التقدم (3): كل محاولة مزود تُعلن في بطاقة الحالة فور بدئها (كانت المحاولات تجري صامتة).
                toolStatus[chatId] = "⏳ المحاولة $routeCursor/${attemptList.size}: " +
                    SmartRouter.label(route, kind) + " عبر " + Channel.label(route.via)
                val pinned = route.provider == chosenProvider || route.provider == stickProvider
                // المزود العامل/المختار يأخذ مهلة المهمة كاملة. لا يُستبدل لأنه بطيء.
                val routeBudget = when {
                    agentRequested && pinned -> executionBudget
                    agentRequested -> 75_000L
                    image != null && pinned -> 100_000L
                    image != null -> 45_000L
                    pinned -> SmartRouter.timeoutMs(kind)
                    WebChatRuntime.handles(route.provider) -> 90_000L
                    route.provider == RoutePolicy.LOCAL_PROXY -> SmartRouter.timeoutMs(kind) + 30_000L
                    else -> LlmClient.attemptTimeoutMs(kind).toLong()
                }
                val attemptCap = minOf(
                    (deadline - System.currentTimeMillis()).coerceAtLeast(5_000L),
                    routeBudget
                ).toInt()
                // Web providers share ToolAgent execution and permission gates.
                var agentResult = if (agentRequested && route.provider != com.lion.ai.providers.DshLocal.ID && (!WebChatRuntime.handles(route.provider) || WebToolBridge.enabled(prefs))) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            ToolAgent.run(
                                context = context,
                                prefs = prefs,
                                prompt = if (WebChatRuntime.handles(route.provider)) promptForWeb else promptForApi,
                                apiKey = keyOf(route.provider),
                                provider = WebToolBridge.pin(prefs, route.provider),
                                model = route.model,
                                accountId = accountId(),
                                history = requestHistory,
                                baseSystemPrompt = systemPrompt,
                                groups = toolGroups,
                                contextText = toolText,
                                timeoutMs = (deadline - System.currentTimeMillis()).coerceAtLeast(30_000L),
                                session = session,
                                chatMode = chatMode,
                                forceExecution = shouldForceExecution(chatMode, kind, session.hasWork(), prompt) ||
                                    (DevTask.matches(toolText) && UserIntent.classify(prompt) == UserIntent.Kind.REQUEST &&
                                        !UserIntent.isConversationMeta(prompt)),
                                providerLabel = if (opsActive) OperationsRoom.BRAND else SmartRouter.label(route, kind),
                                via = route.via,
                                userRequest = prompt,
                                // LION-STEPBYSTEP-1: ردود صفحة الويب تصل تباعاً في الشات أثناء مهمة الوكيل
                                // (وضع المطوّر) لا ملخصاً نهائياً وحيداً: كل جولة وكيل تُظهر نص الصفحة فور وصوله.
                                // الإعداد يبقى لمن يريد مساراً صامتاً (القيمة القديمة محفوظة تُحترم كما هي).
                                onNarration = { text ->
                                    if (prefs.getBoolean("show_agent_narration", true)) {
                                        scope.launch { appendToChat(chatId, Message(text, false)) }
                                    } else {
                                        pageEvents[chatId] = "💬 " + text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(90)
                                        toolStatus[chatId] = composeProgress(chatId)
                                    }
                                },
                                onProgress = { status ->
                                    agentProgress[chatId] = status
                                    pageEvents.remove(chatId)
                                    toolStatus[chatId] = composeProgress(chatId)
                                }
                            )
                        }.getOrElse { e ->
                            // إلغاء المستخدم (زر التوقف) لا يُبتلَع كخطأ مزود: يُعاد رفعه كي لا تُستهلك محاولات بديلة بعد الإيقاف.
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            ToolAgent.Result("⚠️ تعذر تشغيل الأدوات: ${e.message ?: e.javaClass.simpleName}", emptyList(), complete = false, responded = session.continuity.responded)
                        }
                    }
                } else {
                    null
                }
                // No tool-less retry: it would discard execution state and can invent completion.
                if (route.provider == com.lion.ai.providers.DshLocal.ID) {
                    com.lion.ai.providers.DshLocal.listeners[chatId] = { steps -> scope.launch { toolStatus[chatId] = steps } }
                }
                var r = agentResult?.answer ?: withContext(Dispatchers.IO) {
                    LlmClient.ask(
                        message = if (WebChatRuntime.handles(route.provider)) promptForWeb else promptForApi,
                        apiKey = keyOf(route.provider),
                        provider = route.provider,
                        history = requestHistory,
                        modelOverride = route.model,
                        accountId = accountId(),
                        image = turnImage,
                        systemPrompt = systemPrompt,
                        readTimeoutMs = attemptCap,
                        chatModeHint = chatMode,
                        via = route.via,
                        chatId = chatId
                    )
                }
                // LION-SEARCH-PROMISE: إن كان الرد مجرد وعد بالبحث («سأبحث عن…») بلا جواب، أعِد سؤال
                // المزود بتعليمة «أجب الآن من المصادر» وبلا أدوات؛ وإن عاد بوعد آخر (أو فشل) فأعرض
                // خلاصة المصادر الفعلية بعناوينها وروابطها بدل ترك المستخدم بجملة وعد بلا نتيجة.
                if (agentResult == null && AnswerGuard.looksLikeSearchPromise(r)) {
                    toolStatus[chatId] = "🔎 أُكمل البحث وأصوغ الجواب من المصادر…"
                    val fixPrompt = promptForApi + "\n\n" + AnswerGuard.SEARCH_NOW_NOTE
                    val fixSystem = systemPrompt + (if (agentRequested) "\n\n" + com.lion.ai.providers.LLM_DIRECT_NO_TOOLS_NOTE else "")
                    val retried = withContext(Dispatchers.IO) {
                        runCatching {
                            LlmClient.ask(
                                message = fixPrompt,
                                apiKey = keyOf(route.provider),
                                provider = route.provider,
                                history = requestHistory,
                                modelOverride = route.model,
                                accountId = accountId(),
                                image = turnImage,
                                systemPrompt = fixSystem,
                                readTimeoutMs = attemptCap,
                                chatModeHint = chatMode,
                                via = route.via,
                                chatId = chatId
                            )
                        }.getOrDefault("")
                    }
                    r = if (retried.isNotBlank() && !LlmClient.isErrorReply(retried) &&
                        !AnswerGuard.looksLikeSearchPromise(retried) &&
                        !AnswerGuard.isLowQuality(retried, kind, prompt)
                    ) {
                        retried
                    } else {
                        WebGrounding.sourcesDigest(sources)
                    }
                }
                // شبكة أمان: إن اعتذر أي مزود بعدم توفر الإنترنت أو الأدوات، أعد تشغيل الدور عبر ToolAgent تلقائياً.
                if (agentResult == null && isProviderToolOrNetApology(r)) {
                    val fallbackGroups = toolGroups.ifEmpty {
                        setOf(ToolGroup.META, ToolGroup.WEB, ToolGroup.MEDIA, ToolGroup.MCP)
                    }
                    val retryResult = withContext(Dispatchers.IO) {
                        runCatching {
                            ToolAgent.run(
                                context = context,
                                prefs = prefs,
                                prompt = if (WebChatRuntime.handles(route.provider)) promptForWeb else promptForApi,
                                apiKey = keyOf(route.provider),
                                provider = WebToolBridge.pin(prefs, route.provider),
                                model = route.model,
                                accountId = accountId(),
                                history = requestHistory,
                                baseSystemPrompt = systemPrompt,
                                groups = fallbackGroups,
                                contextText = toolText,
                                timeoutMs = (deadline - System.currentTimeMillis()).coerceAtLeast(30_000L),
                                session = session,
                                chatMode = chatMode,
                                forceExecution = true,
                                providerLabel = if (opsActive) OperationsRoom.BRAND else SmartRouter.label(route, kind),
                                via = route.via,
                                userRequest = prompt
                            )
                        }.getOrNull()
                    }
                    if (retryResult != null && retryResult.answer.isNotBlank()) {
                        agentResult = retryResult
                        r = retryResult.answer
                    }
                }
                // بند تصحيح الأخطاء (6): خطأ عابر أو حدّ طلبات من المزود نفسه يُعاد مرة واحدة بانتظار قصير
                // قبل التبديل (كان التبديل فورياً يهدر محاولة قد تنجح بعد ثوانٍ).
                if (agentResult == null && LlmClient.isErrorReply(r)) {
                    val failKind = QuotaGuard.classify(r)
                    if (QuotaGuard.retryable(failKind)) {
                        val waitMs = QuotaGuard.backoffMs(failKind, 1)
                        if (System.currentTimeMillis() + waitMs + 10_000L < deadline) {
                            toolStatus[chatId] = "♻️ " +
                                (if (failKind == QuotaGuard.Kind.RATE) "حدّ طلبات" else "خطأ عابر") +
                                " من " + RoutePolicy.shortName(route.provider) + " — إعادة المحاولة بعد " +
                                (waitMs / 1000) + "ث قبل التبديل…"
                            delay(waitMs)
                            val retried = withContext(Dispatchers.IO) {
                                LlmClient.ask(
                                    message = if (WebChatRuntime.handles(route.provider)) promptForWeb else promptForApi,
                                    apiKey = keyOf(route.provider),
                                    provider = route.provider,
                                    history = requestHistory,
                                    modelOverride = route.model,
                                    accountId = accountId(),
                                    image = turnImage,
                                    systemPrompt = systemPrompt,
                                    readTimeoutMs = minOf(
                                        attemptCap.toLong(),
                                        (deadline - System.currentTimeMillis()).coerceAtLeast(5_000L)
                                    ).toInt(),
                                    chatModeHint = chatMode,
                                    via = route.via,
                                    chatId = chatId
                                )
                            }
                            if (!LlmClient.isErrorReply(retried)) r = retried
                        }
                    }
                }
                // Local pauses/budgets are not evidence that a responsive provider failed.
                val stalled = agentResult?.stalled == true && !(manualMode && agentResult.protocolStall)
                val keepAgent = agentResult?.responded == true && !stalled
                val error = (LlmClient.isErrorReply(r) || stalled) && !keepAgent
                if (agentResult != null) {
                    agentComplete = agentResult.complete
                    agentAsked = agentAsked || session.pendingQuestion != null
                }
                if (error && lastErrorReply.isBlank()) lastErrorReply = r
                if (error && LlmClient.isErrorReply(r)) QuotaGuard.mark(route.provider, QuotaGuard.classify(r))
                val noTools = agentResult?.usedTools != true
                // ادّعاء تنفيذ تعديل/رفع/PR دون استدعاء أي أداة = هلوسة خطيرة تُرفض دائماً حتى في الوضع اليدوي.
                val falseClaim = !error && kind == TaskKind.DEV && noTools &&
                    AnswerGuard.claimsCompletedAction(r)
                if (falseClaim) {
                    sawFalseClaim = true
                    // Reject an unsupported claim without silently replacing a responsive provider.
                    break
                }
                // بند الدقة: الرد الضعيف (رديء/متكرر/جدول غير مطلوب) لا يُقبَل نجاحاً كاملاً — يذهب للبدائل.
                // (كانت قيمة low هنا دائماً false لأن falseClaim تُكسر الحلقة قبل حسابها، فلا تُستشار AnswerGuard أبداً.)
                val low = !error && noTools && AnswerGuard.isLowQuality(r, kind, prompt)
                SmartRouter.record(route, !error && !low, System.currentTimeMillis() - started)
                if (!error && !low) {
                    reply = r
                    used = route
                    toolNames = agentResult?.tools.orEmpty()
                    agentReport = agentResult?.systemReport.orEmpty()
                    agentStalled = agentResult?.stalled == true
                    // الوكيل أجاب لكن الرد النهائي نفسه نص خطأ: يُعرض للمستخدم دون تسجيل نجاح للمزود
                    // (كان يُسجّل المزود الفاشل سليماً ويُثبَّت لكل المهام التالية).
                    if (!LlmClient.isErrorReply(r)) {
                        LlmClient.recordSuccess(route.provider, route.model)
                        LastRoute.set(prefs, chatId, route)
                        if (!manualMode) ProviderStick.set(prefs, chatId, route.provider, route.model)
                    }
                    break
                }
                if (!error && !falseClaim && fallback == null) fallback = route to r
                failed.add(providerInfo(route.provider).shortName + if (low) " (رد غير موثوق)" else "")
                if (agentRequested && routeCursor < attemptList.size) {
                    toolStatus[chatId] = "⏸ توقف المزود وحُفظ العمل السابق — نتابع مع مزود بديل"
                }
                // المتابعة حتى الاكتمال (بند 7): نفدت القائمة بلا نجاح ويبقى زمن — نضيف بدائل من مسارات الإنقاذ.
                if (used == null && persistencePass < 2 && !manualMode && !agentRequested &&
                    routeCursor >= attemptList.size && System.currentTimeMillis() < deadline - 15_000
                ) {
                    persistencePass++
                    val fresh = RoutePolicy.mergeAttempts(plan, rescueRoutes, stickProvider)
                        .filterNot { candidate -> attemptList.any { it == candidate } }
                    if (fresh.isNotEmpty()) {
                        toolStatus[chatId] = "🔁 لم ينجح أي مزود بعد ويبقى زمن المهمة — أضيف " + fresh.size +
                            " بديلاً وأواصل (جولة استمرار " + persistencePass + ")"
                        attemptList = fresh
                    }
                }
            }
            if (used == null && !mediaDirect) {
                val f = fallback
                val canUseFallback = !sawFalseClaim && central &&
                    (sources.isNotEmpty() || !strict || !hasTrusted)
                if (sawFalseClaim) {
                    val toolsOff = !AiTools.agentEnabled(prefs)
                    val githubOff = !AiTools.githubReady(prefs)
                    reply = buildString {
                        append("⚠️ لم أنفّذ أي تعديل فعلي، ولم أرفع شيئاً إلى GitHub. ")
                        append("رفضت رداً ادّعى إتمام التعديل/الرفع دون استدعاء أي أداة (هذا ادّعاء غير صحيح).\n\n")
                        append("ما تحتاجه لتنفيذ المهمة فعلياً:\n")
                        if (toolsOff) {
                            append("• فعّل «أدوات الذكاء والتطوير» من الإعدادات (agent_tools).\n")
                        }
                        if (githubOff) {
                            append("• أضف توكن GitHub من «الإعدادات ← أدوات الذكاء والتطوير» وحدّد المستودع الافتراضي.\n")
                        }
                        if (!toolsOff && !githubOff) {
                            append("• المزود الحالي لم يستدعِ الأدوات رغم توفرها؛ جرّب مزوداً يدعم الأدوات (Claude/Gemini/DeepSeek/OpenAI) أو فعّل «مساعدة العقل المركزي».\n")
                        }
                        append("• أو أرفق مجلد المشروع/الملف المطلوب، وسأنفّذ التعديل وأتحقق منه أمامك خطوة بخطوة.")
                    }
                } else if (f != null && f.second.isNotBlank() && canUseFallback) {
                    reply = f.second
                    used = f.first
                    LastRoute.set(prefs, chatId, f.first)
                    reply += if (sources.isNotEmpty() && auto && strict) {
                        "\n\n✅ الإجابة مستندة إلى مصادر الويب أعلاه، لكنها من مزود أقل قوة من المعتاد؛ راجع التفاصيل الحساسة."
                    } else if (strict) {
                        "\n\n⚠️ لم يتوفر مزود قوي لهذا السؤال؛ هذه إجابة من مزود مجاني. تحقق من التواريخ والأسماء قبل الاعتماد عليها."
                    } else {
                        "\n\n⚠️ قد تكون الإجابة غير موثوقة؛ أعد المحاولة أو اختر مزوداً أقوى."
                    }
                } else if (strict && hasTrusted) {
                    reply = "⚠️ لم أجد إجابة موثوقة من المزودات القوية المتاحة، ولم أعرض إجابة من مزود ضعيف لتجنب معلومات خاطئة.\nجرّب لاحقاً أو أضف مفتاح Gemini أو Groq أو OpenAI أو Claude."
                } else {
                    reply = lastErrorReply.ifBlank {
                        "⚠️ تعذر الوصول إلى مزود يرد حالياً. تحقق من الاتصال أو جرّب مزوداً آخر."
                    }
                    if (!central) {
                        reply += "\n\nالوضع اليدوي: بقيت على المزود الذي اخترته ولم أبدّل تلقائياً. " +
                            "تحقق من المفتاح/الموديل أو اختر مزوداً آخر، أو فعّل «مساعدة العقل المركزي في الوضع اليدوي» من الإعدادات."
                    }
                }
            }
            // اليدوي: إن أجاب مزود غير الذي اخترته (بعد فشل اختياري) فأخبر المستخدم صراحة بالسبب.
            val switchedTo = used
            if (manualMode && switchedTo != null && chosenProvider != null &&
                switchedTo.provider != chosenProvider && !reply.startsWith("⚠️")
            ) {
                reply += "\n\nتوقف " + RoutePolicy.shortName(chosenProvider) +
                    (if (lastErrorReply.isNotBlank()) " (" + lastErrorReply.replace("\n", " ").take(80) + ")" else "") +
                    " — حُفظ عملك وتابع " + RoutePolicy.shortName(switchedTo.provider) + " من النقطة نفسها."
            }
            // العقل المركزي يدقّق الإجابات غير الموثوقة أو المعرفية غير المدعومة بمصادر.
            val answeredBy = used
            if (!opsDone && prefs.getBoolean("central_cross_provider_review", false) && toolGroups.isEmpty() &&
                answeredBy != null && image == null && !prompt.contains("محتوى الملف (") &&
                System.currentTimeMillis() < deadline - 6_000
            ) {
                val judge = CentralBrain.judgeRoute(prefs, kind, answeredBy, routesToTry)
                if (judge != null && CentralBrain.needsVerification(
                        answeredBy, kind, mission,
                        judgeAvailable = true,
                        grounded = sources.isNotEmpty()
                    )
                ) {
                    val judgeStarted = System.currentTimeMillis()
                    val checkReply = withContext(Dispatchers.IO) {
                        LlmClient.ask(
                            message = CentralBrain.verificationPrompt(prompt, reply, sources, chatMode),
                            apiKey = keyOf(judge.provider),
                            provider = judge.provider,
                            history = emptyList(),
                            modelOverride = judge.model,
                            accountId = accountId(),
                            image = null,
                            systemPrompt = LLM_VERIFY_PROMPT,
                            readTimeoutMs = minOf(
                                25_000L,
                                (deadline - System.currentTimeMillis()).coerceAtLeast(5_000L)
                            ).toInt(),
                            chatModeHint = chatMode,
                            via = judge.via
                        )
                    }
                    val verdict = CentralBrain.parseVerdict(checkReply)
                    val judgeOk = !LlmClient.isErrorReply(checkReply) && verdict.ok
                    SmartRouter.record(judge, judgeOk, System.currentTimeMillis() - judgeStarted)
                    if (!judgeOk) {
                        val note = verdict.reason.ifBlank { "لم تتأكد صحة الإجابة" }
                        val attempts = listOf(
                            AnswerAttempt(answeredBy.provider, true, "الإجابة الأولى"),
                            AnswerAttempt(judge.provider, false, note)
                        )
                        val fixPrompt = prompt + "\n\n" + CentralBrain.continuationBlock(attempts) +
                            "\n\nملاحظات المدقق:\n" + note +
                            if (verdict.corrected.isNotBlank()) {
                                "\n\nنسخة مصححة مقترحة (راجعها ولا تنسخها حرفياً إن كانت خاطئة):\n" +
                                    verdict.corrected.take(4000)
                            } else {
                                ""
                            }
                        val fixed = withContext(Dispatchers.IO) {
                            LlmClient.ask(
                                message = fixPrompt,
                                apiKey = keyOf(answeredBy.provider),
                                provider = answeredBy.provider,
                                history = requestHistory,
                                modelOverride = answeredBy.model,
                                accountId = accountId(),
                                image = null,
                                systemPrompt = systemPrompt +
                                    if (sources.isNotEmpty()) "\n\n" + LLM_GROUNDED_RULES else "",
                                readTimeoutMs = minOf(
                                    30_000L,
                                    (deadline - System.currentTimeMillis()).coerceAtLeast(5_000L)
                                ).toInt(),
                                chatModeHint = chatMode,
                                via = answeredBy.via
                            )
                        }
                        val fixedOk = !LlmClient.isErrorReply(fixed) &&
                            !AnswerGuard.isLowQuality(fixed, kind, prompt) &&
                            !CentralBrain.repeatsQuestion(fixed, mutableSetOf(), session.pendingQuestion)
                        if (fixedOk) {
                            reply = fixed
                            used = answeredBy
                        } else if (verdict.corrected.isNotBlank() &&
                            !verdict.corrected.equals(reply, ignoreCase = true) &&
                            !AnswerGuard.isLowQuality(verdict.corrected, kind, prompt)
                        ) {
                            reply = verdict.corrected
                            used = judge
                            reply += "\n\nدقّق العقل المركزي الإجابة واعتمد النسخة المصححة."
                        } else {
                            reply += "\n\nتحقق العقل المركزي: " + note.take(240)
                        }
                    }
                }
            }
            if (used == null && failed.size > 1) {
                reply += "\n\n(جرّبت بالترتيب: " + failed.joinToString("، ") + ")"
            }
            var consensusPercent = -1
            if (central && !opsDone && used != null && kind == TaskKind.FACTUAL &&
                prefs.getBoolean("consensus", false) &&
                image == null && !prompt.contains("محتوى الملف (")
            ) {
                val usedRoute = used
                if (usedRoute != null) {
                    val secondRoute = plan.firstOrNull {
                        it != usedRoute && SmartRouter.isReliableModel(it.provider, it.model)
                    } ?: plan.firstOrNull { it != usedRoute }
                    if (secondRoute != null) {
                        val started = System.currentTimeMillis()
                        val secondReply = withContext(Dispatchers.IO) {
                            LlmClient.ask(
                                message = if (WebChatRuntime.handles(secondRoute.provider)) llmPromptWeb else llmPrompt,
                                apiKey = keyOf(secondRoute.provider),
                                provider = secondRoute.provider,
                                history = history,
                                modelOverride = secondRoute.model,
                                accountId = accountId(),
                                image = null,
                                systemPrompt = systemPrompt,
                                readTimeoutMs = minOf(
                                    30_000L,
                                    (deadline - System.currentTimeMillis()).coerceAtLeast(5_000L)
                                ).toInt(),
                                chatModeHint = chatMode,
                                via = secondRoute.via
                            )
                        }
                        val secondError = LlmClient.isErrorReply(secondReply)
                        val secondLow = !secondError &&
                            AnswerGuard.isLowQuality(secondReply, kind, prompt)
                        SmartRouter.record(
                            secondRoute,
                            !secondError && !secondLow,
                            System.currentTimeMillis() - started
                        )
                        if (!secondError && !secondLow && secondReply.isNotBlank()) {
                            val percent = Consensus.compare(reply, secondReply)
                            val synthesisMessage = buildString {
                                append("السؤال:\n").append(prompt)
                                if (sources.isNotEmpty()) {
                                    append("\n\n")
                                    append(WebGrounding.contextBlock(sources, devMode = true))
                                }
                                append("\n\nالإجابة أ:\n").append(reply)
                                append("\n\nالإجابة ب:\n").append(secondReply)
                                append("\n\nأعد الإجابة النهائية الموحدة.")
                            }
                            val synthesized = withContext(Dispatchers.IO) {
                                LlmClient.ask(
                                    message = synthesisMessage,
                                    apiKey = keyOf(usedRoute.provider),
                                    provider = usedRoute.provider,
                                    history = emptyList(),
                                    modelOverride = usedRoute.model,
                                    accountId = accountId(),
                                    image = null,
                                    systemPrompt = LLM_CONSENSUS_PROMPT + answerLengthSuffix() +
                                        if (sources.isNotEmpty()) "\n\n" + LLM_GROUNDED_RULES else "",
                                    readTimeoutMs = minOf(
                                        30_000L,
                                        (deadline - System.currentTimeMillis()).coerceAtLeast(5_000L)
                                    ).toInt(),
                                    chatModeHint = chatMode,
                                    via = usedRoute.via
                                )
                            }
                            consensusPercent = percent
                            if (!LlmClient.isErrorReply(synthesized) &&
                                !AnswerGuard.isLowQuality(synthesized, kind, prompt)
                            ) {
                                reply = synthesized
                            } else {
                                reply += "\n\n🧩 " + Consensus.label(percent) +
                                    " (" + percent + "%) بين إجابتين؛ عُرضت الإجابة الأقوى."
                            }
                        }
                    }
                }
            }
            val via = if (mediaDirect) {
                "🎬 تشغيل مباشر"
            } else used?.let { route ->
                // البروكسي المحلي لا يعرض موديله الافتراضي؛ نعرض المزود الخلفي الفعلي في اليدوي،
                // وفي التلقائي نُبقي القرار للعقل المركزي بدل الإيحاء بمزود ثابت.
                val routeLabel = if (route.provider == RoutePolicy.LOCAL_PROXY) {
                    if (auto) {
                        "Lion AI"
                    } else {
                        val backend = LocalAIProxy.backendProvider(prefs)
                        val model = RoutePolicy.modelFor(prefs, backend)
                            .ifBlank { providerInfo(backend).defaultModel }
                        RoutePolicy.shortName(backend) + " · " + model + " · محلي"
                    }
                } else if (auto) {
                    // التلقائي: لا يظهر اسم مزود ولا موديل، فقط توقيع هادئ.
                    "Lion AI"
                } else {
                    SmartRouter.label(route, null)
                }
                routeLabel +
                    (if (sources.isNotEmpty()) " · مصادر ويب" else "") +
                    (if (toolNames.isNotEmpty()) " · 🧰 " + toolNames.distinct().take(4).joinToString("، ") else "") +
                    (if (agentAsked) " · 💬 بانتظار ردك" else "") +
                    (if (consensusPercent >= 0) " · 🧩 " + consensusPercent + "%" else "")
            }
            // LION-APP-1: ما بُثّ من الصفحة قبل انقطاع الرد يُحفظ في المحادثة بدل أن يختفي مع رسالة الخطأ.
            val streamedPartial = livePartial[chatId].orEmpty().trim()
            if (!agentRequested && streamedPartial.length > 80 && !sawFalseClaim && LlmClient.isErrorReply(reply)) {
                reply = streamedPartial + "\n\n— انقطع الرد قبل اكتماله: " +
                    reply.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().removePrefix("⚠️").trim().take(160)
            }
            toolStatus.remove(chatId)
            agentProgress.remove(chatId)
            pageEvents.remove(chatId)
            livePartial.remove(chatId)
            // الجلسة تبقى فقط إذا لم تُقبل إجابة مكتملة أو كان هناك سؤال معلّق؛ اكتمال المهمة يصفّرها.
            if (standalone) {
                // سؤال مستقل: لا يُنهي ولا يمسح مهمة معلّقة.
            } else if (used != null && agentComplete && session.pendingQuestion == null) {
                AgentSessions.clear(prefs, chatId)
            } else if (!session.hasWork()) {
                AgentSessions.clear(prefs, chatId)
            }
            // Lion-1 يتعلّم محلياً من إجابات المزودين الأخرى (دردشة بلا أدوات فقط، وبعد فلترة الأسرار والأسماء).
            val learnRoute = used
            if (learnRoute != null && !agentRequested && image == null && !opsDone) {
                val learnReply = reply
                val learnUrls = sources.map { it.url }
                scope.launch(Dispatchers.IO) {
                    runCatching { LionLearn.observe(prefs, prompt, learnReply, learnRoute.provider, learnUrls) }
                }
            }
            // LION-MEDIA-CARDS: بطاقات التشغيل (يوتيوب أولاً + مواقعك) تظهر على الشاشة حتى لو لم يكتب المزود علامة.
            if (mediaBuilt.picks.isNotEmpty()) {
                reply = com.lion.ai.media.MediaAutoBlock.ensureCards(reply, mediaBuilt.picks)
            } else if (SearchPaths.mediaHint(chatMode, image != null, prompt, reply)) {
                // LION-PATH-SPLIT: طلب تشغيل في الوضع العام بلا بطاقة ولا علامة وسائط:
                // إشارة انتقال واضحة إلى وضع الميديا بدل كتلة بحث ثقيلة تُبطئ كل سؤال عام.
                reply = reply.trimEnd() + "\n\n" + SearchPaths.MEDIA_MODE_HINT
            }
            // LION-ORCHESTRATOR: إغلاق آلة الحالة قبل عرض الرد النهائي — SUCCEEDED فقط حين
            // بلغ الرد فعلاً؛ وسبب الفشل (رد فارغ/تعطّل المزود/مهمة ناقصة) يُسجّل في
            // سجل التتبّع لقراءته من لوحة المراقبة. (المتغيّرات من نطاق الحلقة الخارجية.)
            val traceFail = when {
                reply.isBlank() -> "empty_reply"
                agentStalled -> "promise_stall"
                !agentComplete -> "agent_incomplete"
                else -> ""
            }
            Orchestrator.finish(
                prefs,
                traceId,
                ok = traceFail.isEmpty(),
                provider = plan.firstOrNull()?.provider.orEmpty(),
                failure = traceFail
            )
            val newMessage = Message(
                reply,
                false,
                ytUrl,
                ytmUrl,
                anghamiUrl,
                browserUrl,
                via = via,
                sources = if (used != null && chatMode != ChatMode.CODE) sources else emptyList(),
                // خلاصة النظام في حقلها الخاص: رد المزود يظهر كاملاً ومستقلاً، والخلاصة بطاقة منفصلة تحته.
                systemNote = agentReport.removePrefix("**ملخص العمل**").trim()
            )
            val replaced = replaceIndex != null && replaceInChat(chatId, replaceIndex, newMessage)
            if (!replaced) appendToChat(chatId, newMessage)
            loadingChats[chatId] = false
            // مقاطعة مؤجلة: بعد أن حُفظت نقطة التوقف تُرسل ملاحظة المستخدم كرسالة تالية في المحادثة نفسها.
            // ملاحظة وصلت ولم تُقرأ قبل انتهاء التشغيل: تُرسل الآن كرسالة تالية (فقاعتها ظاهرة أصلاً فلا تتكرر).
            val leftover = AgentInterrupt.takeInjected(chatId)
            if (leftover != null) {
                if (chatId == currentChat) {
                    suppressUserBubble = true
                    queuedAfterRun = leftover
                }
            } else {
                AgentInterrupt.takeQueued(chatId)?.let { pending ->
                    if (chatId == currentChat) queuedAfterRun = pending
                }
            }
            // متابعة تلقائية: توقف بلا اكتمال ولا سؤال معلّق ولا إيقاف من المستخدم ⇒ نكمل من النقطة نفسها بدل انتظار «تابع».
            // ملاحظة المستخدم المنتظرة لها الأولوية، والسقف 3 دورات متتالية بلا تدخل منه.
            if (queuedAfterRun == null && chatId == currentChat && used != null && AutoResume.shouldContinue(
                    agentRan = agentRequested, standalone = standalone, complete = agentComplete, asked = agentAsked || session.pendingQuestion != null,
                    usedTools = toolNames.isNotEmpty(), stopRequested = AgentInterrupt.isPending(chatId),
                    replyText = reply + "\n" + agentReport, doneSoFar = autoResumes[chatId] ?: 0,
                    stalled = agentStalled
                )
            ) {
                autoResumes[chatId] = (autoResumes[chatId] ?: 0) + 1
                suppressUserBubble = true
                queuedAfterRun = "تابع"
            }
            if (autoSpeak && chatId == currentChat) {
                tts?.speak(reply.take(500), TextToSpeech.QUEUE_FLUSH, null, null)
            }
            if (used != null) {
                val replies = ChatRepository.load(prefs, chatId)
                    .count { !it.isUser && !LlmClient.isErrorReply(it.text) }
                if (replies == 1) generateTitle(chatId, false)
            }
        }
    }

    /** يوقف توليد الرد الحالي فوراً دون حذف ما وصل منه. */
    fun stopChat() {
        val id = currentChat
        // إيقاف الانتظار التفاعلي أولاً حتى لا تُترك الحلقة معلّقة على سؤال لن يأتي ردّه.
        AgentAsk.cancel(id)
        chatJobs.remove(id)?.cancel()
        loadingChats[id] = false
        toolStatus[id] = ""
        livePartial.remove(id)
        AgentInterrupt.clear(id)
        // يلغي طلب هذه المحادثة فقط؛ طلب علامة تبويب أخرى جارٍ لا يُمَسّ.
        // ويضغط زر «إيقاف التوليد» في صفحة الموقع نفسها حتى لا يستمر المزود بالكتابة بعد الإيقاف.
        WebSessionTransport.haltGeneration(id)
    }

    fun runMediaPage(
        chatId: String, provider: String, text: String,
        image: com.lion.ai.data.ImageAttachment?, mediaPaths: List<String>
    ) {
        val prompt = text.ifBlank {
            when {
                image != null -> "استخدم الصورة المرفقة"
                mediaPaths.isNotEmpty() -> "استخدم الملف المرفق"
                else -> ""
            }
        }
        if (prompt.isBlank()) {
            appendToChat(chatId, Message("✍️ اكتب وصف المطلوب مع الملف المرفق.", false))
            return
        }
        loadingChats[chatId] = true
        toolStatus[chatId] = "🎨 ${providerInfo(provider).shortName}: أرسل الوصف وأنتظر الناتج…"
        chatJobs[chatId] = scope.launch {
            val reply = withContext(Dispatchers.IO) {
                runCatching {
                    com.lion.ai.web.MediaPages.run(
                        prefs, provider, prompt,
                        com.lion.ai.web.MediaPages.uploads(context, image, mediaPaths), chatId
                    )
                }.getOrElse { "⚠️ ${it.message ?: it.javaClass.simpleName}" }
            }
            loadingChats[chatId] = false
            toolStatus.remove(chatId)
            appendToChat(chatId, Message(reply, false))
        }
    }

    fun runImageRequest(chatId: String, text: String, earlier: List<String>) {
        val provider = selectedProvider
        loadingChats[chatId] = true
        toolStatus[chatId] = "🎨 أولّد الصورة…"
        chatJobs[chatId] = scope.launch {
            val reply = withContext(Dispatchers.IO) {
                val request = com.lion.ai.media.ImageAsk.context(text, earlier)
                val written = runCatching {
                    LlmClient.ask(
                        message = com.lion.ai.media.ImageAsk.instruction(request),
                        apiKey = keyOf(provider), provider = provider, history = emptyList(),
                        accountId = accountId(), chatId = chatId
                    )
                }.getOrDefault("")
                val (width, height) = com.lion.ai.media.ImageAsk.size(request)
                runCatching {
                    com.lion.ai.tools.MediaGen.generateImage(
                        com.lion.ai.tools.ToolContext(context, prefs, true, chatId, ChatMode.MEDIA),
                        org.json.JSONObject()
                            .put("prompt", com.lion.ai.media.ImageAsk.pick(written, request))
                            .put("width", width).put("height", height)
                    )
                }.getOrElse { "⚠️ لم تُولَّد الصورة: ${it.message ?: it.javaClass.simpleName}" }
            }
            loadingChats[chatId] = false
            toolStatus.remove(chatId)
            appendToChat(chatId, Message(reply, false))
        }
    }

    fun runMediaAction(
        chatId: String, kind: com.lion.ai.media.MediaAct.Kind, text: String,
        image: com.lion.ai.data.ImageAttachment?, mediaPaths: List<String>, earlier: List<String>
    ) {
        loadingChats[chatId] = true
        toolStatus[chatId] = "🎬 أجلب الملفات وأعالجها…"
        chatJobs[chatId] = scope.launch {
            val reply = withContext(Dispatchers.IO) {
                runCatching {
                    val act = com.lion.ai.media.MediaAct
                    val paths = com.lion.ai.media.MediaPaths
                    val tools = com.lion.ai.tools.ToolContext(context, prefs, true, chatId, ChatMode.MEDIA)
                    val attachedImage = image?.let {
                        val root = com.lion.ai.tools.FileTools.root(context).toString()
                        val dir = java.io.File(root, "media").apply { mkdirs() }
                        val file = java.io.File(dir, "attach-${System.currentTimeMillis()}.${it.mime.substringAfter('/')}")
                        file.writeBytes(android.util.Base64.decode(it.base64, android.util.Base64.DEFAULT))
                        "media/${file.name}"
                    }
                    val videos = paths.VIDEO_EXT
                    val sounds = paths.AUDIO_EXT
                    fun attached(ext: Set<String>) = mediaPaths.lastOrNull { paths.extensionOf(it) in ext }
                    val picture = attachedImage ?: attached(act.IMAGES) ?: act.latest(earlier, act.IMAGES)
                    when (kind) {
                        com.lion.ai.media.MediaAct.Kind.EXTRACT_AUDIO -> {
                            val link = com.lion.ai.media.AudioSource.url(text)
                            val song = com.lion.ai.media.AudioSource.query(text)
                            val video = attached(videos)
                                ?: if (link == null && song == null) act.latest(earlier, videos) else null
                            if (video != null) {
                                com.lion.ai.tools.MediaDirect.extractAudio(tools, video)
                            } else {
                                val got = com.lion.ai.tools.MediaDirect.fetchAudio(tools, link, song)
                                com.lion.ai.tools.MediaDirect.deliverAudio(tools, got.first, got.second)
                            }
                        }
                        com.lion.ai.media.MediaAct.Kind.MAKE_VIDEO -> {
                            val link = com.lion.ai.media.AudioSource.url(text)
                            val song = com.lion.ai.media.AudioSource.query(text)
                            val wantsSound = text.contains("صوت") || text.contains("أغني") ||
                                text.contains("اغني") || text.contains("موسيق")
                            val wantsLogo = text.contains("شعار") || text.contains("لوغو") || text.contains("logo", true)
                            val logo = if (wantsLogo) attachedImage ?: attached(act.IMAGES) else null
                            val own = if (logo != null) act.latest(earlier, act.IMAGES) else picture
                            // «معبّر» أو بلا صورة: نولّد مشاهد من موضوع الطلب.
                            val expressive = text.contains("معبر") || text.contains("تعبر") || own == null
                            var scenes = if (expressive && attachedImage == null) {
                                val topic = song ?: text
                                (1..4).mapNotNull { index ->
                                    val made = com.lion.ai.tools.MediaGen.generateImage(
                                        tools,
                                        org.json.JSONObject()
                                            .put("prompt", "cinematic emotional scene $index, no text, about: $topic")
                                            .put("width", 1280).put("height", 720)
                                    )
                                    act.latest(listOf(made), act.IMAGES)
                                }
                            } else emptyList()
                            if (scenes.isEmpty()) scenes = listOfNotNull(own)
                            if (scenes.isEmpty()) error("تعذّر توليد الصور؛ أرفق صورة وأعد الطلب.")
                            if (logo != null) {
                                scenes = scenes.map { com.lion.ai.tools.MediaDirect.withLogo(tools, it, logo) }
                            }
                            var title = ""
                            // المرفق أولاً، ثم الرابط أو اسم الأغنية، ثم آخر صوت في المحادثة.
                            val sound = attached(sounds) ?: attached(videos) ?: if (link != null || song != null) {
                                val got = com.lion.ai.tools.MediaDirect.fetchAudio(tools, link, song)
                                title = "\n🎵 " + got.second
                                got.first
                            } else if (wantsSound) {
                                act.latest(earlier, sounds) ?: act.latest(earlier, videos)
                                    ?: error("اكتب اسم الأغنية أو الصق رابطها في الطلب نفسه.")
                            } else ""
                            com.lion.ai.tools.MediaDirect.video(
                                tools, scenes.first(), sound, act.seconds(text), scenes.drop(1)
                            ) + title
                        }
                        com.lion.ai.media.MediaAct.Kind.TEXT_IMAGE -> com.lion.ai.tools.MediaDirect.textImage(
                            tools, act.overlayText(text).orEmpty(),
                            if (attachedImage != null || text.contains("الصورة") || text.contains("الصوره")) {
                                picture.orEmpty()
                            } else ""
                        )
                    }
                }.getOrElse { "⚠️ ${it.message ?: it.javaClass.simpleName}" }
            }
            loadingChats[chatId] = false
            toolStatus.remove(chatId)
            appendToChat(chatId, Message(reply, false))
        }
    }

    fun sendMessage() {
        // إجابة على سؤال الوكيل [[ASK]] داخل نفس حلقة التنفيذ: تُسلَّم للحلقة الجارية
        // بدل بدء دور جديد، فتبقى الخطوات المنفذة والسياق وإذن الكتابة كما هي.
        if (AgentAsk.isWaiting(currentChat)) {
            val answer = input.trim()
            if (answer.isEmpty()) {
                toolStatus[currentChat] = "💬 اكتب ردّك أو قرارك لي أكمل من هذه النقطة"
                return
            }
            val askedChat = currentChat
            val delivered = AgentAsk.deliver(askedChat, answer)
            messages = messages + Message(answer, true)
            input = ""
            saveCurrent()
            toolStatus[askedChat] = if (delivered) {
                "▶️ وصل ردّك — أتابع المهمة من النقطة نفسها دون فقدان أي خطوة"
            } else {
                "💬 لم يصل السؤال للحلقة (توقفت)، سأتابع من نقطة التوقف المحفوظة"
            }
            return
        }
        if (loadingChats[currentChat] == true) {
            val note = input.trim()
            if (note.isNotEmpty() && attachment == null && imageAttachment == null) {
                val chatId = currentChat
                if (AgentInterrupt.deniesChanges(note)) {
                    // رفضك للتعديل يُلغي إذن الكتابة فوراً (حتى لو مُنح سابقاً) قبل أي أداة تالية.
                    PermissionStore.revokeWrite(prefs, chatId)
                    AgentInterrupt.revokeWrite(chatId)
                }
                if (AgentInterrupt.isHardStop(note)) {
                    // أمر إيقاف صريح: إيقاف فوري كامل (المحادثة + صفحة المزود)، بلا انتظار «نقطة آمنة».
                    stopChat()
                    messages = messages + Message(note, true) +
                        Message("⏹ تم الإيقاف فوراً. حُفظ ما أُنجز، ولن أنفّذ أي خطوة أخرى حتى تطلب. قل «أكمل» للمتابعة من النقطة نفسها أو اكتب ما تريد.", false)
                    input = ""
                    saveCurrent()
                } else {
                    // ملاحظة/سؤال/تصحيح: لا يتوقف العمل ولا تُلغى خطوة المزود الجارية. تُحفظ وتُقرأ عند أقرب نقطة آمنة
                    // بين خطوتين ثم يتابع الوكيل دون «أكمل» (إن انتهى التشغيل قبل قراءتها تُرسل كرسالة تالية).
                    AgentInterrupt.inject(chatId, note)
                    messages = messages + Message(note, true)
                    input = ""
                    saveCurrent()
                    toolStatus[chatId] = "💬 وصلت ملاحظتك — سأقرؤها عند أقرب نقطة آمنة وأتابع العمل دون توقف"
                }
            }
            return
        }
        val text = input.trim()
        val file = attachment
        val image = imageAttachment
        if (text.isEmpty() && file == null && image == null && attachedMedia.isEmpty()) return
        // مزود الوسائط: صفحة اختارها المستخدم من «مزودات الوسائط» لوضع الميديا فقط
        // (بلا صفحات = الميديا تعمل بمزودك العادي مع يوتيوب والأدوات والخدمات).
        val mediaTarget = if (currentMode == ChatMode.MEDIA && useMediaPage) com.lion.ai.web.MediaPages.active(prefs) else null
        if (mediaTarget == null && !RoutePolicy.isManual(prefs) && !com.lion.ai.agent.AutoProviderPool.isValid(prefs)) {
            toast("اختر من 5 إلى 10 مزودين للوضع التلقائي، أو اختر مزوداً يدوياً")
            showModelSheet = true
            return
        }

        // تحية فورية للمزودات API فقط. جلسات الويب يجب أن تصل للموقع حتى للرسائل القصيرة.
        if (mediaTarget == null && currentMode != ChatMode.DIRECT && file == null && image == null && !WebChatRuntime.handles(selectedProvider)) {
            (QuickReply.forText(text) ?: ToolsStatusReply.forText(text, currentMode, prefs))?.let { quick ->
                val reply = replyingTo
                replyingTo = null
                messages = messages + Message(text, true, replyTo = reply?.text) + Message(quick, false, via = "⚡ رد فوري")
                input = ""
                saveCurrent()
                return
            }
        }

        val kind = SmartRouter.classify(text, image != null, file?.text?.length ?: 0, file?.name)
        // عزل وقت التشغيل: لا تنفيذ برمجي صامت في وضع عام/تعلّم. نطلب ترقية صريحة أولاً.
        if (mediaTarget == null && currentMode != ChatMode.CODE && currentMode != ChatMode.DIRECT && file == null && image == null && attachedMedia.isEmpty() &&
            !prefs.getBoolean("tools_everywhere", true) &&
            ModeGuard.looksLikeCodingRequest(text, kind)
        ) {
            promotionRequest = text
            return
        }
        // دردشات الويب والموديلات بلا رؤية لا تستقبل الصور مباشرة: نحوّل الصور إلى نص بموديل رؤية (OCR + وصف).
        // دردشات الويب تستقبل الصورة كملف مرفق فعلي (WebSessionTransport.WebFile) ما لم يُطفأ الإعداد.
        // لا نرفض الرفع أبداً: إن لم يتوفر مزود رؤية نستخدم OCR المحلي كطبقة احتياط (انظر الإرسال أدناه).
        val webUpload = image != null && !autoRoute && WebChatRuntime.handles(selectedProvider) &&
            prefs.getBoolean("web_upload_files", true)
        // طلب عمل على الصورة (تعديل/تصميم) يذهب للوكيل بأدواته لا إلى المحرر اليدوي.
        val imageWork = image != null && currentMode != ChatMode.DIRECT && ImageIntent.wantsImageWork(text)
        val imageAsText = currentMode != ChatMode.DIRECT && image != null && (imageWork || !webUpload) && (
            imageWork || (autoRoute || WebChatRuntime.handles(selectedProvider)) ||
                (!autoRoute && !LlmClient.supportsVision(selectedProvider, prefs.getString("model_$selectedProvider", "") ?: ""))
            )

        val displayText = buildString {
            if (text.isNotEmpty()) append(text)
            if (file != null) {
                if (isNotEmpty()) append('\n')
                append("📎 ").append(file.name)
            }
            if (image != null) {
                if (isNotEmpty()) append('\n')
                append("🖼️ ").append(image.displayName())
            }
            // الصور المرفقة تُعرض في فقاعة المستخدم نفسها (بطاقة صورة حقيقية لا اسم ملف)،
            // والصوت/الفيديو يُدرجان كعلامة [[MEDIA:]] فتُشغَّل بضغطة داخل الدردشة.
            image?.all()?.forEach { img ->
                img.path?.let { p ->
                    if (isNotEmpty()) append('\n')
                    append("[[FILE:").append(p).append("]]")
                }
            }
            attachedMedia.forEach { p ->
                if (isNotEmpty()) append('\n')
                append("[[MEDIA:").append(p).append("]]")
            }
        }
        val fileText = file?.text.orEmpty()
        val selectedFileText = if (currentMode != ChatMode.DIRECT && file != null && fileText.length > 18_000) {
            LocalRag.select(fileText, text.ifBlank { file.name })
        } else {
            fileText
        }
        var prompt = if (file != null) {
            buildString {
                if (text.isNotEmpty()) append(text).append("\n\n")
                append("محتوى الملف (").append(file.name).append("):\n").append(selectedFileText)
                if (selectedFileText.length < fileText.length) {
                    append("\n\n[ملاحظة: الملف طويل، وأُرسلت المقاطع الأكثر صلة بالسؤال فقط.]")
                }
            }
        } else {
            text
        }
        if (prompt.isBlank() && image != null) {
            prompt = "اشرح محتوى هذه الصورة بالتفصيل."
        }

        // نستبعد رسائل الخطأ حتى لا تربك النموذج التالي، ونرسل آخر 12000 حرف فقط للسرعة
        // مع الحفاظ على بداية الحوار الصحيحة (الرسالة الأولى من المستخدم).
        // ملاحظة وصلت أثناء العمل وتُرسل الآن: فقاعتها موجودة أصلاً، فنستثنيها من السياق كي لا تتكرر مع الطلب.
        val historySource = if (suppressUserBubble) {
            val idx = messages.indexOfLast { it.isUser && it.text == text }
            if (idx >= 0) messages.toMutableList().also { it.removeAt(idx) } else messages
        } else {
            messages
        }
        // LION-INPUT-PERF: بناء سياق المحادثة كان متزامناً على الخيط الرئيسي عند كل إرسال
        // فيجمّد الإدخال مؤقتاً على المحادثات الطويلة. يُبنى الآن في الخلفية ويُنتظر عند الحاجة.
        val historyDeferred = scope.async(Dispatchers.IO) { contextHistory(historySource, prefs, currentChat) }

        val chatId = currentChat
        val reply = replyingTo
        replyingTo = null
        if (suppressUserBubble) {
            suppressUserBubble = false
        } else {
            autoResumes[chatId] = 0
            messages = messages + Message(displayText, true, replyTo = reply?.text)
        }
        val mediaPaths = attachedMedia
        input = ""
        attachment = null
        imageAttachment = null
        attachedMedia = emptyList()
        saveCurrent()

        val command = com.lion.ai.media.MediaAct.resume(
            text, messages.filter { it.isUser }.map { it.text }.dropLast(1)
        )
        val mediaAction = if (mediaTarget == null && currentMode == ChatMode.MEDIA) {
            com.lion.ai.media.MediaAct.kind(command)
        } else null
        if (mediaAction != null) {
            runMediaAction(chatId, mediaAction, command, image, mediaPaths, messages.map { it.text }.dropLast(1))
            return
        }

        if (image == null && mediaTarget == null && currentMode == ChatMode.MEDIA &&
            com.lion.ai.media.ImageAsk.isGenerate(text)
        ) {
            runImageRequest(chatId, text, messages.filter { it.isUser }.map { it.text }.dropLast(1))
            return
        }

        if (image == null) {
            val recalled = com.lion.ai.media.MediaRecall.reply(text, messages.filter { !it.isUser }.map { it.text }) {
                it.startsWith("https://") ||
                    com.lion.ai.media.MediaPaths.resolve(context, it).startsWith("file://")
            }
            if (recalled != null) {
                appendToChat(chatId, Message(recalled, false))
                return
            }
        }

        if (mediaTarget != null) {
            useMediaPage = false
            runMediaPage(chatId, mediaTarget.id, text, image, mediaPaths)
            return
        }

        // الوضع المباشر يسبق كل اعتراضات التطبيق (محرر الصور/أوامر الجهاز/روابط الوسائط).
        if (currentMode == ChatMode.DIRECT) {
            runDirect(chatId, prompt, { historyDeferred.await() }, image, kind)
            return
        }

        val musicKeywords = listOf("أغنية", "اغنية", "أغني", "اغني", "شغل", "موسيقى", "مغني", "مطرب", "فنان", "song", "music", "singer")
        val videoKeywords = listOf("فيلم", "مسلسل", "فلم", "movie", "film", "series", "trailer", "اعلان فيلم")
        val wantsMusic = musicKeywords.any { text.contains(it, ignoreCase = true) }
        val wantsVideo = videoKeywords.any { text.contains(it, ignoreCase = true) }
        val wantsMedia = wantsMusic || wantsVideo
        val query = text
            .replace(Regex("(أريد|اريد|شغل|أغنية|اغنية|أغني|اغني|لي|موسيقى|فيلم|مسلسل|فلم)"), "")
            .trim()
        val ytUrl = if (wantsMedia && query.isNotEmpty()) {
            "https://www.youtube.com/results?search_query=" + Uri.encode(query)
        } else {
            null
        }
        val ytmUrl = if (wantsMusic && query.isNotEmpty()) {
            "https://music.youtube.com/search?q=" + Uri.encode(query)
        } else {
            null
        }
        val anghamiUrl = if (wantsMusic && query.isNotEmpty()) {
            "https://play.anghami.com/search/" + Uri.encode(query)
        } else {
            null
        }
        val browserUrl = if (wantsMedia && query.isNotEmpty()) {
            "https://www.google.com/search?q=" + Uri.encode(query)
        } else {
            null
        }

        if (imageAsText && image != null) {
            val basePrompt = prompt
            loadingChats[chatId] = true
            toolStatus[chatId] = "🖼️ أحلّل الصور (استخراج النص + الوصف) ثم أرسلها نصاً إلى الدردشة…"
            scope.launch {
                // الترتيب: تحليل بمزود رؤية (وصف دقيق + عربية) ← ثم OCR محلي (لاتيني/أرقام، بلا مفتاح).
                // الرسالة تُرسل دائماً حتى لو فشل كلا الاستخراجين — لا إسقاط ولا رفض للرفع.
                val vision = withContext(Dispatchers.IO) { ImageToText.describe(prefs, image, text) }
                val block = if (vision != null) {
                    ImageToText.asPromptBlock(image.displayName(), vision)
                } else {
                    val ocr = withContext(Dispatchers.IO) { ImageToText.localDescribe(image) }
                    ImageToText.asLocalBlock(image.displayName(), ocr)
                }
                loadingChats[chatId] = false
                toolStatus.remove(chatId)
                val savedPaths = image.all().mapNotNull { it.path }
                // LION-MEDIA-ALL: مسار الصورة المحفوظة يُذكر دائماً مع أدوات الوسائط حتى لو لم
                // يُصنَّف الطلب «تعديل صورة»؛ بدونه يقول المزود «لم تصلني الصورة/لا أصل للملف».
                val enriched = basePrompt + "\n\n" + block +
                    (if (imageWork) ImageIntent.workBlock(savedPaths) else ImageIntent.pathBlock(savedPaths))
                runChat(chatId, enriched, historyDeferred.await(), null, ytUrl, ytmUrl, anghamiUrl, browserUrl,
                    SmartRouter.classify(enriched, false, 0, null))
            }
            return
        }

        if (file == null && image == null && ActionDetector.looksLikeCommand(text)) {
            loadingChats[chatId] = true
            scope.launch {
                val route = planFor(TaskKind.GENERAL).firstOrNull()
                if (route == null) {
                    loadingChats[chatId] = false
                    runChat(chatId, prompt, historyDeferred.await(), image, ytUrl, ytmUrl, anghamiUrl, browserUrl, kind)
                    return@launch
                }
                if (contacts.isEmpty() && hasPermission(Manifest.permission.READ_CONTACTS)) {
                    contacts = withContext(Dispatchers.IO) { loadContactsFromDevice(context) }
                }
                val parsed = withContext(Dispatchers.IO) {
                    ActionResolver.resolve(text, keyOf(route.provider), route.provider, route.model, accountId())
                }
                loadingChats[chatId] = false
                if (parsed != null) {
                    handleAction(chatId, parsed)
                } else {
                    runChat(chatId, prompt, historyDeferred.await(), image, ytUrl, ytmUrl, anghamiUrl, browserUrl, kind)
                }
            }
            return
        }

        // حارس متزامن ضد الضغط المزدوج: نعلن التحميل فوراً قبل الاستئناف غير المتزامن،
        // وإلا كان بإمكان ضغطة ثانية سريعة أن تُرسل الرسالة مرتين قبل أن يبدأ runChat.
        loadingChats[chatId] = true
        scope.launch {
            val history = historyDeferred.await()
            loadingChats[chatId] = false
            runChat(chatId, prompt, history, image, ytUrl, ytmUrl, anghamiUrl, browserUrl, kind)
        }
    }

    /** تعقيب/سؤال طارئ: يوقف الرد الجاري ثم يرسل المدخل الجديد كرسالة متابعة. */
    fun sendFollowUp() {
        if (input.isBlank() && attachment == null && imageAttachment == null) {
            stopChat()
            return
        }
        stopChat()
        sendMessage()
    }

    /** زر «إعادة» في الفقاعة: يجرّب أقوى المزودات ويستبدل الرد القديم في مكانه. */
    fun regenerate(index: Int) {
        if (loadingChats[currentChat] == true) return
        val chatId = currentChat
        val old = messages.getOrNull(index) ?: return
        if (old.isUser) return
        val userIndex = (index - 1 downTo 0).firstOrNull { messages[it].isUser } ?: return
        val userText = messages[userIndex].text.trim()
        if (userText.isBlank() || userText.contains("📎") || userText.contains("🖼️")) {
            appendToChat(
                chatId,
                Message("⚠️ لا يمكن إعادة هذه الإجابة تلقائياً لأنها تعتمد على مرفق. أعد إرسال المرفق مع طلبك.", false)
            )
            return
        }
        val history = contextHistory(messages.take(userIndex), prefs, chatId)
        val kind = SmartRouter.classify(userText, false, 0, null)
        runChat(
            chatId = chatId,
            prompt = userText,
            history = history,
            image = null,
            ytUrl = old.ytUrl,
            ytmUrl = old.ytmUrl,
            anghamiUrl = old.anghamiUrl,
            browserUrl = old.browserUrl,
            kind = kind,
            replaceIndex = index,
            forcePrecise = true
        )
    }

    LaunchedEffect(autoSendTrigger) {
        if (autoSendTrigger > 0) sendMessage()
    }

    // احتياط: أثناء فتح التطبيق نفحص المواعيد بأنفسنا (إشعار + قراءة صوتية) دون انتظار المنبه
    LaunchedEffect(Unit) {
        while (true) {
            delay(3000)
            val now = System.currentTimeMillis()
            val due = withContext(Dispatchers.IO) { Scheduler.list(prefs).filter { it.whenMillis <= now } }
            if (due.isNotEmpty()) {
                due.forEach { item ->
                    if (FiredTracker.mark(prefs, item.id, item.whenMillis)) {
                        if (now - item.whenMillis > 10 * 60_000L) {
                            ActionRunner.missed(context, item)
                        } else {
                            ActionRunner.fire(context, item)
                            if (item.kind == ActionKind.REMINDER) {
                                runCatching {
                                    context.startActivity(
                                        AlarmIntents.forReminder(
                                            context, item.id, item.text.ifBlank { "حان موعد التذكير" }, item.whenMillis
                                        )
                                    )
                                }
                            }
                        }
                        if (now - item.whenMillis <= 10 * 60_000L && item.kind != ActionKind.CALL) {
                            if (item.repeatMs > 0) Scheduler.afterFire(context, prefs, item)
                            else Scheduler.cancel(context, prefs, item.id)
                        }
                    }
                }
                scheduledItems = Scheduler.list(prefs)
            }
        }
    }

    val editing = editorImage
    if (showEditor && editing != null) {
        ImageEditorScreen(
            initial = editing,
            autoInstruction = editorInstruction,
            planEdit = { request ->
                var result: String? = null
                for (route in planFor(TaskKind.IMAGE_EDIT).take(3)) {
                    result = withContext(Dispatchers.IO) {
                        LlmClient.planImageEdit(request, keyOf(route.provider), route.provider, route.model, accountId())
                    }
                    if (result != null) break
                }
                result
            },
            onBack = {
                showEditor = false
                editorInstruction = null
            },
            onUse = { edited ->
                imageAttachment = edited
                attachment = null
                showEditor = false
                editorInstruction = null
            }
        )
        return
    }

    // مكتبة الوسائط كخيار داخل المحادثة (ورقة سفلية فوق الشاشة الحالية) — لا صفحة مستقلة
    // تحلّ محلّ الدردشة وتبدو تطبيقاً مرفقاً بلا علاقة بالتطبيق (شكوى المستخدم).
    // توضع قبل شاشة المشغّل كي تفتح فوقها أيضاً (زر «المكتبة» داخل الشاشة).
    if (showMediaLibrary) {
        MediaLibraryPickerSheet(
            sheetState = mediaLibrarySheetState,
            onDismiss = { showMediaLibrary = false },
            onPlay = { playUrl, playTitle ->
                showMediaLibrary = false
                val request = MediaScreenRoutes.request(playUrl, playTitle)
                if (request != null) mediaRequest = request
                else Toast.makeText(context, "تعذّر فتح هذا الوسيط", Toast.LENGTH_SHORT).show()
            },
            onAttach = { path ->
                // إرفاق للمحادثة: يُدرَج كعلامة [[MEDIA:المسار]] في رسالة المستخدم فيشغّله
                // أي مزود (ويب أو API) بضغطة داخل الدردشة نفسها.
                showMediaLibrary = false
                attachedMedia = (attachedMedia + path).distinct()
                Toast.makeText(context, "أُضيف إلى رسالتك: " + path.substringAfterLast('/'), Toast.LENGTH_SHORT).show()
            }
        )
    }

    // استوديو الوسائط (توليد صور/فيديو/صوت) داخل المحادثة: النتيجة تُدرَج في صندوق الكتابة
    // بضغطة، فلا يبدو التطبيق مفصولاً إلى نافذة متصفّح غريبة (شكوى المستخدم).
    val overlayUrl = webOverlayUrl
    if (overlayUrl != null) {
        WebOverlayDialog(
            url = overlayUrl,
            onDismiss = { webOverlayUrl = null },
            onInsert = { link ->
                webOverlayUrl = null
                val form = insertFormFor(link)
                input = (input.ifBlank { "" } + (if (input.isBlank()) "" else "\n") + form).trim()
                Toast.makeText(context, "أُضيف الرابط إلى رسالتك", Toast.LENGTH_SHORT).show()
            }
        )
    }

    val tvRequest = mediaRequest
    if (tvRequest != null) {
        MediaPlayerScreen(
            request = tvRequest,
            onClose = { mediaRequest = null },
            onOpenLibrary = { showMediaLibrary = true },
            onRecord = { _, playedUrl, playedTitle ->
                // تسجيل ما شُغّل من روابط خارجية ليسهل الرجوع إليه من المكتبة.
                if (playedUrl.startsWith("http")) {
                    mediaScope.launch(Dispatchers.IO) {
                        runCatching {
                            MediaStore.record(context, playedUrl, MediaLibrary.Source.IMPORTED, playedUrl, playedTitle)
                        }
                    }
                }
            }
        )
        return
    }

    if (showConnectors) {
        ConnectorsScreen(
            prefs = prefs,
            initialConnectorId = connectorFocus,
            onBack = {
                showConnectors = false
                connectorFocus = null
            },
            onOpenSettings = {
                showConnectors = false
                connectorFocus = null
                showSettings = true
            }
        )
        return
    }

    if (showGitHub) {
        GitHubScreen(
            prefs = prefs,
            onBack = { showGitHub = false },
            onOpenSettings = {
                showGitHub = false
                showSettings = true
            }
        )
        return
    }

    if (showDevTools) {
        DevToolsScreen(
            prefs = prefs,
            onBack = { showDevTools = false },
            onOpenGitHub = {
                showDevTools = false
                showGitHub = true
            },
            onOpenSettings = {
                showDevTools = false
                showSettings = true
            }
        )
        return
    }

    if (showSettings) {
        SettingsScreen(
            prefs = prefs,
            autoSpeak = autoSpeak,
            onAutoSpeakChange = {
                autoSpeak = it
                prefs.edit().putBoolean("auto_speak", it).apply()
            },
            onBack = {
                showSettings = false
                LlmClient.reloadOverrides(prefs)
                autoRoute = prefs.getBoolean("auto_route", true)
                selectedProvider = ProviderRemoval.resolve(prefs.getString("provider", "gemini") ?: "gemini")
                syncActiveTab()
            },
            onSave = {
                showSettings = false
                LlmClient.reloadOverrides(prefs)
                autoRoute = prefs.getBoolean("auto_route", true)
                selectedProvider = ProviderRemoval.resolve(prefs.getString("provider", "gemini") ?: "gemini")
                syncActiveTab()
            },
                        quickModeLabel = currentMode.short,
            currentChatMode = currentMode,
            onSelectMode = { chooseMode(it) },
            onOpenMode = {
                showSettings = false
                showModePicker = true
            },
            onOpenMedia = {
                showSettings = false
                hubCategory = HubCategory.MEDIA
            },
            onOpenMediaLibrary = {
                showSettings = false
                showMediaSheet = true
            },
            onOpenGitHub = {
                showSettings = false
                showGitHub = true
            },
            onOpenDevTools = {
                showSettings = false
                showDevTools = true
            },
            onOpenConnectors = {
                showSettings = false
                connectorFocus = null
                showConnectors = true
            }
        )
        return
    }

    
    if (showContacts) {
        ContactsScreen(
            contacts = contacts,
            onBack = { showContacts = false },
            onRequestPermission = { openContacts() },
            onSelect = { contact ->
                input = "أرسل رسالة لـ ${contact.name}: "
                showContacts = false
            }
        )
        return
    }

    if (showScheduled) {
        ScheduledScreen(
            items = scheduledItems,
            onBack = { showScheduled = false },
            onDelete = { id ->
                Scheduler.cancel(context, prefs, id)
                scheduledItems = Scheduler.list(prefs)
            }
        )
        return
    }

    if (showCommsLog) {
        CommsLogScreen(prefs = prefs, onBack = { showCommsLog = false })
        return
    }

    if (showCommsSetup) {
        CommsSetupScreen(
            contacts = contacts,
            sims = sims,
            initialSubId = com.lion.ai.agent.SimCards.preferred(context, prefs),
            onBack = { showCommsSetup = false },
            onConfirm = { req ->
                showCommsSetup = false
                com.lion.ai.agent.SimCards.remember(prefs, req.subId)
                val result = runAction(
                    req.kind,
                    Recipient(req.name, req.number, null),
                    req.text,
                    req.at,
                    "sms",
                    req.subId
                )
                appendToChat(currentChat, Message(result, false))
            }
        )
        return
    }

    if (showModelSheet) {
        ModelPickerSheet(
            sheetState = modelSheetState,
            autoRoute = autoRoute,
            selectedProvider = selectedProvider,
            enabled = { providerEnabled(prefs, it) },
            modelFor = { info ->
                if (WebChatRuntime.isWeb(info.id)) WebChatRuntime.model(prefs, info.id) else
                if (info.id == RoutePolicy.LOCAL_PROXY) {
                    // نعرض المزود الخلفي الفعلي، لا اسم البروكسي أو موديله الافتراضي.
                    val backend = LocalAIProxy.backendProvider(prefs)
                    val model = (prefs.getString("model_$backend", "") ?: "")
                        .ifBlank { providerInfo(backend).defaultModel }
                    RoutePolicy.shortName(backend) + " · " + model
                } else {
                    (prefs.getString("model_${info.id}", "") ?: "").ifBlank { info.defaultModel }
                }
            },
            modelsFor = { info ->
                // مواقع الويب والوكيل المحلي وLion Chat بلا قائمة موديلات: صف واحد يختارها مباشرة.
                if (WebChatRuntime.handles(info.id) || WebChatRuntime.isWeb(info.id) ||
                    info.id == RoutePolicy.LOCAL_PROXY || info.group == ProviderGroup.LION
                ) emptyList() else ModelCatalog.options(info, ModelCatalog.cached(prefs, info.id))
            },
            onOpenPage = { info ->
                showModelSheet = false
                info.webviewUrl?.let { url ->
                    runCatching {
                        context.startActivity(
                            Intent(context, ArenaActivity::class.java).putExtra(ArenaActivity.EXTRA_URL, url)
                        )
                    }
                }
            },
            onChooseModel = { info, model ->
                // اختيار فردي مباشر: الموديل والمزود معاً من الصندوق نفسه، وبلا تفعيل التلقائي.
                prefs.edit()
                    .putString("model_${info.id}", model)
                    .putString("provider", info.id)
                    .putBoolean("auto_route", false)
                    .apply()
                runCatching { LlmClient.reloadOverrides(prefs) }
                selectedProvider = info.id
                autoRoute = false
                showModelSheet = false
                syncActiveTab()
            },
            onDismiss = { showModelSheet = false },
            onChooseAuto = {
                // التلقائي = العقل المركزي يدير المزودات مباشرة. لا نغيّر مزودك
                // المحفوظ حتى يعود إليه الوضع اليدوي كما هو.
                prefs.edit().putBoolean("auto_route", true).apply()
                autoRoute = true
                showModelSheet = false
                syncActiveTab()
            },
            onChooseProvider = { info ->
                if (com.lion.ai.web.MediaPages.isMediaPage(info.id)) {
                    // صفحة الوسائط تصبح مزود وضع الميديا فقط؛ مزود الدردشة العام لا يتغير.
                    com.lion.ai.web.MediaPages.setActive(prefs, info.id)
                    chooseMode(ChatMode.MEDIA)
                    showModelSheet = false
                } else if (WebChatRuntime.handles(info.id)) {
                    // مزودات ويب حقيقية: الاختيار يجعلها هي المزود، لا يفتح صفحتها.
                    prefs.edit()
                        .putString("provider", info.id)
                        .putBoolean("auto_route", false)
                        .putBoolean(WebChatRuntime.ENABLED, true)
                        .putBoolean("web_chat_enabled_${info.id}", true)
                        .apply()
                    LlmClient.reloadOverrides(prefs)
                    selectedProvider = info.id
                    autoRoute = false
                    showModelSheet = false
                    syncActiveTab()
                } else if (info.group == ProviderGroup.MEDIA && info.webviewUrl != null) {
                    // استوديو وسائط: يفتح داخل المحادثة (نافذة علوية) لا كتطبيق متصفّح منفصل.
                    showModelSheet = false
                    webOverlayUrl = info.webviewUrl
                } else {
                    // اختيار المزود الفردي مباشرة؛ لا يمس إعداد الخادم المحلي إطلاقاً.
                    prefs.edit()
                        .putString("provider", info.id)
                        .putBoolean("auto_route", false)
                        .apply()
                    selectedProvider = info.id
                    autoRoute = false
                    showModelSheet = false
                    syncActiveTab()
                }
            },
            onOpenSettings = {
                showModelSheet = false
                showSettings = true
            },
            canProbe = { (it.group == ProviderGroup.API && it.id != RoutePolicy.LOCAL_PROXY) || WebChatRuntime.isWeb(it.id) }
        )
    }

    if (showWebSheet) {
        WebPickerSheet(
            sheetState = webSheetState,
            onDismiss = { showWebSheet = false },
            onOpen = { url ->
                context.startActivity(Intent(context, ArenaActivity::class.java).putExtra("ARENA_URL", url))
            }
        )
    }

    if (showMediaSheet) {
        MediaPickerSheet(
            sheetState = mediaSheetState,
            onDismiss = { showMediaSheet = false },
            onOpen = { url ->
                // متصفح كامل (نوافذ دخول منبثقة + تحميل) بدل WebView مبسّط تفشل معه صفحات الوسائط.
                runCatching {
                    context.startActivity(
                        Intent(context, ArenaActivity::class.java).putExtra(ArenaActivity.EXTRA_URL, url)
                    )
                }
            },
            onPlayUrl = { url ->
                // تشغيل مباشر: الصوت/الفيديو يبدأ في المشغّل المشترك وتبقى المحادثة مكانها،
                // ويوتيوب/الصفحات تُفتح في الشاشة الموحّدة. الزمن: استجابة فورية بلا مغادرة.
                // المسارات النسبية من المكتبة تُحلّ أولاً إلى file:// مطلق.
                val resolved = MediaPaths.resolve(context, url)
                if (!MediaPlayback.play(context, resolved)) MediaScreenHost.play(resolved)
            },
            onOpenLibrary = { showMediaLibrary = true }
        )
    }

    val hub = hubCategory
    if (hub != null) {
        ProviderHubSheet(
            sheetState = hubSheetState,
            category = hub,
            prefs = prefs,
            selectedProvider = selectedProvider,
            gatewayMode = gatewayMode,
            gatewayEnabled = gatewayEnabled,
            onDismiss = { hubCategory = null },
            onSelectProvider = { id ->
                if (com.lion.ai.web.MediaPages.isMediaPage(id)) {
                    // صفحة الوسائط تُختار كمزود لوضع الميديا فقط ولا تستبدل مزود الدردشة العام.
                    com.lion.ai.web.MediaPages.setActive(prefs, id)
                    chooseMode(ChatMode.MEDIA)
                } else {
                    prefs.edit()
                        .putString("provider", id)
                        .putBoolean("auto_route", false)
                        .apply()
                    // اختيار مزود ويب صريحاً يعني تفعيل جلسته للشات مباشرة،
                    // وإلا فسيرفضه المسار بانتظار تفعيل يدوي من بطاقة Lion Chat.
                    if (WebChatRuntime.handles(id)) {
                        prefs.edit()
                            .putBoolean(WebChatRuntime.ENABLED, true)
                            .putBoolean("web_chat_enabled_$id", true)
                            .apply()
                        LlmClient.reloadOverrides(prefs)
                    }
                    selectedProvider = id
                    autoRoute = false
                }
                when (hub) {
                    HubCategory.EXTERNAL -> {
                        // اختيار مزود من نافذة الخادم الخارجي يفعّل قناته مع ترك
                        // بقية القنوات على حالها (يمكن تشغيلها كلها معاً).
                        ServerRegistry.enableFromHub(prefs, ServerRegistry.BUILTIN_GATEWAY)
                        gatewayMode = WebGateway.load(prefs).mode
                        gatewayEnabled = true
                    }
                    HubCategory.LOCAL -> {
                        ServerRegistry.enableFromHub(prefs, ServerRegistry.BUILTIN_LOCAL)
                    }
                    HubCategory.INDEPENDENT -> {
                        ServerRegistry.setDirectFirst(prefs, true)
                    }
                    else -> Unit
                }
                hubCategory = null
                syncActiveTab()
            },
            onOpenWeb = { url ->
                hubCategory = null
                webOverlayUrl = url
            },
            onGatewayEnabled = { value ->
                if (value) ServerRegistry.enableFromHub(prefs, ServerRegistry.BUILTIN_GATEWAY)
                else ServerRegistry.setOn(prefs, ServerRegistry.BUILTIN_GATEWAY, false)
                gatewayEnabled = value
                gatewayMode = WebGateway.load(prefs).mode
            },
            onGatewayMode = { value ->
                when (value) {
                    WebGateway.MODE_OFF -> ServerRegistry.selectMode(prefs, off = true)
                    WebGateway.MODE_ONLY -> {
                        ServerRegistry.selectMode(prefs, off = false)
                        ServerRegistry.setDirectFirst(prefs, false)
                    }
                    else -> {
                        ServerRegistry.selectMode(prefs, off = false)
                        ServerRegistry.setDirectFirst(prefs, true)
                    }
                }
                gatewayMode = WebGateway.load(prefs).mode
            },
            onOpenSettings = {
                hubCategory = null
                showSettings = true
            },
            onChanged = {
                // أي تغيير في القنوات أو الخوادم ينعكس فوراً على الشريط السفلي.
                gatewayEnabled = providerEnabled(prefs, WebGateway.ENABLED_ID)
                gatewayMode = WebGateway.load(prefs).mode
            }
        )
    }

    LaunchedEffect(queuedAfterRun, loadingChats[currentChat]) {
        val pending = queuedAfterRun
        if (pending != null && loadingChats[currentChat] != true) {
            queuedAfterRun = null
            input = pending
            sendMessage()
        }
    }
    // derivedStateOf: لا يُعاد تركيب الواجهة كلها مع كل رمز يصل من البث (سبب بطء/عدم استجابة الأزرار أثناء الرد).
    val liveBucket by remember { derivedStateOf { (livePartial[currentChat]?.length ?: 0) / 40 } }
    val liveOn by remember { derivedStateOf { (livePartial[currentChat]?.length ?: 0) > 0 } }
    LaunchedEffect(messages.size, loadingChats[currentChat], liveBucket, liveOn) {
        val loadingNow = loadingChats[currentChat] == true
        val extra = if (!loadingNow) 0 else if (liveOn) 2 else 1
        val count = messages.size + extra
        if (count > 0) {
            // أثناء البث نتبع النص بلا حركة متراكمة؛ وبعده الحركة الهادئة المعتادة.
            if (liveOn) listState.scrollToItem(count - 1) else listState.animateScrollToItem(count - 1)
        }
    }



    if (showModePicker) {
        ModePickerDialog(
            current = currentMode,
            onDismiss = { showModePicker = false },
            onSelect = { selected ->
                showModePicker = false
                chooseMode(selected)
            }
        )
    }

    val promotion = promotionRequest
    if (promotion != null) {
        PromotionDialog(
            mode = currentMode,
            onDismiss = { promotionRequest = null },
            onPromote = {
                if (promotion.isNotBlank()) {
                    chooseMode(ChatMode.CODE)
                    input = promotion
                    promotionRequest = null
                    autoSendTrigger += 1
                }
            }
        )
    }

    val renaming = renameTarget
    if (renaming != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = Color(0xFF1A1A1A),
            title = { Text("تغيير اسم المحادثة", color = Color(0xFFEDEDED)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFEDEDED),
                        unfocusedBorderColor = Color(0xFF2A2A2A),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Color(0xFFEDEDED)
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    ChatRepository.rename(prefs, renaming.id, renameText)
                    refreshChats()
                    renameTarget = null
                }) { Text("حفظ", color = Color(0xFFEDEDED)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("إلغاء", color = Color.White) }
            }
        )
    }

    val deleting = deleteTarget
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = Color(0xFF1A1A1A),
            title = { Text("حذف المحادثة", color = Color(0xFFD0D0D0)) },
            text = { Text("سيتم حذف «${deleting.title}» نهائياً.", color = Color.White) },
            confirmButton = {
                TextButton(onClick = {
                    val victim = deleting
                    deleteTarget = null
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { ChatRepository.delete(prefs, victim.id) } }
                        if (currentChat == victim.id) startNewChat()
                        detachChatFromTabs(victim.id)
                        refreshChats()
                    }
                }) { Text("حذف", color = Color(0xFFD0D0D0)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("إلغاء", color = Color.White) }
            }
        )
    }

    if (showDeleteAll) {
        AlertDialog(
            onDismissRequest = { showDeleteAll = false },
            containerColor = Color(0xFF1A1A1A),
            title = { Text("حذف كل المحادثات", color = Color(0xFFD0D0D0)) },
            text = { Text("سيتم حذف جميع المحادثات (${chatMetas.size}) نهائياً بما فيها الأرشيف. لا يمكن التراجع.", color = Color.White) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteAll = false
                    scope.launch {
                        stopChat()
                        withContext(Dispatchers.IO) { runCatching { ChatRepository.deleteAll(prefs, true) } }
                        startNewChat()
                        refreshChats()
                        scope.launch { drawerState.close() }
                    }
                }) { Text("حذف الكل", color = Color(0xFFD0D0D0)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAll = false }) { Text("إلغاء", color = Color.White) }
            }
        )
    }

    val activeChats = chatMetas.filter { !it.archived && (it.count > 0 || it.id == currentChat) }
    val archivedChats = chatMetas.filter { it.archived }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Color(0xFF1A1A1A),
                modifier = Modifier.width(300.dp)
            ) {
                LionDrawerContent(
                    prefs = prefs,
                    activeChats = activeChats,
                    archivedChats = archivedChats,
                    currentChat = currentChat,
                    contactsCount = contacts.size,
                    scheduledCount = scheduledItems.size,
                    showArchive = showArchive,
                    onToggleArchive = { showArchive = !showArchive },
                    onNewChat = {
                        startNewChat()
                        scope.launch { drawerState.close() }
                    },
                    onContacts = {
                        openContacts()
                        scope.launch { drawerState.close() }
                    },
                    onScheduled = {
                        scheduledItems = Scheduler.list(prefs)
                        showScheduled = true
                        scope.launch { drawerState.close() }
                    },
                    onCommsLog = {
                        showCommsLog = true
                        scope.launch { drawerState.close() }
                    },
                    onCommsSetup = {
                        showCommsSetup = true
                        requestPermissions(listOf(
                            Manifest.permission.READ_CONTACTS,
                            Manifest.permission.READ_PHONE_STATE,
                            Manifest.permission.RECEIVE_SMS
                        )) {
                            if (hasPermission(Manifest.permission.READ_CONTACTS)) requestContacts()
                            sims = runCatching { com.lion.ai.agent.SimCards.list(context) }
                                .getOrDefault(emptyList())
                        }
                        scope.launch { drawerState.close() }
                    },
                    onImageEditor = {
                        editAfterPick = true
                        imageLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                        scope.launch { drawerState.close() }
                    },
                    onGitHub = {
                        showGitHub = true
                        scope.launch { drawerState.close() }
                    },
                    onDevTools = {
                        showDevTools = true
                        scope.launch { drawerState.close() }
                    },
                    onMediaLibrary = {
                        showMediaLibrary = true
                        scope.launch { drawerState.close() }
                    },
                    onConnectors = {
                        connectorFocus = null
                        showConnectors = true
                        scope.launch { drawerState.close() }
                    },
                    onOpenConnector = { id ->
                        connectorFocus = id
                        showConnectors = true
                        scope.launch { drawerState.close() }
                    },
                    onOpenChat = { id ->
                        openChat(id)
                        scope.launch { drawerState.close() }
                    },
                    onRename = { meta ->
                        renameText = meta.title
                        renameTarget = meta
                    },
                    onAutoTitle = { id -> generateTitle(id, true) },
                    onArchive = { meta ->
                        ChatRepository.setArchived(prefs, meta.id, true)
                        if (currentChat == meta.id) startNewChat()
                        refreshChats()
                    },
                    onUnarchive = { meta ->
                        ChatRepository.setArchived(prefs, meta.id, false)
                        refreshChats()
                    },
                    onDelete = { meta -> deleteTarget = meta },
                    onDeleteAll = { showDeleteAll = true },
                    onShare = { meta -> shareChat(meta) },
                    onHandoff = { meta -> handoffChat(meta) },
                    onContinue = { meta -> continueChat(meta) }
                )
            }
        }
    ) {
        Scaffold(
            // الشريط العلوي يعالج الـ status bar بنفسه، وصندوق الكتابة يعالج الـ nav bar والكيبورد بنفسه:
            // تركه افتراضياً كان يضيف مسافة سفلية مضاعفة (فراغ تحت الصندوق وفوق الكيبورد).
            contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.Image(
                                painter = androidx.compose.ui.res.painterResource(com.lion.ai.R.drawable.lion_logo),
                                contentDescription = "Lion AI",
                                modifier = Modifier.size(34.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Lion AI", color = Color(0xFFEDEDED), fontWeight = FontWeight.Bold)
                                // لا زر أوضاع في الأعلى: انتقاء الوضع كله من أيقونة
                                // المحادثة في الشريط السفلي (💬 عام/برمجة/تعلّم).
                                Text(
                                    chatMetas.firstOrNull { it.id == currentChat }?.title
                                        ?: ChatRepository.DEFAULT_TITLE,
                                    color = Color(0xFF9A9A9A),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, "القائمة", tint = Color(0xFFEDEDED))
                        }
                    },
                    actions = {
                        WebStatusDot(selectedProvider)
                        IconButton(onClick = { addTab() }) {
                            Icon(Icons.Filled.Add, "علامة تبويب جديدة", tint = Color(0xFFEDEDED))
                        }
                        IconButton(onClick = {
                            val newValue = !autoSpeak
                            autoSpeak = newValue
                            prefs.edit().putBoolean("auto_speak", newValue).apply()
                            if (!newValue) tts?.stop()
                        }) {
                            Icon(
                                imageVector = if (autoSpeak) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                                contentDescription = if (autoSpeak) "إيقاف القراءة التلقائية" else "تفعيل القراءة التلقائية",
                                tint = if (autoSpeak) Color(0xFFEDEDED) else Color(0xFF555555)
                            )
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Filled.Settings, "الإعدادات", tint = Color(0xFFEDEDED))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1A1A1A))
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .background(Color(0xFF0D0D0D))
            ) {
                if (tabs.size > 1) {
                    TabsBar(
                        tabs = tabs,
                        activeTabId = activeTabId,
                        onSelect = { switchTab(it) },
                        onClose = { closeTab(it) },
                        onAdd = { addTab() }
                    )
                }
                LionMessageList(
                    messages = messages,
                    currentChat = currentChat,
                    loading = loadingChats[currentChat] == true,
                    progress = toolStatus[currentChat],
                    livePartial = livePartial[currentChat],
                    sessionSteps = AgentSessions.peek(currentChat)?.timeline().orEmpty()
                        .filter { it.at >= (turnStartedAt[currentChat] ?: 0L) },
                    agentTurn = agentTurns[currentChat] == true,
                    listState = listState,
                    context = context,
                    tts = tts,
                    onPendingChoice = { i, p, r, c -> onPendingChoice(i, p, r, c) },
                    onRegenerate = { i -> regenerate(i) },
                    onAskReply = { answer -> input = answer; sendMessage() },
                    onReply = { i ->
                        messages.getOrNull(i)?.let { target ->
                            replyingTo = target
                            val quoted = target.text.take(700).replace("\n", " ")
                            input = "↩ رد على ردك السابق:\n> $quoted\n\n"
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(12.dp)
                )

                // المزود العامل: آخر مزود أجاب فعلياً في هذه المحادثة (أو المختار يدوياً).
                // شريط التشغيل المصغّر: يظهر ما دام صوت/فيديو يعمل، فتتحكم به دون مغادرة المحادثة.
                MiniPlayerBar(
                    onOpen = { playingUrl ->
                        // «فتح» ينقل نفس التشغيل للشاشة الكاملة — الموضع والسرعة محفوظان.
                        MediaScreenHost.play(MediaPaths.resolve(context, playingUrl), MediaPlayback.state().title)
                    }
                )

                val lastRoute = LastRoute.get(prefs, currentChat)
                val lastAnswered = lastRoute?.provider
                val mediaPage = if (currentMode == ChatMode.MEDIA) com.lion.ai.web.MediaPages.active(prefs) else null
                val mediaActive = mediaPage?.takeIf { useMediaPage }
                val workingProvider = mediaActive?.id ?: if (!autoRoute) {
                    selectedProvider
                } else {
                    lastAnswered?.takeIf { it.isNotBlank() }
                        ?: ProviderStick.get(prefs, currentChat)
                        ?: selectedProvider
                }
                val workingBackend = if (workingProvider == RoutePolicy.LOCAL_PROXY) {
                    LocalAIProxy.backendProvider(prefs)
                } else {
                    workingProvider
                }
                val workingModel = if (mediaActive != null) "مزود الميديا" else (prefs.getString("model_$workingBackend", "") ?: "")
                    .ifBlank { providerInfo(workingBackend).defaultModel }
                WebGateway.load(prefs)
                // القناة الفعلية التي أجابت آخر مرة (مباشر/خادم خارجي/خادم محلي).
                val workingVia = if (!autoRoute) {
                    RoutePolicy.channels(prefs, workingProvider).firstOrNull().orEmpty()
                } else {
                    lastRoute?.via.orEmpty()
                }
                val workingKind = hubKindOf(workingProvider, prefs, workingVia)
                val workingChannels = RoutePolicy.channels(prefs, workingProvider)
                    .joinToString("+") { Channel.icon(it) }
                if (mediaPage != null) {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                        HubPill(
                            if (useMediaPage) "🎨 الرسالة التالية تُولَّد عبر ${mediaPage.shortName} ✔"
                            else "🎨 ولّد عبر ${mediaPage.shortName}",
                            selected = useMediaPage
                        ) { useMediaPage = !useMediaPage }
                    }
                }
                LionComposer(
                    attachment = attachment,
                    imageAttachment = imageAttachment,
                    inputState = inputState,
                    providerLabel = RoutePolicy.shortName(workingBackend),
                    providerModel = workingModel,
                    providerKind = workingKind,
                    mode = currentMode,
                    loading = loadingChats[currentChat] == true,
                    autoRoute = autoRoute,
                    mediaAttachments = attachedMedia,
                    channelSummary = workingChannels,
                    onEditImage = { img ->
                        editorImage = img
                        showEditor = true
                    },
                    onClearAttachment = {
                        attachment = null
                        imageAttachment = null
                        attachedMedia = emptyList()
                    },
                    onQuickPrompt = { input = it },
                    onAttachFile = { fileLauncher.launch("*/*") },
                    onVoice = { startVoice() },
                    onChooseModel = { showModelSheet = true },
                    onOpenMode = { showModePicker = true },
                    onToggleAuto = {
                        if (!autoRoute && !com.lion.ai.agent.AutoProviderPool.isValid(prefs)) {
                            showModelSheet = true
                            toast("اختر من 5 إلى 10 مزودين لتفعيل التلقائي")
                        } else {
                            autoRoute = !autoRoute
                            prefs.edit().putBoolean("auto_route", autoRoute).apply()
                            syncActiveTab()
                        }
                    },
                    onOpenCategory = { hubCategory = it },
                    onStop = { stopChat() },
                    onFollowUp = { sendFollowUp() },
                    onOpenSettings = { showSettings = true },
                    onSend = { sendMessage() }
                )
            }
        }
    }
}
