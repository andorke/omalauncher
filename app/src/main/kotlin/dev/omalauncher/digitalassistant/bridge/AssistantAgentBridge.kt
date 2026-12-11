package dev.omalauncher.digitalassistant.bridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsActivity
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.digitalassistant.state.AssistantApprovalPrompt
import dev.omalauncher.digitalassistant.state.AssistantChoice
import dev.omalauncher.digitalassistant.state.AssistantCodeBlock
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.AssistantTaskBanner
import dev.omalauncher.digitalassistant.state.DeviceControlBanner
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.vis.ScreenContextCapture
import dev.omalauncher.system.hasPermission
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

    fun attach() {
        if (sessionAttached) return
        sessionAttached = true
        val activeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = activeScope
        val activeSpeech = Speech(context)
        speech = activeSpeech

        val hasAgent = runtime.voice.voiceAgents.isNotEmpty()
        controller.updateContent { it.copy(agentUnavailable = !hasAgent) }
        if (hasAgent) {
            runtime.voice.opened()
        }

        voiceJob = activeScope.launch {
            snapshotFlow {
                val v = runtime.voice
                val sp = runtime.speaker
                VoiceSnapshot(
                    phase = v.phase,
                    reply = v.reply,
                    lastAgentEntry = v.transcript.lastOrNull { it.who == "agent" }?.text.orEmpty(),
                    lastStep = v.steps.lastOrNull().orEmpty(),
                    approval = v.approvals.firstOrNull(),
                    speaking = sp.speaking,
                    spokenWordCount = sp.words,
                    hasAgent = v.voiceAgents.isNotEmpty(),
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
                val rawBody = snap.reply.ifBlank { snap.lastAgentEntry }
                val codeBlock = AssistantBridgeMapper.extractCodeBlock(rawBody)
                val cleanBody = if (codeBlock != null) AssistantBridgeMapper.stripCodeBlocks(rawBody) else rawBody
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
                        headline = snap.lastStep.ifBlank { prev.headline },
                        body = cleanBody.ifBlank { prev.body },
                        spokenWords = words,
                        activeWordIndex = if (words.isNotEmpty()) snap.spokenWordCount.coerceIn(0, words.lastIndex) else -1,
                        approval = approvalPrompt,
                        choices = choiceList,
                        codeBlock = codeBlock,
                        agentUnavailable = !snap.hasAgent,
                    )
                }
            }
        }

        speechJob = activeScope.launch {
            snapshotFlow {
                Triple(activeSpeech.listening, activeSpeech.text, activeSpeech.level)
            }.collectLatest { (listening, transcript, level) ->
                controller.updateVoiceAmplitude(if (listening) level.coerceIn(0.2f, 1f) else controller.state.value.voiceAmplitude)
                controller.updateContent { it.copy(liveTranscript = if (listening) transcript else "") }
            }
        }

        tasksJob = activeScope.launch {
            snapshotFlow { runtime.assistantTasks.uiState.tasks }
                .collectLatest { tasks ->
                    val ready = tasks.values.firstOrNull { task ->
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
            runtime.deviceControl.sessionsState.collectLatest { dc ->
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
        if (runtime.voice.voiceAgents.isEmpty()) {
            controller.updateContent { it.copy(agentUnavailable = true) }
            controller.setMode(PresentationMode.Dialog)
            return
        }
        attachCapturedScreenContext()
        controller.updateContent { it.copy(liveTranscript = "", body = "", spokenWords = emptyList()) }
        controller.setMode(PresentationMode.Working)
        runtime.voice.ask(trimmed)
    }

    fun stopActiveTurn() {
        speech?.cancel()
        runtime.speaker.stop()
        if (runtime.deviceControl.sessionsState.value.hasActiveSession) {
            runtime.deviceControl.cancelActiveSession()
        }
        runtime.voice.stop()
        controller.setMode(PresentationMode.Idle)
    }

    fun answerApproval(allow: Boolean, always: Boolean) {
        val approval = runtime.voice.approvals.firstOrNull() ?: return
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
        val lastAgentEntry: String,
        val lastStep: String,
        val approval: VoiceSession.Approval?,
        val speaking: Boolean,
        val spokenWordCount: Int,
        val hasAgent: Boolean,
    )
}
