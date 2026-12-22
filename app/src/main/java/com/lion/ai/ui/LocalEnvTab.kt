package com.lion.ai.ui
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.lion.ai.data.ArtexLocal
import com.lion.ai.tools.McpServerControl
import com.lion.ai.data.ArtexExternal
import kotlinx.coroutines.delay
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import com.lion.ai.data.DevToolStatus
import com.lion.ai.data.LinuxEnv
import com.lion.ai.data.LocalEnv
import com.lion.ai.data.SecurePrefs
import com.lion.ai.data.TermuxEnv
import com.lion.ai.data.WorkspaceReport
import com.lion.ai.providers.OpenCodeExtrasCard
import com.lion.ai.providers.OpenCodeLocal

private val ENV_CARD = Color(0xFF1A1A1A)
private val ENV_GOLD = Color(0xFFEDEDED)
private val ENV_MUTED = Color(0xFF9A9A9A)

private fun copyText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("cmd", text))
}

/** تبويب «البيئة المحلية»: فحص/إنشاء مساحة العمل + قائمة أدوات المطوّر مع تثبيت الناقص. */
@Composable
fun LocalEnvTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<WorkspaceReport?>(null) }
    var tools by remember { mutableStateOf<List<DevToolStatus>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var activeTool by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    val toolMessages = remember { mutableStateMapOf<String, String>() }

    fun refresh() {
        scope.launch {
            val (r, t) = withContext(Dispatchers.IO) { LocalEnv.ensureWorkspace(context) to LocalEnv.inventory(context) }
            report = r
            tools = t
        }
    }
    LaunchedEffect(LinuxEnv.installing) { if (!LinuxEnv.installing) refresh() }
    val envReady = remember(LinuxEnv.installing, report) { LinuxEnv.ready(context) }
    val runtimeOk = remember { LinuxEnv.runtimeAvailable(context) }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("البيئة المحلية", color = ENV_GOLD, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Button(enabled = !busy, onClick = { refresh() }, colors = ButtonDefaults.buttonColors(containerColor = ENV_CARD)) {
                Text(if (busy) "…" else "فحص", color = ENV_GOLD)
            }
        }
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = ENV_CARD)) {
            Column(Modifier.padding(12.dp)) {
                Text("بيئة Linux (Alpine + proot)", color = Color.White, fontWeight = FontWeight.Bold)
                when {
                    !runtimeOk -> Text(
                        "⚠️ proot أو إحدى مكتباته ناقصة (libtalloc/libandroid-shmem). ثبّت البناء المحدّث؛ لا تُعِد تثبيت الأدوات منفردة لأن العطل في مشغّل البيئة.",
                        color = Color(0xFFD0D0D0), fontSize = 12.sp
                    )
                    LinuxEnv.installing -> Text(LinuxEnv.progress, color = ENV_GOLD, fontSize = 12.sp)
                    envReady -> {
                        Text("✅ مفعّلة: كل الأوامر والأدوات تعمل داخلها، ومساحة العمل مربوطة على /workspace", color = Color(0xFFEDEDED), fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(enabled = !busy && activeTool == null, onClick = {
                                scope.launch {
                                    busy = true
                                    message = "⏳ ترقية الحزم المثبتة فقط؛ لن تُثبّت أدوات جديدة…"
                                    val result = withContext(Dispatchers.IO) { LinuxEnv.updateEnvironment(context) }
                                    message = (if (result.ok) "✅ اكتملت الترقية" else "❌ فشلت الترقية") +
                                        "\n" + result.output.takeLast(6000)
                                    busy = false
                                    refresh()
                                }
                            }) { Text("⬆️ ترقية المثبّت فقط", color = ENV_GOLD, fontSize = 11.sp) }
                            TextButton(enabled = !busy && activeTool == null, onClick = {
                                scope.launch {
                                    busy = true
                                    val result = withContext(Dispatchers.IO) { LinuxEnv.diagnoseEnvironment(context) }
                                    message = "فحص المشغّل وDNS والمستودعات والإصدارات:\n" + result.output.takeLast(10000)
                                    busy = false
                                }
                            }) { Text("تشخيص", color = ENV_GOLD, fontSize = 11.sp) }
                            TextButton(enabled = !busy && activeTool == null, onClick = { LinuxEnv.remove(context); refresh() }) {
                                Text("حذف البيئة", color = Color(0xFFD0D0D0), fontSize = 11.sp)
                            }
                        }
                    }
                    else -> {
                        Text(
                            "غير مفعّلة. التفعيل ينزّل نظام Alpine (نحو 4MB) ثم الأدوات الأساسية، ويحتاج اتصالاً ومساحة تقارب 400MB.",
                            color = ENV_MUTED, fontSize = 12.sp
                        )
                        if (LinuxEnv.lastError.isNotBlank()) {
                            Text("❌ " + LinuxEnv.lastError, color = Color(0xFFD0D0D0), fontSize = 11.sp)
                        }
                        Button(onClick = { LinuxEnv.startInstall(context) }, colors = ButtonDefaults.buttonColors(containerColor = ENV_GOLD)) {
                            Text("⬇️ تحميل وتفعيل", color = Color(0xFF121212))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        // محرّك Lion-1 المدمج: نفس بيئة Alpine تشغّل llama-server، فلا حاجة لخادم خلفي.
                LionEngineCard()
        LionLearnCard()
        Spacer(Modifier.height(8.dp))
        // مواقع الويب: إضافة/تفعيل/تعطيل/حذف — بنفس منطق خوادم MCP، والمفعّل يدخل فهرس المزود والتأريض.
        SiteRegistrySection()
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = ENV_CARD)) {
            Column(Modifier.padding(12.dp)) {
                Text("OpenCode Local — العميل الرسمي", color = Color.White, fontWeight = FontWeight.Bold)
                Text("يشغّل opencode serve داخل Alpine. مزود OpenCode Local في الشات يستخدم جلساته وأدواته ومفاتيحه، وليس Zen الخارجي.", color = ENV_MUTED, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(enabled = envReady && !busy && activeTool == null, onClick = {
                        scope.launch {
                            activeTool = "opencode"
                            message = "⏳ تثبيت OpenCode الرسمي داخل /workspace/tools/node…"
                            val result = withContext(Dispatchers.IO) {
                                val node = LinuxEnv.installPackage(context, "node")
                                if (!node.ok) node else LinuxEnv.run(context,
                                    "npm install -g opencode-ai --prefix /workspace/tools/node && ln -sf /workspace/tools/node/bin/opencode /usr/local/bin/opencode && opencode --version", 300)
                            }
                            message = (if (result.ok) "✅ OpenCode جاهز\n" else "❌ فشل التثبيت\n") + result.output.takeLast(7000)
                            activeTool = null
                        }
                    }) { Text(if (activeTool == "opencode") "جارٍ…" else "تثبيت/تحديث", color = ENV_GOLD, fontSize = 11.sp) }
                    TextButton(enabled = envReady && !busy && activeTool == null, onClick = {
                        scope.launch {
                            activeTool = "opencode"
                            message = "⏳ تشغيل الخادم واكتشاف المزودات…"
                            val result = withContext(Dispatchers.IO) { runCatching {
                                val url = OpenCodeLocal.start()
                                val models = OpenCodeLocal.syncModels()
                                "✅ $url\n${models.size} نموذج مكتشف وأُضيف إلى قائمة الاختيار\n" + models.take(40).joinToString("\n")
                            }.getOrElse { "❌ ${it.message}" } }
                            message = result
                            activeTool = null
                        }
                    }) { Text("تشغيل/فحص", color = ENV_GOLD, fontSize = 11.sp) }
                    TextButton(enabled = !busy && activeTool == null, onClick = {
                        OpenCodeLocal.stop(); message = "تم إيقاف خادم OpenCode الذي شغّله Lion AI."
                    }) { Text("إيقاف", color = ENV_GOLD, fontSize = 11.sp) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("للربط نفّذ: opencode auth login", color = ENV_MUTED, fontSize = 11.sp, modifier = Modifier.weight(1f), fontFamily = FontFamily.Monospace)
                    TextButton(onClick = { copyText(context, "opencode auth login") }) { Text("نسخ", color = ENV_GOLD, fontSize = 11.sp) }
                }
                Text("النماذج المجانية تخضع لسياسة OpenCode؛ لا يتجاوز هذا الجسر أي قيد استخدام.", color = ENV_MUTED, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = ENV_CARD)) {
            Column(Modifier.padding(12.dp)) {
                Text("مساحة العمل", color = Color.White, fontWeight = FontWeight.Bold)
                val r = report
                if (r == null) {
                    Text("جارٍ الفحص…", color = ENV_MUTED, fontSize = 12.sp)
                } else {
                    Text(
                        if (r.ok) "✅ جاهزة: ملفات، ZIP، مجلدات ومشاريع" else "⚠️ فيها مشكلة، راجع التفاصيل",
                        color = if (r.ok) Color(0xFFEDEDED) else Color(0xFFD0D0D0), fontSize = 12.sp
                    )
                    Text(r.root, color = ENV_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(4.dp))
                    r.checks.forEach { c ->
                        Text((if (c.ok) "✅ " else "❌ ") + c.name + ": " + c.detail, color = Color.White, fontSize = 11.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("الأدوات المطلوبة", color = ENV_GOLD, fontWeight = FontWeight.Bold)
        if (message.isNotBlank()) {
            Text(message, color = ENV_MUTED, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        tools.forEach { status ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = ENV_CARD)) {
                Column(Modifier.padding(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (status.ok) "✅" else "❌", fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(status.tool.label, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(status.version, color = ENV_MUTED, fontSize = 11.sp)
                        }
                        // Termux مستقلة عن بيئة Alpine (bootstrap خاص + proot من APK): زرها يظهر دائماً
                        // كي لا يظن المستخدم أن التثبيت «يفشل» وهو الزر أصلاً لا يظهر.
                        if (status.tool.id != "ca" && (status.tool.id == "termux" || envReady)) {
                            Button(
                                enabled = !busy && activeTool == null,
                                onClick = {
                                    val id = status.tool.id
                                    scope.launch {
                                        activeTool = id
                                        toolMessages[id] = "⏳ ${status.tool.label}: بدأت عملية هذه الأداة فقط…"
                                        val res = withContext(Dispatchers.IO) { LocalEnv.install(context, status.tool) }
                                        toolMessages[id] = (if (res.ok) "✅ " else "❌ exit ${res.exitCode}: ") +
                                            status.tool.label + "\n" + res.output.takeLast(6000)
                                        activeTool = null
                                        refresh()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ENV_GOLD)
                            ) {
                                Text(
                                    if (activeTool == status.tool.id) "جارٍ…" else if (status.ok) "تحديث" else "تثبيت",
                                    color = Color(0xFF121212)
                                )
                            }
                        }
                    }
                    toolMessages[status.tool.id]?.let { log ->
                        Text(log, color = if (log.startsWith("✅")) Color(0xFFEDEDED) else Color(0xFFEDEDED), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        TextButton(onClick = { copyText(context, log) }) { Text("نسخ سجل ${status.tool.label}", color = ENV_GOLD, fontSize = 11.sp) }
                    }
                    if (!status.ok && !envReady) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                status.tool.manualCommand,
                                color = ENV_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { copyText(context, status.tool.manualCommand) }) {
                                Text("نسخ", color = ENV_GOLD, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("الحزم المساعدة", color = ENV_GOLD, fontWeight = FontWeight.Bold)
        Text("ICU للنصوص العربية، SQLite، وحزم npm داخل /workspace/tools/node.", color = ENV_MUTED, fontSize = 11.sp)
        listOf("icu" to "ICU كامل", "sqlite" to "SQLite CLI", "axios" to "Axios", "lodash" to "Lodash", "cheerio" to "Cheerio", "sqlite3" to "SQLite3 npm").forEach { (id, label) ->
            Card(Modifier.fillMaxWidth().padding(vertical = 3.dp), colors = CardDefaults.cardColors(containerColor = ENV_CARD)) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Color.White, modifier = Modifier.weight(1f))
                        Button(
                            enabled = envReady && !busy && activeTool == null,
                            onClick = {
                                scope.launch {
                                    activeTool = "support:$id"
                                    toolMessages["support:$id"] = "⏳ تثبيت $label فقط…"
                                    val res = withContext(Dispatchers.IO) { LinuxEnv.installSupportPackage(context, id) }
                                    toolMessages["support:$id"] = (if (res.ok) "✅ " else "❌ ") + res.output.takeLast(6000)
                                    activeTool = null
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ENV_GOLD)
                        ) { Text(if (activeTool == "support:$id") "جارٍ…" else "تثبيت/تحديث", color = Color(0xFF121212), fontSize = 11.sp) }
                    }
                    toolMessages["support:$id"]?.let { log ->
                        Text(log, color = if (log.startsWith("✅")) Color(0xFFEDEDED) else Color(0xFFEDEDED), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        TextButton(onClick = { copyText(context, log) }) { Text("نسخ السجل", color = ENV_GOLD, fontSize = 11.sp) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "كل زر ينفّذ حزمة واحدة فقط. الأدوات والحزم تبقى بعد إغلاق التطبيق.",
            color = ENV_MUTED, fontSize = 11.sp
        )
        Spacer(Modifier.height(16.dp))
        ArtexCard()
        Spacer(Modifier.height(16.dp))
        OpenCodeAuthCard()
        Spacer(Modifier.height(16.dp))
        OpenCodeExtrasCard()
        Spacer(Modifier.height(16.dp))
        BootToolCard()
        Spacer(Modifier.height(16.dp))
        LionTerminal()
        Spacer(Modifier.height(24.dp))
    }
}

/** بطاقة ARTEX: يعمل عند الطلب فقط؛ أول تشغيل ينزّل ARTEX داخل بيئة Termux. */
@Composable
private fun ArtexCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val termuxReady = TermuxEnv.ready(context)
    var status by remember { mutableStateOf(ArtexLocal.status(context)) }
    var message by remember { mutableStateOf("") }
    var artexBusy by remember { mutableStateOf(false) }
    val prefs = remember { SecurePrefs.get(context) }
    var external by remember { mutableStateOf(prefs.getBoolean("artex_external", false)) }
    var liveProgress by remember { mutableStateOf("") }
    // هل يدعم proot المضمّن SysV IPC؟ PostgreSQL لا يعمل داخل proot بدونه.
    var sysvipcOk by remember { mutableStateOf<Boolean?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(external, termuxReady) {
        sysvipcOk = if (!external && termuxReady) {
            withContext(Dispatchers.IO) { TermuxEnv.sysvipcSupported(context) }
        } else null
    }

    LaunchedEffect(artexBusy) {
        while (artexBusy) {
            liveProgress = ArtexLocal.progress
            delay(700)
        }
    }

    fun refresh() {
        scope.launch {
            status = withContext(Dispatchers.IO) { ArtexLocal.status(context) }
        }
    }

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = ENV_CARD)) {
        Column(Modifier.padding(12.dp)) {
            Text("ARTEX — وكيل فحص يعمل عند الطلب", color = Color.White, fontWeight = FontWeight.Bold)
            Text(
                "يشغّل ARTEX arm64 و PostgreSQL داخل بيئة Termux المحلية على 127.0.0.1:8787. " +
                    "ينزّل عند أول استخدام (≈18MB) ويتوقف بزر إيقاف؛ لا يعمل في الخلفية بعدها.",
                color = ENV_MUTED, fontSize = 11.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(status.detail, color = ENV_GOLD, fontSize = 12.sp)
            TextButton(
                enabled = !artexBusy && !status.running,
                onClick = {
                    external = !external
                    prefs.edit().putBoolean("artex_external", external).apply()
                    message = ""
                    refresh()
                }
            ) { Text(if (external) "وضع التشغيل: Termux الخارجي (تغيير)" else "وضع التشغيل: داخلي (تغيير)", color = ENV_GOLD, fontSize = 11.sp) }
            if (external) {
                Text("مرة واحدة: امنح الإذن، ثم انسخ الأمر ونفّذه في تطبيق Termux.", color = ENV_MUTED, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { permission.launch(McpServerControl.PERMISSION) }) { Text("منح الإذن", color = ENV_GOLD, fontSize = 11.sp) }
                    TextButton(onClick = { copyText(context, ArtexExternal.SETUP_COMMAND) }) { Text("نسخ أمر الإعداد", color = ENV_GOLD, fontSize = 11.sp) }
                }
            }
            if (liveProgress.isNotBlank() && artexBusy) {
                Text(liveProgress, color = ENV_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
            if (!termuxReady && !external) {
                Text("⚠️ ثبّت Termux أولاً من «الأدوات المطلوبة» أدناه، ثم عد إلى هنا.", color = ENV_MUTED, fontSize = 11.sp)
            }
            if (!external && termuxReady && sysvipcOk == false) {
                Text(
                    "⚠️ proot في هذا البناء لا يدعم SysV IPC، وPostgreSQL يتوقفه. بدّل الوضع إلى «Termux الخارجي».",
                    color = Color(0xFFD0D0D0), fontSize = 11.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    enabled = (termuxReady || external) && !artexBusy,
                    onClick = {
                        scope.launch {
                            artexBusy = true
                            message = "⏳ تجهيز ARTEX وتشغيله…"
                            val result = withContext(Dispatchers.IO) { ArtexLocal.startReport(context, SecurePrefs.get(context)) }
                            message = result
                            artexBusy = false
                            refresh()
                        }
                    }
                ) { Text(if (artexBusy) "جارٍ…" else "تشغيل", color = ENV_GOLD, fontSize = 11.sp) }
                TextButton(
                    enabled = !artexBusy && status.running,
                    onClick = {
                        scope.launch {
                            artexBusy = true
                            val result = withContext(Dispatchers.IO) { ArtexLocal.stopReport(context) }
                            message = result
                            artexBusy = false
                            refresh()
                        }
                    }
                ) { Text("إيقاف", color = ENV_GOLD, fontSize = 11.sp) }
                TextButton(
                    enabled = status.running,
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ArtexLocal.URL_BASE)))
                        }
                    }
                ) { Text("فتح اللوحة", color = ENV_GOLD, fontSize = 11.sp) }
                TextButton(enabled = !artexBusy, onClick = { refresh() }) { Text("تحديث", color = ENV_GOLD, fontSize = 11.sp) }
            }
            if (status.running && status.setupToken.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "رمز الإعداد الأول: ${status.setupToken}",
                        color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { copyText(context, status.setupToken) }) { Text("نسخ", color = ENV_GOLD, fontSize = 11.sp) }
                }
            }
            if (message.isNotBlank()) {
                Text(message, color = ENV_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
