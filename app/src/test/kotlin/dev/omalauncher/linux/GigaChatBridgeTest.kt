package dev.omalauncher.linux

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class GigaChatBridgeTest {
    private val plainTransport =
        object : GigaChatHttpTransport {
            override fun open(
                url: String,
                connectTimeoutMs: Int,
                readTimeoutMs: Int,
            ): HttpURLConnection =
                (URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    useCaches = false
                }
        }

    private class FakeUpstream(
        private val handler: (method: String, path: String, headers: Map<String, String>, body: String) -> Triple<Int, String, String>,
    ) : AutoCloseable {
        val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val requests = CopyOnWriteArrayList<Pair<String, String>>()

        private val worker =
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val sock =
                        try {
                            server.accept()
                        } catch (_: Exception) {
                            break
                        }
                    sock.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val reqLine = readLine(input) ?: return@use
                        val parts = reqLine.split(' ')
                        val headers = LinkedHashMap<String, String>()
                        while (true) {
                            val line = readLine(input) ?: break
                            if (line.isEmpty()) break
                            val idx = line.indexOf(':')
                            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                        val len = headers["content-length"]?.toIntOrNull() ?: 0
                        val bodyBytes = ByteArray(len)
                        var off = 0
                        while (off < len) {
                            val n = input.read(bodyBytes, off, len - off)
                            if (n < 0) break
                            off += n
                        }
                        val bodyStr = String(bodyBytes, Charsets.UTF_8)
                        requests += parts[1] to bodyStr
                        val (code, ct, respBody) = handler(parts[0], parts[1], headers, bodyStr)
                        val outBytes = respBody.toByteArray(Charsets.UTF_8)
                        val out = s.getOutputStream()
                        out.write(
                            (
                                "HTTP/1.1 $code Status\r\n" +
                                    "Content-Type: $ct\r\n" +
                                    "Content-Length: ${outBytes.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                            ).toByteArray(Charsets.US_ASCII),
                        )
                        out.write(outBytes)
                        out.flush()
                    }
                }
            }

        private fun readLine(input: BufferedInputStream): String? {
            val out = ByteArrayOutputStream()
            var seen = false
            while (true) {
                val b = input.read()
                if (b < 0) return if (seen) out.toString("ISO-8859-1") else null
                seen = true
                if (b == '\n'.code) break
                if (b != '\r'.code) out.write(b)
            }
            return out.toString("ISO-8859-1")
        }

        override fun close() {
            runCatching { server.close() }
            worker.join(2_000)
        }
    }

    @Test
    fun rejectsMissingOrInvalidLocalToken() {
        FakeUpstream { _, _, _, _ -> Triple(200, "application/json", "{}") }.use { upstream ->
            val tokenManager =
                GigaChatTokenManager(
                    hostProvider = { upstream.baseUrl },
                    credentialsProvider = { GigaChatCredentials("u", "p") },
                    transport = plainTransport,
                )
            val bridge = GigaChatBridge({ upstream.baseUrl }, tokenManager, plainTransport)
            assertTrue(bridge.start())
            try {
                val conn = URL("${bridge.baseUrl}/models").openConnection(Proxy.NO_PROXY) as HttpURLConnection
                assertEquals(401, conn.responseCode)
                val err = conn.errorStream.bufferedReader().readText()
                assertTrue(JSONObject(err).has("error"))
                assertTrue(upstream.requests.isEmpty())
            } finally {
                bridge.stop()
            }
        }
    }

    @Test
    fun servesModelsStreamsSseRewritesReasoningNoneAndRetries401() {
        val tokenCounter = AtomicInteger(0)
        val chatCounter = AtomicInteger(0)
        FakeUpstream { method, path, headers, body ->
            when {
                method == "POST" && path == "/v1/token" -> {
                    val n = tokenCounter.incrementAndGet()
                    Triple(200, "application/json", """{"tok":"tok-$n","exp":2000000000}""")
                }
                method == "POST" && path == "/openai/v1/chat/completions" -> {
                    val attempt = chatCounter.incrementAndGet()
                    if (attempt == 1) {
                        assertEquals("Bearer tok-1", headers["authorization"])
                        Triple(401, "application/json", """{"message":"expired"}""")
                    } else {
                        assertEquals("Bearer tok-2", headers["authorization"])
                        assertEquals(GigaChatTokenManager.USER_AGENT, headers["user-agent"])
                        val parsed = JSONObject(body)
                        assertEquals("off", parsed.getString("reasoning_effort"))
                        val sse =
                            "data: {\"id\":\"1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"OK\"}}]}\n\n" +
                                "data: [DONE]\n\n"
                        Triple(200, "text/event-stream", sse)
                    }
                }
                else -> Triple(404, "application/json", "{}")
            }
        }.use { upstream ->
            val tokenManager =
                GigaChatTokenManager(
                    hostProvider = { upstream.baseUrl },
                    credentialsProvider = { GigaChatCredentials("u", "p") },
                    transport = plainTransport,
                )
            val bridge = GigaChatBridge({ upstream.baseUrl }, tokenManager, plainTransport)
            assertTrue(bridge.start())
            try {
                val modelsConn = URL("${bridge.baseUrl}/models").openConnection(Proxy.NO_PROXY) as HttpURLConnection
                modelsConn.setRequestProperty("Authorization", "Bearer ${bridge.localToken}")
                assertEquals(200, modelsConn.responseCode)
                val modelsJson = JSONObject(modelsConn.inputStream.bufferedReader().readText())
                val ids = (0 until modelsJson.getJSONArray("data").length()).map { modelsJson.getJSONArray("data").getJSONObject(it).getString("id") }
                assertTrue(GigaChatCatalog.DEFAULT_MODEL in ids)
                assertTrue(GigaChatCatalog.SMALL_MODEL in ids)

                val chatPayload = """{"model":"GigaChat-4-708B-A41B","reasoning_effort":"none","stream":true,"messages":[{"role":"user","content":"hi"}]}"""
                val rawResponse = sendChunkedPost("127.0.0.1", bridge.port, "/v1/chat/completions", bridge.localToken!!, chatPayload)
                assertTrue(rawResponse.startsWith("HTTP/1.1 200 OK"))
                assertTrue(rawResponse.contains("text/event-stream"))
                assertTrue(rawResponse.contains("\"content\":\"OK\""))
                assertTrue(rawResponse.contains("data: [DONE]"))
                assertEquals(2, tokenCounter.get())
                assertEquals(2, chatCounter.get())
            } finally {
                bridge.stop()
                assertFalse(bridge.isRunning)
                assertTrue(bridge.env.isEmpty())
            }
        }
    }

    @Test
    fun wrapsNonJsonUpstreamErrorIntoOpenAiJson() {
        FakeUpstream { _, path, _, _ ->
            if (path == "/v1/token") {
                Triple(200, "application/json", """{"tok":"tok-1","exp":2000000000}""")
            } else {
                Triple(403, "text/html", "<html>blocked</html>")
            }
        }.use { upstream ->
            val tokenManager =
                GigaChatTokenManager(
                    hostProvider = { upstream.baseUrl },
                    credentialsProvider = { GigaChatCredentials("u", "p") },
                    transport = plainTransport,
                )
            val bridge = GigaChatBridge({ upstream.baseUrl }, tokenManager, plainTransport)
            assertTrue(bridge.start())
            try {
                val conn = URL("${bridge.baseUrl}/chat/completions").openConnection(Proxy.NO_PROXY) as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Authorization", "Bearer ${bridge.localToken}")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write("""{"model":"GigaChat-4-708B-A41B","messages":[]}""".toByteArray()) }
                assertEquals(403, conn.responseCode)
                val err = JSONObject(conn.errorStream.bufferedReader().readText())
                assertTrue(err.getJSONObject("error").getString("message").contains("HTML"))
            } finally {
                bridge.stop()
            }
        }
    }

    private fun sendChunkedPost(
        host: String,
        port: Int,
        path: String,
        token: String,
        body: String,
    ): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val half = bytes.size / 2
        Socket(host, port).use { s ->
            val out = s.getOutputStream()
            val req =
                "POST $path HTTP/1.1\r\n" +
                    "Host: $host:$port\r\n" +
                    "Authorization: Bearer $token\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Transfer-Encoding: chunked\r\n" +
                    "Connection: close\r\n\r\n"
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.write("${half.toString(16)}\r\n".toByteArray(Charsets.US_ASCII))
            out.write(bytes, 0, half)
            out.write("\r\n".toByteArray(Charsets.US_ASCII))
            val rest = bytes.size - half
            out.write("${rest.toString(16)}\r\n".toByteArray(Charsets.US_ASCII))
            out.write(bytes, half, rest)
            out.write("\r\n0\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            return s.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        }
    }
}
