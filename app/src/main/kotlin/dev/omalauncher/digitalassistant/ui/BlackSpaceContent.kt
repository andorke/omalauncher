package dev.omalauncher.digitalassistant.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.AssistantToolStepSummary
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.NothingSurface
import dev.omalauncher.ui.NothingSurfaceColors
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.home.AgentTypingMatrix
import dev.omalauncher.ui.home.ChevronDownGlyph
import dev.omalauncher.ui.home.DeckBubbleShape
import dev.omalauncher.ui.home.DeckWorkflowStepperCard
import dev.omalauncher.ui.home.PromptQueueStrip
import dev.omalauncher.ui.home.formatWorkDuration
import dev.omalauncher.ui.home.openui.DeckOpenUiBubble
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.DeckFeedItem
import dev.omalauncher.ui.home.DeckFeedProjector
import dev.omalauncher.ui.home.DeckImagePeekCarousel
import dev.omalauncher.ui.home.DeckModelPicker
import dev.omalauncher.ui.home.DeckRenderBlock
import dev.omalauncher.ui.home.resolveDeckImageFile
import dev.omalauncher.ui.home.openui.LocalOpenUiReducedMotion
import dev.omalauncher.voice.OpenUiBlockKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

private val AssistantCardFill = Color(0xFF19191C)
private val AssistantHeaderPillFill = Color(0xFF232428)
private val AssistantPromptFill = Color(0xFF1E1F23)
private val AssistantUserBubbleFill = Color(0xFF2B2C31)
private val AssistantUserBubbleFg = Color(0xFFF6F7FA)
private val AssistantBorder = Color(0x24FFFFFF)
private val AssistantBorderStrong = Color(0x3DFFFFFF)
private val AssistantOkColor = Color(0xFF7CE38B)
private val AssistantErrColor = Color(0xFFE85D5D)
private val AssistantGoldColor = Color(0xFFFFD04A)
private val AssistantMutedColor = Color(0x88FFFFFF)
private val AssistantSecondaryColor = Color(0xC2FFFFFF)

class TextInputFocusSync {
    private val laidOutText = MutableStateFlow<String?>(null)

    fun onTextLaidOut(text: String) {
        laidOutText.value = text
    }

    suspend fun awaitLayoutFor(text: String) {
        if (laidOutText.value == text) return
        laidOutText.filter { it == text }.first()
    }
}

class DictationFieldTapGate {
    var activeTurn: Boolean = false
    var dictationActive: Boolean = false

    fun onFieldDown(onTakeFromDictation: () -> Unit): Boolean {
        if (activeTurn) return true
        if (dictationActive) {
            onTakeFromDictation()
        }
        return false
    }
}

@Composable
internal fun AssistantBlackSpaceTheme(content: @Composable () -> Unit) {
    val signal = Palette.accent.takeIf { it.luminance() > 0.42f && it != Color.White } ?: Color(0xFFC5B5FF)
    val scheme = remember(signal) {
        darkColorScheme(
            primary = signal,
            onPrimary = Color(0xFF0A0B0F),
            primaryContainer = AssistantUserBubbleFill,
            onPrimaryContainer = AssistantUserBubbleFg,
            secondary = AssistantGoldColor,
            onSecondary = Color(0xFF0A0B0F),
            tertiary = AssistantOkColor,
            onTertiary = Color(0xFF0A0B0F),
            background = Color.Black,
            onBackground = AssistantUserBubbleFg,
            surface = Color(0xFF18181D),
            onSurface = AssistantUserBubbleFg,
            onSurfaceVariant = Color(0xFF9EA6B8),
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF14161B),
            surfaceContainer = AssistantCardFill,
            surfaceContainerHigh = AssistantHeaderPillFill,
            surfaceContainerHighest = AssistantUserBubbleFill,
            outline = AssistantBorderStrong,
            outlineVariant = AssistantBorder,
            error = AssistantErrColor,
            onError = Color.White,
            errorContainer = Color(0xFF2B1416),
            onErrorContainer = Color(0xFFFFC7C7),
        )
    }
    val surfaces = remember(signal) {
        NothingSurfaceColors(
            backdrop = Color.Black,
            deckFill = Color(0xFF111113),
            cardFill = AssistantCardFill,
            headerPillFill = AssistantHeaderPillFill,
            promptBarFill = AssistantPromptFill,
            folderFill = Color(0xFF17181B),
            menuFill = Color(0xFF191A1E),
            drawerBg = Color.Black,
            userBubbleFill = AssistantUserBubbleFill,
            userBubbleFg = AssistantUserBubbleFg,
            border = AssistantBorder,
            borderStrong = AssistantBorderStrong,
            signal = signal,
            onSignal = Color(0xFF0A0B0F),
            dotTint = Color(0xFFD0D0D6),
            dotBg = Color.Black,
            isLight = false,
            surface = NothingSurface.Oled,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalLayoutDirection provides if (LocalResources.current.getBoolean(R.bool.rtl)) LayoutDirection.Rtl else LayoutDirection.Ltr,
            LocalNothingSurfaceColors provides surfaces,
            LocalOpenUiReducedMotion provides LocalReduceMotion.current,
        ) {
            content()
        }
    }
}

@Composable
internal fun GooseIdentityBadge(
    state: AssistantOverlayState,
    compactIme: Boolean,
    onOpenFullDeck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dotColor by animateColorAsState(
        targetValue = statusDotColorFor(state),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "badgeDotColor",
    )
    val pulseDot = state.mode == PresentationMode.Listening ||
        state.mode == PresentationMode.Working ||
        state.mode == PresentationMode.Speaking ||
        state.mode == PresentationMode.Approval
    val subStatus = badgeSubStatusFor(state)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 520f),
        label = "badgePressScale",
    )
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clickable(interactionSource = interaction, indication = null, onClick = onOpenFullDeck),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(dotColor, sizeDp = 5.5f, pulsing = pulseDot)
            BasicText(
                text = dev.omalauncher.ui.LauncherStyle.mascotName,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
                style = MonoCode.copy(
                    fontWeight = FontWeight.Bold,
                    color = Color(0xE8FFFFFF),
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compactIme && subStatus.isNotEmpty()) {
            AnimatedContent(
                targetState = subStatus,
                transitionSpec = {
                    (fadeIn(tween(170)) + slideInVertically(tween(180)) { it / 2 }) togetherWith
                        (fadeOut(tween(120)) + slideOutVertically(tween(140)) { -it / 2 })
                },
                label = "badgeSubStatus",
            ) { label ->
                BasicText(
                    text = label,
                    style = MonoCode.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xB3FFFFFF),
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 10.5.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SidePocketContent(
    state: AssistantOverlayState,
    onTapOpen: () -> Unit,
    onStop: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    AssistantBlackSpaceTheme {
        val isRight = state.dock == DockEdge.Right
        val align = if (isRight) Alignment.End else Alignment.Start
        val textAlign = if (isRight) TextAlign.End else TextAlign.Start
        val dotColor = statusDotColorFor(state)
        val isWorking = state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true
        val liveSummary = when {
            state.content.approval != null -> state.content.approval.title
            state.content.deviceControlBanner?.active == true -> state.content.deviceControlBanner.stepLabel
            state.content.activeToolStep != null -> state.content.activeToolStep.summary
            state.content.liveTranscript.isNotBlank() -> state.content.liveTranscript
            state.content.body.isNotBlank() -> state.content.body
            state.content.headline.isNotBlank() -> state.content.headline
            else -> ""
        }

        Column(
            modifier = modifier
                .fillMaxWidth()
                .animateContentSize(spring(dampingRatio = 0.80f, stiffness = 440f))
                .clickable(onClick = onTapOpen)
                .padding(horizontal = 4.dp, vertical = 3.dp),
            horizontalAlignment = align,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isRight && isWorking) {
                    AgentTypingMatrix()
                } else if (!isRight) {
                    StatusDot(dotColor, pulsing = state.mode != PresentationMode.Idle)
                }
                BasicText(
                    text = if (state.content.approval != null) {
                        stringResource(R.string.digital_assistant_petr_name)
                    } else {
                        statusTextFor(state)
                    },
                    style = MonoCode.copy(
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (state.content.approval != null) Color.White else dotColor,
                        textAlign = textAlign,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isRight && isWorking) {
                    AgentTypingMatrix()
                } else if (isRight) {
                    StatusDot(dotColor, pulsing = state.mode != PresentationMode.Idle)
                }
            }
            if (liveSummary.isNotBlank()) {
                AnimatedContent(
                    targetState = liveSummary,
                    transitionSpec = {
                        (fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 3 }) togetherWith
                            fadeOut(tween(110))
                    },
                    label = "sidePocketSummary",
                ) { text ->
                    BasicText(
                        text = text,
                        style = TextStyle(
                            fontSize = 11.sp,
                            lineHeight = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xEBFFFFFF),
                            textAlign = textAlign,
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp, align),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (state.content.approval != null) {
                    ActionPillButton(
                        label = stringResource(R.string.deck_allow),
                        tone = PillTone.Allow,
                        onClick = { onApprove(true, false) },
                    )
                    ActionPillButton(
                        label = stringResource(R.string.deck_deny),
                        tone = PillTone.Deny,
                        onClick = { onApprove(false, false) },
                    )
                } else if (isWorking) {
                    ActionPillButton(
                        label = stringResource(R.string.deck_stop),
                        tone = PillTone.Deny,
                        onClick = onStop,
                    )
                    ActionPillButton(
                        label = stringResource(R.string.digital_assistant_open_chat),
                        tone = PillTone.Neutral,
                        onClick = onTapOpen,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BottomBlackSpaceContent(
    runtime: Runtime,
    onOpenFullDeck: () -> Unit,
    onImpulse: (String?, Boolean) -> Unit,
    state: AssistantOverlayState,
    compactIme: Boolean,
    onInputChanged: (String) -> Unit,
    onSubmitInput: (String) -> Unit,
    onRequestInput: (Boolean) -> Unit,
    onTakeFieldFromDictation: () -> Unit,
    onStartListening: () -> Unit,
    onStop: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    onChoiceSelected: (String) -> Unit,
    onSendQueuedNow: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onResumeQueue: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AssistantBlackSpaceTheme {
        val focusRequester = remember { FocusRequester() }
        val focusSync = remember { TextInputFocusSync() }
        val tapGate = remember { DictationFieldTapGate() }
        val scrollState = rememberScrollState()
        val currentTake by rememberUpdatedState(onTakeFieldFromDictation)
        var planExpanded by remember { mutableStateOf(false) }
        var toolExpanded by remember { mutableStateOf(false) }

        val isBusy = state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true
        val isListening = state.mode == PresentationMode.Listening
        tapGate.activeTurn = isBusy
        tapGate.dictationActive = isListening

        LaunchedEffect(state.inputRequested, state.inputText) {
            if (state.inputRequested) {
                focusSync.awaitLayoutFor(state.inputText)
                runCatching { focusRequester.requestFocus() }
            }
        }

        val tab = runtime.agentHub.activeTab
        val chat = tab?.chat
        val message = chat?.state?.messages?.lastOrNull()
        val projector = remember(tab) { DeckFeedProjector() }
        val items = remember(message, tab?.activeCwd, tab?.busy) {
            if (tab == null) emptyList() else projector.compactResult(message, tab.activeCwd, tab.busy)
        }
        val card = items.filterIsInstance<DeckFeedItem.OpenUiCard>().lastOrNull()
        val blocks = items.filterIsInstance<DeckFeedItem.AssistantBubble>().flatMap { it.renderBlocks }
        val pictures = blocks.filterIsInstance<DeckRenderBlock.Images>().flatMap { it.items }
        val answer = blocks.filterIsInstance<DeckRenderBlock.Markdown>().joinToString("\n") { it.text }
            .ifBlank { if (card == null && pictures.isEmpty()) state.content.body else "" }
        val reduced = LocalReduceMotion.current
        val resultKey = message?.let { "${tab?.bin}:${chat?.epoch}:${card?.key ?: it.id}" }
        val ready = card != null || pictures.isNotEmpty() || answer.isNotBlank()
        val reveal = remember(resultKey) { Animatable(if (reduced || card == null && pictures.isEmpty()) 1f else 0f) }
        LaunchedEffect(resultKey, ready, reduced) {
            if (!ready) return@LaunchedEffect
            if (reduced) reveal.snapTo(1f)
            else {
                onImpulse(resultKey, false)
                if (reveal.value == 1f) return@LaunchedEffect
                reveal.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
            }
        }
        LaunchedEffect(message?.id, card?.key, state.content.approval?.id) {
            scrollState.scrollTo(0)
            planExpanded = false
            toolExpanded = false
        }

        Column(
            modifier = modifier
                .fillMaxWidth()
                .animateContentSize(spring(dampingRatio = 0.80f, stiffness = 420f)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!compactIme) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (tab != null && !state.content.agentUnavailable) DeckModelPicker(runtime.agentHub, tab)
                    Spacer(Modifier.weight(1f))
                    val openLabel = stringResource(R.string.digital_assistant_open_chat)
                    Canvas(
                        Modifier.size(32.dp).clip(CircleShape).background(AssistantHeaderPillFill)
                            .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpenFullDeck)
                            .padding(8.dp),
                    ) {
                        val u = size.width / 16f
                        fun line(x: Float, y: Float, a: Float, b: Float) =
                            drawLine(AssistantUserBubbleFg, Offset(x * u, y * u), Offset(a * u, b * u), 1.4f * u, StrokeCap.Round)
                        line(1f, 7f, 8f, 1.5f)
                        line(8f, 1.5f, 15f, 7f)
                        line(3f, 6f, 3f, 14f)
                        line(13f, 6f, 13f, 14f)
                        line(3f, 14f, 13f, 14f)
                        line(8f, 14f, 8f, 10.5f)
                    }
                }
                val hasActiveSurface = ready ||
                    state.content.agentUnavailable ||
                    state.content.approval != null ||
                    state.agentThinking ||
                    state.content.planSteps.isNotEmpty() ||
                    state.content.activeToolStep != null ||
                    state.content.spokenWords.isNotEmpty() ||
                    state.content.liveTranscript.isNotBlank() ||
                    state.content.body.isNotBlank() ||
                    state.content.micDenied

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 24.dp)
                        .clipToBounds()
                        .verticalFadeMask(fadePx = 16f)
                        .verticalScroll(scrollState)
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!hasActiveSurface) {
                        CompactEmptyStage(onQuickSend = onSubmitInput)
                    } else {

                        if (state.content.agentUnavailable) {
                            AssistantBubbleSurface {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    BasicText(
                                        text = stringResource(R.string.digital_assistant_no_agent),
                                        style = TextStyle(fontSize = 11.5.sp, lineHeight = 15.5.sp, color = Color.White),
                                    )
                                    ActionPillButton(
                                        label = stringResource(R.string.digital_assistant_open_agents),
                                        tone = PillTone.Accent,
                                        onClick = onOpenSettings,
                                    )
                                }
                            }
                        } else if (state.content.approval != null) {
                            val approval = state.content.approval
                            ApprovalBubbleCard(
                                title = approval.title,
                                detail = approval.detail,
                                allowAlways = approval.allowAlways,
                                onApprove = onApprove,
                            )
                        } else {
                            if (state.agentThinking) {
                                CompactThinkingPill()
                            }
                            if (state.content.planSteps.isNotEmpty()) {
                                DeckWorkflowStepperCard(
                                    steps = state.content.planSteps,
                                    running = state.content.planRunning,
                                    expanded = planExpanded,
                                    onToggle = { planExpanded = !planExpanded },
                                )
                            }
                            state.content.activeToolStep?.let { step ->
                                CompactToolStepCard(
                                    step = step,
                                    open = toolExpanded,
                                    onToggle = { toolExpanded = !toolExpanded },
                                )
                            }
                            if (ready && tab != null && message != null) {
                                Column(
                                    Modifier.fillMaxWidth().graphicsLayer {
                                        val progress = reveal.value
                                        translationY = (1f - progress) * 10.dp.toPx()
                                        alpha = 0.6f + 0.4f * progress
                                    },
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    if (pictures.isNotEmpty()) {
                                        DeckImagePeekCarousel(
                                            items = pictures,
                                            resolveLocalFile = { resolveDeckImageFile(runtime, it, tab.activeCwd) },
                                            onOpenGallery = { _, _ -> onOpenFullDeck() },
                                        )
                                    }
                                    if (card != null) {
                                        val key = OpenUiBlockKey(card.message.id, card.blockIndex)
                                        val interaction = tab.chat.interaction(key)
                                        androidx.compose.runtime.key(tab.chat, key) {
                                            DeckOpenUiBubble(
                                                blockKey = key,
                                                interaction = interaction,
                                                source = card.source,
                                                isStreaming = card.isStreaming,
                                                savedStateJson = interaction.snapshot,
                                                collapsedSummary = tab.chat.openUiCollapsed[key],
                                                approvalMode = runtime.agentHub.approvalMode,
                                                bubbleShape = DeckBubbleShape.shape(false, false, false),
                                                bubbleFill = AssistantCardFill,
                                                bubbleBorder = AssistantBorder,
                                                onSaveState = { json ->
                                                    if (interaction.snapshot != json && !reduced) onImpulse(resultKey, true)
                                                    interaction.save(json)
                                                },
                                                onCollapse = { tab.chat.collapseOpenUi(key, it) },
                                                onExpand = { tab.chat.expandOpenUi(key) },
                                                onContinueConversation = { sub ->
                                                    if (runtime.agentHub.activeTab === tab && interaction.valid) {
                                                        val sent = runtime.agentHub.sendPrompt(
                                                            sub.agentPrompt.ifBlank { sub.displayText },
                                                            bin = tab.bin,
                                                            displayText = sub.displayText,
                                                        )
                                                        if (!sent) onOpenSettings()
                                                    }
                                                },
                                                onRunPhone = { command, args ->
                                                    runtime.agentHub.activeTab === tab && interaction.valid &&
                                                        runtime.phoneBridge.runOpenUiCommand(command, args) is dev.omalauncher.linux.PhoneBridge.Answer.Ok
                                                },
                                                modifier = Modifier.fillMaxWidth().clipToBounds(),
                                            )
                                        }
                                    }
                                }
                            }
                            if (state.content.spokenWords.isNotEmpty()) {
                                AssistantBubbleSurface {
                                    KaraokeSubtitleLine(
                                        words = state.content.spokenWords,
                                        activeIndex = state.content.activeWordIndex,
                                        accent = Palette.accent,
                                    )
                                }
                            } else if (state.content.liveTranscript.isNotBlank()) {
                                BasicText(
                                    text = state.content.liveTranscript,
                                    style = TextStyle(
                                        fontSize = 12.5.sp,
                                        lineHeight = 16.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xF2FFFFFF),
                                    ),
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else if (answer.isNotBlank()) {
                                if (card != null || pictures.isNotEmpty()) {
                                    val summary = remember(answer) {
                                        answer.lineSequence().map { it.trim().trimStart('#').trim().replace("**", "") }
                                            .firstOrNull { it.isNotBlank() }.orEmpty()
                                    }
                                    BasicText(
                                        text = summary,
                                        modifier = Modifier.clickable(onClick = onOpenFullDeck).padding(vertical = 3.dp),
                                        style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, color = AssistantUserBubbleFg, fontWeight = FontWeight.Medium),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                } else {
                                    dev.ai.elements.ui.markdown.MarkdownContent(
                                        markdown = answer,
                                        citations = emptyList(),
                                        streaming = tab?.busy == true,
                                    )
                                }
                            } else if (state.content.micDenied) {
                                AssistantBubbleSurface {
                                    BasicText(
                                        text = stringResource(R.string.digital_assistant_mic_denied),
                                        style = TextStyle(
                                            fontSize = 11.5.sp,
                                            lineHeight = 15.5.sp,
                                            color = AssistantSecondaryColor,
                                        ),
                                    )
                                }
                            }

                            if (state.content.choices.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    state.content.choices.forEach { choice ->
                                        ActionPillButton(
                                            label = choice.label,
                                            tone = if (choice.primary) PillTone.Accent else PillTone.Neutral,
                                            onClick = { onChoiceSelected(choice.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.content.queuedPrompts.isNotEmpty()) {
                    PromptQueueStrip(
                        items = state.content.queuedPrompts,
                        paused = state.content.queuePaused,
                        onRemove = onRemoveQueued,
                        onEdit = {},
                        onSendNow = onSendQueuedNow,
                        onResume = onResumeQueue,
                    )
                }
            }

            CompactPromptComposerRow(
                inputText = state.inputText,
                inputRequested = state.inputRequested,
                listening = isListening,
                busy = isBusy,
                voiceAmplitude = state.voiceAmplitude,
                focusRequester = focusRequester,
                focusSync = focusSync,
                tapGate = tapGate,
                onInputChanged = onInputChanged,
                onSubmit = {
                    val trimmed = state.inputText.trim()
                    if (trimmed.isNotEmpty()) onSubmitInput(trimmed)
                },
                onTakeFromDictation = {
                    currentTake()
                    onRequestInput(true)
                },
                onRequestInput = { onRequestInput(true) },
                onStartListening = onStartListening,
                onStop = onStop,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactEmptyStage(onQuickSend: (String) -> Unit) {
    val q1 = stringResource(R.string.deck_quick_1)
    val q2 = stringResource(R.string.digital_assistant_quick_weather)
    val q3 = stringResource(R.string.digital_assistant_quick_remind)
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        BasicText(
            text = stringResource(R.string.deck_empty_title),
            style = TextStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = AssistantUserBubbleFg,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            listOf(q1, q2, q3).forEach { prompt ->
                ActionPillButton(
                    label = prompt,
                    tone = PillTone.Neutral,
                    onClick = { onQuickSend(prompt) },
                )
            }
        }
    }
}

@Composable
private fun AssistantBubbleSurface(content: @Composable () -> Unit) {
    Surface(
        shape = DeckBubbleShape.shape(isUser = false, connectTop = false, connectBottom = false),
        color = AssistantCardFill,
        border = BorderStroke(1.dp, AssistantBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            content()
        }
    }
}

@Composable
private fun CompactThinkingPill() {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(AssistantHeaderPillFill)
            .border(1.dp, Palette.accent.copy(alpha = 0.48f), CircleShape)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AgentTypingMatrix()
        BasicText(
            text = stringResource(R.string.mascot_act_thinking),
            style = Mono.copy(
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = AssistantUserBubbleFg,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompactToolStepCard(
    step: AssistantToolStepSummary,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val statusColor = when {
        step.error -> AssistantErrColor
        step.running -> AssistantGoldColor
        else -> AssistantOkColor
    }
    val statusRes = when {
        step.error -> R.string.deck_tool_failed
        step.running -> R.string.deck_tool_running
        else -> R.string.deck_tool_done
    }
    val shape = remember { RoundedCornerShape(14.dp) }
    val cardBg by animateColorAsState(
        targetValue = if (open) Color(0xFF1A1C22) else Color(0xFF14161B),
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "toolCardBg",
    )
    val cardBorder by animateColorAsState(
        targetValue = when {
            step.error -> AssistantErrColor.copy(alpha = 0.52f)
            open -> Palette.accent.copy(alpha = 0.48f)
            else -> AssistantBorder
        },
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "toolCardBorder",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 460f))
            .clip(shape)
            .background(cardBg)
            .border(1.dp, cardBorder, shape)
            .clickable(onClick = onToggle)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusDot(statusColor, sizeDp = 5.5f, pulsing = step.running)
            BasicText(
                text = stringResource(step.verbRes),
                style = MonoCode.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Palette.accent),
                maxLines = 1,
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(statusColor.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                BasicText(
                    text = stringResource(statusRes),
                    style = MonoCode.copy(fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = statusColor),
                    maxLines = 1,
                )
            }
            Box(modifier = Modifier.weight(1f))
            ChevronDownGlyph(color = AssistantMutedColor, flipped = open)
        }
        BasicText(
            text = step.summary,
            style = TextStyle(fontSize = 11.sp, lineHeight = 14.5.sp, color = Color(0xE8FFFFFF)),
            maxLines = if (open) 5 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        AnimatedVisibility(
            visible = open && step.output.isNotBlank(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(AssistantBorder))
                BasicText(
                    text = step.output,
                    style = TextStyle(fontSize = 10.sp, lineHeight = 13.5.sp, color = AssistantSecondaryColor),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalBubbleCard(
    title: String,
    detail: String,
    allowAlways: Boolean,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
) {
    val shape = remember { RoundedCornerShape(14.dp) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF1D1416))
            .border(1.dp, AssistantErrColor.copy(alpha = 0.55f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            text = title,
            style = TextStyle(
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
                color = AssistantUserBubbleFg,
            ),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail.isNotBlank() && detail != title) {
            BasicText(
                text = detail,
                style = TextStyle(fontSize = 10.5.sp, lineHeight = 14.sp, color = AssistantSecondaryColor),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            ActionPillButton(
                label = stringResource(R.string.deck_allow),
                tone = PillTone.Allow,
                onClick = { onApprove(true, false) },
            )
            if (allowAlways) {
                ActionPillButton(
                    label = stringResource(R.string.deck_always),
                    tone = PillTone.Always,
                    onClick = { onApprove(true, true) },
                )
            }
            ActionPillButton(
                label = stringResource(R.string.deck_deny),
                tone = PillTone.Deny,
                onClick = { onApprove(false, false) },
            )
        }
    }
}

@Composable
private fun CompactPromptComposerRow(
    inputText: String,
    inputRequested: Boolean,
    listening: Boolean,
    busy: Boolean,
    voiceAmplitude: Float,
    focusRequester: FocusRequester,
    focusSync: TextInputFocusSync,
    tapGate: DictationFieldTapGate,
    onInputChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    onTakeFromDictation: () -> Unit,
    onRequestInput: () -> Unit,
    onStartListening: () -> Unit,
    onStop: () -> Unit,
) {
    val hasText = inputText.isNotBlank()
    val accent = Palette.accent
    val pillBorder by animateColorAsState(
        targetValue = if (listening || inputRequested) accent else AssistantBorder,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "composerPillBorder",
    )
    val smoothVoiceFrac by animateFloatAsState(
        targetValue = if (listening) (0.12f + voiceAmplitude * 0.88f).coerceIn(0.12f, 1f) else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "composerVoiceLevel",
    )
    val orbCorner by animateDpAsState(
        targetValue = if (hasText || busy || listening) 11.dp else 17.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 520f),
        label = "assistantOrbCorner",
    )
    val orbBg by animateColorAsState(
        targetValue = when {
            listening -> AssistantErrColor
            hasText || busy -> accent
            else -> AssistantUserBubbleFill
        },
        animationSpec = tween(190, easing = FastOutSlowInEasing),
        label = "assistantOrbBg",
    )
    val orbVoiceScale by animateFloatAsState(
        targetValue = if (listening) 1f + voiceAmplitude * 0.11f else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f),
        label = "assistantOrbPulse",
    )
    val orbStateKey = when {
        hasText -> 1
        busy -> 2
        listening -> 3
        else -> 0
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 34.dp)
                .clip(CircleShape)
                .background(AssistantPromptFill)
                .border(1.dp, pillBorder, CircleShape)
                .drawBehind {
                    if (smoothVoiceFrac > 0.01f) {
                        val h = 2.5.dp.toPx()
                        drawRect(accent, Offset(0f, size.height - h), Size(size.width * smoothVoiceFrac, h))
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val down = event.changes.any { it.pressed && !it.previousPressed }
                            if (down) {
                                val consume = tapGate.onFieldDown(onTakeFromDictation)
                                if (consume) {
                                    event.changes.forEach { it.consume() }
                                } else if (!inputRequested) {
                                    onRequestInput()
                                }
                            }
                        }
                    }
                }
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (inputText.isEmpty()) {
                    BasicText(
                        text = stringResource(if (listening) R.string.prompt_listening else R.string.digital_assistant_ask_hint),
                        style = Mono.copy(
                            fontSize = 11.5.sp,
                            color = if (listening) accent else AssistantMutedColor,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = inputText,
                    onValueChange = onInputChanged,
                    singleLine = true,
                    textStyle = Mono.copy(fontSize = 11.5.sp, color = AssistantUserBubbleFg),
                    cursorBrush = SolidColor(accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                    onTextLayout = { focusSync.onTextLaidOut(inputText) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )
            }
        }

        val orbInteraction = remember { MutableInteractionSource() }
        val orbPressed by orbInteraction.collectIsPressedAsState()
        val orbTapScale by animateFloatAsState(
            targetValue = if (orbPressed) 0.90f else 1f,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 560f),
            label = "assistantOrbTap",
        )
        Box(
            modifier = Modifier
                .size(34.dp)
                .graphicsLayer {
                    val s = orbVoiceScale * orbTapScale
                    scaleX = s
                    scaleY = s
                }
                .clip(RoundedCornerShape(orbCorner))
                .background(orbBg)
                .clickable(interactionSource = orbInteraction, indication = null) {
                    when {
                        hasText -> onSubmit()
                        busy || listening -> onStop()
                        else -> onStartListening()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = orbStateKey,
                transitionSpec = {
                    (fadeIn(tween(130)) + scaleIn(spring(dampingRatio = 0.70f, stiffness = 540f), initialScale = 0.72f)) togetherWith
                        (fadeOut(tween(90)) + scaleOut(tween(90), targetScale = 0.72f))
                },
                label = "assistantOrbIcon",
            ) { mode ->
                when (mode) {
                    1 -> SendUpGlyph(Color(0xFF0A0B0F))
                    2 -> StopGlyph(Color(0xFF0A0B0F))
                    3 -> StopGlyph(Color.White)
                    else -> MicGlyph(AssistantUserBubbleFg)
                }
            }
        }
    }
}

private enum class PillTone { Allow, Always, Deny, Accent, Neutral }

@Composable
private fun ActionPillButton(
    label: String,
    tone: PillTone,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 520f),
        label = "assistantPillScale",
    )
    val accent = Palette.accent
    val (bg, border, fg) = when (tone) {
        PillTone.Allow -> Triple(AssistantOkColor.copy(alpha = 0.16f), AssistantOkColor.copy(alpha = 0.45f), AssistantOkColor)
        PillTone.Always -> Triple(AssistantGoldColor.copy(alpha = 0.15f), AssistantGoldColor.copy(alpha = 0.42f), AssistantGoldColor)
        PillTone.Deny -> Triple(AssistantErrColor.copy(alpha = 0.16f), AssistantErrColor.copy(alpha = 0.44f), AssistantErrColor)
        PillTone.Accent -> Triple(accent.copy(alpha = 0.18f), accent.copy(alpha = 0.48f), accent)
        PillTone.Neutral -> Triple(AssistantHeaderPillFill, AssistantBorder, AssistantUserBubbleFg)
    }
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        BasicText(
            text = label,
            style = MonoCode.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = fg),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SendUpGlyph(color: Color) {
    Canvas(Modifier.size(14.dp)) {
        val u = size.width / 14f
        val s = 1.9f * u
        drawLine(color, Offset(7f * u, 11f * u), Offset(7f * u, 3f * u), s, StrokeCap.Round)
        drawLine(color, Offset(3.5f * u, 6.2f * u), Offset(7f * u, 2.8f * u), s, StrokeCap.Round)
        drawLine(color, Offset(10.5f * u, 6.2f * u), Offset(7f * u, 2.8f * u), s, StrokeCap.Round)
    }
}

@Composable
private fun StopGlyph(color: Color) {
    Canvas(Modifier.size(11.dp)) {
        drawRoundRect(
            color = color,
            topLeft = Offset(1.5.dp.toPx(), 1.5.dp.toPx()),
            size = Size(size.width - 3.dp.toPx(), size.height - 3.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
        )
    }
}

@Composable
private fun MicGlyph(color: Color) {
    Canvas(Modifier.size(15.dp)) {
        val u = size.width / 15f
        val s = 1.6f * u
        drawRoundRect(
            color = color,
            topLeft = Offset(5.3f * u, 2.0f * u),
            size = Size(4.4f * u, 6.8f * u),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.2f * u),
        )
        drawLine(color, Offset(3.6f * u, 7.6f * u), Offset(3.6f * u, 8.8f * u), s, StrokeCap.Round)
        drawLine(color, Offset(11.4f * u, 7.6f * u), Offset(11.4f * u, 8.8f * u), s, StrokeCap.Round)
        drawLine(color, Offset(3.6f * u, 8.8f * u), Offset(7.5f * u, 10.9f * u), s, StrokeCap.Round)
        drawLine(color, Offset(11.4f * u, 8.8f * u), Offset(7.5f * u, 10.9f * u), s, StrokeCap.Round)
        drawLine(color, Offset(7.5f * u, 10.9f * u), Offset(7.5f * u, 13.0f * u), s, StrokeCap.Round)
        drawLine(color, Offset(5.2f * u, 13.0f * u), Offset(9.8f * u, 13.0f * u), s, StrokeCap.Round)
    }
}

@Composable
private fun StatusDot(
    color: Color,
    sizeDp: Float = 5f,
    pulsing: Boolean = false,
) {
    val pulseScale = if (pulsing && !LocalReduceMotion.current) {
        val transition = rememberInfiniteTransition(label = "assistantDotPulse")
        transition.animateFloat(
            initialValue = 0.84f,
            targetValue = 1.24f,
            animationSpec = infiniteRepeatable(
                animation = tween(680, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "assistantDotScale",
        ).value
    } else {
        1f
    }
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .graphicsLayer {
                scaleX = pulseScale
                scaleY = pulseScale
            }
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
private fun KaraokeSubtitleLine(
    words: List<String>,
    activeIndex: Int,
    accent: Color,
) {
    val styled = buildAnnotatedString {
        words.forEachIndexed { idx, word ->
            if (idx > 0) append(' ')
            val color = when {
                idx == activeIndex -> accent
                idx < activeIndex -> Color(0xDCFFFFFF)
                else -> Color(0x5CFFFFFF)
            }
            withStyle(SpanStyle(color = color)) {
                append(word)
            }
        }
    }
    BasicText(
        text = styled,
        style = TextStyle(fontSize = 11.5.sp, lineHeight = 15.5.sp, fontWeight = FontWeight.SemiBold),
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun Modifier.verticalFadeMask(fadePx: Float): Modifier =
    drawWithContent {
        drawContent()
        val f = fadePx.coerceAtMost(size.height * 0.22f)
        if (f > 1f) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xCC000000), Color.Transparent),
                    startY = 0f,
                    endY = f,
                ),
                topLeft = Offset.Zero,
                size = Size(size.width, f),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color(0xCC000000)),
                    startY = size.height - f,
                    endY = size.height,
                ),
                topLeft = Offset(0f, size.height - f),
                size = Size(size.width, f),
            )
        }
    }

@Composable
private fun statusDotColorFor(state: AssistantOverlayState): Color =
    when {
        state.content.micDenied || state.content.approval != null -> AssistantErrColor
        state.mode == PresentationMode.Working -> AssistantGoldColor
        state.mode == PresentationMode.Speaking || state.mode == PresentationMode.Idle || state.mode == PresentationMode.Dialog -> AssistantOkColor
        else -> Palette.accent
    }

@Composable
private fun statusTextFor(state: AssistantOverlayState): String =
    when {
        state.content.deviceControlBanner?.active == true -> stringResource(R.string.digital_assistant_device_control)
        state.content.micDenied -> stringResource(R.string.digital_assistant_mic_off)
        state.mode == PresentationMode.Approval -> stringResource(R.string.digital_assistant_confirm)
        state.mode == PresentationMode.Listening -> stringResource(R.string.digital_assistant_listening)
        state.mode == PresentationMode.Working -> stringResource(R.string.digital_assistant_working)
        else -> stringResource(R.string.digital_assistant_ready)
    }

@Composable
private fun badgeSubStatusFor(state: AssistantOverlayState): String {
    val secUnit = stringResource(R.string.deck_dur_s)
    val minUnit = stringResource(R.string.deck_dur_m)
    return when {
        state.content.micDenied -> stringResource(R.string.digital_assistant_mic_off)
        state.content.approval != null -> stringResource(R.string.mascot_act_approval)
        state.mode == PresentationMode.Listening -> stringResource(R.string.mascot_act_listening)
        state.agentThinking -> stringResource(R.string.mascot_act_thinking)
        state.mode == PresentationMode.Working -> {
            val steps = state.content.planSteps
            if (steps.isNotEmpty()) {
                val done = steps.count { it.status == dev.omalauncher.voice.PlanStepStatus.Completed }
                "$done/${steps.size}"
            } else {
                stringResource(R.string.digital_assistant_working)
            }
        }
        state.content.turnDurationMs != null && state.content.body.isNotBlank() ->
            formatWorkDuration(state.content.turnDurationMs, secUnit, minUnit)
        else -> stringResource(R.string.goose_quote_ready)
    }
}
