package com.lion.ai.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.Contact
import com.lion.ai.agent.ActionKind
import com.lion.ai.agent.SimCard
import com.lion.ai.agent.TimeFmt
import java.util.Calendar

/** القيم المثبتة قبل أي رسالة أو مكالمة: المستلم، الشريحة، النص، والوقت. */
data class CommsRequest(
    val kind: ActionKind,
    val name: String,
    val number: String,
    val text: String,
    val at: Long?,
    val subId: Int
)

/**
 * شاشة تثبيت القيم: اسم أو رقم، الشريحة، نص الرسالة، والوقت (الآن أو موعد).
 * بعد الضغط على زر واحد يعمل الطلب تلقائياً بلا أي سؤال آخر.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommsSetupScreen(
    contacts: List<Contact>,
    sims: List<SimCard>,
    initialSubId: Int,
    onBack: () -> Unit,
    onConfirm: (CommsRequest) -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var subId by remember { mutableStateOf(initialSubId) }
    var offsetMinutes by remember { mutableStateOf(0L) }
    var customAt by remember { mutableStateOf<Long?>(null) }

    val digits = query.filter { it.isDigit() || it == '+' }
    val looksLikeNumber = query.trim().isNotEmpty() && digits.length >= 5 &&
        digits.length >= query.trim().length - 3
    val matches = remember(query) {
        if (query.isBlank() || looksLikeNumber) emptyList() else
            contacts.filter {
                it.name.contains(query.trim(), true) || it.number.contains(query.trim())
            }.take(5)
    }

    fun pickCustom() {
        val cal = Calendar.getInstance()
        DatePickerDialog(
            context,
            { _, y, m, d ->
                TimePickerDialog(
                    context,
                    { _, h, min ->
                        val picked = Calendar.getInstance().apply {
                            set(Calendar.YEAR, y)
                            set(Calendar.MONTH, m)
                            set(Calendar.DAY_OF_MONTH, d)
                            set(Calendar.HOUR_OF_DAY, h)
                            set(Calendar.MINUTE, min)
                            set(Calendar.SECOND, 0)
                        }
                        customAt = picked.timeInMillis
                        offsetMinutes = 0L
                    },
                    cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE),
                    false
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    fun fireAt(kind: ActionKind) {
        val now = System.currentTimeMillis()
        val at = when {
            customAt != null -> customAt
            offsetMinutes <= 0L -> null
            else -> now + offsetMinutes * 60_000L
        }
        val target = if (number.isNotBlank()) {
            number.trim()
        } else matches.firstOrNull()?.number.orEmpty().ifBlank { digits }
        if (target.isBlank()) return
        val label = name.ifBlank {
            matches.firstOrNull { it.number == target }?.name ?: target
        }
        onConfirm(CommsRequest(kind, label, target, text.trim(), at, subId))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("رسالة أو اتصال تلقائي", color = Color(0xFFEDEDED)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, "رجوع", tint = Color(0xFFEDEDED))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1A1A1A))
            )
        },
        containerColor = Color(0xFF0D0D0D)
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                "املأ القيم مرة واحدة، ثم يبدأ الطلب تلقائياً في وقته.",
                color = Color(0xFFB0B0B0),
                fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    number = ""
                    name = ""
                },
                label = { Text("اسم المرسل إليه أو رقم الهاتف") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))

            matches.forEach { c ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF232323))
                        .clickable {
                            name = c.name
                            number = c.number
                            query = c.name + " · " + c.number
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(c.name, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(c.number, color = Color(0xFFB0B0B0), fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
            }
            if (looksLikeNumber && number.isBlank()) {
                Text(
                    "سيُستخدم الرقم: $digits",
                    color = Color(0xFF8FD18F),
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(6.dp))
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("موضوع الرسالة أو نص الطلب") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(16.dp))
            Text("يمكن منح صلاحية جهات الاتصال والشرائح والرسائل لحفظ ردود الرسائل المرتبطة؛ تبقى الصلاحيات اختيارية.", color = Color(0xFFB0B0B0), fontSize = 11.sp)
            Text("شريحة الاتصال", color = Color(0xFFEDEDED), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            if (sims.isEmpty()) {
                Text(
                    "لم أقرأ الشرائح. اسمح بصلاحية الهاتف لاختيار الشريحة.",
                    color = Color(0xFFD0A050),
                    fontSize = 12.sp
                )
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChipButton(label = "تلقائي", selected = subId < 0) { subId = -1 }
                    sims.forEach { sim ->
                        ChipButton(
                            label = sim.title,
                            selected = subId == sim.subId
                        ) { subId = sim.subId }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("التوقيت", color = Color(0xFFEDEDED), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ChipButton("الآن", customAt == null && offsetMinutes == 0L) {
                    customAt = null
                    offsetMinutes = 0L
                }
                ChipButton("بعد ١٥ دقيقة", offsetMinutes == 15L) { customAt = null; offsetMinutes = 15L }
                ChipButton("بعد ساعة", offsetMinutes == 60L) { customAt = null; offsetMinutes = 60L }
                ChipButton("غداً ٩ صباحاً", offsetMinutes == 1440L) { customAt = null; offsetMinutes = 1440L }
                ChipButton("بعد غد ٩ صباحاً", offsetMinutes == 2880L) { customAt = null; offsetMinutes = 2880L }
                ChipButton("موعد آخر", customAt != null) { pickCustom() }
            }

            Spacer(Modifier.height(10.dp))
            val whenText = when {
                customAt != null -> customAt!!.let { "⏱ " + TimeFmt.whenText(it) }
                offsetMinutes > 0L ->
                    "⏱ " + TimeFmt.whenText(System.currentTimeMillis() + offsetMinutes * 60_000L)
                else -> "⚡ الآن"
            }
            Text(
                whenText + " · " + if (sims.firstOrNull { it.subId == subId } != null)
                    sims.first { it.subId == subId }.title else "تلقائي: المتاحة قبل التنفيذ",
                color = Color(0xFFB0B0B0),
                fontSize = 12.sp
            )

            Spacer(Modifier.height(18.dp))
            val canRun = number.isNotBlank() || matches.isNotEmpty() || digits.length >= 5
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { fireAt(ActionKind.SMS) },
                    enabled = canRun && text.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("📨 رسالة", color = Color(0xFF0D0D0D))
                }
                Button(
                    onClick = { fireAt(ActionKind.CALL) },
                    enabled = canRun,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E)),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("📞 اتصال", color = Color.White)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "لا سؤال بعد هذا الزر: يُرسل أو يتصل في وقته، ويُسجَّل في سجل الرسائل والاتصالات.",
                color = Color(0xFF8A8A8A),
                fontSize = 11.sp
            )
            Spacer(Modifier.width(1.dp))
        }
    }
}

@Composable
private fun ChipButton(label: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color(0xFFEDEDED) else Color(0xFF232323)
        ),
        shape = RoundedCornerShape(20.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Text(label, color = if (selected) Color(0xFF0D0D0D) else Color.White, fontSize = 12.sp)
    }
}
