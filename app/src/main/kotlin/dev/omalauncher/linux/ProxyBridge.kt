package dev.omalauncher.linux

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

interface TunnelProcessHandle {
    val isAlive: Boolean

    fun kill()
}

data class TunnelStatus(
    val name: String,
    val state: String,
    val activeRoute: String?,
    val ports: List<Int>,
    val restarts: Int = 0,
    val lastError: String? = null,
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
    ): Pair<TunnelStatus, TunnelProcessHandle?> {
        var lastError: String? = null
        for (route in spec.routes) {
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
                    probeRoute(route, handle)
                } catch (e: CancellationException) {
                    handle.kill()
                    throw e
                } catch (e: Exception) {
                    lastError = "${route.name}: ${e.message ?: "probe failed"}"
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
            handle.kill()
            lastError = "${route.name}: probe failed"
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

class ProxyBridge(
    private val context: Context,
    private val proot: Proot,
    private val scope: CoroutineScope,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val lock = Any()
    private val statuses = ConcurrentHashMap<String, TunnelStatus>()
    private val specs = ConcurrentHashMap<String, ProxyTunnelSpec>()
    private val handles = ConcurrentHashMap<String, TunnelProcessHandle>()
    private val jobs = ArrayList<Job>()
    private var networkRegistered = false
    private var networkKickJob: Job? = null

    @Volatile private var running = false

    @Volatile private var enabled = false

    @Volatile private var configError: String? = null

    val active: Boolean get() = running && enabled

    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleNetworkReconcile()

            override fun onLost(network: Network) = scheduleNetworkReconcile()
        }

    fun start() {
        synchronized(lock) {
            stopLocked()
            val file = File(proot.home, CONFIG_REL_PATH)
            if (!file.isFile) {
                enabled = false
                configError = null
                return
            }
            val parsed = loadConfig(proot.home)
            val cfg =
                parsed.getOrElse { e ->
                    enabled = false
                    configError = e.message ?: "invalid proxy.json"
                    Log.w(TAG, "invalid proxy config", e)
                    return
                }
            configError = null
            enabled = cfg.enabled
            if (!cfg.enabled) return
            runCatching { installWrappers(proot.home, cfg) }
                .onFailure { Log.w(TAG, "cannot install proxy wrappers", it) }
            running = true
            registerNetworkLocked()
            for (tunnel in cfg.tunnels) {
                specs[tunnel.name] = tunnel
                statuses[tunnel.name] = TunnelStatus(tunnel.name, "starting", null, tunnel.localPorts)
                jobs += scope.launch(Dispatchers.IO) { supervise(tunnel) }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    fun restart() {
        stop()
        start()
    }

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
        running = false
        networkKickJob?.cancel()
        networkKickJob = null
        if (networkRegistered) {
            networkRegistered = false
            runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        }
        for (job in jobs) job.cancel()
        jobs.clear()
        for (handle in handles.values) runCatching { handle.kill() }
        handles.clear()
        specs.clear()
        statuses.clear()
    }

    private fun registerNetworkLocked() {
        if (networkRegistered) return
        runCatching {
            connectivity?.registerDefaultNetworkCallback(networkCallback)
            networkRegistered = true
        }.onFailure { Log.w(TAG, "cannot watch network changes for proxy", it) }
    }

    private fun scheduleNetworkReconcile() {
        if (!running) return
        synchronized(lock) {
            networkKickJob?.cancel()
            networkKickJob =
                scope.launch(Dispatchers.IO) {
                    delay(NETWORK_DEBOUNCE_MS)
                    if (!running) return@launch
                    for ((name, handle) in handles.entries.toList()) {
                        val spec = specs[name] ?: continue
                        ProxyTunnelRunner.reconcileHandle(spec, handle, ::tcpListening, ::httpConnectReady)
                    }
                }
        }
    }

    private suspend fun supervise(spec: ProxyTunnelSpec) {
        val restarts = AtomicInteger(0)
        var backoffIdx = 0
        while (scope.isActive && running) {
            val (selected, handle) =
                ProxyTunnelRunner.selectRoute(
                    spec = spec,
                    startRoute = { route -> startSshProcess(spec, route) },
                    probeRoute = { _, h -> waitUntilReady(spec, h) },
                    restarts = restarts.get(),
                )
            statuses[spec.name] = selected
            if (handle == null) {
                val waitMs = BACKOFF_MS[backoffIdx.coerceAtMost(BACKOFF_MS.lastIndex)]
                backoffIdx++
                restarts.incrementAndGet()
                delay(waitMs)
                continue
            }
            backoffIdx = 0
            handles[spec.name] = handle
            try {
                while (scope.isActive && running && handle.isAlive) {
                    delay(HEALTH_CHECK_MS)
                    if (!spec.localPorts.all(::tcpListening)) break
                }
            } finally {
                handles.remove(spec.name, handle)
                handle.kill()
            }
            if (running) {
                restarts.incrementAndGet()
                statuses[spec.name] =
                    TunnelStatus(
                        name = spec.name,
                        state = "reconnecting",
                        activeRoute = null,
                        ports = spec.localPorts,
                        restarts = restarts.get(),
                        lastError = "tunnel dropped",
                    )
                delay(BACKOFF_MS[0])
            }
        }
    }

    private fun startSshProcess(
        spec: ProxyTunnelSpec,
        route: ProxyRoute,
    ): TunnelProcessHandle {
        val cmd = ProxyConfig.sshCommand(spec, route)
        val process = proot.process(cmd).start()
        Thread {
            runCatching { process.inputStream.bufferedReader().forEachLine { } }
        }.apply {
            isDaemon = true
            start()
        }
        return object : TunnelProcessHandle {
            override val isAlive: Boolean get() = process.isAlive

            override fun kill() {
                runCatching { killTree(process) }
                runCatching { process.destroyForcibly() }
            }
        }
    }

    private suspend fun waitUntilReady(
        spec: ProxyTunnelSpec,
        handle: TunnelProcessHandle,
    ): Boolean {
        val deadline = System.currentTimeMillis() + ROUTE_READY_MS
        while (System.currentTimeMillis() < deadline && handle.isAlive && running) {
            if (spec.localPorts.all(::tcpListening)) {
                val url = spec.probeUrl
                if (url == null || httpConnectReady(spec.localPorts.first(), url)) return true
            }
            delay(300L)
        }
        return false
    }

    private fun tcpListening(port: Int): Boolean =
        runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 600)
                true
            }
        }.getOrDefault(false)

    private fun httpConnectReady(
        port: Int,
        probeUrl: String,
    ): Boolean =
        runCatching {
            val uri = URI(probeUrl)
            val host = uri.host ?: return false
            val targetPort = if (uri.port > 0) uri.port else if (uri.scheme == "http") 80 else 443
            Socket().use { s ->
                s.soTimeout = 5_000
                s.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                val req = "CONNECT $host:$targetPort HTTP/1.1\r\nHost: $host:$targetPort\r\n\r\n"
                s.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                s.getOutputStream().flush()
                val line = s.getInputStream().bufferedReader(Charsets.US_ASCII).readLine().orEmpty()
                line.contains(" 200")
            }
        }.getOrDefault(false)

    companion object {
        private const val TAG = "proxy"
        const val CONFIG_REL_PATH = ".config/omalauncher/proxy.json"
        private const val ROUTE_READY_MS = 14_000L
        private const val HEALTH_CHECK_MS = 5_000L
        private const val NETWORK_DEBOUNCE_MS = 1_500L
        private val BACKOFF_MS = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L)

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
