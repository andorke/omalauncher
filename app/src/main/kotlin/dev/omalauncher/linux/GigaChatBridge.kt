package dev.omalauncher.linux

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class GigaChatBridge(
    private val hostProvider: () -> String,
    private val tokenManager: GigaChatTokenManager,
    private val transport: GigaChatHttpTransport,
    private val modelsProvider: () -> List<GigaChatModelSpec> = { GigaChatCatalog.MODELS },
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
) {
    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null

    @Volatile var port: Int = 0
        private set

    @Volatile var localToken: String? = null
        private set

    val isRunning: Boolean get() = port > 0 && localToken != null

    val baseUrl: String? get() = if (port > 0) "http://127.0.0.1:$port/v1" else null

    val env: List<String>
        get() {
            val url = baseUrl ?: return emptyList()
            val tok = localToken ?: return emptyList()
            return listOf(
                "${OpenCodeConfigSync.ENV_URL}=$url",
                "${OpenCodeConfigSync.ENV_TOKEN}=$tok",
            )
        }

    fun start(): Boolean {
        synchronized(lock) {
            if (isRunning) return true
            val ss =
                runCatching { ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) }
                    .onFailure { Log.w(TAG, "cannot bind loopback bridge", it) }
                    .getOrNull() ?: return false
            val token = generateLocalToken()
            val pool =
                Executors.newCachedThreadPool { r ->
                    Thread(r, "gigachat-bridge").apply { isDaemon = true }
                }
            serverSocket = ss
            executor = pool
            port = ss.localPort
            localToken = token
            pool.execute { acceptLoop(ss, pool, token) }
            return true
        }
    }

    fun stop() {
        val ss: ServerSocket?
        val pool: ExecutorService?
        synchronized(lock) {
            ss = serverSocket
            pool = executor
            serverSocket = null
            executor = null
            port = 0
            localToken = null
        }
        runCatching { ss?.close() }
        runCatching { pool?.shutdownNow() }
    }

    private fun acceptLoop(
        ss: ServerSocket,
        pool: ExecutorService,
        expectedToken: String,
    ) {
        while (!ss.isClosed) {
            val socket =
                try {
                    ss.accept()
                } catch (_: IOException) {
                    break
                }
            runCatching {
                pool.execute { handleClient(socket, expectedToken) }
            }.onFailure {
                runCatching { socket.close() }
            }
        }
    }

    private fun handleClient(
        socket: Socket,
        expectedToken: String,
    ) {
        socket.use { s ->
            s.soTimeout = CLIENT_TIMEOUT_MS
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            val req =
                try {
                    readHttpRequest(input) ?: return
                } catch (e: HttpParseException) {
                    writeJsonError(out, e.code, e.message ?: "bad request", "invalid_request_error")
                    return
                } catch (_: IOException) {
                    return
                }

            if (!authorized(req.headers["authorization"], expectedToken)) {
                writeJsonError(out, 401, "Unauthorized local bridge request", "authentication_error")
                return
            }

            val path = req.target.substringBefore('?')
            when {
                req.method == "GET" && (path == "/v1/models" || path == "/models") -> handleModels(out)
                req.method == "POST" && (path == "/v1/chat/completions" || path == "/chat/completions") -> handleChatCompletions(req, out)
                else -> writeJsonError(out, 404, "Unsupported endpoint: ${req.method} $path", "not_found_error")
            }
        }
    }

    private fun handleModels(out: OutputStream) {
        val data = JSONArray()
        for (model in modelsProvider()) {
            data.put(
                JSONObject()
                    .put("id", model.id)
                    .put("object", "model")
                    .put("owned_by", "salutedevices"),
            )
        }
        val body = JSONObject().put("object", "list").put("data", data).toString().toByteArray(Charsets.UTF_8)
        writeBytesResponse(out, 200, "application/json; charset=utf-8", body)
    }

    private fun handleChatCompletions(
        req: HttpRequest,
        out: OutputStream,
    ) {
        val payload = normalizeChatRequest(req.body)
        val accept = req.headers["accept"] ?: "*/*"
        val host = hostProvider().trimEnd('/')
        val upstreamUrl = "$host/openai/v1/chat/completions"

        var attempt = 0
        while (attempt < 2) {
            attempt++
            val jwt =
                try {
                    tokenManager.getToken()
                } catch (e: GigaChatException) {
                    val status = if (e.httpCode == 401 || e.httpCode == 403) 401 else 502
                    writeJsonError(out, status, e.message ?: "GigaChat auth error", "gigachat_auth_error")
                    return
                }

            val conn =
                try {
                    openUpstreamChat(upstreamUrl, jwt, accept, payload)
                } catch (e: IOException) {
                    writeJsonError(out, 502, "Cannot reach GigaChat: ${e.message}", "gigachat_upstream_error")
                    return
                }

            try {
                val status = conn.responseCode
                if (status == 401 && attempt == 1) {
                    tokenManager.invalidate()
                    continue
                }
                val contentType = conn.contentType ?: "application/json"
                if (status in 200..299 && contentType.contains("text/event-stream", ignoreCase = true)) {
                    streamChunkedSse(conn.inputStream, out)
                } else if (status in 200..299) {
                    val body = conn.inputStream.use { it.readBytes() }
                    writeBytesResponse(out, status, contentType, body)
                } else {
                    val errBytes = (conn.errorStream ?: runCatching { conn.inputStream }.getOrNull())?.use { it.readBytes() } ?: ByteArray(0)
                    forwardUpstreamError(out, status, errBytes)
                }
                return
            } catch (e: IOException) {
                runCatching { writeJsonError(out, 502, "GigaChat stream failed: ${e.message}", "gigachat_upstream_error") }
                return
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun openUpstreamChat(
        url: String,
        jwt: String,
        accept: String,
        payload: ByteArray,
    ): HttpURLConnection {
        val conn = transport.open(url, connectTimeoutMs, readTimeoutMs)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(payload.size)
        conn.setRequestProperty("Authorization", "Bearer $jwt")
        conn.setRequestProperty("User-Agent", GigaChatTokenManager.USER_AGENT)
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", accept)
        conn.setRequestProperty("Accept-Encoding", "identity")
        conn.outputStream.use { it.write(payload) }
        return conn
    }

    private fun streamChunkedSse(
        upstream: InputStream,
        out: OutputStream,
    ) {
        val head =
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream; charset=utf-8\r\n" +
                "Cache-Control: no-cache\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.flush()
        val buf = ByteArray(4096)
        upstream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                out.write("${n.toString(16)}\r\n".toByteArray(Charsets.US_ASCII))
                out.write(buf, 0, n)
                out.write(CRLF)
                out.flush()
            }
        }
        out.write(CHUNK_END)
        out.flush()
    }

    private fun forwardUpstreamError(
        out: OutputStream,
        status: Int,
        errBytes: ByteArray,
    ) {
        val text = String(errBytes, Charsets.UTF_8).trim()
        if (text.startsWith("{")) {
            writeBytesResponse(out, status, "application/json; charset=utf-8", errBytes)
        } else {
            val isHtml = text.startsWith("<!DOCTYPE", ignoreCase = true) || text.startsWith("<html", ignoreCase = true)
            val msg =
                if (isHtml) {
                    "GigaChat gateway blocked request (HTTP $status HTML); check network/VPN"
                } else {
                    "GigaChat upstream HTTP $status${if (text.isNotEmpty()) ": ${text.take(200)}" else ""}"
                }
            writeJsonError(out, status, msg, "gigachat_upstream_error")
        }
    }

    private fun writeJsonError(
        out: OutputStream,
        status: Int,
        message: String,
        type: String,
    ) {
        val body =
            JSONObject()
                .put("error", JSONObject().put("message", message).put("type", type))
                .toString()
                .toByteArray(Charsets.UTF_8)
        writeBytesResponse(out, status, "application/json; charset=utf-8", body)
    }

    private fun writeBytesResponse(
        out: OutputStream,
        status: Int,
        contentType: String,
        body: ByteArray,
    ) {
        val head =
            "HTTP/1.1 $status ${reasonPhrase(status)}\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun authorized(
        header: String?,
        expectedToken: String,
    ): Boolean {
        val value = header?.trim() ?: return false
        if (!value.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = value.substring(7).trim()
        return MessageDigest.isEqual(
            provided.toByteArray(Charsets.UTF_8),
            expectedToken.toByteArray(Charsets.UTF_8),
        )
    }

    private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
        val requestLine = readAsciiLine(input) ?: return null
        if (requestLine.isEmpty()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) throw HttpParseException(400, "Malformed request line")
        val method = parts[0].uppercase()
        val target = parts[1]
        val headers = LinkedHashMap<String, String>()
        var headerBytes = requestLine.length
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES) throw HttpParseException(431, "Headers too large")
            val sep = line.indexOf(':')
            if (sep > 0) {
                headers[line.substring(0, sep).trim().lowercase()] = line.substring(sep + 1).trim()
            }
        }
        val transferEncoding = headers["transfer-encoding"]?.lowercase().orEmpty()
        val body =
            when {
                "chunked" in transferEncoding -> readChunkedBody(input)
                headers.containsKey("content-length") -> {
                    val len = headers["content-length"]?.toIntOrNull() ?: throw HttpParseException(400, "Invalid Content-Length")
                    if (len < 0 || len > MAX_BODY_BYTES) throw HttpParseException(413, "Request body too large")
                    readExact(input, len)
                }
                else -> ByteArray(0)
            }
        return HttpRequest(method, target, headers, body)
    }

    private fun readChunkedBody(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: throw HttpParseException(400, "Unexpected EOF in chunked body")
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: throw HttpParseException(400, "Invalid chunk size")
            if (size == 0) {
                while (true) {
                    val trailer = readAsciiLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (out.size() + size > MAX_BODY_BYTES) throw HttpParseException(413, "Request body too large")
            out.write(readExact(input, size))
            readAsciiLine(input)
        }
        return out.toByteArray()
    }

    private fun readExact(
        input: InputStream,
        length: Int,
    ): ByteArray {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(buf, offset, length - offset)
            if (n < 0) throw HttpParseException(400, "Truncated request body")
            offset += n
        }
        return buf
    }

    private fun readAsciiLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var seen = false
        while (true) {
            val b = input.read()
            if (b < 0) return if (seen) out.toString("ISO-8859-1") else null
            seen = true
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
            if (out.size() > MAX_HEADER_BYTES) throw HttpParseException(431, "Header line too long")
        }
        return out.toString("ISO-8859-1")
    }

    private data class HttpRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    private class HttpParseException(
        val code: Int,
        message: String,
    ) : IOException(message)

    companion object {
        private const val TAG = "gigachat-bridge"
        private const val DEFAULT_CONNECT_TIMEOUT_MS = 20_000
        private const val DEFAULT_READ_TIMEOUT_MS = 180_000
        private const val CLIENT_TIMEOUT_MS = 180_000
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_BODY_BYTES = 16 * 1024 * 1024
        private val CRLF = "\r\n".toByteArray(Charsets.US_ASCII)
        private val CHUNK_END = "0\r\n\r\n".toByteArray(Charsets.US_ASCII)

        fun normalizeChatRequest(body: ByteArray): ByteArray {
            if (body.isEmpty()) return body
            return runCatching {
                val obj = JSONObject(String(body, Charsets.UTF_8))
                if (obj.optString("reasoning_effort").equals("none", ignoreCase = true)) {
                    obj.put("reasoning_effort", "off")
                    obj.toString().toByteArray(Charsets.UTF_8)
                } else {
                    body
                }
            }.getOrDefault(body)
        }

        private fun generateLocalToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        private fun reasonPhrase(status: Int): String =
            when (status) {
                200 -> "OK"
                400 -> "Bad Request"
                401 -> "Unauthorized"
                403 -> "Forbidden"
                404 -> "Not Found"
                413 -> "Payload Too Large"
                422 -> "Unprocessable Entity"
                429 -> "Too Many Requests"
                431 -> "Request Header Fields Too Large"
                500 -> "Internal Server Error"
                502 -> "Bad Gateway"
                503 -> "Service Unavailable"
                else -> "Error"
            }
    }
}
