package dev.omalauncher.digitalassistant.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.bridge.AssistantAgentBridge
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DeckStage
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.vis.VisKeyboardPolicy
import dev.omalauncher.digitalassistant.vis.hasOtherHome
import dev.omalauncher.digitalassistant.vis.otherHomeActive
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.AgentDeckMode
import dev.omalauncher.ui.home.AgentDeckView
import dev.omalauncher.ui.home.DECK_HEADER_HEIGHT
import dev.omalauncher.ui.home.DeckWindowActions
import dev.omalauncher.ui.home.LocalPromptMotion
import dev.omalauncher.ui.home.PromptAttachSheet
import dev.omalauncher.ui.home.PromptBar
import dev.omalauncher.ui.home.PromptFlightOverlay
import dev.omalauncher.ui.home.PromptMotion
import dev.omalauncher.ui.home.deckMeasuredImeBottom
import dev.omalauncher.ui.home.pasteFromClipboard
import dev.omalauncher.ui.home.shouldClearPromptFocusImmediately
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.settings.SettingsPages
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun deckRevealBounds(
    size: Size,
    progress: Float,
    edge: DockEdge,
    centerY: Float,
    pocketWidth: Float,
    pocketHeight: Float,
    bar: Float,
    density: Float,
): Rect {
    val bottom = edge == DockEdge.Bottom
    val rest = 1f - progress
    val width = if (bottom) size.width else size.width - (size.width - pocketWidth) * rest
    val start = if (bottom) size.height - bar + 18f * density else centerY - pocketHeight * .5f
    val end = if (bottom) size.height else centerY + pocketHeight * .5f
    val top = start * rest
    val height = end * rest + size.height * progress - top
    val pad = (if (bottom) 18f else 32f) * density * rest
    return Rect(
        Offset(if (edge == DockEdge.Right) size.width - width else -pad, top),
        Size(width + pad * (if (bottom) 2f else 1f), height),
    )
}

internal fun hasDeckArrowRoom(side: Boolean, heightDp: Float): Boolean = !side || heightDp >= 128f

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantDeckScreen(
    runtime: Runtime,
    controller: AssistantController,
    stage: AssistantStageState,
    bridge: AssistantAgentBridge,
    editorReady: Boolean,
    direct: Boolean = false,
    live: dev.omalauncher.voice.live.PetrCall? = null,
) {
    val context = LocalContext.current
    val state by controller.state.collectAsState()
    val otherHome = direct || otherHomeActive(state.visible, state.activationSeq, confirmed = true)
    val viewer by runtime.deviceControl.viewerVisible.collectAsState()
    val reduced = LocalReduceMotion.current || dev.omalauncher.ui.isAnimatorScaleZero(context)
    val progress = remember { Animatable(if (state.deck == DeckStage.Full) 1f else 0f) }
    val settings = remember { mutableStateListOf<SettingsPage>() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val motion = remember { PromptMotion() }
    val active = runtime.agentHub.activeTab
    val history = remember(active, active?.chat?.epoch) { stage.history(active) }
    val openingHistory = remember { history }
    val full = state.deck == DeckStage.Full
    val canFocus = otherHome && settings.isEmpty() && !viewer && state.deck != DeckStage.Closing
    val inputAllowed = full && editorReady && canFocus
    val allowed by rememberUpdatedState(inputAllowed)
    val screen = remember(state.dock) { stage.origin }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val heldIme = remember { Animatable(if (state.inputRequested) screen.imeBottom.toFloat() else 0f) }
    LaunchedEffect(editorReady, state.inputRequested, full) {
        if (!state.inputRequested) heldIme.snapTo(0f)
        if (heldIme.value == 0f || !editorReady || !full) return@LaunchedEffect
        val bottom = withTimeoutOrNull(VisKeyboardPolicy.HIDE_TIMEOUT_MILLIS) {
            snapshotFlow { ime.getBottom(density) }.first { it > 0 }
        } ?: 0
        if (!reduced && bottom < heldIme.value) {
            heldIme.animateTo(bottom.toFloat(), spring(dampingRatio = 1f, stiffness = 620f))
        }
        heldIme.snapTo(0f)
    }
    if (settings.lastOrNull() == SettingsPage.Settings && WindowInsets.isImeVisible) {
        LaunchedEffect(Unit) { keyboard?.hide() }
    }
    val initialPosition = remember {
        val scroll = history.scroll
        if (history.replyAnchor == null && scroll.canScrollForward) {
            scroll.layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.key to it.offset }
        } else null
    }
    fun releaseInput() {
        focus.clearFocus(force = true)
        keyboard?.hide()
        controller.requestTextInput(false)
        if (bridge.isListening) bridge.saveListening()
    }
    fun open(page: SettingsPage) {
        if (!allowed || settings.isNotEmpty() || !bridge.acceptsContext) return
        releaseInput()
        settings.add(page)
    }
    fun close() {
        releaseInput()
        controller.collapseDeck()
    }
    BackHandler {
        if (bridge.isListening || state.inputRequested) releaseInput() else close()
    }
    LaunchedEffect(state.deck, otherHome, viewer, reduced) {
        val phase = state.deck
        if (!otherHome || viewer) {
            if (phase != DeckStage.Closing) {
                close()
                return@LaunchedEffect
            }
        }
        if (phase != DeckStage.Opening && phase != DeckStage.Closing) return@LaunchedEffect
        val opening = phase == DeckStage.Opening
        val goal = if (opening) 1f else 0f
        if (reduced || viewer || !otherHome) progress.snapTo(goal)
        else progress.animateTo(goal, spring(dampingRatio = 1f, stiffness = if (opening) 360f else 620f))
        controller.finishDeckTransition(phase, opening && (direct || context.hasOtherHome()))
    }
    val actions = remember(history, bridge) {
        val epoch = active?.chat?.epoch
        DeckWindowActions(
            settings = { open(SettingsPage.Settings) },
            canAct = { tab ->
                allowed && settings.isEmpty() && tab === active && tab === runtime.agentHub.activeTab &&
                    tab.chat.epoch == epoch && bridge.acceptsContext
            },
            submit = bridge::submitDeckAction,
            menu = { tab, dismiss ->
                AssistantMenuItems(runtime, tab, dismiss) { open(SettingsPage.Linux) }
            },
            initialPosition = initialPosition.takeIf { history === openingHistory },
        )
    }
    CompositionLocalProvider(
        LocalReduceMotion provides reduced,
        LocalPromptMotion provides motion,
    ) {
        val colors = LocalNothingSurfaceColors.current
        Box(Modifier.fillMaxSize().graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            if (p < 1f) {
                val bounds = deckRevealBounds(
                    size, p, state.dock, size.height * screen.centerY, size.width * screen.width,
                    size.height * screen.height, size.height * screen.bar, this.density,
                )
                clip = true
                shape = RevealShape(bounds, (1f - p) * 28.dp.toPx())
                alpha = if (state.deck == DeckStage.Closing) (p * 1.8f).coerceIn(0f, 1f) else 1f
            } else {
                clip = false
                alpha = 1f
            }
        }.background(colors.backdrop)) {
            val covered = !full || settings.isNotEmpty()
            val source = WindowInsets.imeAnimationSource
            val target = WindowInsets.imeAnimationTarget
            val measuredBottom by remember(ime, source, target, density) {
                derivedStateOf {
                    deckMeasuredImeBottom(ime.getBottom(density), source.getBottom(density), target.getBottom(density))
                }
            }
            val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                .union(WindowInsets(bottom = measuredBottom))
            val overlap = remember(ime, target, insets, density) {
                {
                    val held = heldIme.value.toInt()
                    val visible = if (held > 0) maxOf(held, ime.getBottom(density), target.getBottom(density))
                        else ime.getBottom(density)
                    (visible - insets.getBottom(density)).coerceAtLeast(0)
                }
            }
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(insets)
                    .graphicsLayer {
                        val rest = 1f - progress.value.coerceIn(0f, 1f)
                        if (rest > 0f && state.dock != DockEdge.Bottom) {
                            val right = state.dock == DockEdge.Right
                            transformOrigin = TransformOrigin(if (right) 1f else 0f, 1f)
                            val scale = 1f - (1f - screen.width.coerceIn(0f, 1f)) * rest
                            scaleX = scale
                            scaleY = scale
                            val bottom = size.height + insets.getTop(this)
                            val originBottom = (screen.centerY + screen.height * .5f) * (bottom + insets.getBottom(this))
                            translationY = (originBottom - bottom) * rest
                        } else {
                            scaleX = 1f
                            scaleY = 1f
                            translationY = 0f
                        }
                    }
                    .then(if (covered) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                AgentDeckView(
                    runtime = runtime,
                    hub = runtime.agentHub,
                    glance = runtime.glance,
                    mode = AgentDeckMode.Full,
                    onModeChange = { close() },
                    onOpenApps = null,
                    onOpenAgents = { open(if (runtime.bootstrap.rootfsReady) SettingsPage.Agents else SettingsPage.Linux) },
                    windowActions = actions,
                    imeOverlapPx = overlap,
                    modifier = Modifier.weight(1f).padding(horizontal = EdgeGap).padding(top = EdgeGap)
                        .layout { measurable, constraints ->
                            val deck = measurable.measure(constraints)
                            layout(deck.width, deck.height) {
                                if (deck.height - overlap() >= DECK_HEADER_HEIGHT.roundToPx()) deck.place(0, 0)
                            }
                        },
                )
                key(history) {
                    AssistantPromptBar(
                        runtime, bridge, controller, state, history, canFocus, inputAllowed, actions,
                        modifier = Modifier.offset { IntOffset(0, -overlap()) },
                    ) {
                        open(if (runtime.bootstrap.rootfsReady) SettingsPage.Agents else SettingsPage.Linux)
                    }
                }
            }
            PromptFlightOverlay(motion)
            if (covered) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent().changes.forEach { it.consume() }
                    }
                })
            }
            if (settings.isNotEmpty()) SettingsPages(runtime, settings, 1) { settings.clear() }
        }
        if (direct && !viewer && settings.isEmpty()) AssistantArrival(stage, reduced) {
            dev.omalauncher.digitalassistant.physics.ScreenCornerRadii.uniform(0f)
        }
    }
}

internal data class DeckOrigin(
    val centerY: Float = .5f,
    val width: Float = .9f,
    val height: Float = .3f,
    val bar: Float = .25f,
    val imeBottom: Int = 0,
)

private class RevealShape(private val bounds: Rect, private val radius: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ) = androidx.compose.ui.graphics.Outline.Rounded(
        androidx.compose.ui.geometry.RoundRect(bounds, androidx.compose.ui.geometry.CornerRadius(radius)),
    )
}

@Composable
private fun AssistantPromptBar(
    runtime: Runtime,
    bridge: AssistantAgentBridge,
    controller: AssistantController,
    state: AssistantOverlayState,
    history: AssistantHistory,
    canFocus: Boolean,
    ready: Boolean,
    actions: DeckWindowActions,
    modifier: Modifier,
    setup: () -> Unit,
) {
    val speech = bridge.speech ?: return
    val activity = LocalActivity.current
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val motion = LocalPromptMotion.current
    val reduced = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val tab = history.tab
    val store = remember(tab) { if (tab == null) runtime.deckAttachments(null) else runtime.assistantAttachments(tab) }
    var attach by remember { mutableStateOf(false) }
    val listening = bridge.isListening
    val text = tab?.assistantDraft ?: state.inputText
    val shown = if (listening) {
        val heard = state.content.liveTranscript
        TextFieldValue(heard, TextRange(heard.length))
    } else history.dictation.value(text)
    val target = remember(tab, tab?.approvals?.firstOrNull()) { tab?.let { VoiceSession.AssistantTarget(it) } }
    fun current() = tab != null && target?.isCurrent(runtime.agentHub) == true && actions.canAct(tab)
    fun update(value: TextFieldValue) {
        if (!canFocus || (tab != null && !current())) return
        history.dictation.input(value)
        if (tab != null) tab.assistantDraft = value.text else controller.updateInputText(value.text)
        speech.error = null
    }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    fun submit() {
        if (!ready || listening && !bridge.isListening) return
        if (listening) {
            bridge.finishListening()
            return
        }
        if (tab == null || !runtime.bootstrap.rootfsReady || runtime.voice.voiceAgents.none { it.bin == tab.bin }) {
            setup()
            return
        }
        if (!current() || text != tab.assistantDraft || store.loadingCount > 0) return
        val before = tab.chat.state.messages.lastOrNull { it.role == dev.ai.elements.core.model.Role.USER }?.id
        val queued = tab.busy || tab.queue.isNotEmpty() || tab.approvals.isNotEmpty()
        bridge.submitEditor(text) {
            if (!current() || queued) return@submitEditor
            val last = tab.chat.state.messages.lastOrNull { it.role == dev.ai.elements.core.model.Role.USER }
            if (!reduced && last != null && last.id != before && text.isNotBlank()) motion?.accepted(tab.chat, last.id)
            keyboard?.hide()
            if (shouldClearPromptFocusImmediately(true, ime.getBottom(density))) focus.clearFocus()
        }
    }
    LaunchedEffect(canFocus, state.inputRequested) {
        if (!canFocus) return@LaunchedEffect
        if (state.inputRequested) {
            requester.requestFocus()
            keyboard?.show()
        } else focus.clearFocus()
    }
    LaunchedEffect(ready, ime, density) {
        if (ready) {
            var visible = false
            snapshotFlow { ime.getBottom(density) > 0 }.collect {
                if (visible && !it) focus.clearFocus()
                visible = it
            }
        }
    }
    PromptBar(
        runtime = runtime,
        modifier = modifier,
        focus = requester,
        onFocus = { if (ready && state.inputRequested != it) controller.requestTextInput(it) },
        shown = shown,
        dictation = history.dictation,
        onEdit = { update(it) },
        onClear = { update(TextFieldValue()) },
        onSubmit = { submit() },
        onStop = { if (current()) bridge.stopActiveTurn() },
        hint = when {
            listening -> stringResource(R.string.prompt_listening)
            tab != null -> stringResource(R.string.digital_assistant_ask_hint)
            else -> stringResource(R.string.deck_install_agents)
        },
        speech = speech,
        listening = listening,
        onMic = {
            if (current()) {
                focus.clearFocus()
                keyboard?.hide()
                bridge.startVoiceCapture()
                bridge.denial?.let { speech.error = it }
            } else if (tab == null) setup()
        },
        onEnd = bridge::editListening,
        onCancel = { bridge.stopListening() },
        attachStore = store,
        canAttach = tab != null && runtime.bootstrap.rootfsReady,
        inputEnabled = canFocus,
        canEditQueue = { current() },
        attachSheetOpen = attach,
        onAttach = { if (current() && runtime.bootstrap.rootfsReady) attach = true else setup() },
    )
    if (attach && ready && tab != null && activity != null) {
        fun pick(source: AssistantAttachmentSource) {
            attach = false
            if (current()) AssistantPickActivity.open(activity, runtime, tab, source)
        }
        PromptAttachSheet(
            store = store,
            prootHome = runtime.proot.home,
            initialCaption = text,
            onCaptionChange = { update(TextFieldValue(it, TextRange(it.length))) },
            onPickGallery = { pick(AssistantAttachmentSource.Gallery) },
            onTakePhoto = { pick(AssistantAttachmentSource.Camera) },
            onPickFiles = { pick(AssistantAttachmentSource.Files) },
            onCaptureScreen = null,
            onPasteClipboard = { if (current()) pasteFromClipboard(context, runtime, store, scope) },
            onSendNow = {
                attach = false
                submit()
            },
            onDismiss = { attach = false },
        )
    }
}

@Composable
private fun AssistantMenuItems(
    runtime: Runtime,
    tab: AgentTab,
    dismiss: () -> Unit,
    linux: () -> Unit,
) {
    DeckPill(stringResource(R.string.settings_linux), Modifier.fillMaxWidth()) {
        dismiss()
        linux()
    }
    if (runtime.linuxRunning) {
        DeckPill(stringResource(R.string.deck_attach_files), Modifier.fillMaxWidth()) {
            dismiss()
            runtime.openFiles(tab.activeCwd)
        }
        var expanded by remember { mutableStateOf(false) }
        if (runtime.linuxApps.apps.isNotEmpty()) {
            DeckPill(listOf(stringResource(R.string.onesearch_all_apps), stringResource(R.string.settings_linux)).joinToString(" · "), Modifier.fillMaxWidth()) {
                expanded = !expanded
            }
            if (expanded) for (app in runtime.linuxApps.apps) {
                DeckPill(app.name, Modifier.fillMaxWidth()) {
                    dismiss()
                    if (runtime.linuxRunning && app in runtime.linuxApps.apps) runtime.launch(app)
                }
            }
        }
    }
}

@Composable
internal fun DeckPill(text: String, modifier: Modifier = Modifier, click: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = click), contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier.clip(CircleShape).background(LocalNothingSurfaceColors.current.headerPillFill)
                .border(1.dp, LocalNothingSurfaceColors.current.border, CircleShape).padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                text, Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp),
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 12.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun AssistantSetupAction(runtime: Runtime, settings: () -> Unit) {
    val stopped = runtime.linuxStopped
    DeckPill(stringResource(if (stopped) R.string.linux_start else R.string.settings_title)) {
        if (stopped) runtime.startLinux() else settings()
    }
}
