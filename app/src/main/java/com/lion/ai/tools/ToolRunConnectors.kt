package com.lion.ai.tools
import com.lion.ai.connectors.ConnectorAuth
import com.lion.ai.connectors.ConnectorBridge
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

            // ---- جسر الموصلات الجديدة ----
            "youtube_channel" -> ConnectorBridge.youtubeChannel(ctx, req(args, "handle"))
            "youtube_search" -> ConnectorBridge.youtubeSearch(ctx, req(args, "query"), int(args, "max", 10))
            "youtube_video" -> ConnectorBridge.youtubeVideo(ctx, req(args, "video_id"))
            "discord_guilds" -> ConnectorBridge.discordGuilds(ctx)
            "discord_channels" -> ConnectorBridge.discordChannels(ctx, req(args, "guild_id"))
            "discord_messages" -> ConnectorBridge.discordMessages(ctx, req(args, "channel_id"), int(args, "limit", 50))
            "discord_send" -> ConnectorBridge.discordSend(
                ctx, req(args, "channel_id"), req(args, "text"), args.optString("reply_to")
            )
            "x_me" -> ConnectorBridge.xMe(ctx)
            "x_user" -> ConnectorBridge.xUser(ctx, req(args, "username"))
            "x_search" -> ConnectorBridge.xSearch(ctx, req(args, "query"), int(args, "max", 20))
            "x_post" -> ConnectorBridge.xPost(ctx, req(args, "text"))
            "linkedin_me" -> ConnectorBridge.linkedinMe(ctx)
            "linkedin_post" -> ConnectorBridge.linkedinPost(
                ctx, req(args, "text"), args.optString("visibility", "PUBLIC")
            )
            "dropbox_list" -> ConnectorBridge.dropboxList(ctx, args.optString("path"))
            "dropbox_search" -> ConnectorBridge.dropboxSearch(ctx, req(args, "query"))
            "dropbox_download" -> ConnectorBridge.dropboxDownload(
                ctx, req(args, "path"), args.optString("name")
            )
            "dropbox_upload" -> ConnectorBridge.dropboxUpload(
                ctx, req(args, "path"), req(args, "content")
            )
            "onedrive_list" -> ConnectorBridge.onedriveList(ctx, args.optString("path"))
            "onedrive_search" -> ConnectorBridge.onedriveSearch(ctx, req(args, "query"))
            "onedrive_download" -> ConnectorBridge.onedriveDownload(
                ctx, req(args, "path"), args.optString("name")
            )
            "onedrive_upload" -> ConnectorBridge.onedriveUpload(
                ctx, req(args, "path"), req(args, "content")
            )
            "jira_me" -> ConnectorBridge.jiraMe(ctx)
            "jira_projects" -> ConnectorBridge.jiraProjects(ctx)
            "jira_search" -> ConnectorBridge.jiraSearch(ctx, req(args, "jql"), int(args, "max", 20))
            "jira_create_issue" -> ConnectorBridge.jiraCreateIssue(
                ctx, req(args, "project_key"), req(args, "summary"),
                args.optString("description"), args.optString("issue_type", "Task")
            )
            "jira_comment" -> ConnectorBridge.jiraComment(
                ctx, req(args, "issue_key"), req(args, "text")
            )
            "linear_viewer" -> ConnectorBridge.linearViewer(ctx)
            "linear_teams" -> ConnectorBridge.linearTeams(ctx)
            "linear_issues" -> ConnectorBridge.linearIssues(
                ctx, args.optString("team_id"), int(args, "first", 20)
            )
            "linear_create_issue" -> ConnectorBridge.linearCreateIssue(
                ctx, req(args, "team_id"), req(args, "title"), args.optString("description")
            )
            "linear_comment" -> ConnectorBridge.linearComment(
                ctx, req(args, "issue_id"), req(args, "body")
            )
            "airtable_bases" -> ConnectorBridge.airtableBases(ctx)
            "airtable_list" -> ConnectorBridge.airtableList(
                ctx, req(args, "base_id"), req(args, "table"), int(args, "max", 20)
            )
            "airtable_get" -> ConnectorBridge.airtableGet(
                ctx, req(args, "base_id"), req(args, "table"), req(args, "record_id")
            )
            "airtable_create" -> ConnectorBridge.airtableCreate(
                ctx, req(args, "base_id"), req(args, "table"), args.opt("fields")?.toString().orEmpty()
            )
            "airtable_update" -> ConnectorBridge.airtableUpdate(
                ctx, req(args, "base_id"), req(args, "table"), req(args, "record_id"),
                args.opt("fields")?.toString().orEmpty()
            )
            "trello_boards" -> ConnectorBridge.trelloBoards(ctx)
            "trello_lists" -> ConnectorBridge.trelloLists(ctx, req(args, "board_id"))
            "trello_cards" -> ConnectorBridge.trelloCards(ctx, req(args, "list_id"))
            "trello_create_card" -> ConnectorBridge.trelloCreateCard(
                ctx, req(args, "list_id"), req(args, "name"), args.optString("desc")
            )
            "trello_move_card" -> ConnectorBridge.trelloMoveCard(
                ctx, req(args, "card_id"), req(args, "list_id")
            )
            "trello_comment" -> ConnectorBridge.trelloComment(
                ctx, req(args, "card_id"), req(args, "text")
            )
            "asana_workspaces" -> ConnectorBridge.asanaWorkspaces(ctx)
            "asana_projects" -> ConnectorBridge.asanaProjects(ctx, req(args, "workspace_id"))
            "asana_tasks" -> ConnectorBridge.asanaTasks(
                ctx, req(args, "project_id"), int(args, "max", 20)
            )
            "asana_create_task" -> ConnectorBridge.asanaCreateTask(
                ctx, req(args, "project_id"), req(args, "name"),
                args.optString("notes"), args.optString("due_on")
            )
            "asana_comment" -> ConnectorBridge.asanaComment(
                ctx, req(args, "task_id"), req(args, "text")
            )
            "figma_me" -> ConnectorBridge.figmaMe(ctx)
            "figma_file" -> ConnectorBridge.figmaFile(ctx, req(args, "file_key"), int(args, "depth", 2))
            "figma_comments" -> ConnectorBridge.figmaComments(ctx, req(args, "file_key"))
            "figma_comment" -> ConnectorBridge.figmaComment(
                ctx, req(args, "file_key"), req(args, "message")
            )
            "spotify_me" -> ConnectorBridge.spotifyMe(ctx)
            "spotify_search" -> ConnectorBridge.spotifySearch(
                ctx, req(args, "query"), args.optString("type", "track"), int(args, "max", 10)
            )
            "spotify_playlists" -> ConnectorBridge.spotifyPlaylists(ctx, int(args, "max", 20))
            "spotify_playlist_tracks" -> ConnectorBridge.spotifyPlaylistTracks(
                ctx, req(args, "playlist_id"), int(args, "max", 50)
            )
            "stripe_balance" -> ConnectorBridge.stripeBalance(ctx)
            "stripe_customers" -> ConnectorBridge.stripeCustomers(ctx, int(args, "max", 10))
            "stripe_charges" -> ConnectorBridge.stripeCharges(ctx, int(args, "max", 10))
            "hubspot_contacts" -> ConnectorBridge.hubspotContacts(ctx, int(args, "max", 20))
            "hubspot_contact" -> ConnectorBridge.hubspotContact(ctx, req(args, "contact_id"))
            "hubspot_create_contact" -> ConnectorBridge.hubspotCreateContact(
                ctx, req(args, "email"), args.optString("firstname"), args.optString("lastname")
            )
            "hubspot_deals" -> ConnectorBridge.hubspotDeals(ctx, int(args, "max", 20))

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
                // LION-PATH-SPLIT: في الوضع العام تمرّ الأداة إلى المسار السريع (محركات أساسية
                // بلا يوتيوب ومواقع مستخدم)، وفي الميديا/المطوّر يبقى البحث الكامل بقنواته.
                val fast = com.lion.ai.web.SearchPaths.toolSearchFast(ctx.mode)
                val base = GlobalSearch.searchEngine(args.optString("engine"), q, fast = fast)
                    .ifEmpty { WebGrounding.search(q, fast = fast) }
                // LION-RESOURCES: أداة البحث نفسها تستشير مواقع المستخدم وخوادم MCP المطابقة لمجال السؤال
                // (من الفهرس لا من أمر صريح)، فلا يحتاج المزود أن يسمّي موقعاً أو خادماً ولا أن يختار أداة أخرى.
                // LION-PATH-SPLIT: هذه الاستشارة جزء من مسارَي الميديا والمطوّر — خارج الوضع العام.
                val decision = if (com.lion.ai.web.SearchPaths.toolResources(ctx.mode)) {
                    runCatching {
                        com.lion.ai.web.ResourceRouter.decide(
                            q, com.lion.ai.web.SiteRegistry.load(ctx.prefs),
                            hasMcpFor = { runCatching { McpClient.servers(ctx.prefs).any { s -> s.enabled } }.getOrDefault(false) }
                        )
                    }.getOrNull()
                } else null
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
                val results = GlobalSearch.searchNews(
                    q,
                    category = args.optString("category"),
                    fast = com.lion.ai.web.SearchPaths.toolSearchFast(ctx.mode)
                )
                if (results.isEmpty()) "لا أخبار حالية." else results.joinToString("\n\n") {
                    "• ${it.title}\n${it.url}\n${it.snippet.take(240)}"
                }
            }
            "media_web" -> MediaWeb.run(ctx, args)
            "image_generate" -> MediaGen.generateImage(ctx, args)
            "image_ai" -> ImageAI.run(ctx, args)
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
