package dev.omalauncher.system.devicecontrol

import androidx.compose.runtime.Stable
import kotlinx.coroutines.flow.StateFlow

enum class DisplayMode {
    Auto,
    Virtual,
    Main,
}

enum class OverlayPalette {
    Aurora,
    Theme,
}

enum class OverlayPhase {
    Idle,
    Invocation,
    Processing,
    Acting,
    AwaitingUser,
    Manual,
    Exit,
}

enum class DeviceActionKind {
    Starting,
    Observing,
    Opening,
    Tapping,
    Typing,
    Swiping,
    KeyPress,
}

enum class ApprovalOutcome {
    Allow,
    HandOffToMain,
    Deny,
}

data class ScreenBounds(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
) {
    val centerX: Int
        get() = x + w / 2

    val centerY: Int
        get() = y + h / 2

    val area: Long
        get() = if (w <= 0 || h <= 0) 0L else w.toLong() * h.toLong()

    val isEmpty: Boolean
        get() = w <= 0 || h <= 0
}

data class UiNode(
    val id: String,
    val role: String,
    val text: String?,
    val desc: String?,
    val viewId: String?,
    val bounds: ScreenBounds,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val isPassword: Boolean,
    val checked: Boolean? = null,
)

data class TapIndicator(
    val x: Int,
    val y: Int,
    val seq: Int,
    val label: String = "",
    val isTyping: Boolean = false,
)

data class SwipeIndicator(
    val x1: Int,
    val y1: Int,
    val x2: Int,
    val y2: Int,
    val seq: Int,
    val label: String = "",
)

data class PendingApproval(
    val waitId: String,
    val label: String,
    val appPackage: String,
    val isVirtual: Boolean,
)

data class PendingQuestion(
    val waitId: String,
    val question: String,
)

data class DeviceSessionUiState(
    val active: Boolean = false,
    val mode: DisplayMode = DisplayMode.Auto,
    val phase: OverlayPhase = OverlayPhase.Idle,
    val step: Int = 0,
    val maxSteps: Int = 20,
    val goal: String = "",
    val thought: String = "",
    val currentPackage: String = "",
    val currentAppLabel: String = "",
    val actionKind: DeviceActionKind = DeviceActionKind.Starting,
    val actionTarget: String = "",
    val heldForChat: Boolean = false,
    val heldQuestion: String = "",
    val paused: Boolean = false,
    val pendingApproval: PendingApproval? = null,
    val pendingQuestion: PendingQuestion? = null,
    val lastTap: TapIndicator? = null,
    val lastSwipe: SwipeIndicator? = null,
    val palette: OverlayPalette = OverlayPalette.Aurora,
    val paletteVersion: Int = 0,
)

data class DiagnosticResult(
    val ok: Boolean,
    val status: String,
    val detail: String,
)

data class GuardResult(
    val blocked: Boolean,
    val isPayment: Boolean = false,
    val matchedLabel: String? = null,
    val disallowedCoordOnLabeledScreen: Boolean = false,
)

data class SessionReply(
    val ok: Boolean,
    val jsonPayload: String,
    val imageBase64: String? = null,
    val imageMimeType: String? = null,
)

interface DeviceMcpDispatcher {
    suspend fun start(
        clientPid: String,
        goal: String,
        requestedMode: DisplayMode,
    ): SessionReply

    suspend fun observe(
        sessionId: String,
        forceGrid: Boolean,
    ): SessionReply

    suspend fun tap(
        sessionId: String,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        reason: String?,
    ): SessionReply

    suspend fun type(
        sessionId: String,
        text: String,
        index: Int?,
        submit: Boolean,
    ): SessionReply

    suspend fun swipe(
        sessionId: String,
        direction: String?,
        strength: String?,
        coords: IntArray?,
    ): SessionReply

    suspend fun key(
        sessionId: String,
        key: String,
    ): SessionReply

    suspend fun open(
        sessionId: String,
        app: String?,
        url: String?,
    ): SessionReply

    suspend fun askUser(
        sessionId: String,
        question: String,
    ): SessionReply

    suspend fun waitForUser(
        sessionId: String,
        waitId: String,
    ): SessionReply

    suspend fun hold(
        sessionId: String,
        reason: String?,
        question: String?,
    ): SessionReply

    suspend fun finish(
        sessionId: String,
        status: String,
        summary: String,
        keepAppOnMain: Boolean,
    ): SessionReply

    fun attachClientIfHeld(
        sessionId: String,
        clientPid: String,
    ) {}

    suspend fun onClientClosed(clientPid: String)
}

@Stable
interface DeviceControlHost {
    val available: Boolean
    val state: StateFlow<DeviceSessionUiState>

    suspend fun handleMcp(
        clientPid: String,
        rawJson: String,
        readOnly: Boolean,
    ): String?

    suspend fun handleMcpClose(clientPid: String)

    fun cancelActiveSession()

    fun openViewer()

    suspend fun runDiagnostic(): DiagnosticResult
}
