package com.lion.ai.tools

import com.lion.ai.FakePrefs
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * انحدار «المصادقة تنجح ثم الفحص يفشل بـ 401»:
 * `tools/list` كان يخرج بلا ترويسة Authorization لأن prefs لم تُمرَّر إلى rpc،
 * فينجح initialize بتوكن OAuth ثم يفشل tools/list ويبدو أن الخادم يطلب المصادقة من جديد.
 */
class McpOAuthBindingTest {
    private class Seen(val method: String, val auth: String?)

    private fun startServer(seen: MutableList<Seen>): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val json = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
            val method = json.optString("method")
            val auth = ex.requestHeaders.getFirst("Authorization")
            seen.add(Seen(method, auth))
            if (auth != "Bearer good-token") {
                ex.responseHeaders.add("WWW-Authenticate", "Bearer realm=\"mcp\"")
                ex.sendResponseHeaders(401, -1)
            } else if (!json.has("id")) {
                ex.sendResponseHeaders(202, -1)
            } else {
                val result = when (method) {
                    "initialize" -> JSONObject()
                        .put("protocolVersion", "2025-06-18")
                        .put("capabilities", JSONObject())
                    "tools/list" -> JSONObject().put(
                        "tools",
                        JSONArray().put(
                            JSONObject()
                                .put("name", "get_thing")
                                .put("description", "demo")
                                .put("inputSchema", JSONObject().put("type", "object"))
                        )
                    )
                    else -> JSONObject()
                }
                val bytes = JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", json.get("id"))
                    .put("result", result)
                    .toString()
                    .toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            ex.close()
        }
        server.start()
        return server
    }

    @Test
    fun toolsListCarriesSavedOAuthBearer() {
        val seen = CopyOnWriteArrayList<Seen>()
        val http = startServer(seen)
        val prefs = FakePrefs()
        val id = "oauth_bind_test"
        try {
            prefs.edit()
                .putString("mcp_oauth_${id}_access", "good-token")
                .putLong("mcp_oauth_${id}_expires", System.currentTimeMillis() + 3_600_000L)
                .apply()
            McpClient.addServer(prefs, McpServer(id, "Test", "http://127.0.0.1:${http.address.port}/mcp"))

            val tools = McpClient.listTools(prefs, id)

            assertEquals(1, tools.length())
            val listCalls = seen.filter { it.method == "tools/list" }
            assertTrue("tools/list لم يصل الخادم", listCalls.isNotEmpty())
            assertTrue(
                "tools/list خرج بلا توكن OAuth المحفوظ",
                listCalls.all { it.auth == "Bearer good-token" }
            )
            assertTrue(McpLink.lastLinkLine(id).orEmpty().startsWith("✅"))
        } finally {
            McpClient.removeServer(prefs, id)
            http.stop(0)
        }
    }

    @Test
    fun pingSucceedsAfterOAuthTokenIsStored() {
        val seen = CopyOnWriteArrayList<Seen>()
        val http = startServer(seen)
        val prefs = FakePrefs()
        val id = "oauth_ping_test"
        try {
            prefs.edit()
                .putString("mcp_oauth_${id}_access", "good-token")
                .putLong("mcp_oauth_${id}_expires", System.currentTimeMillis() + 3_600_000L)
                .apply()
            McpClient.addServer(prefs, McpServer(id, "Test", "http://127.0.0.1:${http.address.port}/mcp"))

            val message = McpClient.ping(prefs, id)

            assertTrue(message, message.startsWith("✅"))
            assertTrue(message.contains("1 أداة"))
        } finally {
            McpClient.removeServer(prefs, id)
            http.stop(0)
        }
    }
}
