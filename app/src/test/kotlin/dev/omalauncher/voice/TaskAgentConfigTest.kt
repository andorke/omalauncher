package dev.omalauncher.voice

import dev.omalauncher.assistant.TaskRunPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.path.createTempDirectory

class TaskAgentConfigTest {
    @Test
    fun claudeTaskConfigIsGuardedAndNeverAutoAllowsChatDeviceTools() {
        val dir = createTempDirectory("task-agent-cfg-claude").toFile()
        try {
            val sent = mutableListOf<String>()
            val config =
                TaskAgentConfig(
                    bin = "claude",
                    guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
                    hostSandboxDir = dir,
                    systemPrompt = "Restricted task prompt",
                    command = "cd '${TaskRunPolicy.GUEST_SANDBOX_DIR}' && exec claude -p",
                )
            val link = config.link(sent::add)
            assertTrue(link.guarded)

            val deviceTap =
                link.read(
                    """{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"mcp__omalauncher-device__device_tap","input":{}}}""",
                )
            assertTrue(deviceTap.single() is LinkEvent.Ask)
            assertTrue(sent.isEmpty())

            val shotRead =
                link.read(
                    """{"type":"control_request","request_id":"r2","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/run/user/0/phone/shots/obs-1.jpg"}}}""",
                )
            assertTrue(shotRead.single() is LinkEvent.Ask)
            assertTrue(sent.isEmpty())

            val handle = AgentConnectionFactory.taskSessionHandle(link)
            handle.guardVoiceTurn(false)
            assertTrue(link.guarded)
            handle.sendPrompt("plain task payload")
            val promptMsg = JSONObject(sent.last())
            assertEquals("plain task payload", promptMsg.getJSONObject("message").getString("content"))
            assertFalse("Owner facts" in sent.last())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun codexTaskConfigForwardsFullThreadConfigAndNeverAutoAllowsOrAcceptsForSession() {
        val dir = createTempDirectory("task-agent-cfg-codex").toFile()
        try {
            val sent = mutableListOf<JSONObject>()
            val threadConfig =
                mapOf(
                    "cwd" to TaskRunPolicy.GUEST_SANDBOX_DIR,
                    "sandbox" to "read-only",
                    "approvalPolicy" to "untrusted",
                    "ephemeral" to true,
                    "developerInstructions" to "Restricted codex prompt",
                    "mcpServers" to emptyMap<String, Any>(),
                    "allowWebSearch" to false,
                    "config" to mapOf("sandbox_mode" to "read-only", "mcp_servers" to emptyMap<String, Any>()),
                )
            val config =
                TaskAgentConfig(
                    bin = "codex",
                    guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
                    hostSandboxDir = dir,
                    systemPrompt = "Restricted codex prompt",
                    command = "cd '${TaskRunPolicy.GUEST_SANDBOX_DIR}' && exec codex app-server",
                    threadConfig = threadConfig,
                )
            val link = config.link { sent += JSONObject(it) }
            assertTrue(link.guarded)
            link.open(null)
            link.read("""{"id":1,"result":{"userAgent":"codex"}}""")

            val start = sent.last()
            assertEquals("thread/start", start.getString("method"))
            val params = start.getJSONObject("params")
            assertEquals(TaskRunPolicy.GUEST_SANDBOX_DIR, params.getString("cwd"))
            assertEquals("read-only", params.getString("sandbox"))
            assertEquals("untrusted", params.getString("approvalPolicy"))
            assertTrue(params.getBoolean("ephemeral"))
            assertEquals("Restricted codex prompt", params.getString("developerInstructions"))
            assertEquals(0, params.getJSONObject("mcpServers").length())
            assertFalse(params.getBoolean("allowWebSearch"))
            assertEquals("read-only", params.getJSONObject("config").getString("sandbox_mode"))

            val deviceElicitation =
                link.read(
                    """{"id":5,"method":"mcpServer/elicitation/request","params":{"serverName":"omalauncher-device","message":"tap"}}""",
                )
            assertTrue(deviceElicitation.single() is LinkEvent.Ask)

            val cmdAsk =
                link.read(
                    """{"id":6,"method":"item/commandExecution/requestApproval","params":{"itemId":"c1","command":"ls"}}""",
                ).single() as LinkEvent.Ask
            val handle = AgentConnectionFactory.taskSessionHandle(link)
            handle.sendAnswer(cmdAsk.id, allow = true, always = true, instead = null)
            assertEquals("accept", sent.last().getJSONObject("result").getString("decision"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun normalChatCodexLinkBehaviorRemainsUnchangedAndUnsupportedTaskBinsRejected() {
        val sent = mutableListOf<JSONObject>()
        val normal = CodexLink({ sent += JSONObject(it) })
        normal.open(null)
        normal.read("""{"id":1,"result":{"userAgent":"codex"}}""")
        val params = sent.last().getJSONObject("params")
        assertFalse(params.has("ephemeral"))
        assertFalse(params.has("sandbox"))
        assertFalse(params.has("mcpServers"))
        assertFalse(params.has("config"))
        assertEquals(VOICE_PROMPT, params.getString("developerInstructions"))

        val ask =
            normal.read(
                """{"id":9,"method":"item/commandExecution/requestApproval","params":{"itemId":"c1","command":"ls"}}""",
            ).single() as LinkEvent.Ask
        normal.answer(ask.id, allow = true, always = true, instead = null)
        assertEquals("acceptForSession", sent.last().getJSONObject("result").getString("decision"))

        val dir = createTempDirectory("task-agent-cfg-unsupported").toFile()
        try {
            for (bad in listOf("agy", "opencode", "pi", "grok")) {
                val cfg = TaskAgentConfig(bad, TaskRunPolicy.GUEST_SANDBOX_DIR, dir, "p", "exec $bad")
                val thrown = runCatching { cfg.link {} }.exceptionOrNull()
                assertTrue("expected $bad to fail", thrown is IllegalStateException)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
