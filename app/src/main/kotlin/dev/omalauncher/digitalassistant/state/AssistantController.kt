package dev.omalauncher.digitalassistant.state

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

class AssistantController(
    private val prefsStore: AssistantPrefsStore,
) {
    private val initialPrefs = prefsStore.load()
    private val nextFeedId = AtomicLong(1L)

    private val _state = MutableStateFlow(
        AssistantOverlayState(
            visible = false,
            dock = initialPrefs.lastDock,
            lastSideEdge = initialPrefs.lastSideEdge,
            dockYFraction = initialPrefs.dockYFraction,
            mode = PresentationMode.Idle,
            prefs = initialPrefs,
        ),
    )
    val state: StateFlow<AssistantOverlayState> = _state.asStateFlow()

    internal val windowDrawn = MutableStateFlow(false)
    internal val screenGooseDismissed = MutableStateFlow(false)

    val isOverlayActive: Boolean
        get() = _state.value.visible

    fun onSystemActivate(
        trigger: ActivationTrigger = ActivationTrigger.SystemAssist,
        micAvailable: Boolean = true,
    ) {
        _state.update { cur ->
            val fromLauncher = trigger == ActivationTrigger.LauncherScreens
            if (fromLauncher && cur.visible) return@update cur
            if (cur.preserveInteraction && (micAvailable || cur.mode != PresentationMode.Listening) && (trigger == ActivationTrigger.SystemAssist || trigger == ActivationTrigger.VoiceWake)) {
                return@update cur.copy(sideMinimized = false, lastTrigger = trigger)
            }
            val nextMode = when {
                fromLauncher -> PresentationMode.Dialog
                trigger == ActivationTrigger.TaskAlert -> PresentationMode.Speaking
                trigger == ActivationTrigger.DeviceControl -> PresentationMode.Working
                micAvailable -> PresentationMode.Listening
                else -> PresentationMode.Dialog
            }
            val nextInput = !micAvailable && trigger == ActivationTrigger.SystemAssist
            cur.copy(
                visible = true,
                dock = if (fromLauncher) cur.lastSideEdge else cur.dock,
                savedDockBeforeIme = if (fromLauncher) null else cur.savedDockBeforeIme,
                sideMinimized = false,
                screenCoilsOpen = fromLauncher,
                dismissal = null,
                mode = nextMode,
                agentThinking = cur.agentThinking && cur.visible,
                inputRequested = nextInput,
                activationSeq = if (cur.prefs.activationRipple) cur.activationSeq + 1L else cur.activationSeq,
                lastTrigger = trigger,
                voiceSequence = cur.voiceSequence + 1,
                voiceAmplitude = 0f,
                content = cur.content.copy(micDenied = !fromLauncher && !micAvailable, liveTranscript = ""),
            )
        }
    }

    internal suspend fun maintainScreenWindow(request: () -> Boolean) {
        var attempts = 0
        while (!screenGooseDismissed.value) {
            if (!windowDrawn.value) {
                val current = state.first { !it.visible || it.canMoveForScreens }
                if (screenGooseDismissed.value) return
                if (current.visible && !current.isSideDocked) onScreensStarted()
                if (attempts < SCREEN_SHOW_ATTEMPTS) {
                    if (!request()) return
                    attempts++
                    if (withTimeoutOrNull(SCREEN_FRAME_TIMEOUT_MS) { windowDrawn.first { it } } == null) continue
                } else {
                    windowDrawn.first { it }
                }
            }
            if (withTimeoutOrNull(SCREEN_FRAME_TIMEOUT_MS) { windowDrawn.first { !it } } == null) {
                attempts = 0
                windowDrawn.first { !it }
            }
            delay(180L)
        }
    }

    internal fun onScreensStarted() = showScreenCoils(explicit = false)

    internal fun openScreenCoils() = showScreenCoils(explicit = true)

    private fun showScreenCoils(explicit: Boolean) {
        _state.update { cur ->
            if (!cur.visible || cur.dismissRequested || cur.deck != DeckStage.Compact ||
                cur.mode == PresentationMode.Listening || !explicit && !cur.canMoveForScreens
            ) return@update cur
            cur.copy(
                inputRequested = false,
                savedDockBeforeIme = null,
                dock = if (cur.isSideDocked) cur.dock else cur.lastSideEdge,
                sideMinimized = false,
                screenCoilsOpen = true,
                mode = if (cur.mode == PresentationMode.Idle || cur.mode == PresentationMode.Stealth) PresentationMode.Dialog else cur.mode,
            )
        }
    }

    internal fun closeScreenCoils() {
        _state.update { it.copy(screenCoilsOpen = false) }
    }

    internal fun onScreensFinished(coilsOpen: Boolean = false) {
        _state.update { cur ->
            if (cur.launcherDock && cur.visible && cur.isSideDocked &&
                (cur.sideMinimized || coilsOpen || cur.screenCoilsOpen) && cur.canMoveForScreens
            ) cur.dismiss().copy(screenCoilsOpen = false) else cur.copy(screenCoilsOpen = false)
        }
    }

    internal fun prepareCallDeck(edge: DockEdge) {
        _state.update { it.copy(visible = true, dismissal = null, dock = edge, mode = PresentationMode.Dialog,
            deck = DeckStage.Compact, inputRequested = false, sideMinimized = false, screenCoilsOpen = false) }
    }

    internal fun expandDeck(otherHome: Boolean, keyboardConnected: Boolean = false) {
        if (!otherHome) return
        _state.update { cur ->
            if (!cur.visible || cur.dismissRequested || cur.sideMinimized || cur.screenCoilsOpen ||
                cur.deck != DeckStage.Compact || !cur.canExpandWhileTyping(keyboardConnected) ||
                cur.isSideDocked && !cur.showsSidePocket
            ) cur else cur.copy(deck = DeckStage.Opening)
        }
    }

    internal fun collapseDeck() {
        _state.update { cur ->
            if (cur.deck == DeckStage.Compact) cur else cur.copy(deck = DeckStage.Closing)
        }
    }

    internal fun finishDeckTransition(from: DeckStage, otherHome: Boolean) {
        _state.update { cur ->
            if (cur.deck != from) cur else when (from) {
                DeckStage.Opening -> cur.copy(deck = if (otherHome) DeckStage.Full else DeckStage.Closing)
                DeckStage.Closing -> cur.copy(deck = DeckStage.Compact)
                else -> cur
            }
        }
    }

    fun onOutsideTouch() = leaveSurface(systemNavigation = false)

    internal fun onDismissGesture() = _state.update { it.dismiss(byGesture = true) }

    fun onSystemNavigation() = leaveSurface(systemNavigation = true)

    private fun leaveSurface(systemNavigation: Boolean) {
        _state.update { cur ->
            when {
                !cur.visible || cur.dismissRequested -> cur
                cur.isSideDocked && (!systemNavigation || cur.prefs.alwaysOn) ->
                    cur.copy(sideMinimized = true, inputRequested = false, screenCoilsOpen = false, deck = DeckStage.Compact)
                else -> cur.dismiss()
            }
        }
    }

    fun openSidePocket() {
        _state.update { cur ->
            if (!cur.isSideDocked) return@update cur
            val mode = when (cur.mode) {
                PresentationMode.Stealth, PresentationMode.Idle -> PresentationMode.Dialog
                else -> cur.mode
            }
            cur.copy(sideMinimized = false, mode = mode)
        }
    }

    fun onSessionHidden() {
        windowDrawn.value = false
        _state.update { cur ->
            cur.copy(
                visible = false,
                deck = DeckStage.Compact,
                screenCoilsOpen = false,
                sideMinimized = false,
                dismissal = null,
                dock = cur.prefs.lastDock,
                savedDockBeforeIme = null,
                mode = PresentationMode.Idle,
                agentThinking = false,
                inputRequested = false,
                voiceAmplitude = 0f,
                content = cur.content.copy(liveTranscript = ""),
            )
        }
    }

    fun onDockChanged(
        edge: DockEdge,
        yFraction: Float = _state.value.dockYFraction,
    ) {
        val clampedY = yFraction.coerceIn(0.15f, 0.85f)
        val nextSide = if (edge == DockEdge.Left || edge == DockEdge.Right) edge else _state.value.lastSideEdge
        val nextPrefs = _state.value.prefs.copy(
            lastDock = edge,
            lastSideEdge = nextSide,
            dockYFraction = clampedY,
        )
        prefsStore.save(nextPrefs)
        _state.update { cur ->
            val nextMode = when {
                cur.fullscreenMedia && (edge == DockEdge.Left || edge == DockEdge.Right) && cur.mode == PresentationMode.Idle ->
                    PresentationMode.Stealth
                edge == DockEdge.Bottom && cur.mode == PresentationMode.Stealth ->
                    PresentationMode.Idle
                else -> cur.mode
            }
            cur.copy(
                dock = edge,
                sideMinimized = cur.sideMinimized && edge != DockEdge.Bottom,
                screenCoilsOpen = cur.screenCoilsOpen && edge != DockEdge.Bottom,
                lastSideEdge = nextSide,
                dockYFraction = clampedY,
                savedDockBeforeIme = null,
                mode = nextMode,
                prefs = nextPrefs,
            )
        }
    }

    fun onHostImeChanged(imeVisible: Boolean) {
        _state.update { cur ->
            if (cur.imeOpenInHostApp == imeVisible) return@update cur
            if (imeVisible) {
                val shouldHopToSide = cur.deck == DeckStage.Compact && cur.dock == DockEdge.Bottom && !cur.dismissRequested &&
                    !cur.inputRequested && cur.mode == PresentationMode.Idle
                if (shouldHopToSide) {
                    cur.copy(
                        imeOpenInHostApp = true,
                        savedDockBeforeIme = DockEdge.Bottom,
                        dock = cur.lastSideEdge,
                    )
                } else {
                    cur.copy(imeOpenInHostApp = true)
                }
            } else {
                val restoreDock = cur.savedDockBeforeIme
                if (restoreDock != null) {
                    cur.copy(
                        imeOpenInHostApp = false,
                        dock = restoreDock,
                        savedDockBeforeIme = null,
                    )
                } else {
                    cur.copy(imeOpenInHostApp = false)
                }
            }
        }
    }

    fun onFullscreenMediaChanged(fullscreen: Boolean) {
        _state.update { cur ->
            if (cur.fullscreenMedia == fullscreen) return@update cur
            val nextMode = when {
                fullscreen && cur.isSideDocked && cur.mode == PresentationMode.Idle -> PresentationMode.Stealth
                !fullscreen && cur.mode == PresentationMode.Stealth -> PresentationMode.Idle
                else -> cur.mode
            }
            cur.copy(fullscreenMedia = fullscreen, mode = nextMode)
        }
    }

    fun setMode(mode: PresentationMode) {
        _state.update { cur ->
            cur.copy(
                voiceAmplitude = if (mode == PresentationMode.Listening && cur.mode == mode) cur.voiceAmplitude else 0f,
                mode = if ((cur.screenCoilsOpen || cur.deck != DeckStage.Compact) && mode == PresentationMode.Idle) PresentationMode.Dialog else mode,
                screenCoilsOpen = cur.screenCoilsOpen && mode != PresentationMode.Listening,
                agentThinking = cur.agentThinking && (mode == PresentationMode.Working || mode == PresentationMode.Listening),
                inputRequested = if (mode == PresentationMode.Idle || mode == PresentationMode.Stealth) false else cur.inputRequested,
            )
        }
    }

    fun setAgentThinking(thinking: Boolean) {
        _state.update { cur ->
            if (cur.agentThinking == thinking) cur else cur.copy(agentThinking = thinking)
        }
    }

    fun markTurnDone() {
        _state.update { cur ->
            cur.copy(
                agentThinking = false,
                turnDoneSeq = cur.turnDoneSeq + 1L,
            )
        }
    }

    fun appendFeed(
        role: AssistantFeedRole,
        tag: String,
        text: String,
        codeLines: List<String> = emptyList(),
        ok: Boolean = false,
    ) {
        val trimmedText = text.trim()
        if (trimmedText.isEmpty() && codeLines.isEmpty()) return
        _state.update { cur ->
            val existing = cur.content.feed
            val last = existing.lastOrNull()
            if (last != null && last.role == role && last.text == trimmedText && last.codeLines == codeLines) {
                return@update cur
            }
            val entry = AssistantFeedEntry(
                id = nextFeedId.getAndIncrement(),
                role = role,
                tag = tag,
                text = trimmedText,
                codeLines = codeLines.take(4),
                ok = ok,
            )
            val nextFeed = (existing + entry).takeLast(MAX_FEED_ENTRIES)
            cur.copy(content = cur.content.copy(feed = nextFeed))
        }
    }

    fun requestTextInput(open: Boolean) {
        _state.update { cur ->
            val nextMode = when {
                open && (cur.mode == PresentationMode.Idle || cur.mode == PresentationMode.Stealth ||
                    cur.mode == PresentationMode.Listening) -> PresentationMode.Dialog
                open -> cur.mode
                cur.dock == DockEdge.Bottom && cur.mode == PresentationMode.Dialog && cur.content.body.isBlank() && cur.content.approval == null ->
                    PresentationMode.Idle
                else -> cur.mode
            }
            cur.copy(
                inputRequested = open,
                inputRequestSeq = if (open) cur.inputRequestSeq + 1 else cur.inputRequestSeq,
                sideMinimized = cur.sideMinimized && !open,
                screenCoilsOpen = cur.screenCoilsOpen && !open,
                mode = nextMode,
            )
        }
    }

    fun updateInputText(text: String) {
        _state.update { it.copy(inputText = text) }
    }

    internal val voiceLevels = VoiceInputLevels()

    internal fun updateVoiceInput(level: Float, text: String) {
        val input = _state.value
        if (!input.visible || input.mode != PresentationMode.Listening || input.sideMinimized || input.dismissRequested) return
        voiceLevels.record(System.nanoTime() / 1_000_000L, level)
        _state.update { cur ->
            if (!cur.visible || cur.mode != PresentationMode.Listening || cur.sideMinimized || cur.dismissRequested) cur
            else cur.copy(
                voiceAmplitude = if (level.isFinite()) level.coerceIn(0f, 1f) else 0f,
                content = if (text == cur.content.liveTranscript) cur.content else cur.content.copy(liveTranscript = text),
            )
        }
    }

    internal fun endVoiceInput() {
        _state.update { cur ->
            val mode = when {
                cur.mode != PresentationMode.Listening -> cur.mode
                cur.content.approval != null -> PresentationMode.Approval
                cur.agentThinking || cur.content.activeToolStep?.running == true || cur.content.planRunning -> PresentationMode.Working
                cur.inputRequested || cur.deck != DeckStage.Compact -> PresentationMode.Dialog
                else -> PresentationMode.Idle
            }
            cur.copy(mode = mode, voiceAmplitude = 0f, voiceSequence = cur.voiceSequence + 1,
                content = cur.content.copy(liveTranscript = ""))
        }
    }

    fun updateContent(transform: (AssistantContent) -> AssistantContent) {
        _state.update { cur -> cur.copy(content = transform(cur.content)) }
    }

    fun deliverTaskBanner(banner: AssistantTaskBanner) {
        appendFeed(
            role = AssistantFeedRole.Answer,
            tag = banner.title,
            text = banner.summary,
            ok = true,
        )
        _state.update { cur ->
            if (!cur.visible) return@update cur
            cur.copy(
                mode = if (cur.mode == PresentationMode.Idle || cur.mode == PresentationMode.Stealth) {
                    PresentationMode.Speaking
                } else {
                    cur.mode
                },
                turnDoneSeq = cur.turnDoneSeq + 1L,
                lastTrigger = ActivationTrigger.TaskAlert,
                content = cur.content.copy(
                    headline = banner.title,
                    body = banner.summary,
                    taskBanner = banner,
                ),
            )
        }
    }

    fun updateDeviceControlBanner(banner: DeviceControlBanner?) {
        if (banner != null && banner.active && banner.stepLabel.isNotBlank()) {
            appendFeed(
                role = AssistantFeedRole.Step,
                tag = DEVICE_STEP_TAG,
                text = banner.stepLabel,
            )
        }
        _state.update { cur ->
            if (banner == cur.content.deviceControlBanner) return@update cur
            val start = banner?.active == true && cur.content.deviceControlBanner?.active != true &&
                cur.visible && !cur.sideMinimized && !cur.inputRequested && cur.mode == PresentationMode.Idle &&
                !(cur.isSideDocked && banner.screenCount > 0)
            val nextMode = when {
                start -> PresentationMode.Working
                banner == null && cur.mode == PresentationMode.Working && cur.lastTrigger == ActivationTrigger.DeviceControl ->
                    PresentationMode.Idle
                else -> cur.mode
            }
            cur.copy(
                mode = nextMode,
                lastTrigger = if (start) ActivationTrigger.DeviceControl else cur.lastTrigger,
                content = cur.content.copy(deviceControlBanner = banner),
            )
        }
    }

    fun updatePrefs(transform: (AssistantPrefs) -> AssistantPrefs) {
        val next = transform(_state.value.prefs)
        prefsStore.save(next)
        _state.update { it.copy(prefs = next) }
    }

    companion object {
        private const val SCREEN_SHOW_ATTEMPTS = 3
        private const val SCREEN_FRAME_TIMEOUT_MS = 1200L
        const val MAX_FEED_ENTRIES = 30
        private const val DEVICE_STEP_TAG = "CONTROL"
    }
}
