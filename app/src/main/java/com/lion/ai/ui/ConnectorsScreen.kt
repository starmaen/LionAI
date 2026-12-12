package com.lion.ai.ui

import android.content.SharedPreferences
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.lion.ai.NotificationAccess
import com.lion.ai.NotificationStore
import com.lion.ai.connectors.AuthType
import com.lion.ai.connectors.ConnectorAuth
import com.lion.ai.connectors.ConnectorCatalog
import com.lion.ai.connectors.ConnectorGroup
import com.lion.ai.connectors.ConnectorMeta

private val C_BG = Color(0xFF0D0D0D)
private val C_CARD = Color(0xFF1A1A1A)
private val C_TEXT = Color(0xFFEDEDED)
private val C_MUTED = Color(0xFF9C9C9C)

/**
 * صفحة الموصلات: قائمة منظّمة بالشعارات والاسم الواضح، ولكل موصل صفحة ربط خاصة.
 * لا يتغيّر أي منطق ربط أو أداة؛ التغيير في العرض والتنظيم فقط.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectorsScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    initialConnectorId: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedId by remember { mutableStateOf(initialConnectorId) }
    var version by remember { mutableStateOf(0) }
    var busyId by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    fun run(id: String, action: suspend () -> String) {
        if (busyId.isNotBlank()) return
        busyId = id
        message = ""
        scope.launch {
            try {
                val label = action()
                val prettyName = ConnectorCatalog.find(id)?.title ?: id
                message = "✅ تم ربط $prettyName${if (label.isNotBlank()) " — $label" else ""}"
                version++
            } catch (e: Exception) {
                message = "❌ ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busyId = ""
            }
        }
    }

    fun disconnect(id: String) {
        scope.launch {
            busyId = id
            runCatching { ConnectorAuth.revoke(prefs, id) }
            if (id == "generic") {
                prefs.edit()
                    .remove(ConnectorAuth.baseKey("generic"))
                    .remove(ConnectorAuth.headerKey("generic"))
                    .remove(ConnectorAuth.valueKey("generic"))
                    .remove(ConnectorAuth.accountKey("generic"))
                    .apply()
            }
            busyId = ""
            version++
            message = "تم فصل ${ConnectorCatalog.find(id)?.title ?: id}"
        }
    }

    val meta = selectedId?.let { ConnectorCatalog.find(it) }
    if (meta != null) {
        ConnectorDetailPage(
            meta = meta,
            prefs = prefs,
            version = version,
            busy = busyId == meta.id,
            anyBusy = busyId.isNotBlank(),
            message = message,
            onBack = {
                selectedId = null
                message = ""
            },
            onSaveToken = { token ->
                ConnectorAuth.saveToken(prefs, meta.id, token)
                run(meta.id) { ConnectorAuth.connect(context, prefs, meta.id) }
            },
            onSaveGeneric = { base, header, value ->
                ConnectorAuth.saveGeneric(prefs, base, header, value)
                run(meta.id) { ConnectorAuth.connect(context, prefs, meta.id) }
            },
            onConnect = { run(meta.id) { ConnectorAuth.connect(context, prefs, meta.id) } },
            onTest = { run(meta.id) { ConnectorAuth.test(prefs, meta.id) } },
            onDisconnect = { disconnect(meta.id) },
            onOpenSettings = onOpenSettings
        )
    } else {
        ConnectorListPage(
            prefs = prefs,
            version = version,
            message = message,
            onBack = onBack,
            onOpen = { selectedId = it },
            onVersionChange = { version++ }
        )
    }
}

// ---------------- القائمة ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectorListPage(
    prefs: SharedPreferences,
    version: Int,
    message: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onVersionChange: () -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var notifText by remember { mutableStateOf("") }
    val tick = version
    val connectedCount = remember(tick) {
        ConnectorCatalog.all.count { ConnectorAuth.isConnected(prefs, it.id) }
    }
    val total = ConnectorCatalog.all.size

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("الأدوات والموصلات", color = C_TEXT, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "رجوع", tint = C_TEXT)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF151515))
            )
        },
        containerColor = C_BG
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    "اربط حساباتك مرة واحدة ليستخدمها الذكاء تلقائياً: يقرأ ما تطلبه، ويرسل فقط عند طلبك الصريح. " +
                        "الرموز تُحفظ مشفّرة على جهازك.",
                    color = Color(0xFFB8B8B8),
                    fontSize = 12.sp
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusChip("مربوط", connectedCount.toString(), true)
                    StatusChip("غير مربوط", (total - connectedCount).toString(), false)
                    StatusChip("الإجمالي", total.toString(), null)
                }
            }
            if (message.isNotBlank()) {
                item { Text(message, color = C_TEXT, fontSize = 12.sp) }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("ابحث عن موصل") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            ConnectorGroup.entries.forEach { group ->
                val items = connectorsIn(group).filter { meta ->
                    query.isBlank() ||
                        meta.title.contains(query, true) ||
                        meta.brand.contains(query, true)
                }
                if (items.isNotEmpty()) {
                    item(key = "head_" + group.name) {
                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(group.icon, fontSize = 13.sp)
                            Text(
                                group.title + " (" + items.size + ")",
                                color = C_TEXT,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                    items.forEach { meta ->
                        val connected = ConnectorAuth.isConnected(prefs, meta.id)
                        item(key = meta.id) {
                            ConnectorListItem(
                                meta = meta,
                                connected = connected,
                                account = if (connected) ConnectorAuth.account(prefs, meta.id) else "",
                                onClick = { onOpen(meta.id) }
                            )
                        }
                    }
                }
            }

            item {
                GoogleSetupCard(
                    prefs = prefs,
                    expandedDefault = ConnectorAuth.googleClientId(prefs).isBlank(),
                    onChanged = onVersionChange
                )
            }

            item {
                SectionCard(title = "قراءة وردّ WhatsApp/Telegram (حسابك الشخصي)", subtitle = "عبر صلاحية الإشعارات — بدون تسجيل دخول أو QR") {
                    Text(NotificationAccess.describe(context, prefs), color = Color(0xFFD0D0D0), fontSize = 12.sp)
                    Text(
                        "تقرأ الخدمة إشعارات WhatsApp/Telegram فقط وتخزّنها محلياً على جهازك؛ " +
                            "والرد المباشر يعمل على الإشعار النشط الذي يدعم RemoteInput.",
                        color = C_MUTED,
                        fontSize = 11.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Switch(
                            checked = NotificationAccess.captureEnabled(prefs),
                            onCheckedChange = { on ->
                                prefs.edit().putBoolean(NotificationAccess.PREFS_CAPTURE, on).apply()
                                onVersionChange()
                            }
                        )
                        Text(
                            if (NotificationAccess.captureEnabled(prefs)) "التقاط الرسائل مفعّل" else "التقاط الرسائل موقوف",
                            color = Color(0xFFD0D0D0),
                            fontSize = 12.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                runCatching { context.startActivity(NotificationAccess.settingsIntent()) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = C_TEXT)
                        ) { Text("فتح صلاحية الإشعارات", color = C_BG, fontSize = 12.sp) }
                        TextButton(onClick = onVersionChange) {
                            Text("تحديث الحالة", color = C_TEXT, fontSize = 12.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val rows = NotificationStore.recent(context, limit = 10)
                            notifText = if (rows.isEmpty()) "لا رسائل محفوظة بعد."
                            else rows.joinToString("\n") {
                                "[${it.appName}] ${it.conversation}: ${it.body.take(80)}"
                            }
                        }) { Text("عرض آخر الرسائل", fontSize = 12.sp) }
                        OutlinedButton(onClick = {
                            NotificationStore.clear(context)
                            notifText = ""
                            onVersionChange()
                        }) { Text("مسح السجل", fontSize = 12.sp) }
                    }
                    if (notifText.isNotBlank()) {
                        Text(notifText, color = Color(0xFFB8B8B8), fontSize = 11.sp)
                    }
                }
            }

            item {
                Text(
                    "ملاحظات: صلاحية Gmail هي gmail.modify وgmail.send. Notion يتطلب مشاركة الصفحة مع الـ Integration. " +
                        "Slack يتطلب Bot Token. لا يُرسل أي شيء إلا بعد طلب صريح منك.",
                    color = Color(0xFF858585),
                    fontSize = 11.sp
                )
            }
        }
    }
}

private fun connectorsIn(group: ConnectorGroup): List<ConnectorMeta> = ConnectorCatalog.inGroup(group)

@Composable
private fun StatusChip(label: String, value: String, connected: Boolean?) {
    val color = when (connected) {
        true -> Color(0xFF1DB954)
        false -> Color(0xFF6B6B6B)
        null -> C_MUTED
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF1F1F1F))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(modifier = Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(color))
        Text("$value $label", color = C_TEXT, fontSize = 11.sp)
    }
}

@Composable
internal fun ConnectorListItem(
    meta: ConnectorMeta,
    connected: Boolean,
    account: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C_CARD)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        BrandLogo(meta = meta, size = 40)
        Column(modifier = Modifier.weight(1f)) {
            Text(meta.title, color = C_TEXT, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (connected) "✅ مربوط" + (if (account.isNotBlank()) " — $account" else "") else "⚪ غير مربوط",
                color = if (connected) Color(0xFFB8B8B8) else C_MUTED,
                fontSize = 11.sp,
                maxLines = 1
            )
        }
        Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = Color(0xFF8A8A8A))
    }
}

@Composable
internal fun BrandLogo(meta: ConnectorMeta, size: Int) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size / 4).dp))
            .background(Color(meta.color)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(meta.logo),
            contentDescription = meta.brand,
            modifier = Modifier.size((size * 0.58f).dp)
        )
    }
}

// ---------------- صفحة الربط ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectorDetailPage(
    meta: ConnectorMeta,
    prefs: SharedPreferences,
    version: Int,
    busy: Boolean,
    anyBusy: Boolean,
    message: String,
    onBack: () -> Unit,
    onSaveToken: (String) -> Unit,
    onSaveGeneric: (String, String, String) -> Unit,
    onConnect: () -> Unit,
    onTest: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val tick = version
    val uriHandler = LocalUriHandler.current
    val def = ConnectorAuth.find(meta.id)
    val connected = remember(tick, meta.id) { ConnectorAuth.isConnected(prefs, meta.id) }
    val account = remember(tick, meta.id) { ConnectorAuth.account(prefs, meta.id) }
    var token by remember { mutableStateOf("") }
    var base by remember { mutableStateOf(prefs.getString(ConnectorAuth.baseKey("generic"), "").orEmpty()) }
    var header by remember {
        mutableStateOf(prefs.getString(ConnectorAuth.headerKey("generic"), "Authorization").orEmpty())
    }
    var value by remember { mutableStateOf(prefs.getString(ConnectorAuth.valueKey("generic"), "").orEmpty()) }
    val googleId = remember(tick) { ConnectorAuth.googleClientId(prefs) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(meta.title, color = C_TEXT, fontSize = 18.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "رجوع", tint = C_TEXT)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF151515))
            )
        },
        containerColor = C_BG
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(C_CARD)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    BrandLogo(meta = meta, size = 56)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(meta.title, color = C_TEXT, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(meta.brand, color = C_MUTED, fontSize = 12.sp)
                        Text(def?.description.orEmpty(), color = Color(0xFFC8C8C8), fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (connected) "✅ مربوط" + (if (account.isNotBlank()) " — $account" else "") else "⚪ غير مربوط",
                            color = if (connected) Color(0xFF1DB954) else C_MUTED,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            if (message.isNotBlank()) {
                item { Text(message, color = C_TEXT, fontSize = 12.sp) }
            }

            if (def != null && def.auth == AuthType.GOOGLE) {
                item {
                    SectionCard(title = "ربط الحساب", subtitle = "يُفتح المتصفح للموافقة على الصلاحيات") {
                        if (googleId.isBlank()) {
                            Text(
                                "⚠️ أدخل Google OAuth Client ID وSecret أولاً في «إعداد Google OAuth» أسفل.",
                                color = C_TEXT,
                                fontSize = 12.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = onConnect,
                                enabled = !anyBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = C_TEXT)
                            ) {
                                Text(if (connected) "إعادة الربط" else "ربط الحساب", color = C_BG)
                            }
                            if (connected) {
                                OutlinedButton(onClick = onTest, enabled = !anyBusy) {
                                    Text("اختبار", color = C_TEXT)
                                }
                                OutlinedButton(onClick = onDisconnect, enabled = !anyBusy) {
                                    Text("فصل", color = C_TEXT)
                                }
                            }
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = C_TEXT,
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                        if (busy) {
                            Text(
                                "انتظر الموافقة في المتصفح ثم عد للتطبيق (حتى 3 دقائق)…",
                                color = C_TEXT,
                                fontSize = 11.sp
                            )
                        }
                        TextButton(onClick = onOpenSettings) {
                            Text("الإعدادات", color = C_TEXT, fontSize = 12.sp)
                        }
                    }
                }
            }

            if (def != null && def.auth == AuthType.TOKEN) {
                item {
                    SectionCard(title = "مفتاح الربط", subtitle = meta.tokenPlaceholder.ifBlank { "ألصق التوكن هنا" }) {
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            label = { Text(meta.tokenLabel) },
                            placeholder = { Text(meta.tokenPlaceholder, fontSize = 12.sp) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (def.tokenHint.isNotBlank()) {
                            Text(def.tokenHint, color = C_MUTED, fontSize = 11.sp)
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { onSaveToken(token) },
                                enabled = !anyBusy && token.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = C_TEXT)
                            ) {
                                Text(if (connected) "تحديث" else "حفظ وربط", color = C_BG)
                            }
                            if (connected) {
                                OutlinedButton(onClick = onTest, enabled = !anyBusy) {
                                    Text("اختبار", color = C_TEXT)
                                }
                                OutlinedButton(onClick = onDisconnect, enabled = !anyBusy) {
                                    Text("فصل", color = C_TEXT)
                                }
                            }
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = C_TEXT,
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                    }
                }
            }

            if (def != null && def.auth == AuthType.CUSTOM) {
                item {
                    SectionCard(title = "بيانات الخدمة", subtitle = "يُسمح بمسارات نسبية على نفس النطاق فقط") {
                        OutlinedTextField(
                            value = base,
                            onValueChange = { base = it },
                            label = { Text("https://api.example.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = header,
                            onValueChange = { header = it },
                            label = { Text("اسم الرأس (Authorization أو X-API-Key)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = value,
                            onValueChange = { value = it },
                            label = { Text("قيمة الرأس (Bearer ... أو المفتاح)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { onSaveGeneric(base, header, value) },
                                enabled = !anyBusy && base.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = C_TEXT)
                            ) {
                                Text(if (connected) "تحديث" else "حفظ وربط", color = C_BG)
                            }
                            if (connected) {
                                OutlinedButton(onClick = onDisconnect, enabled = !anyBusy) {
                                    Text("فصل", color = C_TEXT)
                                }
                            }
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = C_TEXT,
                                    strokeWidth = 2.dp
                                )
                            }
                        }
                    }
                }
            }

            if (meta.steps.isNotEmpty()) {
                item {
                    SectionCard(title = "خطوات الربط", subtitle = "بالترتيب") {
                        meta.steps.forEachIndexed { index, step ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "${index + 1}.",
                                    color = C_MUTED,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(step, color = Color(0xFFD0D0D0), fontSize = 12.sp)
                            }
                        }
                        if (meta.helpUrl.isNotBlank()) {
                            Button(
                                onClick = {
                                    runCatching { uriHandler.openUri(meta.helpUrl) }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
                            ) {
                                Text(meta.helpLabel, color = C_TEXT, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            if (def != null && def.auth == AuthType.GOOGLE) {
                item {
                    GoogleSetupCard(prefs = prefs, expandedDefault = false, onChanged = {})
                }
            }
        }
    }
}

// ---------------- مشترك ----------------

@Composable
private fun GoogleSetupCard(
    prefs: SharedPreferences,
    expandedDefault: Boolean,
    onChanged: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    var expanded by remember { mutableStateOf(expandedDefault) }
    var googleId by remember { mutableStateOf(ConnectorAuth.googleClientId(prefs)) }
    var googleSecret by remember { mutableStateOf(ConnectorAuth.googleClientSecret(prefs)) }
    var saved by remember { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = C_CARD)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("إعداد Google OAuth", color = C_TEXT, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        if (googleId.isBlank()) "مطلوب مرة واحدة لموصلات Google" else "مُعدّ ✅",
                        color = C_MUTED,
                        fontSize = 11.sp
                    )
                }
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = C_TEXT
                )
            }
            if (expanded) {
            Text(
                "أنشئ OAuth Client من نوع Desktop app في Google Cloud Console، وفعّل الـ APIs التي تريدها، " +
                    "ثم ألصق Client ID وSecret هنا. التطبيق يستخدم PKCE مع redirect محلي ثابت (127.0.0.1).",
                color = C_MUTED,
                fontSize = 11.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    ConnectorAuth.defaultRedirectUri,
                    color = C_TEXT,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(ConnectorAuth.defaultRedirectUri))
                    saved = "✅ نُسخ رابط إعادة التوجيه"
                }) { Text("نسخ", color = C_TEXT, fontSize = 11.sp) }
            }
            OutlinedTextField(
                value = googleId,
                onValueChange = { googleId = it },
                label = { Text("Google OAuth Client ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = googleSecret,
                onValueChange = { googleSecret = it },
                label = { Text("Client Secret") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        ConnectorAuth.saveGoogleClient(prefs, googleId, googleSecret)
                        saved = "✅ حُفظ إعداد Google"
                        onChanged()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = C_TEXT)
                ) { Text("حفظ الإعداد", color = C_BG) }
                TextButton(onClick = {
                    runCatching { uriHandler.openUri("https://console.cloud.google.com/apis/credentials") }
                }) { Text("فتح Google Cloud", color = C_TEXT, fontSize = 11.sp) }
            }
            if (saved.isNotBlank()) Text(saved, color = C_TEXT, fontSize = 11.sp)
            Text(
                "1) أنشئ مشروعاً في console.cloud.google.com.\n" +
                    "2) APIs & Services ← Library: فعّل Drive وGmail وCalendar وYouTube حسب حاجتك.\n" +
                    "3) OAuth consent screen: اختر External وأضف بريدك في Test users.\n" +
                    "4) Credentials ← Create Credentials ← OAuth client ID ← Desktop app.\n" +
                    "5) انسخ Client ID وSecret ثم احفظ هنا.\n" +
                    "ملاحظة: في وضع Testing ينتهي الربط بعد 7 أيام؛ اضغط Publish app للنشر.",
                color = Color(0xFFD0D0D0),
                fontSize = 11.sp
            )
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = C_CARD)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = C_TEXT, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            if (subtitle != null) Text(subtitle, color = C_MUTED, fontSize = 11.sp)
            content()
        }
    }
}
