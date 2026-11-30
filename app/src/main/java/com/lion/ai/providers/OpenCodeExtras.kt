package com.lion.ai.providers
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import org.json.JSONObject
import com.lion.ai.tools.McpServerControl

private val XGOLD = Color(0xFFEDEDED)
private val XMUTED = Color(0xFF9A9A9A)

/** تقوية OpenCode: مزامنة المنصات، خوادم MCP، وكلاء مخصصون، وقواعد المشروع AGENTS.md. */
@Composable
fun OpenCodeExtrasCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var config by remember { mutableStateOf(JSONObject()) }
    var rules by remember { mutableStateOf("") }
    var mcpStatuses by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var provId by remember { mutableStateOf("") }
    var provName by remember { mutableStateOf("") }
    var provUrl by remember { mutableStateOf("") }
    var provKey by remember { mutableStateOf("") }
    var provModels by remember { mutableStateOf("") }
    var mcpName by remember { mutableStateOf("") }
    var mcpTarget by remember { mutableStateOf("") }
    var mcpExtras by remember { mutableStateOf("") }
    var agentName by remember { mutableStateOf("") }
    var agentDesc by remember { mutableStateOf("") }
    var agentPrompt by remember { mutableStateOf("") }
    var mcpDetail by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val (c, r) = withContext(Dispatchers.IO) {
            runCatching { OpenCodeConfig.load(context) to OpenCodeConfig.loadRules(context) }
                .getOrDefault(JSONObject() to "")
        }
        config = c
        rules = r
    }

    fun applyConfig(mutate: (JSONObject) -> JSONObject) {
        scope.launch {
            busy = true
            status = "⏳ جارٍ التطبيق وإعادة تشغيل الخادم (قد يستغرق دقيقة)…"
            status = withContext(Dispatchers.IO) {
                runCatching { OpenCodeConfig.applyAndVerify(context, mutate) }
                    .getOrElse { "❌ ${it.message ?: it.javaClass.simpleName}" }
            }
            config = withContext(Dispatchers.IO) { runCatching { OpenCodeConfig.load(context) }.getOrDefault(JSONObject()) }
            mcpStatuses = withContext(Dispatchers.IO) { runCatching { OpenCodeLocal.mcpStatus() }.getOrDefault(emptyMap()) }
            busy = false
        }
    }

    val colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = XGOLD, unfocusedBorderColor = Color(0xFF2A2A2A),
        focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = XGOLD
    )

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1A1A1A), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("تقوية OpenCode", color = XGOLD, fontWeight = FontWeight.Bold)

        // 1) المنصات المضافة من الطرفية
        Text(
            "أضفت منصة بـ opencode auth login من الطرفية؟ أعد تشغيل الخادم لتظهر موديلاتها في قائمة الاختيار.",
            color = XMUTED, fontSize = 11.sp
        )
        Button(
            enabled = !busy,
            onClick = {
                scope.launch {
                    busy = true
                    status = "⏳ إعادة التشغيل والمزامنة…"
                    status = withContext(Dispatchers.IO) {
                        runCatching { OpenCodeLocal.restartAndSync() }.getOrElse { "❌ ${it.message ?: it.javaClass.simpleName}" }
                    }
                    busy = false
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
        ) { Text("إعادة تشغيل ومزامنة المنصات", color = XGOLD, fontSize = 12.sp) }

        // منصات مخصصة لـ OpenCode (تبقى كلها معاً ويظهر موديلاتها في المنتقي)
        Spacer(Modifier.height(6.dp))
        Text("➕ منصات مخصصة لـ OpenCode", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
            "أضف أي منصة متوافقة مع OpenAI بمفتاحها وموديلاتها دون حذف ما سبق؛ تظهر موديلاتها في قائمة الاختيار تحت OpenCode.",
            color = XMUTED, fontSize = 11.sp
        )
        OpenCodeConfig.providerList(config).forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name + " (" + p.id + ")" + if (p.hasKey) " 🔑" else "", color = Color.White, fontSize = 12.sp)
                    Text(p.baseUrl + " · " + p.models.size + " موديل", color = XMUTED, fontSize = 10.sp, maxLines = 2)
                }
                TextButton(enabled = !busy, onClick = { applyConfig { OpenCodeConfig.removeProvider(it, p.id) } }) {
                    Text("حذف", color = Color(0xFFEDEDED), fontSize = 11.sp)
                }
            }
        }
        OutlinedTextField(provId, { provId = it.trim() }, singleLine = true, label = { Text("معرّف المنصة (إنجليزي صغير)") }, colors = colors, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(provName, { provName = it }, singleLine = true, label = { Text("الاسم الظاهر") }, colors = colors, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(provUrl, { provUrl = it.trim() }, singleLine = true, label = { Text("Base URL (مثل https://api.x.com/v1)") }, colors = colors, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(provKey, { provKey = it }, singleLine = true, label = { Text("المفتاح (يُحفظ في إعداد OpenCode داخل التطبيق)") }, colors = colors, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(provModels, { provModels = it }, label = { Text("الموديلات مفصولة بفواصل") }, colors = colors, modifier = Modifier.fillMaxWidth())
        Button(
            enabled = !busy && provId.isNotBlank() && provUrl.isNotBlank() && provModels.isNotBlank(),
            onClick = {
                val a = provId; val b = provName; val c = provUrl; val d = provKey; val e = provModels
                applyConfig { OpenCodeConfig.addProvider(it, a, b, c, d, e) }
                provId = ""; provName = ""; provUrl = ""; provKey = ""; provModels = ""
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
        ) { Text("إضافة منصة", color = Color(0xFF0D0D0D)) }

        // 2) خوادم MCP (قسم منسدل واحد: بعيدة / محلية / OpenCode)
        Spacer(Modifier.height(6.dp))
        CollapsibleSection("🧩 خوادم MCP", "بعيدة (خارج الهاتف) · محلية (Termux) · OpenCode", initiallyExpanded = false) {
            CollapsibleSection("🌐 البعيدة — إضافة وحذف وفحص وتوكن", "تعمل على خوادم خارجية ولا تستهلك ذاكرة الهاتف", initiallyExpanded = true, nested = true) {
                RemoteMcpSection()
            }
            CollapsibleSection("📱 المحلية (Termux)", "تشغيل وإيقاف وإضافة خادم محلي", nested = true) {
                LocalMcpSection()
            }
            CollapsibleSection("⚙️ خوادم OpenCode", "قائمة خوادم OpenCode وفحصها وإضافة جديد", nested = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("خوادم OpenCode", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            status = "⏳ فحص حالة الخوادم (قد يشغّل OpenCode إن كان متوقفاً)…"
                            val result = withContext(Dispatchers.IO) { runCatching { OpenCodeLocal.mcpStatus() } }
                            result.onSuccess { mcpStatuses = it; status = if (it.isEmpty()) "لا توجد خوادم MCP مسجّلة في OpenCode." else "" }
                            result.onFailure { status = "❌ ${it.message ?: it.javaClass.simpleName}" }
                            busy = false
                        }
                    }
                ) { Text("فحص الحالة", color = XGOLD, fontSize = 11.sp) }
            }
            Text(
                "أدوات إضافية لـ OpenCode. أمر محلي مثل: npx -y @modelcontextprotocol/server-filesystem /workspace — أو رابط https لخادم بعيد.",
                color = XMUTED, fontSize = 11.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    enabled = !busy,
                    onClick = { applyConfig { OpenCodeConfig.normalizeMcp(it) } },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
                ) { Text("🛠 إصلاح المسارات والمهلة", color = XGOLD, fontSize = 11.sp) }
                Button(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            status = "⏳ اختبار أوامر MCP المحلية داخل البيئة (حتى 40ث لكل خادم)…"
                            status = withContext(Dispatchers.IO) {
                                runCatching {
                                    val specs = OpenCodeConfig.localMcpSpecs(OpenCodeConfig.normalizeMcp(config))
                                    if (specs.isEmpty()) "لا توجد خوادم محلية للاختبار."
                                    else specs.joinToString("\n\n") { OpenCodeLocal.probeLocalMcp(context, it) }
                                }.getOrElse { "❌ ${it.message ?: it.javaClass.simpleName}" }
                            }
                            busy = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A))
                ) { Text("اختبار الأوامر", color = XGOLD, fontSize = 11.sp) }
            }
            OpenCodeConfig.mcpList(config).forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name + " · " + (if (m.type == "remote") "بعيد" else "محلي"), color = Color.White, fontSize = 12.sp)
                        Text(m.target, color = XMUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace, maxLines = 2)
                        mcpStatuses[m.name]?.let { st ->
                            Text(st, color = if (st.startsWith("✅")) Color(0xFFEDEDED) else if (st.startsWith("❌")) Color(0xFFEDEDED) else XMUTED, fontSize = 11.sp)
                        }
                    }
                    TextButton(onClick = { mcpDetail = OpenCodeConfig.describeMcp(config, m.name) }) {
                        Text("الإعداد", color = XGOLD, fontSize = 11.sp)
                    }
                    TextButton(enabled = !busy, onClick = { applyConfig { OpenCodeConfig.removeMcp(it, m.name) } }) {
                        Text("حذف", color = Color(0xFFEDEDED), fontSize = 11.sp)
                    }
                }
            }
            OutlinedTextField(mcpName, { mcpName = it.trim() }, singleLine = true, label = { Text("اسم الخادم (إنجليزي صغير)") }, colors = colors, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(mcpTarget, { mcpTarget = it }, singleLine = true, label = { Text("الأمر أو الرابط") }, colors = colors, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                mcpExtras, { mcpExtras = it }, colors = colors, maxLines = 4,
                label = { Text("اختياري: للرابط ترويسة (Authorization: Bearer xxx) — للأمر متغير (KEY=قيمة)، سطر لكل واحد") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 70.dp)
            )
            Button(
                enabled = !busy && mcpName.isNotBlank() && mcpTarget.isNotBlank(),
                onClick = {
                    val n = mcpName; val t = mcpTarget; val x = mcpExtras
                    applyConfig { OpenCodeConfig.addMcp(it, n, t, x) }
                    scope.launch(Dispatchers.IO) { McpServerControl.onMcpAdded(context, n, t) }
                    mcpName = ""; mcpTarget = ""; mcpExtras = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
            ) { Text("إضافة MCP", color = Color(0xFF0D0D0D)) }
            }
        }

        // 3) قواعد المشروع
        Spacer(Modifier.height(6.dp))
        Text("📜 قواعد المشروع (AGENTS.md)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("يقرؤها OpenCode في كل جلسة جديدة من /workspace، فلا تكرر تعليماتك.", color = XMUTED, fontSize = 11.sp)
        OutlinedTextField(
            rules, { rules = it }, colors = colors, maxLines = 8,
            label = { Text("القواعد") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp)
        )
        Button(
            enabled = !busy,
            onClick = {
                scope.launch {
                    status = withContext(Dispatchers.IO) {
                        runCatching { OpenCodeConfig.saveRules(context, rules); "✅ حُفظت القواعد (تُطبَّق على الجلسات الجديدة)" }
                            .getOrElse { "❌ ${it.message ?: it.javaClass.simpleName}" }
                    }
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
        ) { Text("حفظ القواعد", color = Color(0xFF0D0D0D)) }

        // 4) وكلاء مخصصون
        if (mcpDetail.isNotBlank()) {
            Text(mcpDetail, color = XMUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(6.dp))
        Text("🤖 وكلاء مخصصون", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("وكيل فرعي بتعليمات خاصة (مراجع كود، مختبِر…) يستدعيه OpenCode عند الحاجة.", color = XMUTED, fontSize = 11.sp)
        OpenCodeConfig.agentList(config).forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a.name, color = Color.White, fontSize = 12.sp)
                    Text(a.description, color = XMUTED, fontSize = 10.sp, maxLines = 2)
                }
                TextButton(enabled = !busy, onClick = { applyConfig { OpenCodeConfig.removeAgent(it, a.name) } }) {
                    Text("حذف", color = Color(0xFFEDEDED), fontSize = 11.sp)
                }
            }
        }
        OutlinedTextField(agentName, { agentName = it.trim() }, singleLine = true, label = { Text("اسم الوكيل (إنجليزي صغير)") }, colors = colors, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(agentDesc, { agentDesc = it }, singleLine = true, label = { Text("وصف قصير") }, colors = colors, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            agentPrompt, { agentPrompt = it }, colors = colors, maxLines = 6,
            label = { Text("تعليمات الوكيل") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp)
        )
        Button(
            enabled = !busy && agentName.isNotBlank() && agentDesc.isNotBlank() && agentPrompt.isNotBlank(),
            onClick = {
                val n = agentName; val d = agentDesc; val p = agentPrompt
                applyConfig { OpenCodeConfig.addAgent(it, n, d, p) }
                agentName = ""; agentDesc = ""; agentPrompt = ""
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
        ) { Text("إضافة وكيل", color = Color(0xFF0D0D0D)) }

        if (status.isNotBlank()) {
            Text(
                status,
                color = if (status.startsWith("✅")) Color(0xFFEDEDED) else if (status.startsWith("⏳")) XMUTED else Color(0xFFEDEDED),
                fontSize = 11.sp
            )
        }
    }
}
