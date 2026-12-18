package dev.omalauncher.linux

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import kotlin.coroutines.resume

internal data class ProxyNetworkState(val key: String = "", val usable: Boolean = false, val networkId: Long = 0L)

private suspend fun TunnelProcessHandle.monitor(intervalMs: Long, check: suspend () -> Boolean) = coroutineScope {
    val exit = async { awaitExit() }
    try {
        while (withTimeoutOrNull(intervalMs) { exit.await(); true } != true) {
            if (!isAlive || !check()) break
        }
    } finally {
        exit.cancel()
    }
}

internal class ProxyTunnelSupervisor(
    private val spec: ProxyTunnelSpec,
    private val startRoute: suspend (ProxyRoute) -> TunnelProcessHandle,
    private val probe: suspend (TunnelProcessHandle, Long) -> Boolean,
    private val publish: (TunnelStatus) -> Unit,
    private val wake: Channel<Unit>? = null,
    private val healthCheckMs: Long = 60_000L,
    private val debounceMs: Long = 1_500L,
    private val backoffMs: LongArray = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L),
) {
    private var handle: TunnelProcessHandle? = null
    private var route: String? = null
    private var restarts = 0
    private var checkedAt: Long? = null
    private var firstUsable = true

    suspend fun run(network: StateFlow<ProxyNetworkState>) {
        try {
            network.collectLatest { state ->
                if (!state.usable) {
                    closeHandle()
                    report("waiting-network")
                    return@collectLatest
                }
                if (firstUsable) {
                    firstUsable = false
                } else if (debounceMs > 0L) {
                    awaitDelayOrWake(debounceMs)
                }
                var backoff = 0
                val existing = handle
                if (existing != null && !healthy(existing)) closeHandle()
                while (currentCoroutineContext().isActive) {
                    if (handle == null) {
                        drainWake()
                        report("connecting")
                        val preferred = spec.routes.sortedBy { it.name != route }
                        val (status, next) = ProxyTunnelRunner.selectRoute(
                            spec.copy(routes = preferred),
                            startRoute,
                            probeRoute = { _, candidate -> waitUntilReady(candidate) },
                            restarts = restarts,
                        )
                        handle = next
                        currentCoroutineContext().ensureActive()
                        if (next == null) {
                            publish(status)
                            val waitMs = backoffMs[backoff.coerceAtMost(backoffMs.lastIndex)]
                            val woken = awaitDelayOrWake(waitMs)
                            backoff = if (woken) 0 else backoff + 1
                            restarts++
                            continue
                        }
                        route = status.activeRoute
                    }
                    backoff = 0
                    report("up")
                    val active = checkNotNull(handle)
                    active.monitor(healthCheckMs) {
                        healthy(active).also { if (it) report("up") }
                    }
                    val error = active.diagnostic ?: "upstream or tunnel disconnected"
                    closeHandle()
                    restarts++
                    report("reconnecting", error)
                    awaitDelayOrWake(backoffMs.first())
                }
            }
        } finally {
            closeHandle()
        }
    }

    private fun drainWake() {
        val channel = wake ?: return
        while (channel.tryReceive().isSuccess) {
        }
    }

    private suspend fun awaitDelayOrWake(ms: Long): Boolean {
        val channel = wake
        if (channel == null) {
            delay(ms)
            return false
        }
        return withTimeoutOrNull(ms) {
            channel.receive()
            true
        } == true
    }

    private suspend fun waitUntilReady(candidate: TunnelProcessHandle): Boolean {
        val deadline = proxyMonotonicMs() + 14_000L
        while (candidate.isAlive && proxyMonotonicMs() < deadline) {
            if (probe(candidate, deadline)) {
                checkedAt = System.currentTimeMillis().takeIf { spec.probeUrl != null }
                return true
            }
            delay(300L)
        }
        return false
    }

    private suspend fun healthy(candidate: TunnelProcessHandle): Boolean {
        val healthy = candidate.isAlive && probe(candidate, proxyMonotonicMs() + 7_000L)
        currentCoroutineContext().ensureActive()
        if (healthy && spec.probeUrl != null) checkedAt = System.currentTimeMillis()
        return healthy
    }

    private suspend fun closeHandle() {
        val active = handle ?: return
        withContext(NonCancellable) { active.close() }
        handle = null
        checkedAt = null
    }

    private fun report(state: String, error: String? = null) {
        publish(TunnelStatus(spec.name, state, route.takeIf { state == "up" }, spec.localPorts, restarts, error, checkedAt))
    }
}

internal class ProxyDaemonSupervisor(
    private val spec: ProxyDaemonSpec,
    private val startDaemon: suspend () -> TunnelProcessHandle,
    private val probePorts: suspend (Long) -> Boolean,
    private val publish: (TunnelStatus) -> Unit,
    private val wake: Channel<Unit>? = null,
    private val debounceMs: Long = 1_500L,
    private val healthCheckMs: Long = 60_000L,
    private val startTimeoutMs: Long = 10_000L,
    private val pollMs: Long = 150L,
    private val backoffMs: LongArray = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L),
) {
    private var handle: TunnelProcessHandle? = null
    private var restarts = 0

    @OptIn(FlowPreview::class)
    suspend fun run(network: StateFlow<ProxyNetworkState>) {
        var started = false
        network.map { if (it.usable) it.networkId else null }
            .distinctUntilChanged()
            .debounce { if (started) debounceMs else 0L }
            .distinctUntilChanged()
            .collectLatest { networkId ->
                if (networkId == null) {
                    report("waiting-network")
                } else {
                    if (started) restarts++
                    started = true
                    supervise()
                }
            }
    }

    private suspend fun supervise() {
        var backoff = 0
        try {
            while (currentCoroutineContext().isActive) {
                drainWake()
                report("starting")
                val candidate =
                    try {
                        startDaemon()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        report("down", e.message ?: "daemon start failed")
                        val waitMs = backoffMs[backoff.coerceAtMost(backoffMs.lastIndex)]
                        val woken = awaitDelayOrWake(waitMs)
                        backoff = if (woken) 0 else backoff + 1
                        restarts++
                        continue
                    }
                handle = candidate
                val ready = waitUntilReady(candidate)
                currentCoroutineContext().ensureActive()
                if (!ready || !candidate.isAlive) {
                    val error = candidate.diagnostic ?: "daemon ports not listening"
                    closeHandle()
                    report("down", error)
                    val waitMs = backoffMs[backoff.coerceAtMost(backoffMs.lastIndex)]
                    val woken = awaitDelayOrWake(waitMs)
                    backoff = if (woken) 0 else backoff + 1
                    restarts++
                    continue
                }
                backoff = 0
                report("up")
                candidate.monitor(healthCheckMs) {
                    if (probePorts(proxyMonotonicMs() + 2_000L)) return@monitor true
                    delay(pollMs)
                    candidate.isAlive && probePorts(proxyMonotonicMs() + 2_000L)
                }
                val error = candidate.diagnostic ?: if (candidate.isAlive) "daemon ports not listening" else "daemon exited"
                restarts++
                report("restarting", error)
                closeHandle()
                awaitDelayOrWake(backoffMs.first())
            }
        } finally {
            closeHandle()
        }
    }

    private fun drainWake() {
        val channel = wake ?: return
        while (channel.tryReceive().isSuccess) {
        }
    }

    private suspend fun awaitDelayOrWake(ms: Long): Boolean {
        val channel = wake
        if (channel == null) {
            delay(ms)
            return false
        }
        return withTimeoutOrNull(ms) {
            channel.receive()
            true
        } == true
    }

    private suspend fun waitUntilReady(candidate: TunnelProcessHandle): Boolean {
        val deadline = proxyMonotonicMs() + startTimeoutMs
        while (candidate.isAlive && proxyMonotonicMs() < deadline) {
            if (probePorts(deadline)) return true
            delay(pollMs)
        }
        return false
    }

    private suspend fun closeHandle() {
        val active = handle ?: return
        withContext(NonCancellable) { active.close() }
        handle = null
    }

    private fun report(state: String, error: String? = null) {
        publish(TunnelStatus(PROXY_DAEMON_NAME, state, PROXY_DAEMON_NAME.takeIf { state == "up" }, spec.ports, restarts, error))
    }
}

internal const val PROXY_DAEMON_NAME = "daemon"

internal fun proxyMonotonicMs(): Long = System.nanoTime() / 1_000_000L

internal suspend fun probeLocalPorts(ports: List<Int>, deadline: Long): Boolean {
    for (port in ports) {
        if (!probeProxyPort(port, target = null, deadline = deadline)) return false
    }
    return true
}

internal suspend fun probeProxyPorts(spec: ProxyTunnelSpec, deadline: Long): Boolean {
    for (port in spec.localPorts) {
        val target = spec.probeUrl.takeIf { port == spec.localPorts.first() }
        if (!probeProxyPort(port, target, deadline)) return false
    }
    return true
}

internal suspend fun probeProxyPort(port: Int, target: String?, deadline: Long): Boolean =
    withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val socket = Socket()
            continuation.invokeOnCancellation { runCatching { socket.close() } }
            val ready = try {
                val connectMs = (deadline - proxyMonotonicMs()).coerceAtMost(2_000L)
                if (connectMs <= 0L) false else {
                    socket.connect(InetSocketAddress("127.0.0.1", port), connectMs.toInt())
                    if (target == null) true else proxyConnectReady(socket, target, deadline)
                }
            } catch (_: Exception) {
                false
            } finally {
                runCatching { socket.close() }
            }
            continuation.resume(ready)
        }
    }

private fun proxyConnectReady(socket: Socket, target: String, deadline: Long): Boolean {
    val uri = URI(target)
    val host = uri.host ?: return false
    val port = if (uri.port > 0) uri.port else if (uri.scheme == "http") 80 else 443
    val authority = if (host.contains(':')) "[${host.removeSurrounding("[", "]")}]:$port" else "$host:$port"
    val request = "CONNECT $authority HTTP/1.1\r\nHost: $authority\r\n\r\n"
    socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
    socket.getOutputStream().flush()
    val response = StringBuilder(128)
    val input = socket.getInputStream()
    while (response.length < 512) {
        val remaining = (deadline - proxyMonotonicMs()).coerceAtMost(5_000L)
        if (remaining <= 0L) return false
        socket.soTimeout = remaining.toInt()
        val code = input.read()
        if (code < 0 || code == '\n'.code) break
        response.append(code.toChar())
    }
    val status = response.toString().trim().split(' ', limit = 3)
    return status.size >= 2 && status[0] in listOf("HTTP/1.0", "HTTP/1.1") && status[1] == "200"
}

internal class ProxyDiagnostics {
    private val tail = StringBuilder()

    @Synchronized
    fun append(text: String) {
        tail.append(text)
        if (tail.length > 4_096) tail.delete(0, tail.length - 4_096)
    }

    @Synchronized
    fun summary(): String? = tail.toString()
        .replace(Regex("\\u001B\\[[0-?]*[ -/]*[@-~]"), "")
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .filterNot { Regex("(?i)authorization|password|token|secret|private.key").containsMatchIn(it) }
        .lastOrNull()
        ?.takeLast(512)
}
