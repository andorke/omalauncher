package dev.omalauncher.linux

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class GigaChatException(
    message: String,
    val httpCode: Int = 0,
    cause: Throwable? = null,
) : IOException(message, cause)

data class GigaChatVerifyResult(
    val ok: Boolean,
    val modelsCount: Int = 0,
    val gigaChat4Models: List<String> = emptyList(),
    val error: String? = null,
)

interface GigaChatHttpTransport {
    fun open(
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpURLConnection
}

object GigaChatTls {
    fun socketFactory(extraRootPem: ByteArray?): SSLSocketFactory {
        val systemTm = defaultTrustManager(null)
        val extraTm = extraRootPem?.let(::trustManagerForPem)
        val combined =
            if (extraTm == null) {
                systemTm
            } else {
                CompositeX509TrustManager(listOf(systemTm, extraTm))
            }
        return SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(combined), SecureRandom())
        }.socketFactory
    }

    private fun trustManagerForPem(pem: ByteArray): X509TrustManager {
        val factory = CertificateFactory.getInstance("X.509")
        val certs = factory.generateCertificates(ByteArrayInputStream(pem))
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        certs.forEachIndexed { index, cert -> keyStore.setCertificateEntry("ca-$index", cert) }
        return defaultTrustManager(keyStore)
    }

    private fun defaultTrustManager(keyStore: KeyStore?): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(keyStore)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private class CompositeX509TrustManager(
        private val delegates: List<X509TrustManager>,
    ) : X509TrustManager {
        override fun checkClientTrusted(
            chain: Array<out X509Certificate>,
            authType: String,
        ) = delegates.first().checkClientTrusted(chain, authType)

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>,
            authType: String,
        ) {
            var last: CertificateException? = null
            for (tm in delegates) {
                try {
                    tm.checkServerTrusted(chain, authType)
                    return
                } catch (e: CertificateException) {
                    last = e
                }
            }
            throw last ?: CertificateException("untrusted server certificate")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            delegates.flatMap { it.acceptedIssuers.toList() }.toTypedArray()
    }
}

class DirectGigaChatTransport(
    private val sslSocketFactory: SSLSocketFactory,
) : GigaChatHttpTransport {
    override fun open(
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        val conn = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.useCaches = false
        if (conn is HttpsURLConnection) {
            conn.sslSocketFactory = sslSocketFactory
        }
        return conn
    }
}

class GigaChatTokenManager(
    private val hostProvider: () -> String,
    private val credentialsProvider: () -> GigaChatCredentials?,
    private val transport: GigaChatHttpTransport,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var cachedHost: String? = null
    private var cachedToken: String? = null
    private var expiresAtMs: Long = 0L

    fun getToken(): String {
        val host = hostProvider().trimEnd('/')
        synchronized(lock) {
            val existing = cachedToken
            if (existing != null && cachedHost == host && nowMs() < expiresAtMs - REFRESH_AHEAD_MS) {
                return existing
            }
            val creds =
                credentialsProvider()?.takeIf { it.isValid }
                    ?: throw GigaChatException("GigaChat credentials are not configured", httpCode = 401)
            val issued = fetchToken(host, creds)
            cachedHost = host
            cachedToken = issued.token
            expiresAtMs = issued.expiresAtMs
            return issued.token
        }
    }

    fun invalidate() {
        synchronized(lock) {
            cachedHost = null
            cachedToken = null
            expiresAtMs = 0L
        }
    }

    fun verify(
        host: String,
        credentials: GigaChatCredentials,
    ): GigaChatVerifyResult {
        if (!credentials.isValid) {
            return GigaChatVerifyResult(ok = false, error = "empty login or password")
        }
        val cleanHost = host.trimEnd('/')
        return try {
            val issued = fetchToken(cleanHost, credentials)
            val models = fetchModels(cleanHost, issued.token)
            val g4 = models.filter { it.startsWith("GigaChat-4") }
            GigaChatVerifyResult(ok = true, modelsCount = models.size, gigaChat4Models = g4)
        } catch (e: Exception) {
            GigaChatVerifyResult(ok = false, error = e.message ?: e.javaClass.simpleName)
        }
    }

    private fun fetchToken(
        host: String,
        credentials: GigaChatCredentials,
    ): IssuedToken {
        val basic =
            Base64.getEncoder().encodeToString("${credentials.login}:${credentials.password}".toByteArray(Charsets.UTF_8))
        val conn =
            try {
                transport.open("$host/v1/token", AUTH_CONNECT_TIMEOUT_MS, AUTH_READ_TIMEOUT_MS)
            } catch (e: IOException) {
                throw GigaChatException("Cannot reach GigaChat host: ${e.message}", cause = e)
            }
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(0)
            conn.setRequestProperty("Authorization", "Basic $basic")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "*/*")
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.outputStream.use {}
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) {
                throw classifyHttpError(code, body)
            }
            return parseTokenResponse(body, code)
        } catch (e: GigaChatException) {
            throw e
        } catch (e: IOException) {
            throw GigaChatException("Cannot reach GigaChat host: ${e.message}", cause = e)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchModels(
        host: String,
        token: String,
    ): List<String> {
        val conn = transport.open("$host/v1/models", AUTH_CONNECT_TIMEOUT_MS, AUTH_READ_TIMEOUT_MS)
        try {
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Accept-Encoding", "identity")
            val code = conn.responseCode
            val body = readBody(conn)
            if (code !in 200..299) {
                throw classifyHttpError(code, body)
            }
            val arr = JSONObject(body).optJSONArray("data") ?: return emptyList()
            return List(arr.length()) { i -> arr.optJSONObject(i)?.optString("id").orEmpty() }.filter { it.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseTokenResponse(
        body: String,
        code: Int,
    ): IssuedToken {
        val obj =
            runCatching { JSONObject(body) }.getOrElse {
                throw GigaChatException("GigaChat /v1/token returned non-JSON response (HTTP $code)", httpCode = code)
            }
        val token =
            TOKEN_KEYS.firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.isNotBlank() }
            } ?: throw GigaChatException("GigaChat /v1/token response has no token field", httpCode = code)
        val now = nowMs()
        val exp =
            EXPIRES_AT_KEYS.firstNotNullOfOrNull { key ->
                if (obj.has(key) && !obj.isNull(key)) obj.optLong(key, -1L).takeIf { it > 0L } else null
            }
        val expiresIn =
            EXPIRES_IN_KEYS.firstNotNullOfOrNull { key ->
                if (obj.has(key) && !obj.isNull(key)) obj.optLong(key, -1L).takeIf { it > 0L } else null
            }
        val expiresAt =
            when {
                exp != null -> if (exp > EPOCH_MS_THRESHOLD) exp else exp * 1000L
                expiresIn != null -> now + expiresIn * 1000L
                else -> now + DEFAULT_TTL_MS
            }
        return IssuedToken(token = token, expiresAtMs = expiresAt)
    }

    private fun classifyHttpError(
        code: Int,
        body: String,
    ): GigaChatException {
        val trimmed = body.trimStart()
        val isHtml = trimmed.startsWith("<!DOCTYPE", ignoreCase = true) || trimmed.startsWith("<html", ignoreCase = true)
        return when {
            isHtml -> GigaChatException("GigaChat gateway blocked request (HTTP $code HTML); check network/VPN", httpCode = code)
            code == 401 || code == 403 -> GigaChatException("GigaChat rejected login or password (HTTP $code)", httpCode = code)
            else -> GigaChatException("GigaChat auth failed (HTTP $code)", httpCode = code)
        }
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = runCatching { conn.inputStream }.getOrNull() ?: conn.errorStream ?: return ""
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private data class IssuedToken(
        val token: String,
        val expiresAtMs: Long,
    )

    companion object {
        const val USER_AGENT = "GigaChat-14905"
        private const val AUTH_CONNECT_TIMEOUT_MS = 15_000
        private const val AUTH_READ_TIMEOUT_MS = 15_000
        private const val DEFAULT_TTL_MS = 30 * 60 * 1000L
        private const val REFRESH_AHEAD_MS = 5 * 60 * 1000L
        private const val EPOCH_MS_THRESHOLD = 1_000_000_000_000L
        private val TOKEN_KEYS = listOf("tok", "access_token", "token", "accessToken")
        private val EXPIRES_AT_KEYS = listOf("exp", "expires_at", "expiresAt")
        private val EXPIRES_IN_KEYS = listOf("expires_in", "expiresIn")
    }
}
