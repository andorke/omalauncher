package dev.omalauncher.assistant

import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.voice.ApprovalMode
import org.json.JSONObject
import java.io.File
import java.net.URI

enum class TaskExecutionProfile {
    SNAPSHOT_ONLY,
    RESTRICTED_RESEARCH,
}

data class ProtocolToolRequest(
    val toolName: String,
    val method: String = "",
    val inputJson: JSONObject = JSONObject(),
    val targetPath: String? = null,
    val targetUrl: String? = null,
    val chatApprovalMode: ApprovalMode = ApprovalMode.Auto,
)

sealed class PolicyVerdict {
    data object Allow : PolicyVerdict()

    data class Deny(
        val reason: String,
    ) : PolicyVerdict()
}

sealed class BackendCapability {
    data class Verified(
        val bin: String,
        val version: String,
        val profile: TaskExecutionProfile,
        val sandboxDir: String,
        val command: String,
        val disallowedTools: Set<String>,
        val mcpDisabled: Boolean,
        val threadConfig: Map<String, Any> = emptyMap(),
        val systemPrompt: String = "",
        val guestSandboxDir: String = sandboxDir,
        val allowWebResearch: Boolean = false,
    ) : BackendCapability()

    data class Unverified(
        val bin: String,
        val reason: String,
    ) : BackendCapability()
}

object TaskRunPolicy {
    const val MIN_CLAUDE_VERSION = "1.0.0"
    const val MIN_CODEX_VERSION = "0.1.0"
    const val GUEST_SANDBOX_DIR = "${Proot.GUEST_RUNTIME_DIR}/task-sandbox"

    private val CLAUDE_FORBIDDEN_ALL =
        setOf(
            "Bash",
            "Edit",
            "Write",
            "MultiEdit",
            "NotebookEdit",
            "NotebookRead",
            "Task",
            "Agent",
            "TodoWrite",
            "TaskCreate",
            "TaskUpdate",
            "TaskList",
            "TaskGet",
            "Read",
            "Glob",
            "Grep",
            "LS",
            "WebSearch",
            "WebFetch",
            "Skill",
            "SlashCommand",
        )

    private val CLAUDE_FORBIDDEN_RESEARCH =
        setOf(
            "Bash",
            "Edit",
            "Write",
            "MultiEdit",
            "NotebookEdit",
            "NotebookRead",
            "Task",
            "Agent",
            "TodoWrite",
            "TaskCreate",
            "TaskUpdate",
            "TaskList",
            "TaskGet",
            "Glob",
            "Grep",
            "LS",
            "Skill",
            "SlashCommand",
        )

    private val RESTRICTED_SANDBOX_READ_TOOLS = setOf("Read", "read_file")
    private val WEB_RESEARCH_TOOLS = setOf("WebSearch", "WebFetch", "web_search", "web_fetch")
    private val WEB_FETCH_TOOLS = setOf("WebFetch", "web_fetch")

    fun verifyBackend(
        bin: String,
        detectedVersion: String?,
        profile: TaskExecutionProfile,
        sandboxDir: String,
        systemPrompt: String,
        allowWebResearch: Boolean = false,
        guestSandboxDir: String? = null,
    ): BackendCapability {
        val cleanBin = bin.trim().lowercase()
        val cleanSandbox = sandboxDir.trim()
        if (!isValidAbsolutePath(cleanSandbox)) {
            return BackendCapability.Unverified(cleanBin, "invalid_sandbox_dir")
        }
        val effectiveGuestSandbox = guestSandboxDir?.trim() ?: cleanSandbox
        if (!isValidAbsolutePath(effectiveGuestSandbox)) {
            return BackendCapability.Unverified(cleanBin, "invalid_guest_sandbox_dir")
        }
        return when (cleanBin) {
            "claude" -> {
                val version = detectedVersion?.trim().orEmpty()
                if (!isVersionAtLeast(version, MIN_CLAUDE_VERSION)) {
                    return BackendCapability.Unverified(cleanBin, "unsupported_claude_version:${version.ifEmpty { "unknown" }}")
                }
                val webFlag = profile == TaskExecutionProfile.RESTRICTED_RESEARCH && allowWebResearch
                val disallowed =
                    when (profile) {
                        TaskExecutionProfile.SNAPSHOT_ONLY -> CLAUDE_FORBIDDEN_ALL
                        TaskExecutionProfile.RESTRICTED_RESEARCH ->
                            if (webFlag) CLAUDE_FORBIDDEN_RESEARCH else CLAUDE_FORBIDDEN_RESEARCH + setOf("WebSearch", "WebFetch")
                    }
                val toolsArg =
                    when (profile) {
                        TaskExecutionProfile.SNAPSHOT_ONLY -> ""
                        TaskExecutionProfile.RESTRICTED_RESEARCH ->
                            if (webFlag) "Read,WebSearch,WebFetch" else "Read"
                    }
                val permissionArgs =
                    when (profile) {
                        TaskExecutionProfile.SNAPSHOT_ONLY ->
                            "--permission-mode dontAsk --permission-prompt-tool stdio"
                        TaskExecutionProfile.RESTRICTED_RESEARCH ->
                            "--permission-mode default --permission-prompt-tool stdio"
                    }
                val command =
                    "cd ${shellQuote(effectiveGuestSandbox)} && exec claude -p " +
                        "--input-format stream-json --output-format stream-json --verbose --include-partial-messages " +
                        "--append-system-prompt ${shellQuote(systemPrompt)} " +
                        "--tools ${shellQuote(toolsArg)} " +
                        "--disallowedTools ${shellQuote(disallowed.sorted().joinToString(","))} " +
                        "--strict-mcp-config --mcp-config ${shellQuote("{\"mcpServers\":{}}")} " +
                        permissionArgs
                BackendCapability.Verified(
                    bin = cleanBin,
                    version = version,
                    profile = profile,
                    sandboxDir = cleanSandbox,
                    command = command,
                    disallowedTools = disallowed,
                    mcpDisabled = true,
                    systemPrompt = systemPrompt,
                    guestSandboxDir = effectiveGuestSandbox,
                    allowWebResearch = webFlag,
                )
            }

            "codex" -> {
                val version = detectedVersion?.trim().orEmpty()
                if (!isVersionAtLeast(version, MIN_CODEX_VERSION)) {
                    return BackendCapability.Unverified(cleanBin, "unsupported_codex_version:${version.ifEmpty { "unknown" }}")
                }
                val webFlag = profile == TaskExecutionProfile.RESTRICTED_RESEARCH && allowWebResearch
                val webSearchMode = if (webFlag) "live" else "disabled"
                val command =
                    "cd ${shellQuote(effectiveGuestSandbox)} && exec codex app-server " +
                        "-c ${shellQuote("sandbox_mode=\"read-only\"")} " +
                        "-c ${shellQuote("approval_policy=\"untrusted\"")} " +
                        "-c ${shellQuote("mcp_servers={}")} " +
                        "-c ${shellQuote("web_search=\"$webSearchMode\"")} " +
                        "-c ${shellQuote("features.web_search=$webFlag")}"
                val threadConfig =
                    mapOf(
                        "cwd" to effectiveGuestSandbox,
                        "sandbox" to "read-only",
                        "approvalPolicy" to "untrusted",
                        "ephemeral" to true,
                        "developerInstructions" to systemPrompt,
                        "mcpServers" to emptyMap<String, Any>(),
                        "allowWebSearch" to webFlag,
                        "config" to
                            mapOf(
                                "sandbox_mode" to "read-only",
                                "approval_policy" to "untrusted",
                                "mcp_servers" to emptyMap<String, Any>(),
                                "web_search" to webSearchMode,
                                "features" to mapOf("web_search" to webFlag),
                            ),
                    )
                BackendCapability.Verified(
                    bin = cleanBin,
                    version = version,
                    profile = profile,
                    sandboxDir = cleanSandbox,
                    command = command,
                    disallowedTools = setOf("Bash", "Shell", "commandExecution", "fileChange", "Edit", "Write", "MCP"),
                    mcpDisabled = true,
                    threadConfig = threadConfig,
                    systemPrompt = systemPrompt,
                    guestSandboxDir = effectiveGuestSandbox,
                    allowWebResearch = webFlag,
                )
            }

            else -> BackendCapability.Unverified(cleanBin, "unverified_backend_protocol:$cleanBin")
        }
    }

    internal fun bindToGuestSandbox(
        capability: BackendCapability.Verified,
        guestDir: String = GUEST_SANDBOX_DIR,
    ): BackendCapability.Verified? =
        verifyBackend(
            bin = capability.bin,
            detectedVersion = capability.version,
            profile = capability.profile,
            sandboxDir = capability.sandboxDir,
            systemPrompt = capability.systemPrompt,
            allowWebResearch = capability.allowWebResearch,
            guestSandboxDir = guestDir,
        ) as? BackendCapability.Verified

    fun evaluateRequest(
        capability: BackendCapability,
        request: ProtocolToolRequest,
        allowWebResearch: Boolean,
    ): PolicyVerdict {
        if (capability !is BackendCapability.Verified) {
            return PolicyVerdict.Deny("backend_unverified")
        }
        if (capability.profile == TaskExecutionProfile.SNAPSHOT_ONLY) {
            return PolicyVerdict.Deny("snapshot_only_forbids_tools:${request.toolName.ifEmpty { request.method }}")
        }
        val tool = request.toolName.trim()
        val method = request.method.trim()
        if (
            tool.startsWith("mcp__", ignoreCase = true) ||
            tool.startsWith("codex:mcp:", ignoreCase = true) ||
            tool.startsWith("codex:tool:", ignoreCase = true) ||
            method.startsWith("mcp/", ignoreCase = true)
        ) {
            return PolicyVerdict.Deny("mcp_disabled")
        }
        if (method == "item/commandExecution/requestApproval" || method == "item/fileChange/requestApproval") {
            return PolicyVerdict.Deny("codex_exec_and_file_change_forbidden:$method")
        }
        if (tool in capability.disallowedTools || tool.equals("Bash", ignoreCase = true) || tool.equals("Shell", ignoreCase = true)) {
            return PolicyVerdict.Deny("tool_forbidden:$tool")
        }
        if (tool in WEB_RESEARCH_TOOLS) {
            if (!allowWebResearch) {
                return PolicyVerdict.Deny("web_research_not_permitted")
            }
            val url = request.targetUrl ?: request.inputJson.optString("url").takeIf { it.isNotBlank() }
            if (tool in WEB_FETCH_TOOLS) {
                if (url == null || !isSafePublicHttpsUrl(url)) {
                    return PolicyVerdict.Deny("unsafe_url:${url ?: "missing"}")
                }
            } else if (url != null && !isSafePublicHttpsUrl(url)) {
                return PolicyVerdict.Deny("unsafe_url:$url")
            }
            return PolicyVerdict.Allow
        }
        if (tool in RESTRICTED_SANDBOX_READ_TOOLS) {
            val path =
                request.targetPath
                    ?: request.inputJson.optString("file_path").takeIf { it.isNotBlank() }
                    ?: request.inputJson.optString("path").takeIf { it.isNotBlank() }
                    ?: return PolicyVerdict.Deny("missing_read_path")
            return if (isPathInsideSandbox(path, capability.guestSandboxDir)) {
                PolicyVerdict.Allow
            } else {
                PolicyVerdict.Deny("path_outside_sandbox:$path")
            }
        }
        return PolicyVerdict.Deny("tool_not_in_allowlist:${tool.ifEmpty { method }}")
    }

    fun isPathInsideSandbox(
        path: String,
        sandboxDir: String,
    ): Boolean {
        if (path.isBlank() || '\u0000' in path || '\\' in path) return false
        return runCatching {
            val sandboxNormalized = File(sandboxDir).toPath().normalize()
            val rawFile = File(path)
            val resolved =
                if (rawFile.isAbsolute) {
                    rawFile.toPath().normalize()
                } else {
                    sandboxNormalized.resolve(path).normalize()
                }
            resolved.startsWith(sandboxNormalized) && resolved != sandboxNormalized
        }.getOrDefault(false)
    }

    fun isSafePublicHttpsUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        val rawHost = uri.host?.lowercase()?.trim() ?: return false
        val host = rawHost.removePrefix("[").removeSuffix("]")
        if (host.isEmpty() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) return false
        if (host == "::1" || host == "::" || host == "0.0.0.0" || host.startsWith("127.")) return false
        if (host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.") || host.startsWith("0.")) return false
        if (host.startsWith("172.")) {
            val second = host.removePrefix("172.").substringBefore('.').toIntOrNull()
            if (second != null && second in 16..31) return false
        }
        if (host.startsWith("100.")) {
            val second = host.removePrefix("100.").substringBefore('.').toIntOrNull()
            if (second != null && second in 64..127) return false
        }
        if (':' in host) {
            if (host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80") || host.startsWith("::ffff:")) return false
        }
        if ('.' !in host && ':' !in host) return false
        return true
    }

    private fun isValidAbsolutePath(path: String): Boolean =
        path.isNotEmpty() &&
            path.startsWith("/") &&
            '\u0000' !in path &&
            '\\' !in path &&
            ".." !in path.split('/')

    fun isVersionAtLeast(
        actual: String,
        minimum: String,
    ): Boolean {
        val actualParts = parseVersionParts(actual) ?: return false
        val minParts = parseVersionParts(minimum) ?: return false
        val len = maxOf(actualParts.size, minParts.size)
        for (i in 0 until len) {
            val a = actualParts.getOrElse(i) { 0 }
            val m = minParts.getOrElse(i) { 0 }
            if (a != m) return a > m
        }
        return true
    }

    private fun parseVersionParts(raw: String): List<Int>? {
        val match = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""").find(raw) ?: return null
        return listOf(
            match.groupValues[1].toInt(),
            match.groupValues[2].toInt(),
            match.groupValues[3].toIntOrNull() ?: 0,
        )
    }
}
