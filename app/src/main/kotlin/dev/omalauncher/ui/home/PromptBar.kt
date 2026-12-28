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
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.collectAsState
import dev.omalauncher.digitalassistant.ui.CallCapsule
import dev.omalauncher.digitalassistant.ui.CallCapsuleWidth
import dev.omalauncher.digitalassistant.ui.activeDeckCall
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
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
import kotlinx.coroutines.flow.first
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
import dev.omalauncher.ui.composerHeight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingTokens
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.tile
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.DictationDraft
import dev.omalauncher.voice.DictationEdit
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

internal fun promptAction(
    mode: ComposerOrbMode, listening: Boolean, hasDraft: Boolean, inCall: Boolean,
): InputAction? = when {
    listening -> InputAction.Send
    mode == ComposerOrbMode.Stop -> InputAction.StopJob
    mode == ComposerOrbMode.Queue -> InputAction.Queue
    mode == ComposerOrbMode.Send || hasDraft -> InputAction.Send
    inCall -> null
    else -> InputAction.Mic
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
    var focused by remember { mutableStateOf(false) }
    var drawerOwnsInput by remember { mutableStateOf(false) }
    fun promptText() = draftOwner?.draft ?: state.query
    fun updatePrompt(value: String) {
        if (draftOwner == null) state.query = value else draftOwner.draft = value
    }
    val text = promptText()
    val editor = remember(draftOwner, draftOwner?.chat?.epoch) { DictationEdit() }
    val inputValue = editor.value(text)
    DisposableEffect(editor, attachStore.items.toList(), attachStore.loadingCount, state.editWidgetName) {
        onDispose { editor.cancel() }
    }
    val editName = state.editWidgetName
    val editSpec = editName?.let { file -> runtime.widgets.specs.firstOrNull { it.file.name == file } }
    val motion = LocalPromptMotion.current
    val reduced = LocalReduceMotion.current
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
        val widget = state.editWidgetName?.let { name ->
            runtime.widgets.specs.firstOrNull { it.file.name == name } ?: return
        }
        val body = if (widget == null) p else dev.omalauncher.widgets.editByVoicePrompt(widget) + "\n" + p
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
            val previous = activeTab.chat.state.messages.lastOrNull { it.role == dev.ai.elements.core.model.Role.USER }?.id
            val accepted = runtime.agentHub.sendPrompt(
                body, speakReplies = false, bin = activeTab.bin,
                displayText = if (widget == null) null else p,
                attachments = stagedAttachments, guarded = guarded, admission = admission,
            )
            if (!accepted) {
                updatePrompt(p)
                return
            }
            if (!willQueue && !reduced && p.isNotBlank()) {
                val last = activeTab.chat.state.messages.lastOrNull { it.role == dev.ai.elements.core.model.Role.USER }
                if (last != null && last.id != previous) motion?.accepted(activeTab.chat, last.id)
            }
            if (promptText().trim() == p.trim()) updatePrompt("")
            if (state.editWidgetName == widget?.file?.name) state.editWidgetName = null
            attachStore.clear(deleteOwned = false)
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
        runtime.terminal("${agentInvocation(target.bin, body, deviceControl = runtime.deviceControl.available)}; exec bash", target.name, target)
        state.editWidgetName = null
        state.query = ""
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
    }

    var pendingStart by remember(draftOwner, panelShown) { mutableStateOf<Any?>(null) }

    fun send(
        prompt: String,
        preferDeck: Boolean = false,
        guarded: Boolean = false,
        admission: (() -> Boolean)? = null,
    ) {
        val p = prompt.trim()
        if (state.editWidgetName != editName || editName != null && (editSpec == null || p.isEmpty())) return
        val hasAttachments = (preferDeck || deckDirect) && attachStore.items.isNotEmpty()
        if (p.isEmpty() && !hasAttachments) return
        val canSend = canDispatchLinuxPrompt(linux, runtime.bootstrap.rootfsReady, runtime.linuxStopped)
        val original = promptText()
        val transaction = state.editWidgetName
        val tab = runtime.agentHub.activeTab
        val epoch = tab?.chat?.epoch
        val attachments = attachStore.items.toList()
        pendingStart = null
        val ticket = Any()
        fun dispatchAfterStart() {
            if (pendingStart !== ticket) return
            pendingStart = null
            if (tab === runtime.agentHub.activeTab && tab?.chat?.epoch == epoch && original == promptText() &&
                transaction == state.editWidgetName && attachStore.items == attachments && !attachStore.discarded &&
                hostView.isAttachedToWindow && hostView.hasWindowFocus()
            ) dispatchReadyPrompt(p, preferDeck, guarded, admission)
        }
        if (!canSend) {
            if (runtime.bootstrap.rootfsReady && runtime.linuxStopped) {
                focusManager.clearFocus()
                keyboard?.hide()
                pendingStart = ticket
                runtime.runWhenLinuxReady { dispatchAfterStart() }
                return
            }
            return offerLinux()
        }
        if (runtime.bootstrap.rootfsReady && !runtime.linuxRunning) {
            pendingStart = ticket
            runtime.runWhenLinuxReady { dispatchAfterStart() }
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

    fun drawer() = if (state.drawerShown) runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it)?.second } else null

    fun submit() {
        editor.cancel()
        val current = promptText()
        if (state.editWidgetName != null) return send(current)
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

    var turn by remember { mutableStateOf(DictationTurn()) }
    var spokenAt by remember { mutableStateOf(DictationDraft("", 0, 0)) }
    val owner = runtime.agentHub.activeTab
    val epoch = owner?.chat?.epoch
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    fun resumed() = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)

    fun cancelRecording(save: Boolean = false) {
        editor.cancel()
        turn.revoke()
        if (save && speech.listening && speech.text.isNotBlank() && promptText() == spokenAt.text &&
            context.hasPermission(Manifest.permission.RECORD_AUDIO) &&
            speech.startedWith == dev.omalauncher.voice.AssistantVoice.options(context) && context.voiceUnlocked()
        ) {
            updatePrompt(spokenAt.insert(speech.text).text)
        }
        speech.cancel()
    }

    LifecycleResumeEffect(owner, epoch, draftOwner) {
        if (deckDirect && !speech.listening) {
            dev.omalauncher.voice.AssistantAsr.prepare(context, dev.omalauncher.voice.VoiceSource.Home)
        }
        onPauseOrDispose {
            editor.cancel()
            pendingStart = null
            motion?.finish()
            if (speech.listening && !speech.awaitingSystemInput) cancelRecording(save = owner?.chat?.epoch == epoch)
        }
    }
    DisposableEffect(owner, epoch) {
        onDispose { state.editWidgetName = null }
    }

    fun endRecording(send: Boolean) {
        if (!speech.listening) return
        if (send && turn.saving) {
            turn.requestFinalSend()
            return
        }
        val stop = turn.finish(send, speech.text)
        if (!send && (stop || turn.sending)) {
            val current = promptText()
            val partial = speech.text
            if (current != spokenAt.text && current != turn.preview) return cancelRecording()
            if (current == spokenAt.text && partial.any(Char::isLetterOrDigit) &&
                speech.startedWith == dev.omalauncher.voice.AssistantVoice.options(context) &&
                context.voiceUnlocked() && context.hasPermission(Manifest.permission.RECORD_AUDIO)
            ) {
                val result = spokenAt.insert(partial)
                editor.input(TextFieldValue(result.text, TextRange(result.cursor)))
                updatePrompt(result.text)
            }
            turn.savePreview(promptText())
        }
        if (stop) speech.stop()
    }

    fun listen(hold: Boolean) {
        if (OmalauncherVoiceInteractionService.inCall()) return
        if (speech.listening || !resumed() || !context.voiceUnlocked()) return
        pendingStart = null
        editor.cancel()
        val original = inputValue
        val insertion = DictationDraft(original.text, original.selection.start, original.selection.end)
        val attempt = DictationTurn()
        turn = attempt
        spokenAt = insertion
        val tab = runtime.agentHub.activeTab
        val target = tab?.let { dev.omalauncher.voice.VoiceSession.AssistantTarget(it) }
        val originalAttachments = attachStore.items.toList()
        val widgetName = state.editWidgetName
        val standalone = original.text.isBlank() && originalAttachments.isEmpty() && widgetName == null
        val edge = speech.edgeAvailable
        val guarded = EdgePrefs.enabled(context, "guard") || dev.omalauncher.voice.AssistantVoice.options(context).checks(dev.omalauncher.voice.VoiceSource.Home)
        focusManager.clearFocus()
        keyboard?.hide()
        attachSheetOpen = false
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val editDraft = edge && deckDirect && widgetName == null && original.composition == null &&
            dev.omalauncher.voice.DictationModel.enabled(context)
        speech.start(hold = true, command = hold || guarded, editDraft = editDraft) { heard ->
            if (turn !== attempt || !context.voiceUnlocked()) return@start
            val current = speech.startedWith
            val allowed = {
                context.voiceUnlocked() && context.hasPermission(Manifest.permission.RECORD_AUDIO) && current == dev.omalauncher.voice.AssistantVoice.options(context) &&
                    tab === runtime.agentHub.activeTab && target?.isCurrent(runtime.agentHub) != false
            }
            if (!allowed() || promptText() != (attempt.preview ?: original.text) || widgetName != state.editWidgetName) return@start
            if (heard.isBlank() && attempt.preview != null) return@start
            val result = insertion.insert(heard)
            editor.input(TextFieldValue(result.text, if (heard.isBlank()) original.selection else TextRange(result.cursor)))
            updatePrompt(result.text)
            val review = speech.error != null || speech.needsReview
            val save = attempt.saving
            val sendNow = attempt.takeSend(heard, review)
            if (!resumed()) return@start
            if (save && editDraft && !review) {
                editor.edit(context, attachScope, insertion, heard, valid = { expected ->
                    turn === attempt && resumed() && allowed() && promptText() == expected && state.editWidgetName == null &&
                        state.agentDeckActive && !state.drawerBarActive && originalAttachments == attachStore.items &&
                        !attachStore.discarded && attachStore.loadingCount == 0
                }, write = ::updatePrompt)
            }
            if (!sendNow) return@start
            if (originalAttachments != attachStore.items || attachStore.discarded || attachStore.loadingCount > 0) return@start
            if (edge && standalone && runtime.routeVoice(context, attachScope, heard, allowed)) {
                if (promptText() == result.text) updatePrompt("")
                return@start
            }
            if (guarded && (!deckDirect || !linux || tab?.approvals?.isNotEmpty() == true)) return@start
            send(result.text, guarded = guarded, admission = allowed.takeIf { current.checks(dev.omalauncher.voice.VoiceSource.Home) })
        }
    }

    val permissionError = stringResource(R.string.prompt_speech_mic_permission)
    var permissionRequested by remember(owner, epoch, draftOwner) { mutableStateOf(false) }
    // A press that had to ask Android for the mic first can't still be held.
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                permissionRequested = false
                speech.error = permissionError
            } else if (permissionRequested && resumed()) {
                permissionRequested = false
                listen(hold = false)
            }
        }
    LifecycleResumeEffect(owner, epoch, draftOwner) {
        if (permissionRequested && context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            permissionRequested = false
            listen(hold = false)
        }
        onPauseOrDispose {}
    }

    fun talk(hold: Boolean) {
        if (speech.listening && turn.saving) speech.cancel()
        if (speech.listening || !resumed()) return
        if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            listen(hold)
        } else if (!permissionRequested) {
            permissionRequested = true
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun tapMic() {
        if (OmalauncherVoiceInteractionService.inCall()) return
        if (!opensVoice || activeAgent == null) return talk(hold = false)
        runtime.voice.prefer(activeAgent)
        runtime.openVoice()
    }

    fun submitInput() {
        if (attachStore.loadingCount > 0) return
        if (speech.listening && turn.saving && turn.preview == spokenAt.text) speech.cancel()
        if (speech.listening) endRecording(send = true) else submit()
    }

    LaunchedEffect(state.promptRequest) {
        if (state.promptRequest == PromptRequest.Listen || state.promptRequest == PromptRequest.Type) {
            lifecycle.currentStateFlow.first { it.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
        }
        when (state.promptRequest) {
            PromptRequest.Type -> {
                focus.requestFocus()
                keyboard?.show()
            }
            PromptRequest.Send -> submitInput()
            PromptRequest.Listen -> if (state.editWidgetName == null || editSpec != null) tapMic()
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
    val listening = speech.listening && !turn.saving
    BackHandler(enabled = listening) { cancelRecording() }
    val shown = if (listening) {
        val result = spokenAt.insert(speech.text)
        TextFieldValue(result.text, TextRange(result.cursor))
    } else inputValue
    fun changeEditor(value: TextFieldValue) {
        if (listening) return
        if (speech.listening && turn.saving && value != inputValue) speech.cancel()
        editor.input(value)
        if (value.text != promptText()) {
            pendingStart = null
            updatePrompt(value.text)
        }
        speech.error = null
    }
    val hint =
        when {
            listening -> stringResource(R.string.prompt_listening)
            deckDirect && activeDeckCall() != null -> stringResource(R.string.digital_assistant_ask_hint)
            deckDirect ->
                runtime.agentHub.activeTab?.let { stringResource(R.string.prompt_hint_ask, it.bin) }
                    ?: stringResource(R.string.prompt_hint_apps)
            !linux || agent == null -> stringResource(R.string.prompt_hint_apps)
            else -> stringResource(R.string.prompt_hint_ask, agent.bin)
        }

    val canAttach = draftOwner != null && deckAgent != null && linux
    PromptBar(
        runtime = runtime,
        modifier = modifier,
        launcher = state,
        deckDirect = deckDirect,
        focus = focus,
        onFocus = { focused = it },
        shown = shown,
        onEdit = { changeEditor(it) },
        dictation = editor,
        onClear = {
            editor.cancel()
            if (turn.saving) speech.cancel()
            if (!speech.listening) {
                pendingStart = null
                updatePrompt("")
            }
        },
        onSubmit = { submitInput() },
        onStop = { runtime.agentHub.activeTab?.let { runtime.agentHub.cancel(it.bin) } },
        enter = drawer()?.enterHint() ?: stringResource(R.string.prompt_enter_ask),
        drawerKey = { drawerKey(it) },
        hint = hint,
        enabled = editName == null || editSpec != null,
        speech = speech,
        listening = listening,
        finishing = turn.finishing,
        sending = turn.sending,
        onMic = { hold -> if (hold) talk(true) else tapMic() },
        onEnd = { endRecording(false) },
        onCancel = { cancelRecording() },
        attachStore = attachStore,
        canAttach = canAttach,
        attachSheetOpen = attachSheetOpen,
        onAttach = { attachSheetOpen = !attachSheetOpen },
        note = {
            if (editName != null) {
                BasicText(
                    stringResource(R.string.voice_note_edit, editSpec?.name ?: editName),
                    Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.files_cancel)) {
                        if (speech.listening) cancelRecording()
                        state.editWidgetName = null
                    }.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = Mono.copy(color = if (editSpec == null) Palette.red else Palette.accent, fontSize = TextSize.Small),
                )
            }
        },
    )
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
            onCaptureScreen = { captureCurrentScreen() },
            onPasteClipboard = { pasteFromClipboard(context, runtime, attachStore, attachScope) },
            onSendNow = {
                attachSheetOpen = false
                send(promptText(), preferDeck = true)
            },
            onDismiss = { attachSheetOpen = false },
        )
    }
}

internal fun pasteFromClipboard(
    context: android.content.Context,
    runtime: Runtime,
    attachStore: dev.omalauncher.voice.DeckAttachmentStore,
    attachScope: kotlinx.coroutines.CoroutineScope,
) {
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

@Composable
internal fun PromptBar(
    runtime: Runtime,
    modifier: Modifier,
    focus: FocusRequester,
    onFocus: (Boolean) -> Unit,
    shown: TextFieldValue,
    onEdit: (TextFieldValue) -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
    onStop: () -> Unit,
    hint: String,
    speech: Speech,
    listening: Boolean,
    onMic: (Boolean) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit,
    attachStore: dev.omalauncher.voice.DeckAttachmentStore,
    canAttach: Boolean,
    attachSheetOpen: Boolean,
    onAttach: () -> Unit,
    enabled: Boolean = true,
    finishing: Boolean = false,
    sending: Boolean = false,
    launcher: LauncherState? = null,
    deckDirect: Boolean = true,
    canEditQueue: () -> Boolean = { true },
    inputEnabled: Boolean = true,
    dictation: DictationEdit? = null,
    enter: String = stringResource(R.string.prompt_enter_ask),
    drawerKey: (String) -> Boolean = { false },
    note: @Composable () -> Unit = {},
) {
    val text = shown.text
    val panelShown = launcher?.drawerBarActive == true
    val motion = LocalPromptMotion.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(attachStore, attachStore.lastError) {
        if (attachStore.lastError != null) {
            delay(2_600L)
            attachStore.lastError = null
        }
    }
    val gap = with(LocalDensity.current) { HomeGap.roundToPx() }
    val edge = with(LocalDensity.current) { EdgeGap.roundToPx() }
    Column(
        modifier
            .fillMaxWidth()
            // Compose's focus search passes over home's tiles from the bar: the pages span the whole screen, under the bar too.
            .focusProperties { if (launcher != null && !panelShown && !(LauncherStyle.recentApps && recentApps(runtime, 1).isNotEmpty())) up = launcher.homeEntry }
            .pointerInput(Unit) {
                detectTapGestures {
                    focus.requestFocus()
                    keyboard?.show()
                }
            }.padding(start = EdgeGap, top = HomeGap, end = EdgeGap, bottom = EdgeGap),
    ) {
        note()
        speech.error?.takeIf { !listening }?.let {
            BasicText(
                it,
                Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        val height = if (launcher == null) p.height else 0
                        layout(p.width, height) { p.placeRelative(0, height - p.height) }
                    }.then(if (launcher == null) Modifier else Modifier.background(Palette.background))
                    .clickable { speech.error = null }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = Mono.copy(color = if (launcher == null) MaterialTheme.colorScheme.error else Palette.red, fontSize = TextSize.Small),
            )
        }
        val nothing = LauncherStyle.isNothing
        val activeAccent = if (nothing) LocalNothingSurfaceColors.current.signal else Palette.accent
        val showDictation = listening && !finishing
        val attachCount = if (deckDirect) attachStore.items.size else 0
        val hasSend = resolvePromptCanSend(text, attachCount, listening, enter)
        val activeDeckTab = runtime.agentHub.activeTab.takeIf { deckDirect }
        val deckBusy = activeDeckTab?.let { it.busy && it.approvals.isEmpty() } == true
        val deckQueues = activeDeckTab?.let { it.busy || it.approvals.isNotEmpty() || (it.queue.isNotEmpty() && !it.queuePaused) } == true
        val orbMode = resolveComposerOrbMode(hasSend, listening, if (hasSend) deckQueues else deckBusy)
        val activeCall = activeDeckCall()
        val call = activeCall.takeIf { deckDirect }
        val timeout = androidx.compose.ui.platform.LocalViewConfiguration.current.doubleTapTimeoutMillis
        var restoringInput by remember { mutableStateOf(false) }
        LaunchedEffect(call) {
            if (call != null) restoringInput = true
            else if (restoringInput) {
                delay(timeout)
                restoringInput = false
            }
        }
        val primary = promptAction(orbMode, listening, text.isNotBlank() || attachCount > 0, activeCall != null)
        val canSubmit = (hasSend || (listening && !finishing && speech.text.any(Char::isLetterOrDigit))) &&
            attachStore.loadingCount == 0 && enabled
        val latestSubmit by rememberUpdatedState(onSubmit)
        @Composable
        fun PrimaryAction(action: InputAction) {
            InputControl(
                action = action,
                accent = activeAccent,
                foreground = if (nothing) MaterialTheme.colorScheme.onPrimary else Palette.background,
                enabled = (call != null || !restoringInput) &&
                    (action != InputAction.Send && action != InputAction.Queue || canSubmit),
                onTap = {
                    when (action) {
                        InputAction.Mic -> onMic(false)
                        InputAction.Send, InputAction.Queue -> latestSubmit()
                        InputAction.StopJob -> onStop()
                    }
                },
                onHold = { onMic(true) },
                onRelease = { onEnd() },
                onCancel = { onCancel() },
            )
        }
        @Composable
        fun LeadingAction() {
            ComposerLeadingButton(
                icon = when {
                    canAttach || launcher == null -> ComposerIcon.Media
                    panelShown -> ComposerIcon.Search
                    else -> ComposerIcon.Apps
                },
                recording = listening,
                revoking = sending,
                open = attachSheetOpen,
                attached = attachCount > 0,
                accent = activeAccent,
                onStop = { onEnd() },
                onCancel = { onCancel() },
            ) {
                if (canAttach) {
                    keyboard?.hide()
                    if (ime.getBottom(density) <= 0) focusManager.clearFocus()
                    onAttach()
                } else if (panelShown) focus.requestFocus() else launcher?.open() ?: onAttach()
            }
            if (activeCall == null) SpeechActionSlot(runtime)
        }
        @Composable
        fun ClearAction() {
            if (dictation != null && !listening && text.isNotEmpty() && dictation.canUndo) {
                DictationUndo(dictation, activeAccent)
            } else {
                ComposerClearButton(text.isNotEmpty() && !listening, activeAccent, onClick = onClear)
            }
        }
        val queueTab = if (deckDirect) runtime.agentHub.activeTab else null
        if (queueTab != null) {
            PromptQueueStrip(
                items = queueTab.queue.toList(),
                paused = queueTab.queuePaused,
                onRemove = { if (canEditQueue()) runtime.agentHub.removeQueued(it, queueTab.bin) },
                onEdit = { id ->
                    if (canEditQueue()) runtime.agentHub.takeQueuedForEdit(id, queueTab.bin)?.let { item ->
                        onEdit(TextFieldValue(item.text, TextRange(item.text.length)))
                        attachStore.items.addAll(item.attachments)
                        focus.requestFocus()
                        keyboard?.show()
                    }
                },
                onSendNow = { if (canEditQueue()) runtime.agentHub.sendQueuedNow(it, queueTab.bin) },
                onResume = { if (canEditQueue()) runtime.agentHub.resumeQueue(queueTab.bin) },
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
        val fieldModifier =
            Modifier
                .weight(1f)
                .onGloballyPositioned { motion?.field = it }
                .dictationProgress(dictation, activeAccent)
                .composerHeight(LocalReduceMotion.current)
                .focusRequester(focus)
                .pointerInput(listening) {
                    if (listening) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            while (true) {
                                val p = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                val delta = p.position - down.position
                                if (delta.x < -48.dp.toPx() && kotlin.math.abs(delta.y) < 30.dp.toPx()) {
                                    p.consume()
                                    onCancel()
                                    break
                                }
                                if (kotlin.math.abs(delta.y) > viewConfiguration.touchSlop) {
                                    break
                                }
                                if (!p.pressed) {
                                    if (delta.getDistance() <= viewConfiguration.touchSlop) {
                                        onEnd()
                                        focus.requestFocus()
                                        keyboard?.show()
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
                .onFocusChanged {
                    focused = it.isFocused
                    onFocus(it.isFocused)
                    launcher?.promptFocused = it.isFocused
                    if (it.isFocused && !panelShown && launcher != null && !launcher.agentDeckActive) launcher.open()
                }
                // The soft keyboard would otherwise keep Esc to itself.
                .onInterceptKeyBeforeSoftKeyboard { e ->
                    if (e.key != Key.Escape || !panelShown) return@onInterceptKeyBeforeSoftKeyboard false
                    if (e.type == KeyEventType.KeyUp) {
                        focusManager.clearFocus()
                        launcher.close()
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

        BoxWithConstraints(Modifier.fillMaxWidth().onSizeChanged { size ->
            if (!panelShown && size.height > 0) launcher?.barHeight = size.height + gap + edge
        }) {
            val stack = call != null && maxWidth < CallCapsuleWidth + 180.dp
            val fieldRow = when {
                call == null -> Modifier
                stack -> Modifier.padding(bottom = PromptBarHeight + 4.dp)
                else -> Modifier.padding(end = CallCapsuleWidth + 8.dp)
            }
            if (nothing) {
                val scheme = MaterialTheme.colorScheme
                val surfaces = LocalNothingSurfaceColors.current
                val reduceMotion = LocalReduceMotion.current
                val pillShape = RoundedCornerShape(NothingTokens.ComposerRadius)
                val pillBorder =
                    animateColorAsState(
                        targetValue = if (focused) surfaces.signal else surfaces.border,
                        animationSpec = MotionSpecs.colorSpec(reduceMotion),
                        label = "composerBorder",
                    )
                val pillFill = surfaces.promptBarFill
                Row(
                    fieldRow
                        .fillMaxWidth()
                        .graphicsLayer {
                            val p = launcher?.drawerProgress?.coerceIn(0f, 1f) ?: 0f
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
                            .dictationGlow(speech, showDictation, activeAccent, pillFill, pillShape)
                            .padding(start = if (deckDirect) 2.dp else 6.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LeadingAction()
                        BasicTextField(
                            value = shown,
                            enabled = inputEnabled,
                            onValueChange = onEdit,
                            readOnly = listening,
                            maxLines = 4,
                            textStyle = Mono.copy(fontSize = 16.sp, lineHeight = 22.sp, color = scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { latestSubmit() }),
                            modifier = fieldModifier,
                            decorationBox = { inner ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 6.dp)) {
                                    Box {
                                        if (shown.text.isEmpty()) {
                                            BasicText(hint, Modifier.promptHint(motion), style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 16.sp, lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        inner()
                                    }
                                }
                            },
                        )
                        if (call == null || stack) ClearAction()
                    }

                    if (primary != null) PrimaryAction(primary)
                }
            } else {
                Row(
                    fieldRow.fillMaxWidth().tile(focused),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = PromptBarHeight)
                            .dictationGlow(speech, showDictation, activeAccent, Palette.background, LauncherStyle.shape())
                            .padding(start = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LeadingAction()
                        BasicTextField(
                            value = shown,
                            enabled = inputEnabled,
                            onValueChange = onEdit,
                            readOnly = listening,
                            maxLines = 4,
                            textStyle = Mono.copy(fontSize = TextSize.Item, color = Palette.foreground),
                            cursorBrush = SolidColor(activeAccent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { latestSubmit() }),
                            modifier = fieldModifier,
                            decorationBox = { inner ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                                    Box {
                                        if (shown.text.isEmpty()) {
                                            BasicText(hint, Modifier.promptHint(motion), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        inner()
                                    }
                                }
                            },
                        )
                        if (call == null || stack) ClearAction()
                    }
                    if (primary != null) PrimaryAction(primary)
                }
            }
            if (call != null) {
                val prefs = runtime.digitalAssistant.state.collectAsState().value.prefs
                CallCapsule(call, prefs.hapticsEnabled, Modifier.align(Alignment.BottomEnd))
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
    return remember(agent, linux, resumes) {
        dev.omalauncher.voice.homeVoiceRoute(
            dev.omalauncher.voice.HomeVoiceEntry.Mic,
            dev.omalauncher.voice.VOICE_MODE_ENABLED && linux && runtime.voice.opensFor(agent),
        ) == dev.omalauncher.voice.HomeVoiceRoute.Conversation
    }
}
