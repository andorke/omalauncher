package dev.omalauncher.system.devicecontrol

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val MAX_VIRTUAL_SESSIONS = 6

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

private const val TASK_CLIENT_PREFIX = "petr-"

internal fun taskDeviceClient(id: String) = TASK_CLIENT_PREFIX + id

internal fun deviceTaskId(client: String): String? =
    if (client.startsWith(TASK_CLIENT_PREFIX)) client.removePrefix(TASK_CLIENT_PREFIX).takeIf { it.isNotBlank() } else null

data class DeviceSessionUiState(
    val sessionId: String = "",
    val displayId: Int? = null,
    val active: Boolean = false,
    val mode: DisplayMode = DisplayMode.Auto,
    val phase: OverlayPhase = OverlayPhase.Idle,
    val step: Int = 0,
    val maxSteps: Int = 20,
    val goal: String = "",
    val thought: String = "",
    val currentPackage: String = "",
    val currentAppLabel: String = "",
    val screenContext: String = "",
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
    val taskId: String? = null,
)

data class DeviceControlUiState(
    val sessions: List<DeviceSessionUiState> = emptyList(),
    val focusedSessionId: String? = null,
    val palette: OverlayPalette = OverlayPalette.Aurora,
    val paletteVersion: Int = 0,
) {
    val focused: DeviceSessionUiState
        get() =
            sessions.firstOrNull { it.sessionId == focusedSessionId }
                ?: sessions.firstOrNull()
                ?: DeviceSessionUiState(palette = palette, paletteVersion = paletteVersion)

    val virtualSessions: List<DeviceSessionUiState>
        get() = sessions.filter { it.running && it.mode == DisplayMode.Virtual }

    val mainSession: DeviceSessionUiState?
        get() = sessions.firstOrNull { it.running && it.mode == DisplayMode.Main }

    val assistantScreens: List<DeviceSessionUiState>
        get() = buildList {
            mainSession?.let { add(it) }
            sessions.filterTo(this) { it.running && it.mode == DisplayMode.Virtual }
        }

    fun actionTarget(id: String?): DeviceSessionUiState? =
        if (id.isNullOrBlank()) null else sessions.firstOrNull { it.sessionId == id && it.running }

    val hasActiveSession: Boolean
        get() = sessions.any { it.running }

    private val DeviceSessionUiState.running: Boolean
        get() = active && phase != OverlayPhase.Exit && phase != OverlayPhase.Idle
}

object ScreenContextExtractor {
    private const val MAX_CONTEXT_LENGTH = 26
    private val IGNORED_LABELS =
        setOf(
            "back",
            "navigate up",
            "close",
            "dismiss",
            "more options",
            "menu",
            "cancel",
            "ok",
            "назад",
            "закрыть",
            "меню",
            "отмена",
            "ещё",
            "еще",
            "далее",
        )
    private val TIME_OR_METRIC = Regex("""^[\d\s:.,%₽$€£+-]+$""")

    fun extract(
        nodes: Collection<UiNode>,
        screenHeight: Int,
        appLabel: String = "",
    ): String {
        if (nodes.isEmpty()) return ""
        val height = screenHeight.coerceAtLeast(1)
        val topBarLimit = (height * 0.16f).toInt()
        val upperLimit = (height * 0.28f).toInt()
        val maxHeaderH = (height * 0.12f).toInt().coerceAtLeast(48)
        val normalizedApp = appLabel.trim().lowercase()

        var bestLabel = ""
        var bestScore = 39
        for (node in nodes) {
            if (node.isPassword || node.editable) continue
            val raw =
                node.text?.trim()?.takeIf { it.isNotEmpty() }
                    ?: node.desc?.trim()?.takeIf { it.isNotEmpty() }
                    ?: continue
            val clean = raw.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
            if (clean.length < 2 || clean.length > 48) continue
            if (TIME_OR_METRIC.matches(clean)) continue
            if (!clean.any { it.isLetter() }) continue
            val lower = clean.lowercase()
            if (lower in IGNORED_LABELS) continue
            if (normalizedApp.isNotEmpty() && lower == normalizedApp) continue

            val b = node.bounds
            var score = 0
            val idLower = node.viewId.orEmpty().lowercase()
            val isTitleId = "title" in idLower || "header" in idLower || "toolbar" in idLower || "heading" in idLower
            if (b.y in 0..topBarLimit && b.h in 10..maxHeaderH) {
                score += 55
                if (!node.clickable) score += 25
                if (isTitleId) score += 20
            } else if (b.y in 0..upperLimit && !node.clickable && b.h in 20..maxHeaderH) {
                score += 42
                if (isTitleId) score += 20
            }
            if (node.checked == true && b.y >= (height * 0.72f).toInt()) {
                score += 50
            }
            if (score <= 0) continue
            if (clean.length in 3..22) {
                score += 12
            } else if (clean.length > 30) {
                score -= 18
            }
            if (score > bestScore) {
                bestScore = score
                bestLabel = clean
            }
        }
        if (bestLabel.isEmpty()) return ""
        return if (bestLabel.length <= MAX_CONTEXT_LENGTH) {
            bestLabel
        } else {
            bestLabel.take(MAX_CONTEXT_LENGTH - 1).trimEnd() + "…"
        }
    }
}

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

    suspend fun swipe(
        sessionId: String,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        count: Int,
    ): SessionReply = swipe(sessionId, direction, strength, coords)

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

object DeviceActionSanitizer {
    private const val MAX_TYPED_PREVIEW_LENGTH = 26
    private const val MAX_TARGET_LENGTH = 48
    private val SENSITIVE_DIGIT_SEQUENCE = Regex("""^(?:\+?[\d\s\-().]{4,})$""")
    private val OTP_OR_PIN_CODE = Regex("""^\d{4,8}$""")
    private val CARD_NUMBER = Regex("""^(?:\d[\s-]?){13,19}$""")
    private val SECRET_VALUE = Regex("""^(?:sk-|ghp_|gho_|glpat-|xox[baprs]-|eyJ)[A-Za-z0-9._-]{8,}$""")

    fun sanitizeTypedText(
        text: String,
        isPassword: Boolean,
        isSensitiveField: Boolean,
    ): String {
        if (isPassword || isSensitiveField) return ""
        val clean = text.replace('\n', ' ').replace('\r', ' ').replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        if (OTP_OR_PIN_CODE.matches(clean) || CARD_NUMBER.matches(clean) || SENSITIVE_DIGIT_SEQUENCE.matches(clean) || SECRET_VALUE.matches(clean)) {
            return ""
        }
        return if (clean.length <= MAX_TYPED_PREVIEW_LENGTH) {
            clean
        } else {
            clean.take(MAX_TYPED_PREVIEW_LENGTH - 1).trimEnd() + "…"
        }
    }

    fun normalizeSwipeDirection(
        direction: String?,
        coords: IntArray?,
    ): String {
        when (direction?.trim()?.lowercase()) {
            "up", "down", "left", "right" -> return direction.trim().lowercase()
        }
        if (coords != null && coords.size == 4) {
            val dx = coords[2] - coords[0]
            val dy = coords[3] - coords[1]
            if (kotlin.math.abs(dy) >= kotlin.math.abs(dx)) {
                if (dy != 0) return if (dy < 0) "down" else "up"
            } else if (dx != 0) {
                return if (dx < 0) "right" else "left"
            }
        }
        return ""
    }

    fun normalizeKeyToken(key: String): String {
        val raw = key.trim().lowercase()
        return when (raw) {
            "back", "keycode_back" -> "back"
            "home", "keycode_home" -> "home"
            "enter", "keycode_enter", "done", "search" -> "enter"
            "recents", "overview", "app_switch", "keycode_app_switch" -> "recents"
            "hide_keyboard", "ime_hide", "escape" -> "hide_keyboard"
            else -> raw.take(24)
        }
    }

    fun sanitizeOpenTarget(
        appLabel: String?,
        url: String?,
    ): String {
        val label = appLabel?.trim().orEmpty()
        if (label.isNotEmpty() && !label.startsWith("http://", ignoreCase = true) && !label.startsWith("https://", ignoreCase = true)) {
            return label.take(MAX_TARGET_LENGTH)
        }
        val rawUrl = (url?.takeIf { it.isNotBlank() } ?: label).trim()
        if (rawUrl.isEmpty()) return ""
        val withoutScheme = rawUrl.substringAfter("://", rawUrl)
        val withoutAuth = withoutScheme.substringAfterLast('@')
        val host = withoutAuth.substringBefore('/').substringBefore('?').substringBefore('#').trim()
        return host.ifEmpty { rawUrl.substringBefore('?').substringBefore('#') }.take(MAX_TARGET_LENGTH)
    }
}

@Stable
data class ScreenResult(val id: String, val success: Boolean, val summary: String)

private val noSessions = MutableStateFlow(DeviceControlUiState()).asStateFlow()
private val noViewer = MutableStateFlow(false).asStateFlow()

interface DeviceControlHost {
    val available: Boolean
    val state: StateFlow<DeviceSessionUiState>
    val sessionsState: StateFlow<DeviceControlUiState>
        get() = noSessions

    suspend fun handleMcp(
        clientPid: String,
        rawJson: String,
        readOnly: Boolean,
    ): String?

    suspend fun handleMcpClose(clientPid: String)

    fun cancelActiveSession()

    fun stopAllSessions(expectedIds: Set<String>) {}

    fun clearUserStopGuard() {}

    fun openViewer()

    fun openViewer(sessionId: String?) {
        openViewer()
    }

    fun pauseSession(sessionId: String? = null) {}

    fun resumeSession(sessionId: String? = null) {}

    fun stopSession(sessionId: String? = null) {
        cancelActiveSession()
    }

    fun focusSession(sessionId: String) {}

    val screenResults: kotlinx.coroutines.flow.Flow<ScreenResult>
        get() = kotlinx.coroutines.flow.emptyFlow()

    val automaticStepLabels: Boolean get() = true

    val viewerVisible: StateFlow<Boolean>
        get() = noViewer

    fun framesFlow(sessionId: String): StateFlow<Bitmap?> = MutableStateFlow<Bitmap?>(null).asStateFlow()

    suspend fun canRunLockedVirtualScreen(): Boolean = false

    suspend fun runDiagnostic(): DiagnosticResult
}
