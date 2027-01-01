package dev.omalauncher.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskBackendResolverTest {
    @Test
    fun probesOnlyKnownClaudeAndCodexAndPrefersClaude() {
        val probed = mutableListOf<String>()
        val result =
            resolveAssistantBackendWith(
                installedBins = listOf("agy", "opencode", "pi", "codex", "claude", "claude; rm -rf /"),
                timeoutMs = 3_000L,
            ) { bin ->
                probed += bin
                val output =
                    when (bin) {
                        "claude" -> "1.0.88 (Claude Code)"
                        "codex" -> "codex-cli 0.180.0"
                        else -> ""
                    }
                ProcessBuilder("/bin/sh", "-c", "printf '%s\\n' \"$output\"").redirectErrorStream(true).start()
            }

        assertEquals("claude" to "1.0.88", result)
        assertEquals(listOf("claude"), probed)
    }

    @Test
    fun fallsBackToCodexWhenClaudeIsTooOldOrFails() {
        val probed = mutableListOf<String>()
        val result =
            resolveAssistantBackendWith(
                installedBins = listOf("claude", "codex"),
                timeoutMs = 3_000L,
            ) { bin ->
                probed += bin
                val cmd =
                    when (bin) {
                        "claude" -> "printf '0.9.5 (Claude Code)\\n'"
                        "codex" -> "printf 'codex-cli 0.42.1\\n'"
                        else -> "exit 1"
                    }
                ProcessBuilder("/bin/sh", "-c", cmd).redirectErrorStream(true).start()
            }

        assertEquals("codex" to "0.42.1", result)
        assertEquals(listOf("claude", "codex"), probed)
    }

    @Test
    fun ignoresUnknownBinsAndNonZeroExitCodes() {
        val probed = mutableListOf<String>()
        val unknownOnly =
            resolveAssistantBackendWith(
                installedBins = listOf("agy", "opencode", "copilot", "pi"),
                timeoutMs = 1_000L,
            ) { bin ->
                probed += bin
                ProcessBuilder("/bin/sh", "-c", "printf '2.0.0\\n'").start()
            }
        assertNull(unknownOnly)
        assertTrue(probed.isEmpty())

        val failedExit =
            resolveAssistantBackendWith(
                installedBins = listOf("claude"),
                timeoutMs = 3_000L,
            ) {
                ProcessBuilder("/bin/sh", "-c", "printf '1.5.0\\n'; exit 1").redirectErrorStream(true).start()
            }
        assertNull(failedExit)
    }

    @Test
    fun killsHangingProbeOnTimeoutAndReturnsNull() {
        var spawned: Process? = null
        val result =
            resolveAssistantBackendWith(
                installedBins = listOf("claude"),
                timeoutMs = 150L,
            ) {
                ProcessBuilder("/bin/sh", "-c", "exec sleep 30").redirectErrorStream(true).start().also { spawned = it }
            }

        assertNull(result)
        assertFalse("timed out probe process must be terminated", spawned!!.isAlive)
    }

    @Test
    fun handlesLargeOutputStartFailureAndExtractsVersions() {
        val bigResult =
            resolveAssistantBackendWith(
                installedBins = listOf("claude"),
                timeoutMs = 3_000L,
            ) {
                ProcessBuilder(
                    "/bin/sh",
                    "-c",
                    "printf 'claude-code v2.3.4-beta\\n'; dd if=/dev/zero bs=1024 count=32 2>/dev/null | tr '\\0' 'a'",
                ).redirectErrorStream(true).start()
            }
        assertEquals("claude" to "2.3.4", bigResult)

        val failedStart =
            resolveAssistantBackendWith(
                installedBins = listOf("claude", "codex"),
                timeoutMs = 1_000L,
            ) {
                throw java.io.IOException("Linux is stopped")
            }
        assertNull(failedStart)

        assertEquals("1.2.3", extractCliVersion("1.2.3 (Claude Code)"))
        assertEquals("0.180.0", extractCliVersion("codex-cli 0.180.0"))
        assertEquals("2.0", extractCliVersion("v2.0"))
        assertNull(extractCliVersion("no version here"))
    }
}
