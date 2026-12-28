package dev.omalauncher.linux

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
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
    fun coldStartLeavesTimeForTheJumpRouteAndClosesEachStalledSshProcess() = runBlocking {
        val routes = listOf("v6", "v4", "jump").map { ProxyRoute(it, "/cfg", it) }
        val handles = mutableListOf<Handle>()
        val (status, active) = withTimeout(3_000L) {
            ProxyTunnelRunner.selectRoute(
                spec.copy(routes = routes),
                startRoute = {
                    assertTrue(handles.none { it.isAlive })
                    Handle().also(handles::add)
                },
                probeRoute = { route, _ ->
                    if (route.name != "jump") kotlinx.coroutines.awaitCancellation()
                    true
                },
                coldStartBudgetMs = 900L,
            )
        }
        assertEquals("jump", status.activeRoute)
        assertEquals(3, handles.size)
        assertTrue(active === handles.last())
        active?.close()
        Unit
    }

    @Test
    fun aLiveDaemonRecoversFromListenerFailuresWithoutAnotherLaunch() = runBlocking {
        val handles = mutableListOf<Handle>()
        val states = mutableListOf<String>()
        val recovered = CompletableDeferred<Unit>()
        var attempts = 0
        val supervisor = ProxyDaemonSupervisor(
            spec = ProxyDaemonSpec("daemon", listOf(8890, 8896)),
            startDaemon = {
                assertTrue(handles.none { it.isAlive })
                Handle().also(handles::add)
            },
            probePorts = { ++attempts !in listOf(2, 4, 5) },
            publish = {
                states += it.state
                if (it.state == "up" && attempts >= 6) recovered.complete(Unit)
            },
            healthCheckMs = 10L,
            pollMs = 1L,
            backoffMs = longArrayOf(1L),
        )
        val network = MutableStateFlow(ProxyNetworkState("wifi", true))
        val job = launch { supervisor.run(network) }
        try {
            withTimeout(2_000L) { recovered.await() }
            assertTrue(attempts >= 6)
            assertEquals(1, handles.size)
            assertEquals(listOf("starting", "up", "down", "up"), states)
        } finally { job.cancelAndJoin() }
        assertTrue(handles.none { it.isAlive })
    }

    @Test
    fun daemonSurvivesNetworkChangesAndRestartsOnlyAfterExit() = runBlocking {
        val wifi = ProxyNetworkState("wifi", true, 1L)
        val network = MutableStateFlow(wifi)
        val handles = mutableListOf<Handle>()
        val states = Channel<TunnelStatus>(Channel.UNLIMITED)
        val supervisor = ProxyDaemonSupervisor(
            spec = ProxyDaemonSpec("daemon", listOf(8890)),
            startDaemon = {
                assertTrue(handles.none { it.isAlive })
                Handle().also(handles::add)
            },
            probePorts = { true },
            publish = { if (it.state == "up" || it.state == "waiting-network") states.trySend(it) },
            debounceMs = 50L,
        )
        val job = launch { supervisor.run(network) }
        try {
            withTimeout(3_000L) {
                assertEquals(0, states.receive().restarts)
                network.value = ProxyNetworkState()
                yield()
                network.value = wifi.copy(key = "wifi-new-dns")
                delay(120L)
                assertEquals(1, handles.size)
                assertTrue(handles.first().isAlive)
                network.value = ProxyNetworkState("mobile", true, 2L)
                assertEquals(0, states.receive().restarts)
                assertEquals(1, handles.size)
                network.value = ProxyNetworkState()
                assertEquals("waiting-network", states.receive().state)
                assertTrue(handles.single().isAlive)
                network.value = wifi
                assertEquals(0, states.receive().restarts)
                network.value = ProxyNetworkState()
                assertEquals("waiting-network", states.receive().state)
                handles.single().exited.complete(Unit)
                delay(120)
                assertEquals(1, handles.size)
                network.value = wifi
                assertEquals(1, states.receive().restarts)
                assertEquals(2, handles.size)
            }
        } finally { job.cancelAndJoin() }
        assertTrue(handles.none { it.isAlive })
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
