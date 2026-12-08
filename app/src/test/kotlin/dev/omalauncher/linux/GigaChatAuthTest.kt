package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URL
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class GigaChatAuthTest {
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

    private class MiniServer(
        private val responder: (method: String, path: String, headers: Map<String, String>) -> Triple<Int, String, String>,
    ) : AutoCloseable {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val seen = CopyOnWriteArrayList<Triple<String, String, Map<String, String>>>()
        val baseUrl = "http://127.0.0.1:${server.localPort}"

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
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                        val reqLine = reader.readLine() ?: return@use
                        val parts = reqLine.split(' ')
                        val headers = LinkedHashMap<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val idx = line.indexOf(':')
                            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                        seen += Triple(parts[0], parts[1], headers)
                        val (code, ct, body) = responder(parts[0], parts[1], headers)
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        val out = s.getOutputStream()
                        out.write(
                            (
                                "HTTP/1.1 $code OK\r\n" +
                                    "Content-Type: $ct\r\n" +
                                    "Content-Length: ${bytes.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                            ).toByteArray(Charsets.US_ASCII),
                        )
                        out.write(bytes)
                        out.flush()
                    }
                }
            }

        override fun close() {
            runCatching { server.close() }
            worker.join(2_000)
        }
    }

    @Test
    fun cachesTokenRefreshesNearExpiryAndOnInvalidate() {
        val clock = AtomicLong(1_700_000_000_000L)
        var issuedCount = 0
        MiniServer { method, path, headers ->
            assertEquals("POST", method)
            assertEquals("/v1/token", path)
            assertEquals(GigaChatTokenManager.USER_AGENT, headers["user-agent"])
            val expectedBasic = "Basic " + Base64.getEncoder().encodeToString("user1:pass1".toByteArray())
            assertEquals(expectedBasic, headers["authorization"])
            issuedCount++
            val expSec = (clock.get() / 1000L) + 3600L
            Triple(200, "application/json", """{"tok":"jwt-$issuedCount","exp":$expSec}""")
        }.use { srv ->
            val manager =
                GigaChatTokenManager(
                    hostProvider = { srv.baseUrl },
                    credentialsProvider = { GigaChatCredentials("user1", "pass1") },
                    transport = plainTransport,
                    nowMs = clock::get,
                )

            assertEquals("jwt-1", manager.getToken())
            assertEquals("jwt-1", manager.getToken())
            assertEquals(1, issuedCount)

            clock.addAndGet(56 * 60 * 1000L)
            assertEquals("jwt-2", manager.getToken())
            assertEquals(2, issuedCount)

            manager.invalidate()
            assertEquals("jwt-3", manager.getToken())
            assertEquals(3, issuedCount)
        }
    }

    @Test
    fun classifiesWafHtmlAndAuthRejectionWithoutLeakingPassword() {
        MiniServer { _, _, _ ->
            Triple(403, "text/html", "<!DOCTYPE html><html><body>Forbidden</body></html>")
        }.use { srv ->
            val manager =
                GigaChatTokenManager(
                    hostProvider = { srv.baseUrl },
                    credentialsProvider = { GigaChatCredentials("secret_login", "ultra_secret_pw") },
                    transport = plainTransport,
                )
            try {
                manager.getToken()
                fail("expected GigaChatException")
            } catch (e: GigaChatException) {
                assertEquals(403, e.httpCode)
                assertTrue(e.message.orEmpty().contains("HTML"))
                assertFalse(e.message.orEmpty().contains("ultra_secret_pw"))
            }
        }

        MiniServer { _, _, _ ->
            Triple(401, "application/json", """{"message":"invalid credentials"}""")
        }.use { srv ->
            val manager =
                GigaChatTokenManager(
                    hostProvider = { srv.baseUrl },
                    credentialsProvider = { GigaChatCredentials("secret_login", "ultra_secret_pw") },
                    transport = plainTransport,
                )
            try {
                manager.getToken()
                fail("expected GigaChatException")
            } catch (e: GigaChatException) {
                assertEquals(401, e.httpCode)
                assertTrue(e.message.orEmpty().contains("rejected"))
                assertFalse(e.message.orEmpty().contains("ultra_secret_pw"))
            }
        }
    }

    @Test
    fun verifyChecksTokenAndFiltersGigaChat4Models() {
        MiniServer { method, path, headers ->
            when {
                method == "POST" && path == "/v1/token" ->
                    Triple(200, "application/json", """{"tok":"jwt-ok","exp":2000000000}""")
                method == "GET" && path == "/v1/models" -> {
                    assertEquals("Bearer jwt-ok", headers["authorization"])
                    Triple(
                        200,
                        "application/json",
                        """{"data":[{"id":"GigaChat-4-708B-A41B"},{"id":"GigaChat-4-37B-A4B"},{"id":"GigaChat-3.5-432B-A28B"}]}""",
                    )
                }
                else -> Triple(404, "application/json", "{}")
            }
        }.use { srv ->
            val manager =
                GigaChatTokenManager(
                    hostProvider = { srv.baseUrl },
                    credentialsProvider = { null },
                    transport = plainTransport,
                )
            val result = manager.verify(srv.baseUrl, GigaChatCredentials("u", "p"))
            assertTrue(result.ok)
            assertEquals(3, result.modelsCount)
            assertEquals(listOf("GigaChat-4-708B-A41B", "GigaChat-4-37B-A4B"), result.gigaChat4Models)
        }
    }

    @Test
    fun loadsBundledRussianTrustedRootCertificate() {
        val certFile = File("src/main/res/raw/russian_trusted_root.crt")
        assertTrue(certFile.isFile)
        val factory = GigaChatTls.socketFactory(certFile.readBytes())
        assertNotNull(factory)
    }
}
