package dev.omalauncher.digitalassistant.ui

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
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ai.elements.ui.markdown.MarkdownContent
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.state.AssistantFailure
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
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.DeckFeedItem
import dev.omalauncher.ui.home.openui.LocalOpenUiReducedMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlin.math.cos
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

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
    onShowScreens: () -> Unit,
    maxWidth: androidx.compose.ui.unit.Dp,
    history: AssistantHistory,
    runtime: Runtime,
    onOpenFullDeck: () -> Unit,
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
) {
    AssistantBlackSpaceTheme {
        val isRight = state.dock == DockEdge.Right
        val align = if (isRight) Alignment.End else Alignment.Start
        val textAlign = if (isRight) TextAlign.End else TextAlign.Start
        if (state.mode == PresentationMode.Listening) {
            Column(
                modifier = modifier.width(186.dp),
                horizontalAlignment = align,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                VoiceInputPanel(state, onEditVoice, onFinishListening)
                ListeningActions(onType = onEditVoice, onStop = onStop)
            }
            return@AssistantBlackSpaceTheme
        }
        val isWorking = state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true
        val reading = history.showSideHistory(state)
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
                .then(
                    if (reading) Modifier.scrollable(history.scroll, Orientation.Vertical, reverseDirection = true)
                    else Modifier,
                )
                .padding(vertical = 3.dp),
            horizontalAlignment = align,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (reading) {
                val last = history.entries.lastOrNull()
                val banner = state.content.deviceControlBanner?.takeIf { it.active }
                val controls = banner != null
                val step = banner?.stepLabel?.takeIf { it.isNotBlank() }
                AssistantHistoryList(
                    history = history,
                    runtime = runtime,
                    onOpenFullDeck = onOpenFullDeck,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.weight(1f, fill = false),
                    pocket = true,
                    footer = if (last == null || step != null || controls) ({
                        when {
                            controls -> AssistantVirtualScreens(runtime.deviceControl, onShowScreens, tabWidth = maxWidth)
                            step != null -> AssistantBubbleSurface(fillWidth = false) {
                                BasicText(step, style = MaterialTheme.typography.bodySmall.copy(color = AssistantUserBubbleFg), maxLines = 2)
                            }
                            state.content.body.isNotBlank() -> AssistantBubbleSurface(fillWidth = false) {
                                MarkdownContent(state.content.body)
                            }
                        }
                    }) else null,
                )
            } else if (state.content.deviceControlBanner?.active == true) {
                AssistantVirtualScreens(runtime.deviceControl, onShowScreens, tabWidth = maxWidth)
            } else if (summary.isNotBlank()) {
                BasicText(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        color = AssistantUserBubbleFg,
                        textAlign = textAlign,
                    ),
                    maxLines = if (isWorking || state.content.approval != null) 2 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!isWorking && state.content.approval == null && state.content.agentError != null) {
                BasicText(
                    text = failureText(state.content.agentError),
                    style = MaterialTheme.typography.bodySmall.copy(color = AssistantErrColor, textAlign = textAlign),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.content.approval != null) {
                FlowRow(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, align),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (state.content.choices.isNotEmpty()) {
                        state.content.choices.forEach { choice ->
                            ActionPillButton(choice.label, PillTone.Neutral) { onChoiceSelected(choice.id) }
                        }
                    } else {
                        ActionPillButton(stringResource(R.string.deck_allow), PillTone.Allow) { onApprove(true, false) }
                        ActionPillButton(stringResource(R.string.deck_deny), PillTone.Deny) { onApprove(false, false) }
                    }
                }
            }
            ThinkingIndicator(state.showsThinking)
            CompactPromptComposerRow(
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
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val reduced = LocalReduceMotion.current
    val transcript = state.content.liveTranscript.trim()
    val spoken = remember(transcript, accent) {
        val recent = transcript.takeLast(66)
        buildAnnotatedString {
            val boundary = recent.indexOfLast(Char::isWhitespace) + 1
            if (recent.length < transcript.length) append("…")
            append(recent.take(boundary))
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append(recent.drop(boundary)) }
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        VoiceWave(state, spoken, onType, Modifier.weight(1f))
        AnimatedVisibility(
            visible = spoken.isNotEmpty(),
            enter = fadeIn(tween(if (reduced) 0 else 120)) + expandHorizontally(tween(if (reduced) 0 else 160)),
            exit = fadeOut(tween(if (reduced) 0 else 100)) + shrinkHorizontally(tween(if (reduced) 0 else 140)),
        ) {
            GooseButton(stringResource(R.string.voice_send), onFinish, accent) { SendUpGlyph(Color.Black) }
        }
    }
}

@Composable
private fun VoiceWave(
    state: AssistantOverlayState,
    spoken: AnnotatedString,
    onType: () -> Unit,
    modifier: Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val reduced = LocalReduceMotion.current
    val right = state.dock == DockEdge.Right
    val samples = remember { FloatArray(51) }
    val level by rememberUpdatedState(state.voiceAmplitude)
    var head by remember { mutableIntStateOf(0) }
    LaunchedEffect(reduced) {
        if (reduced) return@LaunchedEffect
        while (true) {
            delay(44L)
            val next = (head + 1) % samples.size
            samples[next] = maxOf(level.coerceIn(0f, 1f), samples[head] * 0.74f)
            head = next
        }
    }
    Column(
        modifier = modifier.clickable(onClickLabel = stringResource(R.string.voice_type), role = Role.Button, onClick = onType),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(54.dp)) {
            val count = (size.width / 5.dp.toPx()).roundToInt().coerceIn(1, samples.size)
            val pitch = size.width / count
            val radius = minOf(pitch * 0.29f, 1.65.dp.toPx())
            val latest = head
            for (i in 0 until count) {
                val weight = 1f - i.toFloat() / count
                val sample = if (reduced) 0f else samples[(latest - i + samples.size) % samples.size]
                val x = pitch * (i + 0.5f)
                val height = (sample * 5f).roundToInt()
                val pulse = if (reduced) 0f else (1f + cos((i - latest) * 0.2464f)) * 0.12f
                val tint = if (i < 3 && height > 0) Color.White else accent
                val opacity = (0.25f + pulse + weight * 0.31f + sample * 0.5f).coerceAtMost(1f)
                for (j in -height..height) {
                    drawCircle(
                        color = tint,
                        alpha = opacity * (1f - abs(j) * 0.055f),
                        radius = radius,
                        center = Offset(if (right) size.width - x else x, center.y + j * 4.5.dp.toPx()),
                    )
                }
            }
        }
        BasicText(
            text = if (spoken.isEmpty()) AnnotatedString(stringResource(R.string.prompt_listening)) else spoken,
            style = MaterialTheme.typography.bodyLarge.copy(
                color = if (spoken.isEmpty()) AssistantSecondaryColor else AssistantUserBubbleFg,
                fontSize = if (state.isSideDocked) 15.sp else 17.sp,
                lineHeight = 21.sp,
                textAlign = TextAlign.Center,
            ),
            maxLines = 3,
            overflow = TextOverflow.StartEllipsis,
        )
    }
}

@Composable
internal fun ListeningActions(
    onType: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(modifier) {
        GooseButton(stringResource(R.string.voice_type), onType) {
            Canvas(Modifier.size(20.dp)) {
                val u = size.width / 20f
                drawRoundRect(Color.White, Offset(u, 3f * u), Size(18f * u, 14f * u), CornerRadius(3f * u), style = Stroke(1.5f * u))
                for (x in 0..3) for (y in 0..1) {
                    drawCircle(Color.White, 0.87f * u, Offset((4.6f + x * 3.6f) * u, (6.7f + y * 3.25f) * u))
                }
                drawLine(Color.White, Offset(6f * u, 13.4f * u), Offset(14f * u, 13.4f * u), 1.6f * u, StrokeCap.Round)
            }
        }
        GooseButton(stringResource(R.string.voice_stop), onStop, accent) { StopGlyph(Color.Black) }
    }
}

@Composable
internal fun GooseButton(
    label: String,
    action: () -> Unit,
    fill: Color = AssistantHeaderPillFill,
    modifier: Modifier = Modifier,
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
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = action)
            .padding(5.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(fill, CircleShape),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

@Composable
internal fun SideExpandButton(modifier: Modifier, onExpand: () -> Unit) {
    GooseButton(stringResource(R.string.digital_assistant_open_chat), onExpand, modifier = modifier) {
        Canvas(Modifier.size(17.dp)) {
            val u = size.width / 16f
            for (sign in listOf(-1f, 1f)) {
                val p = center + Offset(sign * 5f * u, -sign * 5f * u)
                for (v in listOf(Offset(-4f, 0f), Offset(0f, 4f), Offset(-3.5f, 3.5f))) {
                    drawLine(Color.White, p, p + v * (sign * u), 1.55f * u, StrokeCap.Round)
                }
            }
        }
    }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BottomBlackSpaceContent(
    history: AssistantHistory,
    runtime: Runtime,
    onOpenFullDeck: () -> Unit,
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
) {
    AssistantBlackSpaceTheme {
        var planExpanded by remember { mutableStateOf(false) }
        var toolExpanded by remember { mutableStateOf(false) }

        val isBusy = state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true
        if (state.mode == PresentationMode.Listening) {
            val voice = modifier.fillMaxWidth().padding(horizontal = 8.dp).layout { measurable, constraints ->
                val body = measurable.measure(constraints)
                val height = minOf(constraints.maxHeight, body.height + 88.dp.roundToPx())
                layout(body.width, height) { body.placeRelative(0, (height - body.height) / 2) }
            }
            VoiceInputPanel(state, onEditVoice, onFinishListening, voice)
            return@AssistantBlackSpaceTheme
        }
        val tab = history.tab
        val message = tab?.chat?.state?.messages?.lastOrNull()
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
        LaunchedEffect(message?.id, state.content.approval?.id) {
            planExpanded = false
            toolExpanded = false
        }

        Column(modifier = modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .layout { measurable, constraints ->
                        val body = measurable.measure(constraints)
                        layout(body.width, body.height) {
                            val alpha = (1f - keyboardProgress() * 1.5f).coerceIn(0f, 1f)
                            if (alpha > 0f) body.placeRelativeWithLayer(0, 0) { this.alpha = alpha }
                        }
                    }
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val content = state.content
                val controls = content.deviceControlBanner?.active == true
                val hasStatus = controls || content.planSteps.isNotEmpty() ||
                    content.activeToolStep != null ||
                    content.choices.isNotEmpty()
                val listModifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 24.dp)
                if (content.approval != null || content.micDenied && last == null && !content.agentUnavailable) {
                    Column(listModifier.verticalScroll(rememberScrollState())) {
                        if (state.content.approval != null) {
                            val approval = state.content.approval
                            ApprovalBubbleCard(
                                title = approval.title,
                                detail = approval.detail,
                                allowAlways = approval.allowAlways,
                                onApprove = onApprove,
                            )
                        } else if (state.content.micDenied) {
                            AssistantBubbleSurface {
                                BasicText(
                                    text = stringResource(R.string.digital_assistant_mic_denied),
                                    style = TextStyle(fontSize = 11.5.sp, lineHeight = 15.5.sp, color = AssistantSecondaryColor),
                                )
                            }
                        }
                    }
                } else if (last == null && !hasStatus && content.body.isBlank()) {
                    if (!state.showsThinking && !content.agentUnavailable && content.agentError == null) {
                        CompactEmptyStage(onQuickSend = onSubmitInput)
                    }
                } else {
                    AssistantHistoryList(
                        history = history,
                        runtime = runtime,
                        onOpenFullDeck = onOpenFullDeck,
                        onOpenSettings = onOpenSettings,
                        onSelection = { onImpulse(resultKey, true) },
                        modifier = listModifier,
                        footer = if (!hasStatus && last != null) null else ({
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (controls) {
                                    AssistantVirtualScreens(runtime.deviceControl)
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
                                if (last == null && content.body.isNotBlank()) {
                                    AssistantBubbleSurface {
                                        MarkdownContent(content.body)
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
                        }),
                    )
                }

                if (!isBusy && content.approval == null &&
                    (content.agentUnavailable || content.agentError != null)
                ) {
                    AssistantBubbleSurface {
                        BasicText(
                            text = content.agentError?.let { failureText(it) } ?: stringResource(R.string.digital_assistant_no_agent),
                            style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, color = AssistantErrColor),
                            modifier = Modifier.heightIn(max = 86.dp).verticalScroll(rememberScrollState()),
                        )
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

            Column(Modifier.onSizeChanged { onComposerHeightChanged(it.height) }) {
                ThinkingIndicator(state.showsThinking)
                CompactPromptComposerRow(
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
internal fun AssistantBubbleSurface(
    fillWidth: Boolean = true,
    shape: RoundedCornerShape = DeckBubbleShape.shape(isUser = false, connectTop = false, connectBottom = false),
    content: @Composable () -> Unit,
) {
    Surface(
        shape = shape,
        color = AssistantCardFill,
        border = BorderStroke(1.dp, AssistantBorder),
        modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(IntrinsicSize.Max),
    ) {
        Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            content()
        }
    }
}

@Composable
internal fun PetrBadge(modifier: Modifier) {
    val ink = Color(0xFFD8C8FF)
    BasicText(
        text = stringResource(R.string.digital_assistant_petr_name),
        modifier = modifier
            .background(Color(0xFF17131F), CircleShape)
            .border(1.dp, ink.copy(alpha = 0.55f), CircleShape)
            .padding(horizontal = 5.dp, vertical = 3.dp),
        style = Mono.copy(fontWeight = FontWeight.SemiBold, fontSize = 9.sp, lineHeight = 12.sp, color = ink, textAlign = TextAlign.Center),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ThinkingIndicator(visible: Boolean) {
    val duration = if (LocalReduceMotion.current) 0 else 140
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(duration), Alignment.Bottom) + fadeIn(tween(duration)),
        exit = shrinkVertically(tween(duration), Alignment.Bottom) + fadeOut(tween(duration)),
    ) {
        Box(Modifier.padding(bottom = 5.dp)) { CompactThinkingPill() }
    }
}

@Composable
private fun CompactThinkingPill() {
    Row(
        modifier = Modifier
            .clip(DeckBubbleShape.shape(false, false, false))
            .background(AssistantCardFill)
            .border(1.dp, AssistantBorder, DeckBubbleShape.shape(false, false, false))
            .padding(horizontal = 10.dp, vertical = 7.dp),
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
    val pocket = state.isSideDocked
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
        if (trimmed.isNotEmpty()) onSubmitInput(trimmed)
    }
    val hasText = inputText.isNotBlank()
    val accent = MaterialTheme.colorScheme.primary
    val reduced = LocalReduceMotion.current
    val shape = RoundedCornerShape(25.dp)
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
            .clip(shape)
            .background(AssistantPromptFill)
            .border(1.dp, pillBorder, shape)
            .padding(start = 16.dp, end = 1.dp, top = 1.dp, bottom = 1.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        BasicTextField(
            value = inputText,
            onValueChange = onInputChanged,
            maxLines = if (pocket) 5 else 3,
            textStyle = fieldStyle.copy(color = AssistantUserBubbleFg),
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (hasText && !listening) onSubmit() }),
            onTextLayout = { focusSync.onTextLaidOut(inputText) },
            modifier = Modifier
                .weight(1f)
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
                .padding(5.dp)
                .graphicsLayer {
                    val scale = (1f + smoothVoiceFrac * 0.12f) * pressScale
                    scaleX = scale
                    scaleY = scale
                }
                .background(orbBg, RoundedCornerShape(orbCorner)),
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
                    else -> MicGlyph(accent)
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
