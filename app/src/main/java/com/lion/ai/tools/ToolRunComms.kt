package com.lion.ai.tools
import com.lion.ai.LionNotificationListener
import com.lion.ai.NotificationAccess
import com.lion.ai.NotificationStore
import com.lion.ai.connectors.ConnectorAuth
import com.lion.ai.connectors.TelegramClient
import com.lion.ai.connectors.WhatsAppClient
import org.json.JSONArray
import org.json.JSONObject

// أدوات الاتصالات (تيليجرام/واتساب/جيميل/تقويم/Notion/Slack) — انتُزعت من موزّع AiTools.run الأصلي كدالة امتدادية على الكائن نفسه
// للحفاظ على سلوك التنفيذ حرفياً (الوصول إلى نفس الدوال المساعدة عبر المستقبِل).
// تعيد null إذا لم يكن الاسم من أدواتها، فيكمل الموزّع الرئيسي بالتسلسل.

internal suspend fun AiTools.aiRunComms(
    ctx: ToolContext,
    name: String,
    args: JSONObject
): String? = when (name) {
            "telegram_status" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val me = TelegramClient.getMe(bot)
                buildString {
                    append("🤖 ").append(TelegramClient.formatUser(me))
                    if (me.optString("username").isNotBlank()) append(" — @").append(me.optString("username"))
                    append("\nid: ").append(me.optLong("id"))
                    append("\ngroups: ").append(me.optBoolean("can_join_groups"))
                    append(" · read_all_group_messages: ").append(me.optBoolean("can_read_all_group_messages"))
                    append(" · inline: ").append(me.optBoolean("supports_inline_queries"))
                }
            }
            "telegram_updates" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val saved = ctx.prefs.getLong("telegram_update_offset", 0L)
                val offset = if (args.has("offset") && args.optLong("offset") > 0) args.optLong("offset") else saved
                val updates = TelegramClient.getUpdates(bot, offset, int(args, "limit", 50).coerceIn(1, 100), 0)
                if (updates.length() == 0) {
                    "لا تحديثات جديدة. إن كان Webhook مفعّلاً فاحذفه أولاً (telegram_webhook_delete) ليصل polling."
                } else {
                    var maxId = offset
                    val lines = (0 until updates.length()).mapNotNull { index ->
                        val update = updates.optJSONObject(index) ?: return@mapNotNull null
                        maxId = maxOf(maxId, update.optLong("update_id") + 1)
                        telegramUpdateLine(update)
                    }
                    ctx.prefs.edit().putLong("telegram_update_offset", maxId).apply()
                    "آخر ${lines.size} تحديث (offset التالي: $maxId):\n" + lines.joinToString("\n")
                }
            }
            "telegram_send" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val message = TelegramClient.sendMessage(
                    bot, req(args, "chat_id"), req(args, "text"),
                    args.optString("parse_mode"), args.optLong("reply_to", 0L),
                    args.optBoolean("disable_preview", false), args.optLong("thread_id", 0L)
                )
                "✅ أُرسلت إلى ${message.optJSONObject("chat")?.optString("title") ?: req(args, "chat_id")} — " +
                    "message_id=${message.optLong("message_id")}"
            }
            "telegram_send_media" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val path = args.optString("path").trim()
                val file = if (path.isNotBlank()) resolveWorkspace(ctx, path) else null
                val message = TelegramClient.sendMedia(
                    bot, req(args, "chat_id"), args.optString("type", "photo"),
                    file, args.optString("url"), args.optString("caption"),
                    args.optString("parse_mode"), args.optLong("reply_to", 0L), args.optLong("thread_id", 0L)
                )
                "✅ أُرسلت الوسائط — message_id=${message.optLong("message_id")}"
            }
            "telegram_edit" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val result = TelegramClient.editMessageText(
                    bot, req(args, "chat_id"), args.optLong("message_id"), req(args, "text"),
                    args.optString("parse_mode")
                )
                "✅ عُدّلت الرسالة ${result.optLong("message_id")}"
            }
            "telegram_delete" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.deleteMessage(bot, req(args, "chat_id"), args.optLong("message_id"))
                "✅ حُذفت الرسالة"
            }
            "telegram_forward" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val result = TelegramClient.forwardMessage(
                    bot, req(args, "chat_id"), req(args, "from_chat_id"), args.optLong("message_id")
                )
                "✅ حُوّلت الرسالة — message_id=${result.optLong("message_id")}"
            }
            "telegram_pin" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.pinMessage(
                    bot, req(args, "chat_id"), args.optLong("message_id"), args.optBoolean("notify", false)
                )
                "✅ ثُبّتت الرسالة"
            }
            "telegram_chat_info" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val chat = TelegramClient.getChat(bot, req(args, "chat_id"))
                val members = runCatching { TelegramClient.getChatMemberCount(bot, req(args, "chat_id")) }.getOrDefault(0)
                buildString {
                    append("💬 ").append(chat.optString("title").ifBlank { TelegramClient.formatUser(chat) })
                    append("\ntype: ").append(chat.optString("type"))
                    append(" · id: ").append(chat.optLong("id"))
                    if (chat.optString("username").isNotBlank()) append(" · @").append(chat.optString("username"))
                    if (members > 0) append(" · members: ").append(members)
                    if (chat.optString("description").isNotBlank()) {
                        append("\n").append(chat.optString("description").take(1200))
                    }
                }
            }
            "telegram_members" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val admins = TelegramClient.getChatAdministrators(bot, req(args, "chat_id"))
                if (admins.length() == 0) "لا مشرفين أو البوت ليس مشرفاً."
                else (0 until admins.length()).joinToString("\n") { index ->
                    val item = admins.optJSONObject(index) ?: return@joinToString ""
                    "• ${TelegramClient.formatUser(item.optJSONObject("user"))} — ${item.optString("status")}"
                }
            }
            "telegram_file_download" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val name = args.optString("name").ifBlank { "telegram-file.bin" }.replace('/', '_')
                val target = resolveWorkspace(ctx, "downloads/$name")
                val file = TelegramClient.downloadFile(bot, req(args, "file_id"), target)
                "✅ نُزّل ${FileTools.relative(ctx.context, file)} (${FileTools.formatSize(file.length())})"
            }
            "telegram_webhook_set" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.setWebhook(bot, req(args, "url"), args.optString("secret"))
                "✅ ضُبط Webhook"
            }
            "telegram_webhook_delete" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                TelegramClient.deleteWebhook(bot)
                "✅ حُذف Webhook (polling متاح الآن)"
            }
            "telegram_webhook_info" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val info = TelegramClient.getWebhookInfo(bot)
                "url: ${info.optString("url").ifBlank { "—" }}\n" +
                    "pending: ${info.optInt("pending_update_count")}\n" +
                    "last_error: ${info.optString("last_error_message").ifBlank { "—" }}"
            }
            "telegram_poll" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val options = stringList(args.optJSONArray("options"))
                if (options.size < 2) throw IllegalArgumentException("أرسل خيارين على الأقل في options")
                val result = TelegramClient.sendPoll(bot, req(args, "chat_id"), req(args, "question"), options)
                "✅ أُنشئ استطلاع — message_id=${result.optLong("message_id")}"
            }
            "telegram_commands" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val commands = stringList(args.optJSONArray("commands")).mapNotNull { raw ->
                    val parts = raw.split(':', limit = 2)
                    parts.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }?.let { command ->
                        command to parts.getOrElse(1) { command }
                    }
                }
                if (commands.isEmpty()) throw IllegalArgumentException("أرسل commands بصيغة command:description")
                TelegramClient.setMyCommands(bot, commands)
                "✅ ضُبطت ${commands.size} أوامر"
            }
            "telegram_invite" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val link = TelegramClient.createInviteLink(
                    bot, req(args, "chat_id"), args.optString("name"), args.optInt("member_limit", 0)
                )
                "✅ ${link.optString("invite_link")}"
            }
            "telegram_admin" -> {
                val bot = ConnectorAuth.token(ctx.prefs, "telegram")
                val chatId = req(args, "chat_id")
                val userId = args.optLong("user_id")
                when (args.optString("action", "ban").lowercase()) {
                    "unban" -> TelegramClient.unbanChatMember(bot, chatId, userId)
                    "promote" -> TelegramClient.promoteChatMember(bot, chatId, userId, true)
                    else -> TelegramClient.banChatMember(bot, chatId, userId)
                }
                "✅ نُفّذ إجراء ${args.optString("action", "ban")} على $userId"
            }
            "whatsapp_status" -> WhatsAppClient.status(ConnectorAuth.token(ctx.prefs, "whatsapp"))
            "whatsapp_send" -> WhatsAppClient.sendText(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "to"), req(args, "text"),
                args.optBoolean("preview_url", false)
            )
            "whatsapp_template" -> {
                val components = when (val raw = args.opt("components")) {
                    is JSONArray -> raw
                    is String -> runCatching { JSONArray(raw) }.getOrNull()
                    else -> null
                }
                WhatsAppClient.sendTemplate(
                    ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "to"),
                    req(args, "name"), args.optString("language", "ar"), components
                )
            }
            "whatsapp_media" -> {
                val path = args.optString("path").trim()
                WhatsAppClient.sendMedia(
                    ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "to"),
                    args.optString("type", "image"), args.optString("link"),
                    if (path.isBlank()) "" else resolveWorkspace(ctx, path).absolutePath,
                    args.optString("caption"), args.optString("filename")
                )
            }
            "whatsapp_mark_read" -> WhatsAppClient.markRead(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "message_id")
            )
            "whatsapp_templates" -> WhatsAppClient.listTemplates(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "waba_id")
            )
            "whatsapp_profile" -> WhatsAppClient.profile(ConnectorAuth.token(ctx.prefs, "whatsapp"))
            "whatsapp_numbers" -> WhatsAppClient.phoneNumbers(
                ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "waba_id")
            )
            "whatsapp_download" -> {
                val name = args.optString("name").ifBlank { "whatsapp-media.bin" }.replace('/', '_')
                val target = resolveWorkspace(ctx, "downloads/$name")
                val file = WhatsAppClient.downloadMedia(
                    ConnectorAuth.token(ctx.prefs, "whatsapp"), req(args, "media_id"), target
                )
                "✅ نُزّل ${FileTools.relative(ctx.context, file)} (${FileTools.formatSize(file.length())})"
            }
            "notifications_status" -> NotificationAccess.describe(ctx.context, ctx.prefs) +
                "\nخدمة الاستماع: " + (if (LionNotificationListener.isConnected()) "متصلة ✅" else "غير متصلة ❌") +
                (if (!NotificationAccess.isEnabled(ctx.context)) {
                    "\nافتح: الأدوات ← الاتصالات ← منح صلاحية الإشعارات."
                } else "")
            "notifications_list" -> {
                val limit = int(args, "limit", 50).coerceIn(1, 200)
                val minutes = int(args, "since_minutes", 1440).coerceIn(0, 60 * 24 * 30)
                val since = if (minutes > 0) System.currentTimeMillis() - minutes * 60_000L else 0L
                val query = args.optString("query")
                val packages = notificationPackages(args.optString("app"))
                val rows = packages.flatMap { pkg ->
                    NotificationStore.recent(ctx.context, pkg, query, since, limit)
                }.sortedByDescending { it.postTime }.take(limit)
                if (rows.isEmpty()) "لا رسائل محفوظة. تأكد من صلاحية الإشعارات ووصول رسائل جديدة."
                else rows.joinToString("\n") { item ->
                    "• [${item.appName}] ${item.conversation} — ${item.sender}: " +
                        "${item.body.replace("\n", " ").take(400)} " +
                        "(${NotificationStore.formatTime(item.postTime)} · key=${item.key})"
                }
            }
            "notifications_chats" -> {
                val minutes = int(args, "since_minutes", 1440).coerceIn(0, 60 * 24 * 30)
                val since = if (minutes > 0) System.currentTimeMillis() - minutes * 60_000L else 0L
                val chats = NotificationStore.chats(ctx.context, since, int(args, "limit", 60))
                if (chats.isEmpty()) "لا محادثات محفوظة."
                else chats.joinToString("\n") { (name, count) -> "• $name — $count رسالة" }
            }
            "notifications_reply" -> {
                val text = req(args, "text")
                val key = req(args, "key")
                when {
                    !NotificationAccess.isEnabled(ctx.context) ->
                        "⛔ صلاحية الإشعارات غير مفعّلة. فعّلها من إعدادات النظام."
                    !LionNotificationListener.isConnected() ->
                        "⛔ خدمة الإشعارات غير متصلة. أعد فتح التطبيق أو أعد منح الصلاحية."
                    LionNotificationListener.reply(key, text) -> "✅ أُرسل الرد المباشر عبر إشعار $key"
                    else -> "❌ الإشعار لم يعد نشطاً أو لا يدعم الرد المباشر. افتح المحادثة وأرسل يدوياً."
                }
            }
            "notifications_dismiss" -> {
                if (LionNotificationListener.dismiss(req(args, "key"))) "✅ أُغلق الإشعار"
                else "❌ الإشعار غير نشط أو الخدمة غير متصلة"
            }
            "notifications_clear" -> {
                NotificationStore.clear(ctx.context)
                "✅ مُسح سجل الإشعارات المحلي"
            }

            // ===== Control plane / Manifest =====
            else -> null
        }
