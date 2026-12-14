package dev.omalauncher.linux

import dev.omalauncher.voice.VOICE_PROMPT
import dev.omalauncher.widgets.BuildLimits
import dev.omalauncher.widgets.WidgetEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeviceGuestAssetsTest {
    @Test
    fun playBuildEmitsOnlyPhoneMcpAndOmitsDeviceControlFiles() {
        val playPaths = DeviceGuestAssets.paths(available = false)
        assertEquals(
            setOf(
                ".gemini/config/plugins/omalauncher-phone/plugin.json",
                ".gemini/config/plugins/omalauncher-phone/mcp_config.json",
                "/etc/omalauncher/mcp.json",
            ),
            playPaths,
        )
        assertFalse(playPaths.any { "omalauncher-device" in it || "android-operator" in it || "android-device-control" in it })

        val claudePlay = agentInvocation("claude", "hi", readOnly = false, deviceControl = false)
        assertTrue("--mcp-config /etc/omalauncher/mcp.json" in claudePlay)
        assertTrue("MCP_TOOL_TIMEOUT=30000" in claudePlay)
        assertFalse("--strict-mcp-config" in claudePlay)

        val claudePlayConfig = JSONObject(DeviceGuestAssets.renderClaudeMcpConfigJson(deviceControl = false)).getJSONObject("mcpServers")
        assertTrue(claudePlayConfig.has("omalauncher-phone"))
        assertFalse(claudePlayConfig.has("omalauncher-device"))

        val codexPlay = renderCodexSystemConfig(deviceControl = false)
        assertTrue("[mcp_servers.omalauncher-phone]" in codexPlay)
        assertFalse("omalauncher-device" in codexPlay)
    }

    @Test
    fun readOnlyInvocationSetsReadOnlyEnvAndOmitsMcpConfig() {
        val claudeRo = agentInvocation("claude", "inspect", readOnly = true, deviceControl = true)
        assertTrue(claudeRo.startsWith("OMALAUNCHER_DEVICE_READONLY=1 "))
        assertFalse("--mcp-config" in claudeRo)
        assertTrue("--permission-mode plan" in claudeRo)

        val agyRo = agentInvocation("agy", "inspect", readOnly = true, deviceControl = true)
        assertTrue(agyRo.startsWith("OMALAUNCHER_DEVICE_READONLY=1 "))
        assertTrue("--mode plan" in agyRo)

        val codexRo = agentInvocation("codex", "inspect", readOnly = true, deviceControl = true)
        assertTrue(codexRo.startsWith("OMALAUNCHER_DEVICE_READONLY=1 "))
    }

    @Test
    fun fossClaudeInvocationPassesMcpConfigAndTimeoutWhenWritable() {
        val cmd = agentInvocation("claude", "--check", readOnly = false, deviceControl = true)
        assertTrue("MCP_TOOL_TIMEOUT=120000" in cmd)
        assertTrue("--mcp-config /etc/omalauncher/mcp.json" in cmd)
        assertFalse("--strict-mcp-config" in cmd)
        assertFalse("OMALAUNCHER_DEVICE_READONLY=1" in cmd)
        assertTrue("' --check'" in cmd)

        val claude = AGENTS.first { it.bin == "claude" }
        val agy = AGENTS.first { it.bin == "agy" }
        assertEquals(
            "env MCP_TOOL_TIMEOUT=120000 claude --mcp-config /etc/omalauncher/mcp.json",
            agentLaunchCommand(claude, deviceControl = true),
        )
        assertEquals(
            "env MCP_TOOL_TIMEOUT=30000 claude --mcp-config /etc/omalauncher/mcp.json",
            agentLaunchCommand(claude, deviceControl = false),
        )
        assertEquals("agy", agentLaunchCommand(agy, deviceControl = true))
    }

    @Test
    fun fossBuildEmitsAllThreeHarnessConfigsWithoutTouchingUserConfigs() {
        val paths = DeviceGuestAssets.paths(available = true)
        assertTrue(".gemini/config/plugins/omalauncher-phone/plugin.json" in paths)
        assertTrue(".gemini/config/plugins/omalauncher-phone/mcp_config.json" in paths)
        assertTrue(".gemini/config/plugins/omalauncher-device/plugin.json" in paths)
        assertTrue(".gemini/config/plugins/omalauncher-device/mcp_config.json" in paths)
        assertTrue(".gemini/config/plugins/omalauncher-device/skills/android-device-control/SKILL.md" in paths)
        assertTrue(".gemini/config/agents/android-operator.md" in paths)
        assertTrue(".codex/skills/android-device-control/SKILL.md" in paths)
        assertTrue(".codex/agents/android-operator.toml" in paths)
        assertTrue("/etc/omalauncher/mcp.json" in paths)
        assertTrue(".claude/skills/android-device-control/SKILL.md" in paths)
        assertTrue(".claude/agents/android-operator.md" in paths)
        assertEquals(11, paths.size)

        assertFalse(".gemini/config/mcp_config.json" in paths)
        assertFalse(".codex/config.toml" in paths)
        assertFalse(".claude.json" in paths)
    }

    @Test
    fun codexSystemConfigIncludesPhoneAlwaysAndDeviceOnlyWhenEnabled() {
        val disabled = renderCodexSystemConfig(deviceControl = false)
        assertTrue("sandbox_mode = \"danger-full-access\"" in disabled)
        assertTrue("daemon_auto_start = false" in disabled)
        assertTrue("[mcp_servers.omalauncher-phone]" in disabled)
        assertTrue("command = \"/usr/local/bin/omalauncher-phone-mcp\"" in disabled)
        assertFalse("[mcp_servers.omalauncher-device]" in disabled)

        val enabled = renderCodexSystemConfig(deviceControl = true)
        assertTrue("[mcp_servers.omalauncher-phone]" in enabled)
        assertTrue("[mcp_servers.omalauncher-device]" in enabled)
        assertTrue("command = \"/usr/local/bin/omalauncher-device-mcp\"" in enabled)
        assertTrue("startup_timeout_sec = 15" in enabled)
        assertTrue("tool_timeout_sec = 120" in enabled)
    }

    @Test
    fun renderedHarnessConfigsAndAssetPromptsMatchContract() {
        val skill = File("src/main/assets/device-control/SKILL.md").readText()
        assertTrue("name: android-device-control" in skill)
        assertTrue("android-operator" in skill)
        assertTrue("omalauncher shell" in skill)
        assertTrue("dev.omalauncher/.system.PhoneControlService" in skill)
        assertTrue("enabled_accessibility_services" in skill)
        assertTrue("Telegram API" in skill)
        assertTrue("omalauncher-phone" in skill)
        assertTrue("fallback_reason" in skill)
        assertTrue("Gmail" in skill)
        assertTrue("auth_prompt_requires_unlock" in skill)
        assertTrue("requires_unlock" in skill)
        assertTrue(skill.lines().size in 15..55)

        val operator = File("src/main/assets/device-control/android-operator.md").readText()
        assertTrue("Telegram API" in operator)
        assertTrue("omalauncher-phone" in operator)
        assertTrue("use_native_mcp_first" in operator)
        assertTrue("fallback_reason" in operator)
        assertTrue("device_start" in operator)
        assertTrue("accessibility_disabled" in operator)
        assertTrue("device_observe" in operator)
        assertTrue("screenshot_path" in operator)
        assertTrue("blind_tree" in operator)
        assertTrue("device_type" in operator)
        assertTrue("device_swipe" in operator)
        assertTrue("observe=true" in operator)
        assertTrue("count=2" in operator)
        assertTrue("device_open" in operator)
        assertTrue("device_wait" in operator)
        assertTrue("device_hold" in operator)
        assertTrue("waiting_user" in operator)
        assertTrue("handed_off_to_user" in operator)
        assertTrue("approval_denied" in operator)
        assertTrue("secure_black_frame" in operator)
        assertTrue("auth_prompt_requires_unlock" in operator)
        assertTrue("a11y_empty_while_locked" in operator)
        assertTrue("requires_unlock" in operator)
        assertTrue("stopped_by_user" in operator)
        assertTrue("device_finish" in operator)
        assertTrue("<device_state>" in operator)

        val phonePluginJson = JSONObject(DeviceGuestAssets.renderPhonePluginJson())
        assertEquals("omalauncher-phone", phonePluginJson.getString("name"))

        val phoneMcpJson = JSONObject(DeviceGuestAssets.renderPhoneMcpConfigJson())
        val phoneServer = phoneMcpJson.getJSONObject("mcpServers").getJSONObject("omalauncher-phone")
        assertEquals("/usr/local/bin/omalauncher-phone-mcp", phoneServer.getString("command"))

        val claudeFossServers = JSONObject(DeviceGuestAssets.renderClaudeMcpConfigJson(deviceControl = true)).getJSONObject("mcpServers")
        assertEquals("/usr/local/bin/omalauncher-phone-mcp", claudeFossServers.getJSONObject("omalauncher-phone").getString("command"))
        assertEquals("/usr/local/bin/omalauncher-device-mcp", claudeFossServers.getJSONObject("omalauncher-device").getString("command"))

        val pluginJson = JSONObject(DeviceGuestAssets.renderPluginJson())
        assertEquals("omalauncher-device", pluginJson.getString("name"))

        val mcpJson = JSONObject(DeviceGuestAssets.renderMcpConfigJson())
        val server = mcpJson.getJSONObject("mcpServers").getJSONObject("omalauncher-device")
        assertEquals("/usr/local/bin/omalauncher-device-mcp", server.getString("command"))

        val agyAgent = DeviceGuestAssets.renderAgyAgentMarkdown(operator)
        assertTrue(agyAgent.startsWith("---\n"))
        assertTrue("name: android-operator" in agyAgent)
        assertTrue(operator.trim() in agyAgent)

        val claudeAgent = DeviceGuestAssets.renderClaudeAgentMarkdown(operator)
        assertTrue(claudeAgent.startsWith("---\n"))
        assertTrue("name: android-operator" in claudeAgent)
        assertTrue("maxTurns: 25" in claudeAgent)
        val expectedTools =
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
        for (tool in expectedTools) {
            assertTrue("missing tool $tool in claude agent frontmatter", tool in claudeAgent)
        }

        val trickyBody = "line with \\ backslash and \"\"\" triple quotes\""
        val codexToml = DeviceGuestAssets.renderCodexAgentToml(trickyBody)
        assertTrue("name = \"android-operator\"" in codexToml)
        assertTrue("description = " in codexToml)
        assertTrue("developer_instructions = \"\"\"\n" in codexToml)
        val inner = codexToml.substringAfter("developer_instructions = \"\"\"\n").substringBeforeLast("\n\"\"\"")
        assertFalse("\"\"\"" in inner)
        assertTrue("\\\\" in inner)
        assertTrue(codexToml.trimEnd().endsWith("\"\"\""))
    }

    @Test
    fun widgetEngineGuideAndVoicePromptPrioritizeNativeMcpBeforeDeviceControl() {
        val fossLimits = BuildLimits(readsTexts = true, readsCallLog = true)
        val withDc = WidgetEngine.agentGuide(fossLimits, deviceControlAvailable = true)
        val withoutDc = WidgetEngine.agentGuide(fossLimits, deviceControlAvailable = false)

        assertTrue("omalauncher-phone" in withDc)
        assertTrue("omalauncher-phone" in withoutDc)
        assertTrue("android-device-control" in withDc)
        assertTrue("android-operator" in withDc)
        assertTrue("fallback_reason" in withDc)
        assertTrue("requires_unlock" in withDc)
        assertTrue("AFU" in withDc)
        assertTrue("omalauncher ui" in withDc)
        assertFalse("android-device-control" in withoutDc)
        assertFalse("android-operator" in withoutDc)

        assertTrue("omalauncher-phone" in VOICE_PROMPT)
        assertTrue("device_control" in VOICE_PROMPT)
        assertTrue("MCP" in VOICE_PROMPT)
    }
}
