package com.lion.ai.connectors

import com.lion.ai.tools.FileTools
import com.lion.ai.tools.ToolContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/**
 * جسر التنفيذ الحقيقي للموصلات: كل أداة هنا تكلّم API الخدمة بتوكن المستخدم
 * وتعيد نتيجة مفهومة. لا تحفظ شيئاً خارج SharedPreferences (التوكنات) ومساحة العمل (الملفات).
 */
object ConnectorBridge {
    private const val MAX = 12_000

    // ---------------- HTTP ----------------

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun query(params: List<Pair<String, String>>): String =
        params.filter { it.second.isNotBlank() }
            .joinToString("&") { enc(it.first) + "=" + enc(it.second) }

    private suspend fun http(
        ctx: ToolContext,
        id: String,
        method: String,
        url: String,
        body: String = "",
        headers: Map<String, String> = emptyMap(),
        contentType: String = "application/json"
    ): Connectors.Response {
        val parsed = URL(url)
        if (parsed.protocol != "https") throw IllegalArgumentException("يُسمح بعناوين HTTPS فقط")
        val token = ConnectorAuth.token(ctx.prefs, id)
        val conn = parsed.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 20_000
        conn.readTimeout = 40_000
        conn.setRequestProperty("Accept", "application/json, text/plain, */*")
        if (token.isNotBlank() && !headers.containsKey("Authorization")) {
            conn.setRequestProperty("Authorization", "Bearer $token")
        }
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (method != "GET" && method != "HEAD") {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", contentType)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.use { readLimited(it, MAX) }.orEmpty()
        return Connectors.Response(code, text, conn.contentType.orEmpty())
    }

    private suspend fun call(
        ctx: ToolContext,
        id: String,
        method: String,
        url: String,
        body: String = "",
        headers: Map<String, String> = emptyMap(),
        contentType: String = "application/json"
    ): Connectors.Response = http(ctx, id, method, url, body, headers, contentType)

    private fun readLimited(stream: java.io.InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buffer = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buffer, 0, minOf(buffer.size, maxBytes - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toString("UTF-8")
    }

    private fun pretty(raw: String, max: Int = MAX): String {
        val trimmed = raw.trim()
        val formatted = runCatching {
            if (trimmed.startsWith("[")) JSONArray(trimmed).toString(2) else JSONObject(trimmed).toString(2)
        }.getOrDefault(raw)
        return if (formatted.length > max) formatted.take(max) + "\n… [اقتُطع]" else formatted
    }

    private fun fail(res: Connectors.Response, service: String): Nothing {
        val detail = runCatching {
            val json = JSONObject(res.body)
            json.optJSONObject("error")?.optString("message").orEmpty()
                .ifBlank { json.optString("message") }
                .ifBlank { json.optString("error_description") }
                .ifBlank { json.optString("description") }
        }.getOrDefault("")
        throw IllegalStateException(
            "$service ${res.code}: ${detail.ifBlank { res.body.take(300) }}"
        )
    }

    private suspend fun get(ctx: ToolContext, id: String, url: String, service: String, headers: Map<String, String> = emptyMap()): String {
        val res = call(ctx, id, "GET", url, headers = headers)
        if (res.code !in 200..299) fail(res, service)
        return pretty(res.body)
    }

    private suspend fun post(
        ctx: ToolContext,
        id: String,
        url: String,
        body: String,
        service: String,
        headers: Map<String, String> = emptyMap()
    ): String {
        val res = call(ctx, id, "POST", url, body, headers)
        if (res.code !in 200..299) fail(res, service)
        return pretty(res.body)
    }

    private fun safeName(raw: String): String =
        raw.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").trim('_', '.').ifBlank { "download" }.take(120)

    private suspend fun download(
        ctx: ToolContext,
        id: String,
        method: String,
        url: String,
        headers: Map<String, String>,
        name: String,
        service: String
    ): String {
        val token = ConnectorAuth.token(ctx.prefs, id)
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        if (token.isNotBlank() && !headers.containsKey("Authorization")) {
            conn.setRequestProperty("Authorization", "Bearer $token")
        }
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (method != "GET") {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(0)
            conn.outputStream.use { }
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            val body = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw IllegalStateException("$service $code: ${body.take(300)}")
        }
        val file = FileTools.file(ctx.context, "downloads/" + safeName(name))
        file.parentFile?.mkdirs()
        conn.inputStream.use { input ->
            file.outputStream().use { out -> input.copyTo(out, 8192) }
        }
        return "✅ نُزّل ${FileTools.relative(ctx.context, file)} (${FileTools.formatSize(file.length())})"
    }

    // ---------------- YouTube ----------------

    suspend fun youtubeChannel(ctx: ToolContext, handle: String): String {
        val params = if (handle.startsWith("UC") && handle.length >= 20) listOf("id" to handle)
        else listOf("forHandle" to handle)
        val url = "https://www.googleapis.com/youtube/v3/channels?" +
            query(listOf("part" to "snippet,statistics") + params)
        return get(ctx, "youtube", url, "YouTube")
    }

    suspend fun youtubeSearch(ctx: ToolContext, query: String, max: Int): String {
        val url = "https://www.googleapis.com/youtube/v3/search?" + query(
            listOf(
                "part" to "snippet",
                "type" to "video",
                "q" to query,
                "maxResults" to max.coerceIn(1, 25).toString()
            )
        )
        return get(ctx, "youtube", url, "YouTube")
    }

    suspend fun youtubeVideo(ctx: ToolContext, videoId: String): String {
        val url = "https://www.googleapis.com/youtube/v3/videos?" + query(
            listOf("part" to "snippet,statistics,contentDetails", "id" to videoId)
        )
        return get(ctx, "youtube", url, "YouTube")
    }

    // ---------------- Discord ----------------

    private suspend fun discordHeaders(ctx: ToolContext): Map<String, String> =
        mapOf("Authorization" to "Bot " + ConnectorAuth.token(ctx.prefs, "discord"))

    suspend fun discordGuilds(ctx: ToolContext): String =
        get(ctx, "discord", "https://discord.com/api/v10/users/@me/guilds", "Discord", discordHeaders(ctx))

    suspend fun discordChannels(ctx: ToolContext, guildId: String): String =
        get(
            ctx, "discord", "https://discord.com/api/v10/guilds/${enc(guildId)}/channels",
            "Discord", discordHeaders(ctx)
        )

    suspend fun discordMessages(ctx: ToolContext, channelId: String, limit: Int): String {
        val url = "https://discord.com/api/v10/channels/${enc(channelId)}/messages?" +
            query(listOf("limit" to limit.coerceIn(1, 100).toString()))
        return get(ctx, "discord", url, "Discord", discordHeaders(ctx))
    }

    suspend fun discordSend(ctx: ToolContext, channelId: String, text: String, replyTo: String): String {
        val payload = JSONObject().put("content", text)
        if (replyTo.isNotBlank()) {
            payload.put("message_reference", JSONObject().put("message_id", replyTo))
        }
        return post(
            ctx, "discord", "https://discord.com/api/v10/channels/${enc(channelId)}/messages",
            payload.toString(), "Discord", discordHeaders(ctx)
        )
    }

    // ---------------- X (Twitter) ----------------

    suspend fun xMe(ctx: ToolContext): String =
        get(ctx, "x", "https://api.twitter.com/2/users/me", "X")

    suspend fun xUser(ctx: ToolContext, username: String): String =
        get(ctx, "x", "https://api.twitter.com/2/users/by/username/${enc(username)}", "X")

    suspend fun xSearch(ctx: ToolContext, query: String, max: Int): String {
        val url = "https://api.twitter.com/2/tweets/search/recent?" + query(
            listOf(
                "query" to query,
                "max_results" to max.coerceIn(10, 100).toString(),
                "tweet.fields" to "created_at,author_id,public_metrics"
            )
        )
        return get(ctx, "x", url, "X")
    }

    suspend fun xPost(ctx: ToolContext, text: String): String =
        post(ctx, "x", "https://api.twitter.com/2/tweets", JSONObject().put("text", text).toString(), "X")

    // ---------------- LinkedIn ----------------

    suspend fun linkedinMe(ctx: ToolContext): String =
        get(ctx, "linkedin", "https://api.linkedin.com/v2/userinfo", "LinkedIn")

    suspend fun linkedinPost(ctx: ToolContext, text: String, visibility: String): String {
        val token = ConnectorAuth.token(ctx.prefs, "linkedin")
        val me = call(ctx, "linkedin", "GET", "https://api.linkedin.com/v2/me", headers = mapOf("Authorization" to "Bearer $token"))
        if (me.code !in 200..299) fail(me, "LinkedIn")
        val person = runCatching { JSONObject(me.body).optString("id") }.getOrDefault("")
        if (person.isBlank()) throw IllegalStateException("لم أستطع قراءة معرّف حساب LinkedIn")
        val payload = JSONObject()
            .put("author", "urn:li:person:$person")
            .put("lifecycleState", "PUBLISHED")
            .put(
                "specificContent",
                JSONObject().put(
                    "com.linkedin.ugc.ShareContent",
                    JSONObject()
                        .put("shareCommentary", JSONObject().put("text", text))
                        .put("shareMediaCategory", "NONE")
                )
            )
            .put(
                "visibility",
                JSONObject().put(
                    "com.linkedin.ugc.MemberNetworkVisibility",
                    visibility.uppercase().ifBlank { "PUBLIC" }
                )
            )
        return post(
            ctx, "linkedin", "https://api.linkedin.com/v2/ugcPosts", payload.toString(), "LinkedIn",
            mapOf("X-Restli-Protocol-Version" to "2.0.0")
        )
    }

    // ---------------- Dropbox ----------------

    suspend fun dropboxList(ctx: ToolContext, path: String): String =
        post(
            ctx, "dropbox", "https://api.dropboxapi.com/2/files/list_folder",
            JSONObject().put("path", path.ifBlank { "" }).toString(), "Dropbox"
        )

    suspend fun dropboxSearch(ctx: ToolContext, query: String): String =
        post(
            ctx, "dropbox", "https://api.dropboxapi.com/2/files/search_v2",
            JSONObject().put("query", query).toString(), "Dropbox"
        )

    suspend fun dropboxDownload(ctx: ToolContext, path: String, name: String): String {
        val arg = JSONObject().put("path", path).toString()
        return download(
            ctx, "dropbox", "POST", "https://content.dropboxapi.com/2/files/download",
            mapOf("Dropbox-API-Arg" to arg), name.ifBlank { path.substringAfterLast('/') }, "Dropbox"
        )
    }

    suspend fun dropboxUpload(ctx: ToolContext, path: String, content: String): String {
        val arg = JSONObject().put("path", path).put("mode", "overwrite").put("autorename", false).toString()
        val res = call(
            ctx, "dropbox", "POST", "https://content.dropboxapi.com/2/files/upload",
            content, mapOf("Dropbox-API-Arg" to arg), "application/octet-stream"
        )
        if (res.code !in 200..299) fail(res, "Dropbox")
        return "✅ رُفع $path (${content.toByteArray(Charsets.UTF_8).size} بايت)\n" + pretty(res.body, 2000)
    }

    // ---------------- OneDrive / Microsoft Graph ----------------

    suspend fun onedriveList(ctx: ToolContext, path: String): String {
        val url = "https://graph.microsoft.com/v1.0/me/drive/" +
            if (path.isBlank()) "root/children"
            else "root:/" + path.trimStart('/').trimEnd('/') + ":/children"
        return get(ctx, "onedrive", url, "OneDrive")
    }

    suspend fun onedriveSearch(ctx: ToolContext, query: String): String {
        val url = "https://graph.microsoft.com/v1.0/me/drive/root/search(q='" + enc(query) + "')"
        return get(ctx, "onedrive", url, "OneDrive")
    }

    suspend fun onedriveDownload(ctx: ToolContext, path: String, name: String): String {
        val url = "https://graph.microsoft.com/v1.0/me/drive/root:/" +
            path.trimStart('/').trimEnd('/') + ":/content"
        return download(
            ctx, "onedrive", "GET", url, emptyMap(),
            name.ifBlank { path.substringAfterLast('/') }, "OneDrive"
        )
    }

    suspend fun onedriveUpload(ctx: ToolContext, path: String, content: String): String {
        val url = "https://graph.microsoft.com/v1.0/me/drive/root:/" +
            path.trimStart('/').trimEnd('/') + ":/content"
        return put(ctx, "onedrive", url, content, "OneDrive")
    }

    private suspend fun put(ctx: ToolContext, id: String, url: String, body: String, service: String): String {
        val res = call(ctx, id, "PUT", url, body, contentType = "text/plain")
        if (res.code !in 200..299) fail(res, service)
        return pretty(res.body)
    }

    // ---------------- Jira ----------------

    private suspend fun jiraParts(ctx: ToolContext): Triple<String, String, String> {
        val raw = ConnectorAuth.token(ctx.prefs, "jira").trim()
        val parts = raw.split('|')
        if (parts.size < 3) throw IllegalStateException("صيغة توكن Jira: https://site.atlassian.net|email|API_TOKEN")
        val site = parts[0].trim().trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }
        val email = parts[1].trim()
        val token = parts.drop(2).joinToString("|").trim()
        val basic = Base64.getEncoder().encodeToString("$email:$token".toByteArray(Charsets.UTF_8))
        return Triple(site, basic, email)
    }

    private suspend fun jiraGet(ctx: ToolContext, url: String): String {
        val (site, basic) = jiraParts(ctx)
        val res = call(ctx, "jira", "GET", site + url, headers = mapOf("Authorization" to "Basic $basic"))
        if (res.code !in 200..299) fail(res, "Jira")
        return pretty(res.body)
    }

    private suspend fun jiraSend(ctx: ToolContext, method: String, url: String, body: String): String {
        val (site, basic) = jiraParts(ctx)
        val res = call(ctx, "jira", method, site + url, body, mapOf("Authorization" to "Basic $basic"))
        if (res.code !in 200..299) fail(res, "Jira")
        return pretty(res.body)
    }

    suspend fun jiraMe(ctx: ToolContext): String = jiraGet(ctx, "/rest/api/3/myself")

    suspend fun jiraProjects(ctx: ToolContext): String = jiraGet(ctx, "/rest/api/3/project")

    suspend fun jiraSearch(ctx: ToolContext, jql: String, max: Int): String {
        val url = "/rest/api/3/search?" + query(
            listOf("jql" to jql, "maxResults" to max.coerceIn(1, 50).toString(), "fields" to "summary,status,assignee,updated")
        )
        return jiraGet(ctx, url)
    }

    suspend fun jiraCreateIssue(
        ctx: ToolContext,
        projectKey: String,
        summary: String,
        description: String,
        issueType: String
    ): String {
        val fields = JSONObject()
            .put("project", JSONObject().put("key", projectKey))
            .put("summary", summary)
            .put("issuetype", JSONObject().put("name", issueType.ifBlank { "Task" }))
        if (description.isNotBlank()) {
            fields.put(
                "description",
                JSONObject().put("type", "doc").put("version", 1)
                    .put(
                        "content",
                        JSONArray().put(
                            JSONObject().put("type", "paragraph")
                                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", description)))
                        )
                    )
            )
        }
        return jiraSend(ctx, "POST", "/rest/api/3/issue", JSONObject().put("fields", fields).toString())
    }

    suspend fun jiraComment(ctx: ToolContext, issueKey: String, text: String): String {
        val body = JSONObject()
            .put("body", JSONObject().put("type", "doc").put("version", 1)
                .put("content", JSONArray().put(
                    JSONObject().put("type", "paragraph")
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
                )))
        return jiraSend(ctx, "POST", "/rest/api/3/issue/${enc(issueKey)}/comment", body.toString())
    }

    // ---------------- Linear ----------------

    private suspend fun linear(ctx: ToolContext, queryText: String, variables: JSONObject): String {
        val token = ConnectorAuth.token(ctx.prefs, "linear")
        val payload = JSONObject().put("query", queryText).put("variables", variables)
        val res = call(
            ctx, "linear", "POST", "https://api.linear.app/graphql", payload.toString(),
            mapOf("Authorization" to token)
        )
        if (res.code !in 200..299) fail(res, "Linear")
        val json = runCatching { JSONObject(res.body) }.getOrNull()
        val errors = json?.optJSONArray("errors")
        if (errors != null && errors.length() > 0) {
            throw IllegalStateException("Linear: " + (errors.optJSONObject(0)?.optString("message").orEmpty()))
        }
        val data = json?.optJSONObject("data")
        return if (data != null) pretty(data.toString(), MAX) else pretty(res.body)
    }

    suspend fun linearViewer(ctx: ToolContext): String =
        linear(ctx, "query { viewer { id name email } }", JSONObject())

    suspend fun linearTeams(ctx: ToolContext): String =
        linear(ctx, "query { teams { nodes { id name key } } }", JSONObject())

    suspend fun linearIssues(ctx: ToolContext, teamId: String, first: Int): String {
        val limit = first.coerceIn(1, 50)
        val fields = "nodes { id identifier title state { name } assignee { name } url }"
        return if (teamId.isBlank()) {
            linear(
                ctx,
                "query(\$first: Int) { issues(first: \$first) { $fields } }",
                JSONObject().put("first", limit)
            )
        } else {
            linear(
                ctx,
                "query(\$teamId: ID!, \$first: Int) { issues(first: \$first, filter: { team: { id: { eq: \$teamId } } }) { $fields } }",
                JSONObject().put("first", limit).put("teamId", teamId)
            )
        }
    }

    suspend fun linearCreateIssue(ctx: ToolContext, teamId: String, title: String, description: String): String {
        val vars = JSONObject().put("teamId", teamId).put("title", title)
        if (description.isNotBlank()) vars.put("description", description)
        return linear(
            ctx,
            "mutation(\$teamId: String!, \$title: String!, \$description: String) { issueCreate(input: { teamId: \$teamId, title: \$title, description: \$description }) { success issue { id identifier title url } } }",
            vars
        )
    }

    suspend fun linearComment(ctx: ToolContext, issueId: String, body: String): String {
        val vars = JSONObject().put("issueId", issueId).put("body", body)
        return linear(
            ctx,
            "mutation(\$issueId: String!, \$body: String!) { commentCreate(input: { issueId: \$issueId, body: \$body }) { success comment { id url } } }",
            vars
        )
    }

    // ---------------- Airtable ----------------

    private fun airtableUrl(baseId: String, table: String): String =
        "https://api.airtable.com/v0/${enc(baseId)}/${enc(table)}"

    suspend fun airtableBases(ctx: ToolContext): String =
        get(ctx, "airtable", "https://api.airtable.com/v0/meta/bases", "Airtable")

    suspend fun airtableList(ctx: ToolContext, baseId: String, table: String, max: Int): String {
        val url = airtableUrl(baseId, table) + "?" + query(listOf("maxRecords" to max.coerceIn(1, 100).toString()))
        return get(ctx, "airtable", url, "Airtable")
    }

    suspend fun airtableGet(ctx: ToolContext, baseId: String, table: String, recordId: String): String =
        get(ctx, "airtable", airtableUrl(baseId, table) + "/" + enc(recordId), "Airtable")

    suspend fun airtableCreate(ctx: ToolContext, baseId: String, table: String, fields: String): String {
        val parsed = runCatching { JSONObject(fields) }
            .getOrElse { throw IllegalArgumentException("fields يجب أن تكون كائن JSON مثل {\"Name\":\"قيمة\"}") }
        val body = JSONObject().put("records", JSONArray().put(JSONObject().put("fields", parsed)))
        return post(ctx, "airtable", airtableUrl(baseId, table), body.toString(), "Airtable")
    }

    suspend fun airtableUpdate(ctx: ToolContext, baseId: String, table: String, recordId: String, fields: String): String {
        val parsed = runCatching { JSONObject(fields) }
            .getOrElse { throw IllegalArgumentException("fields يجب أن تكون كائن JSON") }
        val body = JSONObject().put("records", JSONArray().put(JSONObject().put("id", recordId).put("fields", parsed)))
        val res = call(ctx, "airtable", "PATCH", airtableUrl(baseId, table), body.toString())
        if (res.code !in 200..299) fail(res, "Airtable")
        return pretty(res.body)
    }

    // ---------------- Trello ----------------

    private suspend fun trelloParams(ctx: ToolContext): Pair<String, String> {
        val raw = ConnectorAuth.token(ctx.prefs, "trello").trim()
        val key = raw.substringBefore(':', "").trim()
        val token = raw.substringAfter(':', "").trim()
        if (key.isBlank() || token.isBlank()) throw IllegalStateException("صيغة توكن Trello: API_KEY:TOKEN")
        return key to token
    }

    private suspend fun trelloUrl(ctx: ToolContext, path: String): String {
        val (key, token) = trelloParams(ctx)
        return "https://api.trello.com/1$path" +
            (if (path.contains('?')) "&" else "?") + "key=${enc(key)}&token=${enc(token)}"
    }

    suspend fun trelloBoards(ctx: ToolContext): String =
        get(ctx, "trello", trelloUrl(ctx, "/members/me/boards?fields=name,url,closed"), "Trello")

    suspend fun trelloLists(ctx: ToolContext, boardId: String): String =
        get(ctx, "trello", trelloUrl(ctx, "/boards/${enc(boardId)}/lists?fields=name,closed"), "Trello")

    suspend fun trelloCards(ctx: ToolContext, listId: String): String =
        get(ctx, "trello", trelloUrl(ctx, "/lists/${enc(listId)}/cards?fields=name,desc,due,url"), "Trello")

    suspend fun trelloCreateCard(ctx: ToolContext, listId: String, name: String, desc: String): String {
        val url = trelloUrl(ctx, "/cards?" + query(listOf("idList" to listId, "name" to name, "desc" to desc)))
        val res = call(ctx, "trello", "POST", url)
        if (res.code !in 200..299) fail(res, "Trello")
        return pretty(res.body)
    }

    suspend fun trelloMoveCard(ctx: ToolContext, cardId: String, listId: String): String {
        val url = trelloUrl(ctx, "/cards/${enc(cardId)}?" + query(listOf("idList" to listId)))
        val res = call(ctx, "trello", "PUT", url)
        if (res.code !in 200..299) fail(res, "Trello")
        return pretty(res.body)
    }

    suspend fun trelloComment(ctx: ToolContext, cardId: String, text: String): String {
        val url = trelloUrl(ctx, "/cards/${enc(cardId)}/actions/comments?" + query(listOf("text" to text)))
        val res = call(ctx, "trello", "POST", url)
        if (res.code !in 200..299) fail(res, "Trello")
        return pretty(res.body)
    }

    // ---------------- Asana ----------------

    suspend fun asanaWorkspaces(ctx: ToolContext): String =
        get(ctx, "asana", "https://app.asana.com/api/1.0/workspaces", "Asana")

    suspend fun asanaProjects(ctx: ToolContext, workspaceId: String): String {
        val url = "https://app.asana.com/api/1.0/projects?" + query(
            listOf("workspace" to workspaceId, "opt_fields" to "name,archived,permalink_url")
        )
        return get(ctx, "asana", url, "Asana")
    }

    suspend fun asanaTasks(ctx: ToolContext, projectId: String, max: Int): String {
        val url = "https://app.asana.com/api/1.0/tasks?" + query(
            listOf(
                "project" to projectId,
                "limit" to max.coerceIn(1, 50).toString(),
                "opt_fields" to "name,completed,due_on,assignee.name,permalink_url"
            )
        )
        return get(ctx, "asana", url, "Asana")
    }

    suspend fun asanaCreateTask(ctx: ToolContext, projectId: String, name: String, notes: String, dueOn: String): String {
        val data = JSONObject().put("name", name)
        if (projectId.isNotBlank()) data.put("projects", JSONArray().put(projectId))
        if (notes.isNotBlank()) data.put("notes", notes)
        if (dueOn.isNotBlank()) data.put("due_on", dueOn)
        return post(
            ctx, "asana", "https://app.asana.com/api/1.0/tasks",
            JSONObject().put("data", data).toString(), "Asana"
        )
    }

    suspend fun asanaComment(ctx: ToolContext, taskId: String, text: String): String {
        val body = JSONObject().put("data", JSONObject().put("text", text))
        return post(
            ctx, "asana", "https://app.asana.com/api/1.0/tasks/${enc(taskId)}/stories",
            body.toString(), "Asana"
        )
    }

    // ---------------- Figma ----------------

    private suspend fun figmaHeaders(ctx: ToolContext): Map<String, String> =
        mapOf("X-Figma-Token" to ConnectorAuth.token(ctx.prefs, "figma"))

    suspend fun figmaMe(ctx: ToolContext): String =
        get(ctx, "figma", "https://api.figma.com/v1/me", "Figma", figmaHeaders(ctx))

    suspend fun figmaFile(ctx: ToolContext, fileKey: String, depth: Int): String {
        val url = "https://api.figma.com/v1/files/${enc(fileKey)}?" +
            query(listOf("depth" to depth.coerceIn(1, 5).toString()))
        return get(ctx, "figma", url, "Figma", figmaHeaders(ctx))
    }

    suspend fun figmaComments(ctx: ToolContext, fileKey: String): String =
        get(ctx, "figma", "https://api.figma.com/v1/files/${enc(fileKey)}/comments", "Figma", figmaHeaders(ctx))

    suspend fun figmaComment(ctx: ToolContext, fileKey: String, message: String): String {
        val body = JSONObject().put("message", message)
        return post(
            ctx, "figma", "https://api.figma.com/v1/files/${enc(fileKey)}/comments",
            body.toString(), "Figma", figmaHeaders(ctx)
        )
    }

    // ---------------- Spotify ----------------

    suspend fun spotifyMe(ctx: ToolContext): String =
        get(ctx, "spotify", "https://api.spotify.com/v1/me", "Spotify")

    suspend fun spotifySearch(ctx: ToolContext, query: String, type: String, max: Int): String {
        val url = "https://api.spotify.com/v1/search?" + query(
            listOf(
                "q" to query,
                "type" to type.ifBlank { "track" },
                "limit" to max.coerceIn(1, 20).toString()
            )
        )
        return get(ctx, "spotify", url, "Spotify")
    }

    suspend fun spotifyPlaylists(ctx: ToolContext, max: Int): String {
        val url = "https://api.spotify.com/v1/me/playlists?" +
            query(listOf("limit" to max.coerceIn(1, 50).toString()))
        return get(ctx, "spotify", url, "Spotify")
    }

    suspend fun spotifyPlaylistTracks(ctx: ToolContext, playlistId: String, max: Int): String {
        val url = "https://api.spotify.com/v1/playlists/${enc(playlistId)}/tracks?" +
            query(listOf("limit" to max.coerceIn(1, 50).toString()))
        return get(ctx, "spotify", url, "Spotify")
    }

    // ---------------- Stripe ----------------

    suspend fun stripeBalance(ctx: ToolContext): String =
        get(ctx, "stripe", "https://api.stripe.com/v1/balance", "Stripe")

    suspend fun stripeCustomers(ctx: ToolContext, max: Int): String {
        val url = "https://api.stripe.com/v1/customers?" +
            query(listOf("limit" to max.coerceIn(1, 20).toString()))
        return get(ctx, "stripe", url, "Stripe")
    }

    suspend fun stripeCharges(ctx: ToolContext, max: Int): String {
        val url = "https://api.stripe.com/v1/charges?" +
            query(listOf("limit" to max.coerceIn(1, 20).toString()))
        return get(ctx, "stripe", url, "Stripe")
    }

    // ---------------- HubSpot ----------------

    suspend fun hubspotContacts(ctx: ToolContext, max: Int): String {
        val url = "https://api.hubapi.com/crm/v3/objects/contacts?" + query(
            listOf("limit" to max.coerceIn(1, 50).toString(), "properties" to "email,firstname,lastname,company")
        )
        return get(ctx, "hubspot", url, "HubSpot")
    }

    suspend fun hubspotContact(ctx: ToolContext, contactId: String): String {
        val url = "https://api.hubapi.com/crm/v3/objects/contacts/${enc(contactId)}?" +
            query(listOf("properties" to "email,firstname,lastname,company,phone"))
        return get(ctx, "hubspot", url, "HubSpot")
    }

    suspend fun hubspotCreateContact(ctx: ToolContext, email: String, firstname: String, lastname: String): String {
        val props = JSONObject().put("email", email)
        if (firstname.isNotBlank()) props.put("firstname", firstname)
        if (lastname.isNotBlank()) props.put("lastname", lastname)
        val body = JSONObject().put("properties", props)
        return post(ctx, "hubspot", "https://api.hubapi.com/crm/v3/objects/contacts", body.toString(), "HubSpot")
    }

    suspend fun hubspotDeals(ctx: ToolContext, max: Int): String {
        val url = "https://api.hubapi.com/crm/v3/objects/deals?" + query(
            listOf("limit" to max.coerceIn(1, 50).toString(), "properties" to "dealname,amount,dealstage")
        )
        return get(ctx, "hubspot", url, "HubSpot")
    }
}
