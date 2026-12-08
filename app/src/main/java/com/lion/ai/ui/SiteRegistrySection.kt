package com.lion.ai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.lion.ai.data.SecurePrefs
import com.lion.ai.web.SiteRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SR_CARD = Color(0xFF1A1A1A)
private val SR_GOLD = Color(0xFFEDEDED)
private val SR_MUTED = Color(0xFF9A9A9A)

/**
 * إدارة مواقع الويب داخل «البيئة المحلية» — بنفس منطق خوادم MCP: إضافة، تفعيل/تعطيل فوري،
 * حذف، وتصنيف. الموقع المفعّل يدخل فهرس المزود والتأريض التلقائي؛ المعطّل يبقى محفوظاً فقط.
 *
 * الواجهة مطويّة افتراضياً: سطر واحد يعرض العدد والحالة، وزر ⚙ بجانب الأيقونة يفتح
 * لوحة الإعدادات (إضافة/حذف/تفعيل/تصفية/فهرس/اختبار) ويغلقها — كي لا تتحول القائمة
 * الطويلة إلى جدار نصي داخل شاشة الإعدادات.
 */
@Composable
fun SiteRegistrySection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { SecurePrefs.get(context) }

    var sites by remember { mutableStateOf(SiteRegistry.load(prefs)) }
    var expanded by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var newUrl by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newSearch by remember { mutableStateOf("") }
    var newCategory by remember { mutableStateOf("general") }
    var status by remember { mutableStateOf("") }
    var testQuery by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun reload() { sites = SiteRegistry.load(prefs) }

    fun persist(list: List<SiteRegistry.Site>) {
        SiteRegistry.save(prefs, list)
        sites = list
    }

    val colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = SR_GOLD,
        unfocusedBorderColor = Color(0xFF2A2A2A),
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        cursorColor = SR_GOLD
    )

    val shown = SiteRegistry.selectAll(sites, filter)
    val onCount = SiteRegistry.enabledSites(sites).size

    Column(
        Modifier.fillMaxWidth().background(SR_CARD, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // ── السطر الدائم: الأيقونة + العنوان + العدد + زر فتح/إغلاق اللوحة ──
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("🌐 مواقع الويب", color = SR_GOLD, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    "المفعّل: $onCount من ${sites.size} — التصنيفات: ${SiteRegistry.CATEGORIES.size}",
                    color = SR_MUTED, fontSize = 11.sp
                )
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(
                    if (expanded) "⚙ إغلاق ▲" else "⚙ إعدادات ▼",
                    color = SR_GOLD, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }

        // ملخّص مضغوط: أسماء المواقع المفعّلة في سطر واحد (يُقصّ) — بلا قائمة طويلة.
        if (!expanded) {
            val names = SiteRegistry.enabledSites(sites).joinToString(" · ") { it.name }
            Text(
                if (names.isBlank()) "لا مواقع مفعّلة — اضغط «⚙ إعدادات» لإضافة موقع."
                else names.take(160) + if (names.length > 160) " …" else "",
                color = SR_MUTED, fontSize = 11.sp
            )
            if (status.isNotBlank()) Text(status, color = SR_GOLD, fontSize = 11.sp)
            return@Column
        }

        // ── اللوحة المفتوحة: الشرح والتصفية والقائمة والإضافة والفهرس والاختبار ──
        Text(
            "الموقع المفعّل يدخل فهرس المزود (يراه كل مزود قبل أن يبحث) ويُستخدم في التأريض التلقائي " +
                "وفي أداة site_search. المعطّل يبقى محفوظاً ولا يظهر للمزود — تماماً كخادم MCP موقوف.",
            color = SR_MUTED, fontSize = 11.sp
        )

        // تصفية بالتصنيف
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { filter = "" }) {
                Text(if (filter.isBlank()) "• الكل" else "الكل", color = SR_GOLD, fontSize = 11.sp)
            }
            TextButton(onClick = { filter = "news" }) { Text("أخبار", color = SR_MUTED, fontSize = 11.sp) }
            TextButton(onClick = { filter = "sports" }) { Text("رياضة", color = SR_MUTED, fontSize = 11.sp) }
            TextButton(onClick = { filter = "science" }) { Text("علوم", color = SR_MUTED, fontSize = 11.sp) }
            TextButton(onClick = { filter = "devs" }) { Text("مطورون", color = SR_MUTED, fontSize = 11.sp) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { filter = "politics" }) { Text("سياسة", color = SR_MUTED, fontSize = 11.sp) }
            TextButton(onClick = { filter = "society" }) { Text("مجتمع", color = SR_MUTED, fontSize = 11.sp) }
            TextButton(onClick = { filter = "arts" }) { Text("فنون", color = SR_MUTED, fontSize = 11.sp) }
            TextButton(onClick = { filter = "culture" }) { Text("ثقافة", color = SR_MUTED, fontSize = 11.sp) }
            TextButton(onClick = { filter = "research" }) { Text("أبحاث", color = SR_MUTED, fontSize = 11.sp) }
        }

        shown.forEach { site ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (site.enabled) "🟢 " else "⚪ ") + site.name,
                        color = Color.White, fontSize = 12.sp
                    )
                    Text(
                        site.domain + " · " + SiteRegistry.label(site.category) +
                            (if (site.searchTemplate.contains("{q}")) " · بحث مباشر" else ""),
                        color = SR_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace
                    )
                }
                Switch(
                    checked = site.enabled,
                    onCheckedChange = { on ->
                        persist(SiteRegistry.withEnabled(sites, site.domain, on))
                        status = (if (on) "✅ فُعّل " else "⚪ عُطّل ") + site.name
                    }
                )
                TextButton(onClick = {
                    persist(SiteRegistry.withoutSite(sites, site.domain))
                    status = "🗑 حُذف " + site.name
                }) { Text("حذف", color = SR_GOLD, fontSize = 11.sp) }
            }
        }
        if (shown.isEmpty()) Text("لا مواقع في هذا التصنيف بعد.", color = SR_MUTED, fontSize = 11.sp)
        if (status.isNotBlank()) Text(status, color = SR_GOLD, fontSize = 11.sp)

        Spacer(Modifier.height(4.dp))
        Text("➕ إضافة موقع", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        OutlinedTextField(
            value = newUrl, onValueChange = { newUrl = it.trim() }, singleLine = true,
            label = { Text("الرابط (example.com أو https://example.com)") },
            colors = colors, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = newName, onValueChange = { newName = it }, singleLine = true,
            label = { Text("الاسم (اختياري)") }, colors = colors, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = newSearch, onValueChange = { newSearch = it }, singleLine = true,
            label = { Text("قالب بحث اختياري: https://site.com/search?q={q}") },
            colors = colors, modifier = Modifier.fillMaxWidth()
        )
        // اختيار التصنيف: صفوف من الأزرار (بلا قوائم منسدلة كي لا يعتمد على إصدار Material3)
        SiteRegistry.CATEGORIES.chunked(5).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { cat ->
                    TextButton(onClick = { newCategory = cat }) {
                        Text(
                            (if (newCategory == cat) "• " else "") + SiteRegistry.label(cat),
                            color = if (newCategory == cat) SR_GOLD else SR_MUTED, fontSize = 10.sp
                        )
                    }
                }
            }
        }
        Button(
            enabled = newUrl.isNotBlank(),
            onClick = {
                val url = SiteRegistry.normalizeUrl(newUrl)
                if (url == null) {
                    status = "❌ رابط غير صالح. اكتب example.com أو https://example.com"
                } else {
                    val site = SiteRegistry.Site(
                        url,
                        newName.ifBlank { SiteRegistry.domainOf(url) },
                        SiteRegistry.normalizeCategory(newCategory),
                        newSearch.trim(),
                        true
                    )
                    persist(SiteRegistry.withSite(sites, site))
                    status = "✅ أُضيف ${site.name} (${site.domain}) — ${SiteRegistry.label(site.category)} ومفعّل"
                    newUrl = ""; newName = ""; newSearch = ""
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = SR_GOLD)
        ) { Text("إضافة وتفعيل", color = Color(0xFF0D0D0D)) }

        // ── الفهرس الذي يقرأه المزود فعلاً (نفس النص المحقون في رسالة النظام) ──
        Spacer(Modifier.height(4.dp))
        Text("📋 الفهرس الذي يقرأه المزود", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        val index = SiteRegistry.indexBlock(sites)
        Text(
            if (index.isBlank()) "فارغ — لا مواقع مفعّلة." else index,
            color = SR_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace
        )

        Spacer(Modifier.height(4.dp))
        Text("🔍 اختبار فعلي: هل يصل المزود إلى هذه المواقع؟", color = Color.White, fontSize = 12.sp)
        OutlinedTextField(
            value = testQuery, onValueChange = { testQuery = it }, singleLine = true,
            label = { Text("كلمة البحث") }, colors = colors, modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(
                enabled = !busy && testQuery.isNotBlank() && onCount > 0,
                onClick = {
                    val q = testQuery
                    scope.launch {
                        busy = true
                        testResult = "⏳ يبحث في المواقع المفعّلة…"
                        testResult = withContext(Dispatchers.IO) {
                            runCatching { SiteRegistry.search(prefs, q, "") }.getOrElse { "❌ ${it.message}" }
                        }
                        busy = false
                    }
                }
            ) { Text(if (busy) "…" else "تشغيل البحث", color = SR_GOLD, fontSize = 11.sp) }
            TextButton(enabled = !busy, onClick = { reload(); status = "🔄 حُدّثت القائمة" }) {
                Text("تحديث", color = SR_GOLD, fontSize = 11.sp)
            }
        }
        if (testResult.isNotBlank()) {
            Text(testResult, color = SR_MUTED, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.width(1.dp))
    }
}
