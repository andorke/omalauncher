package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.agentInvocation
import dev.omalauncher.theme.Style
import dev.omalauncher.voice.AttachmentErrorKind
import dev.omalauncher.widgets.WidgetEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.foundation.gestures.detectTapGestures
import dev.omalauncher.system.hasPermission
import dev.omalauncher.theme.LocalDotField
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.SpeechActionSlot
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.VoiceCrest
import dev.omalauncher.ui.composerHeight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingTokens
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.keyActivated
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.ui.tile
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.EdgePrefs
import dev.omalauncher.voice.voiceUnlocked
import dev.omalauncher.voice.routeVoice

enum class PromptRequest { Type, Send, Listen, Release }

internal enum class ComposerOrbMode { Voice, Send, Stop, Queue }

internal fun resolveComposerOrbMode(
    hasSend: Boolean,
    listening: Boolean,
    deckBusy: Boolean,
): ComposerOrbMode =
    when {
        hasSend && deckBusy -> ComposerOrbMode.Queue
        hasSend -> ComposerOrbMode.Send
        deckBusy && !listening -> ComposerOrbMode.Stop
        else -> ComposerOrbMode.Voice
    }

internal fun resolvePromptCanSend(
    text: String,
    attachmentCount: Int,
    listening: Boolean,
    enterHint: String,
): Boolean = (text.isNotBlank() || attachmentCount > 0) && !listening && enterHint.isNotEmpty()

internal fun canDispatchLinuxPrompt(
    linuxInstalled: Boolean,
    rootfsReady: Boolean,
    linuxStopped: Boolean,
): Boolean = linuxInstalled || (rootfsReady && !linuxStopped)

internal fun shouldClearPromptFocusImmediately(
    deckDirect: Boolean,
    imeBottomPx: Int,
): Boolean = !deckDirect || imeBottomPx <= 0

val PromptBarHeight = 52.dp

@Composable
internal fun PromptBar(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val speech = remember { Speech(context.applicationContext, dev.omalauncher.voice.VoiceSource.Home) }
    DisposableEffect(speech) { onDispose { speech.cancel() } }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val dotField = LocalDotField.current
    val hostView = LocalView.current
    val attachScope = rememberCoroutineScope()
    val panelShown = state.drawerBarActive
    val deckDirect = state.agentDeckActive && !panelShown
    val draftOwner = runtime.agentHub.activeTab.takeIf { deckDirect }
    val attachStore = if (draftOwner == null) remember(runtime) { runtime.deckAttachments(null) } else runtime.deckAttachments(draftOwner)
    var attachSheetOpen by remember(attachStore) { mutableStateOf(false) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var pendingImport by remember { mutableStateOf<dev.omalauncher.voice.AgentTab?>(null) }
    var pendingStore by remember { mutableStateOf<dev.omalauncher.voice.DeckAttachmentStore?>(null) }
    fun beginImport() {
        pendingImport = draftOwner
        pendingStore = attachStore
    }
    fun importMedia(uris: List<android.net.Uri>, photo: File? = null) {
        val tab = pendingImport
        val target = pendingStore
        pendingImport = null
        pendingStore = null
        if (tab == null || target == null || target.discarded || tab.attachmentStore !== target) {
            photo?.delete()
            return
        }
        attachScope.launch {
            var added = photo?.let { target.importCameraFile(it) } == true
            for (uri in uris) {
                if (target.discarded) break
                if (target.importUri(uri)) added = true
            }
            if (added && !target.discarded) tab.gooseActions.tryEmit(GooseAction.Attachment)
        }
    }
    val galleryPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { importMedia(it) }
    val filePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { importMedia(it) }
    val cameraLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
            val file = pendingCameraFile
            pendingCameraFile = null
            if (!saved) file?.delete()
            importMedia(emptyList(), file.takeIf { saved })
        }
    LaunchedEffect(attachStore, attachStore.lastError) {
        if (attachStore.lastError != null) {
            delay(2_600L)
            attachStore.lastError = null
        }
    }
    var focused by remember { mutableStateOf(false) }
    var drawerOwnsInput by remember { mutableStateOf(false) }
    fun promptText() = draftOwner?.draft ?: state.query
    fun updatePrompt(value: String) {
        if (draftOwner == null) state.query = value else draftOwner.draft = value
    }
    val text = promptText()
    val agent = runtime.agents.default
    val deckAgent =
        if (deckDirect) {
            runtime.agentHub.activeTab?.let { tab -> runtime.agents.installed.firstOrNull { it.bin == tab.bin } }
        } else {
            null
        }
    val activeAgent = deckAgent ?: agent
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    val opensVoice = rememberOpensVoice(runtime, activeAgent, linux)
    val density = LocalDensity.current
    val ime = WindowInsets.ime

    fun offerLinux() {
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
        state.show(SettingsPage.Linux)
    }

    fun dispatchReadyPrompt(
        p: String,
        preferDeck: Boolean,
        guarded: Boolean,
        admission: (() -> Boolean)?,
    ) {
        if (admission?.invoke() == false) return
        val isDeckDirect = preferDeck || (state.agentDeckActive && !state.drawerShown)
        if (isDeckDirect) {
            val activeTab = runtime.agentHub.activeTab
            if (activeTab == null || runtime.agents.installed.none { it.bin == activeTab.bin }) {
                updatePrompt(p)
                state.show(SettingsPage.Agents)
                return
            }
            if (draftOwner != null && (activeTab !== draftOwner || attachStore.discarded)) return
            val stagedAttachments = if (draftOwner != null) attachStore.items.toList() else emptyList()
            val willQueue = activeTab.modelChange != null || activeTab.busy || activeTab.approvals.isNotEmpty() || (activeTab.queue.isNotEmpty() && !activeTab.queuePaused)
            extractMascotRename(p)?.let { nextName ->
                runtime.style.update { it.with(Style.MASCOT_NAME, nextName) }
            }
            if (runtime.agentHub.sendPrompt(p, speakReplies = false, bin = activeTab.bin, attachments = stagedAttachments, guarded = guarded, admission = admission)) {
                if (promptText().trim() == p.trim()) updatePrompt("")
                attachStore.clear(deleteOwned = false)
            } else {
                updatePrompt(p)
            }
            if (willQueue) return
            keyboard?.hide()
            if (shouldClearPromptFocusImmediately(deckDirect, ime.getBottom(density))) {
                focusManager.clearFocus()
            }
            return
        }
        val target = runtime.agents.default
        if (target == null) {
            state.query = p
            state.show(SettingsPage.Agents)
            return
        }
        dotField?.trigger(0.85f, 0.94f)
        runtime.terminal("${agentInvocation(target.bin, p, deviceControl = runtime.deviceControl.available)}; exec bash", target.name, target)
        state.query = ""
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
    }

    fun send(
        prompt: String,
        preferDeck: Boolean = false,
        guarded: Boolean = false,
        admission: (() -> Boolean)? = null,
    ) {
        val p = prompt.trim()
        val hasAttachments = (preferDeck || deckDirect) && attachStore.items.isNotEmpty()
        if (p.isEmpty() && !hasAttachments) return
        val canSend = canDispatchLinuxPrompt(linux, runtime.bootstrap.rootfsReady, runtime.linuxStopped)
        if (!canSend) {
            if (runtime.bootstrap.rootfsReady && runtime.linuxStopped) {
                focusManager.clearFocus()
                keyboard?.hide()
                runtime.runWhenLinuxReady { dispatchReadyPrompt(p, preferDeck, guarded, admission) }
                return
            }
            return offerLinux()
        }
        if (runtime.bootstrap.rootfsReady && !linux) {
            runtime.runWhenLinuxReady { dispatchReadyPrompt(p, preferDeck, guarded, admission) }
            return
        }
        dispatchReadyPrompt(p, preferDeck, guarded, admission)
    }

    fun launchCamera() {
        val f = attachStore.createCameraCaptureFile()
        pendingCameraFile = f
        val uri = runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", f) }.getOrNull()
        if (uri == null) {
            f.delete()
            pendingCameraFile = null
            attachStore.lastError = AttachmentErrorKind.Failed
            return
        }
        runCatching {
            beginImport()
            cameraLauncher.launch(uri)
        }.onFailure {
            pendingImport = null
            pendingStore = null
            f.delete()
            pendingCameraFile = null
            attachStore.lastError = AttachmentErrorKind.Failed
        }
    }

    fun captureCurrentScreen() {
        attachSheetOpen = false
        attachScope.launch {
            delay(220L)
            if (draftOwner == null || draftOwner !== runtime.agentHub.activeTab || attachStore.discarded) return@launch
            val root = hostView.rootView
            val w = root.width
            val h = root.height
            if (w <= 0 || h <= 0) {
                attachStore.lastError = AttachmentErrorKind.Failed
                return@launch
            }
            val bmp =
                runCatching {
                    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val c = AndroidCanvas(out)
                    root.draw(c)
                    out
                }.getOrNull()
            if (bmp != null) {
                try {
                    if (attachStore.importBitmap(bmp, "screen")) draftOwner.gooseActions.tryEmit(GooseAction.Attachment)
                } finally {
                    bmp.recycle()
                }
            } else {
                attachStore.lastError = AttachmentErrorKind.Failed
            }
        }
    }

    fun pasteFromClipboard() {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val clip = cm?.primaryClip
        if (clip == null || clip.itemCount == 0) {
            attachStore.lastError = AttachmentErrorKind.ClipboardEmpty
            return
        }
        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null) {
            val tab = runtime.agentHub.activeTab
            attachScope.launch {
                if (attachStore.importUri(uri)) tab?.gooseActions?.tryEmit(GooseAction.Attachment)
            }
            return
        }
        val pasted = item.coerceToText(context)?.toString()?.trim().orEmpty()
        if (pasted.isNotEmpty()) {
            if (attachStore.attachPastedText(pasted)) {
                runtime.agentHub.activeTab?.gooseActions?.tryEmit(GooseAction.Attachment)
            }
        } else {
            attachStore.lastError = AttachmentErrorKind.ClipboardEmpty
        }
    }

    fun drawer() = if (state.drawerShown) runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it)?.second } else null

    fun submit() {
        val current = promptText()
        val useOneSearch = panelShown && LauncherStyle.isNothing && LauncherStyle.style[Style.SWIPE_UP] == WidgetEngine.DRAWER
        if (useOneSearch) {
            val trimmed = current.trim()
            if (trimmed.isEmpty()) return
            val apps = rankSearchApps(trimmed, allApps(runtime), runtime.usage.recent)
            val top = apps.firstOrNull()
            if (top != null && evaluateSimpleMath(trimmed) == null) {
                state.query = ""
                state.closeNow()
                top.open(runtime)
                return
            }
            state.close()
            send(trimmed, preferDeck = true)
            return
        }
        if (drawer()?.submit(current) == true) state.query = "" else send(current)
    }

    fun drawerKey(key: String) = drawer()?.key(key) == true

    var sendWhenDone by remember { mutableStateOf(false) }

    fun listen(hold: Boolean) {
        focusManager.clearFocus()
        keyboard?.hide()
        sendWhenDone = false
        val typed = promptText()
        val tab = runtime.agentHub.activeTab
        val target = tab?.let { dev.omalauncher.voice.VoiceSession.AssistantTarget(it) }
        val standalone = typed.isBlank() && attachStore.items.isEmpty()
        val edge = speech.edgeAvailable
        val guarded = EdgePrefs.enabled(context, "guard") || dev.omalauncher.voice.AssistantVoice.options(context).checks(dev.omalauncher.voice.VoiceSource.Home)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        speech.start(hold = true, command = hold || guarded) { heard ->
            val full = listOf(typed, heard).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }
            if (tab !== runtime.agentHub.activeTab || target?.isCurrent(runtime.agentHub) == false || promptText() != typed) {
                if (tab != null && target?.sameConversation() == true && tab.draft == typed && deckDirect &&
                    context.voiceUnlocked() && dev.omalauncher.voice.AssistantVoice.options(context) == speech.startedWith
                ) tab.draft = full
                return@start
            }
            if (!sendWhenDone || heard.isEmpty() || speech.error != null || speech.needsReview) return@start updatePrompt(full)
            val current = speech.startedWith
            val allowed = {
                context.voiceUnlocked() && current == dev.omalauncher.voice.AssistantVoice.options(context) &&
                    tab === runtime.agentHub.activeTab && target?.isCurrent(runtime.agentHub) != false
            }
            if (!allowed()) return@start
            if (edge && standalone && attachStore.items.isEmpty() && runtime.routeVoice(context, attachScope, heard, allowed)) return@start
            if (guarded && (!deckDirect || !linux || tab?.approvals?.isNotEmpty() == true)) return@start updatePrompt(full)
            send(full, guarded = guarded, admission = allowed.takeIf { current.checks(dev.omalauncher.voice.VoiceSource.Home) })
        }
    }

    // A press that had to ask Android for the mic first can't still be held.
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) listen(hold = false)
        }

    fun talk(hold: Boolean) {
        if (!linux && !(speech.edgeAvailable && EdgePrefs.enabled(context, "commands"))) return offerLinux()
        if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            listen(hold)
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun tapMic() {
        val talker = activeAgent?.takeIf { linux && runtime.voice.opensFor(it) } ?: return talk(hold = false)
        runtime.voice.prefer(talker)
        runtime.openVoice()
    }

    LaunchedEffect(state.promptRequest) {
        when (state.promptRequest) {
            PromptRequest.Type -> {
                focus.requestFocus()
                keyboard?.show()
            }
            PromptRequest.Send -> send(promptText())
            PromptRequest.Listen -> tapMic()
            PromptRequest.Release -> {
                focusManager.clearFocus()
                keyboard?.hide()
            }
            null -> {}
        }
        state.promptRequest = null
    }
    LaunchedEffect(state.drawerInputActive) {
        if (state.drawerInputActive && !speech.listening) {
            drawerOwnsInput = true
            focus.requestFocus()
            if (runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it) }?.second?.program?.keyboard != false) keyboard?.show() else keyboard?.hide()
        } else if (!state.drawerInputActive && drawerOwnsInput) {
            drawerOwnsInput = false
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    LaunchedEffect(deckDirect) {
        if (!deckDirect) return@LaunchedEffect
        var wasOpen = false
        snapshotFlow { ime.getBottom(density) > 0 }.collect { open ->
            if (wasOpen && !open && focused) focusManager.clearFocus()
            wasOpen = open
        }
    }
    BackHandler(enabled = speech.listening) { speech.cancel() }

    val listening = speech.listening
    val gap = with(LocalDensity.current) { HomeGap.roundToPx() }
    val edge = with(LocalDensity.current) { EdgeGap.roundToPx() }
    val deckSpeech = LocalDeckSpeech.current
    Column(
        modifier
            .fillMaxWidth()
            // Compose's focus search passes over home's tiles from the bar: the pages span the whole screen, under the bar too.
            .focusProperties { if (!panelShown && !(LauncherStyle.recentApps && recentApps(runtime, 1).isNotEmpty())) up = state.homeEntry }
            .pointerInput(Unit) {
                detectTapGestures {
                    focus.requestFocus()
                    keyboard?.show()
                }
            }.padding(start = EdgeGap, top = HomeGap, end = EdgeGap, bottom = EdgeGap),
    ) {
        speech.error?.takeIf { !listening }?.let {
            BasicText(
                it,
                Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        layout(p.width, 0) { p.placeRelative(0, -p.height) }
                    }.background(Palette.background)
                    .clickable { speech.error = null }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
            )
        }
        val reading = deckSpeech?.speakingId != null || runtime.speaker.speaking
        val stopReading: () -> Unit = {
            deckSpeech?.stop()
            if (runtime.speaker.readout?.reply == true) runtime.voice.stopReading() else runtime.speaker.stop()
        }
        val nothing = LauncherStyle.isNothing
        val activeAccent = if (nothing) LocalNothingSurfaceColors.current.signal else Palette.accent
        val enter = drawer()?.enterHint() ?: stringResource(R.string.prompt_enter_ask)
        val attachCount = if (deckDirect) attachStore.items.size else 0
        val hasSend = resolvePromptCanSend(text, attachCount, listening, enter)
        val canAttach = draftOwner != null && deckAgent != null && linux
        @Composable
        fun LeadingAction() {
            if (!listening) {
                if (canAttach) {
                    ComposerMediaButton(attachSheetOpen, attachCount > 0, activeAccent) {
                        keyboard?.hide()
                        if (ime.getBottom(density) <= 0) focusManager.clearFocus()
                        attachSheetOpen = !attachSheetOpen
                    }
                } else {
                    val apps = stringResource(R.string.home_prompt_hint_short)
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = apps, role = Role.Button) {
                            if (panelShown) focus.requestFocus() else state.open()
                        }.semantics { contentDescription = apps },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (panelShown) {
                            Canvas(Modifier.size(20.dp)) {
                                val u = size.width / 20
                                drawCircle(activeAccent, 6f * u, Offset(8f * u, 8f * u), style = Stroke(1.8f * u))
                                drawLine(activeAccent, Offset(12.5f * u, 12.5f * u), Offset(18f * u, 18f * u), 1.8f * u, StrokeCap.Round)
                            }
                        } else AppsGridGlyph(activeAccent)
                    }
                }
            }
            if (deckDirect) SpeechActionSlot(reading, stopReading) { Spacer(Modifier.width(0.dp)) }
        }
        @Composable
        fun ClearAction() {
            ComposerClearButton(text.isNotEmpty() && !listening, activeAccent) {
                if (!speech.listening) updatePrompt("")
            }
        }
        val queueTab = if (deckDirect) runtime.agentHub.activeTab else null
        if (queueTab != null) {
            PromptQueueStrip(
                items = queueTab.queue.toList(),
                paused = queueTab.queuePaused,
                onRemove = { runtime.agentHub.removeQueued(it, queueTab.bin) },
                onEdit = { id ->
                    runtime.agentHub.takeQueuedForEdit(id, queueTab.bin)?.let { item ->
                        updatePrompt(item.text)
                        attachStore.items.addAll(item.attachments)
                        focus.requestFocus()
                        keyboard?.show()
                    }
                },
                onSendNow = { runtime.agentHub.sendQueuedNow(it, queueTab.bin) },
                onResume = { runtime.agentHub.resumeQueue(queueTab.bin) },
            )
        }
        if (deckDirect) {
            ComposerAttachmentTray(
                items = attachStore.items.toList(),
                loadingCount = attachStore.loadingCount,
                error = attachStore.lastError,
                onDismissError = { attachStore.lastError = null },
                onRemove = { attachStore.remove(it) },
            )
        }
        val activeDeckTab = if (deckDirect) runtime.agentHub.activeTab else null
        val deckBusy = activeDeckTab?.let { it.busy && it.approvals.isEmpty() } == true
        val deckQueues = activeDeckTab?.let { it.busy || it.approvals.isNotEmpty() || (it.queue.isNotEmpty() && !it.queuePaused) } == true
        val orbMode = resolveComposerOrbMode(hasSend = hasSend, listening = listening, deckBusy = if (hasSend) deckQueues else deckBusy)
        val stopDeck: () -> Unit = {
            activeDeckTab?.let { runtime.agentHub.cancel(it.bin) }
        }
        val stopRecording: () -> Unit = {
            sendWhenDone = false
            speech.stop()
        }
        val latestSubmit by rememberUpdatedState {
            if (!speech.listening) submit()
            else if (!sendWhenDone && speech.text.isNotBlank()) {
                sendWhenDone = true
                speech.stop()
            }
        }
        val latestStopDeck by rememberUpdatedState(stopDeck)
        val shown = if (listening) listOf(text, speech.text).filter(String::isNotBlank).joinToString(" ") else text
        val hint =
            when {
                listening -> stringResource(R.string.prompt_listening)
                deckDirect ->
                    runtime.agentHub.activeTab?.let { stringResource(R.string.prompt_hint_ask, it.bin) }
                        ?: stringResource(R.string.prompt_hint_apps)
                !linux || agent == null -> stringResource(R.string.prompt_hint_apps)
                else -> stringResource(R.string.prompt_hint_ask, agent.bin)
            }
        val fieldModifier =
            Modifier
                .weight(1f)
                .composerHeight(LocalReduceMotion.current)
                .focusRequester(focus)
                .onFocusChanged {
                    focused = it.isFocused
                    state.promptFocused = it.isFocused
                    if (it.isFocused && !panelShown && !state.agentDeckActive) state.open()
                }
                // The soft keyboard would otherwise keep Esc to itself.
                .onInterceptKeyBeforeSoftKeyboard { e ->
                    if (e.key != Key.Escape || !panelShown) return@onInterceptKeyBeforeSoftKeyboard false
                    if (e.type == KeyEventType.KeyUp) {
                        focusManager.clearFocus()
                        state.close()
                    }
                    true
                }
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val oneLine = '\n' !in text
                    when {
                        e.key == Key.Enter && !e.isShiftPressed -> latestSubmit()
                        text.isEmpty() && panelShown && (e.key == Key.Tab || e.key == Key.DirectionUp) ->
                            focusManager.moveFocus(if (e.key == Key.Tab && e.isShiftPressed) FocusDirection.Previous else FocusDirection.Up)
                        text.isEmpty() && e.key == Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
                        e.key == Key.Tab -> return@onPreviewKeyEvent drawerKey(if (e.isShiftPressed) "shift-tab" else "tab")
                        e.key == Key.DirectionUp && oneLine -> return@onPreviewKeyEvent drawerKey("up")
                        e.key == Key.DirectionDown && oneLine -> return@onPreviewKeyEvent drawerKey("down")
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                }

        Box(Modifier.onSizeChanged { size ->
            if (!panelShown && size.height > 0) state.barHeight = size.height + gap + edge
        }) {
            if (nothing) {
                val scheme = MaterialTheme.colorScheme
                val surfaces = LocalNothingSurfaceColors.current
                val reduceMotion = LocalReduceMotion.current
                val pillShape = RoundedCornerShape(NothingTokens.ComposerRadius)
                val pillBorder =
                    animateColorAsState(
                        targetValue = if (listening || focused) surfaces.signal else surfaces.border,
                        animationSpec = MotionSpecs.colorSpec(reduceMotion),
                        label = "composerBorder",
                    )
                val pillFill = surfaces.promptBarFill
                Row(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val p = state.drawerProgress.coerceIn(0f, 1f)
                            val lift = if (reduceMotion) 1f else 1f - 0.012f * kotlin.math.sin(p * kotlin.math.PI).toFloat()
                            scaleX = lift
                            scaleY = lift
                        },
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = PromptBarHeight)
                            .clip(pillShape)
                            .background(pillFill)
                            .drawWithContent {
                                drawContent()
                                val stroke = 1.dp.toPx()
                                val half = stroke * 0.5f
                                val r = minOf(NothingTokens.ComposerRadius.toPx(), size.height * 0.5f)
                                drawRoundRect(
                                    color = pillBorder.value,
                                    topLeft = Offset(half, half),
                                    size = Size(size.width - stroke, size.height - stroke),
                                    cornerRadius = CornerRadius(r, r),
                                    style = Stroke(stroke),
                                )
                            }
                            .padding(start = if (deckDirect) 2.dp else 6.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LeadingAction()
                        BasicTextField(
                            value = shown,
                            onValueChange = {
                                if (!listening) updatePrompt(it)
                                speech.error = null
                            },
                            readOnly = listening,
                            maxLines = 5,
                            textStyle = Mono.copy(fontSize = 16.sp, lineHeight = 22.sp, color = if (listening) scheme.primary else scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { latestSubmit() }),
                            modifier = fieldModifier,
                            decorationBox = { inner ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 6.dp)) {
                                    Box {
                                        if (shown.isEmpty()) {
                                            BasicText(hint, style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 16.sp, lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        inner()
                                    }
                                    if (listening) {
                                        VoiceCrest({ speech.level }, surfaces.signal, Modifier.fillMaxWidth().height(18.dp),
                                            fromRight = true, compact = true)
                                    }
                                }
                            },
                        )
                        ClearAction()
                    }

                    DictationSubmit(listening && speech.text.isNotBlank(), scheme.primary) { latestSubmit() }
                    ComposerOrb(
                        orbMode = orbMode,
                        listening = listening,
                        opensVoice = opensVoice,
                        onSubmit = { latestSubmit() },
                        onStop = { latestStopDeck() },
                        onTapMic = { if (listening) stopRecording() else if (!speech.listening) tapMic() },
                        onHoldMic = { talk(hold = true) },
                        onReleaseMic = { if (speech.listening) speech.stop() },
                        onCancelMic = {
                            speech.cancel()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        },
                    )
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = PromptBarHeight)
                        .tile(listening || focused)
                        .padding(start = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LeadingAction()
                    BasicTextField(
                        value = shown,
                        onValueChange = {
                            if (!listening) updatePrompt(it)
                            speech.error = null
                        },
                        readOnly = listening,
                        maxLines = 5,
                        textStyle = Mono.copy(fontSize = TextSize.Item, color = if (listening) activeAccent else Palette.foreground),
                        cursorBrush = SolidColor(activeAccent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { latestSubmit() }),
                        modifier = fieldModifier,
                        decorationBox = { inner ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                                Box {
                                    if (shown.isEmpty()) {
                                        BasicText(hint, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    inner()
                                }
                                if (listening) {
                                    VoiceCrest({ speech.level }, activeAccent, Modifier.fillMaxWidth().height(18.dp),
                                        fromRight = true, compact = true)
                                }
                            }
                        },
                    )
                    ClearAction()
                    DictationSubmit(listening && speech.text.isNotBlank(), Palette.accent) { latestSubmit() }
                    if (hasSend) {
                        Box(
                            Modifier.clickable { latestSubmit() }.padding(horizontal = 10.dp, vertical = 12.dp),
                        ) { BasicText(enter, style = Mono.copy(color = Palette.accent)) }
                    }
                    if (orbMode == ComposerOrbMode.Stop) {
                        Box(
                            Modifier
                                .size(PromptBarHeight)
                                .background(Palette.red.copy(alpha = 0.16f))
                                .tactilePress(onTap = stopDeck, hapticOnTap = true),
                            contentAlignment = Alignment.Center,
                        ) {
                            StopSquareIcon(Palette.red)
                        }
                    } else {
                        MicButton(
                            listening = listening,
                            voice = opensVoice,
                            standaloneOrb = false,
                            onTap = { if (listening) stopRecording() else if (!speech.listening) tapMic() },
                            onHold = { talk(hold = true) },
                            onRelease = { if (speech.listening) speech.stop() },
                            onCancel = {
                                speech.cancel()
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                        )
                    }
                }
            }
            if (attachSheetOpen && canAttach && !listening) {
                PromptAttachSheet(
                    store = attachStore,
                    prootHome = runtime.proot.home,
                    initialCaption = promptText(),
                    onCaptionChange = { updatePrompt(it) },
                    onPickGallery = {
                        attachSheetOpen = false
                        runCatching {
                            beginImport()
                            galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }.onFailure {
                            pendingImport = null
                            pendingStore = null
                            attachStore.lastError = AttachmentErrorKind.Failed
                        }
                    },
                    onTakePhoto = {
                        attachSheetOpen = false
                        launchCamera()
                    },
                    onPickFiles = {
                        attachSheetOpen = false
                        runCatching {
                            beginImport()
                            filePicker.launch(arrayOf("*/*"))
                        }.onFailure {
                            pendingImport = null
                            pendingStore = null
                            attachStore.lastError = AttachmentErrorKind.Failed
                        }
                    },
                    onCaptureScreen = ::captureCurrentScreen,
                    onPasteClipboard = ::pasteFromClipboard,
                    onSendNow = {
                        attachSheetOpen = false
                        send(promptText(), preferDeck = true)
                    },
                    onDismiss = { attachSheetOpen = false },
                )
            }
        }
    }
}

private const val HOLD_MILLIS = 250L

@Composable
private fun DictationSubmit(visible: Boolean, color: Color, onClick: () -> Unit) {
    AnimatedVisibility(
        visible,
        enter = fadeIn(tween(110)) + scaleIn(initialScale = 0.6f) + androidx.compose.animation.expandHorizontally(),
        exit = fadeOut(tween(90)) + androidx.compose.animation.shrinkHorizontally(),
    ) {
        Box(
            Modifier.size(PromptBarHeight).clip(CircleShape)
                .clickable(onClickLabel = stringResource(R.string.voice_send), onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { SendArrowIcon(color) }
    }
}

@Composable
private fun ComposerOrb(
    orbMode: ComposerOrbMode,
    listening: Boolean,
    opensVoice: Boolean,
    onSubmit: () -> Unit,
    onStop: () -> Unit,
    onTapMic: () -> Unit,
    onHoldMic: () -> Unit,
    onReleaseMic: () -> Unit,
    onCancelMic: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val reduceMotion = LocalReduceMotion.current
    val voicePulse = remember { Animatable(0f) }
    LaunchedEffect(listening, reduceMotion) {
        if (!listening || reduceMotion) {
            voicePulse.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            voicePulse.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
            voicePulse.animateTo(0f, tween(520, easing = FastOutSlowInEasing))
        }
    }
    val orbBg =
        animateColorAsState(
            targetValue =
                when {
                    listening -> scheme.error
                    orbMode == ComposerOrbMode.Stop -> surfaces.signal
                    orbMode == ComposerOrbMode.Send -> surfaces.signal
                    orbMode == ComposerOrbMode.Queue -> surfaces.signal
                    else -> surfaces.userBubbleFill
                },
            animationSpec = MotionSpecs.colorSpec(reduceMotion),
            label = "orbBg",
        )
    val orbCorner by animateDpAsState(
        targetValue = if (orbMode != ComposerOrbMode.Voice || listening) 16.dp else 26.dp,
        animationSpec = if (reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 560f),
        label = "orbCorner",
    )
    val orbShape = RoundedCornerShape(orbCorner.coerceAtLeast(0.dp))
    Box(
        Modifier
            .size(PromptBarHeight)
            .graphicsLayer {
                val s = 1f + 0.055f * voicePulse.value
                scaleX = s
                scaleY = s
            }
            .clip(orbShape)
            .drawBehind { drawRect(orbBg.value) },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = orbMode,
            transitionSpec = {
                (scaleIn(MotionSpecs.PressReboundSpring, initialScale = 0.62f) + fadeIn(tween(150))) togetherWith
                    (scaleOut(tween(110), targetScale = 0.62f) + fadeOut(tween(100)))
            },
            label = "sendOrStopOrMic",
        ) { mode ->
            when (mode) {
                ComposerOrbMode.Send ->
                    Box(
                        Modifier
                            .size(PromptBarHeight)
                            .tactilePress(onTap = onSubmit, hapticOnTap = true),
                        contentAlignment = Alignment.Center,
                    ) {
                        SendArrowIcon(scheme.onPrimary)
                    }
                ComposerOrbMode.Queue ->
                    Box(
                        Modifier
                            .size(PromptBarHeight)
                            .tactilePress(onTap = onSubmit, hapticOnTap = true),
                        contentAlignment = Alignment.Center,
                    ) {
                        QueueSendIcon(scheme.onPrimary)
                    }
                ComposerOrbMode.Stop ->
                    Box(
                        Modifier
                            .size(PromptBarHeight)
                            .tactilePress(onTap = onStop, hapticOnTap = true),
                        contentAlignment = Alignment.Center,
                    ) {
                        StopSquareIcon(scheme.onPrimary)
                    }
                ComposerOrbMode.Voice ->
                    MicButton(
                        listening = listening,
                        voice = opensVoice,
                        standaloneOrb = true,
                        onTap = onTapMic,
                        onHold = onHoldMic,
                        onRelease = onReleaseMic,
                        onCancel = onCancelMic,
                    )
            }
        }
    }
}

@Composable
private fun MicButton(
    listening: Boolean,
    voice: Boolean,
    standaloneOrb: Boolean = false,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
) {
    val tap by rememberUpdatedState(onTap)
    val recording by rememberUpdatedState(listening)
    val stopLabel = stringResource(R.string.voice_stop)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    val scheme = MaterialTheme.colorScheme
    val iconColor =
        when {
            standaloneOrb && listening -> scheme.onError
            standaloneOrb -> scheme.onPrimaryContainer
            listening -> Palette.background
            else -> Palette.foreground
        }
    Box(
        Modifier
            .size(PromptBarHeight)
            .then(if (standaloneOrb) Modifier else Modifier.background(if (listening) Palette.red else Color.Transparent))
            .semantics {
                if (listening) {
                    role = Role.Button
                    contentDescription = stopLabel
                    onClick { onTap(); true }
                }
            }
            .keyActivated({ tap() }, null, ring = true)
            .pointerInput(Unit) {
                val slop = 64.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (recording) {
                        down.consume()
                        tap()
                        return@awaitEachGesture
                    }
                    val early =
                        withTimeoutOrNull<Boolean>(HOLD_MILLIS) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                if (change.isConsumed) return@withTimeoutOrNull false
                                if (!change.pressed) return@withTimeoutOrNull true
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull false
                            }
                            @Suppress("UNREACHABLE_CODE")
                            false
                        }
                    when (early) {
                        true -> tap()
                        false -> return@awaitEachGesture
                        null -> {
                            hold()
                            var cancelled = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    if (!cancelled) release()
                                    break
                                }
                                val p = change.position
                                val outside = p.x < -slop || p.y < -slop || p.x > size.width + slop || p.y > size.height + slop
                                if (outside && !cancelled) {
                                    cancelled = true
                                    cancel()
                                }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(targetState = listening, label = "recordOrSave") { recording ->
            when {
                recording -> StopSquareIcon(iconColor)
                voice -> VoiceIcon(iconColor)
                else -> MicIcon(iconColor)
            }
        }
    }
}

@Composable
internal fun AppsGridGlyph(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val u = size.width / 18f
        val r = 2.1f * u
        val a = 5.4f * u
        val b = 12.6f * u
        drawCircle(color, r, Offset(a, a))
        drawCircle(color, r, Offset(b, a))
        drawCircle(color, r, Offset(a, b))
        drawCircle(color, r, Offset(b, b))
    }
}

@Composable
private fun SendArrowIcon(color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 20f
        val stroke = 2.3f * u
        drawLine(color, Offset(10f * u, 16f * u), Offset(10f * u, 4.2f * u), stroke, StrokeCap.Round)
        drawLine(color, Offset(5.2f * u, 9f * u), Offset(10f * u, 4.2f * u), stroke, StrokeCap.Round)
        drawLine(color, Offset(14.8f * u, 9f * u), Offset(10f * u, 4.2f * u), stroke, StrokeCap.Round)
    }
}

@Composable
private fun StopSquareIcon(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val u = size.width / 18f
        drawRoundRect(
            color = color,
            topLeft = Offset(3f * u, 3f * u),
            size = Size(12f * u, 12f * u),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.2f * u),
        )
    }
}

@Composable
internal fun VoiceIcon(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 24f
        // x and half-height of each bar, as in art/icons/voice.svg.
        for ((x, h) in listOf(4.5f to 2f, 8.25f to 5f, 12f to 8.5f, 15.75f to 5f, 19.5f to 2f)) {
            drawLine(color, androidx.compose.ui.geometry.Offset(x * u, (12f - h) * u), androidx.compose.ui.geometry.Offset(x * u, (12f + h) * u), 2.4f * u, StrokeCap.Round)
        }
    }
}

@Composable
internal fun MicIcon(color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 24f
        val stroke = Stroke(2 * u, cap = StrokeCap.Round)
        drawRoundRect(
            color,
            topLeft = androidx.compose.ui.geometry.Offset(9f * u, 2f * u),
            size = androidx.compose.ui.geometry.Size(6f * u, 12f * u),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * u),
            style = stroke,
        )
        drawArc(
            color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(5f * u, 7f * u),
            size = androidx.compose.ui.geometry.Size(14f * u, 11f * u),
            style = stroke,
        )
        drawPath(
            Path().apply {
                moveTo(12f * u, 18f * u)
                lineTo(12f * u, 22f * u)
                moveTo(8f * u, 22f * u)
                lineTo(16f * u, 22f * u)
            },
            color,
            style = stroke,
        )
    }
}

/** Asking means package manager calls; a recognizer may have been installed or picked meanwhile. */
@Composable
internal fun rememberOpensVoice(
    runtime: Runtime,
    agent: Agent?,
    linux: Boolean,
): Boolean {
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    return remember(agent, linux, resumes) { linux && runtime.voice.opensFor(agent) }
}
