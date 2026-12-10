package dev.omalauncher.linux

import android.content.Context
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object DeviceGuestAssets {
    const val PHONE_MCP_SERVER_NAME = "omalauncher-phone"
    const val PHONE_MCP_COMMAND = "/usr/local/bin/omalauncher-phone-mcp"
    const val MCP_SERVER_NAME = "omalauncher-device"
    const val MCP_COMMAND = "/usr/local/bin/omalauncher-device-mcp"
    const val SUBAGENT_NAME = "android-operator"

    const val AGY_PHONE_PLUGIN_JSON = ".gemini/config/plugins/omalauncher-phone/plugin.json"
    const val AGY_PHONE_MCP_CONFIG = ".gemini/config/plugins/omalauncher-phone/mcp_config.json"

    const val AGY_PLUGIN_JSON = ".gemini/config/plugins/omalauncher-device/plugin.json"
    const val AGY_MCP_CONFIG = ".gemini/config/plugins/omalauncher-device/mcp_config.json"
    const val AGY_SKILL = ".gemini/config/plugins/omalauncher-device/skills/android-device-control/SKILL.md"
    const val AGY_AGENT = ".gemini/config/agents/android-operator.md"

    const val CODEX_SKILL = ".codex/skills/android-device-control/SKILL.md"
    const val CODEX_AGENT = ".codex/agents/android-operator.toml"

    const val CLAUDE_MCP_CONFIG = "/etc/omalauncher/mcp.json"
    const val CLAUDE_SKILL = ".claude/skills/android-device-control/SKILL.md"
    const val CLAUDE_AGENT = ".claude/agents/android-operator.md"

    private const val SKILL_ASSET = "device-control/SKILL.md"
    private const val AGENT_ASSET = "device-control/android-operator.md"
    private const val AGENT_DESCRIPTION =
        "Fallback Android UI operator that drives apps on this phone through omalauncher-device MCP tools only when no native MCP, API, or CLI covers the task."

    private val CLAUDE_AGENT_TOOLS =
        listOf(
            "Read",
            "mcp__omalauncher-device__device_start",
            "mcp__omalauncher-device__device_observe",
            "mcp__omalauncher-device__device_tap",
            "mcp__omalauncher-device__device_type",
            "mcp__omalauncher-device__device_swipe",
            "mcp__omalauncher-device__device_key",
            "mcp__omalauncher-device__device_open",
            "mcp__omalauncher-device__device_ask_user",
            "mcp__omalauncher-device__device_wait",
            "mcp__omalauncher-device__device_hold",
            "mcp__omalauncher-device__device_finish",
        )

    private val PHONE_PATHS: Set<String> =
        linkedSetOf(
            AGY_PHONE_PLUGIN_JSON,
            AGY_PHONE_MCP_CONFIG,
            CLAUDE_MCP_CONFIG,
        )

    private val DEVICE_PATHS: Set<String> =
        linkedSetOf(
            AGY_PLUGIN_JSON,
            AGY_MCP_CONFIG,
            AGY_SKILL,
            AGY_AGENT,
            CODEX_SKILL,
            CODEX_AGENT,
            CLAUDE_SKILL,
            CLAUDE_AGENT,
        )

    fun paths(available: Boolean): Set<String> = if (available) PHONE_PATHS + DEVICE_PATHS else PHONE_PATHS

    fun managed(
        context: Context,
        proot: Proot,
        available: Boolean,
    ): List<Managed> {
        val items =
            mutableListOf(
                Managed.text(targetFile(proot, AGY_PHONE_PLUGIN_JSON), Policy.Owned) { renderPhonePluginJson() },
                Managed.text(targetFile(proot, AGY_PHONE_MCP_CONFIG), Policy.Owned) { renderPhoneMcpConfigJson() },
                Managed.text(targetFile(proot, CLAUDE_MCP_CONFIG), Policy.Owned) { renderClaudeMcpConfigJson(available) },
            )
        if (!available) return items
        val readOperator = { context.assets.open(AGENT_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() } }
        items +=
            listOf(
                Managed.text(targetFile(proot, AGY_PLUGIN_JSON), Policy.Owned) { renderPluginJson() },
                Managed.text(targetFile(proot, AGY_MCP_CONFIG), Policy.Owned) { renderMcpConfigJson() },
                Managed.asset(context, SKILL_ASSET, targetFile(proot, AGY_SKILL), Policy.Owned),
                Managed.text(targetFile(proot, AGY_AGENT), Policy.Owned) { renderAgyAgentMarkdown(readOperator()) },
                Managed.asset(context, SKILL_ASSET, targetFile(proot, CODEX_SKILL), Policy.Owned),
                Managed.text(targetFile(proot, CODEX_AGENT), Policy.Owned) { renderCodexAgentToml(readOperator()) },
                Managed.asset(context, SKILL_ASSET, targetFile(proot, CLAUDE_SKILL), Policy.Owned),
                Managed.text(targetFile(proot, CLAUDE_AGENT), Policy.Owned) { renderClaudeAgentMarkdown(readOperator()) },
            )
        return items
    }

    internal fun renderPhonePluginJson(): String =
        JSONObject()
            .put("name", PHONE_MCP_SERVER_NAME)
            .put("version", "1.0.0")
            .put("description", "Native Android phone data and controls MCP server for Omalauncher")
            .toString(2) + "\n"

    internal fun renderPhoneMcpConfigJson(): String =
        JSONObject()
            .put(
                "mcpServers",
                JSONObject().put(
                    PHONE_MCP_SERVER_NAME,
                    JSONObject()
                        .put("command", PHONE_MCP_COMMAND)
                        .put("args", JSONArray()),
                ),
            ).toString(2) + "\n"

    internal fun renderClaudeMcpConfigJson(deviceControl: Boolean): String {
        val servers =
            JSONObject().put(
                PHONE_MCP_SERVER_NAME,
                JSONObject()
                    .put("command", PHONE_MCP_COMMAND)
                    .put("args", JSONArray()),
            )
        if (deviceControl) {
            servers.put(
                MCP_SERVER_NAME,
                JSONObject()
                    .put("command", MCP_COMMAND)
                    .put("args", JSONArray()),
            )
        }
        return JSONObject().put("mcpServers", servers).toString(2) + "\n"
    }

    internal fun renderPluginJson(): String =
        JSONObject()
            .put("name", MCP_SERVER_NAME)
            .put("version", "1.0.0")
            .put("description", "Android device control MCP server and android-operator skill for Omalauncher")
            .toString(2) + "\n"

    internal fun renderMcpConfigJson(): String =
        JSONObject()
            .put(
                "mcpServers",
                JSONObject().put(
                    MCP_SERVER_NAME,
                    JSONObject()
                        .put("command", MCP_COMMAND)
                        .put("args", JSONArray()),
                ),
            ).toString(2) + "\n"

    internal fun renderAgyAgentMarkdown(body: String): String =
        buildString {
            append("---\n")
            append("name: $SUBAGENT_NAME\n")
            append("description: $AGENT_DESCRIPTION\n")
            append("---\n\n")
            append(body.trim())
            append('\n')
        }

    internal fun renderClaudeAgentMarkdown(body: String): String =
        buildString {
            append("---\n")
            append("name: $SUBAGENT_NAME\n")
            append("description: $AGENT_DESCRIPTION\n")
            append("maxTurns: 25\n")
            append("tools: ${CLAUDE_AGENT_TOOLS.joinToString(", ")}\n")
            append("---\n\n")
            append(body.trim())
            append('\n')
        }

    internal fun renderCodexAgentToml(body: String): String =
        buildString {
            append("name = \"$SUBAGENT_NAME\"\n")
            append("description = \"${escapeTomlBasicString(AGENT_DESCRIPTION)}\"\n")
            append("developer_instructions = \"\"\"\n")
            append(escapeTomlMultilineBasicString(body.trim()))
            append("\n\"\"\"\n")
        }

    private fun targetFile(
        proot: Proot,
        path: String,
    ): File = if (path.startsWith("/")) File(proot.rootfs, path.removePrefix("/")) else File(proot.home, path)

    private fun escapeTomlBasicString(raw: String): String =
        raw
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", "\\r")
            .replace("\n", "\\n")
            .replace("\t", "\\t")

    private fun escapeTomlMultilineBasicString(raw: String): String {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")
        val sb = StringBuilder(normalized.length + 16)
        var quoteRun = 0
        for (ch in normalized) {
            if (ch == '"') {
                quoteRun++
                if (quoteRun == 3) {
                    sb.append("\\\"")
                    quoteRun = 0
                } else {
                    sb.append('"')
                }
            } else {
                quoteRun = 0
                if (ch == '\\') sb.append("\\\\") else sb.append(ch)
            }
        }
        if (sb.endsWith("\"")) {
            sb.setLength(sb.length - 1)
            sb.append("\\\"")
        }
        return sb.toString()
    }
}
