package dev.omalauncher.digitalassistant.state

import dev.omalauncher.digitalassistant.physics.PerimeterWall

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
        fun fromId(id: String?): DockEdge =
            entries.firstOrNull { it.id == id } ?: Bottom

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
}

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
)

data class AssistantContent(
    val headline: String = "",
    val body: String = "",
    val spokenWords: List<String> = emptyList(),
    val activeWordIndex: Int = -1,
    val liveTranscript: String = "",
    val choices: List<AssistantChoice> = emptyList(),
    val approval: AssistantApprovalPrompt? = null,
    val codeBlock: AssistantCodeBlock? = null,
    val taskBanner: AssistantTaskBanner? = null,
    val deviceControlBanner: DeviceControlBanner? = null,
    val openUiSpec: String? = null,
    val micDenied: Boolean = false,
    val agentUnavailable: Boolean = false,
)

data class AssistantPrefs(
    val alwaysOn: Boolean = true,
    val lastDock: DockEdge = DockEdge.Bottom,
    val lastSideEdge: DockEdge = DockEdge.Right,
    val dockYFraction: Float = 0.42f,
    val attachScreenContext: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val activationRipple: Boolean = true,
)

data class AssistantOverlayState(
    val visible: Boolean = false,
    val dock: DockEdge = DockEdge.Bottom,
    val lastSideEdge: DockEdge = DockEdge.Right,
    val dockYFraction: Float = 0.42f,
    val mode: PresentationMode = PresentationMode.Idle,
    val inputRequested: Boolean = false,
    val inputText: String = "",
    val voiceAmplitude: Float = 0f,
    val imeOpenInHostApp: Boolean = false,
    val savedDockBeforeIme: DockEdge? = null,
    val fullscreenMedia: Boolean = false,
    val activationSeq: Long = 0L,
    val homeSwaySeq: Long = 0L,
    val lastTrigger: ActivationTrigger = ActivationTrigger.SystemAssist,
    val prefs: AssistantPrefs = AssistantPrefs(),
    val content: AssistantContent = AssistantContent(),
) {
    val isSideDocked: Boolean get() = dock == DockEdge.Left || dock == DockEdge.Right

    val showsSidePocket: Boolean
        get() = isSideDocked && mode in setOf(
            PresentationMode.Listening,
            PresentationMode.Speaking,
            PresentationMode.Dialog,
            PresentationMode.Approval,
        )

    val showsBottomBlackSpace: Boolean
        get() = dock == DockEdge.Bottom && mode in setOf(
            PresentationMode.Listening,
            PresentationMode.Working,
            PresentationMode.Speaking,
            PresentationMode.Dialog,
            PresentationMode.Approval,
        )
}
