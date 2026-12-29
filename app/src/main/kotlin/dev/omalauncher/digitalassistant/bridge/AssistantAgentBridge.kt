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
import dev.omalauncher.ui.settings.SettingsPage
import dev.ai.elements.core.model.ToolState
import dev.omalauncher.R
import dev.omalauncher.voice.AssistantVoice
import dev.omalauncher.voice.VoiceSource
import dev.omalauncher.voice.VoiceOptions
import dev.omalauncher.voice.WakeHandoff
import dev.omalauncher.voice.WakeListening
import dev.omalauncher.voice.voiceUnlocked
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsActivity
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.digitalassistant.state.AssistantApprovalPrompt
import dev.omalauncher.digitalassistant.state.AssistantChoice
import dev.omalauncher.digitalassistant.state.AssistantCodeBlock
import dev.omalauncher.digitalassistant.state.ActivationTrigger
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
import dev.omalauncher.voice.QueuedPrompt
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.Readout
import dev.omalauncher.voice.stopReadingOnly
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.omalauncher.voice.DictationDraft
import dev.omalauncher.voice.DictationEdit
import dev.omalauncher.voice.DictationModel
import dev.omalauncher.voice.EdgePrefs
import dev.omalauncher.voice.routeVoice
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
            listening -> PresentationMode.Listening
            hasApproval || phase == VoiceSession.Phase.Approval -> PresentationMode.Approval
            phase == VoiceSession.Phase.Starting || phase == VoiceSession.Phase.Thinking || phase == VoiceSession.Phase.Working ->
                PresentationMode.Working
            speaking -> PresentationMode.Speaking
            inputRequested || hasDeviceControl && currentMode == PresentationMode.Dialog -> PresentationMode.Dialog
            hasDeviceControl && currentMode == PresentationMode.Stealth -> PresentationMode.Stealth
            hasDeviceControl -> PresentationMode.Working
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
    private val dictationFor: (AgentTab?) -> DictationEdit? = { null },
    private val onRequestRecapture: () -> Boolean,
) {
    private val strings get() = context.applicationContext.resources
    private var scope: CoroutineScope? = null
    var speech: Speech? = null
        private set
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

    private val options get() = AssistantVoice.options(context)
    private var authorized by mutableStateOf<VoiceOptions?>(null)
    @Volatile private var generation = 0L
    private var wakeRequest by mutableStateOf<WakeHandoff?>(null)
    private var challenge by mutableStateOf("")
    private data class ManualRequest(
        val text: String,
        val target: VoiceSession.AssistantTarget?,
        val fromEditor: Boolean,
        val displayText: String? = null,
        val accepted: (() -> Unit)? = null,
        val correction: dev.omalauncher.voice.QueueTarget? = null,
    )

    private var manualText: ManualRequest? = null
    private enum class DictationEnd { Send, Edit, Save }
    private var ending: DictationEnd? = null
    private var originalDraft = ""
    private var editor: DictationEdit? = null

    private fun cancelEdit() {
        editor?.cancel()
        editor = null
    }

    var denial by mutableStateOf<String?>(null)
        private set
    val isListening get() = wakeRequest != null || speech?.listening == true
    val locked get() = options.protected && authorized != options
    val prompt get() = challenge
    val acceptsContext get() = !locked && context.voiceUnlocked() && sessionAttached

    fun attach() {
        if (sessionAttached) return
        sessionAttached = true
        val activeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = activeScope
        speech = Speech(context, VoiceSource.Assistant)
        if (!locked) subscribe()
    }

    private fun subscribe() {
        if (voiceJob != null) return
        val activeScope = scope ?: return
        val activeSpeech = speech ?: return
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
                if (shownApproval !== snap.approval) cancelEdit()
                shownApproval = snap.approval
                val cur = controller.state.value
                val listening = isListening
                val banner = cur.content.deviceControlBanner
                val hasDc = banner?.active == true &&
                    !(cur.isSideDocked && cur.mode == PresentationMode.Idle && banner.screenCount > 0)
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
                        allowAlways = a.choices == null && !a.guarded,
                        isQuestion = a.choices != null,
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
            snapshotFlow {
                val tab = runtime.agentHub.activeTab
                speaker.interruptible?.takeIf {
                    it.reply && !locked && !preparing && wakeRequest == null && tab != null &&
                        tab.approvals.isEmpty() && tab.assistantDraft.isBlank() && voice.attached.isEmpty() &&
                        !voice.sttPausedForDeviceControl && activeSpeech.edgeAvailable
                }
            }.combine(controller.state) { reading, state ->
                reading?.takeIf {
                    state.visible && !state.sideMinimized && !state.inputRequested && state.mode != PresentationMode.Stealth
                }
            }.distinctUntilChanged().collectLatest { reading ->
                if (activeSpeech.monitoring) activeSpeech.cancel()
                if (reading != null && context.hasPermission(Manifest.permission.RECORD_AUDIO)) capture(reading)
            }
        }

        speechJob = activeScope.launch {
            snapshotFlow {
                Triple(activeSpeech.listening, activeSpeech.text, if (activeSpeech.listening) activeSpeech.level else 0f)
            }.collectLatest { (listening, transcript, level) ->
                if (wakeRequest != null) return@collectLatest
                controller.updateVoiceInput(level, if (listening) transcript else "")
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
                            screenCount = dc.assistantScreens.size,
                        ),
                    )
                } else {
                    controller.updateDeviceControlBanner(null)
                }
            }
        }
    }

    fun revoke() {
        cancelEdit()
        pendingSend?.cancel()
        generation++
        ending = null
        authorized = null
        challenge = ""
        manualText = null
        denial = null
        wakeRequest?.let { request ->
            wakeRequest = null
            WakeListening.cancel(request)
            controller.endVoiceInput()
        }
        screenContext.clear()
        if (options.protected) runtime.speaker.stop()
    }

    private fun begin() {
        cancelEdit()
        generation++
        ending = null
        authorized = null
        denial = null
        if (options.protected) screenContext.clear()
    }

    private fun admit(snapshot: VoiceOptions): Boolean {
        if (options != snapshot || !context.voiceUnlocked() || !controller.state.value.visible) return false
        authorized = snapshot
        subscribe()
        return true
    }

    fun requestManual() {
        if (!locked || isListening) return
        challenge = (1..9).shuffled().take(4).joinToString(" ")
        startVoiceCapture()
    }

    fun fromWake(request: WakeHandoff, dismiss: () -> Unit) {
        if (!request.canAttach) return
        if (!sessionAttached || !request.current() || isListening || preparing) {
            WakeListening.cancel(request)
            return
        }
        begin()
        val at = generation
        originalDraft = runtime.agentHub.activeTab?.assistantDraft ?: controller.state.value.inputText
        wakeRequest = request
        controller.onSystemActivate(ActivationTrigger.VoiceWake)
        request.attach(progress = { level, transcript ->
            if (at == generation && wakeRequest === request) controller.updateVoiceInput(level, transcript)
        }) { text ->
            if (at != generation || wakeRequest !== request) return@attach
            wakeRequest = null
            controller.endVoiceInput()
            if (text == null && ending == DictationEnd.Edit && !request.guarded && request.current()) {
                controller.requestTextInput(true)
                return@attach
            }
            if (text == null || !request.current() || !admit(request.options)) {
                if (request.denied) {
                    denial = context.getString(R.string.edge_owner_retry)
                    android.widget.Toast.makeText(context, R.string.edge_owner_retry, android.widget.Toast.LENGTH_LONG).show()
                }
                dismiss()
                return@attach
            }
            if (runtime.agentHub.activeTab?.approvals?.isNotEmpty() == true) {
                controller.setMode(PresentationMode.Dialog)
                return@attach
            }
            if (request.needsReview) ending = DictationEnd.Edit
            acceptDictation(text, true, request.options)
        }
    }

    private fun acceptDictation(text: String, local: Boolean, snapshot: VoiceOptions, insertion: DictationDraft? = null) {
        val tab = runtime.agentHub.activeTab
        val draft = tab?.assistantDraft ?: controller.state.value.inputText
        val action = ending
        ending = null
        val combined = AssistantBridgeMapper.editDictation(draft, text)
        if (action == DictationEnd.Send && draft == originalDraft && tab?.approvals?.firstOrNull() === shownApproval &&
            !controller.state.value.sideMinimized && !controller.state.value.dismissRequested
        ) {
            if (draft.isNotBlank()) tab?.assistantDraft = combined
            dispatch(combined, local && draft.isBlank(), snapshot)
        } else {
            val field = editor
            val activeScope = scope
            fun write(value: String) {
                if (tab != null) tab.assistantDraft = value else controller.updateInputText(value)
            }
            if (insertion != null && field != null && activeScope != null && draft == originalDraft &&
                (action == DictationEnd.Edit || action == DictationEnd.Save)
            ) {
                val at = generation
                val activation = controller.state.value.activationSeq
                val target = tab?.let { VoiceSession.AssistantTarget(it) }
                val files = tab?.assistantStore?.items.orEmpty().toList()
                val original = insertion.insert(text)
                field.input(TextFieldValue(original.text, TextRange(original.cursor)))
                write(original.text)
                field.edit(context, activeScope, insertion, text, valid = { expected ->
                    val state = controller.state.value
                    at == generation && state.visible && state.activationSeq == activation && !state.dismissRequested &&
                        !locked && context.voiceUnlocked() &&
                        context.hasPermission(Manifest.permission.RECORD_AUDIO) && options == snapshot &&
                        tab === runtime.agentHub.activeTab && target?.isCurrent(runtime.agentHub) != false &&
                        tab?.approvals?.firstOrNull() === shownApproval && field === dictationFor(tab) &&
                        (tab?.assistantDraft ?: state.inputText) == expected && files == tab?.assistantStore?.items.orEmpty() &&
                        tab?.assistantStore?.discarded != true && (tab?.assistantStore?.loadingCount ?: 0) == 0
                }, write = ::write)
            } else write(combined)
            dev.omalauncher.voice.asrTiming("draft")
            controller.setMode(PresentationMode.Dialog)
            controller.requestTextInput(action == DictationEnd.Edit)
        }
    }

    private fun dispatch(text: String, local: Boolean, snapshot: VoiceOptions) {
        val activeScope = scope ?: return
        val hub = runtime.agentHub
        val tab = hub.activeTab
        val target = tab?.let { VoiceSession.AssistantTarget(it) }
        val at = generation
        val allowed = {
            at == generation && context.voiceUnlocked() && options == snapshot && tab === hub.activeTab &&
                target?.isCurrent(hub) != false && controller.state.value.visible && !controller.state.value.sideMinimized
        }
        if (!allowed()) return
        if (local && tab?.assistantDraft.isNullOrBlank() && runtime.voice.attached.isEmpty() &&
            !controller.state.value.prefs.attachScreenContext && runtime.routeVoice(context, activeScope, text, allowed)) {
            controller.setMode(PresentationMode.Idle)
            return
        }
        val guarded = EdgePrefs.enabled(context, "guard") || snapshot.protected
        if (controller.state.value.prefs.attachScreenContext && screenContext.current == null &&
            tab?.approvals?.isEmpty() == true && onRequestRecapture()) {
            activeScope.launch {
                kotlinx.coroutines.delay(450)
                if (allowed()) submitPrompt(text, true, guarded)
            }
        } else submitPrompt(text, true, guarded)
    }

    fun startVoiceCapture() = capture(null)

    private fun capture(reading: Readout?) {
        if (dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService.inCall()) return
        if (isListening || preparing || !context.voiceUnlocked()) return
        if (reading == null) begin()
        val micGranted = context.hasPermission(Manifest.permission.RECORD_AUDIO)
        if (!micGranted) {
            denial = strings.getString(R.string.prompt_speech_mic_permission)
            controller.updateContent { it.copy(micDenied = true) }
            controller.requestTextInput(true)
            return
        }
        val activeSpeech = speech ?: return
        if (!activeSpeech.available) {
            denial = strings.getString(R.string.edge_need_asr)
            controller.updateContent { it.copy(micDenied = true) }
            controller.requestTextInput(true)
            return
        }
        if (reading == null) {
            if (runtime.speaker.readout?.reply == true) runtime.voice.stopReading() else runtime.speaker.stop()
            if (!locked && controller.state.value.prefs.attachScreenContext && screenContext.current == null) {
                onRequestRecapture()
            }
            controller.updateContent { it.copy(micDenied = false, liveTranscript = "") }
            controller.requestTextInput(false)
            controller.setMode(PresentationMode.Listening)
        } else if (runtime.speaker.interruptible !== reading) return
        val tab = runtime.agentHub.activeTab
        val target = tab?.let { VoiceSession.AssistantTarget(it) }
        val local = activeSpeech.edgeAvailable && !controller.state.value.prefs.attachScreenContext && tab?.assistantDraft.isNullOrBlank()
        val guarded = EdgePrefs.enabled(context, "guard") || options.protected
        var at = generation
        val approval = tab?.approvals?.firstOrNull()
        val compare = approval != null && approval.choices == null && (guarded || approval.guarded)
        val interrupt: (() -> Unit)? = if (reading == null) null else ({
            val state = controller.state.value
            if (at != generation || !state.visible || state.sideMinimized || state.inputRequested ||
                target?.isCurrent(runtime.agentHub) != true || tab.approvals.isNotEmpty()) {
                activeSpeech.cancel()
            } else {
                runtime.voice.stopReading()
                begin()
                at = generation
                controller.setMode(PresentationMode.Listening)
            }
        })
        originalDraft = tab?.assistantDraft ?: controller.state.value.inputText
        val editable = reading == null && challenge.isEmpty() && !compare && activeSpeech.edgeAvailable &&
            DictationModel.enabled(context)
        val field = if (editable) dictationFor(tab) else null
        val selection = field?.value(originalDraft)?.takeIf { it.composition == null }?.selection
        val insertion = selection?.let { DictationDraft(originalDraft, it.start, it.end) }
        if (editable) editor = field
        activeSpeech.start(hold = challenge.isEmpty(), interrupt = interrupt, compare = compare, editDraft = insertion != null) { spoken ->
            if (at != generation || !controller.state.value.visible) return@start
            controller.endVoiceInput()
            if (tab !== runtime.agentHub.activeTab || target?.isCurrent(runtime.agentHub) == false) {
                if (tab != null && target?.sameConversation() == true && tab.assistantDraft == originalDraft &&
                    context.voiceUnlocked() && options == activeSpeech.startedWith && !locked
                ) tab.assistantDraft = AssistantBridgeMapper.editDictation(originalDraft, spoken)
                return@start
            }
            val trimmed = spoken.trim()
            if (trimmed.isEmpty() && ending == DictationEnd.Edit && !locked) {
                controller.requestTextInput(true)
                return@start
            }
            if (activeSpeech.error != null || activeSpeech.needsReview) ending = DictationEnd.Edit
            if (reading != null && (tab?.approvals?.isNotEmpty() == true || stopReadingOnly(trimmed))) {
                controller.setMode(PresentationMode.Dialog)
                return@start
            }
            val test = challenge
            val manual = manualText
            manualText = null
            challenge = ""
            if (trimmed.isNotEmpty() && (test.isEmpty() || dev.omalauncher.voice.matchesChallenge(test, trimmed)) && admit(activeSpeech.startedWith)) {
                when {
                    test.isEmpty() -> acceptDictation(trimmed, local, activeSpeech.startedWith,
                        insertion?.takeIf { activeSpeech.error == null && !activeSpeech.needsReview &&
                            field === dictationFor(tab) && field?.value(originalDraft)?.selection == selection })
                    manual == null -> controller.setMode(PresentationMode.Dialog)
                    else -> if (manual.target?.isCurrent(runtime.agentHub) == true) submitPrompt(manual.text, false, true, manual)
                }
            } else {
                denial = activeSpeech.error ?: context.getString(R.string.edge_owner_retry)
                activeSpeech.error?.let { detail ->
                    controller.updateContent { it.copy(agentError = AssistantFailure.Detail(detail)) }
                }
                val hasHistory = activeSpeech.error != null || controller.state.value.isSideDocked &&
                    runtime.agentHub.activeTab?.chat?.state?.messages?.isNotEmpty() == true
                controller.setMode(if (hasHistory) PresentationMode.Dialog else PresentationMode.Idle)
            }
        }
    }

    fun submitPrompt(text: String) = submitEditor(text, accepted = null)

    fun submitEditor(text: String, correction: dev.omalauncher.voice.QueueTarget? = null, accepted: (() -> Unit)?) {
        cancelEdit()
        val tab = runtime.agentHub.activeTab
        if (text.isBlank() && tab?.assistantStore?.items.isNullOrEmpty()) return
        sendManual(ManualRequest(text, tab?.let { VoiceSession.AssistantTarget(it) }, true, accepted = accepted, correction = correction))
    }

    fun submitDeckAction(tab: AgentTab, text: String, displayText: String?) {
        if (text.isBlank() || tab.approvals.isNotEmpty() || runtime.agentHub.activeTab !== tab) return
        sendManual(ManualRequest(text, VoiceSession.AssistantTarget(tab), false, displayText))
    }

    private fun sendManual(request: ManualRequest) {
        if (!acceptsContext || preparing || isListening || request.target?.isCurrent(runtime.agentHub) != true) return
        if (options.protected) {
            revoke()
            manualText = request
            requestManual()
        } else submitPrompt(request.text, false, false, request)
    }

    private fun submitPrompt(text: String, spoken: Boolean, guarded: Boolean, request: ManualRequest? = null) {
        val fromEditor = request?.fromEditor != false
        val trimmed = text.trim()
        val activeScope = scope ?: return
        if (preparing || locked || !context.voiceUnlocked()) return
        val snapshot = options
        val at = generation
        speech?.cancel()
        val hub = runtime.agentHub
        val tab = hub.activeTab ?: return
        if (tab.approvals.firstOrNull() !== shownApproval) return
        val target = VoiceSession.AssistantTarget(tab)
        val admission: (() -> Boolean)? = if (snapshot.protected) {
            { at == generation && snapshot == options && !locked && context.voiceUnlocked() &&
                controller.state.value.visible && !controller.state.value.sideMinimized &&
                hub.activeTab === tab && target.isCurrent(hub) }
        } else null
        val draft = tab.assistantDraft
        val pending = tab.approvals.firstOrNull()
        val store = tab.assistantStore.takeIf { fromEditor }
        val files = store?.items?.toList().orEmpty()
        if (store != null && (store.discarded || store.loadingCount > 0) ||
            trimmed.isEmpty() && files.isEmpty() || pending != null && files.isNotEmpty()
        ) return
        if (spoken && pending != null && pending.choices == null && (pending.guarded || guarded)) {
            runtime.voice.tryAsk(trimmed, target, spoken = true, guarded = guarded, comparison = speech?.comparison,
                options = snapshot, admission = admission)
            screenContext.clear()
            controller.setMode(PresentationMode.Dialog)
            return
        }
        val capture = screenContext.current.takeIf { fromEditor && controller.state.value.prefs.attachScreenContext }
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
                    runtime.awaitLinuxReady() && target.resolve(hub, runtime.voice.voiceAgents) != null
                }
                if (ready != true || target.resolve(hub, runtime.voice.voiceAgents) == null ||
                    snapshot != options || !context.voiceUnlocked() || admission?.invoke() == false) return@launch
                val attachments = mutableListOf<VoiceSession.Attachment>()
                if (tab.approvals.isEmpty() && capture != null) {
                    capture.formatPromptNote()?.let { attachments += VoiceSession.Attachment.Pasted(it) }
                    capture.screenshot?.let { bitmap ->
                        withContext(Dispatchers.IO) { picture = saveScreenshot(bitmap) }
                        picture?.let { attachments += it }
                    }
                }
                if (at != generation || !acceptsContext || !runtime.linuxRunning || snapshot != options ||
                    !target.isCurrent(hub) || controller.state.value.sideMinimized || controller.state.value.dismissRequested
                ) return@launch
                if (fromEditor && (tab.assistantDraft != draft || files != tab.assistantStore?.items.orEmpty() || store?.discarded == true)) return@launch
                sent = runtime.voice.tryAsk(trimmed, target, attachments, files, spoken, guarded, options = snapshot,
                    admission = admission, displayText = request?.displayText, correction = request?.correction)
                if (sent) {
                    store?.clear(deleteOwned = false)
                    controller.appendFeed(
                        role = AssistantFeedRole.User,
                        tag = strings.getString(R.string.digital_assistant_you),
                        text = request?.displayText ?: trimmed,
                    )
                    if (fromEditor) tab.finishAssistantDraft(draft, trimmed, sent = true)
                    request?.accepted?.invoke()
                }
            } finally {
                if (!sent) {
                    picture?.file?.delete()
                    if (isActive && target.isCurrent(hub) && snapshot == options && admission?.invoke() != false) {
                        rejected = tab
                        if (fromEditor) tab.finishAssistantDraft(draft, trimmed, sent = false)
                        controller.setMode(PresentationMode.Dialog)
                    }
                }
                preparing = false
            }
        }
    }

    fun finishListening() = finishDictation(DictationEnd.Send)
    fun editListening() = finishDictation(DictationEnd.Edit)
    fun saveListening() = finishDictation(DictationEnd.Save)

    private fun finishDictation(action: DictationEnd) {
        if (!isListening || (ending != null && action != DictationEnd.Save)) return
        val request = wakeRequest
        if (action == DictationEnd.Send && request?.canSend == false) return
        ending = action
        if (request != null) request.finishSpeech()
        else speech?.takeIf { it.listening }?.stop()
    }

    fun stopListening(): Boolean {
        ending = null
        if (wakeRequest != null) {
            revoke()
            return true
        }
        if (speech?.listening != true) return false
        speech?.cancel()
        challenge = ""
        manualText = null
        controller.endVoiceInput()
        return true
    }

    fun stopActiveTurn() {
        if (stopListening()) return
        if (runtime.deviceControl.sessionsState.value.sessions.count { it.active } > 1) return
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
        if (!acceptsContext) return
        val tab = runtime.agentHub.activeTab ?: return
        val approval = tab.approvals.firstOrNull()?.takeIf { it === shownApproval } ?: return
        if (approval.choices != null) {
            if (!allow) runtime.agentHub.answerQuestion(approval.id, null, tab.bin)
            return
        }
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
        if (!acceptsContext) return
        val tab = runtime.agentHub.activeTab ?: return
        val approval = tab.approvals.firstOrNull()?.takeIf { it === shownApproval } ?: return
        if (approval.choices?.let { it.contains(choice) || it.isEmpty() && choice.isNotBlank() } == true) {
            runtime.agentHub.answerQuestion(approval.id, choice, tab.bin)
        }
    }

    fun openAssistantOrAgentSettings(): Boolean {
        if (!acceptsContext) return false
        return runCatching {
            val page = if (runtime.linuxRunning) SettingsPage.Agents else SettingsPage.Linux
            context.startActivity(
                SettingsActivity.intent(context, page, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
    }

    fun sendQueuedNow(id: String) {
        if (!acceptsContext) return
        runtime.agentHub.sendQueuedNow(id)
    }

    fun removeQueued(id: String) {
        if (!acceptsContext) return
        runtime.agentHub.removeQueued(id)
    }

    fun resumeQueue() {
        if (!acceptsContext) return
        runtime.agentHub.resumeQueue()
    }

    fun onSessionHidden() {
        revoke()
        pendingSend?.cancel()
        preparing = false
        speech?.cancel()
        runtime.speaker.stop()
        if (options.protected) detach()
    }

    fun detach() {
        cancelEdit()
        if (!sessionAttached) return
        sessionAttached = false
        if (wakeRequest != null) revoke()
        speech?.cancel()
        speech = null
        if (voiceOpened) {
            runtime.voice.closed()
            voiceOpened = false
        }
        voiceJob?.cancel()
        voiceJob = null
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
