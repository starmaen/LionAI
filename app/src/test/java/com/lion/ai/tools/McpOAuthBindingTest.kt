package com.lion.ai.tools

import com.lion.ai.FakePrefs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * انحدار «المصادقة تنجح ثم الفحص يفشل بـ 401»:
 * `tools/list` كان يخرج بلا ترويسة Authorization لأن prefs لم تُمرَّر إلى rpc،
 * فينجح initialize بتوكن OAuth ثم يفشل tools/list ويبدو أن الخادم يطلب المصادقة من جديد.
 *
 * خادم HTTP صغير فوق ServerSocket (كبقية اختبارات المشروع) بلا اعتماد على com.sun.*.
 */
class McpOAuthBindingTest {
    private class Seen(val method: String, val auth: String?)

    private class FakeMcp : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val seen = CopyOnWriteArrayList<Seen>()
        val url = "http://127.0.0.1:${socket.localPort}/mcp"

        init {
            Thread {
                while (!socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    Thread { runCatching { handle(client) } }.apply { isDaemon = true; start() }
                }
            }.apply { isDaemon = true; start() }
        }

        private fun readLine(input: BufferedInputStream): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) sb.append(b.toChar())
            }
            return sb.toString()
        }

        private fun handle(client: Socket) {
            client.use { s ->
                val input = BufferedInputStream(s.getInputStream())
                readLine(input) // سطر الطلب
                var length = 0
                var auth: String? = null
                while (true) {
                    val line = readLine(input)
                    if (line.isEmpty()) break
                    val i = line.indexOf(':')
                    if (i <= 0) continue
                    val key = line.substring(0, i).trim().lowercase()
                    val value = line.substring(i + 1).trim()
                    if (key == "content-length") length = value.toIntOrNull() ?: 0
                    if (key == "authorization") auth = value
                }
                val bodyBytes = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val n = input.read(bodyBytes, offset, length - offset)
                    if (n < 0) break
                    offset += n
                }
                val json = runCatching { JSONObject(String(bodyBytes, Charsets.UTF_8)) }.getOrDefault(JSONObject())
                val method = json.optString("method")
                seen.add(Seen(method, auth))
                val out = s.getOutputStream()
                if (auth != "Bearer good-token") {
                    out.write(
                        ("HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Bearer realm=\"mcp\"\r\n" +
                            "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                } else if (!json.has("id")) {
                    out.write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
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
                    val body = JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", json.get("id"))
                        .put("result", result)
                        .toString()
                        .toByteArray(Charsets.UTF_8)
                    out.write(
                        ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    out.write(body)
                }
                out.flush()
            }
        }

        override fun close() {
            runCatching { socket.close() }
        }
    }

    private fun prefsWithToken(id: String): FakePrefs {
        val prefs = FakePrefs()
        prefs.edit()
            .putString("mcp_oauth_${id}_access", "good-token")
            .putLong("mcp_oauth_${id}_expires", System.currentTimeMillis() + 3_600_000L)
            .apply()
        return prefs
    }

    @Test
    fun toolsListCarriesSavedOAuthBearer() {
        val id = "oauth_bind_test"
        val prefs = prefsWithToken(id)
        FakeMcp().use { fake ->
            try {
                McpClient.addServer(prefs, McpServer(id, "Test", fake.url))

                val tools = McpClient.listTools(prefs, id)

                assertEquals(1, tools.length())
                val listCalls = fake.seen.filter { it.method == "tools/list" }
                assertTrue("tools/list لم يصل الخادم", listCalls.isNotEmpty())
                assertTrue(
                    "tools/list خرج بلا توكن OAuth المحفوظ",
                    listCalls.all { it.auth == "Bearer good-token" }
                )
                assertTrue(McpLink.lastLinkLine(id).orEmpty().startsWith("✅"))
            } finally {
                McpClient.removeServer(prefs, id)
            }
        }
    }

    @Test
    fun pingSucceedsAfterOAuthTokenIsStored() {
        val id = "oauth_ping_test"
        val prefs = prefsWithToken(id)
        FakeMcp().use { fake ->
            try {
                McpClient.addServer(prefs, McpServer(id, "Test", fake.url))

                val message = McpClient.ping(prefs, id)

                assertTrue(message, message.startsWith("✅"))
                assertTrue(message.contains("1 أداة"))
            } finally {
                McpClient.removeServer(prefs, id)
            }
        }
    }
}
