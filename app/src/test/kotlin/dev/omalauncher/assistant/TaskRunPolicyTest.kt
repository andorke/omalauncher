package dev.omalauncher.assistant

import dev.omalauncher.voice.ApprovalMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRunPolicyTest {
    private val sandbox = "/tmp/omalauncher-sandbox/task-1"

    @Test
    fun claudeSnapshotProfileForbidsAllToolsAndMcpEvenWithChatAutoMode() {
        val cap =
            TaskRunPolicy.verifyBackend(
                bin = "claude",
                detectedVersion = "1.2.0",
                profile = TaskExecutionProfile.SNAPSHOT_ONLY,
                sandboxDir = sandbox,
                systemPrompt = "Restricted",
                allowWebResearch = false,
            )
        assertTrue(cap is BackendCapability.Verified)
        val verified = cap as BackendCapability.Verified
        assertTrue(verified.mcpDisabled)
        assertTrue("--strict-mcp-config" in verified.command)
        assertTrue("--disallowedTools" in verified.command)
        assertTrue("--tools ''" in verified.command || "--tools \"\"" in verified.command)

        val readReq =
            ProtocolToolRequest(
                toolName = "Read",
                inputJson = JSONObject().put("file_path", "$sandbox/snap.txt"),
                chatApprovalMode = ApprovalMode.Auto,
            )
        assertTrue(TaskRunPolicy.evaluateRequest(verified, readReq, allowWebResearch = false) is PolicyVerdict.Deny)

        val bashReq = ProtocolToolRequest(toolName = "Bash", chatApprovalMode = ApprovalMode.Auto)
        assertTrue(TaskRunPolicy.evaluateRequest(verified, bashReq, allowWebResearch = true) is PolicyVerdict.Deny)
    }

    @Test
    fun claudeResearchProfileAllowsOnlySandboxReadAndPublicHttpsWebAndBlocksEscapes() {
        val cap =
            TaskRunPolicy.verifyBackend(
                bin = "claude",
                detectedVersion = "1.5.0",
                profile = TaskExecutionProfile.RESTRICTED_RESEARCH,
                sandboxDir = sandbox,
                systemPrompt = "Research",
                allowWebResearch = true,
            ) as BackendCapability.Verified

        val insideRead =
            ProtocolToolRequest(
                toolName = "Read",
                targetPath = "$sandbox/input.md",
                chatApprovalMode = ApprovalMode.Auto,
            )
        assertEquals(PolicyVerdict.Allow, TaskRunPolicy.evaluateRequest(cap, insideRead, allowWebResearch = true))

        val outsideRead =
            ProtocolToolRequest(
                toolName = "Read",
                targetPath = "/etc/passwd",
                chatApprovalMode = ApprovalMode.Auto,
            )
        assertTrue(TaskRunPolicy.evaluateRequest(cap, outsideRead, allowWebResearch = true) is PolicyVerdict.Deny)

        val traversalRead =
            ProtocolToolRequest(
                toolName = "Read",
                targetPath = "$sandbox/../../home/secret.txt",
                chatApprovalMode = ApprovalMode.Auto,
            )
        assertTrue(TaskRunPolicy.evaluateRequest(cap, traversalRead, allowWebResearch = true) is PolicyVerdict.Deny)

        val publicWeb =
            ProtocolToolRequest(
                toolName = "WebFetch",
                targetUrl = "https://example.org/flights",
                chatApprovalMode = ApprovalMode.Auto,
            )
        assertEquals(PolicyVerdict.Allow, TaskRunPolicy.evaluateRequest(cap, publicWeb, allowWebResearch = true))
        assertTrue(TaskRunPolicy.evaluateRequest(cap, publicWeb, allowWebResearch = false) is PolicyVerdict.Deny)

        for (unsafeUrl in listOf("http://example.org", "https://127.0.0.1:8896", "https://localhost/admin", "https://192.168.1.1/router")) {
            val req = ProtocolToolRequest(toolName = "WebFetch", targetUrl = unsafeUrl, chatApprovalMode = ApprovalMode.Auto)
            assertTrue("must block $unsafeUrl", TaskRunPolicy.evaluateRequest(cap, req, allowWebResearch = true) is PolicyVerdict.Deny)
        }

        for (forbidden in listOf("Bash", "Edit", "Write", "mcp__phone__send_sms")) {
            val req = ProtocolToolRequest(toolName = forbidden, chatApprovalMode = ApprovalMode.Auto)
            assertTrue("must block $forbidden", TaskRunPolicy.evaluateRequest(cap, req, allowWebResearch = true) is PolicyVerdict.Deny)
        }
    }

    @Test
    fun codexProfileRequiresReadOnlySandboxAndRejectsCommandExecutionAndFileChanges() {
        val cap =
            TaskRunPolicy.verifyBackend(
                bin = "codex",
                detectedVersion = "0.2.0",
                profile = TaskExecutionProfile.RESTRICTED_RESEARCH,
                sandboxDir = sandbox,
                systemPrompt = "Research",
                allowWebResearch = true,
            )
        assertTrue(cap is BackendCapability.Verified)
        val verified = cap as BackendCapability.Verified
        assertEquals("read-only", verified.threadConfig["sandbox"])
        assertEquals(sandbox, verified.threadConfig["cwd"])
        assertTrue(verified.mcpDisabled)

        val cmdReq =
            ProtocolToolRequest(
                toolName = "Read",
                method = "item/commandExecution/requestApproval",
                chatApprovalMode = ApprovalMode.Auto,
            )
        assertTrue(
            "Act.Verb Read must not allow codex commandExecution",
            TaskRunPolicy.evaluateRequest(verified, cmdReq, allowWebResearch = true) is PolicyVerdict.Deny,
        )

        val fileChangeReq =
            ProtocolToolRequest(
                toolName = "fileChange",
                method = "item/fileChange/requestApproval",
                chatApprovalMode = ApprovalMode.Auto,
            )
        assertTrue(TaskRunPolicy.evaluateRequest(verified, fileChangeReq, allowWebResearch = true) is PolicyVerdict.Deny)
    }

    @Test
    fun acpPiAndIncompatibleVersionsAreUnverifiedAndBlockedFromBackground() {
        for (bin in listOf("agy", "opencode", "copilot", "pi", "gemini", "unknown")) {
            val cap = TaskRunPolicy.verifyBackend(bin, "2.0.0", TaskExecutionProfile.SNAPSHOT_ONLY, sandbox, "prompt")
            assertTrue("expected $bin to be unverified", cap is BackendCapability.Unverified)
        }
        val oldClaude = TaskRunPolicy.verifyBackend("claude", "0.9.5", TaskExecutionProfile.SNAPSHOT_ONLY, sandbox, "prompt")
        assertTrue(oldClaude is BackendCapability.Unverified)

        val unknownCodex = TaskRunPolicy.verifyBackend("codex", null, TaskExecutionProfile.SNAPSHOT_ONLY, sandbox, "prompt")
        assertTrue(unknownCodex is BackendCapability.Unverified)
    }

    @Test
    fun bindToGuestSandboxReplacesHostPathInCommandAndThreadConfigWithoutLosingHostDir() {
        val hostDir = "/data/user/0/dev.omalauncher/files/assistant/sandbox/discovery-42"
        val claudeRaw =
            TaskRunPolicy.verifyBackend(
                bin = "claude",
                detectedVersion = "1.2.0",
                profile = TaskExecutionProfile.SNAPSHOT_ONLY,
                sandboxDir = hostDir,
                systemPrompt = "Static policy",
                allowWebResearch = false,
            ) as BackendCapability.Verified
        val claudeBound = TaskRunPolicy.bindToGuestSandbox(claudeRaw)
        assertNotNull(claudeBound)
        assertEquals(hostDir, claudeBound!!.sandboxDir)
        assertEquals(TaskRunPolicy.GUEST_SANDBOX_DIR, claudeBound.guestSandboxDir)
        assertTrue(claudeBound.command.startsWith("cd '${TaskRunPolicy.GUEST_SANDBOX_DIR}' && "))
        assertFalse(hostDir in claudeBound.command)
        assertEquals("Static policy", claudeBound.systemPrompt)

        val codexRaw =
            TaskRunPolicy.verifyBackend(
                bin = "codex",
                detectedVersion = "0.2.0",
                profile = TaskExecutionProfile.RESTRICTED_RESEARCH,
                sandboxDir = hostDir,
                systemPrompt = "Static research policy",
                allowWebResearch = true,
            ) as BackendCapability.Verified
        val codexBound = TaskRunPolicy.bindToGuestSandbox(codexRaw)
        assertNotNull(codexBound)
        assertEquals(hostDir, codexBound!!.sandboxDir)
        assertEquals(TaskRunPolicy.GUEST_SANDBOX_DIR, codexBound.guestSandboxDir)
        assertEquals(TaskRunPolicy.GUEST_SANDBOX_DIR, codexBound.threadConfig["cwd"])
        assertEquals("Static research policy", codexBound.threadConfig["developerInstructions"])
        assertEquals(true, codexBound.threadConfig["ephemeral"])
        assertEquals("read-only", codexBound.threadConfig["sandbox"])
        assertEquals("untrusted", codexBound.threadConfig["approvalPolicy"])
        assertEquals(emptyMap<String, Any>(), codexBound.threadConfig["mcpServers"])
        assertEquals(true, codexBound.threadConfig["allowWebSearch"])
        assertFalse(hostDir in codexBound.command)
        assertTrue(codexBound.command.startsWith("cd '${TaskRunPolicy.GUEST_SANDBOX_DIR}' && "))
    }

    @Test
    fun claudeResearchProfileRequiresStdioApprovalAndBlocksMissingOrPrivateWebFetchUrls() {
        val hostDir = "/data/user/0/dev.omalauncher/files/assistant/sandbox/task-9"
        val cap =
            TaskRunPolicy.verifyBackend(
                bin = "claude",
                detectedVersion = "1.5.0",
                profile = TaskExecutionProfile.RESTRICTED_RESEARCH,
                sandboxDir = hostDir,
                systemPrompt = "Research",
                allowWebResearch = true,
                guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
            ) as BackendCapability.Verified

        assertFalse("--allowedTools" in cap.command)
        assertTrue("--permission-mode default --permission-prompt-tool stdio" in cap.command)

        val missingUrlFetch = ProtocolToolRequest(toolName = "WebFetch", targetUrl = null)
        assertTrue(TaskRunPolicy.evaluateRequest(cap, missingUrlFetch, allowWebResearch = true) is PolicyVerdict.Deny)

        for (unsafe in listOf("https://127.0.0.2/a", "https://[::1]/a", "https://[fe80::1]/a", "https://user:pass@example.org/a", "https://100.64.0.1/a")) {
            val req = ProtocolToolRequest(toolName = "WebFetch", targetUrl = unsafe)
            assertTrue("must block $unsafe", TaskRunPolicy.evaluateRequest(cap, req, allowWebResearch = true) is PolicyVerdict.Deny)
        }

        val guestRead = ProtocolToolRequest(toolName = "Read", targetPath = "${TaskRunPolicy.GUEST_SANDBOX_DIR}/notes.md")
        assertEquals(PolicyVerdict.Allow, TaskRunPolicy.evaluateRequest(cap, guestRead, allowWebResearch = true))

        val hostPathRead = ProtocolToolRequest(toolName = "Read", targetPath = "$hostDir/notes.md")
        assertTrue(TaskRunPolicy.evaluateRequest(cap, hostPathRead, allowWebResearch = true) is PolicyVerdict.Deny)
    }
}
