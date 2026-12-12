package dev.omalauncher.ui.home.openui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.compose.OpenUIActionEvent
import com.openui.compose.OpenUILibrary
import com.openui.compose.OpenUISession
import com.openui.compose.OpenUIStateSnapshot
import com.openui.compose.OpenUIView
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIErrorSeverity
import com.openui.lang.OpenUIInternalApi
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.voice.ApprovalMode
import dev.omalauncher.voice.OpenUiBlockKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext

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

@OptIn(OpenUIInternalApi::class)
@Stable
internal class OpenUiSessionPool(
    private val library: OpenUILibrary = DeckOpenUiLibrary,
    private val maxEntries: Int = 24,
    private val sessionContext: CoroutineContext = Dispatchers.Main.immediate,
) {
    internal class EntryCallbacks(
        var onAction: (OpenUIActionEvent) -> Unit = {},
        var onError: (List<OpenUIError>) -> Unit = {},
        var onStateUpdate: (OpenUIStateSnapshot) -> Unit = {},
    )

    internal class Entry(
        val key: OpenUiBlockKey,
        val session: OpenUISession,
        val callbacks: EntryCallbacks,
        var lastSource: String,
        var lastStreaming: Boolean,
        var lastErrors: List<OpenUIError>,
        var snapshot: String?,
    )

    private val entries = LinkedHashMap<OpenUiBlockKey, Entry>(16, 0.75f, true)

    var createCount: Int = 0
        private set

    var updateCount: Int = 0
        private set

    val size: Int get() = entries.size

    fun acquire(
        key: OpenUiBlockKey,
        source: String,
        isStreaming: Boolean,
        savedStateJson: String?,
        onAction: (OpenUIActionEvent) -> Unit,
        onError: (List<OpenUIError>) -> Unit,
        onStateUpdate: (OpenUIStateSnapshot) -> Unit,
    ): Entry {
        val existing = entries[key]
        if (existing != null && existing.snapshot != savedStateJson) {
            entries.remove(key)
            existing.release()
        } else if (existing != null) {
            existing.callbacks.onAction = onAction
            existing.callbacks.onError = onError
            existing.callbacks.onStateUpdate = onStateUpdate
            if (existing.lastSource != source || existing.lastStreaming != isStreaming) {
                existing.lastSource = source
                existing.lastStreaming = isStreaming
                existing.session.update(source, isStreaming)
                existing.lastErrors = existing.session.errors
                updateCount++
            }
            return existing
        }

        val callbacks =
            EntryCallbacks(
                onAction = onAction,
                onError = onError,
                onStateUpdate = onStateUpdate,
            )
        val initialSnapshot =
            savedStateJson
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { OpenUIStateSnapshot.fromJson(it) }.getOrNull() }
        var holder: Entry? = null
        val session =
            OpenUISession(
                library = library,
                initialState = initialSnapshot,
                onAction = { ev -> callbacks.onAction(ev) },
                onError = { errs ->
                    holder?.lastErrors = errs
                    callbacks.onError(errs)
                },
                onStateUpdate = { snap ->
                    val json = snap.toJson()
                    val current = holder
                    if (current != null && current.snapshot != json) {
                        current.snapshot = json
                        callbacks.onStateUpdate(snap)
                    }
                },
                coroutineContext = sessionContext,
            )
        val entry =
            Entry(
                key = key,
                session = session,
                callbacks = callbacks,
                lastSource = source,
                lastStreaming = isStreaming,
                lastErrors = emptyList(),
                snapshot = savedStateJson,
            )
        holder = entry
        session.update(source, isStreaming)
        entry.lastErrors = session.errors
        entries[key] = entry
        createCount++
        updateCount++
        evictOverflow()
        return entry
    }

    private fun Entry.release() {
        callbacks.onStateUpdate = {}
        callbacks.onAction = {}
        callbacks.onError = {}
        runCatching { session.deactivate() }
    }

    fun retainMessageIds(liveMessageIds: Set<String>) {
        if (entries.isEmpty()) return
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key.messageId !in liveMessageIds) {
                e.value.release()
                it.remove()
            }
        }
    }

    fun clear() {
        for (entry in entries.values) {
            entry.release()
        }
        entries.clear()
    }

    private fun evictOverflow() {
        while (entries.size > maxEntries) {
            val eldest = entries.entries.iterator().next()
            eldest.value.release()
            entries.remove(eldest.key)
        }
    }
}

internal val LocalOpenUiSessionPool = compositionLocalOf<OpenUiSessionPool?> { null }

@OptIn(OpenUIInternalApi::class)
@Composable
internal fun DeckOpenUiBubble(
    blockKey: OpenUiBlockKey,
    interaction: CardInteraction,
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
    onContinueConversation: (OpenUiContinueSubmission) -> Unit,
    onRunPhone: suspend (String, List<String>) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = LocalOpenUiReducedMotion.current
    val uriHandler = LocalUriHandler.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val sharedPool = LocalOpenUiSessionPool.current
    val fallbackPool = remember(sharedPool) { if (sharedPool == null) OpenUiSessionPool() else null }
    if (fallbackPool != null) {
        DisposableEffect(fallbackPool) {
            onDispose { fallbackPool.clear() }
        }
    }
    val pool = sharedPool ?: fallbackPool!!
    val context = androidx.compose.ui.platform.LocalContext.current
    fun executePhone(req: RunPhone, confirmed: Boolean = false) {
        if (!interaction.begin(req, confirmed)) return
        scope.launch {
            try {
                if (interaction.valid && !onRunPhone(req.command, req.args)) {
                    android.widget.Toast.makeText(context, R.string.deck_tool_failed, android.widget.Toast.LENGTH_SHORT).show()
                }
            } finally {
                interaction.finish()
            }
        }
    }

    val handleAction: (OpenUIActionEvent) -> Unit = action@{ event ->
        if (!interaction.valid || interaction.running || interaction.pending != null) return@action
        when (event) {
            is OpenUIActionEvent.ContinueConversation -> {
                DeckOpenUiActions.formatContinueSubmission(event)?.let(onContinueConversation)
            }
            is OpenUIActionEvent.OpenUrl -> {
                if (DeckOpenUiActions.isAllowedUrl(event.url)) {
                    runCatching { uriHandler.openUri(event.url) }
                }
            }
            is OpenUIActionEvent.Custom -> {
                when (val decoded = DeckOpenUiActions.decodeCustomAction(event)) {
                    is DeckOpenUiCustomAction.CollapseCard -> onCollapse(decoded.summary)
                    is DeckOpenUiCustomAction.RunPhoneCommand -> {
                        val act = decoded.request
                        when (DeckOpenUiActions.evaluatePhoneCommand(act.command, act.args, act.confirm, approvalMode)) {
                            OpenUiPhoneDecision.Allow -> executePhone(act)
                            OpenUiPhoneDecision.RequireConfirm -> interaction.ask(act)
                            OpenUiPhoneDecision.Deny ->
                                android.widget.Toast.makeText(context, R.string.deck_tool_failed, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    null -> Unit
                }
            }
        }
    }

    val borderColor =
        rememberLazyAnimatedColor(
            target = if (isStreaming) scheme.primary else bubbleBorder,
            reduced = reducedMotion,
            spec = DeckOpenUiMotion.effectsStandard(false),
        )
    val changeGlow = remember(interaction) { androidx.compose.animation.core.Animatable(0f) }
    var previousRevision by remember(interaction) { mutableStateOf(interaction.revision) }
    LaunchedEffect(interaction.revision, reducedMotion) {
        if (previousRevision == interaction.revision) return@LaunchedEffect
        previousRevision = interaction.revision
        if (!reducedMotion && !isStreaming) {
            changeGlow.snapTo(0.52f)
            changeGlow.animateTo(0f, androidx.compose.animation.core.tween(340))
        }
    }

    val initialSummary = remember(blockKey) { collapsedSummary }
    val collapseAnimated = remember(blockKey) { BooleanArray(1) }
    if (!collapseAnimated[0] && collapsedSummary != initialSummary) collapseAnimated[0] = true

    val blockKeyTag = remember(blockKey) { "${blockKey.messageId}:${blockKey.blockIndex}" }

    @Composable
    fun RenderShellContent(summary: String?) {
        if (summary != null) {
            DeckOpenUiCollapsedPill(
                summary = summary,
                onClick = {
                    runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    onExpand()
                },
            )
        } else {
            var lastErrors by remember(blockKey) { mutableStateOf<List<OpenUIError>>(emptyList()) }
            val handleError: (List<OpenUIError>) -> Unit = { errs -> lastErrors = errs }
            val handleStateUpdate: (OpenUIStateSnapshot) -> Unit = { snap -> onSaveState(snap.toJson()) }
            val entry =
                remember(pool, blockKey, source, isStreaming, savedStateJson) {
                    pool.acquire(
                        key = blockKey,
                        source = source,
                        isStreaming = isStreaming,
                        savedStateJson = savedStateJson,
                        onAction = handleAction,
                        onError = handleError,
                        onStateUpdate = handleStateUpdate,
                    )
                }
            SideEffect {
                entry.callbacks.onAction = handleAction
                entry.callbacks.onError = handleError
                entry.callbacks.onStateUpdate = handleStateUpdate
            }
            val effectiveErrors = if (lastErrors.isNotEmpty()) lastErrors else entry.lastErrors
            val showFallback = hasFatalOpenUiError(source, effectiveErrors, isStreaming)

            Surface(
                modifier = Modifier.widthIn(max = 324.dp).fillMaxWidth(),
                shape = bubbleShape,
                color = bubbleFill,
                contentColor = scheme.onSurface,
                border = BorderStroke(1.dp, borderColor),
            ) {
                Column(
                    modifier = Modifier.drawWithCache {
                        val outline = bubbleShape.createOutline(size, layoutDirection, this)
                        val stroke = Stroke(2.dp.toPx())
                        onDrawWithContent {
                            drawContent()
                            val glow = changeGlow.value
                            if (glow > 0f) drawOutline(outline, scheme.primary, alpha = glow, style = stroke)
                        }
                    }.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    if (showFallback) {
                        DeckOpenUiFallback(source = source)
                    } else {
                        OpenUIView(
                            session = entry.session,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    interaction.pending?.let { req ->
                        DeckOpenUiConfirmBanner(
                            request = req,
                            onDeny = { interaction.deny(req) },
                            onAllow = {
                                runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                                executePhone(req, confirmed = true)
                            },
                        )
                    }
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalDeckOpenUiBusy provides interaction.running,
        LocalOpenUiBlockKey provides blockKeyTag,
    ) {
        if (!collapseAnimated[0]) {
            Box(modifier = modifier) {
                RenderShellContent(collapsedSummary)
            }
        } else {
            val transitionState = remember(blockKey) { MutableTransitionState(initialSummary) }
            transitionState.targetState = collapsedSummary
            val transition = rememberTransition(transitionState, label = "openUiMorphShell")
            transition.AnimatedContent(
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
            ) { summary ->
                RenderShellContent(summary)
            }
        }
    }
}

private val ConfirmBannerShape = RoundedCornerShape(10.dp)
private val ConfirmBtnShape = RoundedCornerShape(8.dp)

@Composable
private fun DeckOpenUiConfirmBanner(
    request: RunPhone,
    onDeny: () -> Unit,
    onAllow: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val denyInteraction = remember { MutableInteractionSource() }
    val allowInteraction = remember { MutableInteractionSource() }
    val cmdLabel =
        if (request.args.isEmpty()) request.command else "${request.command} ${request.args.joinToString(" ")}"
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(ConfirmBannerShape)
                .background(scheme.onSurface.copy(alpha = 0.06f))
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.5f), ConfirmBannerShape)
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
                        .clip(ConfirmBtnShape)
                        .background(scheme.onSurface.copy(alpha = 0.08f))
                        .clickable(interactionSource = denyInteraction, indication = null, onClick = onDeny)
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
                        .clip(ConfirmBtnShape)
                        .background(scheme.primary)
                        .clickable(interactionSource = allowInteraction, indication = null, onClick = onAllow)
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
                .clip(ConfirmBannerShape)
                .background(scheme.surfaceContainerLowest)
                .padding(10.dp),
        style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.5.sp),
    )
}
