package dev.omalauncher.linux

import org.json.JSONArray
import org.json.JSONObject

data class ProxyRoute(
    val name: String,
    val sshConfig: String,
    val host: String,
)

data class ProxyTunnelSpec(
    val name: String,
    val localPorts: List<Int>,
    val remoteHost: String,
    val remotePort: Int,
    val probeUrl: String?,
    val routes: List<ProxyRoute>,
)

data class ProxyWrapperSpec(
    val bin: String,
    val target: String,
    val port: Int,
)

data class ProxyDaemonSpec(
    val command: String,
    val ports: List<Int>,
)

data class ProxyConfig(
    val enabled: Boolean,
    val noProxy: String,
    val tunnels: List<ProxyTunnelSpec>,
    val wrappers: List<ProxyWrapperSpec>,
    val daemon: ProxyDaemonSpec? = null,
) {
    companion object {
        const val DEFAULT_NO_PROXY = "localhost,127.0.0.1,::1"
        private val SAFE_BIN = Regex("^[A-Za-z0-9._-]+$")
        private val SAFE_HOST = Regex("^[A-Za-z0-9._:-]+$")

        fun parse(jsonText: String): Result<ProxyConfig> =
            runCatching {
                val root = JSONObject(jsonText)
                val enabled = root.optBoolean("enabled", true)
                val noProxy = root.optString("noProxy", DEFAULT_NO_PROXY).ifBlank { DEFAULT_NO_PROXY }
                val tunnelsArr = root.optJSONArray("tunnels") ?: JSONArray()
                val tunnels =
                    List(tunnelsArr.length()) { i ->
                        parseTunnel(tunnelsArr.getJSONObject(i))
                    }
                val wrappersArr = root.optJSONArray("wrappers") ?: JSONArray()
                val wrappers =
                    List(wrappersArr.length()) { i ->
                        parseWrapper(wrappersArr.getJSONObject(i))
                    }
                val daemon =
                    if (root.has("daemon") && !root.isNull("daemon")) {
                        parseDaemon(root.getJSONObject("daemon"))
                    } else {
                        null
                    }
                ProxyConfig(enabled = enabled, noProxy = noProxy, tunnels = tunnels, wrappers = wrappers, daemon = daemon)
            }

        private fun parseDaemon(obj: JSONObject): ProxyDaemonSpec {
            val command = obj.optString("command").trim().takeIf { it.isNotEmpty() } ?: error("daemon missing command")
            val portsArr = obj.optJSONArray("ports") ?: error("daemon missing ports")
            val ports =
                List(portsArr.length()) { i ->
                    val port = portsArr.getInt(i)
                    require(port in 1..65535) { "invalid daemon port $port" }
                    port
                }
            require(ports.isNotEmpty()) { "daemon has no ports" }
            return ProxyDaemonSpec(command = command, ports = ports)
        }

        private fun parseTunnel(obj: JSONObject): ProxyTunnelSpec {
            val name = obj.optString("name").trim().takeIf { it.isNotEmpty() } ?: error("tunnel missing name")
            val portsArr = obj.optJSONArray("localPorts") ?: error("tunnel '$name' missing localPorts")
            val ports =
                List(portsArr.length()) { i ->
                    val port = portsArr.getInt(i)
                    require(port in 1..65535) { "invalid local port $port in tunnel '$name'" }
                    port
                }
            require(ports.isNotEmpty()) { "tunnel '$name' has no localPorts" }
            val remoteHost = obj.optString("remoteHost", "127.0.0.1").trim()
            require(SAFE_HOST.matches(remoteHost)) { "invalid remoteHost '$remoteHost'" }
            val remotePort = obj.optInt("remotePort", -1)
            require(remotePort in 1..65535) { "invalid remotePort $remotePort in tunnel '$name'" }
            val probeUrl = obj.optString("probeUrl", "").trim().takeIf { it.isNotEmpty() }
            val routesArr = obj.optJSONArray("routes") ?: error("tunnel '$name' missing routes")
            val routes =
                List(routesArr.length()) { i ->
                    val r = routesArr.getJSONObject(i)
                    val rName = r.optString("name").trim().takeIf { it.isNotEmpty() } ?: error("route missing name")
                    val sshConfig = r.optString("sshConfig").trim().takeIf { it.isNotEmpty() } ?: error("route '$rName' missing sshConfig")
                    val host = r.optString("host").trim().takeIf { SAFE_HOST.matches(it) } ?: error("route '$rName' invalid host")
                    ProxyRoute(name = rName, sshConfig = sshConfig, host = host)
                }
            require(routes.isNotEmpty()) { "tunnel '$name' has no routes" }
            return ProxyTunnelSpec(
                name = name,
                localPorts = ports,
                remoteHost = remoteHost,
                remotePort = remotePort,
                probeUrl = probeUrl,
                routes = routes,
            )
        }

        private fun parseWrapper(obj: JSONObject): ProxyWrapperSpec {
            val bin = obj.optString("bin").trim()
            require(SAFE_BIN.matches(bin)) { "invalid wrapper bin '$bin'" }
            val target = obj.optString("target").trim()
            require(target.startsWith("/")) { "wrapper target must be absolute path: '$target'" }
            val port = obj.optInt("port", -1)
            require(port in 1..65535) { "invalid wrapper port $port for '$bin'" }
            return ProxyWrapperSpec(bin = bin, target = target, port = port)
        }

        fun sshCommand(
            tunnel: ProxyTunnelSpec,
            route: ProxyRoute,
        ): String {
            val forwards = tunnel.localPorts.joinToString(" ") { p -> "-L 127.0.0.1:$p:${tunnel.remoteHost}:${tunnel.remotePort}" }
            return "exec ssh -N -o BatchMode=yes -o ExitOnForwardFailure=yes -o ServerAliveInterval=15 -o ServerAliveCountMax=2 " +
                "-F ${shellQuote(route.sshConfig)} $forwards ${shellQuote(route.host)}"
        }

        fun wrapperScript(
            wrapper: ProxyWrapperSpec,
            noProxy: String,
        ): String {
            val proxyUrl = "http://127.0.0.1:${wrapper.port}"
            val qProxy = shellQuote(proxyUrl)
            val qNoProxy = shellQuote(noProxy)
            val qTarget = shellQuote(wrapper.target)
            return buildString {
                append("#!/bin/sh\n")
                append("export http_proxy=$qProxy\n")
                append("export https_proxy=$qProxy\n")
                append("export HTTP_PROXY=$qProxy\n")
                append("export HTTPS_PROXY=$qProxy\n")
                append("export ALL_PROXY=$qProxy\n")
                append("export no_proxy=$qNoProxy\n")
                append("export NO_PROXY=$qNoProxy\n")
                append("exec $qTarget \"\$@\"\n")
            }
        }
    }
}
