package dev.omalauncher.assistant

import dev.omalauncher.linux.ProxyReadiness
import dev.omalauncher.voice.AgentConnectionFactory
import dev.omalauncher.voice.TaskAgentConfig
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.createTempDirectory

class ProotTaskExecutionTransportTest {
    private lateinit var tempDir: File
    private lateinit var hostSandboxDir: File
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "test-task-write").apply { isDaemon = true } }
    private val killer = Executors.newSingleThreadExecutor { Thread(it, "test-task-kill").apply { isDaemon = true } }

    @Before
    fun setUp() {
        tempDir = createTempDirectory("proot-task-transport-test").toFile()
        hostSandboxDir = File(tempDir, "files/assistant/sandbox/discovery-1").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        writer.shutdownNow()
        killer.shutdownNow()
        tempDir.deleteRecursively()
    }

    private fun stubScript(body: String): File =
        File(tempDir, "stub-${System.nanoTime()}.sh").apply {
            writeText("#!/bin/sh\n$body\n")
            setExecutable(true)
        }

    private fun makeTransport(
        scriptForConfig: (TaskAgentConfig) -> File?,
        onConfig: (TaskAgentConfig) -> Unit = {},
        awaitProxyReady: suspend (String) -> ProxyReadiness = { ProxyReadiness.NotRequired },
    ): ProotTaskExecutionTransport =
        ProotTaskExecutionTransport(
            openTaskSession =
                openSession@{ config, onEvents ->
                    onConfig(config)
                    val script = scriptForConfig(config) ?: return@openSession null
                    AgentConnectionFactory.openTaskProcess(
                        config = config,
                        processBuilderFactory = { ProcessBuilder("/bin/sh", script.absolutePath) },
                        writer = writer,
                        killer = killer,
                        main = null,
                        dispatchOnMain = false,
                        onEvents = onEvents,
                    )
                },
            awaitProxyReady = awaitProxyReady,
            guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
        )

    private fun policyCallbacks(
        capability: BackendCapability.Verified,
        allowWebResearch: Boolean = false,
        onReady: () -> Unit = {},
        onSubmitted: () -> Unit = {},
        onOp: (ProtocolToolRequest, PolicyVerdict) -> Unit = { _, _ -> },
        onTelemetry: (Long?, Long?, Double?) -> Unit = { _, _, _ -> },
    ): TaskExecutionCallbacks =
        object : TaskExecutionCallbacks {
            override fun ready() = onReady()
            override fun submitted() = onSubmitted()
            override fun onOperation(request: ProtocolToolRequest): PolicyVerdict {
                val verdict = TaskRunPolicy.evaluateRequest(capability, request, allowWebResearch)
                onOp(request, verdict)
                return verdict
            }
            override fun onOutputChunk(chunk: String): Boolean = true
            override fun onTelemetry(inputTokens: Long?, outputTokens: Long?, costUsd: Double?) =
                onTelemetry(inputTokens, outputTokens, costUsd)
            override fun isCancelled(): Boolean = false
            override fun cancelReason(): String? = null
        }

    @Test
    fun claudeSnapshotOnlyUsesGuestSandboxWireAndReturnsOutputAndTelemetry() =
        runBlocking {
            val wireLog = File(tempDir, "claude-snapshot-wire.log")
            val script =
                stubScript(
                    """
                    IFS= read -r line1
                    printf '%s\n' "${'$'}line1" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"type":"system","subtype":"init","session_id":"s1","model":"claude-sonnet"}'
                    IFS= read -r line2
                    printf '%s\n' "${'$'}line2" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"{\"proposals\":"}},"session_id":"s1","parent_tool_use_id":null}'
                    printf '%s\n' '{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"[]}"}},"session_id":"s1","parent_tool_use_id":null}'
                    printf '%s\n' '{"type":"result","subtype":"success","is_error":false,"session_id":"s1","usage":{"input_tokens":40,"output_tokens":12},"total_cost_usd":0.003}'
                    """.trimIndent(),
                )
            val capturedConfig = AtomicReference<TaskAgentConfig?>()
            val transport = makeTransport(scriptForConfig = { script }, onConfig = { capturedConfig.set(it) })
            val capability =
                TaskRunPolicy.verifyBackend(
                    bin = "claude",
                    detectedVersion = "1.2.0",
                    profile = TaskExecutionProfile.SNAPSHOT_ONLY,
                    sandboxDir = hostSandboxDir.canonicalPath,
                    systemPrompt = "Static snapshot policy",
                    allowWebResearch = false,
                ) as BackendCapability.Verified
            val readyCalled = AtomicBoolean(false)
            val submittedCalled = AtomicBoolean(false)
            var inTok: Long? = null
            var outTok: Long? = null
            var cost: Double? = null

            val result =
                transport.execute(
                    capability = capability,
                    prompt = "Untrusted snapshot payload",
                    timeoutMs = 5_000L,
                    callbacks =
                        policyCallbacks(
                            capability = TaskRunPolicy.bindToGuestSandbox(capability)!!,
                            onReady = { readyCalled.set(true) },
                            onSubmitted = { submittedCalled.set(true) },
                            onTelemetry = { i, o, c ->
                                inTok = i
                                outTok = o
                                cost = c
                            },
                        ),
                )

            assertNull(result.error)
            assertFalse(result.cancelled)
            assertEquals("{\"proposals\":[]}", result.rawOutput)
            assertTrue(readyCalled.get())
            assertTrue(submittedCalled.get())
            assertEquals(40L, inTok)
            assertEquals(12L, outTok)
            assertEquals(0.003, cost!!, 0.0001)

            val cfg = capturedConfig.get()!!
            assertEquals(TaskRunPolicy.GUEST_SANDBOX_DIR, cfg.guestSandboxDir)
            assertEquals(hostSandboxDir.canonicalFile, cfg.hostSandboxDir.canonicalFile)
            assertTrue(cfg.command.startsWith("cd '${TaskRunPolicy.GUEST_SANDBOX_DIR}' && exec claude -p "))
            assertFalse(hostSandboxDir.canonicalPath in cfg.command)
            assertTrue("--tools ''" in cfg.command)
            assertTrue("--strict-mcp-config" in cfg.command)
            assertTrue("--permission-mode dontAsk --permission-prompt-tool stdio" in cfg.command)

            val lines = wireLog.readLines().map(::JSONObject)
            assertEquals("control_request", lines[0].getString("type"))
            assertEquals("initialize", lines[0].getJSONObject("request").getString("subtype"))
            assertEquals("user", lines[1].getString("type"))
            assertEquals("Untrusted snapshot payload", lines[1].getJSONObject("message").getString("content"))
        }

    @Test
    fun claudeSnapshotOnlyDeniesAndAbortsOnUnexpectedToolRequestOrStep() =
        runBlocking {
            val askScript =
                stubScript(
                    """
                    IFS= read -r init_line
                    IFS= read -r prompt_line
                    printf '%s\n' '{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"partial-leak"}},"session_id":"s1","parent_tool_use_id":null}'
                    printf '%s\n' '{"type":"control_request","request_id":"req-1","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/run/user/0/task-sandbox/secret.txt"}}}'
                    IFS= read -r resp1
                    """.trimIndent(),
                )
            val askTransport = makeTransport(scriptForConfig = { askScript })
            val capability =
                TaskRunPolicy.verifyBackend(
                    bin = "claude",
                    detectedVersion = "1.2.0",
                    profile = TaskExecutionProfile.SNAPSHOT_ONLY,
                    sandboxDir = hostSandboxDir.canonicalPath,
                    systemPrompt = "Static snapshot policy",
                    allowWebResearch = false,
                ) as BackendCapability.Verified
            val askResult =
                askTransport.execute(
                    capability = capability,
                    prompt = "Inspect",
                    timeoutMs = 5_000L,
                    callbacks = policyCallbacks(TaskRunPolicy.bindToGuestSandbox(capability)!!),
                )

            assertTrue(askResult.cancelled)
            assertEquals("", askResult.rawOutput)
            assertNotNull(askResult.error)
            assertTrue(askResult.error!!.startsWith("snapshot_only_forbids_tools:"))

            val stepScript =
                stubScript(
                    """
                    IFS= read -r init_line
                    IFS= read -r prompt_line
                    printf '%s\n' '{"type":"assistant","message":{"content":[{"type":"tool_use","id":"tu-1","name":"Bash","input":{"command":"id"}}]},"session_id":"s1","parent_tool_use_id":null}'
                    IFS= read -r resp1
                    """.trimIndent(),
                )
            val stepTransport = makeTransport(scriptForConfig = { stepScript })
            val stepResult =
                stepTransport.execute(
                    capability = capability,
                    prompt = "Inspect",
                    timeoutMs = 5_000L,
                    callbacks = policyCallbacks(TaskRunPolicy.bindToGuestSandbox(capability)!!),
                )

            assertTrue(stepResult.cancelled)
            assertEquals("", stepResult.rawOutput)
            assertNotNull(stepResult.error)
            assertTrue(stepResult.error!!.startsWith("snapshot_only_forbids_tools:"))
        }

    @Test
    fun claudeRestrictedResearchEnforcesGuestSandboxPathsSsrfAndBlocksMcpOnWire() =
        runBlocking {
            val wireLog = File(tempDir, "claude-research-wire.log")
            val script =
                stubScript(
                    """
                    IFS= read -r init_line
                    IFS= read -r prompt_line
                    printf '%s\n' '{"type":"control_request","request_id":"r-etc","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/etc/passwd"}}}'
                    IFS= read -r a1; printf '%s\n' "${'$'}a1" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"type":"control_request","request_id":"r-ok","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/run/user/0/task-sandbox/notes.md"}}}'
                    IFS= read -r a2; printf '%s\n' "${'$'}a2" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"type":"control_request","request_id":"w-bad","request":{"subtype":"can_use_tool","tool_name":"WebFetch","input":{"url":"https://127.0.0.1:8896/admin"}}}'
                    IFS= read -r a3; printf '%s\n' "${'$'}a3" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"type":"control_request","request_id":"w-ok","request":{"subtype":"can_use_tool","tool_name":"WebFetch","input":{"url":"https://example.org/data"}}}'
                    IFS= read -r a4; printf '%s\n' "${'$'}a4" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"type":"control_request","request_id":"m-bad","request":{"subtype":"can_use_tool","tool_name":"mcp__omalauncher-phone__phone_calendar","input":{}}}'
                    IFS= read -r a5; printf '%s\n' "${'$'}a5" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"{\"summary\":\"verified\"}"}},"session_id":"s1","parent_tool_use_id":null}'
                    printf '%s\n' '{"type":"result","subtype":"success","is_error":false,"session_id":"s1"}'
                    """.trimIndent(),
                )
            val transport = makeTransport(scriptForConfig = { script })
            val capability =
                TaskRunPolicy.verifyBackend(
                    bin = "claude",
                    detectedVersion = "1.5.0",
                    profile = TaskExecutionProfile.RESTRICTED_RESEARCH,
                    sandboxDir = hostSandboxDir.canonicalPath,
                    systemPrompt = "Static research policy",
                    allowWebResearch = true,
                    guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
                ) as BackendCapability.Verified

            val result =
                transport.execute(
                    capability = capability,
                    prompt = "Research",
                    timeoutMs = 5_000L,
                    callbacks = policyCallbacks(capability, allowWebResearch = true),
                )

            assertNull(result.error)
            assertEquals("{\"summary\":\"verified\"}", result.rawOutput)

            val answers =
                wireLog.readLines().map(::JSONObject).associate { line ->
                    val resp = line.getJSONObject("response")
                    resp.getString("request_id") to resp.getJSONObject("response").getString("behavior")
                }
            assertEquals("deny", answers["r-etc"])
            assertEquals("allow", answers["r-ok"])
            assertEquals("deny", answers["w-bad"])
            assertEquals("allow", answers["w-ok"])
            assertEquals("deny", answers["m-bad"])
        }

    @Test
    fun codexSnapshotOnlyFailsClosedWithoutStartingAnyProcess() =
        runBlocking {
            val launches = AtomicInteger(0)
            val transport =
                makeTransport(
                    scriptForConfig = {
                        launches.incrementAndGet()
                        null
                    },
                )
            val capability =
                TaskRunPolicy.verifyBackend(
                    bin = "codex",
                    detectedVersion = "0.2.0",
                    profile = TaskExecutionProfile.SNAPSHOT_ONLY,
                    sandboxDir = hostSandboxDir.canonicalPath,
                    systemPrompt = "Static snapshot policy",
                    allowWebResearch = false,
                ) as BackendCapability.Verified

            val result =
                transport.execute(
                    capability = capability,
                    prompt = "Analyze",
                    timeoutMs = 5_000L,
                    callbacks = policyCallbacks(capability),
                )

            assertEquals(0, launches.get())
            assertEquals("", result.rawOutput)
            assertEquals("${TaskRunner.EXECUTOR_UNVERIFIED_PREFIX}codex_snapshot_only_unsupported", result.error)
        }

    @Test
    fun codexRestrictedResearchSendsFullThreadConfigDeveloperInstructionsAndDeniesExecFileAndMcpOnWire() =
        runBlocking {
            val wireLog = File(tempDir, "codex-research-wire.log")
            val script =
                stubScript(
                    """
                    IFS= read -r init_line
                    printf '%s\n' "${'$'}init_line" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"id":1,"result":{"userAgent":"codex"}}'
                    IFS= read -r initialized_line
                    printf '%s\n' "${'$'}initialized_line" >> "${wireLog.absolutePath}"
                    IFS= read -r thread_line
                    printf '%s\n' "${'$'}thread_line" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"id":2,"result":{"thread":{"id":"th-1"}}}'
                    IFS= read -r turn_line
                    printf '%s\n' "${'$'}turn_line" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"id":3,"result":{"turn":{"id":"tu-1","status":"inProgress"}}}'
                    printf '%s\n' '{"id":10,"method":"item/commandExecution/requestApproval","params":{"threadId":"th-1","turnId":"tu-1","itemId":"c1","command":"/bin/bash -lc '\''cat /etc/passwd'\''"}}'
                    IFS= read -r d1; printf '%s\n' "${'$'}d1" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"id":11,"method":"item/fileChange/requestApproval","params":{"threadId":"th-1","turnId":"tu-1","itemId":"f1","reason":"edit"}}'
                    IFS= read -r d2; printf '%s\n' "${'$'}d2" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"id":12,"method":"mcpServer/elicitation/request","params":{"serverName":"omalauncher-device","message":"tap"}}'
                    IFS= read -r d3; printf '%s\n' "${'$'}d3" >> "${wireLog.absolutePath}"
                    printf '%s\n' '{"method":"item/started","params":{"threadId":"th-1","turnId":"tu-1","item":{"type":"webSearch","id":"ws1","query":"flights"}}}'
                    printf '%s\n' '{"method":"item/agentMessage/delta","params":{"threadId":"th-1","turnId":"tu-1","itemId":"m1","delta":"{\"summary\":\"codex ok\"}"}}'
                    printf '%s\n' '{"method":"turn/completed","params":{"threadId":"th-1","turn":{"id":"tu-1","status":"completed"}}}'
                    """.trimIndent(),
                )
            val capturedConfig = AtomicReference<TaskAgentConfig?>()
            val transport = makeTransport(scriptForConfig = { script }, onConfig = { capturedConfig.set(it) })
            val systemPrompt = "Static codex research instructions"
            val capability =
                TaskRunPolicy.verifyBackend(
                    bin = "codex",
                    detectedVersion = "0.2.0",
                    profile = TaskExecutionProfile.RESTRICTED_RESEARCH,
                    sandboxDir = hostSandboxDir.canonicalPath,
                    systemPrompt = systemPrompt,
                    allowWebResearch = true,
                    guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
                ) as BackendCapability.Verified

            val result =
                transport.execute(
                    capability = capability,
                    prompt = "Check public info",
                    timeoutMs = 5_000L,
                    callbacks = policyCallbacks(capability, allowWebResearch = true),
                )

            assertNull(result.error)
            assertEquals("{\"summary\":\"codex ok\"}", result.rawOutput)

            val cfg = capturedConfig.get()!!
            assertEquals(TaskRunPolicy.GUEST_SANDBOX_DIR, cfg.guestSandboxDir)
            assertFalse(hostSandboxDir.canonicalPath in cfg.command)
            assertTrue(cfg.command.startsWith("cd '${TaskRunPolicy.GUEST_SANDBOX_DIR}' && exec codex app-server "))

            val messages = wireLog.readLines().map(::JSONObject)
            val threadStart = messages.first { it.optString("method") == "thread/start" }.getJSONObject("params")
            assertEquals(TaskRunPolicy.GUEST_SANDBOX_DIR, threadStart.getString("cwd"))
            assertEquals("read-only", threadStart.getString("sandbox"))
            assertEquals("untrusted", threadStart.getString("approvalPolicy"))
            assertTrue(threadStart.getBoolean("ephemeral"))
            assertEquals(systemPrompt, threadStart.getString("developerInstructions"))
            assertEquals(0, threadStart.getJSONObject("mcpServers").length())
            assertTrue(threadStart.getBoolean("allowWebSearch"))
            val nestedConfig = threadStart.getJSONObject("config")
            assertEquals("read-only", nestedConfig.getString("sandbox_mode"))
            assertEquals("untrusted", nestedConfig.getString("approval_policy"))
            assertEquals("live", nestedConfig.getString("web_search"))
            assertEquals(0, nestedConfig.getJSONObject("mcp_servers").length())
            assertTrue(nestedConfig.getJSONObject("features").getBoolean("web_search"))

            val turnStart = messages.first { it.optString("method") == "turn/start" }.getJSONObject("params")
            val promptText = turnStart.getJSONArray("input").getJSONObject(0).getString("text")
            assertEquals("Check public info", promptText)
            assertFalse("Owner facts" in promptText)

            val cmdDecision = messages.first { it.optInt("id", -1) == 10 }.getJSONObject("result").getString("decision")
            val fileDecision = messages.first { it.optInt("id", -1) == 11 }.getJSONObject("result").getString("decision")
            val mcpAction = messages.first { it.optInt("id", -1) == 12 }.getJSONObject("result").getString("action")
            assertEquals("decline", cmdDecision)
            assertEquals("decline", fileDecision)
            assertEquals("decline", mcpAction)
        }

    @Test
    fun codexUnapprovedReadCommandStepIsRejectedAndInterrupted() =
        runBlocking {
            val script =
                stubScript(
                    """
                    IFS= read -r init_line
                    printf '%s\n' '{"id":1,"result":{"userAgent":"codex"}}'
                    IFS= read -r initialized_line
                    IFS= read -r thread_line
                    printf '%s\n' '{"id":2,"result":{"thread":{"id":"th-1"}}}'
                    IFS= read -r turn_line
                    printf '%s\n' '{"id":3,"result":{"turn":{"id":"tu-1","status":"inProgress"}}}'
                    printf '%s\n' '{"method":"item/started","params":{"threadId":"th-1","turnId":"tu-1","item":{"type":"commandExecution","id":"c1","command":"/bin/bash -lc '\''cat /etc/passwd'\''","commandActions":[{"type":"read","command":"cat /etc/passwd","name":"passwd","path":"/etc/passwd"}]}}}'
                    IFS= read -r interrupt_line
                    """.trimIndent(),
                )
            val transport = makeTransport(scriptForConfig = { script })
            val capability =
                TaskRunPolicy.verifyBackend(
                    bin = "codex",
                    detectedVersion = "0.2.0",
                    profile = TaskExecutionProfile.RESTRICTED_RESEARCH,
                    sandboxDir = hostSandboxDir.canonicalPath,
                    systemPrompt = "Research",
                    allowWebResearch = true,
                    guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
                ) as BackendCapability.Verified

            val result =
                transport.execute(
                    capability = capability,
                    prompt = "Check",
                    timeoutMs = 5_000L,
                    callbacks = policyCallbacks(capability, allowWebResearch = true),
                )

            assertTrue(result.cancelled)
            assertEquals("", result.rawOutput)
            assertTrue(result.error?.startsWith("codex_exec_and_file_change_forbidden:") == true)
        }

    @Test
    fun failedLaunchAndImmediateProcessCrashReturnErrorsAndUnblockCoordinator() =
        runBlocking {
            val failingScript = stubScript("exit 17")
            val crashingTransport = makeTransport(scriptForConfig = { failingScript })
            val store = AssistantTaskStore(tempDir)
            val index = SourceIndexStore(tempDir)
            val artifacts = TaskArtifactStore(tempDir)
            val reader = TaskSourceReader(index, { emptyList() }, { _, _ -> Result.success("") })
            val discovery = TaskDiscovery { DiscoveryModelResponse("{\"proposals\":[]}") }
            val runner = TaskRunner(artifacts, crashingTransport)
            val coordinator =
                TaskCoordinator(
                    store = store,
                    sourceIndexStore = index,
                    artifactStore = artifacts,
                    sourceReader = reader,
                    discovery = discovery,
                    runner = runner,
                    sandboxBaseDir = tempDir,
                )
            val task =
                coordinator.createManualTask(
                    title = "Crash check",
                    goal = "Check recovery",
                    criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Done"),
                )!!

            val res1 = coordinator.continueTaskManually(task.taskId, "claude", "1.2.0")
            assertTrue(res1 is TaskRunExecutionOutcome.Finished)
            assertEquals(TaskRunStatus.FAILED, (res1 as TaskRunExecutionOutcome.Finished).runStatus)
            assertTrue(coordinator.store.snapshot().runs.none { it.isActive })

            val missingDirCap =
                TaskRunPolicy.verifyBackend(
                    bin = "claude",
                    detectedVersion = "1.2.0",
                    profile = TaskExecutionProfile.SNAPSHOT_ONLY,
                    sandboxDir = File(tempDir, "does-not-exist").canonicalPath,
                    systemPrompt = "Static",
                ) as BackendCapability.Verified
            val missingResult =
                crashingTransport.execute(
                    capability = missingDirCap,
                    prompt = "hi",
                    timeoutMs = 1_000L,
                    callbacks = policyCallbacks(missingDirCap),
                )
            assertEquals("invalid_sandbox_dir", missingResult.error)

            val throwingTransport =
                ProotTaskExecutionTransport(
                    openTaskSession = { _, _ -> throw IllegalStateException("proot boom") },
                    awaitProxyReady = { ProxyReadiness.NotRequired },
                    guestSandboxDir = TaskRunPolicy.GUEST_SANDBOX_DIR,
                )
            val validCap =
                TaskRunPolicy.verifyBackend(
                    bin = "claude",
                    detectedVersion = "1.2.0",
                    profile = TaskExecutionProfile.SNAPSHOT_ONLY,
                    sandboxDir = hostSandboxDir.canonicalPath,
                    systemPrompt = "Static",
                ) as BackendCapability.Verified
            val throwResult =
                throwingTransport.execute(
                    capability = validCap,
                    prompt = "hi",
                    timeoutMs = 1_000L,
                    callbacks = policyCallbacks(validCap),
                )
            assertEquals("proot boom", throwResult.error)
        }
}
