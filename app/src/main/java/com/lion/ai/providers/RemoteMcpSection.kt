package com.lion.ai.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.data.SecurePrefs
import com.lion.ai.tools.McpCatalog
import com.lion.ai.tools.McpClient
import com.lion.ai.tools.McpOAuth
import com.lion.ai.tools.McpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RG_GOLD = Color(0xFFEDEDED)
private val RG_MUTED = Color(0xFF9A9A9A)

/**
 * خوادم MCP البعيدة (لا تستهلك ذاكرة الهاتف): قائمة الدليل مع إضافة وحذف وفحص مباشر،
 * وخانة توكن لما يتطلبه، وإضافة خادم مخصص برابط. الحالة: ✅ متصل / ❌ فشل / ⚪ غير مفحوص.
 */
@Composable
fun RemoteMcpSection() {
    val context = LocalContext.current
    val prefs = remember { SecurePrefs.get(context) }
    val scope = rememberCoroutineScope()
    var added by remember { mutableStateOf(emptyList<McpServer>()) }
    val tokens = remember { mutableStateMapOf<String, String>() }
    val status = remember { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }
    var customName by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }
    var customToken by remember { mutableStateOf("") }
    var customClientId by remember { mutableStateOf("") }
    var customClientSecret by remember { mutableStateOf("") }

    fun reload() { added = McpClient.servers(prefs) }

    /**
     * فحص يكمل تلقائياً ما يمكن: إن رفض الخادم التوكن بـ401 يتطلّب OAuth، يبدأ الدخول
     * التلقائي فوراً (اكتشاف الخادم ← تسجيل العميل ← متصفح PKCE) ثم يعيد الفحص.
     * بذلك يكفي إدخال الرابط وضغط «إضافة/فحص» لتصبح الخوادم التي تطلب OAuth مرتبطة.
     *
     * الفحص بعد المصادقة يستعمل التوكن الجديد فعلاً (tools/list كان يخرج بلا Authorization فيفشل بـ401).
     * وإن بقي الرفض بعد مصادقة ناجحة نُظهر سببه صراحة بدل أن نبدو كأننا نطلب المصادقة من جديد دون فتح المتصفح.
     */
    fun pingWithAuth(id: String): String {
        try {
            return McpClient.ping(prefs, id)
        } catch (e: McpOAuth.McpAuthRequiredException) {
            status[id] = "🔐 يتطلب تسجيل دخول OAuth — سيُفتح المتصفح…"
            val server = McpClient.find(prefs, id) ?: error("خادم غير موجود: $id")
            val message = McpOAuth.ensureAuthorized(context.applicationContext, prefs, server, e.wwwAuthenticate, interactive = true)
            status[id] = message + "\n⏳ جارٍ التحقق من الأدوات…"
            return try {
                message + "\n" + McpClient.ping(prefs, id)
            } catch (again: McpOAuth.McpAuthRequiredException) {
                throw IllegalStateException(
                    "تمت المصادقة لكن الخادم ما زال يرفض التوكن (HTTP 401). " +
                        "تحقق أن الحساب الذي سجّلت به يملك صلاحية على هذا الخادم، " +
                        "ثم احذف الخادم وأضفه من جديد إن استمر ذلك."
                )
            }
        }
    }

    fun run(id: String, work: () -> String) {
        scope.launch {
            busy = true
            status[id] = "⏳ جارٍ التنفيذ…"
            status[id] = withContext(Dispatchers.IO) {
                runCatching(work).getOrElse { "❌ ${it.message ?: it.javaClass.simpleName}" }
            }
            reload()
            busy = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    val colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = RG_GOLD, unfocusedBorderColor = Color(0xFF2A2A2A),
        focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = RG_GOLD
    )

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1A1A1A), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            "تعمل على خوادم خارجية فلا تستهلك ذاكرة الهاتف. أضف الخادم، ضع التوكن إن لزم، ثم افحصه.",
            color = RG_MUTED, fontSize = 11.sp
        )
        // LION-MCP-DOMAINS: الدليل مصنّف بالمجالات — كل خادم يظهر تحت مجاله،
        // فيعرف المستخدم أي خادم يخدم أي طلب قبل إضافته بدل قائمة مسطّحة.
        McpCatalog.grouped().forEach { (domain, entries) ->
            val remote = entries.filter { it.remote }
            if (remote.isEmpty()) return@forEach
            Text(
                domain.icon + " " + domain.label + " — " + remote.size + " خادم",
                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold
            )
            remote.forEach { entry ->
                val server = added.firstOrNull { it.id == entry.id }
                val isAdded = server != null
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        (if (isAdded) "🟢 " else "⚪ ") + entry.name +
                            (if (entry.needsToken) " · يتطلب توكن" else " · بلا توكن"),
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                    Text(entry.description, color = RG_MUTED, fontSize = 10.sp, maxLines = 4)
                    Text(entry.target, color = RG_MUTED, fontSize = 9.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                    if (entry.needsToken || (isAdded && server!!.token.isNotBlank())) {
                        OutlinedTextField(
                            value = tokens[entry.id] ?: "",
                            onValueChange = { tokens[entry.id] = it.trim() },
                            singleLine = true,
                            label = { Text(if (isAdded && server!!.token.isNotBlank()) "توكن جديد (المحفوظ مخفي)" else "التوكن") },
                            visualTransformation = PasswordVisualTransformation(),
                            colors = colors,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!isAdded) {
                            Button(
                                enabled = !busy && (!entry.needsToken || !tokens[entry.id].isNullOrBlank()),
                                onClick = {
                                    run(entry.id) {
                                        val resolved = McpCatalog.resolveServer(entry.id, entry.name, entry.id, tokens[entry.id].orEmpty(), true)
                                            ?: error("تعذّر تجهيز الخادم")
                                        McpClient.addServer(prefs, resolved)
                                        tokens.remove(entry.id)
                                        pingWithAuth(entry.id)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = RG_GOLD)
                            ) { Text("إضافة", color = Color(0xFF0D0D0D), fontSize = 11.sp) }
                        } else {
                            Button(
                                enabled = !busy,
                                onClick = { run(entry.id) { pingWithAuth(entry.id) } },
                                colors = ButtonDefaults.buttonColors(containerColor = RG_GOLD)
                            ) { Text("فحص", color = Color(0xFF0D0D0D), fontSize = 11.sp) }
                            Spacer(Modifier.width(4.dp))
                            if (!tokens[entry.id].isNullOrBlank()) {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        run(entry.id) {
                                            McpClient.addServer(prefs, server!!.copy(token = tokens[entry.id].orEmpty()))
                                            tokens.remove(entry.id)
                                            "✅ حُفظ التوكن. اضغط «فحص»."
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
                                ) { Text("حفظ التوكن", color = RG_GOLD, fontSize = 11.sp) }
                            }
                            TextButton(
                                enabled = !busy,
                                onClick = { run(entry.id) { if (McpClient.removeServer(prefs, entry.id)) "✅ حُذف." else "❌ غير موجود." } }
                            ) { Text("حذف", color = RG_GOLD, fontSize = 11.sp) }
                        }
                    }
                    status[entry.id]?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = if (it.startsWith("✅")) RG_GOLD else RG_MUTED, fontSize = 11.sp)
                    }
                }
            }
        }
        val deprecated = added.filter { McpCatalog.deprecatedReason(it.id) != null }
        if (deprecated.isNotEmpty()) {
            Text(
                "⛔ خوادم لا تقدّم خدمة حقيقية (محذوفة من الدليل) — احذفها:",
                color = Color(0xFFFFB4A9), fontSize = 12.sp, fontWeight = FontWeight.SemiBold
            )
            deprecated.forEach { s ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(s.name + " (" + s.id + ")", color = Color.White, fontSize = 11.sp)
                    Text(McpCatalog.deprecatedReason(s.id).orEmpty(), color = RG_MUTED, fontSize = 10.sp)
                    TextButton(
                        enabled = !busy,
                        onClick = { run(s.id) { if (McpClient.removeServer(prefs, s.id)) "✅ حُذف." else "❌ غير موجود." } }
                    ) { Text("حذف", color = RG_GOLD, fontSize = 11.sp) }
                }
            }
        }

        val catalogIds = McpCatalog.REMOTE_ENTRIES.map { it.id }.toSet()
        val custom = added.filter { it.id !in catalogIds }
        if (custom.isNotEmpty()) {
            Text("خوادم مضافة يدوياً", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            custom.forEach { s ->
                Column(Modifier.fillMaxWidth()) {
                    Text("🟢 " + s.name + " · " + s.url, color = Color.White, fontSize = 11.sp, maxLines = 2)
                    Row {
                        Button(
                            enabled = !busy,
                            onClick = { run(s.id) { pingWithAuth(s.id) } },
                            colors = ButtonDefaults.buttonColors(containerColor = RG_GOLD)
                        ) { Text("فحص", color = Color(0xFF0D0D0D), fontSize = 11.sp) }
                        TextButton(
                            enabled = !busy,
                            onClick = { run(s.id) { if (McpClient.removeServer(prefs, s.id)) "✅ حُذف." else "❌ غير موجود." } }
                        ) { Text("حذف", color = RG_GOLD, fontSize = 11.sp) }
                    }
                    status[s.id]?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = if (it.startsWith("✅")) RG_GOLD else RG_MUTED, fontSize = 11.sp)
                    }
                }
            }
        }

        Text("➕ إضافة خادم بعيد برابطه (Streamable HTTP)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        OutlinedTextField(
            value = customName, onValueChange = { customName = it }, singleLine = true,
            label = { Text("الاسم") }, colors = colors, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = customUrl, onValueChange = { customUrl = it.trim() }, singleLine = true,
            label = { Text("الرابط https://…") }, colors = colors, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = customToken, onValueChange = { customToken = it.trim() }, singleLine = true,
            label = { Text("التوكن (اختياري)") }, visualTransformation = PasswordVisualTransformation(),
            colors = colors, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = customClientId, onValueChange = { customClientId = it.trim() }, singleLine = true,
            label = { Text("Client ID (اختياري — فقط إن لم يدعم الخادم التسجيل التلقائي)") },
            colors = colors, modifier = Modifier.fillMaxWidth()
        )
        if (customClientId.isNotBlank()) {
            OutlinedTextField(
                value = customClientSecret, onValueChange = { customClientSecret = it.trim() }, singleLine = true,
                label = { Text("Client Secret (اختياري)") }, visualTransformation = PasswordVisualTransformation(),
                colors = colors, modifier = Modifier.fillMaxWidth()
            )
            Text(
                "سجّل لدى مزوّد OAuth عنوان إعادة التوجيه: " + McpOAuth.redirectHints(),
                color = RG_MUTED, fontSize = 10.sp
            )
        }
        Button(
            enabled = !busy && customName.isNotBlank() && customUrl.startsWith("https://"),
            onClick = {
                val n = customName.trim(); val u = customUrl; val t = customToken
                val cid = customClientId; val csec = customClientSecret
                val id = n.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').take(32).ifBlank { "mcp_" + (added.size + 1) }
                customName = ""; customUrl = ""; customToken = ""; customClientId = ""; customClientSecret = ""
                // بعد الإضافة فحص فوري: خادم يتطلب OAuth يفتح المتصفح تلقائياً من هذا الضغط نفسه
                // (وهو تفاعل مستخدم حاضر، فلا قيود إطلاق نشاط الخلفية).
                run(id) {
                    if (cid.isNotBlank()) McpOAuth.saveManualClient(prefs, id, cid, csec)
                    McpClient.addServer(prefs, McpServer(id = id, name = n, url = u, token = t, enabled = true))
                    pingWithAuth(id)
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = RG_GOLD)
        ) { Text("إضافة", color = Color(0xFF0D0D0D)) }
    }
}
