package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.ui.home.MascotNameBadge
import dev.omalauncher.ui.home.ChatStyle
import dev.omalauncher.ui.home.ChatCard
import dev.omalauncher.ui.home.ChatAction
import dev.omalauncher.ui.home.AgentApprovalBubble
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.LinuxService
import dev.omalauncher.ServiceStatus
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.ui.home.ReplyMarkdown
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.state.AssistantFailure
import dev.omalauncher.digitalassistant.physics.PrilivMotion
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
import dev.omalauncher.ui.home.DeckTurnHeaderPill
import dev.omalauncher.ui.home.DeckTurnHeaderMode
import dev.omalauncher.ui.home.AgentQuestionBubble
import dev.omalauncher.ui.home.ChevronDownGlyph
import dev.omalauncher.ui.home.DeckBubbleShape
import dev.omalauncher.ui.home.PromptQueueStrip
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LocalReduceMotion
import androidx.compose.foundation.layout.Spacer
import dev.omalauncher.ui.composerHeight
import dev.omalauncher.ui.home.DeckFeedItem
import dev.omalauncher.ui.home.openui.LocalOpenUiReducedMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

internal val AssistantCardFill = Color(0xFF19191C)
private val AssistantHeaderPillFill = Color(0xFF232428)
private val AssistantPromptFill = Color(0xFF1E1F23)
private val AssistantUserBubbleFill = Color(0xFF2B2C31)
private val AssistantUserBubbleFg = Color(0xFFF6F7FA)
internal val AssistantBorder = Color(0x24FFFFFF)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SidePocketContent(
    progress: Float,
    onSendQueuedNow: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onResumeQueue: () -> Unit,
    onShowScreens: () -> Unit,
    maxWidth: androidx.compose.ui.unit.Dp,
    history: AssistantHistory,
    runtime: Runtime,
    onOpenSettings: () -> Unit,
    state: AssistantOverlayState,
    onEditVoice: () -> Unit,
    onFinishListening: () -> Unit,
    onInputChanged: (String) -> Unit,
    onSubmitInput: (String) -> Unit,
    onRequestInput: (Boolean) -> Unit,
    onStartListening: () -> Unit,
    onChoiceSelected: (String) -> Unit,
    onStop: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    voiceLane: Modifier = Modifier,
) {
    AssistantBlackSpaceTheme {
        val isRight = state.dock == DockEdge.Right
        val align = if (isRight) Alignment.End else Alignment.Start
        if (state.mode == PresentationMode.Listening && progress == 0f) {
            VoiceInputPanel(state, onEditVoice, onFinishListening, onStop, modifier.width(186.dp), voiceLane)
            return@AssistantBlackSpaceTheme
        }
        val isWorking = state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true
        val reading = history.showSideHistory(state) || progress > 0f
        val summary = when {
            reading -> ""
            state.content.approval != null -> state.content.approval.title
            state.content.micDenied -> stringResource(R.string.digital_assistant_mic_denied)
            state.content.deviceControlBanner?.active == true -> state.content.deviceControlBanner.stepLabel
            isWorking -> state.content.activeToolStep?.summary ?: state.content.headline
            else -> state.content.headline
        }
        Column(
            modifier = modifier
                .then(if (progress > 0f) Modifier.fillMaxSize() else Modifier)
                .then(
                    if (reading && progress == 0f) Modifier.scrollable(history.scroll, Orientation.Vertical, reverseDirection = true)
                    else Modifier,
                )
                .padding(vertical = 3.dp),
            horizontalAlignment = align,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (reading) {
                AssistantConversation(
                    history, runtime, state, onOpenSettings, onChoiceSelected, onApprove,
                    modifier = Modifier.weight(1f, fill = progress > 0f),
                    pocket = progress == 0f,
                    controls = { AssistantScreensButton(runtime.deviceControl, onShowScreens, tabWidth = maxWidth) },
                )
            } else if (state.content.deviceControlBanner?.active == true) {
                AssistantScreensButton(runtime.deviceControl, onShowScreens, tabWidth = maxWidth)
            } else if (summary.isNotBlank()) {
                AssistantBubbleSurface(fillWidth = false) {
                    BasicText(
                        text = summary,
                        style = ChatStyle.body,
                        modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
            if (state.mode == PresentationMode.Listening) {
                VoiceInputPanel(state, onEditVoice, onFinishListening, onStop, Modifier.heightIn(max = 200.dp), voiceLane)
                return@Column
            }
            if (progress > 0f && state.content.queuedPrompts.isNotEmpty()) {
                AssistantQueue(runtime, history, state, onSendQueuedNow, onRemoveQueued, onResumeQueue)
            }
            CompactPromptComposerRow(
                runtime = runtime,
                history = history,
                progress = progress,
                host = runtime.deviceControl,
                state = state,
                fillPocket = reading,
                onInputChanged = onInputChanged,
                onSubmitInput = onSubmitInput,
                onRequestInput = onRequestInput,
                onStartListening = onStartListening,
                onStop = onStop,
            )
        }
    }
}

@Composable
private fun VoiceInputPanel(
    state: AssistantOverlayState,
    onType: () -> Unit,
    onFinish: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    lane: Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val transcript = state.content.liveTranscript.trim()
    val spoken = remember(transcript, accent) {
        buildAnnotatedString {
            val boundary = transcript.indexOfLast(Char::isWhitespace) + 1
            append(transcript.take(boundary))
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append(transcript.drop(boundary)) }
        }
    }
    val side = state.isSideDocked
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (side) 4.dp else 8.dp),
    ) {
        val content = Modifier.weight(1f, fill = false).fillMaxWidth()
        VoiceTranscript(
            state, spoken, onType,
            if (side) content.height(114.dp) else content,
            if (side) lane else Modifier.absolutePadding(left = 12.dp, right = PrilivMotion.BOTTOM_RAIL_DP.dp).then(lane),
        )
        ListeningActions(onType, onStop, onFinish, side, canSend = spoken.any(Char::isLetterOrDigit))
    }
}

@Composable
private fun VoiceTranscript(
    state: AssistantOverlayState,
    spoken: AnnotatedString,
    onType: () -> Unit,
    modifier: Modifier,
    lane: Modifier,
) {
    val edit = Modifier.clickable(onClickLabel = stringResource(R.string.voice_type), role = Role.Button, onClick = onType)
    Column(
        modifier = if (state.isSideDocked) modifier.then(edit) else modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val waveSpace = Modifier.layout { measurable, constraints ->
            val room = (constraints.maxHeight - 48.dp.roundToPx()).coerceAtLeast(constraints.minHeight)
            val body = measurable.measure(constraints.copy(maxHeight = room))
            layout(body.width, body.height) { body.place(0, 0) }
        }
        Spacer(Modifier.fillMaxWidth().then(waveSpace).height(54.dp).then(lane))
        val scroll = rememberScrollState()
        val reduced = LocalReduceMotion.current
        var follow by remember { mutableStateOf(true) }
        val dragging by scroll.interactionSource.collectIsDraggedAsState()
        LaunchedEffect(dragging, scroll.canScrollForward) {
            if (dragging || !scroll.canScrollForward) follow = !scroll.canScrollForward
        }
        LaunchedEffect(scroll.maxValue, follow, dragging) {
            if (follow && !dragging && scroll.maxValue != Int.MAX_VALUE) {
                if (reduced) scroll.scrollTo(scroll.maxValue) else scroll.animateScrollTo(scroll.maxValue, tween(125))
            }
        }
        val firstFrame = if (dev.omalauncher.BuildConfig.DEBUG && spoken.isNotEmpty()) remember {
            var drawn = false
            Modifier.drawWithContent {
                drawContent()
                if (!drawn) {
                    drawn = true
                    dev.omalauncher.voice.asrTiming("draw")
                }
            }
        } else Modifier
        val line = if (state.isSideDocked) Modifier.fillMaxWidth().heightIn(min = 48.dp).wrapContentHeight() else Modifier
            .fillMaxWidth().padding(horizontal = 76.dp).then(edit)
            .heightIn(min = 48.dp).wrapContentHeight()
        BasicText(
            modifier = line.then(firstFrame).heightIn(max = 108.dp)
                .animateContentSize(tween(if (reduced) 0 else 145)).verticalScroll(scroll),
            text = if (spoken.isEmpty()) AnnotatedString(stringResource(R.string.prompt_listening)) else spoken,
            style = MaterialTheme.typography.bodyLarge.copy(
                color = if (spoken.isEmpty()) AssistantSecondaryColor else AssistantUserBubbleFg,
                fontSize = if (state.isSideDocked) 15.sp else 17.sp,
                lineHeight = 21.sp,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

@Composable
private fun ListeningActions(
    onType: () -> Unit,
    onStop: () -> Unit,
    onFinish: () -> Unit,
    side: Boolean,
    canSend: Boolean,
) {
    val accent = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val compact = side || maxWidth < 172.dp
        val showKeyboard = maxWidth >= 148.dp
        val sideButton = Modifier.size(if (compact) 48.dp else 50.dp)
        val center = when {
            !compact -> 56.dp
            maxWidth >= 156.dp -> 52.dp
            else -> 48.dp
        }
        val gap = if (compact) 2.dp else 8.dp
        val visualScale = if (side) .88f else 1f
        Row(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showKeyboard) GooseButton(stringResource(R.string.voice_type), onType, modifier = sideButton, visualScale = visualScale) {
                Canvas(Modifier.size(20.dp)) {
                    val u = size.width / 20f
                    drawRoundRect(Color.White, Offset(u, 3f * u), Size(18f * u, 14f * u), CornerRadius(3f * u), style = Stroke(1.5f * u))
                    for (x in 0..3) for (y in 0..1) {
                        drawCircle(Color.White, 0.87f * u, Offset((4.6f + x * 3.6f) * u, (6.7f + y * 3.25f) * u))
                    }
                    drawLine(Color.White, Offset(6f * u, 13.4f * u), Offset(14f * u, 13.4f * u), 1.6f * u, StrokeCap.Round)
                }
            }
            val stop by rememberUpdatedState(onStop)
            GooseButton(
                stringResource(R.string.voice_stop), onStop, AssistantErrColor.copy(alpha = .21f),
                Modifier.size(center).pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        down.consume()
                        stop()
                    }
                },
                visualScale = visualScale,
            ) { StopGlyph(Color(0xFFFF928B)) }
            val fill by animateColorAsState(
                if (canSend) accent else AssistantHeaderPillFill,
                tween(if (LocalReduceMotion.current) 0 else 160),
                label = "voiceSendReady",
            )
            GooseButton(stringResource(R.string.voice_send), onFinish, fill, sideButton, enabled = canSend, visualScale = visualScale) {
                SendUpGlyph(if (canSend) Color.Black else AssistantSecondaryColor)
            }
        }
    }
}

@Composable
internal fun GooseButton(
    label: String,
    action: () -> Unit,
    fill: Color = AssistantHeaderPillFill,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    visualScale: Float = 1f,
    icon: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val down by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (down && !LocalReduceMotion.current) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "gooseButton",
    )
    Box(
        modifier = modifier.size(44.dp)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, interactionSource = interaction, indication = null, role = Role.Button, onClick = action)
            .padding(5.dp)
            .graphicsLayer {
                scaleX = scale * visualScale
                scaleY = scale * visualScale
            }
            .background(fill, CircleShape),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

@Composable
internal fun SideExpandButton(modifier: Modifier, expanded: Boolean? = null, onExpand: () -> Unit) {
    val label = when (expanded) {
        true -> R.string.deck_collapse
        false -> R.string.deck_expand
        null -> R.string.digital_assistant_open_chat
    }
    GooseButton(stringResource(label),
        onExpand, modifier = modifier.size(48.dp)) {
        ArrowGlyph(if (expanded == true) 1f else 0f)
    }
}

@Composable
internal fun DeckArrows(modifier: Modifier, progress: Float) {
    Box(modifier.size(48.dp).padding(5.dp).background(AssistantHeaderPillFill, CircleShape),
        contentAlignment = Alignment.Center) {
        ArrowGlyph(progress)
    }
}

@Composable
private fun ArrowGlyph(progress: Float) {
    Canvas(Modifier.size(17.dp)) {
        val u = size.width / 16f
        val angle = (progress * Math.PI).toFloat()
        val c = kotlin.math.cos(angle)
        val s = kotlin.math.sin(angle)
        for (sign in listOf(-1f, 1f)) {
            val p = center + Offset((5f - 3.8f * progress) * u, (-5f + 3.8f * progress) * u) * sign
            for (v in listOf(Offset(-4f, 0f), Offset(0f, 4f), Offset(-3.5f, 3.5f))) {
                val rotated = Offset(v.x * c - v.y * s, v.x * s + v.y * c)
                drawLine(Color.White, p, p + rotated * (sign * u), 1.55f * u, StrokeCap.Round)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BottomBlackSpaceContent(
    progress: Float,
    history: AssistantHistory,
    onShowScreens: () -> Unit,
    runtime: Runtime,
    onImpulse: (String?, Boolean) -> Unit,
    state: AssistantOverlayState,
    keyboardProgress: () -> Float,
    onComposerHeightChanged: (Int) -> Unit,
    onEditVoice: () -> Unit,
    onFinishListening: () -> Unit,
    onInputChanged: (String) -> Unit,
    onSubmitInput: (String) -> Unit,
    onRequestInput: (Boolean) -> Unit,
    onStartListening: () -> Unit,
    onStop: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    onChoiceSelected: (String) -> Unit,
    onSendQueuedNow: (String) -> Unit,
    onRemoveQueued: (String) -> Unit,
    onResumeQueue: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    voiceLane: Modifier = Modifier,
) {
    AssistantBlackSpaceTheme {
        if (state.mode == PresentationMode.Listening && progress == 0f) {
            VoiceInputPanel(state, onEditVoice, onFinishListening, onStop, modifier, voiceLane)
            return@AssistantBlackSpaceTheme
        }
        val tab = history.tab
        val last = history.entries.lastOrNull()
        val resultKey = when (last) {
            is DeckFeedItem.AssistantBubble -> last.message.id
            is DeckFeedItem.OpenUiCard -> last.message.id
            else -> null
        }
        val reduced = LocalReduceMotion.current
        LaunchedEffect(history, resultKey) {
            if (resultKey != null && !reduced) onImpulse("${tab?.bin}:${tab?.chat?.epoch}:$resultKey", false)
        }

        Column(modifier = modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = progress > 0f)
                    .layout { measurable, constraints ->
                        val body = measurable.measure(constraints)
                        layout(body.width, body.height) {
                            val alpha = (1f - keyboardProgress() * 1.5f * (1f - progress)).coerceIn(0f, 1f)
                            if (alpha > 0f) body.placeRelativeWithLayer(0, 0) { this.alpha = alpha }
                        }
                    }
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val content = state.content
                if (last == null && !state.showsThinking && content.activeToolStep == null &&
                    content.approval == null && !content.agentUnavailable && content.agentError == null &&
                    !content.micDenied && content.body.isBlank() && content.deviceControlBanner?.active != true
                ) {
                    CompactEmptyStage(onQuickSend = onSubmitInput)
                } else {
                    AssistantConversation(
                        history, runtime, state, onOpenSettings, onChoiceSelected, onApprove,
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = progress > 0f).heightIn(min = 24.dp),
                        onSelection = { onImpulse(resultKey, true) },
                        controls = { AssistantScreensButton(runtime.deviceControl, onShowScreens) },
                    )
                }
                if (state.content.queuedPrompts.isNotEmpty()) {
                    AssistantQueue(runtime, history, state, onSendQueuedNow, onRemoveQueued, onResumeQueue)
                }
            }

            if (state.mode == PresentationMode.Listening) {
                VoiceInputPanel(state, onEditVoice, onFinishListening, onStop, Modifier.heightIn(max = 200.dp), voiceLane)
                return@Column
            }
            Column(Modifier.onSizeChanged { onComposerHeightChanged(it.height) }) {
                CompactPromptComposerRow(
                    runtime = runtime,
                    history = history,
                    progress = progress,
                    host = runtime.deviceControl,
                    state = state,
                    onInputChanged = onInputChanged,
                    onSubmitInput = onSubmitInput,
                    onRequestInput = onRequestInput,
                    onStartListening = onStartListening,
                    onStop = onStop,
                )
            }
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
            style = ChatStyle.title,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            listOf(q1, q2, q3).forEach { prompt ->
                ChatAction(prompt, { onQuickSend(prompt) }, MaterialTheme.colorScheme.onSurface, false)
            }
        }
    }
}

@Composable
internal fun AssistantBubbleSurface(
    fillWidth: Boolean = true,
    shape: RoundedCornerShape = DeckBubbleShape.shape(isUser = false, connectTop = false, connectBottom = false),
    content: @Composable () -> Unit,
) {
    ChatCard(shape, if (fillWidth) Modifier.fillMaxWidth() else Modifier, content = content)
}

@Composable
internal fun PetrBadge(modifier: Modifier) {
    OmalauncherExpressiveTheme {
        MascotNameBadge(
            label = stringResource(R.string.digital_assistant_petr_name),
            modifier = modifier.pointerInput(Unit) {
                awaitEachGesture { awaitFirstDown().consume() }
            },
            compact = true,
        )
    }
}

@Composable
private fun AssistantConversation(
    history: AssistantHistory,
    runtime: Runtime,
    state: AssistantOverlayState,
    onOpenSettings: () -> Unit,
    onChoiceSelected: (String) -> Unit,
    onApprove: (Boolean, Boolean) -> Unit,
    modifier: Modifier,
    pocket: Boolean = false,
    onSelection: () -> Unit = {},
    controls: @Composable () -> Unit,
) {
    val content = state.content
    val approval = content.approval
    val empty = history.entries.isEmpty()
    val hasControls = content.deviceControlBanner?.active == true && approval == null
    val linux by runtime.bootstrap.state.collectAsState()
    val restricted = runtime.linuxRunning && LinuxService.status == ServiceStatus.Restricted
    val failure = when {
        approval != null -> null
        runtime.linuxStopped -> stringResource(R.string.settings_linux_stopped)
        linux is LinuxState.Installing -> stringResource(R.string.settings_linux_installing, stringResource((linux as LinuxState.Installing).stage.label))
        linux == LinuxState.Removing -> stringResource(R.string.linux_notification_removing)
        linux is LinuxState.Failed -> stringResource(R.string.settings_linux_failed)
        runtime.linuxPreparing -> stringResource(R.string.linux_session_starting)
        linux == LinuxState.NotInstalled && content.agentUnavailable -> stringResource(R.string.share_in_no_linux)
        content.agentError != null -> failureText(content.agentError)
        content.agentUnavailable -> stringResource(R.string.digital_assistant_no_agent)
        empty && content.micDenied -> stringResource(R.string.digital_assistant_mic_denied)
        else -> null
    }
    val step = content.activeToolStep?.takeIf { it.running || it.error }
    val fallback = empty && content.body.isNotBlank()
    val initialApproval = remember(history) { approval?.id }
    val initialBody = remember(history) { content.body }
    val hasCard = approval != null || failure != null || step != null || state.showsThinking || fallback || restricted
    var expanded by remember(history, history.entries.lastOrNull()?.key, step?.summary) { mutableStateOf(false) }
    AssistantHistoryList(
        history, runtime, onOpenSettings, modifier, pocket, onSelection,
        full = state.deck != dev.omalauncher.digitalassistant.state.DeckStage.Compact,
        footerIsCard = hasCard,
        requestId = approval?.id,
        footer = if (!hasCard && !hasControls) null else ({ shape ->
            Column(verticalArrangement = Arrangement.spacedBy(ChatStyle.gap)) {
                when {
                    approval != null -> androidx.compose.runtime.key(approval.id) {
                        ApprovalBubbleCard(approval, content.choices, onChoiceSelected, onApprove, shape, approval.id != initialApproval)
                    }
                    failure != null && empty && state.deck != dev.omalauncher.digitalassistant.state.DeckStage.Compact -> Column(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BasicText(failure, style = MaterialTheme.typography.titleMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center,
                        ))
                        AssistantSetupAction(runtime, onOpenSettings)
                    }
                    failure != null -> ChatCard(
                        shape,
                        border = if (content.agentError != null || linux is LinuxState.Failed) {
                            AssistantErrColor.copy(alpha = .4f)
                        } else AssistantBorder,
                    ) {
                        Column {
                            BasicText(failure, style = ChatStyle.body)
                            AssistantSetupAction(runtime, onOpenSettings)
                        }
                    }
                    step != null -> CompactToolStepCard(step, expanded, { expanded = !expanded }, shape)
                    state.showsThinking -> DeckTurnHeaderPill(
                        shape = shape, mode = DeckTurnHeaderMode.Thinking, expanded = false, onToggle = null,
                    )
                    fallback -> AssistantBubbleSurface(!pocket, shape) {
                        ReplyMarkdown(content.body, emptyList(), state.agentThinking, initialBody != content.body)
                    }
                }
                if (restricted && approval == null) {
                    DeckPill(stringResource(R.string.digital_assistant_service_retry), click = runtime::retryLinuxService)
                }
                if (hasControls) controls()
            }
        }),
    )
}

@Composable
private fun CompactToolStepCard(
    step: AssistantToolStepSummary,
    open: Boolean,
    onToggle: () -> Unit,
    shape: RoundedCornerShape,
) {
    val reduced = LocalReduceMotion.current
    val statusColor = when {
        step.error -> AssistantErrColor
        step.running -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusRes = when {
        step.error -> R.string.deck_tool_failed
        step.running -> R.string.deck_tool_running
        else -> R.string.deck_tool_done
    }
    val cardBg = AssistantCardFill
    val cardBorder by animateColorAsState(
        targetValue = when {
            step.error -> AssistantErrColor.copy(alpha = 0.52f)
            open -> Palette.accent.copy(alpha = 0.48f)
            else -> AssistantBorder
        },
        animationSpec = tween(if (reduced) 0 else 180, easing = FastOutSlowInEasing),
        label = "toolCardBorder",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(cardBg)
            .border(1.dp, cardBorder, shape)
            .clickable(onClick = onToggle)
            .padding(ChatStyle.padding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (step.running) StatusDot(statusColor, sizeDp = 5.5f, pulsing = !reduced)
            BasicText(
                text = stringResource(step.verbRes),
                style = ChatStyle.caption.copy(color = statusColor, fontWeight = FontWeight.SemiBold),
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
            style = MonoCode.copy(fontSize = 12.sp, lineHeight = 17.sp, color = AssistantUserBubbleFg),
            maxLines = if (open) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
        AnimatedVisibility(
            visible = open && step.output.isNotBlank(),
            enter = if (reduced) androidx.compose.animation.EnterTransition.None else expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = if (reduced) androidx.compose.animation.ExitTransition.None else shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(AssistantBorder))
                BasicText(
                    text = step.output,
                    style = MonoCode.copy(fontSize = 12.sp, lineHeight = 17.sp, color = AssistantSecondaryColor),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApprovalBubbleCard(
    approval: dev.omalauncher.digitalassistant.state.AssistantApprovalPrompt,
    choices: List<dev.omalauncher.digitalassistant.state.AssistantChoice>,
    onChoiceSelected: (String) -> Unit,
    onApprove: (Boolean, Boolean) -> Unit,
    shape: RoundedCornerShape,
    arrived: Boolean,
) {
    if (approval.isQuestion) {
        AgentQuestionBubble(
            title = approval.title, choices = choices.map { it.label }, shape = shape,
            inlineAnswer = false,
            arrived = arrived,
            onAnswer = { answer -> if (answer != null) onChoiceSelected(answer) else onApprove(false, false) },
        )
    } else {
        AgentApprovalBubble(approval.title, approval.detail, shape, approval.allowAlways, onApprove)
    }
}

@Composable
private fun AssistantQueue(
    runtime: Runtime,
    history: AssistantHistory,
    state: AssistantOverlayState,
    send: (String) -> Unit,
    remove: (String) -> Unit,
    resume: () -> Unit,
) {
    val tab = history.tab
    PromptQueueStrip(
        items = state.content.queuedPrompts,
        paused = state.content.queuePaused,
        onRemove = remove,
        onEdit = if (tab == null || tab.assistantDraft.isNotBlank() || tab.assistantStore?.items?.isNotEmpty() == true) null else { id ->
            if (runtime.agentHub.activeTab === tab) {
                runtime.agentHub.takeQueuedForEdit(id, tab.bin)?.let { item ->
                    tab.assistantDraft = item.displayText ?: item.text
                    runtime.assistantAttachments(tab).items.addAll(item.attachments)
                }
            }
        },
        onSendNow = send,
        onResume = resume,
    )
}

@Composable
private fun CompactPromptComposerRow(
    runtime: Runtime,
    history: AssistantHistory,
    progress: Float,
    host: DeviceControlHost,
    state: AssistantOverlayState,
    onInputChanged: (String) -> Unit,
    onSubmitInput: (String) -> Unit,
    onRequestInput: (Boolean) -> Unit,
    onStartListening: () -> Unit,
    onStop: () -> Unit,
    fillPocket: Boolean = false,
) {
    val inputText = state.inputText
    val inputRequested = state.inputRequested
    val listening = state.mode == PresentationMode.Listening
    val busy = state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true
    val voiceAmplitude = state.voiceAmplitude
    val pocket = state.isSideDocked && progress == 0f
    val tab = history.tab
    val store = tab?.assistantStore
    val hasFiles = store?.items?.isNotEmpty() == true && state.content.approval == null
    if (store != null) {
        dev.omalauncher.ui.home.ComposerAttachmentTray(
            store.items, store.loadingCount, store.lastError, { store.lastError = null }, store::remove,
        )
    }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val focusSync = remember { TextInputFocusSync() }
    val tapGate = remember { DictationFieldTapGate() }
    tapGate.activeTurn = busy
    tapGate.dictationActive = listening
    LaunchedEffect(inputRequested) {
        if (inputRequested) {
            focusSync.awaitLayoutFor(inputText)
            focusRequester.requestFocus()
        } else {
            focusManager.clearFocus()
        }
    }
    fun onSubmit() {
        val trimmed = inputText.trim()
        if (trimmed.isNotEmpty() || hasFiles) onSubmitInput(trimmed)
    }
    val hasText = inputText.isNotBlank() || hasFiles
    val accent = MaterialTheme.colorScheme.primary
    val reduced = LocalReduceMotion.current
    val fieldStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = if (pocket) 14.sp else 16.sp, lineHeight = 21.sp)
    val currentRequest by rememberUpdatedState(onRequestInput)
    val currentStop by rememberUpdatedState(onStop)
    val requested by rememberUpdatedState(inputRequested)
    val pillBorder by animateColorAsState(
        targetValue = if (listening || inputRequested) accent.copy(alpha = 0.78f) else AssistantBorderStrong,
        animationSpec = tween(if (reduced) 0 else 160, easing = FastOutSlowInEasing),
        label = "composerPillBorder",
    )
    val smoothVoiceFrac by animateFloatAsState(
        targetValue = if (listening && !reduced) voiceAmplitude.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "composerVoiceLevel",
    )
    val orbCorner by animateDpAsState(
        targetValue = if (busy || listening) 13.dp else 19.dp,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.84f, stiffness = 560f),
        label = "assistantOrbCorner",
    )
    val orbBg by animateColorAsState(
        targetValue = when {
            listening -> AssistantErrColor
            hasText || busy -> accent
            else -> accent.copy(alpha = 0.17f)
        },
        animationSpec = tween(if (reduced) 0 else 190, easing = FastOutSlowInEasing),
        label = "assistantOrbBg",
    )
    val action = when {
        listening -> R.string.voice_stop
        hasText -> R.string.voice_send
        busy -> R.string.voice_stop
        else -> R.string.permissions_mic
    }
    val actionLabel = stringResource(action)
    val orbInteraction = remember { MutableInteractionSource() }
    val orbPressed by orbInteraction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (orbPressed && !reduced) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 560f),
        label = "assistantOrbTap",
    )
    var confirmation by remember(state.activationSeq, state.content.deviceControlBanner?.screenCount, action) {
        mutableStateOf<Set<String>?>(null)
    }
    AnimatedVisibility(confirmation != null) {
        Box(if (pocket && !fillPocket) Modifier.width(186.dp) else Modifier.fillMaxWidth()) {
            StopAllConfirmation(
                onCancel = { confirmation = null },
                onConfirm = {
                    confirmation?.let(host::stopAllSessions)
                    confirmation = null
                },
            )
        }
    }
    Row(
        modifier = (if (pocket && !fillPocket) Modifier.width(186.dp) else Modifier.fillMaxWidth())
            .drawWithCache {
                val width = (size.width - 56.dp.toPx() * progress).coerceAtLeast(1f)
                val frame = Size(width, size.height)
                val origin = Offset(if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - width else 0f, 0f)
                val radius = CornerRadius(25.dp.toPx())
                onDrawBehind {
                    drawRoundRect(AssistantPromptFill, origin, frame, radius)
                    drawRoundRect(pillBorder, origin, frame, radius, style = Stroke(1.dp.toPx()))
                }
            }
            .padding(start = (16f - 15f * progress).dp, end = 1.dp, top = 1.dp, bottom = 1.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (progress > 0f && tab != null && state.content.approval == null) {
            AssistantAttachButton(history, progress)
        }
        BasicTextField(
            value = history.editor.takeIf { it.text == inputText } ?: TextFieldValue(inputText, TextRange(inputText.length)),
            onValueChange = {
                history.editor = it
                if (it.text != inputText) onInputChanged(it.text)
            },
            maxLines = if (pocket) 5 else 3,
            textStyle = fieldStyle.copy(color = AssistantUserBubbleFg),
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (hasText && !listening) onSubmit() }),
            onTextLayout = { focusSync.onTextLaidOut(inputText) },
            modifier = Modifier
                .weight(1f)
                .padding(end = (progress * 16f).dp)
                .composerHeight(reduced)
                .focusRequester(focusRequester)
                .pointerInput(tapGate) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.pressed && !it.previousPressed }) {
                                if (tapGate.onFieldDown { currentStop() }) {
                                    event.changes.forEach { it.consume() }
                                } else if (!requested) {
                                    currentRequest(true)
                                }
                            }
                        }
                    }
                },
            decorationBox = { innerField ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp, horizontal = 2.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (inputText.isEmpty()) {
                        BasicText(
                            text = stringResource(if (listening) R.string.prompt_listening else R.string.digital_assistant_ask_hint),
                            style = fieldStyle.copy(color = if (listening) accent else Color(0xFFA8A9B2)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerField()
                }
            },
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = actionLabel }
                .clickable(interactionSource = orbInteraction, indication = null, role = Role.Button) {
                    when (action) {
                        R.string.voice_send -> onSubmit()
                        R.string.voice_stop -> {
                            val ids = host.activeSessionIds()
                            if (listening || ids.size <= 1) onStop()
                            else confirmation = if (confirmation == null) ids else null
                        }
                        else -> onStartListening()
                    }
                }
                .padding((5f * (1f - progress)).dp)
                .graphicsLayer {
                    val scale = (1f + smoothVoiceFrac * 0.12f) * pressScale
                    scaleX = scale
                    scaleY = scale
                }
                .background(
                    if (action == R.string.permissions_mic && progress > 0f) androidx.compose.ui.graphics.lerp(orbBg, accent, progress) else orbBg,
                    RoundedCornerShape(orbCorner - (4f * progress).dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = action,
                transitionSpec = {
                    if (reduced) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        (fadeIn(tween(130)) + scaleIn(spring(dampingRatio = 0.76f, stiffness = 540f), initialScale = 0.76f)) togetherWith
                            (fadeOut(tween(90)) + scaleOut(tween(90), targetScale = 0.76f))
                    }
                },
                label = "assistantOrbIcon",
            ) { mode ->
                when (mode) {
                    R.string.voice_send -> SendUpGlyph(MaterialTheme.colorScheme.onPrimary)
                    R.string.voice_stop -> StopGlyph(if (listening) Color.White else MaterialTheme.colorScheme.onPrimary)
                    else -> MicGlyph(androidx.compose.ui.graphics.lerp(accent, MaterialTheme.colorScheme.onPrimary, progress))
                }
            }
        }
    }
}

@Composable
private fun SendUpGlyph(color: Color) {
    Canvas(Modifier.size(21.dp)) {
        val u = size.width / 14f
        val s = 1.9f * u
        drawLine(color, Offset(7f * u, 11f * u), Offset(7f * u, 3f * u), s, StrokeCap.Round)
        drawLine(color, Offset(3.5f * u, 6.2f * u), Offset(7f * u, 2.8f * u), s, StrokeCap.Round)
        drawLine(color, Offset(10.5f * u, 6.2f * u), Offset(7f * u, 2.8f * u), s, StrokeCap.Round)
    }
}

@Composable
private fun StopGlyph(color: Color) {
    Canvas(Modifier.size(16.dp)) {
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
    Canvas(Modifier.size(20.dp)) {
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

internal fun Modifier.verticalFadeMask(fadePx: Float): Modifier =
    drawWithCache {
        val f = fadePx.coerceAtMost(size.height * 0.22f)
        val shadow = Color(0xE6000000)
        val top = Brush.verticalGradient(listOf(shadow, Color.Transparent), endY = f)
        val bottom = Brush.verticalGradient(listOf(Color.Transparent, shadow), startY = size.height - f, endY = size.height)
        val strip = Size(size.width, f)
        onDrawWithContent {
            drawContent()
            if (f > 1f) {
                drawRect(top, Offset.Zero, strip)
                drawRect(bottom, Offset(0f, size.height - f), strip)
            }
        }
    }

@Composable
private fun failureText(error: AssistantFailure): String =
    when (error) {
        AssistantFailure.LinuxMissing -> stringResource(R.string.settings_linux_not_installed)
        AssistantFailure.LinuxStopped -> stringResource(R.string.home_widget_linux_stopped)
        AssistantFailure.Failed -> stringResource(R.string.voice_failed)
        is AssistantFailure.NoAnswer -> stringResource(R.string.voice_no_answer, error.agent)
        is AssistantFailure.EmptyAnswer -> stringResource(R.string.voice_nothing_to_say, error.agent)
        is AssistantFailure.TimedOut -> stringResource(R.string.digital_assistant_timeout, error.agent)
        is AssistantFailure.Detail -> error.message
    }
