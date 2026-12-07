package com.lion.ai.tools

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import com.lion.ai.data.SecurePrefs
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * مصادقة OAuth 2.1 (MCP Authorization) لخوادم MCP البعيدة، تلقائياً بلا إعداد يدوي.
 *
 * المراحل الخمس التي ينفّذها التطبيق عند إدخال رابط الخادم:
 * 1) اكتشاف بيانات المزوّد: /.well-known/oauth-protected-resource ثم
 *    /.well-known/oauth-authorization-server (RFC 9728 و RFC 8414)، وإن غابت
 *    فمن ترويسة WWW-Authenticate التي يرجعها الخادم نفسه مع 401.
 * 2) تسجيل العميل ديناميكياً (RFC 7591) لأنه تطبيق جوّال بلا أسرار مسبقة.
 * 3) توليد PKCE (S256) — شرط MCP Authorization الحديث ومنع سرقة رمز التفويض.
 * 4) فتح صفحة الموافقة، ثم استقبال lionai://oauth/mcp من AndroidManifest.
 * 5) تبادل الرمز بـ access_token و refresh_token، والتجديد التلقائي قبل الانتهاء.
 *
 * سبب الحاجة: خوادم MCP البعيدة لا تقبل توكن Bearer ثابتاً؛ ترفض الطلب بـ 401
 * مع ترويسة WWW-Authenticate، وهذه الوحدة تحوّل ذلك إلى مصادقة كاملة تلقائية.
 */
object McpOAuth {
    const val REDIRECT_SCHEME = "lionai"
    const val REDIRECT_HOST = "oauth"

    /** يجب أن يطابق intent-filter في AndroidManifest.xml حرفياً. */
    val redirectUri: String get() = "$REDIRECT_SCHEME://$REDIRECT_HOST/mcp"

    private const val KEY = "mcp_oauth_v1"
    private const val MSG_KEY = "mcp_oauth_last_msg"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000

    /** يُجدَّد التوكن قبل انتهائه بدقيقة فلا يفشل طلب على الحد الفاصل. */
    private const val EXPIRY_SKEW_MS = 60_000L

    /** سياق التطبيق يُثبَّت من MainActivity.onCreate ليعمل التجديد من أي خيط. */
    @Volatile
    private var appContext: Context? = null

    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /** جلسة مصادقة خادم واحد: ما يحتاجه التجديد والتبادل، وبلا أسرار مكتوبة في الكود. */
    data class Session(
        val serverId: String,
        val clientId: String = "",
        val clientSecret: String = "",
        val authorizationEndpoint: String = "",
        val tokenEndpoint: String = "",
        val registrationEndpoint: String = "",
        val resource: String = "",
        val scope: String = "",
        val accessToken: String = "",
        val refreshToken: String = "",
        val expiresAt: Long = 0L,
        val verifier: String = "",
        val state: String = "",
        val pendingRedirect: String = ""
    )

    private fun prefs(context: Context? = appContext): SharedPreferences? =
        (context ?: appContext)?.let { runCatching { SecurePrefs.get(it) }.getOrNull() }

    private fun readAll(p: SharedPreferences): JSONObject =
        runCatching { JSONObject(p.getString(KEY, "{}") ?: "{}") }.getOrDefault(JSONObject())

    private fun writeAll(p: SharedPreferences, obj: JSONObject) {
        p.edit().putString(KEY, obj.toString()).apply()
    }

    fun session(serverId: String): Session? {
        val p = prefs() ?: return null
        val obj = readAll(p).optJSONObject(serverId) ?: return null
        return Session(
            serverId = serverId,
            clientId = obj.optString("client_id"),
            clientSecret = obj.optString("client_secret"),
            authorizationEndpoint = obj.optString("authorization_endpoint"),
            tokenEndpoint = obj.optString("token_endpoint"),
            registrationEndpoint = obj.optString("registration_endpoint"),
            resource = obj.optString("resource"),
            scope = obj.optString("scope"),
            accessToken = obj.optString("access_token"),
            refreshToken = obj.optString("refresh_token"),
            expiresAt = obj.optLong("expires_at", 0L),
            verifier = obj.optString("verifier"),
            state = obj.optString("state"),
            pendingRedirect = obj.optString("pending_redirect")
        )
    }

    private fun save(s: Session) {
        val p = prefs() ?: return
        val all = readAll(p)
        all.put(
            s.serverId,
            JSONObject()
                .put("client_id", s.clientId)
                .put("client_secret", s.clientSecret)
                .put("authorization_endpoint", s.authorizationEndpoint)
                .put("token_endpoint", s.tokenEndpoint)
                .put("registration_endpoint", s.registrationEndpoint)
                .put("resource", s.resource)
                .put("scope", s.scope)
                .put("access_token", s.accessToken)
                .put("refresh_token", s.refreshToken)
                .put("expires_at", s.expiresAt)
                .put("verifier", s.verifier)
                .put("state", s.state)
                .put("pending_redirect", s.pendingRedirect)
        )
        writeAll(p, all)
    }

        fun clear(serverId: String) {
        val p = prefs() ?: return
        val all = readAll(p)
        all.remove(serverId)
        writeAll(p, all)
    }

    // ---------------------------------------------------------------- المرحلة 1: الاكتشاف

    /**
     * يبدأ المصادقة: يكتشف المزوّد، يسجّل العميل، يولّد PKCE، ويعيد Intent صفحة الموافقة.
     * لا يفتح المتصفح بنفسه (ليبقى قابلاً للاختبار) بل يعيده للواجهة لتطلقه.
     *
     * @return Intent جاهز للفتح، أو null مع رسالة في [lastMessage] إن كان الخادم لا يدعم OAuth.
     */
    fun begin(context: Context, serverId: String, serverUrl: String): Intent? {
        val base = serverUrl.trim().trimEnd('/')
        if (base.isEmpty()) {
            lastMessage = "❌ رابط الخادم فارغ"
            return null
        }
        val discovery = discover(base)
        if (discovery == null) {
            lastMessage = "❌ تعذّر اكتشاف إعدادات OAuth من $base — تأكد أن الخادم يدعم MCP Authorization"
            return null
        }
        val client = register(discovery, base)
        if (client == null) {
            lastMessage = "❌ رفض الخادم تسجيل العميل الديناميكي (RFC 7591): ${httpError.take(300)}"
            return null
        }
        val verifier = randomToken(48)
        val state = randomToken(16)
        val session = Session(
            serverId = serverId,
            clientId = client.first,
            clientSecret = client.second,
            authorizationEndpoint = discovery.authorizationEndpoint,
            tokenEndpoint = discovery.tokenEndpoint,
            registrationEndpoint = discovery.registrationEndpoint,
            resource = discovery.resource.ifBlank { base },
            scope = discovery.scope,
            expiresAt = 0L,
            verifier = verifier,
            state = state,
            pendingRedirect = redirectUri
        )
        save(session)
        val url = buildString {
            append(discovery.authorizationEndpoint)
            append(if (discovery.authorizationEndpoint.contains('?')) '&' else '?')
            append("response_type=code")
            append("&client_id=").append(enc(session.clientId))
            append("&redirect_uri=").append(enc(redirectUri))
            append("&state=").append(enc(state))
            append("&code_challenge=").append(enc(pkceChallenge(verifier)))
            append("&code_challenge_method=S256")
            if (session.scope.isNotBlank()) append("&scope=").append(enc(session.scope))
            if (session.resource.isNotBlank()) append("&resource=").append(enc(session.resource))
        }
        lastMessage = "🌐 افتح صفحة الموافقة وأكمل تسجيل الدخول"
        return Intent(Intent.ACTION_VIEW, Uri.parse(url))
    }

    data class Discovery(
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String = "",
        val resource: String = "",
        val scope: String = ""
    )

    /** آخر رسالة للمستخدم (تظهر في الواجهة) — بلا أسرار. */
    @Volatile
    var lastMessage: String = ""

    @Volatile
    private var httpError: String = ""

    /**
     * سلسلة الاكتشاف: oauth-protected-resource ← oauth-authorization-server ← WWW-Authenticate.
     * كل خطوة اختيارية: كثير من الخوادم تنشر واحدة فقط، وبعضها لا ينشر شيئاً ويصرّح في 401.
     */
    private fun discover(base: String): Discovery? {
        val origin = runCatching {
            val u = URL(base)
            "${u.protocol}://${u.host}" + if (u.port > 0) ":${u.port}" else ""
        }.getOrDefault(base)

        val protectedRes = getJson("$origin/.well-known/oauth-protected-resource")
            ?: getJson("$base/.well-known/oauth-protected-resource")
        val authServer = protectedRes?.optJSONArray("authorization_servers")
            ?.let { if (it.length() > 0) it.optString(0, "") else "" }
            .orEmpty()
        val resource = protectedRes?.optString("resource").orEmpty().ifBlank { base }
        val scopes = protectedRes?.optJSONArray("scopes_supported")
            ?.let { arr -> (0 until arr.length()).joinToString(" ") { arr.optString(it, "") } }
            .orEmpty().trim()

        val asBase = authServer.trimEnd('/').ifBlank { origin }
        val meta = getJson("$asBase/.well-known/oauth-authorization-server")
            ?: getJson("$asBase/.well-known/openid-configuration")
            ?: protectedRes

        var authEndpoint = meta?.optString("authorization_endpoint").orEmpty()
        var tokenEndpoint = meta?.optString("token_endpoint").orEmpty()
        val registration = meta?.optString("registration_endpoint").orEmpty()

        // آخر حل: ترويسة WWW-Authenticate من الخادم نفسه (RFC 9728 §5.1)
        if (authEndpoint.isBlank() || tokenEndpoint.isBlank()) {
            val header = probeUnauthorized(base)
            if (header.isNotBlank()) {
                if (authEndpoint.isBlank()) authEndpoint = metaParam(header, "authorization_uri").orEmpty()
                if (tokenEndpoint.isBlank()) tokenEndpoint = metaParam(header, "token_uri").orEmpty()
            }
        }
        // بعض الخوادم تنشر المسارين على الأصل نفسه دون وصف صريح
        if (authEndpoint.isBlank() && tokenEndpoint.isNotBlank()) authEndpoint = "$asBase/authorize"
        if (tokenEndpoint.isBlank() && authEndpoint.isNotBlank()) tokenEndpoint = "$asBase/token"
                if (authEndpoint.isBlank() || tokenEndpoint.isBlank()) return null
        return Discovery(authEndpoint, tokenEndpoint, registration, resource, scopes)
    }

    // ------------------------------------------------ المرحلة 2: تسجيل العميل (RFC 7591)

    /** يسجّل عميلاً عاماً (public client) ويعيد (client_id, client_secret). */
    private fun register(d: Discovery, base: String): Pair<String, String>? {
        if (d.registrationEndpoint.isBlank()) return "lionai-app" to ""
        val body = JSONObject()
            .put("client_name", "Lion AI")
            .put("redirect_uris", org.json.JSONArray().put(redirectUri))
            .put("grant_types", org.json.JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", org.json.JSONArray().put("code"))
            .put("token_endpoint_auth_method", "none")
            .put("application_type", "native")
                val res = postJson(d.registrationEndpoint, body.toString(), null) ?: return null
        val id = res.optString("client_id").ifBlank { return null }
        return id to res.optString("client_secret")
    }

    // --------------------------------------- المرحلة 5: تبادل الرمز والتجديد التلقائي

    /**
     * يعالج رابط العودة lionai://oauth/mcp?code=…&state=… ويكمل التبادل.
     * يتحقق من state (منع CSRF) ثم يرسل code + verifier إلى token_endpoint.
     *
     * @return رسالة نجاح/فشل عربية تُعرض للمستخدم.
     */
    fun handleRedirect(uri: Uri): String {
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            lastMessage = "❌ رفض المزوّد المصادقة: $error " +
                uri.getQueryParameter("error_description").orEmpty()
            return lastMessage
        }
        val code = uri.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            lastMessage = "❌ رابط العودة بلا code — أعد المحاولة"
            return lastMessage
        }
        val state = uri.getQueryParameter("state").orEmpty()
        val pending = pendingSessions().firstOrNull { it.state == state }
        if (pending == null) {
            lastMessage = "❌ state غير مطابق (حماية CSRF). أعد بدء المصادقة."
            return lastMessage
        }
        val tokenRes = exchange(pending, code)
        if (tokenRes == null) {
            lastMessage = "❌ فشل تبادل الرمز: ${httpError.take(300)}"
            return lastMessage
        }
        val access = tokenRes.optString("access_token")
        if (access.isBlank()) {
            lastMessage = "❌ لم يصل access_token من المزوّد"
            return lastMessage
        }
        val fresh = pending.copy(
            accessToken = access,
            refreshToken = tokenRes.optString("refresh_token", pending.refreshToken),
            expiresAt = expiryOf(tokenRes, access),
            verifier = "",
            state = ""
        )
                save(fresh)
        applyToServer(fresh.serverId, access)
        lastMessage = "✅ تمت المصادقة — جارٍ تأكيد الفحص…"
        Thread {
            runCatching {
                val ctx = appContext
                if (ctx != null) {
                    val prefs = SecurePrefs.get(ctx)
                    lastMessage = McpClient.ping(prefs, fresh.serverId)
                }
            }.onFailure {
                lastMessage = "✅ تمت المصادقة، وتعذّر الفحص التلقائي: ${it.message ?: it.javaClass.simpleName}"
            }
        }.start()
        return lastMessage
    }

    private fun pendingSessions(): List<Session> {
        val p = prefs() ?: return emptyList()
        val all = readAll(p)
        return all.keys().asSequence()
            .mapNotNull { key -> session(key)?.takeIf { it.state.isNotBlank() } }
            .toList()
    }

    /**
     * يعيد توكناً صالحاً للخادم، ويجدّده تلقائياً إن انتهى أو كان على وشك الانتهاء.
     * تُستدعى من McpClient قبل كل طلب: هذا هو «التلقائي» المطلوب — المستخدم لا يعيد الربط.
     */
    fun freshToken(serverId: String): String {
        val s = session(serverId) ?: return ""
        if (s.accessToken.isBlank()) return ""
        val stillValid = s.expiresAt == 0L || System.currentTimeMillis() < s.expiresAt - EXPIRY_SKEW_MS
        if (stillValid) return s.accessToken
        if (s.refreshToken.isBlank() || s.tokenEndpoint.isBlank()) return s.accessToken
        val res = postJson(
            s.tokenEndpoint,
            form(
                "grant_type" to "refresh_token",
                "refresh_token" to s.refreshToken,
                "client_id" to s.clientId
            ),
            s.clientSecret.ifBlank { null }
        ) ?: return s.accessToken
        val renewed = res.optString("access_token").orEmpty()
        if (renewed.isBlank()) return s.accessToken
        val updated = s.copy(
            accessToken = renewed,
            refreshToken = res.optString("refresh_token", s.refreshToken),
            expiresAt = expiryOf(res, renewed)
        )
        save(updated)
        applyToServer(serverId, renewed)
        return renewed
    }

        /**
     * تجديد قسري عند رفض الخادم التوكن بـ401 رغم أن ساعته لم تنته (أُبطل من جهة المزوّد).
     * يعيد التوكن الجديد أو "" إن تعذّر — فلا تُكسر حلقة الطلب.
     */
    fun forceRefresh(serverId: String): String {
        val s = session(serverId) ?: return ""
        if (s.refreshToken.isBlank() || s.tokenEndpoint.isBlank()) return ""
        val res = postJson(
            s.tokenEndpoint,
            form(
                "grant_type" to "refresh_token",
                "refresh_token" to s.refreshToken,
                "client_id" to s.clientId
            ),
            s.clientSecret.ifBlank { null }
        ) ?: return ""
        val renewed = res.optString("access_token").orEmpty()
        if (renewed.isBlank()) return ""
        save(
            s.copy(
                accessToken = renewed,
                refreshToken = res.optString("refresh_token", s.refreshToken),
                expiresAt = expiryOf(res, renewed)
            )
        )
        applyToServer(serverId, renewed)
        return renewed
    }

    private fun exchange(s: Session, code: String): JSONObject? = postJson(
        s.tokenEndpoint,
        form(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirectUri,
            "client_id" to s.clientId,
            "code_verifier" to s.verifier,
            "resource" to s.resource
        ),
        s.clientSecret.ifBlank { null }
    )

    private fun expiryOf(res: JSONObject, token: String): Long {
        val ttl = res.optLong("expires_in", 0L)
        if (ttl > 0) return System.currentTimeMillis() + ttl * 1000L
        val parts = token.split('.')
        if (parts.size == 3) {
            runCatching {
                val payload = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
                val exp = JSONObject(payload).optLong("exp", 0L)
                if (exp > 0) return exp * 1000L
            }
        }
        return 0L
    }

    /** يكتب التوكن في سجل خوادم MCP المستخدم فعلياً (mcp_servers_v1) فيستخدمه كل استدعاء تالٍ. */
    private fun applyToServer(serverId: String, token: String) {
        val ctx = appContext ?: return
        runCatching {
            val p = SecurePrefs.get(ctx)
            val server = McpClient.find(p, serverId) ?: return@runCatching
                        McpClient.addServer(p, server.copy(token = token))
        }
    }

    // --------------------------------------------- المرحلة 3-4: أدوات HTTP وPKCE

    private fun getJson(url: String): JSONObject? = request("GET", url, null, null)

    private fun postJson(url: String, body: String, secret: String?): JSONObject? =
        request("POST", url, body, secret)

    /**
     * طلب HTTP واحد يعيد JSON أو null ويملأ [httpError] بالسبب.
     * لا يرمي استثناءً: الاكتشاف اختياري بطبيعته (خادم بلا OAuth ليس خطأً قاتلاً).
     */
    private fun request(method: String, url: String, body: String?, secret: String?): JSONObject? {
        if (url.isBlank()) return null
        return runCatching {
            val isJson = body != null && body.trimStart().startsWith("{")
            val payload = when {
                body == null -> null
                secret.isNullOrBlank() -> body
                else -> body + "&client_secret=" + enc(secret)
            }
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                if (method == "POST") {
                    doOutput = true
                    setRequestProperty(
                        "Content-Type",
                        if (isJson) "application/json" else "application/x-www-form-urlencoded"
                    )
                }
            }
            try {
                if (payload != null) {
                    connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    httpError = "HTTP $code من $url: " +
                        (connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                            ?.take(400).orEmpty())
                    return@runCatching null
                }
                val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (text.isBlank()) return@runCatching JSONObject()
                runCatching { JSONObject(text) }.getOrNull()
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    /** يرسل initialize بلا توكن ويقرأ ترويسة WWW-Authenticate (RFC 9728 §5.1). */
    private fun probeUnauthorized(base: String): String = runCatching {
        val connection = (URL(base).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
        }
        try {
            val body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"," +
                "\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{}," +
                "\"clientInfo\":{\"name\":\"LionAI\",\"version\":\"1\"}}}"
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode in 200..299) return ""
            connection.getHeaderField("WWW-Authenticate").orEmpty()
        } finally {
            connection.disconnect()
        }
    }.getOrDefault("")

        /** كاش مؤقت من resource_metadata مرتبط برابط البيانات الوصفية لتجنّب طلبه مرتين لنفس الخادم. */
    @Volatile
    private var headerMetaCache: Pair<String, JSONObject>? = null

    /**
     * يستخرج قيمة من ترويسة WWW-Authenticate، وإن وجد resource_metadata يجلب الملف ويقرأ منه
     * (بعض الخوادم تعلن مسار الملف فقط ولا تكرر المسارين داخل الترويسة).
     */
    private fun metaParam(header: String, name: String): String? {
        Regex("""\b$name\s*=\s*"([^"]+)"""").find(header)
            ?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
        val rm = Regex("""\bresource_metadata\s*=\s*"([^"]+)"""").find(header)
            ?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        val cached = headerMetaCache?.takeIf { it.first == rm }?.second
        val meta = cached ?: getJson(rm)?.also { headerMetaCache = rm to it } ?: return null
        val key = when (name) {
            "authorization_uri" -> "authorization_endpoint"
            "token_uri" -> "token_endpoint"
            else -> name
        }
        meta.optString(key).takeIf { it.isNotBlank() }?.let { return it }
        val server = meta.optJSONArray("authorization_servers")?.optString(0).orEmpty()
        if (server.isBlank()) return null
        val asMeta = getJson(server.trimEnd('/') + "/.well-known/oauth-authorization-server") ?: return null
        return asMeta.optString(key).takeIf { it.isNotBlank() }
    }

    private fun randomToken(bytes: Int): String {
        val raw = ByteArray(bytes)
        SecureRandom().nextBytes(raw)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
    }

    /** PKCE S256: base64url(SHA-256(verifier)) بلا حشو (RFC 7636). */
    private fun pkceChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** يبني جسم x-www-form-urlencoded ويتجاهل القيم الفارغة. */
    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.filter { it.second.isNotBlank() }
            .joinToString("&") { enc(it.first) + "=" + enc(it.second) }
}
