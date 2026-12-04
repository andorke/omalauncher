package dev.omalauncher.linux

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
        val spec = ProxyTunnelSpec(
            "test", listOf(8888), "127.0.0.1", 8888, "https://example.com/",
            listOf(ProxyRoute("mobile", "/cfg", "mobile")),
        )
        var killed = false
        val (status, handle) = ProxyTunnelRunner.selectRoute(
            spec,
            startRoute = { FakeHandle { killed = true } },
            probeRoute = { _, _ -> error("CONNECT timed out") },
        )
        assertEquals(null, handle)
        assertTrue(killed)
        assertTrue(status.lastError.orEmpty().contains("CONNECT timed out"))
    }
}
