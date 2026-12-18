package dev.omalauncher.linux

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProxyBridgeTest {
    private class FakeHandle(
        private val onKill: () -> Unit,
    ) : TunnelProcessHandle {
        @Volatile private var alive = true

        override val isAlive: Boolean get() = alive

        override fun kill() {
            if (alive) {
                alive = false
                onKill()
            }
        }
    }

    private val sampleConfig =
        ProxyConfig(
            enabled = true,
            noProxy = ProxyConfig.DEFAULT_NO_PROXY,
            tunnels =
                listOf(
                    ProxyTunnelSpec(
                        name = "codex-agy",
                        localPorts = listOf(8890, 8896),
                        remoteHost = "127.0.0.1",
                        remotePort = 18888,
                        probeUrl = "https://example.com/",
                        routes = listOf(ProxyRoute("nl", "/cfg", "nl-host")),
                    ),
                ),
            wrappers =
                listOf(
                    ProxyWrapperSpec("codex", "/root/.local/share/mise/shims/codex", 8890),
                    ProxyWrapperSpec("agy", "/root/.local/share/mise/shims/agy", 8896),
                ),
        )

    @Test
    fun failsOverToSecondRouteWhenFirstProbeFailsAndKillsPreviousProcess() {
        val events = mutableListOf<String>()
        val spec =
            ProxyTunnelSpec(
                name = "codex-agy",
                localPorts = listOf(8890, 8896),
                remoteHost = "127.0.0.1",
                remotePort = 18888,
                probeUrl = "https://example.com/",
                routes =
                    listOf(
                        ProxyRoute("ipv6", "/cfg", "nl-preferred"),
                        ProxyRoute("ipv4", "/cfg", "nl-ipv4"),
                    ),
            )
        val (status, activeHandle) =
            runBlocking {
                ProxyTunnelRunner.selectRoute(
                    spec = spec,
                    startRoute = { r ->
                        events += "start:${r.name}"
                        FakeHandle { events += "kill:${r.name}" }
                    },
                    probeRoute = { r, _ -> r.name == "ipv4" },
                )
            }
        assertEquals("up", status.state)
        assertEquals("ipv4", status.activeRoute)
        assertEquals(listOf("start:ipv6", "kill:ipv6", "start:ipv4"), events)
        activeHandle?.kill()
        assertEquals(listOf("start:ipv6", "kill:ipv6", "start:ipv4", "kill:ipv4"), events)
    }

    @Test
    fun reportsErrorWhenAllRoutesFail() {
        val killed = mutableListOf<String>()
        val spec =
            ProxyTunnelSpec(
                name = "claude",
                localPorts = listOf(8888),
                remoteHost = "127.0.0.1",
                remotePort = 8888,
                probeUrl = null,
                routes = listOf(ProxyRoute("nl-jump", "/cfg", "claude-via-nl")),
            )
        val (status, activeHandle) =
            runBlocking {
                ProxyTunnelRunner.selectRoute(
                    spec = spec,
                    startRoute = { r -> FakeHandle { killed += r.name } },
                    probeRoute = { _, _ -> false },
                )
            }
        assertEquals("down", status.state)
        assertEquals(null, activeHandle)
        assertEquals(listOf("nl-jump"), killed)
    }

    @Test
    fun invalidConfigFileReportsErrorStatusWithoutThrowing() {
        val home = Files.createTempDirectory("oma-proxy").toFile()
        try {
            File(home, ProxyBridge.CONFIG_REL_PATH).apply {
                parentFile?.mkdirs()
                writeText("{broken")
            }
            val result = ProxyBridge.loadConfig(home)
            assertTrue(result.isFailure)
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun installWrappersWritesExecutableScriptsForClaudeCodexAndAgy() {
        val home = Files.createTempDirectory("oma-wrap").toFile()
        try {
            val cfg =
                ProxyConfig(
                    enabled = true,
                    noProxy = "localhost,127.0.0.1,::1,sberdevices.ru,.sberdevices.ru",
                    tunnels = emptyList(),
                    wrappers =
                        listOf(
                            ProxyWrapperSpec("claude", "/root/.local/share/mise/shims/claude", 8888),
                            ProxyWrapperSpec("codex", "/root/.local/share/mise/shims/codex", 8890),
                            ProxyWrapperSpec("agy", "/root/.local/share/mise/shims/agy", 8896),
                        ),
                )
            ProxyBridge.installWrappers(home, cfg)
            val agy = File(home, ".local/bin/agy")
            assertTrue(agy.isFile)
            assertTrue(agy.canExecute())
            assertTrue(agy.readText().contains("http://127.0.0.1:8896"))
            assertTrue(File(home, ".local/bin/claude").readText().contains("http://127.0.0.1:8888"))
            assertTrue(File(home, ".local/bin/codex").readText().contains("http://127.0.0.1:8890"))
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun reconcileKillsStaleHandleWhenUpstreamProbeFailsDespiteLocalPortOpen() {
        var killed = false
        val handle = FakeHandle { killed = true }
        val spec =
            ProxyTunnelSpec(
                name = "claude",
                localPorts = listOf(8888),
                remoteHost = "127.0.0.1",
                remotePort = 8888,
                probeUrl = "https://example.com/",
                routes = listOf(ProxyRoute("nl-jump", "/cfg", "claude-via-nl")),
            )
        val ok =
            ProxyTunnelRunner.reconcileHandle(
                spec = spec,
                handle = handle,
                tcpCheck = { true },
                httpCheck = { _, _ -> false },
            )
        assertEquals(false, ok)
        assertTrue(killed)
    }

    @Test
    fun keepsTheConnectFailureInRouteDiagnostics() = runBlocking {
        val spec =
            ProxyTunnelSpec(
                "test",
                listOf(8888),
                "127.0.0.1",
                8888,
                "https://example.com/",
                listOf(ProxyRoute("mobile", "/cfg", "mobile")),
            )
        var killed = false
        val (status, handle) =
            ProxyTunnelRunner.selectRoute(
                spec,
                startRoute = { FakeHandle { killed = true } },
                probeRoute = { _, _ -> error("CONNECT timed out") },
            )
        assertEquals(null, handle)
        assertTrue(killed)
        assertTrue(status.lastError.orEmpty().contains("CONNECT timed out"))
    }

    @Test
    fun readinessReturnsNotRequiredWhenDisabledOrBinHasNoWrapper() = runBlocking {
        val gate = ProxyReadinessCoordinator()
        assertTrue(gate.isReadyOrNotRequired("agy"))
        assertEquals(ProxyReadiness.NotRequired, gate.awaitReadyForBin("agy", 500L))

        gate.configure(sampleConfig.copy(enabled = false))
        assertTrue(gate.isReadyOrNotRequired("agy"))
        assertEquals(ProxyReadiness.NotRequired, gate.awaitReadyForBin("agy", 500L))

        gate.configure(sampleConfig)
        assertTrue(gate.isReadyOrNotRequired("claude"))
        assertEquals(ProxyReadiness.NotRequired, gate.awaitReadyForBin("claude", 500L))
    }

    @Test
    fun readinessWaitsForUpAndWakesSupervisor() = runBlocking {
        val gate = ProxyReadinessCoordinator()
        val wakes = gate.configure(sampleConfig)
        assertFalse(gate.isReadyOrNotRequired("agy"))

        val waiter = async { gate.awaitReadyForBin("agy", 2_000L) }
        val woke = wakes.getValue("codex-agy").receive()
        assertEquals(Unit, woke)
        gate.publish(TunnelStatus("codex-agy", "up", "nl", listOf(8890, 8896)))
        assertEquals(ProxyReadiness.Ready, waiter.await())
        assertTrue(gate.isReadyOrNotRequired("agy"))
        assertEquals(ProxyReadiness.Ready, gate.awaitReadyForBin("agy", 10L))
    }

    @Test
    fun readinessReturnsImmediatelyOnWaitingNetworkAndReportsTimeoutReason() = runBlocking {
        val gate = ProxyReadinessCoordinator()
        gate.configure(sampleConfig)
        gate.publish(TunnelStatus("codex-agy", "waiting-network", null, listOf(8890, 8896)))
        val offline = gate.awaitReadyForBin("agy", 5_000L)
        assertTrue(offline is ProxyReadiness.Unavailable)
        assertTrue((offline as ProxyReadiness.Unavailable).reason.contains("no network"))

        gate.publish(TunnelStatus("codex-agy", "down", null, listOf(8890, 8896), lastError = "nl: connection refused"))
        val timedOut = gate.awaitReadyForBin("agy", 60L)
        assertTrue(timedOut is ProxyReadiness.Unavailable)
        assertTrue((timedOut as ProxyReadiness.Unavailable).reason.contains("connection refused"))
    }

    @Test
    fun readinessAbortsWhenProxyStops() = runBlocking {
        val gate = ProxyReadinessCoordinator()
        gate.configure(sampleConfig)
        val waiter = async { gate.awaitReadyForBin("agy", 5_000L) }
        delay(30L)
        gate.reset()
        val res = waiter.await()
        assertTrue(res is ProxyReadiness.Unavailable)
        assertTrue((res as ProxyReadiness.Unavailable).reason.contains("stopped"))
    }

    @Test
    fun readinessTracksDaemonPortsAndSupervisorRestartsAfterExit() = runBlocking {
        val daemonSpec = ProxyDaemonSpec("exec lazy-proxy daemon", listOf(8888, 8890, 8896))
        val daemonConfig =
            ProxyConfig(
                enabled = true,
                noProxy = ProxyConfig.DEFAULT_NO_PROXY,
                tunnels = emptyList(),
                wrappers =
                    listOf(
                        ProxyWrapperSpec("claude", "/root/.local/share/mise/shims/claude", 8888),
                        ProxyWrapperSpec("agy", "/root/.local/share/mise/shims/agy", 8896),
                    ),
                daemon = daemonSpec,
            )
        val gate = ProxyReadinessCoordinator()
        val wakes = gate.configure(daemonConfig)
        assertFalse(gate.isReadyOrNotRequired("agy"))
        assertTrue(gate.isReadyOrNotRequired("other"))

        val exits = mutableListOf<CompletableDeferred<Unit>>()
        var starts = 0
        val states = mutableListOf<String>()
        val secondUp = CompletableDeferred<Unit>()
        val supervisor =
            ProxyDaemonSupervisor(
                spec = daemonSpec,
                startDaemon = {
                    val idx = ++starts
                    val exit = CompletableDeferred<Unit>()
                    exits += exit
                    object : TunnelProcessHandle {
                        @Volatile private var alive = true

                        override val isAlive: Boolean get() = alive && !exit.isCompleted

                        override val diagnostic: String? get() = if (idx == 1) "boom" else null

                        override fun kill() {
                            alive = false
                            exit.complete(Unit)
                        }

                        override suspend fun awaitExit() = exit.await()
                    }
                },
                probePorts = { true },
                publish = { status ->
                    states += status.state
                    gate.publish(status)
                    if (status.state == "up" && status.restarts >= 1) secondUp.complete(Unit)
                },
                wake = wakes[PROXY_DAEMON_NAME],
                pollMs = 10L,
                backoffMs = longArrayOf(20L),
            )

        val network = MutableStateFlow(ProxyNetworkState("wifi", true))
        val job = launch { supervisor.run(network) }
        try {
            assertEquals(ProxyReadiness.Ready, gate.awaitReadyForBin("agy", 2_000L))
            assertTrue(gate.isReadyOrNotRequired("claude"))
            assertEquals(1, starts)

            exits[0].complete(Unit)
            secondUp.await()
            assertEquals(2, starts)
            assertTrue(states.contains("restarting"))
            assertTrue(gate.isReadyOrNotRequired("agy"))
        } finally {
            job.cancelAndJoin()
        }
    }
}
