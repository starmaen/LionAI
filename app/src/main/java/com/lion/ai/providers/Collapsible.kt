package com.lion.ai.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** قسم منسدل قابل للطي: الرأس يظهر دائماً (عنوان + ملخص + سهم)، والمحتوى عند الفتح فقط. */
@Composable
fun CollapsibleSection(
    title: String,
    summary: String = "",
    initiallyExpanded: Boolean = false,
    nested: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    Column(
        Modifier.fillMaxWidth()
            .background(if (nested) Color(0xFF151515) else Color(0xFF1A1A1A), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (nested) 12.sp else 14.sp)
                if (summary.isNotBlank()) Text(summary, color = Color(0xFF9A9A9A), fontSize = 10.sp)
            }
            Text(if (expanded) "▲" else "▼", color = Color(0xFFEDEDED), fontSize = 12.sp)
        }
        if (expanded) content()
    }
}
