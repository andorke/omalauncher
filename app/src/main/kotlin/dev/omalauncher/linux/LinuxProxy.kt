package dev.omalauncher.linux

import android.content.Context
import android.util.AtomicFile
import dev.omalauncher.net.openHttp
import java.io.File
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy

internal class LinuxProxy private constructor(val host: String, val port: Int) {
    val endpoint get() = if (':' in host) "[$host]:$port" else "$host:$port"

    val environment get() = listOf("http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY")
        .map { "$it=http://$endpoint" } + listOf("NO_PROXY=localhost,127.0.0.1,::1", "no_proxy=localhost,127.0.0.1,::1", "NODE_USE_ENV_PROXY=1")

    fun test(): Boolean = runCatching {
        val conn = openHttp("$ROOTFS_URL.sig", 5000, 5000, proxy())
        try {
            conn.instanceFollowRedirects = false
            conn.responseCode == 200 && conn.inputStream.use { it.read() in setOf(0x89, 0xc2) }
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    fun proxy() = Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))

    companion object {
        fun hasManualConfig(home: File) =
            File(home, ProxyBridge.CONFIG_REL_PATH).isFile && ProxyBridge.loadConfig(home).getOrNull()?.enabled != false

        fun parse(input: String): LinuxProxy? {
            val value = input.trim()
            val port = value.substringAfterLast(':', "")
            if (!port.matches(Regex("[0-9]{1,5}")) || port.toInt() !in 1..65535) return null
            val address = value.substringBeforeLast(':')
            val host = address.removeSurrounding("[", "]")
            if (host.isEmpty() || host.length > 253) return null
            when {
                ':' in host -> if (host == address || !host.matches(Regex("[0-9A-Fa-f:.]+")) ||
                    runCatching { InetAddress.getByName(host) }.getOrNull() !is Inet6Address) return null
                host != address -> return null
                host.all { it.isDigit() || it == '.' } -> if (host.split('.').let { parts ->
                    parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it.toInt().toString() != it }
                }) return null
                else -> if (host.split('.').any { !it.matches(Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")) }) return null
            }
            return LinuxProxy(host, port.toInt())
        }

        private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "linux-proxy"))

        fun saved(context: Context): LinuxProxy? {
            val file = file(context)
            if (!file.baseFile.exists()) return null
            return parse(file.readFully().decodeToString()) ?: throw java.io.IOException("Invalid Linux proxy")
        }

        @Volatile
        var revision = 0L
            private set

        @Synchronized
        fun save(context: Context, value: LinuxProxy?): Boolean = runCatching {
            val previous = runCatching { saved(context)?.endpoint }
            val file = file(context)
            if (value == null) file.delete() else {
                val out = file.startWrite()
                try {
                    out.write(value.endpoint.toByteArray())
                    file.finishWrite(out)
                } catch (e: Exception) {
                    file.failWrite(out)
                    throw e
                }
            }
            val stored = saved(context)?.endpoint
            if (previous.isFailure || previous.getOrNull() != stored) revision++
            stored == value?.endpoint
        }.getOrDefault(false)
    }
}
