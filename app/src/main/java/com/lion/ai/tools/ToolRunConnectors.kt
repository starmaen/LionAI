package com.lion.ai.tools
import com.lion.ai.connectors.ConnectorAuth
import com.lion.ai.connectors.Connectors
import com.lion.ai.web.GlobalSearch
import com.lion.ai.web.WebGrounding
import com.lion.ai.web.WebTools
import kotlinx.coroutines.async
import org.json.JSONObject

// أدوات الموصلات والويب — انتُزعت من موزّع AiTools.run الأصلي كدالة امتدادية على الكائن نفسه
// للحفاظ على سلوك التنفيذ حرفياً (الوصول إلى نفس الدوال المساعدة عبر المستقبِل).
// تعيد null إذا لم يكن الاسم من أدواتها، فيكمل الموزّع الرئيسي بالتسلسل.

internal suspend fun AiTools.aiRunConnectors(
    ctx: ToolContext,
    name: String,
    args: JSONObject
): String? = when (name) {
            "connectors_status" -> {
                val list = ConnectorAuth.all.joinToString("\n") { def ->
                    val state = if (ConnectorAuth.isConnected(ctx.prefs, def.id)) "✅ مربوط" else "⚪ غير مربوط"
                    val account = ConnectorAuth.account(ctx.prefs, def.id)
                    "• ${def.icon} ${def.name} — $state${if (account.isNotBlank()) " ($account)" else ""}"
                }
                "الموصلات:\n$list"
            }
            "connectors_test" -> {
                val connected = ConnectorAuth.all.filter { ConnectorAuth.isConnected(ctx.prefs, it.id) }
                if (connected.isEmpty()) "لا توجد موصلات مربوطة بعد. افتح شاشة الموصلات واربط حساباً."
                else {
                    val results = ArrayList<String>(connected.size)
                    for (def in connected) {
                        results.add(
                            try {
                                ConnectorAuth.test(ctx.prefs, def.id)
                            } catch (e: Throwable) {
                                "❌ ${def.name}: ${e.message ?: e.javaClass.simpleName}"
                            }
                        )
                    }
                    results.joinToString("\n")
                }
            }
            "drive_search" -> {
                val query = args.optString("query").ifBlank { args.optString("q") }.trim()
                val id = Connectors.extractDriveId(query)
                when {
                    id != null -> Connectors.driveOpen(ctx, id, int(args, "max_chars", 12_000))
                    query.isBlank() -> Connectors.driveList(ctx, int(args, "max", 20))
                    else -> Connectors.driveSearch(ctx, query, int(args, "max", 10))
                }
            }
            "drive_open" -> Connectors.driveOpen(
                ctx, req(args, "url_or_id"), int(args, "max_chars", 12_000)
            )
            "drive_list" -> Connectors.driveList(
                ctx, int(args, "max", 50), args.optString("folder_id")
            )
            "drive_read" -> Connectors.driveRead(ctx, req(args, "file_id"), int(args, "max_chars", 12_000))
            "drive_download" -> Connectors.driveDownload(
                ctx, req(args, "file_id"), args.optString("name"), args.optString("export_mime")
            )
            "drive_upload" -> Connectors.driveUpload(
                ctx, req(args, "name"), args.optString("path"), args.optString("content"),
                args.optString("mime"), args.optString("folder_id")
            )
            "drive_mkdir" -> Connectors.driveMkdir(ctx, req(args, "name"), args.optString("folder_id"))
            "drive_move" -> Connectors.driveMove(
                ctx, req(args, "file_id"), req(args, "folder_id"), args.optString("name")
            )
            "drive_rename" -> Connectors.driveRename(ctx, req(args, "file_id"), req(args, "name"))
            "drive_copy" -> Connectors.driveCopy(
                ctx, req(args, "file_id"), args.optString("name"), args.optString("folder_id")
            )
            "drive_trash" -> Connectors.driveTrash(
                ctx, req(args, "file_id"), args.optBoolean("permanent", false)
            )
            "drive_meta" -> Connectors.driveMeta(ctx, req(args, "file_id"))
            "drive_update" -> Connectors.driveUpdate(
                ctx, req(args, "file_id"), args.optString("content"),
                args.optString("path"), args.optString("mime")
            )
            "gmail_search" -> Connectors.gmailSearch(ctx, req(args, "query"), int(args, "max", 10))
            "gmail_read" -> Connectors.gmailRead(ctx, req(args, "message_id"), int(args, "max_chars", 12_000))
            "gmail_send" -> Connectors.gmailSend(
                ctx, req(args, "to"), args.optString("subject", "(بدون موضوع)"),
                req(args, "body"), args.optString("cc"), args.optString("bcc"),
                args.optBoolean("html", false), args.optString("from"),
                stringList(args.optJSONArray("attachments")), args.optString("thread_id"),
                args.optString("in_reply_to")
            )
            "gmail_draft" -> Connectors.gmailDraft(
                ctx, req(args, "to"), args.optString("subject", "(بدون موضوع)"),
                req(args, "body"), args.optString("cc"), args.optString("bcc"),
                args.optBoolean("html", false), args.optString("from"),
                stringList(args.optJSONArray("attachments"))
            )
            "gmail_labels" -> Connectors.gmailLabels(ctx)
            "gmail_modify" -> Connectors.gmailModify(
                ctx, req(args, "message_id"),
                stringList(args.optJSONArray("add")), stringList(args.optJSONArray("remove"))
            )
            "gmail_trash" -> Connectors.gmailTrash(
                ctx, req(args, "message_id"), args.optBoolean("permanent", false)
            )
            "gmail_attachment" -> Connectors.gmailAttachment(
                ctx, req(args, "message_id"), req(args, "attachment_id"), args.optString("name")
            )
            "gmail_profile" -> Connectors.gmailProfile(ctx)
            "calendar_list" -> Connectors.calendarList(
                ctx, int(args, "days", 7), int(args, "max", 20), args.optString("calendar_id", "primary")
            )
            "calendar_calendars" -> Connectors.calendarCalendars(ctx)
            "calendar_create" -> Connectors.calendarCreate(
                ctx, req(args, "summary"), req(args, "start"), args.optString("end"),
                args.optString("description"), args.optString("location"), args.optString("timezone"),
                stringList(args.optJSONArray("attendees")), args.optString("calendar_id", "primary")
            )
            "calendar_update" -> Connectors.calendarUpdate(
                ctx, req(args, "event_id"), args.optString("summary"), args.optString("start"),
                args.optString("end"), args.optString("description"), args.optString("location"),
                args.optString("timezone"), args.optString("calendar_id", "primary")
            )
            "calendar_delete" -> Connectors.calendarDelete(
                ctx, req(args, "event_id"), args.optString("calendar_id", "primary")
            )
            "calendar_quick_add" -> Connectors.calendarQuickAdd(ctx, req(args, "text"))
            "notion_search" -> Connectors.notionSearch(ctx, args.optString("query"), int(args, "max", 10))
            "notion_read" -> Connectors.notionRead(ctx, req(args, "page_id"), int(args, "max_chars", 12_000))
            "notion_create" -> Connectors.notionCreate(
                ctx, req(args, "parent_page"), req(args, "title"), req(args, "content")
            )
            "notion_append" -> Connectors.notionAppend(ctx, req(args, "page_id"), req(args, "content"))
            "slack_channels" -> Connectors.slackChannels(ctx, int(args, "max", 50))
            "slack_post" -> Connectors.slackPost(ctx, req(args, "channel"), req(args, "text"))
            "slack_history" -> Connectors.slackHistory(ctx, req(args, "channel"), int(args, "max", 20))
            "connector_get" -> Connectors.genericRequest(ctx, "GET", req(args, "path"), "")
            "connector_request" -> Connectors.genericRequest(
                ctx, args.optString("method", "POST"), req(args, "path"), args.optString("body")
            )

            "web_fetch" -> {
                val page = WebTools.fetch(
                    req(args, "url"),
                    withLinks = args.optBoolean("links", true)
                )
                val maxChars = int(args, "max_chars", 12_000).coerceIn(1000, 30_000)
                buildString {
                    if (page.title.isNotBlank()) append("📄 ").append(page.title).append('\n')
                    append("🔗 ").append(page.finalUrl).append('\n')
                    append("الحجم: ").append(page.bytes).append(" بايت | ").append(page.contentType).append("\n\n")
                    append(page.text.take(maxChars))
                    if (page.text.length > maxChars) append("\n… [اقتُطع النص]")
                    if (page.links.isNotEmpty()) {
                        append("\n\nالروابط (${page.links.size}):\n")
                        page.links.take(40).forEach { (label, url) -> append("- ").append(label).append(" — ").append(url).append('\n') }
                    }
                    if (page.images.isNotEmpty()) {
                        append("\n🖼️ الصور (${page.images.size}):\n")
                        page.images.take(20).forEach { append("- ").append(it).append('\n') }
                    }
                }
            }
            "web_search" -> {
                val q = req(args, "query")
                val base = GlobalSearch.searchEngine(args.optString("engine"), q).ifEmpty { WebGrounding.search(q) }
                // LION-RESOURCES: أداة البحث نفسها تستشير مواقع المستخدم وخوادم MCP المطابقة لمجال السؤال
                // (من الفهرس لا من أمر صريح)، فلا يحتاج المزود أن يسمّي موقعاً أو خادماً ولا أن يختار أداة أخرى.
                val decision = runCatching {
                    com.lion.ai.web.ResourceRouter.decide(
                        q, com.lion.ai.web.SiteRegistry.load(ctx.prefs),
                        hasMcpFor = { runCatching { McpClient.servers(ctx.prefs).any { s -> s.enabled } }.getOrDefault(false) }
                    )
                }.getOrNull()
                val extra = if (decision?.ground == true) {
                    kotlinx.coroutines.coroutineScope {
                        val sites = async {
                            runCatching { com.lion.ai.web.SiteRegistry.sources(ctx.prefs, q) }.getOrDefault(emptyList())
                        }
                        val mcp = async {
                            runCatching { McpGrounding.sources(WebGrounding.buildQuery(q), true) }.getOrDefault(emptyList())
                        }
                        mcp.await() + sites.await()
                    }
                } else emptyList()
                val results = (extra + base).distinctBy { it.url }
                if (results.isEmpty()) "لا نتائج." else buildString {
                    if (decision?.ground == true) {
                        append("المجال: ").append(com.lion.ai.web.SearchRouter.domainLabel(decision.plan.domain))
                        if (decision.labels.isNotEmpty()) append(" — مواقعك المستشارة: ").append(decision.labels.joinToString("، "))
                        append("\n\n")
                    }
                    append(results.joinToString("\n\n") {
                        val tag = when (it.origin) { "site" -> "[موقعك] "; "mcp" -> "[MCP] "; else -> "" }
                        "• $tag${it.title}\n${it.url}\n${it.snippet.take(240)}"
                    })
                }
            }
                        "site_add" -> {
                val url = com.lion.ai.web.SiteRegistry.normalizeUrl(req(args, "url"))
                if (url == null) "رابط غير صالح. اكتب رابطاً كاملاً مثل https://example.com" else {
                    val site = com.lion.ai.web.SiteRegistry.Site(
                        url, args.optString("name").ifBlank { com.lion.ai.web.SiteRegistry.domainOf(url) },
                        com.lion.ai.web.SiteRegistry.normalizeCategory(args.optString("category")), args.optString("search"),
                        args.optBoolean("enabled", true)
                    )
                    val all = com.lion.ai.web.SiteRegistry.withSite(com.lion.ai.web.SiteRegistry.load(ctx.prefs), site)
                    com.lion.ai.web.SiteRegistry.save(ctx.prefs, all)
                    "أُضيف الموقع: ${site.name} (${site.domain}) — تصنيف ${com.lion.ai.web.SiteRegistry.label(site.category)}" +
                        (if (site.enabled) " ومفعّل" else " ومعطّل") +
                        ". إجمالي المواقع: ${all.size} (مفعّل: ${com.lion.ai.web.SiteRegistry.enabledSites(all).size})."
                }
            }
            "site_list" -> {
                val all = com.lion.ai.web.SiteRegistry.load(ctx.prefs)
                val list = com.lion.ai.web.SiteRegistry.selectAll(all, args.optString("category"))
                if (list.isEmpty()) "لا مواقع مضافة." else list.joinToString("\n") {
                    (if (it.enabled) "🟢 " else "⚪ ") + "${it.name} — ${it.url} " +
                        "[${com.lion.ai.web.SiteRegistry.label(it.category)}]"
                }
            }
                        "site_toggle" -> {
                val key = req(args, "site")
                val before = com.lion.ai.web.SiteRegistry.load(ctx.prefs)
                val target = before.firstOrNull {
                    it.domain.equals(com.lion.ai.web.SiteRegistry.domainOf(key), ignoreCase = true) ||
                        it.name.equals(key.trim(), ignoreCase = true)
                }
                if (target == null) "لم أجد هذا الموقع في القاعدة: $key" else {
                    val on = if (args.has("enabled")) args.optBoolean("enabled") else !target.enabled
                    val after = com.lion.ai.web.SiteRegistry.withEnabled(before, key, on)
                    com.lion.ai.web.SiteRegistry.save(ctx.prefs, after)
                    (if (on) "✅ فُعّل " else "⚪ عُطّل ") + "${target.name} (${target.domain}). " +
                        "المفعّل الآن: ${com.lion.ai.web.SiteRegistry.enabledSites(after).size} من ${after.size}."
                }
            }
            "site_remove" -> {
                val before = com.lion.ai.web.SiteRegistry.load(ctx.prefs)
                val after = com.lion.ai.web.SiteRegistry.withoutSite(before, req(args, "site"))
                com.lion.ai.web.SiteRegistry.save(ctx.prefs, after)
                if (after.size == before.size) "لم أجد هذا الموقع في القاعدة." else "حُذف. المتبقي: ${after.size}."
            }
            "site_search" -> com.lion.ai.web.SiteRegistry.search(ctx.prefs, req(args, "query"), args.optString("category"))
            "news_search" -> {
                val q = args.optString("query").ifBlank { "أخبار اليوم" }
                val results = GlobalSearch.searchNews(q, category = args.optString("category"))
                if (results.isEmpty()) "لا أخبار حالية." else results.joinToString("\n\n") {
                    "• ${it.title}\n${it.url}\n${it.snippet.take(240)}"
                }
            }
            "image_generate" -> MediaGen.generateImage(ctx, args)
            "web_images" -> WebImages.run(args)
            "web_api" -> {
                val raw = WebTools.httpRequest(
                    req(args, "url"),
                    args.optString("method", "GET"),
                    args.optString("body"),
                    args.optString("content_type", "application/json")
                )
                val pretty = runCatching {
                    val trimmed = raw.trim()
                    if (trimmed.startsWith("[")) org.json.JSONArray(trimmed).toString(2) else JSONObject(trimmed).toString(2)
                }.getOrDefault(raw)
                pretty.take(14_000)
            }
            "web_download" -> {
                val download = WebTools.download(ctx.context, req(args, "url"), args.optString("name"))
                val relative = FileTools.relative(ctx.context, download.file)
                "✅ نُزّل إلى $relative (${download.bytes} بايت)"
            }

            "site_probe" -> WebTools.probe(req(args, "url"))

            else -> null
        }
