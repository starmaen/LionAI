package com.lion.ai.ui
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.lion.ai.agent.ChatMode
import com.lion.ai.data.ChatMeta

@Composable
internal fun LionDrawerContent(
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
    onImageEditor: () -> Unit,
    onGitHub: () -> Unit,
    onDevTools: () -> Unit,
    onConnectors: () -> Unit,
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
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
            Text(" جهات الاتصال (${contactsCount})", color = Color.White)
        }
        Button(
            onClick = onScheduled,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("المجدولات (${scheduledCount})", color = Color.White)
        }
        Button(
            onClick = onImageEditor,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("محرر الصور", color = Color.White)
        }
        Button(
            onClick = onGitHub,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF282828))
        ) {
            Text("GitHub (قراءة وكتابة)", color = Color.White)
        }
        Button(
            onClick = onDevTools,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("أدوات المطوّر", color = Color.White)
        }
        Button(
            onClick = onMediaLibrary,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("🎬 مكتبة الوسائط والتلفزيون", color = Color.White)
        }
        Button(
            onClick = onConnectors,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E))
        ) {
            Text("ربط الحسابات والموصلات", color = Color.White)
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
