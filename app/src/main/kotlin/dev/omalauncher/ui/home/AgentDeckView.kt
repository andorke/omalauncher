package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Part
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.ui.markdown.MarkdownContent
import dev.omalauncher.ui.stopReadout
import dev.ai.elements.ui.voice.speakableText
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.formatChatSessionLabel
import dev.omalauncher.assistant.EnvironmentAvailability
import dev.omalauncher.assistant.ReadyHelpSummary
import dev.omalauncher.assistant.TaskCoordinator
import dev.omalauncher.assistant.TaskDelivery
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.ui.AccentSwatchRow
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingTokens
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.ui.home.openui.DeckOpenUiBubble
import dev.omalauncher.ui.home.openui.DeckOpenUiMotion
import dev.omalauncher.ui.home.openui.LocalOpenUiReducedMotion
import dev.omalauncher.ui.home.openui.LocalOpenUiRevealRegistry
import dev.omalauncher.ui.home.openui.LocalOpenUiSessionPool
import dev.omalauncher.ui.home.openui.OpenUiContinueSubmission
import dev.omalauncher.ui.home.openui.OpenUiRevealRegistry
import dev.omalauncher.ui.home.openui.OpenUiSessionPool
import dev.omalauncher.ui.home.openui.isSystemReducedMotion
import dev.omalauncher.ui.home.openui.openUiPressable
import dev.omalauncher.ui.home.openui.rememberLazyAnimatedFloatState
import dev.omalauncher.SettingsActivity
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.voice.AssistantVoice
import dev.omalauncher.voice.EdgeNative
import dev.omalauncher.voice.Profile
import dev.omalauncher.voice.WakeListening
import dev.omalauncher.voice.AgentChatProjection
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.AgentUsageTracker
import dev.omalauncher.voice.ApprovalMode
import dev.omalauncher.voice.DeckTurnLogEntry
import dev.omalauncher.voice.OpenUiBlockKey
import dev.omalauncher.voice.PlanStep
import dev.omalauncher.voice.UsageQuotaState
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

enum class AgentDeckMode(val id: String) {
    Split("split"),
    Full("full"),
    ;

    companion object {
        fun fromId(id: String?): AgentDeckMode = if (id == "full") Full else Split
    }
}

sealed interface DeckSurfaceState {
    data object NoAgents : DeckSurfaceState

    data class Empty(
        val bin: String,
    ) : DeckSurfaceState

    data class Conversing(
        val active: Boolean,
    ) : DeckSurfaceState

    data object AwaitingApproval : DeckSurfaceState

    data object AwaitingInput : DeckSurfaceState
}

private sealed interface DeckPopover {
    data object None : DeckPopover

    data object AgentPicker : DeckPopover

    data object LimitsSheet : DeckPopover

    data object Smartspace : DeckPopover
}

internal fun extractMascotRename(prompt: String): String? {
    val trimmed = prompt.trim()
    if (trimmed.isEmpty()) return null
    val patterns =
        listOf(
            Regex("""(?i)(?:переименуй|назови|зови|называй)\s+(?:маскот[а-я]*|гус[яюе]|его)\s+(?:в\s+|как\s+)?["«“]?([^"»”.,!?\n]{2,32})["»”]?"""),
            Regex("""(?i)(?:смени|поменяй|измени|поставь|сделай)\s+имя\s+(?:маскот[а-я]*|гус[яюе])\s+(?:на\s+)?["«“]?([^"»”.,!?\n]{2,32})["»”]?"""),
            Regex("""(?i)(?:имя\s+маскот[а-я]*|маскот[а-я]*\s+(?:будет|зовут))\s+(?:теперь\s+)?["«“]?([^"»”.,!?\n]{2,32})["»”]?"""),
            Regex("""(?i)(?:rename|call)\s+(?:the\s+)?mascot\s+(?:to\s+)?["«“]?([^"»”.,!?\n]{2,32})["»”]?"""),
        )
    for (p in patterns) {
        val m = p.find(trimmed) ?: continue
        val candidate = m.groupValues[1].trim().trim('"', '«', '»', '“', '”', '\'', ' ', '.', ',', '!', '?')
        if (candidate.length in 2..32) return candidate
    }
    return null
}

internal fun formatElapsedMmSs(elapsedMs: Long): String {
    val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(Locale.US, min, sec)
}

internal fun formatWorkDuration(
    elapsedMs: Long,
    secUnit: String,
    minUnit: String,
): String {
    val ms = elapsedMs.coerceAtLeast(100L)
    if (ms < 10_000L) {
        val tenths = ((ms + 50L) / 100L).coerceAtLeast(1L)
        return "${tenths / 10}.${tenths % 10}$secUnit"
    }
    val totalSec = (ms + 500L) / 1000L
    if (totalSec < 60L) return "$totalSec$secUnit"
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return if (sec == 0L) "$min$minUnit" else "$min$minUnit $sec$secUnit"
}

private class DeckGazeState {
    val x = mutableFloatStateOf(0f)
    val y = mutableFloatStateOf(0f)
    val seq = mutableIntStateOf(0)
}

private sealed interface MascotBannerState {
    data object Hidden : MascotBannerState

    data class Visible(
        val text: String,
    ) : MascotBannerState
}

fun isAgentDeckActive(
    deckEnabled: Boolean,
    faceShowing: Boolean,
    activePage: Int,
    homePage: Int,
    panelShown: Boolean,
): Boolean = deckEnabled && !faceShowing && activePage == homePage && !panelShown

private val QUICK_PROMPTS =
    intArrayOf(
        R.string.deck_quick_1,
        R.string.deck_quick_2,
        R.string.deck_quick_3,
    )

private class DeckLayoutAnchor(
    var coords: LayoutCoordinates? = null,
    var size: IntSize = IntSize.Zero,
    var gooseSquareBounds: Rect = Rect.Zero,
)

@Stable
private class DeckFeedActions(
    val onRegenerate: () -> Unit,
    val onDismissError: () -> Unit,
    val pending: (String) -> VoiceSession.Approval?,
    val onToolDecision: (VoiceSession.Approval, Boolean, Boolean, String?) -> Unit,
    val onInputResponse: (VoiceSession.Approval, String?) -> Unit,
    val resolveImageFile: (String) -> File?,
    val onExpandGallery: (List<DeckImageItem>, Int) -> Unit,
    val onCopyText: (String) -> Unit,
    val onMessageLongPress: (Message) -> Unit,
    val onOpenUiContinue: (OpenUiContinueSubmission) -> Unit,
    val onOpenUiRunPhone: suspend (String, List<String>) -> Boolean,
)

private const val FEED_BOTTOM_ANCHOR_KEY = "deck-bottom-anchor"

@Immutable
internal sealed interface DeckTurnHeaderMode {
    data object None : DeckTurnHeaderMode

    data object Thinking : DeckTurnHeaderMode

    @Immutable
    data class WorkingTools(
        val count: Int,
        val activeLabel: String? = null,
    ) : DeckTurnHeaderMode

    @Immutable
    data class Done(
        val durationMs: Long?,
        val toolsCount: Int,
    ) : DeckTurnHeaderMode
}

internal fun resolveTurnHeaderMode(
    toolsCount: Int,
    isRunningTurn: Boolean,
    hasRunningTools: Boolean,
    durationMs: Long?,
    hasBubbleContent: Boolean,
    chronologyCount: Int = toolsCount,
    activeToolLabel: String? = null,
): DeckTurnHeaderMode =
    when {
        isRunningTurn && (toolsCount > 0 || hasRunningTools) ->
            DeckTurnHeaderMode.WorkingTools(
                count = toolsCount.coerceAtLeast(1),
                activeLabel = activeToolLabel?.trim()?.takeIf { it.isNotEmpty() },
            )
        isRunningTurn -> DeckTurnHeaderMode.Thinking
        toolsCount > 0 || chronologyCount > 0 ->
            DeckTurnHeaderMode.Done(
                durationMs = durationMs,
                toolsCount = maxOf(toolsCount, chronologyCount),
            )
        else -> DeckTurnHeaderMode.None
    }

internal fun computeImeViewportDeltaPx(
    prevHeightPx: Int,
    newHeightPx: Int,
    canScrollForward: Boolean = true,
): Float {
    if (prevHeightPx <= 0 || newHeightPx <= 0 || prevHeightPx == newHeightPx) return 0f
    val delta = (prevHeightPx - newHeightPx).toFloat()
    return if (delta < 0f && !canScrollForward) 0f else delta
}

internal fun computeImeOverlapScrollDeltaPx(
    prevOverlapPx: Int,
    nextOverlapPx: Int,
    followingBottom: Boolean,
    canScrollForward: Boolean,
): Float {
    if (prevOverlapPx == nextOverlapPx || !followingBottom) return 0f
    val delta = (nextOverlapPx - prevOverlapPx).toFloat()
    return if (delta < 0f && !canScrollForward) 0f else delta
}

internal fun computeNextImeVisualShiftPx(
    currentShiftPx: Float,
    overlapPx: Float,
    followingBottom: Boolean,
): Float {
    val clampedOverlap = overlapPx.coerceAtLeast(0f)
    if (clampedOverlap <= 0f) return 0f
    return if (followingBottom) clampedOverlap else minOf(currentShiftPx.coerceAtLeast(0f), clampedOverlap)
}

internal fun selectVisibleChronologyRange(
    totalCount: Int,
    showAll: Boolean,
    tailLimit: Int = 8,
): Pair<Int, Int> {
    if (totalCount <= 0 || showAll || totalCount <= tailLimit) return 0 to 0
    val start = (totalCount - tailLimit).coerceAtLeast(0)
    return start to start
}

internal enum class AssistantSlotKind { Hidden, Typing, Content }

internal fun resolveAssistantSlot(
    msg: Message,
    isLastAssistant: Boolean,
    tabBusy: Boolean,
    hasPendingApprovalOrInput: Boolean,
): AssistantSlotKind {
    if (msg.parts.any(::isVisibleAssistantPart)) return AssistantSlotKind.Content
    return if (isLastAssistant && tabBusy && !hasPendingApprovalOrInput) {
        AssistantSlotKind.Typing
    } else {
        AssistantSlotKind.Hidden
    }
}

internal fun isVisibleAssistantPart(part: Part): Boolean =
    when (part) {
        is TextPart -> part.text.isNotBlank()
        is ToolPart -> true
        is FilePart -> true
        else -> false
    }

internal fun formatStatusLabel(
    raw: String,
    locale: Locale = Locale.getDefault(),
): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    return trimmed.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
    }
}

internal val HOME_CARD_TOP = 6.dp
internal val HOME_GOOSE_SIZE = 70.dp
private val HOME_ACTION_TOP = (HOME_GOOSE_SIZE - 48.dp) / 2
private val GOOSE_HEADER_EXTRA = 16.dp
internal val HOME_FEED_TOP = HOME_GOOSE_SIZE + GOOSE_HEADER_EXTRA - HOME_CARD_TOP
internal val DECK_CARD_TOP_OVERHANG = 20.dp
internal val DECK_GOOSE_REST_SIZE = 84.dp
internal val DECK_GOOSE_SHRUNK_SIZE = 62.dp
internal val DECK_FEED_TOP_PADDING = DECK_GOOSE_REST_SIZE + GOOSE_HEADER_EXTRA - DECK_CARD_TOP_OVERHANG
internal val DECK_TOP_FADE_HEIGHT = 120.dp
internal val DECK_HEADER_HEIGHT = DECK_CARD_TOP_OVERHANG + DECK_FEED_TOP_PADDING

internal fun computeDeckHeaderCutoutDp(scrolledUnder: Boolean): Float = if (scrolledUnder) 70f else 92f

internal class DeckWindowActions(
    val settings: () -> Unit,
    val canAct: (AgentTab) -> Boolean,
    val submit: (AgentTab, String, String?) -> Unit,
    val menu: @Composable (AgentTab, () -> Unit) -> Unit,
    initialPosition: Pair<Any, Int>?,
) {
    private var position = initialPosition

    fun takePosition(): Pair<Any, Int>? = position.also { position = null }
}

@Composable
private fun DeckWindowControls(runtime: Runtime, settings: () -> Unit, close: () -> Unit) {
    Row {
        dev.omalauncher.digitalassistant.ui.DeckCallButton(runtime) {
            SettingsButton(runtime, compact = true, onClick = settings)
        }
        DeckSizeButton(full = true, onClick = close)
    }
}

@Composable
private fun DeckSizeButton(full: Boolean, onClick: () -> Unit) {
    val surfaces = LocalNothingSurfaceColors.current
    val label = stringResource(if (full) R.string.deck_collapse else R.string.deck_expand)
    IconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = label }) {
        Box(
            Modifier.size(28.dp).clip(CircleShape)
                .background(if (full) surfaces.userBubbleFill else surfaces.headerPillFill)
                .border(1.dp, if (full) surfaces.signal.copy(alpha = 0.55f) else surfaces.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            ExpandGlyph(full, if (full) surfaces.userBubbleFg else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
internal fun AgentDeckView(
    runtime: Runtime,
    hub: AgentHub,
    glance: GlanceStore,
    mode: AgentDeckMode,
    onModeChange: (AgentDeckMode) -> Unit,
    onOpenAgents: () -> Unit,
    onOpenApps: (() -> Unit)?,
    modifier: Modifier = Modifier,
    windowActions: DeckWindowActions? = null,
    onSwipeDownShade: (() -> Unit)? = null,
    imeOverlapPx: () -> Int = { 0 },
    resizePx: (() -> Int)? = null,
) {
    val bottomClipPx = { imeOverlapPx() + (resizePx?.invoke() ?: 0) }
    val home = windowActions == null
    val cardTop = if (home) HOME_CARD_TOP else DECK_CARD_TOP_OVERHANG
    val deckMenuTop = if (home) HOME_FEED_TOP + cardTop else cardTop + 42.dp
    val restSize = if (home) HOME_GOOSE_SIZE else DECK_GOOSE_REST_SIZE
    val active = hub.activeTab
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val deckFill = surfaces.deckFill
    var smartspaceOpen by remember { mutableStateOf(false) }
    var tasksSheetOpen by remember { mutableStateOf(false) }
    var taskSheetTarget by remember { mutableStateOf<AssistantSourceTarget?>(null) }
    var taskSheetOpenId by remember { mutableStateOf(0) }
    var callId by remember(active, active?.chat?.epoch) { mutableStateOf<String?>(null) }
    val callEntry = callId?.let { id -> active?.transcript?.firstOrNull { it.call?.id == id } }
    LaunchedEffect(callId, callEntry == null) { if (callEntry == null) callId = null }
    val detail = remember { MutableTransitionState(false) }
    detail.targetState = tasksSheetOpen || callEntry != null
    val behind = if (detail.currentState || detail.targetState) {
        Modifier.clearAndSetSemantics {}.drawWithContent {
            if (!detail.currentState || !detail.targetState) drawContent()
        }
    } else Modifier

    androidx.activity.compose.BackHandler(windowActions != null && smartspaceOpen) { smartspaceOpen = false }
    Box(modifier = modifier.fillMaxWidth()) {
        if (active == null) {
            Box(behind.fillMaxSize()) {
                Surface(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val stroke = 1.15.dp.toPx()
                                val radius = CornerRadius(NothingTokens.CardRadius.toPx())
                                val clip = Path()
                                onDrawWithContent {
                                    val bottom = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(stroke)
                                    drawRoundRect(
                                        color = deckFill,
                                        topLeft = Offset.Zero,
                                        size = Size(size.width, bottom),
                                        cornerRadius = radius,
                                    )
                                    clip.reset()
                                    clip.addRoundRect(RoundRect(0f, 0f, size.width, bottom, radius))
                                    clipPath(clip) { this@onDrawWithContent.drawContent() }
                                }
                            },
                    shape = RoundedCornerShape(NothingTokens.CardRadius),
                    color = Color.Transparent,
                    contentColor = scheme.onSurface,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 10.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        ) {
                            CompactGlanceChip(
                                glance = glance,
                                expanded = smartspaceOpen,
                                onOpenSmartspace = {
                                    tasksSheetOpen = false
                                    smartspaceOpen = !smartspaceOpen
                                },
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (windowActions != null) {
                                DeckWindowControls(runtime, windowActions.settings) { onModeChange(AgentDeckMode.Split) }
                            } else {
                                dev.omalauncher.digitalassistant.ui.DeckCallButton(runtime)
                                DeckSizeButton(full = mode == AgentDeckMode.Full) {
                                    smartspaceOpen = false
                                    tasksSheetOpen = false
                                    onModeChange(if (mode == AgentDeckMode.Full) AgentDeckMode.Split else AgentDeckMode.Full)
                                }
                                val tasks = rememberDeckTasks(runtime)
                                DeckMoreMenu(tasks.attention) { dismiss ->
                                    DeckTasksMenuItem(tasks.count, tasks.attention, tasks.needsBackground) {
                                        dismiss()
                                        smartspaceOpen = false
                                        taskSheetTarget = null
                                        taskSheetOpenId++
                                        tasksSheetOpen = true
                                    }
                                }
                            }
                        }
                        EmptyDeckNotice(onOpenAgents)
                    }
                }
                DeckSurfaceBorder(
                    tab = null,
                    imeOverlapPx = bottomClipPx,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            var popover by remember { mutableStateOf<DeckPopover>(DeckPopover.None) }
            var contextMessage by remember(active, active.chat.epoch) { mutableStateOf<Message?>(null) }
            var lightboxGallery by remember { mutableStateOf<DeckGallerySession?>(null) }
            androidx.activity.compose.BackHandler(
                windowActions != null && (lightboxGallery != null || contextMessage != null || popover != DeckPopover.None),
            ) {
                when {
                    lightboxGallery != null -> lightboxGallery = null
                    contextMessage != null -> contextMessage = null
                    else -> popover = DeckPopover.None
                }
            }
            var copiedToast by remember { mutableStateOf(false) }
            var poked by remember { mutableStateOf(false) }
            var pokeCombo by remember { mutableIntStateOf(0) }
            var lastPokeMs by remember { mutableLongStateOf(0L) }
            val eggBag = remember { GooseEasterEggBag() }
            var activeEgg by remember { mutableStateOf<GooseEasterEgg?>(null) }
            var eggSeq by remember { mutableIntStateOf(0) }
            var snapActive by remember { mutableStateOf(false) }
            var snapRewinding by remember { mutableStateOf(false) }
            var snapContactFired by remember { mutableStateOf(false) }
            val gooseProjection = remember { GooseProjection() }
            val snapElapsedState = remember { mutableFloatStateOf(0f) }
            var snapWordVisible by remember { mutableStateOf(false) }
            var snapAssemblyPlan by remember { mutableStateOf<List<ThanosAssemblyPixel>>(emptyList()) }
            var snapSquareBounds by remember { mutableStateOf(Rect.Zero) }
            val deckAnchor = remember { DeckLayoutAnchor() }
            val gaze = remember { DeckGazeState() }
            val gazeProvider = remember(gaze) { { Offset(gaze.x.floatValue, gaze.y.floatValue) } }
            var rendered3d by remember { mutableStateOf(LauncherStyle.mascot3d) }
            val requested3d = LauncherStyle.mascot3d
            val is3d = rendered3d && !snapActive
            val uiScope = rememberCoroutineScope()
            val clipboard = LocalClipboardManager.current
            val haptics = LocalHapticFeedback.current
            val view = LocalView.current
            val density = LocalDensity.current
            val reducedMotion = remember(view.context) { isSystemReducedMotion(view.context) }
            val animationsEnabled = android.animation.ValueAnimator.areAnimatorsEnabled() && !reducedMotion
            var clayStageFailed by remember(requested3d) { mutableStateOf(false) }
            DisposableEffect(gooseProjection) {
                onDispose {
                    gooseProjection.claySnapActive.value = false
                    gooseProjection.claySnapV3Visible.value = false
                    gooseProjection.claySnapV4Playing.value = false
                    gooseProjection.claySnapRewinding.value = false
                }
            }
            val deckMotionVisible = agentMotionVisible() && lightboxGallery == null
            LaunchedEffect(poked, lastPokeMs) {
                if (poked) {
                    delay(1_200L)
                    poked = false
                }
            }
            LaunchedEffect(activeEgg, eggSeq, deckMotionVisible) {
                val running = activeEgg ?: return@LaunchedEffect
                if (deckMotionVisible) delay(running.durationMs)
                activeEgg = null
            }
            LaunchedEffect(snapActive, deckMotionVisible, snapRewinding, animationsEnabled, clayStageFailed) {
                if (!snapActive) return@LaunchedEffect
                gooseProjection.claySnapRewinding.value = snapRewinding
                if (!deckMotionVisible || !animationsEnabled || clayStageFailed) {
                    rendered3d = snapRewinding
                    snapActive = false
                    snapWordVisible = false
                    snapAssemblyPlan = emptyList()
                    gooseProjection.claySnapActive.value = false
                    gooseProjection.claySnapV3Visible.value = false
                    gooseProjection.claySnapV4Playing.value = false
                    gooseProjection.claySnapRewinding.value = false
                    gooseProjection.stageDim.floatValue = 0f
                    return@LaunchedEffect
                }
                val initial = snapElapsedState.floatValue
                gooseProjection.claySnapActive.value = true
                val durationSec = GOOSE_CLAY_TO2D_DURATION_SEC
                val contactSec = GOOSE_CLAY_TO2D_SNAP_SEC
                val start = withFrameNanos { it }
                val rewindSpeed = (initial / 0.90f).coerceAtLeast(2.5f)
                while (deckMotionVisible) {
                    val delta = withFrameNanos { (it - start) / 1_000_000_000f }
                    val elapsed =
                        if (snapRewinding) (initial - delta * rewindSpeed).coerceAtLeast(0f)
                        else (initial + delta).coerceAtMost(durationSec)
                    snapElapsedState.floatValue = elapsed
                    gooseProjection.claySnapV3Visible.value = elapsed < GOOSE_CLAY_TO2D_V3_DURATION_SEC
                    gooseProjection.claySnapV4Playing.value =
                        elapsed >= GOOSE_CLAY_TO2D_V4_START_SEC && elapsed <= GOOSE_CLAY_TO2D_V4_END_SEC
                    if (!snapRewinding && !snapContactFired && elapsed >= contactSec) {
                        snapContactFired = true
                        triggerGooseHaptic(view, haptics)
                    }
                    snapWordVisible = !snapRewinding && elapsed >= contactSec && elapsed < contactSec + 0.67f
                    if (elapsed == 0f && snapRewinding || elapsed >= durationSec) break
                }
                rendered3d = snapRewinding
                snapActive = false
                snapWordVisible = false
                snapAssemblyPlan = emptyList()
                gooseProjection.claySnapActive.value = false
                gooseProjection.claySnapV3Visible.value = false
                gooseProjection.claySnapV4Playing.value = false
                gooseProjection.claySnapRewinding.value = false
            }
            LaunchedEffect(gaze) {
                snapshotFlow { gaze.seq.intValue }.collectLatest { seq ->
                    if (seq > 0) {
                        delay(2_400L)
                        gaze.x.floatValue = 0f
                        gaze.y.floatValue = 0f
                    }
                }
            }
            LaunchedEffect(copiedToast) {
                if (copiedToast) {
                    delay(1400L)
                    copiedToast = false
                }
            }
            LaunchedEffect(active.bin) {
                popover = DeckPopover.None
                contextMessage = null
                hub.refreshQuota(active.bin, force = false)
            }

            val setMascot3d: (Boolean) -> Unit = { want3d ->
                popover = DeckPopover.None
                poked = false
                activeEgg = null
                if (snapActive) snapRewinding = want3d
                runtime.style.update { it.with(Style.MASCOT_3D, want3d) }
            }
            val startThanosSnap: () -> Unit = {
                if (!snapActive) {
                    popover = DeckPopover.None
                    smartspaceOpen = false
                    tasksSheetOpen = false
                    activeEgg = null
                    poked = false
                    gaze.x.floatValue = 0f
                    gaze.y.floatValue = 0f
                    val compactPx = with(density) { restSize.toPx() }
                    val gooseBounds = deckAnchor.gooseSquareBounds
                    val sz = deckAnchor.size
                    snapSquareBounds =
                        if (gooseBounds.width in (compactPx * 0.7f)..(compactPx * 1.25f)) {
                            gooseBounds
                        } else {
                            Rect(
                                Offset((sz.width.toFloat() - compactPx) * 0.5f, 0f),
                                Size(compactPx, compactPx),
                            )
                        }
                    val awake = active.gooseState.awakeForTransition()
                    snapAssemblyPlan = buildThanosAssemblyPlan(GooseKingFrames.render(awake, timeSec = 0f))
                    snapElapsedState.floatValue = 0f
                    snapWordVisible = false
                    snapRewinding = false
                    snapContactFired = false
                    gooseProjection.claySnapActive.value = true
                    gooseProjection.claySnapV3Visible.value = true
                    gooseProjection.claySnapV4Playing.value = false
                    gooseProjection.claySnapRewinding.value = false
                    snapActive = true
                }
            }
            LaunchedEffect(requested3d) {
                when (gooseModeRoute(
                    rendered3d, requested3d, snapActive, gooseProjection.stageActive.value,
                    deckMotionVisible && animationsEnabled,
                )) {
                    GooseModeRoute.Morph -> {
                        val flash = rendered3d && !requested3d && deckMotionVisible && !animationsEnabled
                        rendered3d = requested3d
                        if (flash) {
                            snapWordVisible = true
                            try { delay(650) } finally { snapWordVisible = false }
                        }
                    }
                    GooseModeRoute.Snap -> {
                        if (snapActive) snapRewinding = false else startThanosSnap()
                    }
                    GooseModeRoute.RewindSnap -> snapRewinding = true
                }
            }
            val openTerminal = {
                popover = DeckPopover.None
                val cmd = if (windowActions == null) "cd ${shellQuote(active.cwd)} && ${active.bin}; exec bash"
                    else "cd ${shellQuote(active.activeCwd)}; exec bash"
                val found = runtime.agents.installed.firstOrNull { it.bin == active.bin }
                runtime.terminal(cmd, found?.name ?: active.label, found)
            }
            val toggleFull = {
                popover = DeckPopover.None
                smartspaceOpen = false
                tasksSheetOpen = false
                onModeChange(if (mode == AgentDeckMode.Full) AgentDeckMode.Split else AgentDeckMode.Full)
            }

            var prevIndex by remember { mutableIntStateOf(0) }
            val currentIndex = hub.tabs.indexOfFirst { it.bin == active.bin }.coerceAtLeast(0)
            val direction = if (currentIndex >= prevIndex) 1 else -1
            LaunchedEffect(currentIndex) { prevIndex = currentIndex }

            val tabScrollControllers = remember { mutableMapOf<String, DeckScrollController>() }
            val activeScrollController = remember(active.bin) { tabScrollControllers.getOrPut(active.bin) { DeckScrollController() } }
            val activeListState = activeScrollController.listState
            var mascotShrunk by remember(active.bin) { mutableStateOf(false) }
            LaunchedEffect(activeScrollController, active.bin) {
                snapshotFlow {
                    (activeScrollController.isUserScrolling && activeListState.isScrollInProgress) to activeScrollController.canScrollTowardTop
                }.collectLatest { (scrolling, awayFromTop) ->
                    when {
                        !awayFromTop -> mascotShrunk = false
                        scrolling -> mascotShrunk = true
                        mascotShrunk -> {
                            delay(2_200L)
                            mascotShrunk = false
                        }
                    }
                }
            }

            val resolveImage = remember(runtime, active.cwd) { { src: String -> resolveDeckImageFile(runtime, src, active.cwd) } }
            val handleExpandGallery = remember { { items: List<DeckImageItem>, idx: Int -> lightboxGallery = DeckGallerySession(items, idx) } }
            val baseUriHandler = LocalUriHandler.current
            val linkContext = LocalContext.current
            var linkMissingToast by remember { mutableStateOf(false) }
            LaunchedEffect(linkMissingToast) {
                if (linkMissingToast) {
                    delay(1600L)
                    linkMissingToast = false
                }
            }
            val deckUriHandler =
                remember(runtime, baseUriHandler, linkContext, active.cwd) {
                    DeckLinkHandler(
                        context = linkContext,
                        runtime = runtime,
                        cwd = active.cwd,
                        fallback = baseUriHandler,
                        onImage = { src -> lightboxGallery = DeckGallerySession(listOf(DeckImageItem(src, src.substringAfterLast('/'))), 0) },
                        onMissing = { linkMissingToast = true },
                    )
                }
            val handleCopyText =
                remember(clipboard, haptics) {
                    { txt: String ->
                        clipboard.setText(AnnotatedString(txt))
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        copiedToast = true
                    }
                }
            val handleMessageLongPress =
                remember(haptics, active, active.chat.epoch) {
                    { msg: Message ->
                        popover = DeckPopover.None
                        smartspaceOpen = false
                        tasksSheetOpen = false
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        contextMessage = msg
                    }
                }
            val handleOpenUiRunPhone: suspend (String, List<String>) -> Boolean =
                remember(runtime, windowActions, active) {
                    { cmd, args ->
                        windowActions?.canAct?.invoke(active) != false &&
                            runtime.phoneBridge.runOpenUiCommand(cmd, args) is dev.omalauncher.linux.PhoneBridge.Answer.Ok
                    }
                }

            val gooseCenterYPx = with(density) { (restSize / 2).toPx() }
            val cardTopPx = with(density) { cardTop.toPx() }
            val cardCornerPx = with(density) { NothingTokens.CardRadius.toPx() }
            Box(
                behind
                    .fillMaxSize()
                    .onGloballyPositioned { deckAnchor.coords = it }
                    .onSizeChanged { deckAnchor.size = it }
                    .pointerInput(gooseCenterYPx, deckAnchor) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val sz = deckAnchor.size
                            val w = sz.width.toFloat().coerceAtLeast(1f)
                            val h = sz.height.toFloat().coerceAtLeast(1f)
                            val cx = w * 0.5f
                            val gx = ((down.position.x - cx) / (w * 0.36f)).coerceIn(-1f, 1f)
                            val gy = ((down.position.y - gooseCenterYPx) / (h * 0.45f)).coerceIn(-1f, 1f)
                            gaze.x.floatValue = gx
                            gaze.y.floatValue = gy
                            gaze.seq.intValue++
                        }
                    },
            ) {
                Surface(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(top = cardTop)
                            .drawWithCache {
                                val stroke = 1.15.dp.toPx()
                                val radius = CornerRadius(NothingTokens.CardRadius.toPx())
                                val clip = Path()
                                onDrawWithContent {
                                    val bottom = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(stroke)
                                    drawRoundRect(
                                        color = deckFill,
                                        topLeft = Offset.Zero,
                                        size = Size(size.width, bottom),
                                        cornerRadius = radius,
                                    )
                                    clip.reset()
                                    clip.addRoundRect(RoundRect(0f, 0f, size.width, bottom, radius))
                                    clipPath(clip) { this@onDrawWithContent.drawContent() }
                                }
                            },
                    shape = RoundedCornerShape(NothingTokens.CardRadius),
                    color = Color.Transparent,
                    contentColor = scheme.onSurface,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        AnimatedContent(
                            targetState = active.bin,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                if (reducedMotion) {
                                    fadeIn(DeckOpenUiMotion.effectsFast(true)) togetherWith fadeOut(DeckOpenUiMotion.effectsFast(true))
                                } else {
                                    (slideInHorizontally(DeckOpenUiMotion.offsetStandard(false)) { w -> direction * (w / 5) } + fadeIn(DeckOpenUiMotion.effectsFast(false))) togetherWith
                                        (slideOutHorizontally(DeckOpenUiMotion.offsetStandard(false)) { w -> -direction * (w / 5) } + fadeOut(DeckOpenUiMotion.effectsFast(false)))
                                }
                            },
                            label = "agentTabFeed",
                        ) { bin ->
                            val tab = hub.tab(bin) ?: active
                            val tabScrollController = remember(bin) { tabScrollControllers.getOrPut(bin) { DeckScrollController() } }
                            CompositionLocalProvider(
                                LocalUriHandler provides deckUriHandler,
                                LocalOpenUiReducedMotion provides reducedMotion,
                            ) {
                                AgentTabFeed(
                                    runtime = runtime,
                                    tab = tab,
                                    hub = hub,
                                    scrollController = tabScrollController,
                                    onOpenAgents = onOpenAgents,
                                    hasInstalledAgent = runtime.agents.installed.any { it.bin == tab.bin },
                                    windowActions = windowActions,
                                    onSwipeDownShade = onSwipeDownShade,
                                    resolveImageFile = resolveImage,
                                    onExpandGallery = handleExpandGallery,
                                    onCopyText = handleCopyText,
                                    onMessageLongPress = handleMessageLongPress,
                                    onOpenUiRunPhone = handleOpenUiRunPhone,
                                    onOpenCall = { if (tab === active) callId = it },
                                    imeOverlapPx = imeOverlapPx,
                                    resizePx = resizePx,
                                )
                            }
                        }

                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(DECK_TOP_FADE_HEIGHT)
                                .background(
                                    Brush.verticalGradient(
                                        0f to deckFill.copy(alpha = 0.97f),
                                        0.20f to deckFill.copy(alpha = 0.84f),
                                        0.40f to deckFill.copy(alpha = 0.54f),
                                        0.67f to deckFill.copy(alpha = 0.12f),
                                        1f to deckFill.copy(alpha = 0f),
                                    ),
                                ),
                        )
                    }
                }

                val eggBackdrop = animateFloatAsState(
                    if (activeEgg != null && deckMotionVisible) .36f else 0f,
                    tween(if (!deckMotionVisible) 0 else if (activeEgg != null) 200 else 220),
                    label = "gooseBackdrop",
                )
                Canvas(Modifier.fillMaxSize().zIndex(1.5f)) {
                    if (deckMotionVisible) {
                        val snapDim = if (snapActive && gooseProjection.claySnapActive.value) {
                            sampleGooseClayTo2d(snapElapsedState.floatValue).dimAlpha
                        } else 0f
                        val dim = maxOf(eggBackdrop.value, gooseProjection.stageDim.floatValue, snapDim)
                        if (dim > 0f) {
                            val bottom = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(cardTopPx)
                            drawRoundRect(
                                color = Color(0xFF06070B).copy(alpha = dim),
                                topLeft = Offset(0f, cardTopPx),
                                size = Size(size.width, (bottom - cardTopPx).coerceAtLeast(0f)),
                                cornerRadius = CornerRadius(cardCornerPx),
                            )
                        }
                    }
                }

                DeckSurfaceBorder(
                    tab = active,
                    imeOverlapPx = bottomClipPx,
                    modifier = Modifier.fillMaxSize().padding(top = cardTop).zIndex(1.8f),
                )

                FloatingDeckOverlay(
                    runtime = runtime,
                    hub = hub,
                    glance = glance,
                    smartspaceOpen = smartspaceOpen,
                    tab = active,
                    mode = mode,
                    popover = popover,
                    deckFill = deckFill,
                    poked = poked,
                    pokeCombo = pokeCombo,
                    scrolledUnder = mascotShrunk,
                    is3d = is3d,
                    activeEgg = activeEgg,
                    eggSeq = eggSeq,
                    snapActive = snapActive,
                    snapElapsedProvider = { snapElapsedState.floatValue },
                    snapAssemblyPlan = snapAssemblyPlan,
                    projection = gooseProjection,
                    gooseExposed = lightboxGallery == null,
                    gazeProvider = gazeProvider,
                    onGooseBoundsChanged = { coords ->
                        val root = deckAnchor.coords
                        if (root != null && root.isAttached && coords.isAttached) {
                            val topLeft = root.localPositionOf(coords, Offset.Zero)
                            deckAnchor.gooseSquareBounds =
                                Rect(
                                    topLeft,
                                    Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                )
                        }
                    },
                    onPoke = {
                        if (snapActive || gooseProjection.stageActive.value) return@FloatingDeckOverlay
                        if (is3d) {
                            popover = DeckPopover.None
                            smartspaceOpen = false
                            tasksSheetOpen = false
                            poked = false
                            activeEgg = eggBag.next()
                            eggSeq++
                        } else {
                            val now = System.currentTimeMillis()
                            pokeCombo = if (now - lastPokeMs < 2_200L) (pokeCombo + 1).coerceAtMost(3) else 1
                            lastPokeMs = now
                            poked = true
                        }
                        if (active.gooseState == GooseState.Ask || active.gooseState == GooseState.Question) {
                            activeScrollController.launchJumpToBottom(uiScope, reducedMotion)
                        }
                    },
                    onLongPressMascot = {
                        setMascot3d(!LauncherStyle.mascot3d)
                    },
                    onToggleAgentPicker = {
                        smartspaceOpen = false
                        tasksSheetOpen = false
                        popover = if (popover == DeckPopover.AgentPicker) DeckPopover.None else DeckPopover.AgentPicker
                    },
                    onToggleLimits = {
                        smartspaceOpen = false
                        tasksSheetOpen = false
                        val opening = popover != DeckPopover.LimitsSheet
                        popover = if (opening) DeckPopover.LimitsSheet else DeckPopover.None
                        if (opening) {
                            hub.refreshBranch(active)
                            hub.refreshQuota(active.bin, force = true)
                        }
                    },
                    onToggleSmartspace = {
                        popover = DeckPopover.None
                        tasksSheetOpen = false
                        smartspaceOpen = !smartspaceOpen
                    },
                    onOpenTasks = {
                        popover = DeckPopover.None
                        smartspaceOpen = false
                        taskSheetTarget =
                            AssistantSourceTarget(
                                chat = active.followKey,
                                agentBin = active.bin,
                                label = formatChatSessionLabel(active.label, active.sessionTitle, active.bin),
                            )
                        taskSheetOpenId++
                        tasksSheetOpen = true
                    },
                    onToggleFull = toggleFull,
                    onSettings = windowActions?.settings,
                    modifier = Modifier.align(Alignment.TopCenter).zIndex(2.2f),
                )

                if (deckMotionVisible && gooseProjection.clayTo3dActive.value && !clayStageFailed) {
                    val sz = deckAnchor.size
                    val stage = computeGooseClayStageRect(
                        deckWidth = sz.width.toFloat().coerceAtLeast(1f),
                        deckHeight = (sz.height - bottomClipPx().coerceAtLeast(0)).toFloat().coerceAtLeast(1f),
                        centerYRatio = 0.45f,
                        tileBottom = deckAnchor.gooseSquareBounds.bottom,
                    )
                    val stageSizeDp = with(density) { stage.width.toDp() }
                    GooseClayStageVideo(
                        clip = GooseClayClipId.V1_TO3D,
                        playing = gooseProjection.clayTo3dV1Playing.value,
                        rewinding = false,
                        positionMsProvider = {
                            (gooseProjection.clayTo3dElapsedMs.floatValue - GOOSE_CLAY_TO3D_V1_START_MS).toInt()
                        },
                        alphaProvider = {
                            sampleGooseClayTo3d(gooseProjection.clayTo3dElapsedMs.floatValue).v1Alpha
                        },
                        onFailed = { clayStageFailed = true },
                        modifier = Modifier
                            .zIndex(2.4f)
                            .offset { IntOffset(stage.left.roundToInt(), stage.top.roundToInt()) }
                            .size(stageSizeDp),
                    )
                }

                Canvas(Modifier.fillMaxSize().zIndex(2.5f)) {
                    if (deckMotionVisible && gooseProjection.clayTo3dActive.value) {
                        val flat = gooseProjection.clayTo3dFlatFrame.value
                        val colors = gooseProjection.clayTo3dColors.value
                        if (flat != null && colors != null) {
                            drawGooseClayTo3dOverlay(
                                sample = sampleGooseClayTo3d(gooseProjection.clayTo3dElapsedMs.floatValue),
                                tileBounds = deckAnchor.gooseSquareBounds,
                                deckHeight = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(1f),
                                flatFrame = flat,
                                colors = colors,
                            )
                        }
                    }
                }

                if (snapActive || snapWordVisible) {
                    val snapDustBackPath = remember { Path() }
                    val snapDustFrontPath = remember { Path() }
                    val snapDustPoseBuf = remember { FloatArray(10) }
                    val snapAccent = if (LauncherStyle.isNothing) scheme.primary else LauncherStyle.signalColor
                    Box(Modifier.fillMaxSize().zIndex(5.5f)) {
                        if (gooseProjection.claySnapActive.value && !clayStageFailed) {
                            val sz = deckAnchor.size
                            val stage = computeGooseClayStageRect(
                                deckWidth = sz.width.toFloat().coerceAtLeast(1f),
                                deckHeight = (sz.height - bottomClipPx().coerceAtLeast(0)).toFloat().coerceAtLeast(1f),
                                centerYRatio = 0.48f,
                                tileBottom = snapSquareBounds.bottom,
                            )
                            val stageSizeDp = with(density) { stage.width.toDp() }
                            Canvas(Modifier.fillMaxSize()) {
                                drawGooseClayTo2dBackOverlay(
                                    sample = sampleGooseClayTo2d(snapElapsedState.floatValue),
                                    squareBounds = snapSquareBounds,
                                    deckHeight = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(1f),
                                    flakePath = snapDustBackPath,
                                )
                            }
                            GooseClayStageVideo(
                                clip = GooseClayClipId.V4_TO2D,
                                playing = gooseProjection.claySnapV4Playing.value,
                                rewinding = snapRewinding,
                                positionMsProvider = {
                                    ((snapElapsedState.floatValue - GOOSE_CLAY_TO2D_V4_START_SEC) * 1_000f).toInt()
                                },
                                alphaProvider = {
                                    sampleGooseClayTo2d(snapElapsedState.floatValue).v4Alpha
                                },
                                onFailed = {
                                    clayStageFailed = true
                                    gooseProjection.claySnapActive.value = false
                                },
                                modifier = Modifier
                                    .offset { IntOffset(stage.left.roundToInt(), stage.top.roundToInt()) }
                                    .size(stageSizeDp),
                            )
                        }
                        if (gooseProjection.claySnapActive.value) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawGooseClayTo2dOverlay(
                                    sample = sampleGooseClayTo2d(snapElapsedState.floatValue),
                                    squareBounds = snapSquareBounds,
                                    deckHeight = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(1f),
                                    assemblyPlan = snapAssemblyPlan,
                                    accent = snapAccent,
                                    flakePath = snapDustFrontPath,
                                    poseBuf = snapDustPoseBuf,
                                )
                            }
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = snapWordVisible,
                            enter = if (reducedMotion) fadeIn(tween(100)) else
                                scaleIn(spring(dampingRatio = 0.56f, stiffness = 660f), initialScale = 0.42f) + fadeIn(tween(75)),
                            exit = if (reducedMotion) fadeOut(tween(100)) else
                                scaleOut(tween(155), targetScale = 0.75f) + fadeOut(tween(145)),
                            modifier = Modifier.layout { measurable, constraints ->
                                val label = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                                layout(label.width, label.height) {
                                    val sz = deckAnchor.size
                                    val visibleH = (sz.height - bottomClipPx().coerceAtLeast(0)).toFloat().coerceAtLeast(1f)
                                    val anchor = if (reducedMotion) deckAnchor.gooseSquareBounds.center else
                                        computeGooseClaySnapBadgeAnchor(sz.width.toFloat().coerceAtLeast(1f), visibleH, snapSquareBounds.bottom)
                                    val edge = 12.dp.toPx()
                                    val gap = if (reducedMotion) deckAnchor.gooseSquareBounds.width * 0.55f else 10.dp.toPx()
                                    val right = anchor.x + gap + label.width + edge <= sz.width
                                    val x = if (right) anchor.x + gap else anchor.x - gap - label.width
                                    val t = if (reducedMotion) 0f else
                                        ((snapElapsedState.floatValue - GOOSE_CLAY_TO2D_SNAP_SEC) / 0.82f).coerceIn(0f, 1f)
                                    val y = anchor.y - label.height - 30.dp.toPx() * t * t
                                    label.placeWithLayer(
                                        x.coerceIn(edge, (sz.width - label.width - edge).coerceAtLeast(edge)).roundToInt(),
                                        y.coerceIn(edge, (visibleH - label.height - edge).coerceAtLeast(edge)).roundToInt(),
                                    ) {
                                        rotationZ = if (reducedMotion) 0f else (if (right) -1f else 1f) * (8f + 6f * t)
                                    }
                                }
                            },
                        ) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(12.dp, 12.dp, 12.dp, 3.dp))
                                    .background(Color(0xFFFFDE43))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                BasicText(
                                    stringResource(R.string.goose_snap_word),
                                    style =
                                        Display.copy(
                                            color = Color(0xFF18140C),
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Black,
                                        ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = popover != DeckPopover.None,
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(130)),
                    modifier = Modifier.fillMaxSize().zIndex(4f),
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .drawWithCache {
                                val radius = CornerRadius(cardCornerPx)
                                onDrawBehind {
                                    val bottom = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(cardTopPx)
                                    drawRoundRect(
                                        color = Color.Black.copy(alpha = 0.24f),
                                        topLeft = Offset(0f, cardTopPx),
                                        size = Size(size.width, (bottom - cardTopPx).coerceAtLeast(0f)),
                                        cornerRadius = radius,
                                    )
                                }
                            }
                            .pointerInput(Unit) { detectTapGestures { popover = DeckPopover.None } },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = popover == DeckPopover.AgentPicker,
                    enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 540f), initialScale = 0.92f) + fadeIn(tween(150)),
                    exit = scaleOut(tween(120), targetScale = 0.94f) + fadeOut(tween(110)),
                    modifier = Modifier.align(Alignment.TopStart).padding(top = deckMenuTop, start = 8.dp).zIndex(6f),
                ) {
                    AgentPickerPopover(
                        runtime = runtime,
                        onManage = {
                            popover = DeckPopover.None
                            onOpenAgents()
                        },
                        onApps = onOpenApps?.let { open ->
                            {
                                popover = DeckPopover.None
                                open()
                            }
                        },
                        hub = hub,
                        active = active,
                        styleStore = runtime.style,
                        is3d = is3d,
                        approvalMode = hub.approvalMode,
                        onSetApprovalMode = hub::setApprovalMode,
                        onSetEffort = { level -> hub.setEffort(level, active.bin) },
                        onSet3d = setMascot3d,
                        onSelect = { bin ->
                            hub.selectTab(bin)
                            popover = DeckPopover.None
                        },
                        onNewSession = {
                            hub.newSession(active.bin)
                            popover = DeckPopover.None
                        },
                        onOpenTerminal = openTerminal,
                        assistantActions = windowActions?.let { window ->
                            {
                                window.menu(active) { popover = DeckPopover.None }
                            }
                        },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = popover == DeckPopover.LimitsSheet,
                    enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 540f), initialScale = 0.92f) + fadeIn(tween(150)),
                    exit = scaleOut(tween(120), targetScale = 0.94f) + fadeOut(tween(110)),
                    modifier = Modifier.align(Alignment.TopStart).padding(top = deckMenuTop, start = 8.dp).zIndex(5f),
                ) {
                    SessionInspectPopover(
                        hub = hub,
                        active = active,
                        tabs = hub.tabs,
                        approvalMode = hub.approvalMode,
                        onSetApprovalMode = hub::setApprovalMode,
                        onSetEffort = { level -> hub.setEffort(level, active.bin) },
                        onCopySessionId = { id ->
                            clipboard.setText(AnnotatedString(id))
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            copiedToast = true
                        },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = linkMissingToast,
                    enter = scaleIn(spring(dampingRatio = 0.8f, stiffness = 500f), initialScale = 0.86f) + fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .offset { IntOffset(0, -bottomClipPx().coerceAtLeast(0)) }
                            .padding(bottom = 14.dp)
                            .zIndex(6f),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = scheme.inverseSurface,
                        contentColor = scheme.inverseOnSurface,
                        shadowElevation = 6.dp,
                    ) {
                        BasicText(
                            stringResource(R.string.deck_link_missing),
                            Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            style = Mono.copy(color = scheme.inverseOnSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        )
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = copiedToast,
                    enter = scaleIn(spring(dampingRatio = 0.8f, stiffness = 500f), initialScale = 0.86f) + fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .offset { IntOffset(0, -bottomClipPx().coerceAtLeast(0)) }
                            .padding(bottom = 14.dp)
                            .zIndex(6f),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = scheme.inverseSurface,
                        contentColor = scheme.inverseOnSurface,
                        shadowElevation = 6.dp,
                    ) {
                        BasicText(
                            formatStatusLabel(stringResource(R.string.deck_copied)),
                            Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            style = Mono.copy(color = scheme.inverseOnSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        )
                    }
                }

                contextMessage?.let { selectedMsg ->
                    val text = selectedMsg.text.trim()
                    TelegramMessageMenu(
                        runtime = runtime,
                        tab = active,
                        message = selectedMsg,
                        assistant = windowActions != null,
                        onDismiss = { contextMessage = null },
                        onCopy = { copyText ->
                            if (copyText.isNotEmpty()) {
                                clipboard.setText(AnnotatedString(copyText))
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                copiedToast = true
                            }
                            contextMessage = null
                        },
                        onRetry = {
                            val prompt = if (selectedMsg.role == Role.USER) text else active.chat.lastUserPrompt()
                            if (!prompt.isNullOrBlank()) sendDeckAction(hub, active, windowActions, prompt)
                            contextMessage = null
                        },
                    )
                }

                lightboxGallery?.let { session ->
                    DeckImageGalleryLightbox(
                        session = session,
                        resolveLocalFile = resolveImage,
                        onDismiss = { lightboxGallery = null },
                    )
                }
            }
        }

        val sheetTopOffset = if (active != null) deckMenuTop else 42.dp
        val sheetScrimTop = if (active != null) cardTop else 0.dp
        androidx.compose.animation.AnimatedVisibility(
            visible = smartspaceOpen,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(130)),
            modifier = Modifier.fillMaxSize().zIndex(7f),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val topPx = sheetScrimTop.toPx()
                        val radius = CornerRadius(NothingTokens.CardRadius.toPx())
                        onDrawBehind {
                            val bottom = (size.height - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(topPx)
                            drawRoundRect(
                                color = Color.Black.copy(alpha = 0.24f),
                                topLeft = Offset(0f, topPx),
                                size = Size(size.width, (bottom - topPx).coerceAtLeast(0f)),
                                cornerRadius = radius,
                            )
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { smartspaceOpen = false } },
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = smartspaceOpen,
            enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 500f), initialScale = 0.93f) + fadeIn(tween(150)),
            exit = scaleOut(tween(120), targetScale = 0.94f) + fadeOut(tween(110)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = sheetTopOffset, start = 6.dp, end = 6.dp).zIndex(8f),
        ) {
            SmartspaceProSheet(
                runtime = runtime,
                glance = glance,
                active = active,
                onDismiss = { smartspaceOpen = false },
            )
        }

        val motionMs = if (LocalReduceMotion.current) 0 else 210
        AnimatedVisibility(
            visibleState = detail,
            enter = fadeIn(tween(motionMs)) + slideInHorizontally(tween(motionMs)) { it / 12 },
            exit = fadeOut(tween(motionMs * 2 / 3)) + slideOutHorizontally(tween(motionMs)) { it / 12 },
            modifier = Modifier.matchParentSize().zIndex(9f)
                .padding(top = if (active == null) 0.dp else cardTop)
                .layout { child, constraints ->
                    val height = (constraints.maxHeight - bottomClipPx().coerceAtLeast(0)).coerceAtLeast(0)
                    val page = child.measure(constraints.copy(minHeight = height, maxHeight = height))
                    layout(constraints.maxWidth, constraints.maxHeight) { page.place(0, 0) }
                },
        ) {
            val initialCall = remember { callEntry }
            val conversation = callEntry ?: initialCall.takeUnless { tasksSheetOpen }
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(NothingTokens.CardRadius),
                color = deckFill.copy(alpha = 1f),
                border = BorderStroke(1.dp, surfaces.border),
            ) {
                if (conversation != null) {
                    CallConversation(conversation, allowExport = home) { callId = null }
                } else {
                    key(taskSheetOpenId) {
                        AssistantTaskSheet(
                            coordinator = runtime.assistantTasks,
                            device = runtime.deviceControl,
                            linuxAvailable = runtime.linuxRunning,
                            onContinueTask = runtime::continueAssistantTask,
                            manualTaskIds = runtime.manualTaskIds,
                            onEnableBackgroundAndCheck = { runtime.enableAssistantBackgroundAndCheck() },
                            onDismiss = { tasksSheetOpen = false },
                            isQueued = runtime.liveAgent::queued,
                            callActivity = runtime.liveAgent::activity,
                            syncSources = runtime::syncAssistantSources,
                            scanSources = runtime::scanAssistantSources,
                            onSourceChanged = runtime::onAssistantSourcesChanged,
                            originTarget = taskSheetTarget,
                        )
                    }
                }
            }
        }
    }
}

internal data class DeckTasks(
    val ready: ReadyHelpSummary,
    val total: Int,
    val needsBackground: Boolean,
    val running: Int = 0,
) {
    val count get() = ready.totalActionable.takeIf { it > 0 } ?: running.takeIf { it > 0 } ?: total
    val attention get() = ready.visible || needsBackground || running > 0
}

@Composable
private fun rememberDeckTasks(runtime: Runtime): DeckTasks {
    val state = runtime.assistantTasks.uiState
    return remember(state) {
        val now = System.currentTimeMillis()
        DeckTasks(
            TaskDelivery.readyHelpSummary(state, now),
            state.tasks.values.count { TaskDelivery.isCardVisible(it, state.presentations[it.taskId], now) },
            !state.settings.backgroundEnabled && state.tasks.values.any { !it.isTerminal && it.scope.allowBackground },
            state.runningCalls().size,
        )
    }
}

@Composable
private fun DeckMoreMenu(
    attention: Boolean,
    badge: String? = null,
    offset: DpOffset = DpOffset.Zero,
    items: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val more = stringResource(R.string.files_more)
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, Modifier.size(48.dp).semantics { contentDescription = more }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (badge != null) {
                    Text(badge, maxLines = 1, style = MonoCode.copy(fontSize = 10.5.sp), color = scheme.primary)
                }
                Canvas(Modifier.size(16.dp, 24.dp)) {
                    for (i in -1..1) drawCircle(scheme.onSurface, 1.8.dp.toPx(), center + Offset(0f, i * 6.dp.toPx()))
                    if (attention) drawCircle(scheme.primary, 2.6.dp.toPx(), Offset(size.width - 2.6.dp.toPx(), 3.dp.toPx()))
                }
            }
        }
        DeckActionMenu(open, { open = false }, offset) {
            items { open = false }
        }
    }
}

@Composable
private fun DeckTasksMenuItem(count: Int, attention: Boolean, needsBackground: Boolean, onOpen: () -> Unit) {
    DeckMenuRow(
        title = stringResource(R.string.assistant_tasks_title),
        mark = DetailMark.Tasks,
        hint = if (needsBackground) stringResource(R.string.assistant_tasks_enable_bg_cta) else null,
        value = count.takeIf { it > 0 }?.toString(),
        focus = attention, onClick = onOpen,
    )
}

@Composable
private fun DeckSurfaceBorder(
    tab: AgentTab?,
    imeOverlapPx: () -> Int,
    modifier: Modifier = Modifier,
) {
    val surfaces = LocalNothingSurfaceColors.current
    val alert = tab?.approvals?.isNotEmpty() == true
    val busy = tab?.busy == true
    val borderColor =
        animateColorAsState(
            targetValue =
                when {
                    alert -> surfaces.signal
                    busy -> surfaces.borderStrong
                    else -> surfaces.border
                },
            animationSpec = MotionSpecs.colorSpec(LocalReduceMotion.current),
            label = "deckBorder",
        )
    Spacer(
        modifier.drawWithCache {
            val stroke = 1.dp.toPx()
            val half = stroke * 0.5f
            val radius = CornerRadius(NothingTokens.CardRadius.toPx())
            val border = Stroke(stroke)
            onDrawBehind {
                val bottom = (size.height - imeOverlapPx().coerceAtLeast(0)).coerceAtLeast(stroke)
                drawRoundRect(
                    color = borderColor.value,
                    topLeft = Offset(half, half),
                    size = Size((size.width - stroke).coerceAtLeast(0f), (bottom - stroke).coerceAtLeast(0f)),
                    cornerRadius = radius,
                    style = border,
                )
            }
        },
    )
}

@Composable
private fun CompactGlanceChip(
    glance: GlanceStore,
    expanded: Boolean,
    onOpenSmartspace: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val item = glance.activeItem()
    val count = glance.items.size
    val minUnit = stringResource(R.string.deck_dur_m)
    val display = remember(item, minUnit) { GlanceReducer.formatChip(item, minUnit) }
    val bg by animateColorAsState(
        targetValue = if (expanded) surfaces.userBubbleFill else surfaces.headerPillFill,
        animationSpec = MotionSpecs.colorSpec(LocalReduceMotion.current),
        label = "glanceChipBg",
    )
    val borderColor by animateColorAsState(
        targetValue =
            when {
                expanded -> surfaces.signal.copy(alpha = 0.55f)
                display.urgent -> surfaces.signal.copy(alpha = 0.52f)
                else -> surfaces.border
            },
        animationSpec = MotionSpecs.colorSpec(LocalReduceMotion.current),
        label = "glanceChipBorder",
    )
    val leadColor =
        when {
            expanded -> scheme.onPrimaryContainer
            display.urgent -> scheme.primary
            else -> scheme.onSurface
        }
    val primaryColor = if (expanded) scheme.onPrimaryContainer else scheme.onSurface.copy(alpha = 0.92f)

    Row(
        modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderColor, CircleShape)
            .tactilePress(onTap = onOpenSmartspace, onLongPress = { glance.cycle() }, hapticOnTap = true)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        AnimatedContent(
            targetState = display,
            modifier = Modifier.weight(1f, fill = false),
            transitionSpec = {
                (slideInVertically(tween(200)) { it / 2 } + fadeIn(tween(170))) togetherWith
                    (slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(120)))
            },
            label = "compactGlanceChip",
        ) { chip ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (chip.icon) {
                    GlanceChipIcon.UrgentDot ->
                        BlinkingAccentDot(
                            color = if (expanded) scheme.onPrimaryContainer else scheme.primary,
                            dotSize = 6.dp,
                        )

                    GlanceChipIcon.CalmDot ->
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(if (expanded) scheme.onPrimaryContainer else scheme.onSurfaceVariant.copy(alpha = 0.72f)),
                        )

                    GlanceChipIcon.Weather ->
                        WxVectorIcon(chip.wx, if (expanded) scheme.onPrimaryContainer else scheme.onSurface)

                    GlanceChipIcon.Alarm ->
                        AlarmGlyph(if (expanded) scheme.onPrimaryContainer else scheme.primary)
                }
                val lead = chip.lead
                if (!lead.isNullOrBlank()) {
                    BasicText(
                        lead,
                        style =
                            MonoCode.copy(
                                color = leadColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (chip.primary.isNotBlank()) {
                    BasicText(
                        chip.primary,
                        Modifier.weight(1f, fill = false),
                        style =
                            Mono.copy(
                                color = primaryColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (count > 1) {
            Column(
                verticalArrangement = Arrangement.spacedBy(1.5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                for (i in 0 until count.coerceAtMost(3)) {
                    val activeDot = i == (glance.activeIndex % count.coerceAtMost(3))
                    Box(
                        Modifier
                            .size(if (activeDot) 3.dp else 2.2.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    expanded && activeDot -> scheme.onPrimaryContainer
                                    expanded -> scheme.onPrimaryContainer.copy(alpha = 0.40f)
                                    activeDot -> scheme.primary
                                    else -> scheme.outlineVariant
                                },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun AlarmGlyph(color: Color) {
    Canvas(Modifier.size(11.dp)) {
        val u = size.width / 12f
        val stroke = Stroke(width = 1.45f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(color, 3.8f * u, Offset(6f * u, 6.6f * u), style = stroke)
        drawLine(color, Offset(6f * u, 6.6f * u), Offset(6f * u, 4.4f * u), 1.35f * u, StrokeCap.Round)
        drawLine(color, Offset(6f * u, 6.6f * u), Offset(7.7f * u, 7.4f * u), 1.35f * u, StrokeCap.Round)
        drawLine(color, Offset(1.8f * u, 3.1f * u), Offset(3.8f * u, 1.4f * u), 1.45f * u, StrokeCap.Round)
        drawLine(color, Offset(10.2f * u, 3.1f * u), Offset(8.2f * u, 1.4f * u), 1.45f * u, StrokeCap.Round)
    }
}

@Composable
private fun SmartspaceProSheet(
    runtime: Runtime,
    glance: GlanceStore,
    active: AgentTab?,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val panels = runtime.widgets.services.panels
    val modes = runtime.widgets.services.modes
    var torchElapsed by remember(glance.torchOn, glance.torchSinceMs) {
        mutableStateOf(
            if (glance.torchOn && glance.torchSinceMs > 0L) {
                formatElapsedMmSs(System.currentTimeMillis() - glance.torchSinceMs)
            } else {
                ""
            },
        )
    }
    LaunchedEffect(glance.torchOn, glance.torchSinceMs) {
        while (glance.torchOn && glance.torchSinceMs > 0L) {
            torchElapsed = formatElapsedMmSs(System.currentTimeMillis() - glance.torchSinceMs)
            delay(1_000L)
        }
    }
    val surfaces = LocalNothingSurfaceColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(NothingTokens.CardRadius),
        color = surfaces.menuFill,
        border = BorderStroke(1.dp, surfaces.borderStrong),
        shadowElevation = 14.dp,
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(scheme.primary))
                    BasicText(
                        stringResource(R.string.deck_smartspace_title),
                        style = Display.copy(color = scheme.onSurface, fontSize = 11.5.sp),
                    )
                }
                BasicText(
                    LauncherStyle.mascotName.uppercase(),
                    style = Display.copy(color = scheme.primary, fontSize = 10.sp),
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (glance.torchOn) scheme.primaryContainer else scheme.surfaceContainerHighest,
                border = BorderStroke(1.dp, if (glance.torchOn) scheme.primary else scheme.outlineVariant.copy(alpha = 0.7f)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(
                            stringResource(R.string.qs_torch),
                            style = Display.copy(color = if (glance.torchOn) scheme.onPrimaryContainer else scheme.onSurfaceVariant, fontSize = 10.sp),
                        )
                        BasicText(
                            if (glance.torchOn) {
                                listOf(stringResource(R.string.deck_glance_torch_on), torchElapsed).filter { it.isNotEmpty() }.joinToString(" · ")
                            } else {
                                stringResource(R.string.deck_glance_torch_off)
                            },
                            style = Mono.copy(color = if (glance.torchOn) scheme.onPrimaryContainer else scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (glance.torchOn) scheme.primary else scheme.primaryContainer)
                            .tactilePress(onTap = { glance.toggleTorch() }, hapticOnTap = true)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        BasicText(
                            stringResource(if (glance.torchOn) R.string.style_off else R.string.style_on),
                            style = MonoCode.copy(color = if (glance.torchOn) scheme.onPrimary else scheme.onPrimaryContainer, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }

            val cards = glance.items.filterNot { it.kind is GlanceKind.Torch }.take(4)
            for (card in cards) {
                Surface(
                    shape = RoundedCornerShape(15.dp),
                    color = scheme.surfaceContainerHighest.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, if (card.urgent) scheme.primary.copy(alpha = 0.45f) else scheme.outlineVariant.copy(alpha = 0.55f)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            BasicText(
                                card.tag,
                                style = Display.copy(color = if (card.urgent) scheme.primary else scheme.onSurfaceVariant, fontSize = 9.5.sp),
                            )
                            BasicText(
                                card.headline,
                                style = Mono.copy(color = scheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val rightText = card.meta ?: card.tempLabel
                        if (!rightText.isNullOrBlank()) {
                            BasicText(
                                rightText,
                                style = MonoCode.copy(color = scheme.primary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val quickPanels =
                    listOf(
                        R.string.qs_wifi to "wifi",
                        R.string.qs_bluetooth to "bluetooth",
                        R.string.qs_volume to "volume",
                        R.string.qs_dnd to "dnd",
                    )
                for ((lblRes, key) in quickPanels) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(scheme.surfaceContainerHighest)
                            .border(1.dp, scheme.outlineVariant, CircleShape)
                            .tactilePress(
                                onTap = {
                                    if (key == "dnd") {
                                        if (!modes.dnd(dev.omalauncher.widgets.lang.Str("toggle")) {}) panels.open("dnd")
                                    } else {
                                        panels.open(key)
                                    }
                                    onDismiss()
                                },
                                hapticOnTap = true,
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        BasicText(
                            stringResource(lblRes),
                            style = Mono.copy(color = scheme.onSurface, fontSize = 11.5.sp),
                        )
                    }
                }
            }

            if (active != null) {
                val badge = AgentUsageTracker.formatCompactBadge(active.usageState)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.primaryContainer.copy(alpha = 0.28f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    BasicText(
                        "${LauncherStyle.mascotName} · ${active.label.uppercase()}",
                        style = Display.copy(color = scheme.onSurface, fontSize = 10.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (badge != null) {
                        BasicText(
                            badge,
                            style = MonoCode.copy(color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun homeQuotaFits(available: androidx.compose.ui.unit.Dp, agent: String, badge: String, inMenu: Boolean): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(available, agent, badge, inMenu, measurer, density) {
        with(density) {
            val labelWidth = measurer.measure(agent.uppercase(), Display.copy(fontSize = 11.sp)).size.width.toDp()
            val valueWidth = measurer.measure(badge, MonoCode.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)).size.width.toDp()
            val agentWidth = 42.dp + labelWidth
            val quotaWidth = if (inMenu) 48.dp else maxOf(48.dp, 21.dp + valueWidth)
            (!inMenu || valueWidth <= 30.dp) && agentWidth + 4.dp + quotaWidth <= available
        }
    }
}

@Composable
private fun DeckGlanceMenuItem(glance: GlanceStore, onOpen: () -> Unit) {
    val item = glance.activeItem()
    val unit = stringResource(R.string.deck_dur_m)
    val chip = remember(item, unit) { GlanceReducer.formatChip(item, unit) }
    val preview = listOfNotNull(chip.lead, chip.primary).filter { it.isNotBlank() }.joinToString(" · ")
    DeckMenuRow(
        title = stringResource(R.string.deck_smartspace_title),
        mark = DetailMark.Cards, hint = preview, focus = chip.urgent,
        onHold = if (glance.items.size > 1) glance::cycle else null, onClick = onOpen,
    )
}

@Composable
private fun FloatingDeckOverlay(
    runtime: Runtime,
    hub: AgentHub,
    glance: GlanceStore,
    smartspaceOpen: Boolean,
    tab: AgentTab,
    mode: AgentDeckMode,
    popover: DeckPopover,
    deckFill: Color,
    poked: Boolean,
    pokeCombo: Int,
    scrolledUnder: Boolean,
    is3d: Boolean,
    activeEgg: GooseEasterEgg?,
    eggSeq: Int,
    snapActive: Boolean,
    snapElapsedProvider: () -> Float,
    snapAssemblyPlan: List<ThanosAssemblyPixel>,
    projection: GooseProjection,
    gooseExposed: Boolean,
    gazeProvider: () -> Offset,
    onGooseBoundsChanged: (LayoutCoordinates) -> Unit,
    onPoke: () -> Unit,
    onLongPressMascot: () -> Unit,
    onToggleAgentPicker: () -> Unit,
    onToggleLimits: () -> Unit,
    onToggleSmartspace: () -> Unit,
    onOpenTasks: () -> Unit,
    onToggleFull: () -> Unit,
    onSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val statusDot =
        when (tab.gooseState) {
            GooseState.Failed -> scheme.error
            GooseState.Done, GooseState.Ready -> scheme.tertiary
            GooseState.Off -> scheme.onSurfaceVariant
            else -> scheme.primary
        }
    val surfaces = LocalNothingSurfaceColors.current
    val reduceMotion = LocalReduceMotion.current
    val cutoutWidth by animateDpAsState(
        targetValue = if (onSettings == null) {
            (if (scrolledUnder) DECK_GOOSE_SHRUNK_SIZE else HOME_GOOSE_SIZE) + 8.dp
        } else computeDeckHeaderCutoutDp(scrolledUnder).dp,
        animationSpec = if (reduceMotion) androidx.compose.animation.core.snap() else spring(dampingRatio = 0.84f, stiffness = 520f),
        label = "gooseHeaderCutout",
    )

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val actionsWidth = (maxWidth - cutoutWidth) / 2 - 8.dp
        val home = onSettings == null
        val homeSpan = (maxWidth - HOME_GOOSE_SIZE - 8.dp) / 2 - 8.dp
        val callByAgent = if (home) homeSpan < 48.dp * 3 else actionsWidth < 148.dp
        val fontScale = LocalDensity.current.fontScale
        val tight = home && callByAgent && homeSpan < 112.dp * fontScale
        val compact = if (home) callByAgent && homeSpan < 128.dp * fontScale else actionsWidth < 128.dp * fontScale
        val gutter = if (tight || (!home && compact)) 4.dp else 8.dp
        val badgeText = AgentUsageTracker.formatCompactBadge(tab.usageState)
        val quotaFits = home && badgeText != null && homeQuotaFits(homeSpan, tab.label, badgeText, callByAgent)
        val moreButton: @Composable () -> Unit = {
            key(tab, mode) {
                val tasks = rememberDeckTasks(runtime)
                DeckMoreMenu(
                    attention = tasks.attention || glance.activeItem().urgent,
                    badge = badgeText.takeIf { callByAgent && quotaFits },
                    offset = DpOffset(0.dp, HOME_ACTION_TOP + GOOSE_HEADER_EXTRA + 4.dp),
                ) { dismiss ->
                    DeckModelPicker(hub, tab, onSelected = dismiss) {
                        DeckTasksMenuItem(tasks.count, tasks.attention, tasks.needsBackground) {
                            dismiss()
                            onOpenTasks()
                        }
                        DeckMenuRow(stringResource(R.string.deck_limits_title), DetailMark.Meter, value = badgeText) {
                            dismiss()
                            onToggleLimits()
                        }
                        DeckGlanceMenuItem(glance) { dismiss(); onToggleSmartspace() }
                    }
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    top = if (home) HOME_ACTION_TOP else DECK_CARD_TOP_OVERHANG - 2.dp,
                    start = gutter,
                    end = gutter,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (tight) 0.dp else 4.dp),
            ) agent@{
                Row(
                    Modifier
                        .weight(1f, fill = false)
                        .tactilePress(onTap = onToggleAgentPicker, hapticOnTap = true)
                        .padding(vertical = if (home) 10.dp else 0.dp)
                        .height(28.dp)
                        .clip(CircleShape)
                        .background(if (popover == DeckPopover.AgentPicker) surfaces.userBubbleFill else surfaces.headerPillFill)
                        .border(1.dp, if (popover == DeckPopover.AgentPicker) surfaces.signal.copy(alpha = 0.55f) else surfaces.border, CircleShape)
                        .padding(horizontal = if (tight) 4.dp else if (compact) 5.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (tight) 2.dp else if (compact) 3.dp else 5.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(statusDot))
                    BasicText(
                        tab.label.uppercase(),
                        Modifier.weight(1f, fill = false),
                        style =
                            Display.copy(
                                color = if (popover == DeckPopover.AgentPicker) surfaces.userBubbleFg else scheme.onSurface,
                                fontSize = 11.sp,
                            ),
                        autoSize = if (compact) TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 11.sp) else null,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ChevronDownGlyph(
                        color = if (popover == DeckPopover.AgentPicker) surfaces.userBubbleFg else scheme.onSurface,
                        flipped = popover == DeckPopover.AgentPicker,
                    )
                }

                if (callByAgent) {
                    if (onSettings == null) dev.omalauncher.digitalassistant.ui.DeckCallButton(runtime)
                    else dev.omalauncher.digitalassistant.ui.DeckCallButton(runtime) {
                        SettingsButton(runtime, compact = true, onClick = onSettings)
                    }
                    return@agent
                }
                if (home && !quotaFits) return@agent
                val quotaPct = AgentUsageTracker.compactRingPercent(tab.usageState)
                val isRemaining = AgentUsageTracker.isRemainingQuota(tab.usageState)
                val ringColor =
                    when {
                        popover == DeckPopover.LimitsSheet -> surfaces.userBubbleFg
                        isRemaining && quotaPct != null && quotaPct <= 15 -> scheme.error
                        isRemaining && quotaPct != null && quotaPct <= 35 -> scheme.tertiary
                        !isRemaining && quotaPct != null && quotaPct >= 85 -> scheme.error
                        else -> surfaces.signal
                    }
                val limitsLabel = stringResource(R.string.deck_limits_title)
                Row(
                    Modifier
                        .tactilePress(onTap = onToggleLimits, hapticOnTap = true)
                        .semantics { contentDescription = limitsLabel }
                        .then(if (home) Modifier.height(48.dp).widthIn(min = 48.dp) else Modifier
                            .height(28.dp)
                            .clip(CircleShape)
                            .background(if (popover == DeckPopover.LimitsSheet) surfaces.userBubbleFill else surfaces.headerPillFill)
                            .border(1.dp, if (popover == DeckPopover.LimitsSheet) surfaces.signal.copy(alpha = 0.55f) else surfaces.border, CircleShape))
                        .padding(horizontal = if (home) 2.dp else 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    UsageRingGlyph(
                        percent = quotaPct,
                        activeColor = ringColor,
                        trackColor = scheme.outlineVariant,
                    )
                    if (badgeText != null && !compact) {
                        BasicText(
                            badgeText,
                            style =
                                MonoCode.copy(
                                    color = if (popover == DeckPopover.LimitsSheet) surfaces.userBubbleFg else ringColor,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            Spacer(Modifier.width(cutoutWidth.coerceAtLeast(0.dp)))

            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (home) 0.dp else 4.dp, Alignment.End),
            ) {
                if (onSettings == null) {
                    if (!callByAgent) dev.omalauncher.digitalassistant.ui.DeckCallButton(runtime)
                    DeckSizeButton(full = mode == AgentDeckMode.Full, onClick = onToggleFull)
                    moreButton()
                } else {
                    if (actionsWidth >= 196.dp) CompactGlanceChip(
                        glance = glance,
                        expanded = smartspaceOpen,
                        onOpenSmartspace = onToggleSmartspace,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (callByAgent) DeckSizeButton(full = true, onClick = onToggleFull)
                    else DeckWindowControls(runtime, onSettings, onToggleFull)
                }
            }
        }

        val nod = remember(tab) { Animatable(0f) }
        var previousArrival by remember(tab) { mutableLongStateOf(tab.arrival) }
        LaunchedEffect(tab.arrival, reduceMotion) {
            if (previousArrival == tab.arrival || reduceMotion) return@LaunchedEffect
            previousArrival = tab.arrival
            nod.snapTo(0f)
            nod.animateTo(1f, tween(86))
            nod.animateTo(0f, spring(dampingRatio = 0.53f, stiffness = 420f))
        }
        CenterGooseCluster(
            tab = tab,
            deckFill = deckFill,
            poked = poked,
            pokeCombo = pokeCombo,
            scrolledUnder = scrolledUnder,
            is3d = is3d,
            activeEgg = activeEgg,
            eggSeq = eggSeq,
            snapActive = snapActive,
            snapElapsedProvider = snapElapsedProvider,
            snapAssemblyPlan = snapAssemblyPlan,
            projection = projection,
            gooseExposed = gooseExposed,
            home = home,
            gazeProvider = gazeProvider,
            onGooseBoundsChanged = onGooseBoundsChanged,
            onPoke = onPoke,
            onLongPress = onLongPressMascot,
            modifier = Modifier.align(Alignment.TopCenter).graphicsLayer {
                translationY = nod.value * 4.dp.toPx()
                rotationZ = -4f * nod.value
            },
        )
    }
}

@Composable
internal fun MascotNameBadge(
    label: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    BasicText(
        text = label.uppercase(),
        modifier = modifier
            .widthIn(max = 152.dp)
            .clip(CircleShape)
            .background(Color(0xFF0B0C10))
            .border(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.62f), CircleShape)
            .padding(horizontal = if (compact) 5.dp else 10.dp, vertical = 2.dp),
        style = Display.copy(color = Color(0xFFF7F8FC), fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
        autoSize = if (compact) TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 9.5.sp) else null,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun CenterGooseCluster(
    tab: AgentTab,
    deckFill: Color,
    poked: Boolean,
    pokeCombo: Int,
    scrolledUnder: Boolean,
    is3d: Boolean,
    activeEgg: GooseEasterEgg?,
    eggSeq: Int,
    snapActive: Boolean,
    snapElapsedProvider: () -> Float,
    snapAssemblyPlan: List<ThanosAssemblyPixel>,
    projection: GooseProjection,
    gooseExposed: Boolean,
    gazeProvider: () -> Offset,
    onGooseBoundsChanged: (LayoutCoordinates) -> Unit,
    onPoke: () -> Unit,
    onLongPress: () -> Unit,
    home: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val reduceMotion = LocalReduceMotion.current
    val muted = dev.omalauncher.digitalassistant.ui.activeDeckCall()?.muted == true
    val quietInk by animateFloatAsState(
        if (muted) 1f else 0f, tween(if (reduceMotion) 0 else 190), label = "deckCallMute",
    )
    val gooseFilter = remember(quietInk) {
        if (quietInk == 0f) null else {
            val matrix = androidx.compose.ui.graphics.ColorMatrix()
            matrix.setToSaturation(1f - quietInk)
            for (row in 0..2) for (column in 0..2) {
                matrix[row, column] = matrix[row, column] * (1f - .28f * quietInk)
            }
            androidx.compose.ui.graphics.ColorFilter.colorMatrix(matrix)
        }
    }
    val gooseSize by animateDpAsState(
        targetValue =
            when {
                snapActive -> if (home) HOME_GOOSE_SIZE else DECK_GOOSE_REST_SIZE
                activeEgg != null -> 156.dp
                poked && !is3d && !reduceMotion -> 108.dp
                scrolledUnder -> DECK_GOOSE_SHRUNK_SIZE
                home -> HOME_GOOSE_SIZE
                else -> DECK_GOOSE_REST_SIZE
            },
        animationSpec = if (snapActive) spring(dampingRatio = 1f, stiffness = 520f) else spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "floatingGooseSize",
    )
    val perchTopPad by animateDpAsState(
        targetValue = if (scrolledUnder && activeEgg == null && !poked && !snapActive) 6.dp else 0.dp,
        animationSpec = spring(dampingRatio = 1f, stiffness = 380f),
        label = "goosePerchTop",
    )
    val banner = resolveMascotBanner(tab, poked, pokeCombo, activeEgg)
    val bubbles = remember(eggSeq, activeEgg) { mutableStateListOf(0, 1, 2, 3, 4) }
    val activity = MascotActivityClassifier.classify(tab.gooseState, tab.lastAct)
    val nameHidden = snapActive || projection.stageActive.value
    val nameAlpha =
        animateFloatAsState(
            targetValue = if (nameHidden) 0f else 1f,
            animationSpec = tween(if (nameHidden) 220 else 340, easing = FastOutSlowInEasing),
            label = "gooseNameAlpha",
        )
    val nameScale =
        animateFloatAsState(
            targetValue = if (nameHidden) 0.72f else 1f,
            animationSpec = if (nameHidden) tween(220) else spring(dampingRatio = 0.56f, stiffness = 360f),
            label = "gooseNameScale",
        )
    val nameLiftY =
        animateDpAsState(
            targetValue = if (nameHidden) 10.dp else 0.dp,
            animationSpec = if (nameHidden) tween(220) else spring(dampingRatio = 0.62f, stiffness = 380f),
            label = "gooseNameLift",
        )
    val safeGooseSize = gooseSize.coerceAtLeast(1.dp)
    val housingShape = RoundedCornerShape((safeGooseSize.value * 0.22f).coerceAtLeast(0f).dp)
    val collarShape = RoundedCornerShape(((safeGooseSize.value + 4f) * 0.22f).coerceAtLeast(0f).dp)

    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier.padding(top = perchTopPad.coerceAtLeast(0.dp), bottom = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(safeGooseSize + 4.dp)
                    .graphicsLayer {
                        alpha = if (projection.clayTo3dActive.value || snapActive || activeEgg != null) 0f else 1f
                    }
                    .shadow(elevation = 12.dp, shape = housingShape, clip = false)
                    .background(deckFill, collarShape),
            )
            GooseKingMatrix(
                state = tab.gooseState,
                size = safeGooseSize,
                is3d = is3d,
                activeEgg = activeEgg,
                eggSeq = eggSeq,
                activity = activity,
                actions = tab.gooseActions,
                snapActive = snapActive,
                snapElapsedProvider = snapElapsedProvider,
                snapAssemblyPlan = snapAssemblyPlan,
                sharedProjection = projection,
                exposed = gooseExposed,
                gazeProvider = gazeProvider,
                onPoke = onPoke,
                onLongPress = onLongPress,
                modifier = Modifier.onGloballyPositioned(onGooseBoundsChanged)
                    .graphicsLayer { colorFilter = gooseFilter },
            )

            if (activeEgg == GooseEasterEgg.BubblePop && bubbles.isNotEmpty()) {
                val offsets =
                    remember {
                        listOf(
                            Offset(-46f, -38f),
                            Offset(44f, -44f),
                            Offset(-52f, 18f),
                            Offset(50f, 14f),
                            Offset(0f, -54f),
                        )
                    }
                for (id in bubbles.toList()) {
                    val pos = offsets[id % offsets.size]
                    Box(
                        Modifier
                            .offset(x = pos.x.dp, y = pos.y.dp)
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = 0.30f))
                            .border(1.2.dp, Color.White.copy(alpha = 0.72f), CircleShape)
                            .clickable {
                                bubbles.remove(id)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                    )
                }
            }

            MascotNameBadge(
                label = LauncherStyle.mascotName,
                compact = home,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .then(if (home) Modifier.widthIn(max = 112.dp) else Modifier)
                    .offset(y = 6.dp)
                    .graphicsLayer {
                        alpha = nameAlpha.value
                        scaleX = nameScale.value
                        scaleY = nameScale.value
                        translationY = nameLiftY.value.toPx()
                    },
            )
        }

        AnimatedContent(
            targetState = banner,
            transitionSpec = {
                (scaleIn(spring(dampingRatio = 0.78f, stiffness = 500f), initialScale = 0.88f) + fadeIn(tween(150))) togetherWith
                    (scaleOut(tween(110), targetScale = 0.90f) + fadeOut(tween(100)))
            },
            label = "mascotStatusBanner",
        ) { currentBanner ->
            when (currentBanner) {
                MascotBannerState.Hidden -> Spacer(Modifier.height(1.dp))

                is MascotBannerState.Visible -> {
                    val bubbleBg = Color(0xEE14151D)
                    val bubbleFg = Color(0xFFF5F6FA)
                    val bubbleBorder = scheme.primary.copy(alpha = 0.40f)
                    Row(
                        Modifier
                            .widthIn(max = 224.dp)
                            .clip(CircleShape)
                            .background(bubbleBg)
                            .border(1.dp, bubbleBorder, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            currentBanner.text,
                            style =
                                Mono.copy(
                                    color = bubbleFg,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BlinkingAccentDot(
    color: Color,
    dotSize: androidx.compose.ui.unit.Dp = 6.dp,
) {
    val infinite = rememberInfiniteTransition(label = "museDot")
    val pulse =
        infinite.animateFloat(
            initialValue = 0.28f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(720, easing = LinearEasing), RepeatMode.Reverse),
            label = "museDotPulse",
        )
    Canvas(Modifier.size(dotSize)) {
        val p = pulse.value
        val c = Offset(size.width * 0.5f, size.height * 0.5f)
        drawCircle(color = color.copy(alpha = 0.28f * p), radius = size.minDimension * 0.48f, center = c)
        drawCircle(color = color.copy(alpha = p), radius = size.minDimension * 0.30f, center = c)
    }
}

@Composable
private fun resolveMascotBanner(
    tab: AgentTab,
    poked: Boolean,
    pokeCombo: Int,
    activeEgg: GooseEasterEgg?,
): MascotBannerState {
    if (activeEgg != null) return MascotBannerState.Visible(stringResource(activeEgg.quoteRes))
    if (poked) return MascotBannerState.Visible(stringResource(resolveGoosePokeQuoteRes(tab.gooseState, pokeCombo)))
    return MascotBannerState.Hidden
}

@Composable
internal fun WakeMenuRow() {
    if (!EdgeNative.available) return
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val enabled = AssistantVoice.wakeEnabled(context)
    val enrolled = Profile.Wake.exists(context)
    val reason = WakeListening.unavailable(context, AssistantVoice.options(context))
    val setup = !enrolled || !enabled && reason != 0
    val control = if (setup) {
        Modifier.clickable {
            context.startActivity(SettingsActivity.intent(context, SettingsPage.DigitalAssistant, null))
        }
    } else {
        Modifier.toggleable(enabled, role = androidx.compose.ui.semantics.Role.Switch) {
            AssistantVoice.setWakeEnabled(context, it)
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(control)
            .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.edge_wake), style = Mono.copy(color = scheme.onSurface, fontSize = 12.5.sp))
            if (enabled && !setup) {
                val status = when {
                    reason != 0 -> reason
                    WakeListening.failure != 0 -> WakeListening.failure
                    else -> WakeListening.status
                }
                if (status != R.string.edge_wake_on) {
                    BasicText(stringResource(status), style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp))
                }
            }
        }
        if (setup) {
            BasicText(stringResource(R.string.settings_title), style = Mono.copy(color = scheme.primary, fontSize = 12.sp))
        } else {
            Switch(checked = enabled, onCheckedChange = null)
        }
    }
}

@Composable
internal fun AgentPickerPopover(
    runtime: Runtime,
    onManage: () -> Unit,
    onApps: (() -> Unit)?,
    hub: AgentHub,
    active: AgentTab,
    styleStore: StyleStore,
    is3d: Boolean,
    approvalMode: ApprovalMode,
    onSetApprovalMode: (ApprovalMode) -> Unit,
    onSetEffort: (String?) -> Unit,
    onSet3d: ((Boolean) -> Unit)?,
    onSelect: (String) -> Unit,
    onNewSession: () -> Unit,
    onOpenTerminal: () -> Unit,
    assistantActions: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    Surface(
        modifier = Modifier.width(276.dp),
        shape = RoundedCornerShape(NothingTokens.InnerRadius),
        color = surfaces.menuFill,
        border = BorderStroke(1.dp, surfaces.borderStrong),
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val installed = runtime.voice.voiceAgents
            for (t in hub.tabs) {
                if (assistantActions != null && installed.none { it.bin == t.bin }) continue
                val selected = t.bin == active.bin
                val live = t.phase != VoiceSession.Phase.Off
                val badge = AgentUsageTracker.formatCompactBadge(t.usageState)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) scheme.primaryContainer else Color.Transparent)
                        .clickable { onSelect(t.bin) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (live) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.5f)),
                    )
                    BasicText(
                        t.label.uppercase(),
                        Modifier.weight(1f),
                        style =
                            Display.copy(
                                color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                                fontSize = 12.sp,
                            ),
                        maxLines = 1,
                    )
                    if (badge != null) {
                        BasicText(
                            badge,
                            style =
                                MonoCode.copy(
                                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                ),
                            maxLines = 1,
                        )
                    }
                }
            }
            if (assistantActions == null || installed.isNotEmpty()) DeckModelPicker(hub, active)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).tactilePress(onTap = onManage, hapticOnTap = true)
                    .heightIn(min = 48.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText(stringResource(R.string.prompt_manage_agents).trim().removeSuffix("…"), Modifier.weight(1f),
                    style = Mono.copy(color = scheme.primary, fontSize = 13.sp))
                Box(Modifier.graphicsLayer { rotationZ = -90f }) { ChevronDownGlyph(scheme.primary, flipped = false) }
            }
            if (assistantActions != null) assistantActions() else {
                dev.omalauncher.digitalassistant.ui.ScreenAccessActions(runtime)
                WakeMenuRow()
            }
            if (assistantActions != null && installed.isEmpty()) {
                if (runtime.linuxRunning) {
                    dev.omalauncher.digitalassistant.ui.DeckPill(
                        stringResource(R.string.digital_assistant_terminal), Modifier.fillMaxWidth(), onOpenTerminal,
                    )
                }
                return@Column
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.6f)))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onNewSession)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    stringResource(R.string.deck_new_session),
                    style = Mono.copy(color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenTerminal)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    stringResource(if (assistantActions == null) R.string.deck_open_terminal else R.string.digital_assistant_terminal),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 12.5.sp),
                )
                TerminalGlyph(scheme.onSurfaceVariant)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.6f)))
            if (onApps != null) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onApps)
                    .heightIn(min = 48.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(stringResource(R.string.home_prompt_hint_short), style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 12.5.sp))
                AppsGridGlyph(scheme.primary)
            }
            EffortPickerRow(
                active = active,
                onPick = onSetEffort,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            )
            ApprovalModePickerRow(
                mode = approvalMode,
                onPick = onSetApprovalMode,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            )
            if (onSet3d != null) Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    stringResource(R.string.deck_mascot_mode),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp),
                )
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerLowest)
                        .border(1.dp, scheme.outlineVariant, CircleShape)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val modes = listOf(false to R.string.deck_mascot_2d, true to R.string.deck_mascot_3d)
                    for ((want3d, res) in modes) {
                        val activeMode = is3d == want3d
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(if (activeMode) scheme.primary else Color.Transparent)
                                .clickable { onSet3d(want3d) }
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                stringResource(res),
                                style =
                                    MonoCode.copy(
                                        color = if (activeMode) scheme.onPrimary else scheme.onSurfaceVariant,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                            )
                        }
                    }
                }
            }
            if (onSet3d != null) AccentSwatchRow(
                styleStore = styleStore,
                compact = true,
                showLabel = true,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

internal fun formatCompactCwd(cwd: String): String {
    val trimmed = cwd.trim().trimEnd('/')
    if (trimmed.isEmpty() || trimmed == "/root" || trimmed == "~") return "~"
    if (trimmed.startsWith("/root/")) return "~/" + trimmed.removePrefix("/root/")
    return trimmed
}

@Composable
private fun formatEffortLabel(effort: String?): String =
    when (effort?.trim()?.lowercase()) {
        null, "", "auto" -> stringResource(R.string.deck_session_auto)
        "low" -> stringResource(R.string.deck_effort_low)
        "medium" -> stringResource(R.string.deck_effort_medium)
        "high" -> stringResource(R.string.deck_effort_high)
        "max", "xhigh" -> stringResource(R.string.deck_effort_max)
        else -> effort.uppercase()
    }

private fun isEffortOptionSelected(
    option: String?,
    selectedKey: String?,
): Boolean {
    val optKey = option?.lowercase()
    if (optKey == selectedKey) return true
    return (optKey == "xhigh" && selectedKey == "max") || (optKey == "max" && selectedKey == "xhigh")
}

@Composable
private fun EffortPickerRow(
    active: AgentTab,
    onPick: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val values =
        remember(active.effortOptions) {
            val base = active.effortOptions.takeIf { it.isNotEmpty() } ?: listOf("low", "medium", "high", "max")
            listOf<String?>(null) + base.distinctBy { it.lowercase() }
        }
    val selectedKey = active.preferredEffort?.lowercase()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        BasicText(
            stringResource(R.string.deck_session_effort),
            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(scheme.surfaceContainerLowest)
                .border(1.dp, scheme.outlineVariant, CircleShape)
                .padding(2.dp),
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (opt in values) {
                    val isSelected = isEffortOptionSelected(opt, selectedKey)
                    val bg by animateColorAsState(
                        targetValue = if (isSelected) scheme.primary else Color.Transparent,
                        animationSpec = tween(160),
                        label = "effortPillBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                        animationSpec = tween(160),
                        label = "effortPillFg",
                    )
                    val label = formatEffortLabel(opt)
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(bg)
                            .tactilePress(onTap = { onPick(opt) }, hapticOnTap = true)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            label,
                            style = MonoCode.copy(color = fg, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalModePickerRow(
    mode: ApprovalMode,
    onPick: (ApprovalMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val options =
        listOf(
            ApprovalMode.Auto to R.string.deck_approval_auto,
            ApprovalMode.Safe to R.string.deck_approval_safe,
            ApprovalMode.Ask to R.string.deck_approval_ask,
        )
    val hintRes =
        when (mode) {
            ApprovalMode.Auto -> R.string.deck_approval_hint_auto
            ApprovalMode.Safe -> R.string.deck_approval_hint_safe
            ApprovalMode.Ask -> R.string.deck_approval_hint_ask
        }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        BasicText(
            stringResource(R.string.deck_approval_mode),
            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(scheme.surfaceContainerLowest)
                .border(1.dp, scheme.outlineVariant, CircleShape)
                .padding(2.dp),
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for ((opt, labelRes) in options) {
                    val isSelected = opt == mode
                    val bg by animateColorAsState(
                        targetValue = if (isSelected) scheme.primary else Color.Transparent,
                        animationSpec = tween(160),
                        label = "approvalPillBg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (isSelected) scheme.onPrimary else scheme.onSurfaceVariant,
                        animationSpec = tween(160),
                        label = "approvalPillFg",
                    )
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(bg)
                            .tactilePress(onTap = { onPick(opt) }, hapticOnTap = true)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            stringResource(labelRes),
                            style = MonoCode.copy(color = fg, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        BasicText(
            stringResource(hintRes),
            style = Mono.copy(color = scheme.onSurfaceVariant.copy(alpha = 0.85f), fontSize = 10.sp, lineHeight = 13.5.sp),
        )
    }
}

@Composable
internal fun SessionInspectPopover(
    hub: AgentHub,
    active: AgentTab,
    tabs: List<AgentTab>,
    approvalMode: ApprovalMode,
    onSetApprovalMode: (ApprovalMode) -> Unit,
    onSetEffort: (String?) -> Unit,
    onCopySessionId: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val quota = active.usageState as? UsageQuotaState.QuotaWindow
    val spend = active.usageState as? UsageQuotaState.Spend
    Surface(
        modifier = Modifier.width(278.dp),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(scheme.primary))
                    BasicText(
                        "${LauncherStyle.mascotName.uppercase()} · ${active.label.uppercase()}",
                        style = Display.copy(color = scheme.onSurface, fontSize = 11.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        active.proto,
                        style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
                    )
                }
                if (active.refreshingQuota) {
                    BlinkingAccentDot(scheme.primary, dotSize = 7.dp)
                } else {
                    val effortLabel = formatEffortLabel(active.effort)
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(scheme.primaryContainer)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(scheme.primary))
                        BasicText(
                            effortLabel,
                            style = MonoCode.copy(color = scheme.onPrimaryContainer, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            DeckModelPicker(hub, active)

            EffortPickerRow(
                active = active,
                onPick = onSetEffort,
                modifier = Modifier.fillMaxWidth(),
            )

            ApprovalModePickerRow(
                mode = approvalMode,
                onPick = onSetApprovalMode,
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val ctxPct = active.contextPercent
                val usedTokens = active.contextUsedTokens
                val windowTokens = active.contextWindowTokens
                val ctxDetail =
                    when {
                        ctxPct != null && usedTokens != null && windowTokens != null ->
                            "$ctxPct% · ${AgentUsageTracker.formatTokens(usedTokens)}/${AgentUsageTracker.formatTokens(windowTokens)}"
                        ctxPct != null -> "$ctxPct%"
                        else -> "—"
                    }
                val ctxColor =
                    when {
                        ctxPct != null && ctxPct >= 85 -> scheme.error
                        ctxPct != null && ctxPct >= 65 -> scheme.tertiary
                        else -> scheme.primary
                    }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        stringResource(R.string.deck_session_context),
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                    )
                    BasicText(
                        ctxDetail,
                        style = MonoCode.copy(color = if (ctxPct != null) ctxColor else scheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                DotQuotaBar(
                    percent = ctxPct ?: 0,
                    segments = 10,
                    activeColor = ctxColor,
                    emptyColor = scheme.outlineVariant.copy(alpha = 0.5f),
                )
            }

            NothingDottedRule(scheme.outlineVariant.copy(alpha = 0.65f))

            if (quota != null) {
                val weeklyPct = quota.weeklyRemainingPercent
                val fivePct = quota.fiveHourRemainingPercent
                if (weeklyPct != null) {
                    QuotaDotRow(
                        label = stringResource(R.string.deck_session_weekly),
                        percent = weeklyPct,
                        resetAtMs = quota.weeklyResetAtMs,
                        remaining = true,
                    )
                }
                if (fivePct != null) {
                    QuotaDotRow(
                        label = stringResource(R.string.deck_session_five_hour),
                        percent = fivePct,
                        resetAtMs = quota.fiveHourResetAtMs,
                        remaining = true,
                    )
                }
                if (weeklyPct == null && fivePct == null) {
                    QuotaDotRow(
                        label = stringResource(R.string.deck_session_weekly),
                        percent = (100 - quota.primaryPercent).coerceIn(0, 100),
                        resetAtMs = quota.resetAtMs,
                        remaining = true,
                    )
                }
            } else if (spend != null) {
                val parts =
                    buildList {
                        if (spend.costUsd >= 0.01) add(AgentUsageTracker.formatUsd(spend.costUsd))
                        if (spend.totalTokens > 0L) add(AgentUsageTracker.formatTokens(spend.totalTokens))
                        if (isEmpty()) add(stringResource(R.string.deck_turns, spend.turnsToday))
                    }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        stringResource(R.string.deck_session_weekly),
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                    )
                    BasicText(
                        parts.joinToString(" · "),
                        style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.sp),
                    )
                }
            } else {
                BasicText(
                    stringResource(if (active.refreshingQuota) R.string.deck_session_no_quota else R.string.deck_limits_empty),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp),
                )
            }

            NothingDottedRule(scheme.outlineVariant.copy(alpha = 0.65f))

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                BasicText(
                    stringResource(R.string.deck_session_folder),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BasicText(
                        formatCompactCwd(active.activeCwd),
                        Modifier.weight(1f, fill = false),
                        style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    active.gitBranch?.let { br ->
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(scheme.surfaceContainerHighest)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            BasicText(
                                br,
                                style = MonoCode.copy(color = scheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                BasicText(
                    stringResource(R.string.deck_session_title),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                )
                val sid = active.sessionId
                if (sid != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(scheme.surfaceContainerHighest.copy(alpha = 0.72f))
                            .clickable { onCopySessionId(sid) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BasicText(
                            sid,
                            Modifier.weight(1f),
                            style = MonoCode.copy(color = scheme.onSurface, fontSize = 10.5.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        CopyActionGlyph(scheme.onSurfaceVariant, iconSize = 13.dp)
                    }
                } else {
                    BasicText(
                        stringResource(R.string.deck_session_untitled),
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp),
                        maxLines = 1,
                    )
                }
                active.sessionTitle?.takeIf { it.isNotBlank() }?.let { title ->
                    BasicText(
                        title,
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            val others =
                tabs.filter { it.bin != active.bin }.mapNotNull { t ->
                    AgentUsageTracker.formatCompactBadge(t.usageState)?.let { b -> t to b }
                }
            if (others.isNotEmpty()) {
                NothingDottedRule(scheme.outlineVariant.copy(alpha = 0.65f))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(
                        stringResource(R.string.deck_session_other_agents),
                        style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for ((other, badge) in others) {
                            Row(
                                Modifier
                                    .clip(CircleShape)
                                    .background(scheme.surfaceContainerHighest.copy(alpha = 0.65f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                BasicText(
                                    other.label.uppercase(),
                                    style = Display.copy(color = scheme.onSurfaceVariant, fontSize = 9.5.sp),
                                    maxLines = 1,
                                )
                                BasicText(
                                    badge,
                                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuotaDotRow(
    label: String,
    percent: Int,
    resetAtMs: Long?,
    remaining: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val col =
        when {
            remaining && percent <= 15 -> scheme.error
            remaining && percent <= 35 -> scheme.tertiary
            !remaining && percent >= 85 -> scheme.error
            else -> scheme.primary
        }
    val resetShort = remember(resetAtMs) { AgentUsageTracker.formatResetShort(resetAtMs) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            BasicText(
                label,
                style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                maxLines = 1,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (resetShort != null) {
                    BasicText(
                        stringResource(R.string.deck_limits_reset, resetShort),
                        style = MonoCode.copy(color = scheme.onSurfaceVariant.copy(alpha = 0.82f), fontSize = 9.5.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                BasicText(
                    "$percent%",
                    style = MonoCode.copy(color = col, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        DotQuotaBar(
            percent = percent,
            segments = 8,
            activeColor = col,
            emptyColor = scheme.outlineVariant.copy(alpha = 0.55f),
        )
    }
}

@Composable
private fun DotQuotaBar(
    percent: Int,
    segments: Int,
    activeColor: Color,
    emptyColor: Color,
) {
    val filled = ((percent.coerceIn(0, 100) / 100f) * segments).roundToInt().coerceIn(0, segments)
    Canvas(Modifier.fillMaxWidth().height(7.dp)) {
        val gap = 4.dp.toPx()
        val segW = (size.width - gap * (segments - 1)) / segments
        val h = size.height
        val r = h * 0.5f
        for (i in 0 until segments) {
            val x = i * (segW + gap)
            drawRoundRect(
                color = if (i < filled) activeColor else emptyColor,
                topLeft = Offset(x, 0f),
                size = Size(segW, h),
                cornerRadius = CornerRadius(r, r),
            )
        }
    }
}

@Composable
private fun NothingDottedRule(color: Color) {
    Canvas(Modifier.fillMaxWidth().height(2.dp)) {
        val step = 6.dp.toPx()
        val r = 0.85.dp.toPx()
        val cy = size.height * 0.5f
        var x = r
        while (x < size.width) {
            drawCircle(color, r, Offset(x, cy))
            x += step
        }
    }
}

internal fun sendDeckAction(
    hub: AgentHub,
    tab: AgentTab,
    window: DeckWindowActions?,
    text: String,
    displayText: String? = null,
    onUnavailable: () -> Unit = {},
) {
    if (hub.activeTab !== tab) return
    if (window != null) {
        if (window.canAct(tab)) window.submit(tab, text, displayText)
    } else if (!hub.sendPrompt(text, speakReplies = false, bin = tab.bin, displayText = displayText)) {
        onUnavailable()
    }
}

@Composable
internal fun AgentTabFeed(
    tab: AgentTab,
    hub: AgentHub,
    scrollController: DeckScrollController,
    onOpenAgents: () -> Unit,
    hasInstalledAgent: Boolean,
    onSwipeDownShade: (() -> Unit)?,
    resolveImageFile: (String) -> File?,
    onExpandGallery: (List<DeckImageItem>, Int) -> Unit,
    onCopyText: (String) -> Unit,
    onMessageLongPress: (Message) -> Unit,
    onOpenUiRunPhone: suspend (String, List<String>) -> Boolean,
    windowActions: DeckWindowActions? = null,
    onOpenCall: (String) -> Unit = {},
    imeOverlapPx: () -> Int = { 0 },
    resizePx: (() -> Int)? = null,
    runtime: Runtime? = null,
    followCoordinator: TaskCoordinator? = null,
    followLinuxReady: (() -> Boolean)? = null,
    followInCall: (() -> Boolean)? = null,
    followEnvironment: (suspend () -> EnvironmentAvailability)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val chatState = tab.chat.state
    val surfaceState =
        when {
            !hasInstalledAgent -> DeckSurfaceState.NoAgents
            chatState.inputRequests.isNotEmpty() -> DeckSurfaceState.AwaitingInput
            tab.approvals.isNotEmpty() -> DeckSurfaceState.AwaitingApproval
            chatState.messages.isEmpty() && tab.queue.isEmpty() && !tab.busy -> DeckSurfaceState.Empty(tab.bin)
            else -> DeckSurfaceState.Conversing(active = tab.busy)
        }

    val overscrollThresholdPx = with(density) { 56.dp.toPx() }
    val currentOnSwipeDownShade by rememberUpdatedState(onSwipeDownShade)
    val shadeConnection =
        remember(overscrollThresholdPx) {
            object : NestedScrollConnection {
                private var pullDownPx = 0f
                private var fired = false

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    val trigger = currentOnSwipeDownShade ?: return Offset.Zero
                    if (source != NestedScrollSource.UserInput) return Offset.Zero
                    if (available.y > 0f && consumed.y == 0f) {
                        pullDownPx += available.y
                        if (!fired && pullDownPx >= overscrollThresholdPx) {
                            fired = true
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            trigger()
                        }
                    } else if (available.y < 0f || consumed.y != 0f) {
                        pullDownPx = 0f
                        fired = false
                    }
                    return Offset.Zero
                }

                override suspend fun onPostFling(
                    consumed: Velocity,
                    available: Velocity,
                ): Velocity {
                    pullDownPx = 0f
                    fired = false
                    return Velocity.Zero
                }
            }
        }

    val durationForMsg = remember(tab.chat) { { id: String -> tab.chat.messageDurationsMs[id] } }
    val planForMsg = remember(tab.chat) { { id: String -> tab.chat.messagePlans[id] } }
    val chronologyForMsg = remember(tab.chat) { { id: String -> tab.chat.messageChronology[id] } }
    val isSystemNoteMsg = remember(tab.chat) { { id: String -> tab.chat.systemNoteMessageIds[id] == true } }
    val handleRegenerate =
        remember(tab, hub, windowActions) {
            {
                if (hub.activeTab === tab && !tab.busy && tab.approvals.isEmpty() && tab.chat.state.error != null) {
                    tab.chat.lastUserPrompt()?.let { prompt ->
                        sendDeckAction(hub, tab, windowActions, prompt)
                    }
                }
                Unit
            }
        }
    val handleDismissError = remember(tab.chat) { { tab.chat.onDismissError() } }
    val pending = remember(hub, tab, windowActions) {
        { id: String -> tab.approvals.firstOrNull { it.id == id }?.takeIf { hub.activeTab === tab && windowActions?.canAct?.invoke(tab) != false } }
    }
    val handleToolDecision = remember(hub, tab, pending) {
        { request: VoiceSession.Approval, allow: Boolean, always: Boolean, reason: String? ->
            if (pending(request.id) === request && request.choices == null) {
                hub.approve(request.id, allow, always && !request.guarded, reason, tab.bin)
            }
        }
    }
    val handleInputResponse = remember(hub, tab, pending) {
        { request: VoiceSession.Approval, response: String? ->
            if (pending(request.id) === request && request.choices != null) {
                hub.answerQuestion(request.id, response, tab.bin)
            }
        }
    }
    val handleOpenUiContinue =
        remember(hub, tab, onOpenAgents, windowActions) {
            { submission: OpenUiContinueSubmission ->
                sendDeckAction(hub, tab, windowActions, submission.agentPrompt, submission.displayText.ifBlank { null }, onOpenAgents)
            }
        }
    val feedActions =
        remember(
            handleRegenerate,
            handleDismissError,
            pending,
            handleToolDecision,
            handleInputResponse,
            resolveImageFile,
            onExpandGallery,
            onCopyText,
            onMessageLongPress,
            handleOpenUiContinue,
            onOpenUiRunPhone,
        ) {
            DeckFeedActions(
                onRegenerate = handleRegenerate,
                onDismissError = handleDismissError,
                pending = pending,
                onToolDecision = handleToolDecision,
                onInputResponse = handleInputResponse,
                resolveImageFile = resolveImageFile,
                onExpandGallery = onExpandGallery,
                onCopyText = onCopyText,
                onMessageLongPress = onMessageLongPress,
                onOpenUiContinue = handleOpenUiContinue,
                onOpenUiRunPhone = onOpenUiRunPhone,
            )
        }

    val feedTop = if (windowActions == null) HOME_FEED_TOP else DECK_FEED_TOP_PADDING
    val feedPadding = PaddingValues(start = 12.dp, end = 12.dp, top = feedTop, bottom = 9.dp)
    val hasChat = surfaceState != DeckSurfaceState.NoAgents && surfaceState !is DeckSurfaceState.Empty
    val viewport = Modifier.fillMaxSize().nestedScroll(shadeConnection)
    Box(
        if (resizePx == null) {
            viewport
        } else if (hasChat && scrollController.isFollowing) {
            viewport.offset { IntOffset(0, -resizePx()) }
        } else {
            viewport.layout { measurable, constraints ->
                val h = (constraints.maxHeight - resizePx()).coerceAtLeast(0)
                if (hasChat) scrollController.keepReadingPosition(h)
                val content = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                layout(constraints.maxWidth, constraints.maxHeight) { content.place(0, 0) }
            }
        },
    ) {
        if (surfaceState == DeckSurfaceState.NoAgents && tab.transcript.any { it.call != null }) {
            val calls = tab.transcript.asReversed().filter { it.call != null }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                reverseLayout = true,
                contentPadding = feedPadding,
                verticalArrangement = Arrangement.spacedBy(ChatStyle.gap),
            ) {
                items(calls.size, key = { requireNotNull(calls[it].call).id }) { index ->
                    val entry = calls[index]
                    DeckSystemNoteRow(entry.text, onOpen = { entry.call?.id?.let(onOpenCall) })
                }
                item { EmptyDeckNotice(onOpenAgents) }
            }
        } else if (surfaceState == DeckSurfaceState.NoAgents) {
            Box(
                Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = feedTop + 8.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(R.string.deck_no_agents),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onOpenAgents) {
                        Text(stringResource(R.string.deck_install_agents))
                    }
                }
            }
        } else {
            CleanConversation(
                queue = QueueActions(tab, hub, runtime, windowActions),
                suggestion =
                    if (windowActions == null) {
                        deckSuggestion(
                            runtime = runtime,
                            hub = hub,
                            tab = tab,
                            scroll = scrollController,
                            coordinatorOverride = followCoordinator,
                            linuxAvailableOverride = followLinuxReady,
                            inCallOverride = followInCall,
                            verifiedEnvironmentOverride = followEnvironment,
                        )
                    } else {
                        null
                    },
                openCall = onOpenCall,
                windowActions = windowActions,
                tabBin = tab.bin,
                onArrival = { tab.arrival++ },
                activeModel = tab.model,
                tabCwd = tab.activeCwd,
                chatProjection = tab.chat,
                approvalMode = hub.approvalMode,
                state = chatState,
                scrollController = scrollController,
                tabBusy = tab.busy,
                hasPendingApprovalOrInput = tab.approvals.isNotEmpty() || chatState.inputRequests.isNotEmpty(),
                durationForMessage = durationForMsg,
                planForMessage = planForMsg,
                chronologyForMessage = chronologyForMsg,
                isSystemNote = isSystemNoteMsg,
                imeOverlapPx = imeOverlapPx,
                actions = feedActions,
                modifier = Modifier.fillMaxSize().clipToBounds(),
                contentPadding = feedPadding,
            )
            if (surfaceState is DeckSurfaceState.Empty) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = feedTop, bottom = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CleanEmptyStage(
                        onQuickSend = { prompt ->
                            sendDeckAction(hub, tab, windowActions, prompt)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CleanEmptyStage(onQuickSend: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.deck_empty_title),
            style = ChatStyle.title,
            color = scheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.deck_empty_sub),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (promptRes in QUICK_PROMPTS) {
                val prompt = stringResource(promptRes)
                ChatAction(prompt, { onQuickSend(prompt) }, scheme.onSurface, false)
            }
        }
    }
}

@Composable
private fun EmptyDeckNotice(onOpenAgents: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            stringResource(R.string.deck_no_agents),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        Button(onClick = onOpenAgents) {
            Text(stringResource(R.string.deck_install_agents))
        }
    }
}

private class HistoryReveal(open: Boolean, val visibleKeys: Set<Any>?) {
    val progress = Animatable(if (open) 1f else 0f)
    var opening by mutableStateOf(open)
}

private fun Modifier.revealStep(reveal: HistoryReveal): Modifier =
    then(if (reveal.opening) Modifier else Modifier.clearAndSetSemantics {}).clipToBounds().layout { measurable, constraints ->
        val row = measurable.measure(constraints)
        val fraction = reveal.progress.value.coerceIn(0f, 1f)
        val height = constraints.constrainHeight((row.height * fraction).roundToInt())
        layout(row.width, height) {
            row.placeWithLayer(0, 0) { alpha = fraction }
        }
    }

@Composable
private fun CleanConversation(
    queue: QueueActions,
    suggestion: DeckSuggestion?,
    openCall: (String) -> Unit,
    windowActions: DeckWindowActions?,
    tabBin: String,
    onArrival: () -> Unit,
    activeModel: String?,
    tabCwd: String,
    chatProjection: AgentChatProjection,
    approvalMode: ApprovalMode,
    state: ChatState,
    scrollController: DeckScrollController,
    tabBusy: Boolean,
    hasPendingApprovalOrInput: Boolean,
    durationForMessage: (String) -> Long?,
    planForMessage: (String) -> List<PlanStep>?,
    chronologyForMessage: (String) -> List<DeckTurnLogEntry>?,
    isSystemNote: (String) -> Boolean,
    imeOverlapPx: () -> Int,
    contentPadding: PaddingValues,
    actions: DeckFeedActions,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalOpenUiReducedMotion.current || LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val listState = scrollController.listState
    val projector = remember(tabBin) { DeckFeedProjector() }

    val expandedToolGroups = remember(tabBin, chatProjection, chatProjection.epoch) { mutableStateMapOf<String, Boolean>() }
    val showAllToolGroups = remember(tabBin, chatProjection, chatProjection.epoch) { mutableStateMapOf<String, Boolean>() }
    val expandedToolCards = remember(tabBin, chatProjection, chatProjection.epoch) { mutableStateMapOf<String, Boolean>() }
    val reveals = remember(tabBin, chatProjection, chatProjection.epoch) { mutableStateMapOf<String, HistoryReveal>() }
    val planExpandedOverrides = remember(tabBin) { mutableStateMapOf<String, Boolean>() }
    val openUiSessionPool = remember(tabBin, chatProjection, chatProjection.epoch) { OpenUiSessionPool() }
    val openUiRevealRegistry = remember(tabBin) { OpenUiRevealRegistry() }
    DisposableEffect(openUiSessionPool, openUiRevealRegistry) {
        onDispose {
            openUiSessionPool.clear()
            openUiRevealRegistry.clear()
        }
    }
    LaunchedEffect(state.messages) {
        val liveIds = HashSet<String>(state.messages.size * 2)
        for (m in state.messages) liveIds += m.id
        openUiSessionPool.retainMessageIds(liveIds)
        openUiRevealRegistry.retainMessageIds(liveIds)
    }

    val hasIme by remember(imeOverlapPx) { derivedStateOf { imeOverlapPx() > 0 } }
    val pending = queue.tab.queue.toList()
    val feedSnapshot =
        projector.project(
            pending = pending,
            state = state,
            tabBusy = tabBusy,
            hasPendingApprovalOrInput = hasPendingApprovalOrInput,
            cwd = tabCwd,
            durationForMessage = durationForMessage,
            planForMessage = planForMessage,
            chronologyForMessage = chronologyForMessage,
            isSystemNote = isSystemNote,
            expandedToolGroups = expandedToolGroups,
            showAllToolGroups = showAllToolGroups,
            expandedToolCards = expandedToolCards,
            planExpandedOverrides = planExpandedOverrides,
            pinned = if (hasIme) null else chatProjection.pinnedCard,
        )

    val showJumpButton by remember(scrollController) {
        derivedStateOf { scrollController.showJumpButton }
    }
    val lastUserMsgId = state.messages.lastOrNull { it.role == Role.USER }?.id
    val motion = LocalPromptMotion.current
    val arrivalId = pending.lastOrNull { motion?.flight?.matches(chatProjection, it.id) == true }?.id ?: lastUserMsgId
    val previouslyQueued = remember(tabBin) { mutableSetOf<String>() }
    var seenUserMsgId by remember(tabBin) { mutableStateOf(lastUserMsgId) }
    LaunchedEffect(lastUserMsgId, pending) {
        val promoted = lastUserMsgId in previouslyQueued
        previouslyQueued.clear()
        pending.mapTo(previouslyQueued) { it.id }
        if (lastUserMsgId == null) {
            seenUserMsgId = null
        } else if (lastUserMsgId != seenUserMsgId) {
            seenUserMsgId = lastUserMsgId
            if (!scrollController.isFollowing && (promoted || motion?.flight?.matches(chatProjection, lastUserMsgId) == true)) return@LaunchedEffect
            scrollController.onUserSubmittedPrompt()
            scrollController.pinToBottomIfFollowing()
        }
    }
    var lastSeenTailSig by remember(tabBin) { mutableLongStateOf(feedSnapshot.tailSignature) }
    LaunchedEffect(feedSnapshot.tailSignature) {
        if (feedSnapshot.tailSignature != lastSeenTailSig) {
            lastSeenTailSig = feedSnapshot.tailSignature
            scrollController.onNewTailActivity(scrollController.canScrollTowardBottom)
        }
    }
    LaunchedEffect(scrollController, listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { inProgress ->
            if (!inProgress) scrollController.onScrollSettled(scrollController.canScrollTowardBottom)
        }
    }
    LaunchedEffect(scrollController, listState) {
        snapshotFlow { scrollController.isFollowing && scrollController.isAwayFromBottomAnchor }
            .collect { needsPin ->
                if (needsPin) scrollController.pinToBottomIfFollowing()
            }
    }

    val feedItems = if (reveals.values.none { !it.opening && it.visibleKeys != null }) {
        feedSnapshot.items
    } else {
        feedSnapshot.items.filter { item ->
            if (item !is DeckFeedItem.HistoryRow) return@filter true
            val reveal = reveals[item.messageId]
            reveal == null || reveal.opening || reveal.visibleKeys == null || item.key in reveal.visibleKeys
        }
    }
    val feedLastIndex = feedItems.lastIndex
    val reverseLayout = scrollController.reverseLayout
    LaunchedEffect(scrollController, windowActions) {
        val (key, top) = windowActions?.takePosition() ?: return@LaunchedEffect
        val index = feedItems.indexOfFirst { it.key == key }
        if (index < 0) return@LaunchedEffect
        val slot = if (reverseLayout) feedItems.size - index else index
        scrollController.browseResult()
        listState.scrollToItem(slot)
        val info = listState.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return@LaunchedEffect
        val offset = if (reverseLayout) info.viewportEndOffset - row.size - top else top
        listState.scrollToItem(slot, -offset)
    }
    val historyAnchor = remember(tabBin, chatProjection, chatProjection.epoch) { arrayOfNulls<Pair<Any, Int>>(1) }
    fun holdHistoryPosition(messageId: String) {
        if (scrollController.isFollowing || listState.isScrollInProgress) return
        val visible = listState.layoutInfo.visibleItemsInfo
        val anchor = visible.firstOrNull { it.key == "tools-hdr-$messageId" }
            ?: visible.firstOrNull { it.key != "tools-more-$messageId" && it.key != "tools-less-$messageId" }
        historyAnchor[0] = anchor?.let { it.key to it.offset }
    }
    SideEffect {
        val anchor = historyAnchor[0] ?: return@SideEffect
        historyAnchor[0] = null
        if (!listState.isScrollInProgress && !scrollController.isFollowing) {
            val position = feedItems.indexOfFirst { it.key == anchor.first }
            if (position >= 0) listState.requestScrollToItem(if (reverseLayout) feedItems.size - position else position, -anchor.second)
        }
    }
    fun toggleHistory(messageId: String) {
        holdHistoryPosition(messageId)
        val expanded = expandedToolGroups[messageId] == true
        if (reduced) {
            val wasOpen = reveals.remove(messageId)?.opening ?: expanded
            expandedToolGroups[messageId] = !wasOpen
            if (wasOpen) showAllToolGroups.remove(messageId)
            return
        }
        val reveal = reveals.getOrPut(messageId) {
            val visibleKeys = if (expanded && showAllToolGroups[messageId] == true) {
                listState.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }
            } else null
            HistoryReveal(expanded, visibleKeys)
        }
        reveal.opening = !reveal.opening
        expandedToolGroups[messageId] = true
    }
    for ((id, reveal) in reveals) {
        key(id) {
            val opening = reveal.opening
            LaunchedEffect(reveal, opening, reduced) {
                if (!reduced) reveal.progress.animateTo(if (opening) 1f else 0f, tween(if (opening) 220 else 180))
                if (reveal.opening == opening) {
                    if (!opening) {
                        expandedToolGroups[id] = false
                        showAllToolGroups.remove(id)
                    }
                    reveals.remove(id)
                }
            }
        }
    }
    val seenFeedKeys = remember(tabBin, chatProjection, chatProjection.epoch) { HashSet<String>() }
    val feedSeeded = remember(tabBin, chatProjection, chatProjection.epoch) { BooleanArray(1) }
    if (!feedSeeded[0]) {
        for (it in feedItems) seenFeedKeys += it.key
        feedSeeded[0] = true
    }

    val appContext = LocalContext.current
    val request = chatProjection.handoff
    var arriving by remember(chatProjection) { mutableStateOf<String?>(null) }
    val fixed = feedSnapshot.fixed
    LaunchedEffect(request, reverseLayout) {
        if (request == null) return@LaunchedEffect
        try {
            if (request.epoch != chatProjection.epoch) return@LaunchedEffect
            if (fixed != null && fixed.message.id == request.messageId && fixed.blockIndex == request.blockIndex) {
                if (!reduced) {
                    arriving = fixed.key
                    onArrival()
                }
                return@LaunchedEffect
            }
            val index = feedItems.indexOfResult(request)
            if (index < 0) {
                android.widget.Toast.makeText(appContext, R.string.priliv_missing, android.widget.Toast.LENGTH_SHORT).show()
                return@LaunchedEffect
            }
            val item = feedItems[index]
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo.any { info ->
                info.key == item.key &&
                    info.offset >= layout.viewportStartOffset + layout.beforeContentPadding &&
                    info.offset + info.size <= layout.viewportEndOffset - layout.afterContentPadding
            }
            if (!visible) {
                val atTail = index == feedLastIndex && reverseLayout
                val slot = if (atTail) 0 else if (reverseLayout) feedLastIndex - index + 1 else index
                scrollController.browseResult()
                val distance = kotlin.math.abs(listState.firstVisibleItemIndex - slot)
                if (reduced || distance > 6) listState.scrollToItem(slot)
                else listState.animateScrollToItem(slot)
                scrollController.onScrollSettled(scrollController.canScrollTowardBottom)
            }
            if (!reduced) {
                arriving = item.key
                onArrival()
            }
        } finally {
            if (chatProjection.handoff === request) chatProjection.handoff = null
        }
    }
    LaunchedEffect(chatProjection) {
        snapshotFlow { arriving }.collectLatest { key ->
            if (key != null) {
                delay(600)
                arriving = null
            }
        }
    }

    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
        CompositionLocalProvider(
            LocalOpenUiSessionPool provides openUiSessionPool,
            LocalOpenUiRevealRegistry provides openUiRevealRegistry,
        ) {
        LazyColumn(
            state = listState,
            reverseLayout = reverseLayout,
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scrollController.imeShiftRevision
                        scrollController.mode
                        val overlap = imeOverlapPx().coerceAtLeast(0).toFloat()
                        val arrival = motion?.flight?.takeIf {
                        !reduced && scrollController.isFollowing && it.matches(chatProjection, arrivalId)
                        }
                        val push = arrival?.feedOffset(ChatStyle.gap.toPx(), contentPadding.calculateTopPadding().toPx()) ?: 0f
                        translationY = push - scrollController.computeImeShiftForDraw(overlap)
                    }
                    .nestedScroll(scrollController.nestedScrollConnection),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.Bottom,
        ) {
            if (reverseLayout) {
                item(key = FEED_BOTTOM_ANCHOR_KEY, contentType = "anchor") {
                    Spacer(Modifier.height(0.dp))
                }
                if (suggestion != null) item(key = "follow-${suggestion.item.key}", contentType = "follow") {
                    DeckFollowCard(suggestion, if (reduced) Modifier else Modifier.animateItem())
                }
            }
            items(
                count = feedItems.size,
                key = { idx -> feedItems[if (reverseLayout) feedLastIndex - idx else idx].key },
                contentType = { idx -> feedItems[if (reverseLayout) feedLastIndex - idx else idx].contentType },
            ) { idx ->
                val position = if (reverseLayout) feedLastIndex - idx else idx
                val item = feedItems[position]
                val isNew = seenFeedKeys.add(item.key)
                val streaming = (item is DeckFeedItem.AssistantBubble && item.isStreaming) ||
                    (item is DeckFeedItem.OpenUiCard && item.isStreaming)
                val gap = if (feedItems.startsGroup(position)) ChatStyle.groupInset else 0.dp
                val history = item as? DeckFeedItem.HistoryRow
                val reveal = history?.let { reveals[it.messageId] }
                val movement = when {
                    !reduced && item is DeckFeedItem.UserTurn -> Modifier.animateItem(
                        fadeInSpec = null,
                        placementSpec = tween(235, easing = FastOutSlowInEasing),
                        fadeOutSpec = tween(130),
                    )
                    reduced || history == null -> Modifier
                    reveal != null -> Modifier.revealStep(reveal)
                    showAllToolGroups[history.messageId] != true -> Modifier
                    else -> Modifier.animateItem(
                        fadeInSpec = tween(200, easing = FastOutSlowInEasing),
                        placementSpec = tween(200, easing = FastOutSlowInEasing),
                        fadeOutSpec = tween(155),
                    )
                }
                val arrival = if (!reduced && item is DeckFeedItem.UserTurn && item.message.id == arrivalId &&
                    scrollController.isFollowing && item.trimmedText.isNotEmpty()
                ) motion?.flight?.takeIf { it.matches(chatProjection, item.message.id) } else null
                val resize = if (item is DeckFeedItem.WorkflowPlan) scrollController.planResizeModifier(item.key) else Modifier
                Column(movement.then(resize).fillMaxWidth().padding(top = gap + if (position == 0) 0.dp else 3.dp).chatArrival(
                    item.key, isNew && arrival == null && history == null && !streaming && !reduced && !hasIme,
                )) {
                    val reply = when (item) {
                        is DeckFeedItem.AssistantBubble -> item.message
                        is DeckFeedItem.OpenUiCard -> item.message
                        else -> null
                    }
                    if (reply != null) {
                        val above = feedItems.getOrNull((if (reverseLayout) feedLastIndex - idx else idx) - 1)
                        val previousId = when (above) {
                            is DeckFeedItem.AssistantBubble -> above.message.id
                            is DeckFeedItem.OpenUiCard -> above.message.id
                            else -> null
                        }
                        val model = chatProjection.messageModels[reply.id]
                        if (model != null && previousId != reply.id && model != activeModel) {
                            BasicText(
                                model,
                                Modifier.padding(start = 6.dp, top = 6.dp),
                                style = MonoCode.copy(fontSize = 10.sp, color = scheme.onSurfaceVariant),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    when (item) {
                        is DeckFeedItem.UserTurn -> {
                            QueueBubble(item, queue, actions.onMessageLongPress) { longPress ->
                                DeckUserBubble(
                                    item = item,
                                    textModifier = arrival?.destination() ?: Modifier,
                                    resolveImageFile = actions.resolveImageFile,
                                    onExpandGallery = actions.onExpandGallery,
                                    onMessageLongPress = longPress,
                                )
                            }
                        }
                        is DeckFeedItem.SystemNote -> {
                            DeckSystemNoteRow(
                                text = item.text,
                                onOpen = item.callAction(openCall),
                            )
                        }
                        is DeckFeedItem.TurnHeader -> {
                            val onToggle =
                                if (item.toggleable) {
                                    { toggleHistory(item.messageId) }
                                } else {
                                    null
                                }
                            DeckTurnHeaderPill(
                                shape = feedItems.agentShapeAt(position),
                                mode = item.mode,
                                expanded = reveals[item.messageId]?.opening ?: item.expanded,
                                onToggle = onToggle,
                            )
                        }
                        is DeckFeedItem.ToolsMore -> ChatAction(
                            stringResource(R.string.deck_tools_more, item.hiddenCount),
                            {
                                holdHistoryPosition(item.messageId)
                                showAllToolGroups[item.messageId] = true
                            },
                            scheme.onSurfaceVariant,
                            false,
                        )
                        is DeckFeedItem.ToolsLess -> ChatAction(
                            stringResource(R.string.deck_tools_show_less),
                            {
                                holdHistoryPosition(item.messageId)
                                showAllToolGroups[item.messageId] = false
                            },
                            scheme.onSurfaceVariant,
                            false,
                        )
                        is DeckFeedItem.ToolStep -> {
                            val onToggle =
                                remember(expandedToolCards, item.cardKey, item.open) {
                                    { expandedToolCards[item.cardKey] = !item.open }
                                }
                            ToolStepCard(
                                cardShape = DeckBubbleShape.shape(false,
                                    feedItems.getOrNull(position - 1) is DeckFeedItem.ToolStep,
                                    feedItems.getOrNull(position + 1) is DeckFeedItem.ToolStep,
                                ),
                                tool = item.tool,
                                active = item.active,
                                open = item.open,
                                onToggle = onToggle,
                                onCopyText = actions.onCopyText,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        is DeckFeedItem.InterimNote -> {
                            DeckInterimNoteCard(
                                shape = feedItems.agentShapeAt(position),
                                text = item.text,
                                arrived = isNew && reveal == null && item.messageId == state.messages.lastOrNull()?.id &&
                                    showAllToolGroups[item.messageId] != true,
                                modifier = Modifier.widthIn(max = 324.dp),
                            )
                        }
                        is DeckFeedItem.WorkflowPlan -> {
                            val onToggle =
                                remember(scrollController, planExpandedOverrides, item.key, item.expanded) {
                                    {
                                        scrollController.beginPlanResize(item.key)
                                        planExpandedOverrides[item.messageId] = !item.expanded
                                    }
                                }
                            DeckWorkflowStepperCard(
                                shape = feedItems.agentShapeAt(position),
                                arrived = isNew && item.messageId == state.messages.lastOrNull()?.id,
                                steps = item.steps,
                                running = item.running,
                                expanded = item.expanded,
                                onToggle = onToggle,
                            )
                        }
                        is DeckFeedItem.AssistantBubble -> {
                            DeckAssistantBubble(
                                item = item,
                                chatProjection = chatProjection,
                                approvalMode = approvalMode,
                                actions = actions,
                                modifier = Modifier.arrivalLight(arriving == item.key, scheme.primary),
                            )
                        }
                        is DeckFeedItem.OpenUiCard -> {
                            DeckOpenUiFeedCard(
                                item = item,
                                chatProjection = chatProjection,
                                approvalMode = approvalMode,
                                actions = actions,
                                modifier = Modifier.arrivalLight(arriving == item.key, scheme.primary),
                            )
                        }
                        DeckFeedItem.TrailingThinking -> {
                            DeckTurnHeaderPill(
                                shape = feedItems.agentShapeAt(position),
                                mode = DeckTurnHeaderMode.Thinking,
                                expanded = false,
                                onToggle = null,
                            )
                        }
                        is DeckFeedItem.InputPrompt -> {
                            val request = item.request
                            val pending = actions.pending(request.id)
                            if (pending != null && pending.choices != null) {
                                key(tabBin, pending.id) {
                                    AgentQuestionBubble(
                                        title = request.message.orEmpty(),
                                        arrived = isNew,
                                        choices = pending.choices,
                                        shape = feedItems.agentShapeAt(position),
                                        onAnswer = { answer -> actions.onInputResponse(pending, answer) },
                                        modifier = Modifier.widthIn(max = 324.dp),
                                    )
                                }
                            }
                        }
                        is DeckFeedItem.ErrorBanner -> {
                            ChatCard(
                                shape = feedItems.agentShapeAt(position),
                                modifier = Modifier.widthIn(max = 324.dp),
                                border = scheme.error.copy(alpha = .4f),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    BasicText(item.message, style = ChatStyle.body.copy(color = scheme.error))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        ChatAction(stringResource(R.string.deck_error_dismiss), actions.onDismissError, scheme.onSurfaceVariant, false)
                                        if (!tabBusy && !hasPendingApprovalOrInput && chatProjection.lastUserPrompt() != null) {
                                            ChatAction(stringResource(R.string.deck_action_retry), actions.onRegenerate)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (!reverseLayout && suggestion != null) item(key = "follow-${suggestion.item.key}", contentType = "follow") {
                DeckFollowCard(suggestion, if (reduced) Modifier else Modifier.animateItem())
            }
        }
        }

        DeckBottomFade(
            scrollController = scrollController,
            imeOverlapPx = imeOverlapPx,
            reducedMotion = reduced,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        androidx.compose.animation.AnimatedVisibility(
            visible = showJumpButton,
            enter = fadeIn(DeckOpenUiMotion.effectsFast(reduced)) + scaleIn(DeckOpenUiMotion.spatialSnappy(reduced), initialScale = 0.86f),
            exit = fadeOut(DeckOpenUiMotion.effectsFast(reduced)) + scaleOut(DeckOpenUiMotion.effectsFast(reduced), targetScale = 0.86f),
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .graphicsLayer { translationY = -imeOverlapPx().coerceAtLeast(0).toFloat() }
                    .padding(end = 12.dp, bottom = 10.dp),
        ) {
            JumpToBottomButton(
                hasActivity = scrollController.hasUnreadBelow || tabBusy,
                onClick = { scrollController.launchJumpToBottom(scope, reduced) },
            )
        }
        }
        if (fixed != null) {
            CompositionLocalProvider(
                LocalOpenUiSessionPool provides openUiSessionPool,
                LocalOpenUiRevealRegistry provides openUiRevealRegistry,
            ) {
                DeckOpenUiFeedCard(
                    item = fixed,
                    chatProjection = chatProjection,
                    approvalMode = approvalMode,
                    actions = actions,
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                        .heightIn(max = 156.dp)
                        .arrivalLight(arriving == fixed.key, scheme.primary),
                    anchored = true,
                )
            }
        }
    }
}

@Composable
private fun DeckBottomFade(
    scrollController: DeckScrollController,
    imeOverlapPx: () -> Int,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val fill = LocalNothingSurfaceColors.current.deckFill
    val opacity = animateFloatAsState(
        targetValue = if (scrollController.canScrollTowardBottom) 1f else 0f,
        animationSpec = DeckOpenUiMotion.effectsFast(reducedMotion),
        label = "deckBottomFade",
    )
    Spacer(
        modifier.fillMaxWidth().height(40.dp)
            .graphicsLayer {
                translationY = -imeOverlapPx().coerceAtLeast(0).toFloat()
                alpha = opacity.value
            }
            .background(
                Brush.verticalGradient(
                    0f to fill.copy(alpha = 0f),
                    0.38f to fill.copy(alpha = 0.20f),
                    0.76f to fill.copy(alpha = 0.84f),
                    1f to lerp(fill.copy(alpha = 1f), Color.Black, 0.10f),
                ),
            ),
    )
}

@Composable
private fun Modifier.arrivalLight(active: Boolean, color: Color): Modifier {
    if (!active || LocalReduceMotion.current || LocalOpenUiReducedMotion.current) return this
    val light = remember { Animatable(0.26f) }
    LaunchedEffect(Unit) { light.animateTo(0f, tween(560)) }
    return drawWithCache {
        val corner = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx())
        onDrawWithContent {
            drawContent()
            drawRoundRect(color.copy(alpha = light.value), cornerRadius = corner)
        }
    }
}

@Composable
internal fun DeckSystemNoteRow(
    text: String,
    modifier: Modifier = Modifier,
    onOpen: (() -> Unit)? = null,
) {
    if (onOpen != null) {
        val shape = RoundedCornerShape(NothingTokens.CardRadius)
        ChatCard(shape, modifier.fillMaxWidth().clip(shape).clickable(onClick = onOpen)) {
            Column(verticalArrangement = Arrangement.spacedBy(ChatStyle.gap)) {
                BasicText(text.substringBefore('\n'), style = ChatStyle.caption)
                AnimatedContent(
                    targetState = text.substringAfter('\n'),
                    transitionSpec = { fadeIn(tween(190)) togetherWith fadeOut(tween(110)) },
                    label = "petrCallReceipt",
                ) { value -> BasicText(value, style = ChatStyle.body) }
            }
        }
        return
    }
    Box(modifier.fillMaxWidth().padding(vertical = 4.dp, horizontal = 12.dp), contentAlignment = Alignment.Center) {
        BasicText(text, style = ChatStyle.caption.copy(textAlign = TextAlign.Center))
    }
}

@Composable
internal fun DeckInterimNoteCard(
    shape: RoundedCornerShape,
    text: String,
    arrived: Boolean,
    modifier: Modifier = Modifier,
) {
    ChatCard(shape, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(ChatStyle.gap)) {
            BasicText(stringResource(R.string.deck_interim_note), style = ChatStyle.caption)
            ReplyText(text, arrived, style = ChatStyle.body)
        }
    }
}

@Composable
internal fun JumpToBottomButton(
    hasActivity: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val desc = stringResource(R.string.deck_jump_to_bottom)
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .size(36.dp)
                .openUiPressable(interactionSource, pressedScale = 0.92f)
                .semantics { contentDescription = desc }
                .clip(CircleShape)
                .background(if (hasActivity) surfaces.userBubbleFill else surfaces.headerPillFill)
                .border(1.dp, if (hasActivity) surfaces.signal.copy(alpha = 0.55f) else surfaces.border, CircleShape)
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ChevronDownGlyph(color = if (hasActivity) surfaces.userBubbleFg else scheme.onSurface, flipped = false)
        if (hasActivity) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(scheme.primary),
            )
        }
    }
}

internal data class MessageReadKey(val bin: String, val epoch: Long, val id: String)

internal fun messageReadText(text: String): String = speakableText(stripOpenUiBlocks(text)).trim()

@Composable
internal fun TelegramMessageMenu(
    runtime: Runtime,
    tab: AgentTab,
    message: Message,
    assistant: Boolean,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
    onRetry: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val owner = remember(tab, tab.chat.epoch, message.id) { MessageReadKey(tab.bin, tab.chat.epoch, message.id) }
    val spoken = remember(message.text) { messageReadText(message.text) }
    val openUiSource = remember(message.text) { extractOpenUiSources(message.text).joinToString("\n\n").takeIf { it.isNotBlank() } }
    val isSpeaking = runtime.speaker.speaking && runtime.speaker.deckId == owner
    val onToggleSpeak: () -> Unit = {
        val playing = runtime.speaker.speaking && runtime.speaker.deckId == owner
        if (playing) {
            runtime.stopReadout()
        } else if (!isSpeaking && spoken.isNotEmpty() && owner.epoch == tab.chat.epoch) {
            if (runtime.speaker.speaking) runtime.stopReadout()
            val voices = AssistantVoice.options(context)
            runtime.speaker.speakWith(spoken, if (assistant) voices.assistant else voices.home, owner)
        }
        onDismiss()
    }
    val scheme = MaterialTheme.colorScheme
    val isUser = message.role == Role.USER
    val preview = message.text.trim()
    var showOpenUiSource by remember(message.id) { mutableStateOf(false) }
    val previewText =
        if (showOpenUiSource && openUiSource != null) {
            openUiSource
        } else if (!isUser && openUiSource != null) {
            stripOpenUiBlocks(preview).ifBlank { openUiSource }
        } else {
            preview
        }
    val copyPayload = if (showOpenUiSource && openUiSource != null) openUiSource else preview
    var shown by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) { shown = true }

    Popup(
        alignment = Alignment.Center,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) }
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = shown,
                enter = scaleIn(spring(dampingRatio = 0.74f, stiffness = 480f), initialScale = 0.90f) + fadeIn(tween(150)),
                exit = scaleOut(tween(120), targetScale = 0.92f) + fadeOut(tween(110)),
            ) {
                Column(
                    Modifier
                        .widthIn(max = 324.dp)
                        .fillMaxWidth()
                        .pointerInput(Unit) { detectTapGestures { } },
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (preview.isNotEmpty()) {
                        val surfaces = LocalNothingSurfaceColors.current
                        val userFill = surfaces.userBubbleFill
                        val userFg = surfaces.userBubbleFg
                        val assistantFill = surfaces.cardFill
                        Surface(
                            shape = DeckBubbleShape.shape(isUser = isUser, connectTop = false, connectBottom = false),
                            color = if (isUser) userFill else assistantFill,
                            border = if (isUser) null else BorderStroke(1.dp, surfaces.border),
                            shadowElevation = 14.dp,
                        ) {
                            if (isUser) {
                                BasicText(
                                    preview,
                                    Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                                    style =
                                        Mono.copy(
                                            color = userFg,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                        ),
                                    maxLines = 6,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else if (showOpenUiSource && openUiSource != null) {
                                DisableSelection {
                                    Box(
                                        Modifier
                                            .heightIn(max = 220.dp)
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 15.dp, vertical = 11.dp),
                                    ) {
                                        BasicText(
                                            openUiSource,
                                            style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.5.sp, lineHeight = 16.sp),
                                        )
                                    }
                                }
                            } else {
                                DisableSelection {
                                    Box(
                                        Modifier
                                            .heightIn(max = 220.dp)
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 15.dp, vertical = 11.dp),
                                    ) {
                                        MarkdownContent(markdown = previewText)
                                    }
                                }
                            }
                        }
                    }

                    Surface(
                        modifier = Modifier.width(228.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = scheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, scheme.outlineVariant),
                        shadowElevation = 16.dp,
                    ) {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            if (preview.isNotEmpty()) {
                                ContextMenuRow(
                                    label = stringResource(if (showOpenUiSource && openUiSource != null) R.string.deck_action_copy_openui else R.string.deck_action_copy),
                                    onClick = { onCopy(copyPayload) },
                                    icon = { CopyActionGlyph(scheme.onSurface) },
                                )
                            }
                            if (openUiSource != null) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(0.5.dp).background(scheme.outlineVariant.copy(alpha = 0.6f)))
                                ContextMenuRow(
                                    label = stringResource(R.string.deck_action_openui_source),
                                    accent = showOpenUiSource,
                                    onClick = { showOpenUiSource = !showOpenUiSource },
                                    icon = {
                                        BasicText(
                                            "</>",
                                            style = MonoCode.copy(color = if (showOpenUiSource) scheme.primary else scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                        )
                                    },
                                )
                            }
                            if (spoken.isNotEmpty() || isSpeaking) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(0.5.dp).background(scheme.outlineVariant.copy(alpha = 0.6f)))
                                ContextMenuRow(
                                    label = stringResource(if (isSpeaking) R.string.deck_action_stop_speak else R.string.deck_action_speak),
                                    accent = isSpeaking,
                                    onClick = onToggleSpeak,
                                    icon = { SpeakActionGlyph(if (isSpeaking) scheme.primary else scheme.onSurface) },
                                )
                            }
                            if (onRetry != null) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(0.5.dp).background(scheme.outlineVariant.copy(alpha = 0.6f)))
                                ContextMenuRow(
                                    label = stringResource(if (isUser) R.string.deck_action_resend else R.string.deck_action_retry),
                                    onClick = onRetry,
                                    icon = { RetryActionGlyph(scheme.onSurface) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMenuRow(
    label: String,
    onClick: () -> Unit,
    accent: Boolean = false,
    icon: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            label,
            style =
                Mono.copy(
                    color = if (accent) scheme.primary else scheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
                ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        icon()
    }
}

@Composable
private fun CopyActionGlyph(
    color: Color,
    iconSize: androidx.compose.ui.unit.Dp = 18.dp,
) {
    Canvas(Modifier.size(iconSize)) {
        val u = size.width / 18f
        val stroke = Stroke(width = 1.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(6f * u, 6f * u),
            size = Size(9f * u, 9.5f * u),
            cornerRadius = CornerRadius(2f * u),
            style = stroke,
        )
        val back =
            Path().apply {
                moveTo(4.5f * u, 12f * u)
                lineTo(3.8f * u, 12f * u)
                lineTo(3.8f * u, 3.8f * u)
                lineTo(12f * u, 3.8f * u)
                lineTo(12f * u, 4.5f * u)
            }
        drawPath(back, color, style = stroke)
    }
}

@Composable
private fun SpeakActionGlyph(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val u = size.width / 18f
        val stroke = Stroke(width = 1.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val body =
            Path().apply {
                moveTo(3f * u, 7f * u)
                lineTo(6.2f * u, 7f * u)
                lineTo(10f * u, 4f * u)
                lineTo(10f * u, 14f * u)
                lineTo(6.2f * u, 11f * u)
                lineTo(3f * u, 11f * u)
                close()
            }
        drawPath(body, color, style = stroke)
        drawArc(
            color = color,
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(9.5f * u, 5.5f * u),
            size = Size(4.5f * u, 7f * u),
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = -50f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(10.5f * u, 3.5f * u),
            size = Size(6.2f * u, 11f * u),
            style = stroke,
        )
    }
}

@Composable
private fun RetryActionGlyph(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val u = size.width / 18f
        val stroke = Stroke(width = 1.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawArc(
            color = color,
            startAngle = -60f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(3.2f * u, 3.2f * u),
            size = Size(11.6f * u, 11.6f * u),
            style = stroke,
        )
        drawLine(color, Offset(13.2f * u, 3.2f * u), Offset(13.5f * u, 6.8f * u), 1.6f * u, StrokeCap.Round)
        drawLine(color, Offset(13.5f * u, 6.8f * u), Offset(10f * u, 6.4f * u), 1.6f * u, StrokeCap.Round)
    }
}

@Composable
internal fun Modifier.bubbleLongPress(
    key: Any,
    onLongPress: () -> Unit,
): Modifier {
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    return pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val start = down.position
            val triggerMs = (viewConfiguration.longPressTimeoutMillis - 65L).coerceAtLeast(240L)
            val held =
                withTimeoutOrNull(triggerMs) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                        if (!change.pressed) return@withTimeoutOrNull false
                        if ((change.position - start).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull false
                    }
                } == null
            if (held) {
                currentOnLongPress()
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                }
            }
        }
    }
}

@Composable
internal fun DeckUserBubble(
    item: DeckFeedItem.UserTurn,
    resolveImageFile: (String) -> File?,
    onExpandGallery: (List<DeckImageItem>, Int) -> Unit,
    onMessageLongPress: (Message) -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = true,
    textModifier: Modifier = Modifier,
) {
    val surfaces = LocalNothingSurfaceColors.current
    val fill = surfaces.userBubbleFill
    val contentColor = surfaces.userBubbleFg
    val borderColor = surfaces.border
    val imageItems = item.imageItems
    val docFiles = item.docFiles
    val text = item.trimmedText
    val hasImages = imageItems.isNotEmpty()
    val hasText = text.isNotEmpty()
    val totalSlots = (if (hasImages) 1 else 0) + docFiles.size + (if (hasText) 1 else 0)
    val parts = BubbleParts(true, item.connectTop, item.connectBottom, totalSlots)

    Row(
        if (fillWidth) modifier.fillMaxWidth() else modifier,
        horizontalArrangement = Arrangement.End,
    ) {
        Column(
            Modifier.widthIn(max = 300.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (imageItems.size >= 2) {
                val shape = parts.nextShape()
                DeckImagePeekCarousel(
                    items = imageItems,
                    resolveLocalFile = resolveImageFile,
                    onOpenGallery = onExpandGallery,
                    modifier = Modifier.widthIn(max = 290.dp),
                    shape = shape,
                    borderColor = borderColor,
                )
            } else if (imageItems.size == 1) {
                val img = imageItems[0]
                val shape = parts.nextShape()
                DeckInlineImageCard(
                    source = img.source,
                    alt = img.alt,
                    resolveLocalFile = resolveImageFile,
                    onExpand = { _, _ -> onExpandGallery(imageItems, 0) },
                    modifier = Modifier.widthIn(max = 260.dp),
                    shape = shape,
                    borderColor = borderColor,
                )
            }
            for (file in docFiles) {
                val shape = parts.nextShape()
                DeckFileAttachmentCard(
                    file = file,
                    resolveLocalFile = resolveImageFile,
                    shape = shape,
                    borderColor = borderColor,
                )
            }
            if (hasText) {
                val shape = parts.nextShape()
                Surface(
                    modifier = textModifier.bubbleLongPress(item.message.id) { onMessageLongPress(item.message) },
                    shape = shape,
                    color = fill,
                    contentColor = contentColor,
                    border = null,
                ) {
                    BasicText(
                        text = text,
                        modifier = Modifier.padding(ChatStyle.padding),
                        style = ChatStyle.body.copy(color = contentColor),
                    )
                }
            }
        }
    }
}

@Composable
private fun DeckOpenUiFeedCard(
    item: DeckFeedItem.OpenUiCard,
    chatProjection: AgentChatProjection,
    approvalMode: ApprovalMode,
    actions: DeckFeedActions,
    modifier: Modifier = Modifier,
    anchored: Boolean = false,
) {
    val surfaces = LocalNothingSurfaceColors.current
    val bubbleFill = surfaces.cardFill
    val bubbleBorder = surfaces.border
    val bubbleShape =
        remember(item.connectTop, item.connectBottom) {
            DeckBubbleShape.shape(
                isUser = false,
                connectTop = item.connectTop,
                connectBottom = item.connectBottom,
            )
        }
    val blockKey = remember(item.message.id, item.blockIndex) { OpenUiBlockKey(item.message.id, item.blockIndex) }
    val onSaveState = remember(chatProjection, blockKey) { { json: String -> chatProjection.saveOpenUiState(blockKey, json) } }
    val onCollapse = remember(chatProjection, blockKey) { { summary: String -> chatProjection.collapseOpenUi(blockKey, summary) } }
    val onExpand = remember(chatProjection, blockKey) { { chatProjection.expandOpenUi(blockKey) } }
    val onLongPress = remember(actions, item.message, item.hasCopyableText) {
        { if (item.hasCopyableText) actions.onMessageLongPress(item.message) }
    }
    val pinned = chatProjection.pinnedCard == blockKey
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        DeckOpenUiBubble(
            blockKey = blockKey,
            source = item.source,
            isStreaming = item.isStreaming,
            interaction = chatProjection.interaction(blockKey),
            savedStateJson = chatProjection.openUiState(blockKey),
            collapsedSummary = chatProjection.openUiCollapsed[blockKey],
            approvalMode = approvalMode,
            bubbleShape = bubbleShape,
            bubbleFill = bubbleFill,
            bubbleBorder = bubbleBorder,
            onSaveState = onSaveState,
            onCollapse = onCollapse,
            onExpand = onExpand,
            onContinueConversation = actions.onOpenUiContinue,
            onRunPhone = actions.onOpenUiRunPhone,
            modifier = Modifier.weight(1f)
                .then(if (anchored) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .bubbleLongPress("${item.message.id}-oui-${item.blockIndex}", onLongPress),
        )
        val label = stringResource(if (pinned) R.string.priliv_unpin else R.string.priliv_pin)
        val ink = if (pinned) surfaces.signal else MaterialTheme.colorScheme.onSurfaceVariant
        val turn by rememberLazyAnimatedFloatState(
            target = if (pinned) 0f else 32f,
            reduced = LocalOpenUiReducedMotion.current,
            spec = DeckOpenUiMotion.spatialSnappy(false),
        )
        Canvas(
            Modifier.size(48.dp).clip(CircleShape)
                .semantics { contentDescription = label }
                .clickable(onClickLabel = label) { chatProjection.pinnedCard = if (pinned) null else blockKey }
                .padding(11.dp).graphicsLayer { rotationZ = turn },
        ) {
            val w = size.width
            val stroke = 1.55.dp.toPx()
            fun segment(x: Float, y: Float, u: Float, v: Float) =
                drawLine(ink, Offset(x * w, y * w), Offset(u * w, v * w), stroke, StrokeCap.Round)
            segment(.24f, .12f, .76f, .12f)
            segment(.33f, .12f, .30f, .48f)
            segment(.67f, .12f, .70f, .48f)
            segment(.30f, .48f, .16f, .62f)
            segment(.70f, .48f, .84f, .62f)
            segment(.16f, .62f, .84f, .62f)
            segment(.5f, .62f, .5f, .92f)
        }
    }
}

@Composable
private fun DeckAssistantBubble(
    item: DeckFeedItem.AssistantBubble,
    chatProjection: AgentChatProjection,
    approvalMode: ApprovalMode,
    actions: DeckFeedActions,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val message = item.message
    val bubbleFill = surfaces.cardFill
    val bubbleBorder = surfaces.border
    val renderBlocks = item.renderBlocks
    val isStreamingAny = item.isStreaming
    val onLongPress: () -> Unit = {
        if (item.hasCopyableText) actions.onMessageLongPress(message)
    }
    val visibleBlockCount =
        renderBlocks.count { block ->
            block !is DeckRenderBlock.Images || block.items.isNotEmpty()
        }
    val totalSlots = item.docFiles.size + visibleBlockCount + item.approvalParts.size
    val parts = BubbleParts(false, item.connectTop, item.connectBottom, totalSlots)

    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (file in item.docFiles) {
            val shape = parts.nextShape()
            DeckFileAttachmentCard(
                file = file,
                resolveLocalFile = actions.resolveImageFile,
                shape = shape,
                borderColor = bubbleBorder,
            )
        }
        val lastMdIndex = renderBlocks.indexOfLast { it is DeckRenderBlock.Markdown }
        for ((idx, block) in renderBlocks.withIndex()) {
            when (block) {
                is DeckRenderBlock.Markdown -> {
                    val shape = parts.nextShape()
                    val streamingThis = isStreamingAny && idx == lastMdIndex
                    Surface(
                        modifier =
                            Modifier
                                .widthIn(max = 324.dp)
                                .bubbleLongPress("${message.id}-md-$idx", onLongPress),
                        shape = shape,
                        color = bubbleFill,
                        contentColor = scheme.onSurface,
                        border = BorderStroke(1.dp, bubbleBorder),
                    ) {
                        DisableSelection {
                            Box(Modifier.padding(ChatStyle.padding)) {
                                key(message.id, idx) {
                                    val cursor = remember(chatProjection, item.key, idx) {
                                        chatProjection.replyCursor(message.id, item.key, idx)
                                    }
                                    ReplyMarkdown(block.text, item.sources, streamingThis, cursor = cursor)
                                }
                            }
                        }
                    }
                }
                is DeckRenderBlock.OpenUi -> {
                    val shape = parts.nextShape()
                    val blockKey = OpenUiBlockKey(message.id, block.blockIndex)
                    key(blockKey) {
                        DeckOpenUiBubble(
                            blockKey = blockKey,
                            source = block.source,
                            isStreaming = isStreamingAny && !block.closed,
                            interaction = chatProjection.interaction(blockKey),
                            savedStateJson = chatProjection.openUiState(blockKey),
                            collapsedSummary = chatProjection.openUiCollapsed[blockKey],
                            approvalMode = approvalMode,
                            bubbleShape = shape,
                            bubbleFill = bubbleFill,
                            bubbleBorder = bubbleBorder,
                            onSaveState = { json -> chatProjection.saveOpenUiState(blockKey, json) },
                            onCollapse = { summary -> chatProjection.collapseOpenUi(blockKey, summary) },
                            onExpand = { chatProjection.expandOpenUi(blockKey) },
                            onContinueConversation = actions.onOpenUiContinue,
                            onRunPhone = actions.onOpenUiRunPhone,
                            modifier = Modifier.bubbleLongPress("${message.id}-oui-${block.blockIndex}", onLongPress),
                        )
                    }
                }
                is DeckRenderBlock.Images ->
                    if (block.items.size >= 2) {
                        val shape = parts.nextShape()
                        DeckImagePeekCarousel(
                            items = block.items,
                            resolveLocalFile = actions.resolveImageFile,
                            onOpenGallery = actions.onExpandGallery,
                            modifier = Modifier.widthIn(max = 324.dp),
                            shape = shape,
                            borderColor = bubbleBorder,
                        )
                    } else if (block.items.size == 1) {
                        val img = block.items[0]
                        val shape = parts.nextShape()
                        DeckInlineImageCard(
                            source = img.source,
                            alt = img.alt,
                            resolveLocalFile = actions.resolveImageFile,
                            onExpand = { _, _ -> actions.onExpandGallery(block.items, 0) },
                            modifier = Modifier.widthIn(max = 324.dp),
                            shape = shape,
                            borderColor = bubbleBorder,
                        )
                    }
            }
        }
        for (part in item.approvalParts) {
            val request = actions.pending(part.id) ?: continue
            val shape = parts.nextShape()
            key(request.id) {
                AgentApprovalBubble(
                    title = request.label,
                    detail = request.detail.ifBlank { request.act.what },
                    shape = shape,
                    allowAlways = !request.guarded,
                    onApprove = { allow, always -> actions.onToolDecision(request, allow, always, null) },
                    onDenyWithReason = { reason -> actions.onToolDecision(request, false, false, reason) },
                    modifier = Modifier.widthIn(max = 324.dp),
                )
            }
        }
    }
}

@Composable
internal fun DeckTurnHeaderPill(
    shape: RoundedCornerShape,
    mode: DeckTurnHeaderMode,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    fill: Color = LocalNothingSurfaceColors.current.cardFill,
    border: Color = LocalNothingSurfaceColors.current.border,
) {
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalOpenUiReducedMotion.current || LocalReduceMotion.current
    val secUnit = stringResource(R.string.deck_dur_s)
    val minUnit = stringResource(R.string.deck_dur_m)

    Box(
        modifier
            .heightIn(min = if (onToggle != null) 48.dp else 34.dp)
            .widthIn(max = 324.dp)
            .clip(shape)
            .background(fill)
            .border(1.dp, border, shape)
            .then(
                if (onToggle == null) Modifier else Modifier.clickable(
                    onClickLabel = stringResource(if (expanded) R.string.deck_collapse else R.string.deck_expand),
                    onClick = onToggle,
                ),
            )
            .padding(ChatStyle.padding),
        contentAlignment = Alignment.CenterStart,
    ) {
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                fadeIn(tween(if (reduced) 0 else 120)) togetherWith fadeOut(tween(if (reduced) 0 else 120))
            },
            label = "turnHeaderContent",
        ) { current ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (current) {
                    DeckTurnHeaderMode.Thinking -> {
                        AgentTypingMatrix()
                        BasicText(
                            stringResource(R.string.mascot_act_thinking),
                            style =
                                Mono.copy(
                                    color = scheme.onSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    is DeckTurnHeaderMode.WorkingTools -> {
                        val countLabel =
                            if (current.count == 1) {
                                stringResource(R.string.deck_tools_step_one, 1)
                            } else {
                                stringResource(R.string.deck_tools_steps, current.count)
                            }
                        val leadLabel = current.activeLabel ?: stringResource(R.string.deck_tools_working)
                        if (!expanded) {
                            if (reduced) Box(Modifier.size(5.5.dp).background(scheme.primary, CircleShape))
                            else BlinkingAccentDot(scheme.primary, dotSize = 5.5.dp)
                        }
                        BasicText(
                            "$leadLabel · $countLabel",
                            Modifier.weight(1f, fill = false),
                            style =
                                Mono.copy(
                                    color = scheme.onSurface,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (onToggle != null) {
                            ChevronDownGlyph(color = scheme.onSurfaceVariant, flipped = expanded)
                        }
                    }
                    is DeckTurnHeaderMode.Done -> {
                        val durationText =
                            remember(current.durationMs, secUnit, minUnit) {
                                current.durationMs?.let { formatWorkDuration(it, secUnit, minUnit) }
                            }
                        val countLabel =
                            if (current.toolsCount == 1) {
                                stringResource(R.string.deck_tools_step_one, 1)
                            } else {
                                stringResource(R.string.deck_tools_steps, current.toolsCount)
                            }
                        val label =
                            if (durationText != null) {
                                val base = "${stringResource(R.string.mascot_act_done)}. $durationText"
                                if (current.toolsCount > 1) "$base · $countLabel" else base
                            } else {
                                "${stringResource(R.string.mascot_act_done)} · $countLabel"
                            }
                        BasicText(
                            label,
                            Modifier.weight(1f, fill = false),
                            style =
                                Mono.copy(
                                    color = scheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (onToggle != null) {
                            ChevronDownGlyph(color = scheme.onSurfaceVariant, flipped = expanded)
                        }
                    }
                    DeckTurnHeaderMode.None -> Spacer(Modifier.size(1.dp))
                }
            }
        }
    }
}

@Composable
internal fun ToolStepCard(
    cardShape: RoundedCornerShape,
    tool: ToolPart,
    active: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalReduceMotion.current || LocalOpenUiReducedMotion.current
    val pulse = if (active && !reduced) {
        rememberInfiniteTransition(label = "step").animateFloat(
            initialValue = 1f,
            targetValue = .45f,
            animationSpec = infiniteRepeatable(tween(740, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "stepMarker",
        )
    } else null
    val isRunning = tool.state == ToolState.INPUT_AVAILABLE || tool.state == ToolState.INPUT_STREAMING
    val isError = tool.state == ToolState.OUTPUT_ERROR
    val verbLabel = stringResource(toolVerbRes(tool.name))
    val summary =
        remember(tool.title, tool.location, tool.input, tool.name) {
            tool.title?.takeIf { it.isNotBlank() }
                ?: tool.location?.takeIf { it.isNotBlank() }
                ?: firstToolInputPreview(tool.input)
                ?: tool.name
        }
    val statusRes =
        when {
            isError -> R.string.deck_tool_failed
            isRunning -> R.string.deck_tool_running
            else -> R.string.deck_tool_done
        }
    val surfaces = LocalNothingSurfaceColors.current
    val statusColor =
        when {
            isError -> scheme.error
            isRunning -> scheme.primary
            else -> ChatStyle.caption.color
        }
    val borderCol by animateColorAsState(
        targetValue =
            when {
                isError -> scheme.error.copy(alpha = 0.50f)
                open -> scheme.primary.copy(alpha = 0.45f)
                else -> surfaces.border
            },
        animationSpec = tween(if (reduced) 0 else 160, easing = FastOutSlowInEasing),
        label = "toolStepBorder",
    )
    val cardBg by animateColorAsState(
        targetValue = lerp(surfaces.cardFill, scheme.primary, if (open) .035f else 0f),
        animationSpec = tween(if (reduced) 0 else 160, easing = FastOutSlowInEasing),
        label = "toolStepBg",
    )

    Column(
        modifier
            .fillMaxWidth()
            .drawWithCache {
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr) 6.dp.toPx() else size.width - 6.dp.toPx()
                val rail = scheme.outlineVariant
                val marker = Offset(x, 17.dp.toPx())
                onDrawBehind {
                    drawLine(rail, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    drawCircle(statusColor, 3.2.dp.toPx(), marker, alpha = pulse?.value ?: 1f)
                }
            }
            .padding(start = 16.dp)
            .clip(cardShape)
            .background(cardBg)
            .border(1.dp, borderCol, cardShape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .heightIn(min = 48.dp)
                .padding(ChatStyle.padding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BasicText(
                        verbLabel,
                        style = ChatStyle.caption.copy(color = statusColor, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                    )
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(statusColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        BasicText(
                            stringResource(statusRes),
                            style = MonoCode.copy(color = statusColor, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }
                }
                BasicText(
                    summary,
                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 12.sp, lineHeight = 17.sp),
                    maxLines = if (open) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ChevronDownGlyph(color = scheme.onSurfaceVariant, flipped = open)
        }

        AnimatedVisibility(
            visible = open,
            enter = if (reduced) androidx.compose.animation.EnterTransition.None else
                expandVertically(
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 460f),
                    expandFrom = Alignment.Top,
                ) + fadeIn(tween(150, easing = FastOutSlowInEasing)),
            exit = if (reduced) androidx.compose.animation.ExitTransition.None else
                shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.90f, stiffness = 520f),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(tween(110)),
        ) {
            val inputLines = remember(tool.input) { formatToolInputLines(tool.input) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(scheme.outlineVariant.copy(alpha = 0.7f)))
                val copyPayload =
                    remember(inputLines, tool.location, tool.output, tool.errorText) {
                        buildString {
                            inputLines.forEach { (k, v) ->
                                if (isNotEmpty()) append('\n')
                                if (k.isNotEmpty()) append("$k: ")
                                append(v)
                            }
                            tool.output?.takeIf { it.isNotBlank() }?.let {
                                if (isNotEmpty()) append("\n\n")
                                append(it)
                            }
                            tool.errorText?.takeIf { it.isNotBlank() }?.let {
                                if (isNotEmpty()) append("\n\n")
                                append(it)
                            }
                        }
                    }
                val hasPath = !tool.location.isNullOrBlank() && inputLines.none { it.second == tool.location }
                val outputPreview =
                    remember(tool.output) {
                        tool.output?.trim()?.takeIf { it.isNotEmpty() }?.let { txt ->
                            if (txt.length > 1_200) txt.take(1_200) + "…" else txt
                        }
                    }
                val errPreview =
                    remember(tool.errorText) {
                        tool.errorText?.trim()?.takeIf { it.isNotEmpty() }?.let { txt ->
                            if (txt.length > 800) txt.take(800) + "…" else txt
                        }
                    }
                if (inputLines.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            BasicText(
                                stringResource(R.string.deck_tool_input),
                                style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            )
                            if (copyPayload.isNotEmpty()) {
                                ChatAction(stringResource(R.string.deck_action_copy), { onCopyText(copyPayload) }, emphasized = false)
                            }
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(scheme.surfaceContainerLowest)
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for ((k, v) in inputLines) {
                                val rendered = if (k.isNotEmpty() && inputLines.size > 1) "$k: $v" else v
                                BasicText(
                                    rendered,
                                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.sp, lineHeight = 15.5.sp),
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (hasPath) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        BasicText(
                            stringResource(R.string.deck_tool_path),
                            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        )
                        BasicText(
                            tool.location.orEmpty(),
                            style = MonoCode.copy(color = scheme.onSurface, fontSize = 10.5.sp),
                        )
                    }
                }
                if (outputPreview != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BasicText(
                            stringResource(R.string.deck_tool_output),
                            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(scheme.surfaceContainerLowest)
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                        ) {
                            BasicText(
                                outputPreview,
                                style = MonoCode.copy(color = scheme.onSurface.copy(alpha = 0.90f), fontSize = 10.5.sp, lineHeight = 15.sp),
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (errPreview != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BasicText(
                            stringResource(R.string.deck_tool_error),
                            style = Mono.copy(color = scheme.error, fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(scheme.errorContainer.copy(alpha = 0.35f))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                        ) {
                            BasicText(
                                errPreview,
                                style = MonoCode.copy(color = scheme.error, fontSize = 10.5.sp, lineHeight = 15.sp),
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (inputLines.isEmpty() && !hasPath && outputPreview == null && errPreview == null) {
                    BasicText(
                        stringResource(R.string.deck_tool_empty),
                        style = Mono.copy(color = scheme.onSurfaceVariant.copy(alpha = 0.78f), fontSize = 10.5.sp),
                    )
                }
            }
        }
    }
}

internal fun toolVerbRes(name: String): Int =
    when (name.lowercase(Locale.ROOT)) {
        "run" -> R.string.deck_tool_verb_run
        "read" -> R.string.deck_tool_verb_read
        "write" -> R.string.deck_tool_verb_write
        "edit" -> R.string.deck_tool_verb_edit
        "delete" -> R.string.deck_tool_verb_delete
        "search" -> R.string.deck_tool_verb_search
        "searchweb", "web" -> R.string.deck_tool_verb_web
        "plan" -> R.string.deck_tool_verb_plan
        "subtask" -> R.string.deck_tool_verb_subtask
        else -> R.string.deck_tool_verb_tool
    }

@Composable
internal fun AgentTypingMatrix(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val reduced = LocalOpenUiReducedMotion.current || LocalReduceMotion.current
    val phaseValue =
        if (reduced) {
            null
        } else {
            val infinite = rememberInfiniteTransition(label = "typingDotMatrix")
            infinite.animateFloat(
                initialValue = 0f,
                targetValue = (2.0 * PI).toFloat(),
                animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing)),
                label = "typingDotPhase",
            )
        }
    Canvas(modifier.size(width = 28.dp, height = 14.dp)) {
        val cols = 5
        val rows = 3
        val stepX = size.width / cols
        val stepY = size.height / rows
        val baseR = minOf(stepX, stepY) * 0.28f
        val p = phaseValue?.value
        val accent = scheme.primary
        val dotColor = scheme.onSurface
        for (r in 0 until rows) {
            val cy = stepY * (r + 0.5f)
            for (c in 0 until cols) {
                val wave = if (p == null) 0.55f else ((sin((p - c * 0.68f - r * 0.48f).toDouble()).toFloat() + 1f) * 0.5f)
                val radius = baseR * (0.72f + 0.34f * wave)
                val center = Offset(stepX * (c + 0.5f), cy)
                val isSpark = c == 2 && r == 1
                if (isSpark) {
                    drawCircle(
                        color = accent.copy(alpha = 0.30f * wave),
                        radius = radius * 1.78f,
                        center = center,
                    )
                    drawCircle(
                        color = accent.copy(alpha = 0.52f + 0.48f * wave),
                        radius = radius * 1.08f,
                        center = center,
                    )
                } else {
                    drawCircle(
                        color = dotColor.copy(alpha = 0.16f + 0.80f * wave),
                        radius = radius,
                        center = center,
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageRingGlyph(
    percent: Int?,
    activeColor: Color,
    trackColor: Color,
) {
    Canvas(Modifier.size(13.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        val inset = 1.5.dp.toPx()
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        drawArc(trackColor, startAngle = 0f, sweepAngle = 360f, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = stroke)
        val sweep = if (percent != null) (percent.coerceIn(0, 100) / 100f) * 360f else 120f
        drawArc(activeColor, startAngle = -90f, sweepAngle = sweep, useCenter = false, topLeft = Offset(inset, inset), size = arcSize, style = stroke)
    }
}

@Composable
internal fun ChevronDownGlyph(
    color: Color,
    flipped: Boolean,
) {
    val reduced = LocalOpenUiReducedMotion.current || LocalReduceMotion.current
    val rotationState =
        animateFloatAsState(
            targetValue = if (flipped) 180f else 0f,
            animationSpec = DeckOpenUiMotion.spatialSnappy(reduced),
            label = "chevronRotation",
        )
    Canvas(
        Modifier
            .size(10.dp)
            .graphicsLayer { rotationZ = rotationState.value },
    ) {
        val u = size.width / 10f
        val s = 1.6f * u
        drawLine(color, Offset(2f * u, 3.5f * u), Offset(5f * u, 6.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(5f * u, 6.5f * u), Offset(8f * u, 3.5f * u), s, StrokeCap.Round)
    }
}

@Composable
private fun WxVectorIcon(
    kind: WxKind,
    color: Color,
) {
    Canvas(Modifier.size(13.dp)) {
        val u = size.width / 14f
        val stroke = Stroke(width = 1.5f * u, cap = StrokeCap.Round)
        when (kind) {
            WxKind.Sun -> {
                drawCircle(color, 3.2f * u, Offset(7f * u, 7f * u), style = stroke)
                drawLine(color, Offset(7f * u, 1.4f * u), Offset(7f * u, 2.5f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(7f * u, 11.5f * u), Offset(7f * u, 12.6f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(1.4f * u, 7f * u), Offset(2.5f * u, 7f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(11.5f * u, 7f * u), Offset(12.6f * u, 7f * u), 1.4f * u, StrokeCap.Round)
            }
            WxKind.Rain, WxKind.Storm -> {
                drawCircle(color, 2.8f * u, Offset(5.5f * u, 5.5f * u))
                drawCircle(color, 2.2f * u, Offset(9.2f * u, 6.2f * u))
                drawLine(color, Offset(4.5f * u, 10.2f * u), Offset(3.8f * u, 12.4f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(8.5f * u, 10.2f * u), Offset(7.8f * u, 12.4f * u), 1.4f * u, StrokeCap.Round)
            }
            else -> {
                drawCircle(color, 3.1f * u, Offset(5.6f * u, 6.8f * u))
                drawCircle(color, 2.5f * u, Offset(9.2f * u, 7.6f * u))
                drawLine(color, Offset(4.5f * u, 9.6f * u), Offset(9.8f * u, 9.6f * u), 2.4f * u, StrokeCap.Round)
            }
        }
    }
}
