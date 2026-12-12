package dev.omalauncher.digitalassistant.bridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.snapshotFlow
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.omalauncher.ui.home.DeckFeedItem
import dev.omalauncher.ui.home.DeckFeedProjector
import dev.ai.elements.core.model.ToolState
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsActivity
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.digitalassistant.state.AssistantApprovalPrompt
import dev.omalauncher.digitalassistant.state.AssistantChoice
import dev.omalauncher.digitalassistant.state.AssistantCodeBlock
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.AssistantFeedRole
import dev.omalauncher.digitalassistant.state.AssistantTaskBanner
import dev.omalauncher.digitalassistant.state.AssistantToolStepSummary
import dev.omalauncher.digitalassistant.state.DeviceControlBanner
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.vis.ScreenContextCapture
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.home.extractOpenUiSources
import dev.omalauncher.ui.home.stripOpenUiBlocks as stripDeckOpenUiBlocks
import dev.omalauncher.ui.home.toolVerbRes
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.QueuedPrompt
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

object AssistantBridgeMapper {
    private val fencedCodeRegex = Regex("```([a-zA-Z0-9_-]*)\\n([\\s\\S]*?)```")

    fun modeFor(
        phase: VoiceSession.Phase,
        listening: Boolean,
        speaking: Boolean,
        hasApproval: Boolean,
        hasDeviceControl: Boolean,
        inputRequested: Boolean,
    ): PresentationMode =
        when {
            hasApproval || phase == VoiceSession.Phase.Approval -> PresentationMode.Approval
            listening -> PresentationMode.Listening
            phase == VoiceSession.Phase.Starting || phase == VoiceSession.Phase.Thinking || phase == VoiceSession.Phase.Working || hasDeviceControl ->
                PresentationMode.Working
            speaking -> PresentationMode.Speaking
            inputRequested -> PresentationMode.Dialog
            else -> PresentationMode.Idle
        }

    fun splitSpokenWords(text: String): List<String> =
        text.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

    fun extractOpenUiBlock(markdown: String): String? =
        extractOpenUiSources(markdown).lastOrNull()

    fun stripOpenUiBlocks(markdown: String): String =
        stripDeckOpenUiBlocks(markdown)

    fun extractCodeBlock(markdown: String): AssistantCodeBlock? {
        val match = fencedCodeRegex.find(markdown) ?: return null
        val lang = match.groupValues[1].trim().ifEmpty { "code" }
        val lines = match.groupValues[2]
            .lines()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .take(4)
        if (lines.isEmpty()) return null
        return AssistantCodeBlock(title = lang, lines = lines)
    }

    fun stripCodeBlocks(markdown: String): String =
        fencedCodeRegex.replace(markdown, "").trim()
}

class MicPermissionDenialTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private var lastRequestAtMs: Long = 0L
    private var fastDenialCount: Int = 0

    var permanentlyDenied: Boolean = false
        private set

    fun onPermissionRequested() {
        lastRequestAtMs = clockMs()
    }

    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            fastDenialCount = 0
            permanentlyDenied = false
            return
        }
        val elapsed = (clockMs() - lastRequestAtMs).coerceAtLeast(0L)
        if (elapsed < FAST_DENIAL_THRESHOLD_MS) {
            fastDenialCount++
            if (fastDenialCount >= 2) {
                permanentlyDenied = true
            }
        } else {
            fastDenialCount = 0
        }
    }

    companion object {
        const val FAST_DENIAL_THRESHOLD_MS = 500L
    }
}

internal class AssistantAgentBridge(
    private val context: Context,
    private val runtime: Runtime,
    private val controller: AssistantController,
    private val screenContext: ScreenContextCapture,
    private val onRequestRecapture: () -> Boolean,
) {
    private var scope: CoroutineScope? = null
    private var speech: Speech? = null
    private var voiceJob: Job? = null
    private var speechJob: Job? = null
    private var tasksJob: Job? = null
    private var deviceJob: Job? = null
    private var deliveredTaskKeys = HashSet<String>()
    private var sessionAttached = false
    private var lastRecordedStep = ""
    private var lastRecordedReply = ""
    private var wasTurnBusy = false

    fun attach() {
        if (sessionAttached) return
        sessionAttached = true
        val activeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = activeScope
        val activeSpeech = Speech(context)
        speech = activeSpeech
        val voice = runtime.voice
        val speaker = runtime.speaker
        val tasks = runtime.assistantTasks
        val deviceControl = runtime.deviceControl

        val hasAgent = voice.voiceAgents.isNotEmpty()
        controller.updateContent { it.copy(agentUnavailable = !hasAgent) }
        if (hasAgent) {
            voice.opened()
        }

        voiceJob = activeScope.launch {
            snapshotFlow {
                val activeTab = runtime.agentHub.activeTab
                val lastTool = activeTab?.chat?.state?.messages
                    ?.lastOrNull()
                    ?.parts
                    ?.filterIsInstance<ToolPart>()
                    ?.lastOrNull()
                VoiceSnapshot(
                    phase = voice.phase,
                    succeeded = activeTab?.gooseState == dev.omalauncher.ui.home.GooseState.Done,
                    reply = activeTab?.chat?.state?.messages?.lastOrNull()
                        ?.takeIf { it.role == dev.ai.elements.core.model.Role.ASSISTANT }
                        ?.parts?.filterIsInstance<TextPart>()?.joinToString("\n") { it.text }
                        ?: if (activeTab == null) voice.reply else "",
                    lastStep = voice.steps.lastOrNull().orEmpty(),
                    approval = voice.approvals.firstOrNull(),
                    speaking = speaker.speaking,
                    spokenWordCount = speaker.words,
                    hasAgent = voice.voiceAgents.isNotEmpty(),
                    planSteps = activeTab?.lastGoosePlan ?: emptyList(),
                    planRunning = activeTab?.busy == true,
                    queuedPrompts = activeTab?.queue?.toList() ?: emptyList(),
                    queuePaused = activeTab?.queuePaused == true,
                    turnDurationMs = activeTab?.lastTurnDurationMs,
                    lastToolName = lastTool?.name,
                    lastToolTitle = lastTool?.title ?: lastTool?.location,
                    lastToolOutput = lastTool?.output?.take(280),
                    lastToolRunning = lastTool?.state == ToolState.INPUT_AVAILABLE || lastTool?.state == ToolState.INPUT_STREAMING,
                    lastToolError = lastTool?.state == ToolState.OUTPUT_ERROR,
                )
            }.collectLatest { snap ->
                val cur = controller.state.value
                val listening = speech?.listening == true
                val hasDc = cur.content.deviceControlBanner?.active == true
                val nextMode = AssistantBridgeMapper.modeFor(
                    phase = snap.phase,
                    listening = listening,
                    speaking = snap.speaking,
                    hasApproval = snap.approval != null,
                    hasDeviceControl = hasDc,
                    inputRequested = cur.inputRequested,
                )
                val rawBody = snap.reply
                val openUiSpec = AssistantBridgeMapper.extractOpenUiBlock(rawBody)
                val bodyWithoutOpenUi = if (openUiSpec != null) AssistantBridgeMapper.stripOpenUiBlocks(rawBody) else rawBody
                val codeBlock = AssistantBridgeMapper.extractCodeBlock(bodyWithoutOpenUi)
                val cleanBody = if (codeBlock != null) AssistantBridgeMapper.stripCodeBlocks(bodyWithoutOpenUi) else bodyWithoutOpenUi
                val words = if (snap.speaking && cleanBody.isNotBlank()) {
                    AssistantBridgeMapper.splitSpokenWords(cleanBody)
                } else {
                    emptyList()
                }
                val approvalPrompt = snap.approval?.let { a ->
                    AssistantApprovalPrompt(
                        id = a.id,
                        title = a.label,
                        detail = a.detail,
                        allowAlways = a.choices == null,
                    )
                }
                val choiceList = snap.approval?.choices?.mapIndexed { idx, label ->
                    AssistantChoice(id = label, label = label, primary = idx == 0)
                } ?: emptyList()

                val toolStep = when {
                    snap.lastToolName != null -> AssistantToolStepSummary(
                        verbRes = toolVerbRes(snap.lastToolName),
                        summary = snap.lastToolTitle?.takeIf { it.isNotBlank() } ?: snap.lastStep.ifBlank { snap.lastToolName },
                        output = snap.lastToolOutput.orEmpty(),
                        running = snap.lastToolRunning,
                        error = snap.lastToolError,
                    )
                    snap.lastStep.isNotBlank() -> AssistantToolStepSummary(
                        verbRes = R.string.deck_tool_verb_tool,
                        summary = snap.lastStep,
                        running = snap.phase == VoiceSession.Phase.Working || snap.phase == VoiceSession.Phase.Thinking,
                    )
                    else -> null
                }

                val isBusy = snap.phase == VoiceSession.Phase.Starting ||
                    snap.phase == VoiceSession.Phase.Thinking ||
                    snap.phase == VoiceSession.Phase.Working
                controller.setAgentThinking(snap.phase == VoiceSession.Phase.Thinking)

                if (snap.lastStep.isNotBlank() && snap.lastStep != lastRecordedStep) {
                    lastRecordedStep = snap.lastStep
                    controller.appendFeed(
                        role = AssistantFeedRole.Step,
                        tag = context.getString(R.string.digital_assistant_working),
                        text = snap.lastStep,
                    )
                }

                if (wasTurnBusy && !isBusy && snap.succeeded && snap.phase == VoiceSession.Phase.Idle && cleanBody.isNotBlank() && cleanBody != lastRecordedReply) {
                    lastRecordedReply = cleanBody
                    controller.appendFeed(
                        role = AssistantFeedRole.Answer,
                        tag = context.getString(R.string.digital_assistant_ready),
                        text = cleanBody,
                        codeLines = codeBlock?.lines ?: emptyList(),
                        ok = true,
                    )
                    controller.markTurnDone()
                }
                wasTurnBusy = isBusy

                if (cur.visible && cur.mode != PresentationMode.Stealth) {
                    if (nextMode != PresentationMode.Idle || cur.mode != PresentationMode.Idle) {
                        controller.setMode(nextMode)
                    }
                }
                if (snap.speaking) {
                    controller.updateVoiceAmplitude(0.75f)
                } else if (!listening) {
                    controller.updateVoiceAmplitude(0f)
                }
                controller.updateContent { prev ->
                    prev.copy(
                        headline = snap.lastStep,
                        body = cleanBody,
                        spokenWords = words,
                        activeWordIndex = if (words.isNotEmpty()) snap.spokenWordCount.coerceIn(0, words.lastIndex) else -1,
                        approval = approvalPrompt,
                        choices = choiceList,
                        codeBlock = codeBlock,
                        openUiSpec = openUiSpec,
                        agentUnavailable = !snap.hasAgent,
                        planSteps = snap.planSteps,
                        planRunning = snap.planRunning && isBusy,
                        activeToolStep = if (isBusy || toolStep?.error == true) toolStep else null,
                        queuedPrompts = snap.queuedPrompts,
                        queuePaused = snap.queuePaused,
                        turnDurationMs = snap.turnDurationMs,
                    )
                }
            }
        }

        speechJob = activeScope.launch {
            snapshotFlow {
                Triple(activeSpeech.listening, activeSpeech.text, activeSpeech.level)
            }.collectLatest { (listening, transcript, level) ->
                controller.updateVoiceAmplitude(if (listening) level.coerceIn(0f, 1f) else controller.state.value.voiceAmplitude)
                controller.updateContent { it.copy(liveTranscript = if (listening) transcript else "") }
            }
        }

        tasksJob = activeScope.launch {
            snapshotFlow { tasks.uiState.tasks }
                .collectLatest { taskMap ->
                    val ready = taskMap.values.firstOrNull { task ->
                        task.status == TaskStatus.Completed && !task.result?.summary.isNullOrBlank()
                    } ?: return@collectLatest
                    val key = "${ready.taskId}:${ready.revision}"
                    if (deliveredTaskKeys.add(key)) {
                        controller.deliverTaskBanner(
                            AssistantTaskBanner(
                                taskId = ready.taskId,
                                title = ready.title,
                                summary = ready.result?.summary.orEmpty(),
                            ),
                        )
                    }
                }
        }

        deviceJob = activeScope.launch {
            deviceControl.sessionsState.collectLatest { dc ->
                val focused = dc.focused
                if (dc.hasActiveSession) {
                    val label = focused.thought
                        .ifBlank { focused.actionTarget }
                        .ifBlank { focused.goal }
                    controller.updateDeviceControlBanner(
                        DeviceControlBanner(
                            stepLabel = label,
                            active = true,
                        ),
                    )
                } else {
                    controller.updateDeviceControlBanner(null)
                }
            }
        }
    }

    fun startVoiceCapture() {
        val micGranted = context.hasPermission(Manifest.permission.RECORD_AUDIO)
        if (!micGranted) {
            controller.updateContent { it.copy(micDenied = true) }
            controller.requestTextInput(true)
            return
        }
        val activeSpeech = speech ?: return
        if (!activeSpeech.available) {
            controller.updateContent { it.copy(micDenied = true) }
            controller.requestTextInput(true)
            return
        }
        runtime.speaker.stop()
        if (controller.state.value.prefs.attachScreenContext && screenContext.current == null) {
            onRequestRecapture()
        }
        controller.updateContent { it.copy(micDenied = false, liveTranscript = "") }
        controller.setMode(PresentationMode.Listening)
        activeSpeech.start(hold = false, quietStop = 1800L, waitStop = 4500L) { spoken ->
            val trimmed = spoken.trim()
            if (trimmed.isNotEmpty()) {
                submitPrompt(trimmed)
            } else {
                controller.setMode(PresentationMode.Idle)
            }
        }
    }

    fun submitPrompt(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        speech?.cancel()
        if (runtime.voice.voiceAgents.isEmpty() || (!runtime.linuxRunning && !runtime.bootstrap.isInstalled)) {
            controller.updateContent { it.copy(agentUnavailable = true) }
            controller.setMode(PresentationMode.Dialog)
            return
        }
        attachCapturedScreenContext()
        controller.updateContent { it.copy(liveTranscript = "", body = "", spokenWords = emptyList()) }
        controller.setAgentThinking(true)
        controller.setMode(PresentationMode.Working)
        val tab = runtime.agentHub.activeTab
        val draft = tab?.draft
        val sent = runtime.voice.tryAsk(trimmed)
        if (sent) {
            controller.appendFeed(
                role = AssistantFeedRole.User,
                tag = context.getString(R.string.digital_assistant_you),
                text = trimmed,
            )
        }
        if (sent && tab != null && tab.draft == draft && draft?.trim() == trimmed) {
            tab.draft = ""
            controller.updateInputText("")
        }
        if (!sent) {
            controller.updateContent { it.copy(agentUnavailable = true) }
            controller.setAgentThinking(false)
            controller.setMode(PresentationMode.Dialog)
        }
    }

    fun stopActiveTurn() {
        speech?.cancel()
        runtime.speaker.stop()
        if (runtime.deviceControl.sessionsState.value.hasActiveSession) {
            runtime.deviceControl.cancelActiveSession()
        }
        runtime.voice.stop()
        controller.setAgentThinking(false)
        controller.setMode(PresentationMode.Idle)
    }

    fun answerApproval(allow: Boolean, always: Boolean) {
        val approval = runtime.voice.approvals.firstOrNull() ?: return
        controller.appendFeed(
            role = if (allow) AssistantFeedRole.Step else AssistantFeedRole.Error,
            tag = context.getString(
                if (allow) R.string.digital_assistant_allow else R.string.digital_assistant_deny,
            ),
            text = approval.label,
            ok = allow,
        )
        runtime.voice.answer(approval.id, allow = allow, always = always)
    }

    fun selectChoice(choice: String) {
        val approval = runtime.voice.approvals.firstOrNull()
        if (approval != null && approval.choices != null) {
            runtime.voice.reply(approval.id, choice)
        } else {
            submitPrompt(choice)
        }
    }

    fun openAssistantOrAgentSettings() {
        runCatching {
            context.startActivity(
                Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun openFullAgentDeck() {
        val tab = runtime.agentHub.activeTab
        val message = tab?.chat?.state?.messages?.lastOrNull()
        val token = if (message != null) {
            val result = DeckFeedProjector().compactResult(message, tab.activeCwd, tab.busy)
            val card = result.filterIsInstance<DeckFeedItem.OpenUiCard>().lastOrNull()
            runtime.agentHub.prepareDeckTransfer(message.id, card?.blockIndex)
        } else null
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .putExtra("dev.omalauncher.DECK_TRANSFER", token)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
    }

    fun sendQueuedNow(id: String) {
        runtime.agentHub.sendQueuedNow(id)
    }

    fun removeQueued(id: String) {
        runtime.agentHub.removeQueued(id)
    }

    fun resumeQueue() {
        runtime.agentHub.resumeQueue()
    }

    fun onSessionHidden() {
        speech?.cancel()
        runtime.speaker.stop()
    }

    fun detach() {
        if (!sessionAttached) return
        sessionAttached = false
        speech?.cancel()
        speech = null
        if (runtime.voice.voiceAgents.isNotEmpty()) {
            runtime.voice.closed()
        }
        voiceJob?.cancel()
        speechJob?.cancel()
        tasksJob?.cancel()
        deviceJob?.cancel()
        scope?.cancel()
        scope = null
    }

    private fun attachCapturedScreenContext() {
        if (!controller.state.value.prefs.attachScreenContext) return
        val captured = screenContext.current ?: return
        captured.formatPromptNote()?.let { note ->
            runtime.voice.attachText(note)
        }
        captured.screenshot?.let { bitmap ->
            persistScreenshotForVoice(bitmap)?.let { uri ->
                runtime.voice.attachPicture(uri, mime = "image/png")
            }
        }
        screenContext.clear()
    }

    private fun persistScreenshotForVoice(bitmap: Bitmap): Uri? =
        runCatching {
            val dir = File(context.cacheDir, "digital-assistant-shots").apply { mkdirs() }
            val outFile = File(dir, "screen-${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, stream)
            }
            Uri.fromFile(outFile)
        }.getOrNull()

    private data class VoiceSnapshot(
        val phase: VoiceSession.Phase,
        val reply: String,
        val succeeded: Boolean,
        val lastStep: String,
        val approval: VoiceSession.Approval?,
        val speaking: Boolean,
        val spokenWordCount: Int,
        val hasAgent: Boolean,
        val planSteps: List<PlanStep>,
        val planRunning: Boolean,
        val queuedPrompts: List<QueuedPrompt>,
        val queuePaused: Boolean,
        val turnDurationMs: Long?,
        val lastToolName: String?,
        val lastToolTitle: String?,
        val lastToolOutput: String?,
        val lastToolRunning: Boolean,
        val lastToolError: Boolean,
    )
}
