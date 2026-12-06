package dev.omalauncher.linux

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

class ProxyTunnelSupervisorTest {
    private val spec = ProxyTunnelSpec(
        "test", listOf(8888), "127.0.0.1", 8888, "https://example.com/",
        listOf(ProxyRoute("mobile", "/cfg", "mobile")),
    )

    private class Handle : TunnelProcessHandle {
        val exited = CompletableDeferred<Unit>()
        override val isAlive: Boolean get() = !exited.isCompleted
        override fun kill() { exited.complete(Unit) }
        override suspend fun awaitExit() = exited.await()
    }

    @Test
    fun coldStartConnectsImmediatelyWithoutWaitingForDebounce() = runBlocking {
        val network = MutableStateFlow(ProxyNetworkState("wifi", true))
        val up = CompletableDeferred<Unit>()
        val startedAt = proxyMonotonicMs()
        val supervisor = ProxyTunnelSupervisor(
            spec,
            startRoute = { Handle() },
            probe = { _, _ -> true },
            publish = { if (it.state == "up") up.complete(Unit) },
            debounceMs = 10_000L,
        )
        val job = launch { supervisor.run(network) }
        try {
            withTimeout(1_000L) { up.await() }
            assertTrue(proxyMonotonicMs() - startedAt < 2_000L)
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun subsequentNetworkChangeStillWaitsForDebounce() = runBlocking {
        val network = MutableStateFlow(ProxyNetworkState("wifi", true))
        val statuses = Channel<TunnelStatus>(Channel.UNLIMITED)
        var probes = 0
        val supervisor = ProxyTunnelSupervisor(
            spec,
            startRoute = { Handle() },
            probe = { _, _ -> ++probes != 2 },
            publish = { statuses.trySend(it) },
            debounceMs = 200L,
            backoffMs = longArrayOf(1L),
        )
        val job = launch { supervisor.run(network) }
        try {
            withTimeout(2_000L) {
                while (statuses.receive().state != "up") Unit
                val switchedAt = proxyMonotonicMs()
                network.value = ProxyNetworkState("cellular", true)
                while (statuses.receive().state != "up") Unit
                assertTrue(proxyMonotonicMs() - switchedAt >= 150L)
            }
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun onDemandWakeInterruptsLongRetryBackoff() = runBlocking {
        val network = MutableStateFlow(ProxyNetworkState("wifi", true))
        val statuses = Channel<TunnelStatus>(Channel.UNLIMITED)
        val wake = Channel<Unit>(Channel.CONFLATED)
        var starts = 0
        val supervisor = ProxyTunnelSupervisor(
            spec,
            startRoute = { Handle().also { if (++starts == 1) it.kill() } },
            probe = { _, _ -> true },
            publish = { statuses.trySend(it) },
            wake = wake,
            debounceMs = 0L,
            backoffMs = longArrayOf(60_000L),
        )
        val job = launch { supervisor.run(network) }
        try {
            withTimeout(2_000L) {
                while (statuses.receive().state != "down") Unit
                wake.trySend(Unit)
                while (statuses.receive().state != "up") Unit
            }
            assertEquals(2, starts)
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun wakingNetworkInterruptsLongRetryBackoff() = runBlocking {
        val network = MutableStateFlow(ProxyNetworkState("wifi", true))
        val statuses = Channel<TunnelStatus>(Channel.UNLIMITED)
        var starts = 0
        val supervisor = ProxyTunnelSupervisor(
            spec,
            startRoute = { Handle().also { if (++starts == 1) it.kill() } },
            probe = { _, _ -> true },
            publish = { statuses.trySend(it) },
            debounceMs = 0,
            backoffMs = longArrayOf(60_000L),
        )
        val job = launch { supervisor.run(network) }
        try {
            withTimeout(2_000L) {
                while (statuses.receive().state != "down") Unit
                network.value = ProxyNetworkState("cellular", true)
                while (statuses.receive().state != "up") Unit
            }
            assertEquals(2, starts)
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun offlineWaitsAndCancellingClosesTheHealthyProcess() = runBlocking {
        val network = MutableStateFlow(ProxyNetworkState())
        val up = CompletableDeferred<Unit>()
        val process = Handle()
        var starts = 0
        val supervisor = ProxyTunnelSupervisor(
            spec,
            startRoute = { starts++; process },
            probe = { _, _ -> true },
            publish = { if (it.state == "up") up.complete(Unit) },
            debounceMs = 0,
        )
        val job = launch { supervisor.run(network) }
        try {
            yield()
            assertEquals(0, starts)
            network.value = ProxyNetworkState("unvalidated-cellular", true)
            withTimeout(2_000L) { up.await() }
            assertTrue(process.isAlive)
        } finally { job.cancelAndJoin() }
        assertFalse(process.isAlive)
    }

    @Test
    fun periodicUpstreamFailureReplacesProcessAfterItsCleanup() = runBlocking {
        val network = MutableStateFlow(ProxyNetworkState("wifi", true))
        val statuses = Channel<TunnelStatus>(Channel.UNLIMITED)
        val events = mutableListOf<String>()
        var starts = 0
        var probes = 0
        val supervisor = ProxyTunnelSupervisor(
            spec,
            startRoute = {
                val id = ++starts
                if (id > 1) assertEquals("closed:1", events.last())
                events += "start:$id"
                object : TunnelProcessHandle {
                    val exited = CompletableDeferred<Unit>()
                    override val isAlive: Boolean get() = !exited.isCompleted
                    override fun kill() { exited.complete(Unit) }
                    override suspend fun awaitExit() = exited.await()
                    override suspend fun close() { kill(); events += "closed:$id" }
                }
            },
            probe = { _, _ -> ++probes != 2 },
            publish = { statuses.trySend(it) },
            healthCheckMs = 20L,
            debounceMs = 0,
            backoffMs = longArrayOf(1L),
        )
        val job = launch { supervisor.run(network) }
        try {
            withTimeout(2_000L) {
                var connected = 0
                while (connected < 2) if (statuses.receive().state == "up") connected++
            }
            assertEquals(listOf("start:1", "closed:1", "start:2"), events)
        } finally { job.cancelAndJoin() }
    }

    @Test
    fun cancellingConnectProbeClosesItsBlockedSocket() = runBlocking {
        ServerSocket(0).use { server ->
            val peer = async(Dispatchers.IO) { server.accept() }
            val probe = async { probeProxyPort(server.localPort, "https://example.com/", proxyMonotonicMs() + 60_000L) }
            val socket = withTimeout(2_000L) { peer.await() }
            socket.use {
                withTimeout(2_000L) { probe.cancelAndJoin() }
                socket.soTimeout = 2_000
                withContext(Dispatchers.IO) { socket.getInputStream().readBytes() }
            }
            assertTrue(probe.isCancelled)
        }
    }

    @Test
    fun diagnosticsAreBoundedAndRemoveSecrets() {
        val diagnostics = ProxyDiagnostics()
        diagnostics.append("x".repeat(8_192) + "\nConnection refused\n")
        diagnostics.append("Authorization: secret-token\n")
        assertEquals("Connection refused", diagnostics.summary())
    }
}
