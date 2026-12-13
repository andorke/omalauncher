package dev.omalauncher.digitalassistant.bridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.omalauncher.ui.home.DeckFeedItem
import dev.omalauncher.ui.home.DeckFeedProjector
import dev.omalauncher.ui.settings.SettingsPage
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
import dev.omalauncher.digitalassistant.state.AssistantFailure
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
import dev.omalauncher.ui.home.GooseState
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.QueuedPrompt
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.EdgePrefs
import dev.omalauncher.voice.routeVoice
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.io.File
import java.io.FileOutputStream

object AssistantBridgeMapper {
    private val fencedCodeRegex = Regex("```([a-zA-Z0-9_-]*)\\n([\\s\\S]*?)```")

    internal fun editDictation(draft: String, spoken: String): String =
        if (spoken.isBlank()) draft else listOf(draft.trimEnd(), spoken.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    internal fun failureFor(tab: AgentTab): AssistantFailure? {
        val error = tab.chat.state.error ?: tab.notice.takeIf { tab.gooseState == GooseState.Failed }
        if (error != null) {
            return if (error.endsWith(" timed out")) AssistantFailure.TimedOut(tab.label) else AssistantFailure.Detail(error)
        }
        if (tab.gooseState == GooseState.Failed) return AssistantFailure.Failed
        if (tab.gooseState != GooseState.Done) return null
        val last = tab.chat.state.messages.lastOrNull() ?: return null
        if (last.role == dev.ai.elements.core.model.Role.USER ||
            last.parts.none { it is FilePart || it is TextPart && it.text.isNotBlank() }
        ) return AssistantFailure.EmptyAnswer(tab.label)
        return null
    }

    fun modeFor(
        phase: VoiceSession.Phase,
        listening: Boolean,
        speaking: Boolean,
        hasApproval: Boolean,
        hasDeviceControl: Boolean,
        inputRequested: Boolean,
        currentMode: PresentationMode = PresentationMode.Idle,
        hasHistory: Boolean = false,
    ): PresentationMode =
        when {
            hasApproval || phase == VoiceSession.Phase.Approval -> PresentationMode.Approval
            listening -> PresentationMode.Listening
            phase == VoiceSession.Phase.Starting || phase == VoiceSession.Phase.Thinking || phase == VoiceSession.Phase.Working || hasDeviceControl ->
                PresentationMode.Working
            speaking -> PresentationMode.Speaking
            inputRequested -> PresentationMode.Dialog
            hasHistory && currentMode != PresentationMode.Idle && currentMode != PresentationMode.Stealth ->
                PresentationMode.Dialog
            else -> PresentationMode.Idle
        }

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
    private val strings get() = context.applicationContext.resources
    private var scope: CoroutineScope? = null
    private var speech: Speech? = null
    private var voiceJob: Job? = null
    private var speechJob: Job? = null
    private var tasksJob: Job? = null
    private var deviceJob: Job? = null
    private var deliveredTaskKeys = HashSet<String>()
    private var sessionAttached = false
    private var voiceOpened = false
    private var pendingSend: Job? = null
    private var preparing by mutableStateOf(false)
    private var rejected by mutableStateOf<AgentTab?>(null)
    private var shownApproval: VoiceSession.Approval? = null
    private var lastRecordedStep = ""
    private var lastRecordedReply: String? = null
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

        activeScope.launch {
            snapshotFlow { if (runtime.agents.loaded) voice.voiceAgents else null }.collectLatest { installed ->
                if (installed == null) return@collectLatest
                if (installed.isNotEmpty() && !voiceOpened) {
                    voiceOpened = true
                    voice.opened()
                } else {
                    runtime.agentHub.syncInstalled(installed)
                }
            }
        }

        voiceJob = activeScope.launch {
            snapshotFlow {
                val activeTab = runtime.agentHub.activeTab
                val last = activeTab?.chat?.state?.messages?.lastOrNull()
                val lastTool = last?.parts
                    ?.filterIsInstance<ToolPart>()
                    ?.lastOrNull()
                VoiceSnapshot(
                    tab = activeTab,
                    phase = when {
                        preparing -> VoiceSession.Phase.Starting
                        activeTab == null -> VoiceSession.Phase.Off
                        activeTab.phase == VoiceSession.Phase.Starting && !activeTab.busy -> VoiceSession.Phase.Idle
                        else -> activeTab.phase
                    },
                    error = when {
                        activeTab == null || preparing || activeTab.busy -> null
                        rejected === activeTab && !runtime.bootstrap.rootfsReady && !runtime.linuxRunning ->
                            AssistantFailure.LinuxMissing
                        rejected === activeTab && runtime.linuxStopped -> AssistantFailure.LinuxStopped
                        rejected === activeTab -> activeTab.notice?.let(AssistantFailure::Detail)
                            ?: AssistantFailure.NoAnswer(activeTab.label)
                        else -> AssistantBridgeMapper.failureFor(activeTab)
                    },
                    hasHistory = activeTab?.chat?.state?.messages?.isNotEmpty() == true,
                    succeeded = activeTab?.gooseState == GooseState.Done,
                    replyId = last?.id,
                    reply = last
                        ?.takeIf { it.role == dev.ai.elements.core.model.Role.ASSISTANT }
                        ?.parts?.filterIsInstance<TextPart>()?.joinToString("\n") { it.text }
                        ?: if (activeTab == null) voice.reply else "",
                    lastStep = activeTab?.steps?.lastOrNull().orEmpty(),
                    approval = activeTab?.approvals?.firstOrNull(),
                    speaking = speaker.speaking,
                    hasAgent = !runtime.agents.loaded || voice.voiceAgents.any { it.bin == activeTab?.bin },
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
                if (rejected !== snap.tab || snap.planRunning) rejected = null
                shownApproval = snap.approval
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
                    currentMode = cur.mode,
                    hasHistory = cur.isSideDocked && (snap.hasHistory || snap.error != null),
                )
                val rawBody = snap.reply
                val openUiSpec = AssistantBridgeMapper.extractOpenUiBlock(rawBody)
                val bodyWithoutOpenUi = if (openUiSpec != null) AssistantBridgeMapper.stripOpenUiBlocks(rawBody) else rawBody
                val codeBlock = AssistantBridgeMapper.extractCodeBlock(bodyWithoutOpenUi)
                val cleanBody = if (codeBlock != null) AssistantBridgeMapper.stripCodeBlocks(bodyWithoutOpenUi) else bodyWithoutOpenUi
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
                controller.setAgentThinking(snap.phase == VoiceSession.Phase.Starting || snap.phase == VoiceSession.Phase.Thinking)

                if (snap.lastStep.isNotBlank() && snap.lastStep != lastRecordedStep) {
                    lastRecordedStep = snap.lastStep
                    controller.appendFeed(
                        role = AssistantFeedRole.Step,
                        tag = strings.getString(R.string.digital_assistant_working),
                        text = snap.lastStep,
                    )
                }

                if (wasTurnBusy && !isBusy && snap.succeeded && snap.phase == VoiceSession.Phase.Idle && cleanBody.isNotBlank() && snap.replyId != lastRecordedReply) {
                    lastRecordedReply = snap.replyId
                    controller.appendFeed(
                        role = AssistantFeedRole.Answer,
                        tag = strings.getString(R.string.digital_assistant_ready),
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
                    controller.updateVoiceAmplitude(if (speaker.edgeSpeaking) speaker.amplitude else 0.75f)
                } else if (!listening) {
                    controller.updateVoiceAmplitude(0f)
                }
                controller.updateContent { prev ->
                    prev.copy(
                        headline = snap.lastStep,
                        body = cleanBody,
                        approval = approvalPrompt,
                        choices = choiceList,
                        codeBlock = codeBlock,
                        openUiSpec = openUiSpec,
                        agentUnavailable = !snap.hasAgent,
                        agentError = snap.error,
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

        activeScope.launch {
            snapshotFlow { if (speaker.speaking) speaker.words else -1 }.collectLatest { index ->
                controller.updateContent { it.copy(activeWordIndex = index) }
            }
        }

        speechJob = activeScope.launch {
            snapshotFlow {
                Triple(activeSpeech.listening, activeSpeech.text, if (activeSpeech.listening) activeSpeech.level else if (speaker.edgeSpeaking) speaker.amplitude else if (speaker.speaking) 0.75f else 0f)
            }.collectLatest { (listening, transcript, level) ->
                controller.updateVoiceAmplitude(level.coerceIn(0f, 1f))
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
                            screenCount = dc.virtualSessions.size,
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
        controller.requestTextInput(false)
        controller.setMode(PresentationMode.Listening)
        val tab = runtime.agentHub.activeTab
        val target = tab?.let { VoiceSession.AssistantTarget(it) }
        val local = activeSpeech.edgeAvailable && !controller.state.value.prefs.attachScreenContext && tab?.draft.isNullOrBlank()
        val guarded = EdgePrefs.enabled(context, "guard")
        val approval = tab?.approvals?.firstOrNull()
        val compare = approval != null && approval.choices == null && (guarded || approval.guarded)
        activeSpeech.start(hold = false, quietStop = 1800L, waitStop = 4500L, dialogue = true, compare = compare) { spoken ->
            if (!controller.state.value.visible || tab !== runtime.agentHub.activeTab || target?.isCurrent(runtime.agentHub) == false) return@start
            val trimmed = spoken.trim()
            if (trimmed.isNotEmpty()) {
                val activeScope = scope ?: return@start
                if (local && tab?.draft.isNullOrBlank() && !controller.state.value.prefs.attachScreenContext && runtime.routeVoice(context, activeScope, trimmed)) {
                    controller.setMode(PresentationMode.Idle)
                } else {
                    submitPrompt(trimmed, true, guarded)
                }
            } else {
                activeSpeech.error?.let { detail ->
                    controller.updateContent { it.copy(agentError = AssistantFailure.Detail(detail)) }
                }
                val hasHistory = activeSpeech.error != null || controller.state.value.isSideDocked &&
                    runtime.agentHub.activeTab?.chat?.state?.messages?.isNotEmpty() == true
                controller.setMode(if (hasHistory) PresentationMode.Dialog else PresentationMode.Idle)
            }
        }
    }

    fun submitPrompt(text: String) = submitPrompt(text, false, false)

    private fun submitPrompt(text: String, spoken: Boolean, guarded: Boolean) {
        val trimmed = text.trim()
        val activeScope = scope ?: return
        if (trimmed.isEmpty() || preparing) return
        speech?.cancel()
        val hub = runtime.agentHub
        val tab = hub.activeTab ?: return
        if (tab.approvals.firstOrNull() !== shownApproval) return
        val target = VoiceSession.AssistantTarget(tab)
        val draft = tab.draft
        val pending = tab.approvals.firstOrNull()
        if (spoken && pending != null && pending.choices == null && (pending.guarded || guarded)) {
            runtime.voice.tryAsk(trimmed, target, spoken = true, guarded = guarded, comparison = speech?.comparison)
            screenContext.clear()
            controller.setMode(PresentationMode.Dialog)
            return
        }
        val capture = screenContext.current.takeIf { controller.state.value.prefs.attachScreenContext }
        screenContext.clear()
        rejected = null
        preparing = true
        controller.updateContent { it.copy(liveTranscript = "", agentError = null) }
        controller.setMode(PresentationMode.Working)
        pendingSend = activeScope.launch {
            var sent = false
            var picture: VoiceSession.Attachment.Picture? = null
            try {
                val ready = withTimeoutOrNull(VoiceSession.SILENT_MS) {
                    snapshotFlow { runtime.agents.loaded }.first { it }
                    if (target.resolve(hub, runtime.voice.voiceAgents) == null) return@withTimeoutOrNull false
                    if (!runtime.linuxRunning && !runtime.bootstrap.rootfsReady) return@withTimeoutOrNull false
                    suspendCancellableCoroutine { continuation ->
                        runtime.runWhenLinuxReady {
                            if (continuation.isActive) continuation.resume(true)
                        }
                    }
                }
                if (ready != true || target.resolve(hub, runtime.voice.voiceAgents) == null) return@launch
                val attachments = mutableListOf<VoiceSession.Attachment>()
                if (tab.approvals.isEmpty() && capture != null) {
                    capture.formatPromptNote()?.let { attachments += VoiceSession.Attachment.Pasted(it) }
                    capture.screenshot?.let { bitmap ->
                        withContext(Dispatchers.IO) { picture = saveScreenshot(bitmap) }
                        picture?.let { attachments += it }
                    }
                }
                sent = runtime.voice.tryAsk(trimmed, target, attachments, spoken, guarded)
                if (sent) {
                    controller.appendFeed(
                        role = AssistantFeedRole.User,
                        tag = strings.getString(R.string.digital_assistant_you),
                        text = trimmed,
                    )
                    if (tab.draft == draft && draft.trim() == trimmed) {
                        tab.draft = ""
                        controller.updateInputText("")
                    }
                }
            } finally {
                if (!sent) {
                    picture?.file?.delete()
                    if (isActive && target.isCurrent(hub)) {
                        rejected = tab
                        if (tab.draft.isBlank()) tab.draft = trimmed
                        controller.setMode(PresentationMode.Dialog)
                    }
                }
                preparing = false
            }
        }
    }

    fun stopListening(): Boolean {
        if (speech?.listening != true) return false
        speech?.cancel()
        controller.updateVoiceAmplitude(0f)
        controller.updateContent { it.copy(liveTranscript = "") }
        controller.setMode(PresentationMode.Idle)
        return true
    }

    fun stopActiveTurn() {
        if (stopListening()) return
        speech?.cancel()
        runtime.speaker.stop()
        val waiting = preparing
        pendingSend?.cancel()
        if (runtime.deviceControl.sessionsState.value.hasActiveSession) {
            runtime.deviceControl.cancelActiveSession()
        }
        if (!waiting) runtime.agentHub.cancel()
        controller.setAgentThinking(false)
        controller.setMode(PresentationMode.Idle)
    }

    fun answerApproval(allow: Boolean, always: Boolean) {
        val tab = runtime.agentHub.activeTab ?: return
        val approval = tab.approvals.firstOrNull()?.takeIf { it === shownApproval } ?: return
        controller.appendFeed(
            role = if (allow) AssistantFeedRole.Step else AssistantFeedRole.Error,
            tag = strings.getString(
                if (allow) R.string.digital_assistant_allow else R.string.digital_assistant_deny,
            ),
            text = approval.label,
            ok = allow,
        )
        runtime.agentHub.approve(approval.id, allow = allow, always = always, bin = tab.bin)
    }

    fun selectChoice(choice: String) {
        val tab = runtime.agentHub.activeTab ?: return
        val approval = tab.approvals.firstOrNull()?.takeIf { it === shownApproval } ?: return
        if (approval.choices?.contains(choice) == true) {
            runtime.agentHub.answerQuestion(approval.id, choice, tab.bin)
        }
    }

    fun openAssistantOrAgentSettings() {
        runCatching {
            val page = if (runtime.bootstrap.rootfsReady) SettingsPage.Agents else SettingsPage.Linux
            context.startActivity(
                SettingsActivity.intent(context, page, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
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
        if (voiceOpened) {
            runtime.voice.closed()
            voiceOpened = false
        }
        voiceJob?.cancel()
        speechJob?.cancel()
        tasksJob?.cancel()
        deviceJob?.cancel()
        scope?.cancel()
        scope = null
    }

    @WorkerThread
    private fun saveScreenshot(bitmap: Bitmap): VoiceSession.Attachment.Picture? {
        if (bitmap.isRecycled) return null
        val dir = File(context.cacheDir, "digital-assistant-shots").apply { mkdirs() }
        val file = runCatching { File.createTempFile("screen-", ".png", dir) }.getOrNull() ?: return null
        return try {
            val saved = FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
            if (saved) runtime.voice.savePicture(Uri.fromFile(file), "image/png") else null
        } catch (_: java.io.IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        } finally {
            file.delete()
        }
    }

    private data class VoiceSnapshot(
        val tab: AgentTab?,
        val error: AssistantFailure?,
        val phase: VoiceSession.Phase,
        val hasHistory: Boolean,
        val reply: String,
        val succeeded: Boolean,
        val replyId: String?,
        val lastStep: String,
        val approval: VoiceSession.Approval?,
        val speaking: Boolean,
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
