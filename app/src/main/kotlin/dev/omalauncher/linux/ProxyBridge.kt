package dev.omalauncher.linux

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed interface ProxyReadiness {
    data object NotRequired : ProxyReadiness

    data object Ready : ProxyReadiness

    data class Unavailable(val reason: String) : ProxyReadiness
}

interface TunnelProcessHandle {
    val isAlive: Boolean

    val diagnostic: String? get() = null

    fun kill()

    suspend fun awaitExit() {
        while (isAlive) delay(1_000L)
    }

    suspend fun close() {
        kill()
        withTimeout(5_000L) { awaitExit() }
    }
}

data class TunnelStatus(
    val name: String,
    val state: String,
    val activeRoute: String?,
    val ports: List<Int>,
    val restarts: Int = 0,
    val lastError: String? = null,
    val upstreamCheckedAt: Long? = null,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "name" to Str(name),
                "state" to Str(state),
                "activeRoute" to (activeRoute?.let(::Str) ?: Null),
                "ports" to Lst(ports.map { Num(it.toDouble()) }),
                "restarts" to Num(restarts.toDouble()),
                "lastError" to (lastError?.let(::Str) ?: Null),
                "upstreamCheckedAt" to (upstreamCheckedAt?.let { Num(it.toDouble()) } ?: Null),
            ),
        )
}

object ProxyTunnelRunner {
    fun reconcileHandle(
        spec: ProxyTunnelSpec,
        handle: TunnelProcessHandle,
        tcpCheck: (Int) -> Boolean,
        httpCheck: (Int, String) -> Boolean,
    ): Boolean {
        val portsOk = handle.isAlive && spec.localPorts.all(tcpCheck)
        val probeUrl = spec.probeUrl
        val upstreamOk = portsOk && (probeUrl == null || httpCheck(spec.localPorts.first(), probeUrl))
        if (!upstreamOk) runCatching { handle.kill() }
        return upstreamOk
    }

    suspend fun selectRoute(
        spec: ProxyTunnelSpec,
        startRoute: suspend (ProxyRoute) -> TunnelProcessHandle?,
        probeRoute: suspend (ProxyRoute, TunnelProcessHandle) -> Boolean,
        restarts: Int = 0,
        coldStartBudgetMs: Long = ProxyBridge.DEFAULT_READY_TIMEOUT_MS - 1_000L,
    ): Pair<TunnelStatus, TunnelProcessHandle?> {
        val deadline = if (restarts == 0 && spec.routes.size > 1) proxyMonotonicMs() + coldStartBudgetMs else null
        var lastError: String? = null
        for ((index, route) in spec.routes.withIndex()) {
            var probeError: String? = null
            val handle =
                try {
                    startRoute(route)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = "${route.name}: ${e.message ?: "start failed"}"
                    null
                }
            if (handle == null) {
                if (lastError == null) lastError = "${route.name}: process did not start"
                continue
            }
            val ok =
                try {
                    if (deadline == null) {
                        probeRoute(route, handle)
                    } else {
                        val budget = (deadline - proxyMonotonicMs()) / (spec.routes.size - index)
                        withTimeoutOrNull(budget) { probeRoute(route, handle) } ?: run {
                            probeError = "connection timed out"
                            false
                        }
                    }
                } catch (e: CancellationException) {
                    withContext(NonCancellable) { handle.close() }
                    throw e
                } catch (e: Exception) {
                    probeError = e.message ?: "probe failed"
                    false
                }
            if (ok && handle.isAlive) {
                return TunnelStatus(
                    name = spec.name,
                    state = "up",
                    activeRoute = route.name,
                    ports = spec.localPorts,
                    restarts = restarts,
                    lastError = null,
                ) to handle
            }
            withContext(NonCancellable) { handle.close() }
            lastError = "${route.name}: ${handle.diagnostic ?: probeError ?: "upstream probe failed"}"
        }
        return TunnelStatus(
            name = spec.name,
            state = "down",
            activeRoute = null,
            ports = spec.localPorts,
            restarts = restarts,
            lastError = lastError ?: "all routes failed",
        ) to null
    }
}

internal class ProxyReadinessCoordinator {
    @Volatile private var active = false
    private val wrapperPorts = ConcurrentHashMap<String, Int>()
    private val portToTunnel = ConcurrentHashMap<Int, String>()
    private val flows = ConcurrentHashMap<String, MutableStateFlow<TunnelStatus>>()
    private val wakes = ConcurrentHashMap<String, Channel<Unit>>()

    fun configure(config: ProxyConfig): Map<String, Channel<Unit>> {
        reset()
        if (!config.enabled) return emptyMap()
        for (wrapper in config.wrappers) {
            wrapperPorts[wrapper.bin] = wrapper.port
        }
        val channels = LinkedHashMap<String, Channel<Unit>>()
        val daemon = config.daemon
        if (daemon != null) {
            for (port in daemon.ports) {
                portToTunnel[port] = PROXY_DAEMON_NAME
            }
            flows[PROXY_DAEMON_NAME] = MutableStateFlow(TunnelStatus(PROXY_DAEMON_NAME, "starting", null, daemon.ports))
            val channel = Channel<Unit>(Channel.CONFLATED)
            wakes[PROXY_DAEMON_NAME] = channel
            channels[PROXY_DAEMON_NAME] = channel
        } else {
            for (spec in config.tunnels) {
                for (port in spec.localPorts) {
                    portToTunnel[port] = spec.name
                }
                flows[spec.name] = MutableStateFlow(TunnelStatus(spec.name, "starting", null, spec.localPorts))
                val channel = Channel<Unit>(Channel.CONFLATED)
                wakes[spec.name] = channel
                channels[spec.name] = channel
            }
        }
        active = true
        return channels
    }

    fun publish(status: TunnelStatus) {
        flows[status.name]?.value = status
    }

    fun reset() {
        active = false
        for ((name, flow) in flows) {
            val current = flow.value
            flow.value = current.copy(state = "stopped", activeRoute = null, lastError = "proxy stopped")
            wakes[name]?.close()
        }
        wrapperPorts.clear()
        portToTunnel.clear()
        flows.clear()
        wakes.clear()
    }

    fun isReadyOrNotRequired(bin: String): Boolean {
        if (!active) return true
        val tunnelName = tunnelForBin(bin) ?: return true
        val flow = flows[tunnelName] ?: return true
        return flow.value.state == "up"
    }

    suspend fun awaitReadyForBin(
        bin: String,
        timeoutMs: Long = ProxyBridge.DEFAULT_READY_TIMEOUT_MS,
    ): ProxyReadiness {
        if (!active) return ProxyReadiness.NotRequired
        val tunnelName = tunnelForBin(bin) ?: return ProxyReadiness.NotRequired
        val flow = flows[tunnelName] ?: return ProxyReadiness.NotRequired
        val current = flow.value
        if (current.state == "up") return ProxyReadiness.Ready
        if (current.state == "waiting-network") {
            return ProxyReadiness.Unavailable("no network for proxy $tunnelName")
        }
        if (current.state == "stopped") {
            return ProxyReadiness.Unavailable("proxy $tunnelName stopped")
        }
        wakes[tunnelName]?.trySend(Unit)
        val settled =
            withTimeoutOrNull(timeoutMs) {
                flow.first { it.state == "up" || it.state == "waiting-network" || it.state == "stopped" }
            }
        return when {
            settled == null -> {
                val latest = flow.value
                val detail = latest.lastError ?: latest.state
                ProxyReadiness.Unavailable("proxy $tunnelName not ready: $detail")
            }
            settled.state == "up" -> ProxyReadiness.Ready
            settled.state == "waiting-network" -> ProxyReadiness.Unavailable("no network for proxy $tunnelName")
            else -> ProxyReadiness.Unavailable("proxy $tunnelName stopped")
        }
    }

    private fun tunnelForBin(bin: String): String? {
        val port = wrapperPorts[bin] ?: return null
        return portToTunnel[port]
    }
}

class ProxyBridge(
    private val context: Context,
    private val proot: Proot,
    private val scope: CoroutineScope,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val lock = Any()
    private val statuses = ConcurrentHashMap<String, TunnelStatus>()
    private val readiness = ProxyReadinessCoordinator()
    private var supervisor: Job? = null
    private var generation = 0L

    @Volatile private var running = false

    @Volatile private var enabled = false

    @Volatile private var configError: String? = null

    val active: Boolean get() = running && enabled

    fun start() {
        synchronized(lock) {
            stopLocked()
            val file = File(proot.home, CONFIG_REL_PATH)
            if (!file.isFile) {
                enabled = false
                configError = null
                return
            }
            val config =
                loadConfig(proot.home).getOrElse { error ->
                    enabled = false
                    configError = error.message ?: "invalid proxy.json"
                    Log.w(TAG, "invalid proxy config", error)
                    return
                }
            configError = null
            enabled = config.enabled
            if (!enabled) return
            runCatching { installWrappers(proot.home, config) }
                .onFailure {
                    configError = it.message ?: "cannot install proxy wrappers"
                    Log.w(TAG, "cannot install proxy wrappers", it)
                    return
                }
            running = true
            val session = generation
            val previous = supervisor
            val wakeChannels = readiness.configure(config)
            val daemon = config.daemon
            if (daemon != null) {
                statuses[PROXY_DAEMON_NAME] = TunnelStatus(PROXY_DAEMON_NAME, "starting", null, daemon.ports)
            } else {
                for (spec in config.tunnels) {
                    statuses[spec.name] = TunnelStatus(spec.name, "starting", null, spec.localPorts)
                }
            }
            supervisor =
                scope.launch(Dispatchers.IO) {
                    previous?.join()
                    ensureActive()
                    supervise(config, session, wakeChannels)
                }
        }
    }

    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    fun restart() = start()

    fun isReadyOrNotRequired(bin: String): Boolean = configError == null && readiness.isReadyOrNotRequired(bin)

    suspend fun awaitReadyForBin(
        bin: String,
        timeoutMs: Long = DEFAULT_READY_TIMEOUT_MS,
    ): ProxyReadiness = configError?.let { ProxyReadiness.Unavailable(it) } ?: readiness.awaitReadyForBin(bin, timeoutMs)

    fun status(): Value =
        Obj(
            mapOf(
                "enabled" to bool(enabled),
                "running" to bool(running),
                "error" to (configError?.let(::Str) ?: Null),
                "tunnels" to Lst(statuses.values.sortedBy { it.name }.map(TunnelStatus::toValue)),
            ),
        )

    private fun stopLocked() {
        generation++
        running = false
        supervisor?.cancel()
        statuses.clear()
        readiness.reset()
    }

    private suspend fun supervise(
        config: ProxyConfig,
        session: Long,
        wakeChannels: Map<String, Channel<Unit>>,
    ): Unit {
        coroutineScope {
            val network = MutableStateFlow(ProxyNetworkState())
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    private var current: Network? = null
                    private var capabilities: NetworkCapabilities? = null
                    private var links: LinkProperties? = null
                    private var blocked = false

                    private fun update() {
                        val connection = current ?: return
                        val caps = capabilities ?: return
                        val properties = links ?: return
                        val transports =
                            listOf(
                                NetworkCapabilities.TRANSPORT_WIFI,
                                NetworkCapabilities.TRANSPORT_CELLULAR,
                                NetworkCapabilities.TRANSPORT_VPN,
                                NetworkCapabilities.TRANSPORT_ETHERNET,
                            ).filter { caps.hasTransport(it) }
                        val key =
                            listOf(
                                connection.networkHandle,
                                transports,
                                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                                properties.linkAddresses.sortedBy { it.toString() },
                                properties.routes.sortedBy { it.toString() },
                                properties.dnsServers.map { it.hostAddress }.sortedBy { it },
                                properties.mtu,
                                blocked,
                            ).joinToString("|")
                        network.value =
                            ProxyNetworkState(
                                key,
                                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !blocked,
                                connection.networkHandle,
                            )
                    }

                    override fun onAvailable(network: Network) {
                        current = network
                        capabilities = null
                        links = null
                        blocked = false
                    }

                    override fun onLost(lost: Network) {
                        if (lost != current) return
                        current = null
                        network.value = ProxyNetworkState()
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        caps: NetworkCapabilities,
                    ) {
                        if (network != current) return
                        capabilities = caps
                        update()
                    }

                    override fun onLinkPropertiesChanged(
                        network: Network,
                        properties: LinkProperties,
                    ) {
                        if (network != current) return
                        links = properties
                        update()
                    }

                    override fun onBlockedStatusChanged(
                        network: Network,
                        isBlocked: Boolean,
                    ) {
                        if (network != current) return
                        blocked = isBlocked
                        update()
                    }
                }
            val registered =
                runCatching {
                    checkNotNull(connectivity).registerDefaultNetworkCallback(callback)
                }.onFailure {
                    Log.w(TAG, "cannot watch network changes for proxy", it)
                    network.value = ProxyNetworkState("unobserved", true)
                }.isSuccess
            try {
                val daemon = config.daemon
                if (daemon != null) {
                    ProxyDaemonSupervisor(
                        spec = daemon,
                        startDaemon = { startProcess("proxy-$PROXY_DAEMON_NAME", daemon.command) },
                        probePorts = { deadline -> probeLocalPorts(daemon.ports, deadline) },
                        publish = { status ->
                            synchronized(lock) {
                                if (running && generation == session) {
                                    statuses[status.name] = status
                                    readiness.publish(status)
                                }
                            }
                        },
                        wake = wakeChannels[PROXY_DAEMON_NAME],
                    ).run(network)
                    return@coroutineScope
                }
                for (spec in config.tunnels) {
                    launch {
                        ProxyTunnelSupervisor(
                            spec,
                            startRoute = { route -> startSshProcess(spec, route) },
                            probe = { _, deadline -> probeProxyPorts(spec, deadline) },
                            publish = { status ->
                                synchronized(lock) {
                                    if (running && generation == session) {
                                        statuses[spec.name] = status
                                        readiness.publish(status)
                                    }
                                }
                            },
                            wake = wakeChannels[spec.name],
                        ).run(network)
                    }
                }
                awaitCancellation()
            } finally {
                if (registered) runCatching { connectivity?.unregisterNetworkCallback(callback) }
            }
        }
    }

    private fun startSshProcess(
        spec: ProxyTunnelSpec,
        route: ProxyRoute,
    ): TunnelProcessHandle = startProcess("proxy-${spec.name}", ProxyConfig.sshCommand(spec, route))

    private fun startProcess(
        threadName: String,
        command: String,
    ): TunnelProcessHandle {
        val process = proot.process(command).start()
        val exited = CompletableDeferred<Unit>()
        val diagnostics = ProxyDiagnostics()
        Thread {
            try {
                process.inputStream.reader().use { reader ->
                    val buffer = CharArray(512)
                    var count = reader.read(buffer)
                    while (count >= 0) {
                        diagnostics.append(String(buffer, 0, count))
                        count = reader.read(buffer)
                    }
                }
            } catch (_: java.io.IOException) {
            } finally {
                runCatching { process.waitFor() }
                exited.complete(Unit)
            }
        }.apply {
            name = threadName
            isDaemon = true
            start()
        }
        return object : TunnelProcessHandle {
            override val isAlive: Boolean get() = process.isAlive
            override val diagnostic: String? get() = diagnostics.summary()

            override suspend fun awaitExit() = exited.await()

            override fun kill() {
                runCatching { killTree(process) }
                runCatching { process.destroyForcibly() }
                runCatching { process.inputStream.close() }
            }
        }
    }

    companion object {
        private const val TAG = "proxy"
        const val CONFIG_REL_PATH = ".config/omalauncher/proxy.json"
        const val DEFAULT_READY_TIMEOUT_MS = 15_000L

        fun loadConfig(home: File): Result<ProxyConfig> {
            val file = File(home, CONFIG_REL_PATH)
            return runCatching { file.readText() }.fold(
                onSuccess = { ProxyConfig.parse(it) },
                onFailure = { Result.failure(it) },
            )
        }

        fun installWrappers(
            home: File,
            config: ProxyConfig,
        ) {
            val binDir = File(home, ".local/bin").apply { mkdirs() }
            for (wrapper in config.wrappers) {
                val target = File(binDir, wrapper.bin)
                val content = ProxyConfig.wrapperScript(wrapper, config.noProxy)
                writeAtomically(target, content.toByteArray(Charsets.UTF_8))
                target.setExecutable(true, false)
            }
        }
    }
}
