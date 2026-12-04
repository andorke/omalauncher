package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import dev.ai.elements.core.chat.ChatState
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.chat.ToolDecision
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.model.Message
import dev.ai.elements.core.model.Part
import dev.ai.elements.core.model.Role
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.core.model.TextPart
import dev.ai.elements.core.model.ToolPart
import dev.ai.elements.core.model.ToolState
import dev.ai.elements.ui.chat.FileAttachment
import dev.ai.elements.ui.chat.InputRequestCard
import dev.ai.elements.ui.chat.ToolCall
import dev.ai.elements.ui.chat.rememberStickToBottomState
import dev.ai.elements.ui.markdown.MarkdownContent
import dev.ai.elements.ui.voice.rememberSpeechOutputState
import dev.ai.elements.ui.voice.speakableText
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.theme.LocalDotField
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.ui.AccentSwatchRow
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.voice.AgentChatProjection
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.AgentUsageTracker
import dev.omalauncher.voice.UsageQuotaState
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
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

private enum class BannerTone { Active, Success, Error, Attention, Poke }

private sealed interface MascotBannerState {
    data object Hidden : MascotBannerState

    data class Visible(
        val text: String,
        val tone: BannerTone,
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

@Composable
fun AgentDeckView(
    runtime: Runtime,
    hub: AgentHub,
    glance: GlanceStore,
    mode: AgentDeckMode,
    onModeChange: (AgentDeckMode) -> Unit,
    onOpenAgents: () -> Unit,
    onSwipeDownShade: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val active = hub.activeTab
    val scheme = MaterialTheme.colorScheme
    val alert = active?.approvals?.isNotEmpty() == true
    val busy = active?.busy == true
    val deckFill = lerp(scheme.surfaceContainerLow, scheme.primaryContainer, 0.09f).copy(alpha = 0.97f)
    val topGlow = lerp(scheme.surfaceContainerLow, scheme.primaryContainer, 0.24f)
    val borderColor =
        animateColorAsState(
            targetValue =
                when {
                    alert -> scheme.primary
                    busy -> lerp(scheme.outlineVariant, scheme.primary, 0.56f)
                    else -> lerp(scheme.outlineVariant, scheme.primary, 0.36f)
                },
            animationSpec = tween(220),
            label = "deckBorder",
        )

    var smartspaceOpen by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            CompactGlanceRow(
                glance = glance,
                expanded = smartspaceOpen,
                onOpenSmartspace = { smartspaceOpen = !smartspaceOpen },
            )

            Surface(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .drawWithContent {
                            drawContent()
                            val stroke = 1.15.dp.toPx()
                            val half = stroke * 0.5f
                            val r = 18.dp.toPx()
                            drawRoundRect(
                                color = borderColor.value,
                                topLeft = Offset(half, half),
                                size = Size(size.width - stroke, size.height - stroke),
                                cornerRadius = CornerRadius(r, r),
                                style = Stroke(stroke),
                            )
                        },
                shape = RoundedCornerShape(18.dp),
                color = deckFill,
                contentColor = scheme.onSurface,
            ) {
            if (active == null) {
                EmptyDeckNotice(onOpenAgents)
                return@Surface
            }

            var popover by remember { mutableStateOf<DeckPopover>(DeckPopover.None) }
            var contextMessage by remember { mutableStateOf<Message?>(null) }
            var copiedToast by remember { mutableStateOf(false) }
            var poked by remember { mutableStateOf(false) }
            var pokeCombo by remember { mutableIntStateOf(0) }
            var lastPokeMs by remember { mutableLongStateOf(0L) }
            val eggBag = remember { GooseEasterEggBag() }
            var activeEgg by remember { mutableStateOf<GooseEasterEgg?>(null) }
            var eggSeq by remember { mutableIntStateOf(0) }
            var snapActive by remember { mutableStateOf(false) }
            val snapElapsedState = remember { mutableFloatStateOf(0f) }
            var snapQuoteVisible by remember { mutableStateOf(false) }
            var snapWordVisible by remember { mutableStateOf(false) }
            var snapAssemblyPlan by remember { mutableStateOf<List<ThanosAssemblyPixel>>(emptyList()) }
            var snapSquareBounds by remember { mutableStateOf(Rect.Zero) }
            var deckSize by remember { mutableStateOf(IntSize.Zero) }
            var deckCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
            var gooseSquareBounds by remember { mutableStateOf(Rect.Zero) }
            var gazeX by remember { mutableFloatStateOf(0f) }
            var gazeY by remember { mutableFloatStateOf(0f) }
            var gazeSeq by remember { mutableIntStateOf(0) }
            val is3d = LauncherStyle.mascot3d
            val uiScope = rememberCoroutineScope()
            val speech = rememberSpeechOutputState()
            val clipboard = LocalClipboardManager.current
            val haptics = LocalHapticFeedback.current
            val view = LocalView.current
            val density = LocalDensity.current
            val snapSpherePool = remember { ArrayList<ProjectedSphere>(280) }
            LaunchedEffect(poked, lastPokeMs) {
                if (poked) {
                    delay(1_200L)
                    poked = false
                }
            }
            LaunchedEffect(activeEgg, eggSeq) {
                val running = activeEgg ?: return@LaunchedEffect
                delay(running.durationMs)
                activeEgg = null
            }
            LaunchedEffect(snapActive) {
                if (!snapActive) {
                    snapElapsedState.floatValue = 0f
                    snapQuoteVisible = false
                    snapWordVisible = false
                    return@LaunchedEffect
                }
                var startNanos = 0L
                var hapticFired = false
                while (snapActive) {
                    val elapsed =
                        withFrameNanos { frameNanos ->
                            if (startNanos == 0L) startNanos = frameNanos
                            ((frameNanos - startNanos) / 1_000_000_000f).coerceAtLeast(0f)
                        }
                    snapElapsedState.floatValue = elapsed
                    if (elapsed >= THANOS_SNAP_MOMENT_SEC && !hapticFired) {
                        hapticFired = true
                        snapQuoteVisible = true
                        snapWordVisible = true
                        triggerGooseHaptic(view, haptics)
                    }
                    if (snapWordVisible && elapsed > THANOS_SNAP_MOMENT_SEC + 0.95f) {
                        snapWordVisible = false
                    }
                    if (elapsed >= THANOS_SNAP_DURATION_SEC) {
                        snapActive = false
                        snapElapsedState.floatValue = 0f
                        snapQuoteVisible = false
                        snapWordVisible = false
                        snapAssemblyPlan = emptyList()
                        runtime.style.update { it.with(Style.MASCOT_3D, false) }
                        break
                    }
                }
            }
            LaunchedEffect(gazeSeq) {
                if (gazeSeq > 0) {
                    delay(2_400L)
                    gazeX = 0f
                    gazeY = 0f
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

            val startThanosSnap: () -> Unit = {
                if (!snapActive) {
                    val compactPx = with(density) { 78.dp.toPx() }
                    val topPadPx = with(density) { 10.dp.toPx() }
                    snapSquareBounds =
                        if (activeEgg == null && gooseSquareBounds.width in (compactPx * 0.7f)..(compactPx * 1.25f)) {
                            gooseSquareBounds
                        } else {
                            Rect(
                                Offset((deckSize.width.toFloat() - compactPx) * 0.5f, topPadPx),
                                Size(compactPx, compactPx),
                            )
                        }
                    popover = DeckPopover.None
                    activeEgg = null
                    poked = false
                    gazeX = 0f
                    gazeY = 0f
                    snapAssemblyPlan = buildThanosAssemblyPlan(GooseKingFrames.render(active.gooseState, timeSec = 0.2f))
                    snapElapsedState.floatValue = 0f
                    snapQuoteVisible = false
                    snapWordVisible = false
                    snapActive = true
                }
            }
            val enter3dWithKnock: () -> Unit = {
                if (!snapActive) {
                    popover = DeckPopover.None
                    poked = false
                    runtime.style.update { it.with(Style.MASCOT_3D, true) }
                    eggBag.markPlayed(GooseEasterEgg.FootKnock)
                    activeEgg = GooseEasterEgg.FootKnock
                    eggSeq++
                }
            }
            val toggle3d: () -> Unit = {
                if (LauncherStyle.mascot3d) {
                    startThanosSnap()
                } else {
                    enter3dWithKnock()
                }
            }
            val openTerminal = {
                popover = DeckPopover.None
                val cmd = "cd ${shellQuote(active.cwd)} && ${active.bin}; exec bash"
                val found = runtime.agents.installed.firstOrNull { it.bin == active.bin }
                runtime.terminal(cmd, found?.name ?: active.label, found)
            }
            val toggleFull = {
                popover = DeckPopover.None
                onModeChange(if (mode == AgentDeckMode.Full) AgentDeckMode.Split else AgentDeckMode.Full)
            }

            var prevIndex by remember { mutableIntStateOf(0) }
            val currentIndex = hub.tabs.indexOfFirst { it.bin == active.bin }.coerceAtLeast(0)
            val direction = if (currentIndex >= prevIndex) 1 else -1
            LaunchedEffect(currentIndex) { prevIndex = currentIndex }

            val listState = rememberLazyListState()
            var mascotShrunk by remember(active.bin) { mutableStateOf(false) }
            LaunchedEffect(listState, active.bin) {
                snapshotFlow {
                    Triple(
                        listState.isScrollInProgress,
                        listState.firstVisibleItemIndex,
                        listState.firstVisibleItemScrollOffset,
                    )
                }.collectLatest { (scrolling, firstIdx, firstOffset) ->
                    val awayFromTop = firstIdx > 0 || firstOffset > 28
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

            val gooseCenterYPx = with(density) { 48.dp.toPx() }
            Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { deckCoords = it }
                    .onSizeChanged { deckSize = it }
                    .pointerInput(gooseCenterYPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val w = deckSize.width.toFloat().coerceAtLeast(1f)
                            val h = deckSize.height.toFloat().coerceAtLeast(1f)
                            val cx = w * 0.5f
                            val gx = ((down.position.x - cx) / (w * 0.36f)).coerceIn(-1f, 1f)
                            val gy = ((down.position.y - gooseCenterYPx) / (h * 0.45f)).coerceIn(-1f, 1f)
                            gazeX = gx
                            gazeY = gy
                            gazeSeq++
                        }
                    },
            ) {
                AnimatedContent(
                    targetState = active.bin,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        (slideInHorizontally(tween(220)) { w -> direction * (w / 5) } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(170)) { w -> -direction * (w / 5) } + fadeOut(tween(140)))
                    },
                    label = "agentTabFeed",
                ) { bin ->
                    val tab = hub.tab(bin) ?: active
                    AgentTabFeed(
                        tab = tab,
                        hub = hub,
                        listState = listState,
                        onOpenAgents = onOpenAgents,
                        hasInstalledAgent = runtime.agents.installed.any { it.bin == tab.bin },
                        onSwipeDownShade = onSwipeDownShade,
                        onMessageLongPress = { msg ->
                            popover = DeckPopover.None
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            contextMessage = msg
                        },
                    )
                }

                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(126.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to topGlow.copy(alpha = 0.98f),
                                0.58f to deckFill.copy(alpha = 0.84f),
                                1f to Color.Transparent,
                            ),
                        ),
                )

                androidx.compose.animation.AnimatedVisibility(
                    visible = activeEgg != null,
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(220)),
                    modifier = Modifier.fillMaxSize().zIndex(1.5f),
                ) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.36f)))
                }

                FloatingDeckOverlay(
                    tab = active,
                    mode = mode,
                    popover = popover,
                    poked = poked,
                    pokeCombo = pokeCombo,
                    scrolledUnder = mascotShrunk,
                    is3d = is3d,
                    activeEgg = activeEgg,
                    eggSeq = eggSeq,
                    snapActive = snapActive,
                    snapQuoteVisible = snapQuoteVisible,
                    snapElapsedProvider = { snapElapsedState.floatValue },
                    snapAssemblyPlan = snapAssemblyPlan,
                    gazeX = gazeX,
                    gazeY = gazeY,
                    onGooseBoundsChanged = { coords ->
                        val root = deckCoords
                        if (root != null && root.isAttached && coords.isAttached) {
                            val topLeft = root.localPositionOf(coords, Offset.Zero)
                            gooseSquareBounds =
                                Rect(
                                    topLeft,
                                    Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                )
                        }
                    },
                    onPoke = {
                        if (snapActive) return@FloatingDeckOverlay
                        if (LauncherStyle.mascot3d) {
                            popover = DeckPopover.None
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
                            uiScope.launch {
                                val lastIdx = listState.layoutInfo.totalItemsCount - 1
                                if (lastIdx >= 0) listState.animateScrollToItem(lastIdx)
                            }
                        }
                    },
                    onLongPressMascot = {
                        if (snapActive) return@FloatingDeckOverlay
                        if (LauncherStyle.mascot3d) {
                            startThanosSnap()
                        } else {
                            enter3dWithKnock()
                        }
                    },
                    onToggle3d = toggle3d,
                    onToggleAgentPicker = {
                        popover = if (popover == DeckPopover.AgentPicker) DeckPopover.None else DeckPopover.AgentPicker
                    },
                    onToggleLimits = {
                        val opening = popover != DeckPopover.LimitsSheet
                        popover = if (opening) DeckPopover.LimitsSheet else DeckPopover.None
                        if (opening) {
                            hub.refreshBranch(active)
                            hub.refreshQuota(active.bin, force = true)
                        }
                    },
                    onToggleFull = toggleFull,
                    modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                )

                if (snapActive) {
                    val snapAccent = if (LauncherStyle.isNothing) scheme.primary else LauncherStyle.signalColor
                    val badgeHalfW = with(density) { 46.dp.toPx() }
                    val badgeH = with(density) { 26.dp.toPx() }
                    val riseMaxPx = with(density) { 38.dp.toPx() }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .zIndex(5.5f)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        for (change in ev.changes) change.consume()
                                    }
                                }
                            },
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawThanosSnapOverlay(
                                elapsedSec = snapElapsedState.floatValue,
                                squareBounds = snapSquareBounds,
                                assemblyPlan = snapAssemblyPlan,
                                accent = snapAccent,
                                pool = snapSpherePool,
                            )
                        }
                        if (snapWordVisible) {
                            Box(
                                Modifier
                                    .offset {
                                        val elapsed = snapElapsedState.floatValue
                                        val wp = ((elapsed - THANOS_SNAP_MOMENT_SEC) / 0.95f).coerceIn(0f, 1f)
                                        val tip =
                                            computeThanosTipPosition(
                                                deckWidth = deckSize.width.toFloat().coerceAtLeast(1f),
                                                deckHeight = deckSize.height.toFloat().coerceAtLeast(1f),
                                                squareBounds = snapSquareBounds,
                                                density = density.density,
                                                elapsedSec = elapsed,
                                            )
                                        IntOffset(
                                            x = (tip.x - badgeHalfW).roundToInt().coerceIn(8, (deckSize.width - 120).coerceAtLeast(8)),
                                            y = (tip.y - badgeH - riseMaxPx * wp).roundToInt().coerceAtLeast(8),
                                        )
                                    }
                                    .clip(CircleShape)
                                    .background(Color(0xEE18140C))
                                    .border(1.2.dp, Color(0xFFFDE047), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                BasicText(
                                    stringResource(R.string.goose_snap_word),
                                    style =
                                        Display.copy(
                                            color = Color(0xFFFDE047),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                if (popover != DeckPopover.None) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .zIndex(4f)
                            .pointerInput(Unit) { detectTapGestures { popover = DeckPopover.None } },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = popover == DeckPopover.AgentPicker,
                    enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 540f), initialScale = 0.92f) + fadeIn(tween(150)),
                    exit = scaleOut(tween(120), targetScale = 0.94f) + fadeOut(tween(110)),
                    modifier = Modifier.align(Alignment.TopStart).padding(top = 42.dp, start = 8.dp).zIndex(5f),
                ) {
                    AgentPickerPopover(
                        tabs = hub.tabs,
                        active = active,
                        activeBin = active.bin,
                        styleStore = runtime.style,
                        is3d = is3d,
                        onSetEffort = { level -> hub.setEffort(level, active.bin) },
                        onSet3d = { want3d ->
                            if (want3d == LauncherStyle.mascot3d) {
                                popover = DeckPopover.None
                            } else if (want3d) {
                                enter3dWithKnock()
                            } else {
                                startThanosSnap()
                            }
                        },
                        onSelect = { bin ->
                            hub.selectTab(bin)
                            popover = DeckPopover.None
                        },
                        onNewSession = {
                            hub.newSession(active.bin)
                            popover = DeckPopover.None
                        },
                        onOpenTerminal = openTerminal,
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = popover == DeckPopover.LimitsSheet,
                    enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 540f), initialScale = 0.92f) + fadeIn(tween(150)),
                    exit = scaleOut(tween(120), targetScale = 0.94f) + fadeOut(tween(110)),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 42.dp, end = 8.dp).zIndex(5f),
                ) {
                    SessionInspectPopover(
                        active = active,
                        tabs = hub.tabs,
                        onSetEffort = { level -> hub.setEffort(level, active.bin) },
                        onCopySessionId = { id ->
                            clipboard.setText(AnnotatedString(id))
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            copiedToast = true
                        },
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = copiedToast,
                    enter = scaleIn(spring(dampingRatio = 0.8f, stiffness = 500f), initialScale = 0.86f) + fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).zIndex(6f),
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
                    val isSpeaking = speech.isSpeaking(selectedMsg.id)
                    TelegramMessageMenu(
                        message = selectedMsg,
                        isSpeaking = isSpeaking,
                        canSpeak = text.isNotEmpty() && speech.isAvailable,
                        onDismiss = { contextMessage = null },
                        onCopy = {
                            if (text.isNotEmpty()) {
                                clipboard.setText(AnnotatedString(text))
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                copiedToast = true
                            }
                            contextMessage = null
                        },
                        onToggleSpeak = {
                            if (isSpeaking) {
                                speech.stop()
                            } else if (text.isNotEmpty()) {
                                speech.speak(speakableText(text), selectedMsg.id)
                            }
                            contextMessage = null
                        },
                        onRetry = {
                            if (selectedMsg.role == Role.USER) {
                                if (text.isNotEmpty()) hub.sendPrompt(text, speakReplies = false, bin = active.bin)
                            } else {
                                active.chat.lastUserPrompt()?.let { prompt ->
                                    hub.sendPrompt(prompt, speakReplies = false, bin = active.bin)
                                }
                            }
                            contextMessage = null
                        },
                    )
                }
            }
        }
        }

        if (smartspaceOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(7f)
                    .pointerInput(Unit) { detectTapGestures { smartspaceOpen = false } },
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = smartspaceOpen,
            enter = scaleIn(spring(dampingRatio = 0.78f, stiffness = 500f), initialScale = 0.93f) + fadeIn(tween(150)),
            exit = scaleOut(tween(120), targetScale = 0.94f) + fadeOut(tween(110)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp, start = 4.dp, end = 4.dp).zIndex(8f),
        ) {
            SmartspaceProSheet(
                runtime = runtime,
                glance = glance,
                active = active,
                onDismiss = { smartspaceOpen = false },
            )
        }
    }
}

@Composable
private fun CompactGlanceRow(
    glance: GlanceStore,
    expanded: Boolean,
    onOpenSmartspace: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val item = glance.activeItem()
    val count = glance.items.size
    Row(
        Modifier
            .fillMaxWidth()
            .tactilePress(onTap = { glance.cycle() }, onLongPress = onOpenSmartspace, hapticOnTap = true)
            .padding(horizontal = 10.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedContent(
            targetState = item.headline to item.meta,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                (slideInVertically(tween(200)) { it / 2 } + fadeIn(tween(170))) togetherWith
                    (slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(120)))
            },
            label = "compactGlance",
        ) { (headline, meta) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (item.urgent) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.6f)),
                )
                BasicText(
                    headline,
                    Modifier.weight(1f, fill = false),
                    style = Mono.copy(color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!meta.isNullOrBlank()) {
                    BasicText(
                        meta,
                        style =
                            Mono.copy(
                                color = if (item.urgent) scheme.primary else scheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = if (item.urgent) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        item.tempLabel?.let { temp ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                WxVectorIcon(item.wx, scheme.primary)
                BasicText(
                    temp,
                    style = Display.copy(color = scheme.onSurface, fontSize = 11.sp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (count > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.5.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 0 until count.coerceAtMost(4)) {
                    Box(
                        Modifier
                            .size(if (i == glance.activeIndex) 4.5.dp else 3.dp)
                            .clip(CircleShape)
                            .background(if (i == glance.activeIndex) scheme.primary else scheme.outlineVariant),
                    )
                }
            }
        }
        Box(
            Modifier
                .clip(CircleShape)
                .background(if (expanded) scheme.primaryContainer else Color.Transparent)
                .tactilePress(onTap = onOpenSmartspace, hapticOnTap = true)
                .padding(horizontal = 4.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            ChevronDownGlyph(
                color = if (expanded) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                flipped = expanded,
            )
        }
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
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.12f),
        border = BorderStroke(1.dp, lerp(scheme.outlineVariant, scheme.primary, 0.42f)),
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
private fun FloatingDeckOverlay(
    tab: AgentTab,
    mode: AgentDeckMode,
    popover: DeckPopover,
    poked: Boolean,
    pokeCombo: Int,
    scrolledUnder: Boolean,
    is3d: Boolean,
    activeEgg: GooseEasterEgg?,
    eggSeq: Int,
    snapActive: Boolean,
    snapQuoteVisible: Boolean,
    snapElapsedProvider: () -> Float,
    snapAssemblyPlan: List<ThanosAssemblyPixel>,
    gazeX: Float,
    gazeY: Float,
    onGooseBoundsChanged: (LayoutCoordinates) -> Unit,
    onPoke: () -> Unit,
    onLongPressMascot: () -> Unit,
    onToggle3d: () -> Unit,
    onToggleAgentPicker: () -> Unit,
    onToggleLimits: () -> Unit,
    onToggleFull: () -> Unit,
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

    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(
            Modifier
                .align(Alignment.TopStart)
                .height(28.dp)
                .clip(CircleShape)
                .background(if (popover == DeckPopover.AgentPicker) scheme.primaryContainer else scheme.primaryContainer.copy(alpha = 0.34f))
                .border(1.dp, if (popover == DeckPopover.AgentPicker) scheme.primary.copy(alpha = 0.6f) else scheme.primary.copy(alpha = 0.28f), CircleShape)
                .tactilePress(onTap = onToggleAgentPicker, hapticOnTap = true)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(statusDot))
            BasicText(
                tab.label.uppercase(),
                style =
                    Display.copy(
                        color = if (popover == DeckPopover.AgentPicker) scheme.onPrimaryContainer else scheme.onSurface,
                        fontSize = 11.sp,
                    ),
                maxLines = 1,
                softWrap = false,
            )
            ChevronDownGlyph(
                color = if (popover == DeckPopover.AgentPicker) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                flipped = popover == DeckPopover.AgentPicker,
            )
        }

        CenterGooseCluster(
            tab = tab,
            poked = poked,
            pokeCombo = pokeCombo,
            scrolledUnder = scrolledUnder,
            is3d = is3d,
            activeEgg = activeEgg,
            eggSeq = eggSeq,
            snapActive = snapActive,
            snapQuoteVisible = snapQuoteVisible,
            snapElapsedProvider = snapElapsedProvider,
            snapAssemblyPlan = snapAssemblyPlan,
            gazeX = gazeX,
            gazeY = gazeY,
            onGooseBoundsChanged = onGooseBoundsChanged,
            onPoke = onPoke,
            onLongPress = onLongPressMascot,
            onToggle3d = onToggle3d,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        Row(
            Modifier.align(Alignment.TopEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val badgeText = AgentUsageTracker.formatCompactBadge(tab.usageState)
            val quotaPct = AgentUsageTracker.compactRingPercent(tab.usageState)
            val isRemaining = AgentUsageTracker.isRemainingQuota(tab.usageState)
            val ringColor =
                when {
                    popover == DeckPopover.LimitsSheet -> scheme.onPrimaryContainer
                    isRemaining && quotaPct != null && quotaPct <= 15 -> scheme.error
                    isRemaining && quotaPct != null && quotaPct <= 35 -> scheme.tertiary
                    !isRemaining && quotaPct != null && quotaPct >= 85 -> scheme.error
                    else -> scheme.primary
                }
            Row(
                Modifier
                    .height(28.dp)
                    .clip(CircleShape)
                    .background(if (popover == DeckPopover.LimitsSheet) scheme.primaryContainer else scheme.primaryContainer.copy(alpha = 0.32f))
                    .border(1.dp, if (popover == DeckPopover.LimitsSheet) scheme.primary.copy(alpha = 0.6f) else scheme.primary.copy(alpha = 0.26f), CircleShape)
                    .tactilePress(onTap = onToggleLimits, hapticOnTap = true)
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                UsageRingGlyph(
                    percent = quotaPct,
                    activeColor = ringColor,
                    trackColor = scheme.outlineVariant,
                )
                if (badgeText != null) {
                    BasicText(
                        badgeText,
                        style =
                            MonoCode.copy(
                                color = if (popover == DeckPopover.LimitsSheet) scheme.onPrimaryContainer else ringColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (mode == AgentDeckMode.Full) scheme.primaryContainer else scheme.primaryContainer.copy(alpha = 0.24f))
                    .border(1.dp, if (mode == AgentDeckMode.Full) scheme.primary.copy(alpha = 0.55f) else scheme.primary.copy(alpha = 0.22f), CircleShape)
                    .tactilePress(onTap = onToggleFull, hapticOnTap = true),
                contentAlignment = Alignment.Center,
            ) {
                ExpandGlyph(
                    full = mode == AgentDeckMode.Full,
                    color = if (mode == AgentDeckMode.Full) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CenterGooseCluster(
    tab: AgentTab,
    poked: Boolean,
    pokeCombo: Int,
    scrolledUnder: Boolean,
    is3d: Boolean,
    activeEgg: GooseEasterEgg?,
    eggSeq: Int,
    snapActive: Boolean,
    snapQuoteVisible: Boolean,
    snapElapsedProvider: () -> Float,
    snapAssemblyPlan: List<ThanosAssemblyPixel>,
    gazeX: Float,
    gazeY: Float,
    onGooseBoundsChanged: (LayoutCoordinates) -> Unit,
    onPoke: () -> Unit,
    onLongPress: () -> Unit,
    onToggle3d: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val gooseSize by animateDpAsState(
        targetValue =
            when {
                snapActive -> 78.dp
                activeEgg != null -> 156.dp
                poked && !is3d -> 108.dp
                scrolledUnder -> 60.dp
                tab.busy || tab.approvals.isNotEmpty() -> 82.dp
                else -> 78.dp
            },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "floatingGooseSize",
    )
    var transientBannerVisible by remember(tab.bin) { mutableStateOf(false) }
    LaunchedEffect(tab.bin, tab.gooseState, tab.totalTurns) {
        if (tab.gooseState == GooseState.Done || tab.gooseState == GooseState.Cancelled) {
            transientBannerVisible = true
            delay(2_400L)
            transientBannerVisible = false
        } else {
            transientBannerVisible = false
        }
    }
    val banner = resolveMascotBanner(tab, poked, pokeCombo, activeEgg, snapQuoteVisible, showTransient = transientBannerVisible)
    val mascotLabel = LauncherStyle.mascotName
    val bubbles = remember(eggSeq, activeEgg) { mutableStateListOf(0, 1, 2, 3, 4) }
    val activity = MascotActivityClassifier.classify(tab.gooseState, tab.lastAct)

    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            GooseKingMatrix(
                state = tab.gooseState,
                size = gooseSize,
                is3d = is3d,
                activeEgg = activeEgg,
                eggSeq = eggSeq,
                activity = activity,
                snapActive = snapActive,
                snapElapsedProvider = snapElapsedProvider,
                snapAssemblyPlan = snapAssemblyPlan,
                gazeX = gazeX,
                gazeY = gazeY,
                pokeCombo = pokeCombo,
                onPoke = onPoke,
                onLongPress = onLongPress,
                modifier = Modifier.onGloballyPositioned(onGooseBoundsChanged),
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

            if (is3d && !scrolledUnder && !snapActive) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 9.dp, y = (-6).dp)
                        .clip(CircleShape)
                        .background(scheme.primary)
                        .border(1.dp, Color(0xFF0B0C10), CircleShape)
                        .tactilePress(onTap = onToggle3d, hapticOnTap = true)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        stringResource(R.string.deck_mascot_3d),
                        style =
                            MonoCode.copy(
                                color = scheme.onPrimary,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                        maxLines = 1,
                    )
                }
            }

            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 9.dp)
                    .alpha(if (snapActive) 0.22f else 1f)
                    .widthIn(max = 152.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0B0C10))
                    .border(1.2.dp, scheme.primary.copy(alpha = 0.62f), CircleShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.size(4.5.dp).clip(CircleShape).background(scheme.primary))
                BasicText(
                    mascotLabel.uppercase(),
                    style =
                        Display.copy(
                            color = Color(0xFFF7F8FC),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
                    val bubbleBg =
                        when (currentBanner.tone) {
                            BannerTone.Active -> Color(0xEE101218)
                            BannerTone.Success -> Color(0xEE101417)
                            BannerTone.Error -> scheme.errorContainer.copy(alpha = 0.96f)
                            BannerTone.Attention -> scheme.primaryContainer.copy(alpha = 0.96f)
                            BannerTone.Poke -> Color(0xEE14151D)
                        }
                    val bubbleFg =
                        when (currentBanner.tone) {
                            BannerTone.Active -> Color(0xFFF5F6FA)
                            BannerTone.Success -> scheme.tertiary
                            BannerTone.Error -> scheme.onErrorContainer
                            BannerTone.Attention -> scheme.onPrimaryContainer
                            BannerTone.Poke -> Color(0xFFF5F6FA)
                        }
                    val bubbleBorder =
                        when (currentBanner.tone) {
                            BannerTone.Active -> scheme.primary.copy(alpha = 0.48f)
                            BannerTone.Attention -> scheme.primary.copy(alpha = 0.60f)
                            BannerTone.Error -> scheme.error.copy(alpha = 0.55f)
                            else -> scheme.primary.copy(alpha = 0.40f)
                        }
                    Row(
                        Modifier
                            .widthIn(max = 224.dp)
                            .clip(CircleShape)
                            .background(bubbleBg)
                            .border(1.dp, bubbleBorder, CircleShape)
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (currentBanner.tone == BannerTone.Active) {
                            BlinkingAccentDot(scheme.primary, dotSize = 5.5.dp)
                        }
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
    snapQuoteVisible: Boolean,
    showTransient: Boolean,
): MascotBannerState {
    if (snapQuoteVisible) {
        return MascotBannerState.Visible(
            stringResource(R.string.goose_snap_quote),
            BannerTone.Poke,
        )
    }
    if (activeEgg != null) {
        return MascotBannerState.Visible(
            "${activeEgg.emoji} ${stringResource(activeEgg.quoteRes)}",
            BannerTone.Poke,
        )
    }
    if (poked) {
        return MascotBannerState.Visible(
            stringResource(resolveGoosePokeQuoteRes(tab.gooseState, pokeCombo)),
            BannerTone.Poke,
        )
    }
    return when (tab.gooseState) {
        GooseState.Off, GooseState.Ready -> MascotBannerState.Hidden
        GooseState.Failed -> {
            val act = MascotActivityClassifier.classify(tab.gooseState, tab.lastAct)
            MascotBannerState.Visible("${act.emoji} ${stringResource(act.labelRes)}", BannerTone.Error)
        }
        GooseState.Done ->
            if (showTransient) {
                val act = MascotActivityClassifier.classify(tab.gooseState, tab.lastAct)
                MascotBannerState.Visible("${act.emoji} ${stringResource(act.labelRes)}", BannerTone.Success)
            } else {
                MascotBannerState.Hidden
            }
        GooseState.Cancelled ->
            if (showTransient) {
                val act = MascotActivityClassifier.classify(tab.gooseState, tab.lastAct)
                MascotBannerState.Visible("${act.emoji} ${stringResource(act.labelRes)}", BannerTone.Poke)
            } else {
                MascotBannerState.Hidden
            }
        GooseState.Ask, GooseState.Question -> {
            val act = MascotActivityClassifier.classify(tab.gooseState, tab.lastAct)
            MascotBannerState.Visible("${act.emoji} ${stringResource(act.labelRes)}", BannerTone.Attention)
        }
        else -> {
            val act = MascotActivityClassifier.classify(tab.gooseState, tab.lastAct)
            MascotBannerState.Visible("${act.emoji} ${stringResource(act.labelRes)}", BannerTone.Active)
        }
    }
}

@Composable
private fun AgentPickerPopover(
    tabs: List<AgentTab>,
    active: AgentTab,
    activeBin: String,
    styleStore: StyleStore,
    is3d: Boolean,
    onSetEffort: (String?) -> Unit,
    onSet3d: (Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onNewSession: () -> Unit,
    onOpenTerminal: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.width(256.dp),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, lerp(scheme.outlineVariant, scheme.primary, 0.34f)),
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (t in tabs) {
                val selected = t.bin == activeBin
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
                    stringResource(R.string.deck_open_terminal),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 12.5.sp),
                )
                TerminalGlyph(scheme.onSurfaceVariant)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.6f)))
            EffortPickerRow(
                active = active,
                onPick = onSetEffort,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Row(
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
            AccentSwatchRow(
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
private fun SessionInspectPopover(
    active: AgentTab,
    tabs: List<AgentTab>,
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
            Modifier.padding(14.dp),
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

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(
                    stringResource(R.string.deck_session_model),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                )
                BasicText(
                    active.model ?: stringResource(R.string.deck_session_auto),
                    style = Mono.copy(color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            EffortPickerRow(
                active = active,
                onPick = onSetEffort,
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val ctxPct = active.contextPercent
                val ctxDetail =
                    when {
                        ctxPct != null && active.contextUsedTokens != null && active.contextWindowTokens != null ->
                            "$ctxPct% · ${AgentUsageTracker.formatTokens(active.contextUsedTokens!!)}/${AgentUsageTracker.formatTokens(active.contextWindowTokens!!)}"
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

@Composable
private fun AgentTabFeed(
    tab: AgentTab,
    hub: AgentHub,
    listState: LazyListState,
    onOpenAgents: () -> Unit,
    hasInstalledAgent: Boolean,
    onSwipeDownShade: (() -> Unit)?,
    onMessageLongPress: (Message) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dotField = LocalDotField.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val chatState = tab.chat.state
    val surfaceState =
        when {
            !hasInstalledAgent -> DeckSurfaceState.NoAgents
            chatState.inputRequests.isNotEmpty() -> DeckSurfaceState.AwaitingInput
            tab.approvals.isNotEmpty() -> DeckSurfaceState.AwaitingApproval
            chatState.messages.isEmpty() && !tab.busy -> DeckSurfaceState.Empty(tab.bin)
            else -> DeckSurfaceState.Conversing(active = tab.busy)
        }

    val overscrollThresholdPx = with(density) { 56.dp.toPx() }
    val shadeConnection =
        remember(onSwipeDownShade, overscrollThresholdPx) {
            object : NestedScrollConnection {
                private var pullDownPx = 0f
                private var fired = false

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    val trigger = onSwipeDownShade ?: return Offset.Zero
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

    Box(Modifier.fillMaxSize().nestedScroll(shadeConnection)) {
        when (surfaceState) {
            DeckSurfaceState.NoAgents ->
                Box(
                    Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 122.dp, bottom = 14.dp),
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

            is DeckSurfaceState.Empty ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 122.dp, bottom = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CleanEmptyStage(
                        onQuickSend = { prompt ->
                            dotField?.trigger(0.5f, 0.55f)
                            hub.sendPrompt(prompt, speakReplies = false, bin = tab.bin)
                        },
                    )
                }

            is DeckSurfaceState.Conversing,
            DeckSurfaceState.AwaitingApproval,
            DeckSurfaceState.AwaitingInput,
            ->
                CleanConversation(
                    state = chatState,
                    listState = listState,
                    tabBusy = tab.busy,
                    hasPendingApprovalOrInput = tab.approvals.isNotEmpty() || chatState.inputRequests.isNotEmpty(),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 122.dp, bottom = 14.dp),
                    onRegenerate = {
                        tab.chat.lastUserPrompt()?.let { prompt ->
                            hub.sendPrompt(prompt, speakReplies = false, bin = tab.bin)
                        }
                    },
                    onDismissError = { tab.chat.onDismissError() },
                    onToolApproval = { toolCallId, approved ->
                        hub.approve(toolCallId, allow = approved, always = false, bin = tab.bin)
                    },
                    onToolDecision = { toolCallId, decision ->
                        hub.approve(
                            id = toolCallId,
                            allow = decision.approved,
                            always = decision.remember,
                            instead = decision.reason,
                            bin = tab.bin,
                        )
                    },
                    onInputResponse = { requestId, response ->
                        hub.answerQuestion(requestId, AgentChatProjection.extractAnswer(response), bin = tab.bin)
                    },
                    onMessageLongPress = onMessageLongPress,
                )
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
            style = MaterialTheme.typography.titleMedium,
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
                SuggestionChip(
                    onClick = { onQuickSend(prompt) },
                    label = { Text(prompt, style = MaterialTheme.typography.labelLarge) },
                    shape = CircleShape,
                    colors =
                        SuggestionChipDefaults.suggestionChipColors(
                            containerColor = scheme.surfaceContainerHigh,
                            labelColor = scheme.onSurface,
                        ),
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                )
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

@Composable
private fun CleanConversation(
    state: ChatState,
    listState: LazyListState,
    tabBusy: Boolean,
    hasPendingApprovalOrInput: Boolean,
    contentPadding: PaddingValues,
    onRegenerate: () -> Unit,
    onDismissError: () -> Unit,
    onToolApproval: (String, Boolean) -> Unit,
    onToolDecision: (String, ToolDecision) -> Unit,
    onInputResponse: (String, InputResponse) -> Unit,
    onMessageLongPress: (Message) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val stick = rememberStickToBottomState(listState)
    val lastMessage = state.messages.lastOrNull()
    val lastAssistantId = state.messages.lastOrNull { it.role == Role.ASSISTANT }?.id
    val needsTrailingTyping =
        tabBusy &&
            !hasPendingApprovalOrInput &&
            lastMessage?.role != Role.ASSISTANT
    val tailKey = (lastMessage?.id.orEmpty() to (lastMessage?.text?.length ?: 0)) to (state.messages.size to needsTrailingTyping)
    LaunchedEffect(tailKey, state.inputRequests.size, state.error, contentPadding) {
        if (stick.following) {
            val lastIdx = listState.layoutInfo.totalItemsCount - 1
            if (lastIdx >= 0) listState.scrollToItem(lastIdx)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.nestedScroll(stick.connection),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (msg in state.messages) {
            if (msg.role == Role.USER) {
                item(key = "u-${msg.id}", contentType = "user") {
                    DeckUserBubble(
                        message = msg,
                        onLongPress = { onMessageLongPress(msg) },
                    )
                }
            } else {
                val slot =
                    resolveAssistantSlot(
                        msg = msg,
                        isLastAssistant = msg.id == lastAssistantId,
                        tabBusy = tabBusy,
                        hasPendingApprovalOrInput = hasPendingApprovalOrInput,
                    )
                if (slot != AssistantSlotKind.Hidden) {
                    item(key = "a-${msg.id}", contentType = "assistant") {
                        DeckAssistantBubble(
                            message = msg,
                            typingOnly = slot == AssistantSlotKind.Typing,
                            showTypingWhenEmpty = tabBusy && msg.id == lastAssistantId && !hasPendingApprovalOrInput,
                            onToolApproval = onToolApproval,
                            onToolDecision = onToolDecision,
                            onLongPress = {
                                if (msg.text.isNotBlank()) onMessageLongPress(msg)
                            },
                        )
                    }
                }
            }
        }

        if (needsTrailingTyping) {
            item(key = "a-typing-pending", contentType = "assistant") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 5.dp),
                        color = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.16f),
                        border = BorderStroke(1.dp, lerp(scheme.outlineVariant, scheme.primary, 0.34f)),
                    ) {
                        AgentTypingMatrix(Modifier.padding(horizontal = 11.dp, vertical = 9.dp))
                    }
                }
            }
        }

        items(
            items = state.inputRequests,
            key = { "req-${it.id}" },
            contentType = { "input-request" },
        ) { req ->
            InputRequestCard(
                request = req,
                onRespond = { response -> onInputResponse(req.id, response) },
            )
        }

        state.error?.let { err ->
            item(key = "chat-error", contentType = "error") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = scheme.errorContainer,
                    contentColor = scheme.onErrorContainer,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BasicText(
                            err,
                            style = Mono.copy(color = scheme.onErrorContainer, fontSize = 13.sp),
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = onDismissError) {
                                Text(stringResource(R.string.deck_error_dismiss), color = scheme.onErrorContainer)
                            }
                            TextButton(onClick = onRegenerate) {
                                Text(stringResource(R.string.deck_action_retry), color = scheme.onErrorContainer)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelegramMessageMenu(
    message: Message,
    isSpeaking: Boolean,
    canSpeak: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onToggleSpeak: () -> Unit,
    onRetry: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isUser = message.role == Role.USER
    val preview = message.text.trim()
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
                        val userFill = lerp(scheme.primaryContainer, scheme.primary, 0.22f)
                        val userFg = if (userFill.luminance() > 0.45f) Color(0xFF111216) else Color(0xFFF6F7FA)
                        val assistantFill = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.16f)
                        Surface(
                            shape =
                                RoundedCornerShape(
                                    topStart = 20.dp,
                                    topEnd = 20.dp,
                                    bottomStart = if (isUser) 20.dp else 6.dp,
                                    bottomEnd = if (isUser) 6.dp else 20.dp,
                                ),
                            color = if (isUser) userFill else assistantFill,
                            border = BorderStroke(1.dp, if (isUser) scheme.primary.copy(alpha = 0.48f) else lerp(scheme.outlineVariant, scheme.primary, 0.36f)),
                            shadowElevation = 14.dp,
                        ) {
                            BasicText(
                                preview,
                                Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                                style =
                                    Mono.copy(
                                        color = if (isUser) userFg else scheme.onSurface,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp,
                                    ),
                                maxLines = 6,
                                overflow = TextOverflow.Ellipsis,
                            )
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
                                    label = stringResource(R.string.deck_action_copy),
                                    onClick = onCopy,
                                    icon = { CopyActionGlyph(scheme.onSurface) },
                                )
                            }
                            if (canSpeak) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(0.5.dp).background(scheme.outlineVariant.copy(alpha = 0.6f)))
                                ContextMenuRow(
                                    label = stringResource(if (isSpeaking) R.string.deck_action_stop_speak else R.string.deck_action_speak),
                                    accent = isSpeaking,
                                    onClick = onToggleSpeak,
                                    icon = { SpeakActionGlyph(if (isSpeaking) scheme.primary else scheme.onSurface) },
                                )
                            }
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

private fun Modifier.bubbleLongPress(
    key: Any,
    onLongPress: () -> Unit,
): Modifier =
    pointerInput(key) {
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
                onLongPress()
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                }
            }
        }
    }

@Composable
private fun DeckUserBubble(
    message: Message,
    onLongPress: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = lerp(scheme.primaryContainer, scheme.primary, 0.22f)
    val contentColor = if (fill.luminance() > 0.45f) Color(0xFF111216) else Color(0xFFF6F7FA)
    val files = remember(message.parts) { message.parts.filterIsInstance<FilePart>() }
    val text = message.text.trim()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(
            Modifier.widthIn(max = 300.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (file in files) {
                FileAttachment(file)
            }
            if (text.isNotEmpty()) {
                Surface(
                    modifier = Modifier.bubbleLongPress(message.id, onLongPress),
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 5.dp),
                    color = fill,
                    contentColor = contentColor,
                    border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.45f)),
                ) {
                    BasicText(
                        text = text,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = Mono.copy(color = contentColor, fontSize = 14.5.sp, lineHeight = 20.sp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DeckAssistantBubble(
    message: Message,
    typingOnly: Boolean,
    showTypingWhenEmpty: Boolean = false,
    onToolApproval: (String, Boolean) -> Unit,
    onToolDecision: (String, ToolDecision) -> Unit,
    onLongPress: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val sources = remember(message.parts) { message.parts.filterIsInstance<SourcePart>() }
    val textParts =
        remember(message.parts) {
            message.parts.filterIsInstance<TextPart>().filter { it.text.isNotBlank() }
        }
    val fileParts = remember(message.parts) { message.parts.filterIsInstance<FilePart>() }
    val allTools = remember(message.parts) { message.parts.filterIsInstance<ToolPart>() }
    val approvalParts =
        remember(allTools) {
            allTools.filter { it.state == ToolState.APPROVAL_REQUESTED }
        }
    val hiddenTools =
        remember(allTools) {
            allTools.filter { it.state != ToolState.APPROVAL_REQUESTED }
        }
    val bubbleFill = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.16f)
    val bubbleBorder = lerp(scheme.outlineVariant, scheme.primary, 0.34f)
    val bubbleShape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 5.dp)
    val showTyping = (typingOnly || showTypingWhenEmpty) && textParts.isEmpty() && fileParts.isEmpty()

    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (hiddenTools.isNotEmpty()) {
            ToolActivityDisclosure(
                messageId = message.id,
                tools = hiddenTools,
                running = showTypingWhenEmpty && hiddenTools.any { it.state == ToolState.INPUT_AVAILABLE || it.state == ToolState.INPUT_STREAMING },
            )
        }
        if (showTyping) {
            Surface(
                modifier =
                    Modifier
                        .widthIn(max = 324.dp)
                        .animateContentSize(animationSpec = spring(dampingRatio = 0.80f, stiffness = 420f)),
                shape = bubbleShape,
                color = bubbleFill,
                contentColor = scheme.onSurface,
                border = BorderStroke(1.dp, bubbleBorder),
            ) {
                AgentTypingMatrix(Modifier.padding(horizontal = 11.dp, vertical = 9.dp))
            }
        } else {
            for (file in fileParts) {
                FileAttachment(file)
            }
            for (part in textParts) {
                Surface(
                    modifier =
                        Modifier
                            .widthIn(max = 324.dp)
                            .animateContentSize(animationSpec = spring(dampingRatio = 0.80f, stiffness = 420f))
                            .bubbleLongPress("${message.id}-${part.id}", onLongPress),
                    shape = bubbleShape,
                    color = bubbleFill,
                    contentColor = scheme.onSurface,
                    border = BorderStroke(1.dp, bubbleBorder),
                ) {
                    DisableSelection {
                        Box(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                            MarkdownContent(
                                markdown = part.text,
                                citations = sources,
                                streaming = part.isStreaming,
                            )
                        }
                    }
                }
            }
        }
        for (part in approvalParts) {
            ToolCall(
                part = part,
                onApproval = { ok -> onToolApproval(part.id, ok) },
                onDecision = { dec -> onToolDecision(part.id, dec) },
            )
        }
    }
}

@Composable
private fun ToolActivityDisclosure(
    messageId: String,
    tools: List<ToolPart>,
    running: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember(messageId) { mutableStateOf(false) }
    var showAll by remember(messageId) { mutableStateOf(false) }
    val countLabel =
        if (tools.size == 1) {
            stringResource(R.string.deck_tools_step_one, 1)
        } else {
            stringResource(R.string.deck_tools_steps, tools.size)
        }
    val headerText =
        if (running) {
            "${stringResource(R.string.deck_tools_working)} · $countLabel"
        } else {
            "${stringResource(R.string.mascot_act_done)} · $countLabel"
        }

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            Modifier
                .clip(CircleShape)
                .background(lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, if (running) 0.22f else 0.10f))
                .border(1.dp, lerp(scheme.outlineVariant, scheme.primary, if (running) 0.50f else 0.28f), CircleShape)
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (running) {
                BlinkingAccentDot(scheme.primary, dotSize = 5.5.dp)
            } else {
                Box(Modifier.size(5.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.8f)))
            }
            BasicText(
                headerText,
                style =
                    Mono.copy(
                        color = if (running) scheme.onSurface else scheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                maxLines = 1,
            )
            ChevronDownGlyph(color = scheme.onSurfaceVariant, flipped = expanded)
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(dampingRatio = 0.84f, stiffness = 420f)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(110)),
        ) {
            val shown = if (showAll || tools.size <= 4) tools else tools.take(4)
            val hiddenCount = tools.size - shown.size
            Row(
                Modifier.padding(start = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    Modifier
                        .width(1.5.dp)
                        .height((shown.size * 24 + if (hiddenCount > 0) 22 else 0).dp)
                        .background(scheme.primary.copy(alpha = 0.35f)),
                )
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (tool in shown) {
                        val icon = toolEmojiFor(tool.name)
                        val title = tool.title?.takeIf { it.isNotBlank() } ?: tool.name
                        val loc = tool.location?.substringAfterLast('/')
                        val line = if (!loc.isNullOrBlank() && !title.contains(loc)) "$icon $title · $loc" else "$icon $title"
                        BasicText(
                            line,
                            style =
                                Mono.copy(
                                    color = if (tool.state == ToolState.OUTPUT_ERROR) scheme.error else scheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (hiddenCount > 0) {
                        BasicText(
                            stringResource(R.string.deck_tools_more, hiddenCount),
                            Modifier.clickable { showAll = true },
                            style =
                                MonoCode.copy(
                                    color = scheme.primary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                        )
                    }
                }
            }
        }
    }
}

private fun toolEmojiFor(name: String): String =
    when (name.lowercase(Locale.ROOT)) {
        "searchweb", "web" -> "🌐"
        "read", "search" -> "🔎"
        "edit", "write" -> "💻"
        "run" -> "⚡"
        "plan" -> "🗺️"
        "subtask" -> "🤖"
        else -> "🔧"
    }

@Composable
private fun AgentTypingMatrix(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val infinite = rememberInfiniteTransition(label = "typingDotMatrix")
    val phase =
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing)),
            label = "typingDotPhase",
        )
    Canvas(modifier.size(width = 28.dp, height = 14.dp)) {
        val cols = 5
        val rows = 3
        val stepX = size.width / cols
        val stepY = size.height / rows
        val baseR = minOf(stepX, stepY) * 0.28f
        val p = phase.value
        val accent = scheme.primary
        val dotColor = scheme.onSurface
        for (r in 0 until rows) {
            val cy = stepY * (r + 0.5f)
            for (c in 0 until cols) {
                val wave = ((sin((p - c * 0.68f - r * 0.48f).toDouble()).toFloat() + 1f) * 0.5f)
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
private fun ChevronDownGlyph(
    color: Color,
    flipped: Boolean,
) {
    Canvas(Modifier.size(10.dp)) {
        val u = size.width / 10f
        val s = 1.6f * u
        if (flipped) {
            drawLine(color, Offset(2f * u, 6.5f * u), Offset(5f * u, 3.5f * u), s, StrokeCap.Round)
            drawLine(color, Offset(5f * u, 3.5f * u), Offset(8f * u, 6.5f * u), s, StrokeCap.Round)
        } else {
            drawLine(color, Offset(2f * u, 3.5f * u), Offset(5f * u, 6.5f * u), s, StrokeCap.Round)
            drawLine(color, Offset(5f * u, 6.5f * u), Offset(8f * u, 3.5f * u), s, StrokeCap.Round)
        }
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
