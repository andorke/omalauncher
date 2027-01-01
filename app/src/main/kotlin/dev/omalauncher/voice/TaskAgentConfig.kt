package dev.omalauncher.voice

import dev.omalauncher.linux.Proot
import java.io.File

internal class TaskAgentConfig(
    val bin: String,
    val guestSandboxDir: String,
    val hostSandboxDir: File,
    val systemPrompt: String,
    val command: String,
    val threadConfig: Map<String, Any> = emptyMap(),
) {
    internal fun link(write: (String) -> Unit): AgentLink {
        val link =
            when (bin) {
                "claude" -> ClaudeLink(write, voicePrompt = systemPrompt, deviceControl = false)
                "codex" ->
                    CodexLink(
                        write = write,
                        cwd = guestSandboxDir,
                        voicePrompt = systemPrompt,
                        deviceControl = false,
                        ephemeral = true,
                        fastCall = false,
                        threadConfig = threadConfig,
                    )
                else -> error("Unsupported task agent: $bin")
            }
        link.guarded = true
        return link
    }

    internal fun process(proot: Proot): ProcessBuilder {
        check(isValidGuestPath(guestSandboxDir)) { "Invalid guest sandbox directory" }
        check(hostSandboxDir.isDirectory) { "Sandbox directory does not exist" }
        val canonicalHost = hostSandboxDir.canonicalFile
        check(canonicalHost.isDirectory) { "Sandbox directory is not accessible" }
        return proot.boundProcess(
            script = command,
            keepChildren = false,
            privateBinds = listOf(guestSandboxDir to canonicalHost),
        ).apply {
            redirectErrorStream(false)
        }
    }

    companion object {
        internal fun isValidGuestPath(path: String): Boolean =
            path.isNotEmpty() &&
                path.startsWith("/") &&
                '\u0000' !in path &&
                '\\' !in path &&
                ".." !in path.split('/')
    }
}
