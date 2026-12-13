package com.lion.ai.ui
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lion.ai.agent.ChatMode
import com.lion.ai.connectors.ConnectorAuth
import com.lion.ai.connectors.ConnectorCatalog
import com.lion.ai.connectors.ConnectorMeta
import com.lion.ai.data.ChatMeta

/**
 * درج المحادثات. «الأدوات والموصلات» قائمة منسدلة واحدة تجمع كل الموصلات
 * بشعار واسم واضح، وكل صف يفتح صفحة الربط الخاصة به.
 */
@Composable
internal fun LionDrawerContent(
    prefs: SharedPreferences,
    activeChats: List<ChatMeta>,
    archivedChats: List<ChatMeta>,
    currentChat: String,
    contactsCount: Int,
    scheduledCount: Int,
    showArchive: Boolean,
    onToggleArchive: () -> Unit,
    onNewChat: () -> Unit,
    onContacts: () -> Unit,
    onScheduled: () -> Unit,
    onCommsLog: () -> Unit = {},
    onCommsSetup: () -> Unit = {},
    onImageEditor: () -> Unit,
    onGitHub: () -> Unit,
    onDevTools: () -> Unit,
    onConnectors: () -> Unit,
    onOpenConnector: (String) -> Unit,
    onMediaLibrary: () -> Unit = {},
    onOpenChat: (String) -> Unit,
    onRename: (ChatMeta) -> Unit,
    onAutoTitle: (String) -> Unit,
    onArchive: (ChatMeta) -> Unit,
    onUnarchive: (ChatMeta) -> Unit,
    onDelete: (ChatMeta) -> Unit,
    onDeleteAll: () -> Unit = {},
    onShare: (ChatMeta) -> Unit,
    onHandoff: (ChatMeta) -> Unit = {},
    onContinue: (ChatMeta) -> Unit = {}
) {
    val generalChats = activeChats.filter { it.mode != ChatMode.CODE.id }
    val codeChats = activeChats.filter { it.mode == ChatMode.CODE.id }
    var toolsOpen by remember { mutableStateOf(false) }
    val connectedCount = remember { ConnectorCatalog.all.count { ConnectorAuth.isConnected(prefs, it.id) } }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "المحادثات",
                color = Color(0xFFEDEDED),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (activeChats.isNotEmpty() || archivedChats.isNotEmpty()) {
                IconButton(onClick = onDeleteAll) {
                    Icon(Icons.Filled.Delete, "حذف كل المحادثات", tint = Color(0xFFD0D0D0))
                }
            }
        }
        Button(
            onClick = onNewChat,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
        ) {
            Text("+ محادثة جديدة", color = Color(0xFF0D0D0D))
        }
        Button(
            onClick = onContacts,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("جهات الاتصال (${contactsCount})", color = Color.White)
        }
        Button(
            onClick = onScheduled,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("المجدولات (${scheduledCount})", color = Color.White)
        }
        Button(
            onClick = onCommsSetup,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDEDED))
        ) {
            Text("📞 رسالة أو اتصال تلقائي", color = Color(0xFF0D0D0D))
        }
        Button(
            onClick = onCommsLog,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("📨 سجل الرسائل والاتصالات", color = Color.White)
        }
        Button(
            onClick = onImageEditor,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("محرر الصور", color = Color.White)
        }
        Button(
            onClick = onMediaLibrary,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("🎬 مكتبة الوسائط والتلفزيون", color = Color.White)
        }

        // قائمة الأدوات والموصلات المنسدلة
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (toolsOpen) Color(0xFF333333) else Color(0xFF262626))
                .clickable { toolsOpen = !toolsOpen }
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("🧰", fontSize = 15.sp)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "الأدوات والموصلات",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "$connectedCount مربوط من ${ConnectorCatalog.all.size}",
                    color = Color(0xFFB0B0B0),
                    fontSize = 11.sp
                )
            }
            Text(if (toolsOpen) "▲" else "▼", color = Color(0xFFD0D0D0), fontSize = 12.sp)
        }

        if (toolsOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 330.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp)
            ) {
                ToolRow("👨‍💻", "أدوات المطوّر", "مساحة العمل والمحرر والطرفية") {
                    toolsOpen = false
                    onDevTools()
                }
                ToolRow("🐙", "GitHub", "قراءة وكتابة في المستودعات") {
                    toolsOpen = false
                    onGitHub()
                }
                HorizontalDivider(color = Color(0xFF303030), modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    "الموصلات",
                    color = Color(0xFF9C9C9C),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp)
                )
                ConnectorCatalog.all.forEach { meta ->
                    DrawerConnectorRow(
                        meta = meta,
                        connected = ConnectorAuth.isConnected(prefs, meta.id)
                    ) {
                        toolsOpen = false
                        onOpenConnector(meta.id)
                    }
                }
                TextButton(
                    onClick = {
                        toolsOpen = false
                        onConnectors()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إدارة كل الموصلات", color = Color(0xFFEDEDED), fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (generalChats.isNotEmpty()) {
                item(key = "mode_general_header") {
                    Text(
                        "عام (${generalChats.size})",
                        color = Color(0xFFEDEDED),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp)
                    )
                }
                items(generalChats, key = { it.id }) { meta ->
                    ChatRow(
                        meta = meta,
                        selected = meta.id == currentChat,
                        onOpen = { onOpenChat(meta.id) },
                        onRename = { onRename(meta) },
                        onAutoTitle = { onAutoTitle(meta.id) },
                        onArchiveToggle = { onArchive(meta) },
                        onDelete = { onDelete(meta) },
                        onShare = { onShare(meta) },
                        onHandoff = { onHandoff(meta) },
                        onContinue = { onContinue(meta) }
                    )
                }
            }
            if (codeChats.isNotEmpty()) {
                item(key = "mode_code_header") {
                    Text(
                        "المطوّر (${codeChats.size})",
                        color = Color(0xFFEDEDED),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp)
                    )
                }
                items(codeChats, key = { it.id }) { meta ->
                    ChatRow(
                        meta = meta,
                        selected = meta.id == currentChat,
                        onOpen = { onOpenChat(meta.id) },
                        onRename = { onRename(meta) },
                        onAutoTitle = { onAutoTitle(meta.id) },
                        onArchiveToggle = { onArchive(meta) },
                        onDelete = { onDelete(meta) },
                        onShare = { onShare(meta) },
                        onHandoff = { onHandoff(meta) },
                        onContinue = { onContinue(meta) }
                    )
                }
            }
            if (archivedChats.isNotEmpty()) {
                item(key = "archive_header") {
                    TextButton(
                        onClick = onToggleArchive,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "الأرشيف (${archivedChats.size}) " + if (showArchive) "▲" else "▼",
                            color = Color(0xFFB0B0B0)
                        )
                    }
                }
                if (showArchive) {
                    items(archivedChats, key = { "arch_" + it.id }) { meta ->
                        ChatRow(
                            meta = meta,
                            selected = false,
                            onOpen = { onOpenChat(meta.id) },
                            onRename = { onRename(meta) },
                            onAutoTitle = { onAutoTitle(meta.id) },
                            onArchiveToggle = { onUnarchive(meta) },
                            onDelete = { onDelete(meta) },
                            onShare = { onShare(meta) },
                        onHandoff = { onHandoff(meta) },
                        onContinue = { onContinue(meta) }
                        )
                    }
                }
            }
        }
    }
}

/** صف موصل داخل القائمة المنسدلة: الشعار + الاسم الواضح + حالة الربط. */
@Composable
private fun DrawerConnectorRow(
    meta: ConnectorMeta,
    connected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        BrandLogo(meta = meta, size = 30)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                meta.title,
                color = Color(0xFFEDEDED),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                meta.brand,
                color = Color(0xFF9C9C9C),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            if (connected) "✅" else "＋",
            color = if (connected) Color(0xFF1DB954) else Color(0xFFB0B0B0),
            fontSize = 12.sp
        )
    }
}

@Composable
private fun ToolRow(icon: String, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(icon, fontSize = 16.sp)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color(0xFFEDEDED), fontSize = 13.sp)
            Text(subtitle, color = Color(0xFF9C9C9C), fontSize = 10.sp)
        }
    }
}
