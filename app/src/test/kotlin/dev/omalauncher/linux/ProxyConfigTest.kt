package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyConfigTest {
    @Test
    fun parsesMultiRouteTunnelAndWrappersIncludingAgy() {
        val raw =
            """
            {
              "enabled": true,
              "noProxy": "localhost,127.0.0.1,::1,sberdevices.ru,.sberdevices.ru",
              "tunnels": [
                {
                  "name": "claude",
                  "localPorts": [8888],
                  "remoteHost": "127.0.0.1",
                  "remotePort": 8888,
                  "probeUrl": "https://example.com/",
                  "routes": [
                    {"name": "nl-jump", "sshConfig": "/root/.config/omalauncher/proxy/ssh_config", "host": "claude-via-nl"}
                  ]
                },
                {
                  "name": "codex-agy",
                  "localPorts": [8890, 8896],
                  "remoteHost": "127.0.0.1",
                  "remotePort": 18888,
                  "probeUrl": "https://example.com/",
                  "routes": [
                    {"name": "ipv6", "sshConfig": "/root/.config/omalauncher/proxy/ssh_config", "host": "nl-preferred"},
                    {"name": "ipv4", "sshConfig": "/root/.config/omalauncher/proxy/ssh_config", "host": "nl-ipv4"},
                    {"name": "via-usa", "sshConfig": "/root/.config/omalauncher/proxy/ssh_config", "host": "nl-via-usa"}
                  ]
                }
              ],
              "wrappers": [
                {"bin": "claude", "target": "/root/.local/share/mise/shims/claude", "port": 8888},
                {"bin": "codex", "target": "/root/.local/share/mise/shims/codex", "port": 8890},
                {"bin": "agy", "target": "/root/.local/share/mise/shims/agy", "port": 8896}
              ]
            }
            """.trimIndent()
        val cfg = ProxyConfig.parse(raw).getOrThrow()
        assertTrue(cfg.enabled)
        assertEquals(2, cfg.tunnels.size)
        val codexAgy = cfg.tunnels[1]
        assertEquals(listOf(8890, 8896), codexAgy.localPorts)
        assertEquals(3, codexAgy.routes.size)

        val cmd = ProxyConfig.sshCommand(codexAgy, codexAgy.routes[0])
        assertTrue(cmd.contains("-L 127.0.0.1:8890:127.0.0.1:18888"))
        assertTrue(cmd.contains("-L 127.0.0.1:8896:127.0.0.1:18888"))
        assertTrue(cmd.contains("ExitOnForwardFailure=yes"))
        assertTrue(cmd.contains("nl-preferred"))

        val agyWrapper = ProxyConfig.wrapperScript(cfg.wrappers[2], cfg.noProxy)
        assertTrue(agyWrapper.contains("http://127.0.0.1:8896"))
        assertTrue(agyWrapper.contains("NO_PROXY="))
        assertTrue(agyWrapper.contains("sberdevices.ru"))
        assertTrue(agyWrapper.contains("exec '/root/.local/share/mise/shims/agy' \"\$@\""))
    }

    @Test
    fun rejectsInvalidJsonBadPortsAndUnsafeWrapperNames() {
        assertTrue(ProxyConfig.parse("{not-json").isFailure)
        assertTrue(
            ProxyConfig.parse(
                """{"enabled":true,"tunnels":[{"name":"bad","localPorts":[0],"remoteHost":"127.0.0.1","remotePort":8888,"routes":[{"name":"r","sshConfig":"/x","host":"h"}]}]}""",
            ).isFailure,
        )
        assertTrue(
            ProxyConfig.parse(
                """{"enabled":true,"tunnels":[],"wrappers":[{"bin":"../evil","target":"/bin/sh","port":8888}]}""",
            ).isFailure,
        )
    }

    @Test
    fun parsesDaemonConfigAndRejectsInvalidDaemonEntries() {
        val raw =
            """
            {
              "enabled": true,
              "daemon": {
                "command": "exec python3 /root/.local/bin/lazy-proxy daemon",
                "ports": [8888, 8890, 8896]
              },
              "wrappers": [
                {"bin": "agy", "target": "/root/.local/share/mise/shims/agy", "port": 8896}
              ]
            }
            """.trimIndent()
        val cfg = ProxyConfig.parse(raw).getOrThrow()
        assertTrue(cfg.enabled)
        assertEquals(emptyList<ProxyTunnelSpec>(), cfg.tunnels)
        assertEquals("exec python3 /root/.local/bin/lazy-proxy daemon", cfg.daemon?.command)
        assertEquals(listOf(8888, 8890, 8896), cfg.daemon?.ports)

        assertTrue(ProxyConfig.parse("""{"enabled":true,"daemon":{"command":"","ports":[8896]}}""").isFailure)
        assertTrue(ProxyConfig.parse("""{"enabled":true,"daemon":{"command":"exec p","ports":[]}}""").isFailure)
        assertTrue(ProxyConfig.parse("""{"enabled":true,"daemon":{"command":"exec p","ports":[70000]}}""").isFailure)
        assertTrue(ProxyConfig.parse("""{"enabled":true,"daemon":"invalid"}""").isFailure)
    }
}
