package dev.omalauncher.digitalassistant.state

import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.voice.QueuedPrompt

enum class DockEdge(val id: String) {
    Bottom("bottom"),
    Left("left"),
    Right("right"),
    ;

    fun toPerimeterWall(): PerimeterWall =
        when (this) {
            Bottom -> PerimeterWall.Bottom
            Left -> PerimeterWall.Left
            Right -> PerimeterWall.Right
        }

    companion object {
        val Default = Right

        fun fromId(id: String?): DockEdge =
            entries.firstOrNull { it.id == id } ?: Default

        fun fromPerimeterWall(wall: PerimeterWall): DockEdge =
            when (wall) {
                PerimeterWall.Left -> Left
                PerimeterWall.Right -> Right
                PerimeterWall.Bottom, PerimeterWall.Top -> Bottom
            }
    }
}

enum class PresentationMode {
    Idle,
    Listening,
    Working,
    Speaking,
    Dialog,
    Approval,
    Stealth,
}

enum class ActivationTrigger {
    SystemAssist,
    VoiceWake,
    UserTap,
    TaskAlert,
    DeviceControl,
    LauncherScreens,
}

enum class AssistantFeedRole {
    User,
    Step,
    Answer,
    Approval,
    Error,
}

data class AssistantFeedEntry(
    val id: Long,
    val role: AssistantFeedRole,
    val tag: String,
    val text: String,
    val codeLines: List<String> = emptyList(),
    val ok: Boolean = false,
)

data class AssistantChoice(
    val id: String,
    val label: String,
    val primary: Boolean = false,
)

data class AssistantApprovalPrompt(
    val id: String,
    val title: String,
    val detail: String,
    val allowAlways: Boolean = true,
    val isQuestion: Boolean = false,
)

data class AssistantCodeBlock(
    val title: String,
    val lines: List<String>,
)

data class AssistantTaskBanner(
    val taskId: String,
    val title: String,
    val summary: String,
)

data class DeviceControlBanner(
    val stepLabel: String,
    val active: Boolean,
    val screenCount: Int = 0,
)

data class AssistantToolStepSummary(
    val verbRes: Int,
    val summary: String,
    val output: String = "",
    val running: Boolean = false,
    val error: Boolean = false,
)

sealed interface AssistantFailure {
    data object LinuxMissing : AssistantFailure
    data object LinuxStopped : AssistantFailure
    data object Failed : AssistantFailure
    data class NoAnswer(val agent: String) : AssistantFailure
    data class EmptyAnswer(val agent: String) : AssistantFailure
    data class TimedOut(val agent: String) : AssistantFailure
    data class Detail(val message: String) : AssistantFailure
}

data class AssistantContent(
    val headline: String = "",
    val body: String = "",
    val liveTranscript: String = "",
    val choices: List<AssistantChoice> = emptyList(),
    val approval: AssistantApprovalPrompt? = null,
    val codeBlock: AssistantCodeBlock? = null,
    val taskBanner: AssistantTaskBanner? = null,
    val deviceControlBanner: DeviceControlBanner? = null,
    val openUiSpec: String? = null,
    val micDenied: Boolean = false,
    val agentUnavailable: Boolean = false,
    val agentError: AssistantFailure? = null,
    val feed: List<AssistantFeedEntry> = emptyList(),
    val planRunning: Boolean = false,
    val activeToolStep: AssistantToolStepSummary? = null,
    val queuedPrompts: List<QueuedPrompt> = emptyList(),
    val queuePaused: Boolean = false,
    val turnDurationMs: Long? = null,
)

data class AssistantPrefs(
    val alwaysOn: Boolean = true,
    val lastDock: DockEdge = DockEdge.Default,
    val lastSideEdge: DockEdge = DockEdge.Right,
    val dockYFraction: Float = 0.42f,
    val attachScreenContext: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val activationRipple: Boolean = true,
    val voiceCall: Boolean = true,
) {
    internal fun usesVoiceCall(hasKey: Boolean) = voiceCall && hasKey
}

enum class DeckStage { Compact, Opening, Full, Closing }

data class AssistantDismissal(
    val mode: PresentationMode,
    val content: AssistantContent,
    val byGesture: Boolean,
)

data class AssistantOverlayState(
    val deck: DeckStage = DeckStage.Compact,
    val visible: Boolean = false,
    val dock: DockEdge = DockEdge.Default,
    val lastSideEdge: DockEdge = DockEdge.Right,
    val dockYFraction: Float = 0.42f,
    val mode: PresentationMode = PresentationMode.Idle,
    val agentThinking: Boolean = false,
    val sideMinimized: Boolean = false,
    val screenCoilsOpen: Boolean = false,
    val dismissal: AssistantDismissal? = null,
    val inputRequested: Boolean = false,
    val inputRequestSeq: Long = 0L,
    val inputText: String = "",
    val voiceAmplitude: Float = 0f,
    val voiceSequence: Long = 0L,
    val imeOpenInHostApp: Boolean = false,
    val savedDockBeforeIme: DockEdge? = null,
    val fullscreenMedia: Boolean = false,
    val activationSeq: Long = 0L,
    val turnDoneSeq: Long = 0L,
    val lastTrigger: ActivationTrigger = ActivationTrigger.SystemAssist,
    val prefs: AssistantPrefs = AssistantPrefs(),
    val content: AssistantContent = AssistantContent(),
) {
    val dismissRequested: Boolean get() = dismissal != null

    internal fun dismiss(byGesture: Boolean = false): AssistantOverlayState {
        if (!visible || dismissRequested) return this
        return copy(
            dismissal = AssistantDismissal(presentationMode, content, byGesture),
            inputRequested = false,
            deck = DeckStage.Compact,
        )
    }

    internal val preserveInteraction: Boolean
        get() = visible && !dismissRequested && (deck != DeckStage.Compact || inputRequested || mode == PresentationMode.Listening ||
            mode == PresentationMode.Approval || content.approval != null)
    internal val canMoveForScreens: Boolean
        get() = deck == DeckStage.Compact && !dismissRequested && !inputRequested && savedDockBeforeIme == null &&
            mode != PresentationMode.Listening && mode != PresentationMode.Approval && content.approval == null
    internal val launcherDock: Boolean get() = lastTrigger == ActivationTrigger.LauncherScreens
    val isSideDocked: Boolean get() = dock == DockEdge.Left || dock == DockEdge.Right

    internal fun canExpandWhileTyping(keyboardConnected: Boolean) =
        isSideDocked || !inputRequested && !keyboardConnected

    val presentationMode: PresentationMode
        get() = dismissal?.mode ?: if (isSideDocked && sideMinimized && mode != PresentationMode.Stealth) PresentationMode.Idle else mode

    internal fun presentation(): AssistantOverlayState = when {
        dismissal != null -> copy(mode = dismissal.mode, content = dismissal.content)
        presentationMode != mode -> copy(mode = presentationMode)
        else -> this
    }

    val showsSidePocket: Boolean
        get() = isSideDocked && !sideMinimized && mode != PresentationMode.Idle && mode != PresentationMode.Stealth

    val showsThinking: Boolean
        get() = presentationMode == PresentationMode.Working && content.approval == null && content.agentError == null &&
            (agentThinking || (content.planRunning && content.body.isBlank() && content.openUiSpec == null))

    val showsBottomBlackSpace: Boolean
        get() = dock == DockEdge.Bottom
}
