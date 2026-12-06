package com.lion.ai.tools

import android.content.Context
import android.content.SharedPreferences
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * مصادقة OAuth تلقائية لخوادم MCP البعيدة (مواصفة MCP: RFC 8414/9728/7591/6749+PKCE).
 *
 * المشكلة السابقة: إعداد الخادم يقبل اسماً وتوكناً ورابطاً فقط؛ الخوادم التي تطلب
 * تفويض OAuth تفشل بـ HTTP 401 ولا يفعلها التطبيق تلقائياً.
 *
 * الآن: عند أول 401 (أو عند الإضافة/الفحص) يبدأ التدفق القياسي تلقائياً:
 *  1) اكتشاف بيانات المورد المحمي من ترويسة WWW-Authenticate أو من ‎/.well-known/oauth-protected-resource
 *  2) اكتشاف خادم التفويض من authorization_servers ثم ‎/.well-known/oauth-authorization-server
 *  3) تسجيل عميل ديناميكي (RFC 7591) إن وُجد registration_endpoint
 *  4) فتح المتصفح بتدفق Authorization Code + PKCE (S256) مع إعادة التوجيه إلى 127.0.0.1
 *  5) حفظ التوكنات في SecurePrefs وتحديثها تلقائياً عند انتهاء الصلاحية
 *
 * التوكنات تُحفظ في مفاتيح مستقلة (لا داخل JSON قائمة الخوادم)، ولا تُطبع أبداً.
 */
object McpOAuth {

    class McpAuthRequiredException(
        message: String,
        /** قيمة ترويسة WWW-Authenticate إن أرسلها الخادم — منها يُستخرج رابط metadata المورد. */
        val wwwAuthenticate: String? = null
    ) : Exception(message)

    private const val ACCESS_SUFFIX = "_access"
    private const val REFRESH_SUFFIX = "_refresh"
    private const val EXPIRES_SUFFIX = "_expires"
    private const val CLIENT_ID_SUFFIX = "_client_id"
    private const val CLIENT_SECRET_SUFFIX = "_client_secret"
    private const val REDIRECT_HOST = "127.0.0.1"
    private const val TIMEOUT_MS = 3 * 60 * 1000
    /** لا نفتح المتصفح مرة أخرى لنفس الخادم خلال هذه المدة بعد فشل/إلغاء (يمنع حلقة نوافذ من إعادة المزود). */
    private const val RETRY_WINDOW_MS = 60_000L
    /** توكن بلا expires_in ولا refresh: يُستعمل حتى يرفضه الخادم بـ401 (عندها يُبطَل). */
    private const val EXPIRES_NEVER = Long.MAX_VALUE
    /** علامة «منتهٍ» تفرض التجديد/إعادة الدخول عند الاستعمال التالي. */
    private const val EXPIRES_FORCED = 1L

    private val PREFERRED_PORTS = listOf(53730, 53731, 53732, 53733, 53734)
    private val refreshLocks = ConcurrentHashMap<String, Any>()
    private val lastFailure = ConcurrentHashMap<String, Pair<Long, String>>()

    // ───────────── مفاتيح التخزين ─────────────

    private fun accessKey(id: String) = "mcp_oauth_${id}$ACCESS_SUFFIX"
    private fun refreshKey(id: String) = "mcp_oauth_${id}$REFRESH_SUFFIX"
    private fun expiresKey(id: String) = "mcp_oauth_${id}$EXPIRES_SUFFIX"
    private fun clientIdKey(id: String) = "mcp_oauth_${id}$CLIENT_ID_SUFFIX"
    private fun clientSecretKey(id: String) = "mcp_oauth_${id}$CLIENT_SECRET_SUFFIX"
    private fun redirectsKey(id: String) = "mcp_oauth_${id}_redirects"
    private fun resourceKey(id: String) = "mcp_oauth_${id}_resource"

    private fun manualKey(id: String) = "mcp_oauth_${id}_manual_client"

    /** Client ID يدخله المستخدم لخادم لا يدعم التسجيل الديناميكي؛ لا يُستبدل بتسجيل تلقائي لاحقاً. */
    fun saveManualClient(prefs: SharedPreferences, serverId: String, clientId: String, clientSecret: String) {
        if (clientId.isBlank()) return
        prefs.edit()
            .putString(clientIdKey(serverId), clientId.trim())
            .putString(clientSecretKey(serverId), clientSecret.trim())
            .putBoolean(manualKey(serverId), true)
            .apply()
    }

    /** عناوين إعادة التوجيه التي يجب تسجيلها لدى مزوّد OAuth عند إنشاء التطبيق يدوياً. */
    fun redirectHints(): String = PREFERRED_PORTS.joinToString(" ") { redirectFor(it) }

    private fun redirectFor(port: Int) = "http://$REDIRECT_HOST:$port/callback"

    /** هل خادم مُصادق بـ OAuth (لديه توكن وصول محفوظ)؟ */
    fun isConfigured(prefs: SharedPreferences, serverId: String): Boolean =
        prefs.getString(accessKey(serverId), "").orEmpty().isNotBlank()

    /** يمسح توكنات خادم محذوف/مُلغى ربطه. */
    fun clear(prefs: SharedPreferences, serverId: String) {
        prefs.edit()
            .remove(accessKey(serverId)).remove(refreshKey(serverId)).remove(expiresKey(serverId))
            .remove(clientIdKey(serverId)).remove(clientSecretKey(serverId))
            .remove(redirectsKey(serverId)).remove(resourceKey(serverId)).remove(tokenEndpointKey(serverId))
            .remove(manualKey(serverId))
            .apply()
        lastFailure.remove(serverId)
    }

    /** الخادم رفض توكن الوصول (401): نُبطله فيُجدَّد بصمت أو يُعاد الدخول، بدل إعادة إرسال توكن ميت. */
    fun invalidateAccess(prefs: SharedPreferences?, serverId: String) {
        if (prefs == null) return
        if (prefs.getString(accessKey(serverId), "").orEmpty().isBlank()) return
        prefs.edit().putLong(expiresKey(serverId), EXPIRES_FORCED).apply()
    }

    /**
     * توكن الحامل (Bearer) الجاهز للإرسال، أو null إن لم يكن الخادم مُصادقاً بـ OAuth
     * (فيستعمل المتصل التوكن الثابت من إعدادات الخادم). يجدّد التوكن تلقائياً قبل الانتهاء بـ60ث.
     */
    fun bearer(prefs: SharedPreferences?, server: McpServer): String? {
        if (prefs == null) return null
        val access = prefs.getString(accessKey(server.id), "").orEmpty()
        if (access.isBlank()) return null
        val expires = prefs.getLong(expiresKey(server.id), 0L)
        if (expires == EXPIRES_NEVER || (expires > EXPIRES_FORCED && System.currentTimeMillis() < expires - 60_000L)) return access
        val refresh = prefs.getString(refreshKey(server.id), "").orEmpty()
        if (refresh.isBlank()) {
            // لا تجديد ممكن: إرسال توكن منتهٍ يعيد 401 للأبد. نمسحه فيعود الخادم بـ401 + WWW-Authenticate
            // ويبدأ الدخول التلقائي من جديد (أو يُستعمل التوكن الثابت إن وُجد).
            prefs.edit().remove(accessKey(server.id)).remove(expiresKey(server.id)).apply()
            return null
        }
        val lock = refreshLocks.getOrPut(server.id) { Any() }
        return synchronized(lock) {
            // قد يكون خيط آخر جدّد التوكن أثناء انتظار القفل.
            val current = prefs.getString(accessKey(server.id), "").orEmpty()
            val currentExpires = prefs.getLong(expiresKey(server.id), 0L)
            if (current.isNotBlank() && (currentExpires == EXPIRES_NEVER ||
                    (currentExpires > EXPIRES_FORCED && System.currentTimeMillis() < currentExpires - 60_000L))) {
                current
            } else {
                refreshTokens(prefs, server, refresh)
            }
        }
    }

    private fun refreshTokens(prefs: SharedPreferences, server: McpServer, refresh: String): String {
        val clientId = prefs.getString(clientIdKey(server.id), "").orEmpty()
        if (clientId.isBlank()) throw McpAuthRequiredException("فقدت بيانات عميل OAuth لخادم ${server.name}؛ أعد تسجيل الدخول")
        val fields = mutableListOf(
            "grant_type" to "refresh_token",
            "refresh_token" to refresh,
            "client_id" to clientId
        )
        prefs.getString(clientSecretKey(server.id), "").orEmpty().takeIf { it.isNotBlank() }?.let {
            fields.add("client_secret" to it)
        }
        prefs.getString(resourceKey(server.id), "").orEmpty().takeIf { it.isNotBlank() }?.let {
            fields.add("resource" to it) // RFC 8707: يلزم أيضاً في التجديد لدى بعض الخوادم
        }
        val json = try {
            postForm(server.url, prefs.getString(tokenEndpointKey(server.id), "").orEmpty(), form(*fields.toTypedArray()))
        } catch (e: Exception) {
            if (e.message.orEmpty().contains("invalid_grant", true)) {
                clear(prefs, server.id)
                throw McpAuthRequiredException(
                    "انتهت صلاحية توكن OAuth لخادم ${server.name}. اضغط «فحص» لإعادة تسجيل الدخول تلقائياً."
                )
            }
            throw e
        }
        return saveTokens(prefs, server.id, json)
    }

    private fun tokenEndpointKey(id: String) = "mcp_oauth_${id}_token_endpoint"
    private fun saveTokenEndpoint(prefs: SharedPreferences, id: String, endpoint: String) {
        prefs.edit().putString(tokenEndpointKey(id), endpoint).apply()
    }

    private fun saveTokens(prefs: SharedPreferences, serverId: String, json: JSONObject): String {
        val access = json.optString("access_token")
        if (access.isBlank()) throw McpAuthRequiredException("لم يُعَد access_token من خادم التفويض")
        val newRefresh = json.optString("refresh_token").takeIf { it.isNotBlank() }
        val hasRefresh = newRefresh != null || prefs.getString(refreshKey(serverId), "").orEmpty().isNotBlank()
        val expiresAt = when {
            json.has("expires_in") -> System.currentTimeMillis() + json.optLong("expires_in", 3600L).coerceAtLeast(60L) * 1000
            hasRefresh -> System.currentTimeMillis() + 3_600_000L
            else -> EXPIRES_NEVER
        }
        prefs.edit()
            .putString(accessKey(serverId), access)
            .putLong(expiresKey(serverId), expiresAt)
            .apply()
        newRefresh?.let { prefs.edit().putString(refreshKey(serverId), it).apply() }
        return access
    }

    // ───────────── الاكتشاف (RFC 8414 / RFC 9728) ─────────────

    private data class AuthServerMeta(
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String?,
        val scopesSupported: List<String>
    )

    private data class Discovered(
        val meta: AuthServerMeta,
        val resource: String?,
        val scopes: List<String>
    )

    private fun resourceMetadataFromHeader(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("resource_metadata\\s*=\\s*\"?([^\",\\s]+)\"?", RegexOption.IGNORE_CASE).find(header)
        return match?.groupValues?.get(1)?.takeIf { it.startsWith("http") }
    }

    /** scope="…" من ترويسة WWW-Authenticate: مواصفة MCP تفضّله على كل النطاقات المعلنة. */
    private fun scopeFromHeader(header: String?): List<String>? {
        if (header.isNullOrBlank()) return null
        val raw = Regex("\\bscope\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(header)?.groupValues?.get(1)
        return raw?.split(' ')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
    }

    private fun originOf(url: URL): String = buildString {
        append(url.protocol).append("://").append(url.host)
        val default = if (url.protocol == "https") 443 else 80
        if (url.port != -1 && url.port != default) append(':').append(url.port)
    }

    private fun httpJson(url: String): JSONObject? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "LionAI")
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
                .takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun parseAuthMeta(json: JSONObject?): AuthServerMeta? {
        val j = json ?: return null
        val auth = j.optString("authorization_endpoint").ifBlank { return null }
        val token = j.optString("token_endpoint").ifBlank { return null }
        val scopes = j.optJSONArray("scopes_supported")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.orEmpty()
        return AuthServerMeta(
            authorizationEndpoint = auth,
            tokenEndpoint = token,
            registrationEndpoint = j.optString("registration_endpoint").takeIf { it.isNotBlank() },
            scopesSupported = scopes
        )
    }

    /** يكتشف خادم التفويض لخادم MCP المعطى (ترويسة 401 ثم well-known على أصل الخادم). */
    private fun discover(serverUrl: String, wwwAuthenticate: String?): Discovered? {
        val url = runCatching { URL(serverUrl) }.getOrNull() ?: return null
        val origin = originOf(url)
        val path = url.path.orEmpty().removeSuffix("/")
        // 1) من ترويسة WWW-Authenticate ثم من well-known للمورد المحمي (على المسار ثم الجذر).
        val candidates = listOfNotNull(resourceMetadataFromHeader(wwwAuthenticate)) + listOf(
            "$origin/.well-known/oauth-protected-resource$path",
            "$origin/.well-known/oauth-protected-resource"
        )
        for (c in candidates) {
            val rm = httpJson(c) ?: continue
            val scopes = rm.optJSONArray("scopes_supported")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }.orEmpty()
            val servers = rm.optJSONArray("authorization_servers")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }.orEmpty()
            val meta = servers.firstOrNull()?.let { issuer -> parseAuthMeta(authServerMeta(issuer)) }
                ?: runCatching { parseAuthMeta(authServerMeta(originOf(URL(c)))) }.getOrNull()
            if (meta != null) {
                return Discovered(meta, rm.optString("resource").takeIf { it.isNotBlank() }, scopes.ifEmpty { meta.scopesSupported })
            }
        }
        // 2) خوادم تجمع المورد والتفويض في الأصل نفسه: metadata خادم التفويض مباشرة.
        for (c in listOf(
            "$origin/.well-known/oauth-authorization-server$path",
            "$origin/.well-known/oauth-authorization-server",
            "$origin/.well-known/openid-configuration"
        )) {
            val meta = parseAuthMeta(httpJson(c)) ?: continue
            return Discovered(meta, null, meta.scopesSupported)
        }
        return null
    }

    private fun authServerMeta(issuer: String): JSONObject? {
        val base = issuer.trimEnd('/')
        val parsed = runCatching { URL(base) }.getOrNull()
        val path = parsed?.path.orEmpty().trimEnd('/')
        val origin = parsed?.let { originOf(it) }
        // RFC 8414 §3: عند وجود مسار في المُصدِر يُدرج /.well-known/... بين المضيف والمسار (لا يُلحق بنهايته).
        val candidates = buildList {
            if (origin != null && path.isNotEmpty()) {
                add("$origin/.well-known/oauth-authorization-server$path")
                add("$origin/.well-known/openid-configuration$path")
            }
            add("$base/.well-known/oauth-authorization-server")
            add("$base/.well-known/openid-configuration")
        }
        for (c in candidates) {
            val json = httpJson(c) ?: continue
            if (parseAuthMeta(json) != null) return json
        }
        return null
    }

    // ───────────── تسجيل الدخول ─────────────

    /**
     * تدفق OAuth الكامل المحجوب (يُستدعى من خيط IO بعد ضغط المستخدم): يفتح المتصفح
     * وينتظر الرمز على 127.0.0.1 ثم يبدّله ويحفظ التوكنات. يعيد رسالة نجاح.
     */
    fun authorizeBlocking(
        context: Context,
        prefs: SharedPreferences,
        server: McpServer,
        wwwAuthenticate: String? = null
    ): String {
        val discovered = discover(server.url, wwwAuthenticate)
            ?: throw McpAuthRequiredException(
                "خادم ${server.name} رفض التوكن (HTTP 401) ولم يجد التطبيق بيانات OAuth قياسية " +
                    "(لا ترويسة WWW-Authenticate ولا ‎/.well-known). إن كان التوكن الثابت مطلوباً فأضفه في خانة التوكن؛ " +
                    "وإن كان خادماً خاصاً فأضف client_id من إعداداته."
            )
        val meta = discovered.meta
        val serverSocket = bindLoopback()
        try {
            val redirect = redirectFor(serverSocket.localPort)
            val cachedClient = prefs.getString(clientIdKey(server.id), "").orEmpty()
            val registeredRedirects = prefs.getString(redirectsKey(server.id), "").orEmpty().split(' ').filter { it.isNotBlank() }
            // client_id المخزّن مسجّل لمسارات إعادة توجيه محددة؛ منفذ مختلف اليوم يعني رفض الخادم redirect_uri.
            val manual = prefs.getBoolean(manualKey(server.id), false)
            val needsRegistration = !manual && (cachedClient.isBlank() ||
                (meta.registrationEndpoint != null && redirect !in registeredRedirects))
            val scopeList = (scopeFromHeader(wwwAuthenticate) ?: discovered.scopes).take(12)
            val clientId = if (!needsRegistration) cachedClient else {
                val endpoint = meta.registrationEndpoint
                    ?: throw McpAuthRequiredException(
                        "خادم التفويض لـ ${server.name} لا يدعم التسجيل الديناميكي للعملاء (لا registration_endpoint)، " +
                            "فأدخل Client ID لهذا الخادم في خانته عند الإضافة، وسجّل لدى المزوّد عنوان إعادة التوجيه: ${redirectHints()}"
                    )
                val redirects = (PREFERRED_PORTS.map { redirectFor(it) } + redirect).distinct()
                registerClient(prefs, server.id, endpoint, redirects, scopeList)
            }
            discovered.resource?.let { prefs.edit().putString(resourceKey(server.id), it).apply() }
            val verifier = random(64)
            val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8)))
            val state = random(32)
            val scope = scopeList.joinToString(" ")
            val authUrl = buildString {
                append(meta.authorizationEndpoint)
                append(if (meta.authorizationEndpoint.contains('?')) '&' else '?')
                append("response_type=code")
                append("&client_id=").append(enc(clientId))
                append("&redirect_uri=").append(enc(redirect))
                append("&state=").append(enc(state))
                append("&code_challenge=").append(enc(challenge))
                append("&code_challenge_method=S256")
                if (scope.isNotBlank()) append("&scope=").append(enc(scope))
                // RFC 8707: بعض موارد MCP تشترط معرّف المورد في طلب التفويض.
                discovered.resource?.let { append("&resource=").append(enc(it)) }
            }
            val opened = openBrowser(context, authUrl)
            if (!opened) throw McpAuthRequiredException("لا يوجد متصفح لفتح صفحة تفويض ${server.name}. ثبّت متصفحاً ثم أعد «فحص».")
            val code = awaitCode(serverSocket, state, server.name)
            val fields = mutableListOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirect,
                "client_id" to clientId,
                "code_verifier" to verifier
            )
            prefs.getString(clientSecretKey(server.id), "").orEmpty().takeIf { it.isNotBlank() }?.let {
                fields.add("client_secret" to it)
            }
            discovered.resource?.let { fields.add("resource" to it) } // RFC 8707 في طلب التوكن أيضاً
            saveTokenEndpoint(prefs, server.id, meta.tokenEndpoint)
            val json = postForm(server.url, meta.tokenEndpoint, form(*fields.toTypedArray()))
            saveTokens(prefs, server.id, json)
            return "✅ تم تسجيل الدخول عبر OAuth إلى ${server.name}."
        } finally {
            runCatching { serverSocket.close() }
        }
    }

    /**
     * الدخول التلقائي الموحَّد (للأزرار وللأدوات التي يستدعيها المزودون):
     *  1) تجديد صامت إن وُجد refresh_token (لا متصفح ولا تدخل من المستخدم)،
     *  2) وإلا تدفق المتصفح مرة واحدة، مع تبريد دقيقة بعد الفشل حتى لا تتكرر النوافذ من حلقة المزود.
     * [interactive] = ضغطة مستخدم صريحة: تتجاوز التبريد.
     */
    fun ensureAuthorized(
        context: Context,
        prefs: SharedPreferences,
        server: McpServer,
        wwwAuthenticate: String? = null,
        interactive: Boolean = false
    ): String {
        val refresh = prefs.getString(refreshKey(server.id), "").orEmpty()
        if (refresh.isNotBlank() && prefs.getString(clientIdKey(server.id), "").orEmpty().isNotBlank()) {
            try {
                val lock = refreshLocks.getOrPut(server.id) { Any() }
                synchronized(lock) { refreshTokens(prefs, server, refresh) }
                lastFailure.remove(server.id)
                return "✅ جُدّد توكن OAuth لخادم ${server.name} تلقائياً."
            } catch (_: McpAuthRequiredException) {
                // التجديد مرفوض نهائياً: ننتقل لتسجيل دخول جديد. أخطاء الشبكة تُمرَّر كما هي ولا تفتح المتصفح.
            }
        }
        if (!interactive) {
            lastFailure[server.id]?.let { (at, message) ->
                if (System.currentTimeMillis() - at < RETRY_WINDOW_MS) throw McpAuthRequiredException(message, wwwAuthenticate)
            }
        }
        return try {
            authorizeBlocking(context, prefs, server, wwwAuthenticate).also { lastFailure.remove(server.id) }
        } catch (e: McpAuthRequiredException) {
            lastFailure[server.id] = System.currentTimeMillis() to (e.message ?: "فشل تسجيل الدخول")
            throw e
        }
    }

    private fun registerClient(
        prefs: SharedPreferences,
        serverId: String,
        endpoint: String,
        redirects: List<String>,
        scopes: List<String>
    ): String {
        val body = JSONObject()
            .put("client_name", "LionAI")
            .put("redirect_uris", org.json.JSONArray().also { arr -> redirects.forEach { arr.put(it) } })
            .put("grant_types", org.json.JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", org.json.JSONArray().put("code"))
            .put("token_endpoint_auth_method", "none")
        if (scopes.isNotEmpty()) body.put("scope", scopes.joinToString(" "))
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "LionAI")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val text = if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw McpAuthRequiredException("فشل التسجيل الديناميكي للعميل (HTTP ${conn.responseCode}): ${err.take(300)}")
            }
            val json = runCatching { JSONObject(text) }.getOrNull()
                ?: throw McpAuthRequiredException("رد غير صالح من نقطة تسجيل العميل")
            val clientId = json.optString("client_id").ifBlank {
                throw McpAuthRequiredException("لم يُعَد client_id من نقطة تسجيل العميل")
            }
            prefs.edit()
                .putString(clientIdKey(serverId), clientId)
                .putString(clientSecretKey(serverId), json.optString("client_secret"))
                .putString(redirectsKey(serverId), redirects.joinToString(" "))
                .apply()
            return clientId
        } finally {
            conn.disconnect()
        }
    }

    // ───────────── المتصفح وإعادة التوجيه المحلية ─────────────

    private fun openBrowser(context: Context, url: String): Boolean {
        val latch = CountDownLatch(1)
        var opened = false
        Handler(Looper.getMainLooper()).post {
            opened = runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            latch.countDown()
        }
        latch.await(5, TimeUnit.SECONDS)
        return opened
    }

    private fun bindLoopback(): ServerSocket {
        var lastError: Exception? = null
        for (port in PREFERRED_PORTS) {
            try {
                return ServerSocket(port, 1, InetAddress.getByName(REDIRECT_HOST)).apply { soTimeout = 5_000 }
            } catch (e: Exception) {
                lastError = e
            }
        }
        // المنافذ المفضلة مشغولة: منفذ عابر (RFC 8252 يسمح بتغيير منفذ loopback بين الجولات).
        return ServerSocket(0, 1, InetAddress.getByName(REDIRECT_HOST)).apply { soTimeout = 5_000 }
    }

    private fun awaitCode(server: ServerSocket, expectedState: String, serverName: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val socket = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                continue
            }
            socket.use { client ->
                client.soTimeout = 8_000
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine().orEmpty()
                val target = requestLine.split(' ').getOrNull(1).orEmpty()
                if (target.contains("favicon")) {
                    respond(client, 404, "text/plain; charset=utf-8", "not found")
                    return@use
                }
                val params = parseQuery(target.substringAfter('?', ""))
                val stateBack = params["state"].orEmpty()
                val error = params["error"]
                val code = params["code"]
                if (stateBack.isBlank() && code.isNullOrBlank() && error.isNullOrBlank()) {
                    respond(client, 404, "text/plain; charset=utf-8", "waiting for oauth callback")
                    return@use
                }
                if (stateBack != expectedState) {
                    respond(client, 400, "text/html; charset=utf-8", page("فشل التحقق", "رمز الحماية (state) غير مطابق. أغلق الصفحة وأعد المحاولة."))
                    throw McpAuthRequiredException("state غير مطابق؛ أُلغيت محاولة تسجيل الدخول إلى $serverName")
                }
                if (!error.isNullOrBlank()) {
                    val description = params["error_description"].orEmpty()
                    val friendly = "رفض تفويض $serverName ($error)${description.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""}"
                    respond(client, 400, "text/html; charset=utf-8", page("تعذّر تسجيل الدخول", friendly))
                    throw McpAuthRequiredException(friendly)
                }
                if (!code.isNullOrBlank()) {
                    respond(client, 200, "text/html; charset=utf-8", page("تم ربط Lion AI", "تم تسجيل الدخول إلى $serverName بنجاح. يمكنك العودة إلى التطبيق."))
                    return code
                }
                respond(client, 400, "text/html; charset=utf-8", page("طلب غير صالح", "لم يصل رمز التفويض."))
            }
        }
        throw McpAuthRequiredException("انتهت مهلة تسجيل الدخول OAuth إلى $serverName (3 دقائق). أعد «فحص» ثم أكمل في المتصفح.")
    }

    private fun parseQuery(query: String): Map<String, String> =
        if (query.isBlank()) emptyMap()
        else query.split('&').mapNotNull { part ->
            val key = part.substringBefore('=', "").trim()
            if (key.isBlank()) null else key to Uri.decode(part.substringAfter('=', ""))
        }.toMap()

    private fun respond(client: java.net.Socket, status: Int, type: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Bad Request"}\r\n" +
            "Content-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        client.getOutputStream().use { out ->
            out.write(head.toByteArray(Charsets.US_ASCII))
            out.write(bytes)
            out.flush()
        }
    }

    private fun page(title: String, message: String): String =
        "<!doctype html><html lang=\"ar\" dir=\"rtl\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>${escape(title)}</title></head>" +
            "<body style=\"font-family:system-ui;background:#0d0d0d;color:#eee;display:flex;align-items:center;justify-content:center;height:100vh;margin:0\">" +
            "<div style=\"text-align:center;padding:24px\"><div style=\"font-size:48px\">🦁</div>" +
            "<h2 style=\"color:#ffb800\">${escape(title)}</h2><p>${escape(message)}</p></div></body></html>"

    private fun escape(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    // ───────────── مساعدات HTTP/ترميز ─────────────

    private fun postForm(serverUrl: String, tokenEndpoint: String, body: String): JSONObject {
        val endpoint = tokenEndpoint.ifBlank { throw McpAuthRequiredException("نقطة تبديل التوكن غير معروفة ($serverUrl)") }
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "LionAI")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val text = try {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: Exception) {
                conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            }
            if (conn.responseCode !in 200..299) {
                val detail = runCatching {
                    val json = JSONObject(text)
                    (json.optString("error").ifBlank { "خطأ" }) +
                        json.optString("error_description").takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
                }.getOrDefault(text.take(300))
                throw McpAuthRequiredException("فشل تبديل توكن OAuth (HTTP ${conn.responseCode}): $detail")
            }
            return runCatching { JSONObject(text.trim()) }.getOrElse {
                throw McpAuthRequiredException("رد غير صالح من نقطة التوكن: ${text.take(200)}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun random(bytes: Int): String {
        val data = ByteArray(bytes)
        SecureRandom().nextBytes(data)
        return base64Url(data)
    }

    private fun base64Url(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }
}
