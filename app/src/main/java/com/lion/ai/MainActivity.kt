package com.lion.ai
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
import com.lion.ai.agent.PendingAction
import com.lion.ai.agent.VoiceCallAgent
import com.lion.ai.ui.LionApp
import com.lion.ai.web.WebSessionPanel
import com.lion.ai.web.WebSource
import com.lion.ai.tools.McpServerControl

data class Message(
    val text: String,
    val isUser: Boolean,
    val ytUrl: String? = null,
    val ytmUrl: String? = null,
    val anghamiUrl: String? = null,
    val browserUrl: String? = null,
    val pending: PendingAction? = null,
    val via: String? = null,
        val sources: List<WebSource> = emptyList(),
    /** نص رد المزود الذي يرد عليه المستخدم هذا السؤال، للحفاظ على سياق المحادثة ونفس المزود. */
    val replyTo: String? = null,
    /**
     * خلاصة النظام (تقرير الوكيل المرحلي) منفصلة عن نص رد المزود: تُحفظ في حقلها الخاص
     * فلا تختلط برد المزود ولا تُرسل إليه في السياق.
     */
    val systemNote: String = ""
)

data class Contact(val name: String, val number: String, val normalized: String? = null)

class MainActivity : ComponentActivity() {
    private val termuxPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) McpServerControl.autoStart(this@MainActivity) { }
    }

    override fun onStop() {
        runCatching { com.lion.ai.data.ChatRepository.flushPending() }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceCallIntent(intent)
    }

    /** اتصال مجدول: يبدأ المكالمة ويقرأ الطلب فور فتح التطبيق. */
    private fun handleVoiceCallIntent(intent: Intent?) {
        val data = intent ?: return
        val number = data.getStringExtra("voice_call_number").orEmpty()
        if (number.isBlank()) return
        val name = data.getStringExtra("voice_call_name").orEmpty()
        val text = data.getStringExtra("voice_call_text").orEmpty()
        val hangUp = data.getBooleanExtra("voice_call_hangup", true)
        val subId = data.getIntExtra("voice_call_sub", -1)
        val scheduleId = data.getIntExtra("voice_call_schedule_id", 0)
        val scheduleAt = data.getLongExtra("voice_call_schedule_at", 0L)
        data.removeExtra("voice_call_number")
        val prefs = com.lion.ai.data.SecurePrefs.get(this)
        val scheduled = if (scheduleId != 0) com.lion.ai.agent.Scheduler.list(prefs)
            .firstOrNull { it.id == scheduleId && it.whenMillis == scheduleAt } else null
        // A cancelled or already started scheduled request must not call again.
        if (scheduleId != 0 && scheduled == null) return
        if (scheduleId != 0 && !com.lion.ai.agent.FiredTracker.markCallStart(prefs, scheduleId, scheduleAt)) return
        val started = VoiceCallAgent.start(this, number, name, text, hangUp, subId)
        if (started && scheduled != null) {
            com.lion.ai.agent.Scheduler.afterFire(this, prefs, scheduled)
        } else if (!started && scheduled != null) {
            android.widget.Toast.makeText(this, "تعذر بدء الاتصال؛ راجع السجل والصلاحيات. لن يُعاد تلقائيًا تجنبًا للتكرار.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.lion.ai.core.CrashReport.install(this)
        enableEdgeToEdge()
        McpServerControl.autoStart(this) { termuxPermission.launch(McpServerControl.PERMISSION) }
        // المشغّل المشترك يحتاج سياق التطبيق ليعمل بعد إغلاق الشاشات (إشعار التشغيل).
        com.lion.ai.media.MediaPlaybackService.install(this)
        // MediaStash (صور المزود المولّدة b64) يحتاج cacheDir — tmpdir غير موجود على أندرويد.
        com.lion.ai.data.MediaStash.attach(this)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFEDEDED), onPrimary = Color(0xFF0D0D0D),
                    primaryContainer = Color(0xFF2A2A2A), onPrimaryContainer = Color(0xFFEDEDED),
                    secondary = Color(0xFFB0B0B0), onSecondary = Color(0xFF0D0D0D),
                    secondaryContainer = Color(0xFF2A2A2A), onSecondaryContainer = Color(0xFFEDEDED),
                    tertiary = Color(0xFFB0B0B0), onTertiary = Color(0xFF0D0D0D),
                    tertiaryContainer = Color(0xFF2A2A2A), onTertiaryContainer = Color(0xFFEDEDED),
                    background = Color(0xFF0D0D0D), onBackground = Color(0xFFEDEDED),
                    surface = Color(0xFF1A1A1A), onSurface = Color(0xFFEDEDED),
                    surfaceVariant = Color(0xFF222222), onSurfaceVariant = Color(0xFFB0B0B0),
                    surfaceTint = Color.Transparent,
                    surfaceContainerLowest = Color(0xFF0D0D0D), surfaceContainerLow = Color(0xFF141414),
                    surfaceContainer = Color(0xFF1A1A1A), surfaceContainerHigh = Color(0xFF222222),
                    surfaceContainerHighest = Color(0xFF2A2A2A),
                    outline = Color(0xFF4A4A4A), outlineVariant = Color(0xFF2E2E2E),
                    error = Color(0xFFD0D0D0), onError = Color(0xFF0D0D0D)
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0D0D0D)) {
                    WebSessionPanel { LionApp() }
                }
            }
        }
        handleVoiceCallIntent(intent)
    }
}

fun loadContactsFromDevice(ctx: Context): List<Contact> {
    val list = mutableListOf<Contact>()
    try {
        val cursor = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER
            ),
            null, null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )
        cursor?.use {
            while (it.moveToNext()) {
                val name = it.getString(0) ?: ""
                val number = it.getString(1) ?: ""
                val normalized = it.getString(2)
                if (name.isNotBlank() && number.isNotBlank()) {
                    list.add(Contact(name, number, normalized?.takeIf { n -> n.isNotBlank() }))
                }
            }
        }
    } catch (_: Exception) {
        // أفضل جهد: قراءة جهات الاتصال تفتقر لصلاحية أو مزود ولا تكسر الرد
    }
    return list.distinctBy { it.number }
}
