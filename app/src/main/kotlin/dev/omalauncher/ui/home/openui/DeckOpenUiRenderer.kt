package dev.omalauncher.ui.home.openui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.compose.OpenUIActionEvent
import com.openui.compose.OpenUIView
import com.openui.compose.openUIActions
import com.openui.compose.rememberOpenUIState
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIErrorSeverity
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.voice.ApprovalMode
import dev.omalauncher.voice.OpenUiBlockKey
import kotlinx.coroutines.launch

internal fun hasFatalOpenUiError(
    source: String,
    errors: List<OpenUIError>,
    isStreaming: Boolean,
): Boolean {
    if (isStreaming) return false
    if (source.isBlank()) return true
    return errors.any { it.severity != OpenUIErrorSeverity.Warning && it.code.wire in FATAL_CODES }
}

private val FATAL_CODES = setOf("missing-root", "parse-error", "unknown-component", "size-limit", "depth-limit")

@Composable
internal fun DeckOpenUiBubble(
    blockKey: OpenUiBlockKey,
    source: String,
    isStreaming: Boolean,
    savedStateJson: String?,
    collapsedSummary: String?,
    approvalMode: ApprovalMode,
    bubbleShape: Shape,
    bubbleFill: Color,
    bubbleBorder: Color,
    onSaveState: (String) -> Unit,
    onCollapse: (String) -> Unit,
    onExpand: () -> Unit,
    onContinueConversation: (String) -> Unit,
    onRunPhone: suspend (String, List<String>) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val reducedMotion = remember(context) { isSystemReducedMotion(context) }
    val uriHandler = LocalUriHandler.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val initialJson = remember(blockKey) { savedStateJson }
    val openUiState = rememberOpenUIState(initialJson)
    var lastErrors by remember(blockKey) { mutableStateOf<List<OpenUIError>>(emptyList()) }
    var runningPhone by remember(blockKey) { mutableStateOf(false) }
    var pendingConfirm by remember(blockKey) { mutableStateOf<RunPhone?>(null) }

    fun executePhone(req: RunPhone) {
        if (runningPhone) return
        runningPhone = true
        scope.launch {
            try {
                onRunPhone(req.command, req.args)
            } finally {
                runningPhone = false
            }
        }
    }

    val actionHandlers =
        remember(blockKey, approvalMode) {
            openUIActions {
                on(CollapseAction) { act ->
                    val label = act.summary.trim()
                    if (label.isNotEmpty()) onCollapse(label)
                }
                on(RunPhoneAction) { act ->
                    when (DeckOpenUiActions.evaluatePhoneCommand(act.command, act.args, act.confirm, approvalMode)) {
                        OpenUiPhoneDecision.Allow -> executePhone(act)
                        OpenUiPhoneDecision.RequireConfirm -> pendingConfirm = act
                        OpenUiPhoneDecision.Deny -> Unit
                    }
                }
            }
        }

    val showFallback = hasFatalOpenUiError(source, lastErrors, isStreaming)
    val animatedBorder by animateColorAsState(
        targetValue = if (isStreaming) scheme.primary else bubbleBorder,
        animationSpec = DeckOpenUiMotion.effectsStandard(reducedMotion),
        label = "openUiStreamBorder",
    )

    CompositionLocalProvider(
        LocalDeckOpenUiBusy provides runningPhone,
        LocalOpenUiReducedMotion provides reducedMotion,
    ) {
        AnimatedContent(
            targetState = collapsedSummary,
            modifier = modifier.animateContentSize(DeckOpenUiMotion.sizeExpressive(reducedMotion)),
            transitionSpec = {
                if (reducedMotion) {
                    ContentTransform(
                        fadeIn(DeckOpenUiMotion.effectsFast(true)),
                        fadeOut(DeckOpenUiMotion.effectsFast(true)),
                    )
                } else {
                    ContentTransform(
                        targetContentEnter =
                            fadeIn(DeckOpenUiMotion.effectsStandard(false)) +
                                scaleIn(DeckOpenUiMotion.spatialExpressive(false), initialScale = 0.94f),
                        initialContentExit =
                            fadeOut(DeckOpenUiMotion.effectsFast(false)) +
                                scaleOut(DeckOpenUiMotion.effectsFast(false), targetScale = 0.96f),
                    )
                }
            },
            label = "openUiMorphShell",
        ) { summary ->
            if (summary != null) {
                DeckOpenUiCollapsedPill(
                    summary = summary,
                    onClick = {
                        runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        onExpand()
                    },
                )
            } else {
                Surface(
                    modifier = Modifier.widthIn(max = 324.dp).fillMaxWidth(),
                    shape = bubbleShape,
                    color = bubbleFill,
                    contentColor = scheme.onSurface,
                    border = BorderStroke(1.dp, animatedBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        if (showFallback) {
                            DeckOpenUiFallback(source = source)
                        } else {
                            OpenUIView(
                                source = source,
                                isStreaming = isStreaming,
                                library = DeckOpenUiLibrary,
                                modifier = Modifier.fillMaxWidth(),
                                state = openUiState,
                                actions = actionHandlers,
                                onAction = { event ->
                                    when (event) {
                                        is OpenUIActionEvent.ContinueConversation -> {
                                            val prompt = DeckOpenUiActions.formatContinuePrompt(event)
                                            if (prompt.isNotEmpty()) onContinueConversation(prompt)
                                        }
                                        is OpenUIActionEvent.OpenUrl -> {
                                            if (DeckOpenUiActions.isAllowedUrl(event.url)) {
                                                runCatching { uriHandler.openUri(event.url) }
                                            }
                                        }
                                        is OpenUIActionEvent.Custom -> Unit
                                    }
                                },
                                onError = { errs -> lastErrors = errs },
                                onStateUpdate = { onSaveState(openUiState.toJson()) },
                            )
                        }

                        pendingConfirm?.let { req ->
                            val denyInteraction = remember { MutableInteractionSource() }
                            val allowInteraction = remember { MutableInteractionSource() }
                            val cmdLabel =
                                if (req.args.isEmpty()) req.command else "${req.command} ${req.args.joinToString(" ")}"
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(scheme.onSurface.copy(alpha = 0.06f))
                                        .border(1.dp, scheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                BasicText(
                                    stringResource(R.string.deck_openui_confirm_run, cmdLabel),
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.sp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .heightIn(min = 34.dp)
                                                .openUiPressable(denyInteraction)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(scheme.onSurface.copy(alpha = 0.08f))
                                                .clickable(interactionSource = denyInteraction, indication = null) {
                                                    pendingConfirm = null
                                                }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        BasicText(
                                            stringResource(R.string.deck_deny),
                                            style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.2.sp, fontWeight = FontWeight.SemiBold),
                                        )
                                    }
                                    Box(
                                        modifier =
                                            Modifier
                                                .heightIn(min = 34.dp)
                                                .openUiPressable(allowInteraction)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(scheme.primary)
                                                .clickable(interactionSource = allowInteraction, indication = null) {
                                                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                                                    pendingConfirm = null
                                                    executePhone(req)
                                                }
                                                .padding(horizontal = 11.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        BasicText(
                                            stringResource(R.string.deck_allow),
                                            style = Mono.copy(color = scheme.onPrimary, fontSize = 11.2.sp, fontWeight = FontWeight.Bold),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckOpenUiCollapsedPill(
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier =
            modifier
                .widthIn(max = 324.dp)
                .heightIn(min = 40.dp)
                .openUiPressable(interaction)
                .clip(CircleShape)
                .background(scheme.tertiary.copy(alpha = 0.14f))
                .border(1.dp, scheme.tertiary.copy(alpha = 0.38f), CircleShape)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OpenUiCheckGlyph(progress = 1f, color = scheme.tertiary, size = 13.dp, strokeWidth = 2.1.dp)
        BasicText(
            summary,
            modifier = Modifier.weight(1f, fill = false),
            style = Mono.copy(color = scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            stringResource(R.string.deck_openui_expand),
            style = MonoCode.copy(color = scheme.tertiary, fontSize = 10.8.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

@Composable
private fun DeckOpenUiFallback(
    source: String,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    BasicText(
        source,
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(scheme.surfaceContainerLowest)
                .padding(10.dp),
        style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.5.sp),
    )
}
