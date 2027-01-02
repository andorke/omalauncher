package dev.omalauncher

import dev.omalauncher.voice.voiceUnlocked
import dev.omalauncher.assistant.TraceKind
import dev.omalauncher.assistant.TraceRef
import dev.omalauncher.assistant.TaskTrace

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.Intent
import androidx.core.content.ContextCompat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.voice.HomeVoiceEntry
import dev.omalauncher.voice.HomeVoiceRoute
import dev.omalauncher.voice.homeVoiceRoute
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.AudioBridge
import dev.omalauncher.linux.Bootstrap
import dev.omalauncher.linux.EDIT_COMMAND
import dev.omalauncher.linux.FILES_COMMAND
import dev.omalauncher.linux.TERMINAL_COMMAND
import dev.omalauncher.linux.VOICE_COMMAND
import dev.omalauncher.linux.Gpu
import dev.omalauncher.linux.GigaChatController
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.LinuxDns
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.OpenBridge
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.linux.ComputerLink
import dev.omalauncher.linux.DeviceGuestAssets
import dev.omalauncher.linux.DeviceSync
import dev.omalauncher.linux.Pacman
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.ProxyBridge
import dev.omalauncher.linux.SessionBus
import dev.omalauncher.linux.SystemUpdates
import dev.omalauncher.linux.LauncherFont
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.bundledIcons
import dev.omalauncher.linux.defaultApps
import dev.omalauncher.linux.rootFlags
import dev.omalauncher.linux.matches
import dev.omalauncher.linux.run
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.system.declares
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.ui.home.Gestures
import dev.omalauncher.ui.home.GlanceStore
import dev.omalauncher.ui.KeyboardBridge
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.assistant.AgentHubChatProvider
import dev.omalauncher.assistant.AssistantTask
import dev.omalauncher.assistant.AssistantTaskStore
import dev.omalauncher.assistant.BackgroundRetry
import dev.omalauncher.assistant.BackgroundTickOutcome
import dev.omalauncher.assistant.EnvironmentAvailability
import dev.omalauncher.assistant.canAnalyzeSnapshot
import dev.omalauncher.assistant.PhoneFolderFileProvider
import dev.omalauncher.assistant.ProotTaskExecutionTransport
import dev.omalauncher.assistant.ScheduledDispatchAction
import dev.omalauncher.assistant.ScheduledTaskNotifier
import dev.omalauncher.assistant.SnapshotDiscoveryModelClient
import dev.omalauncher.assistant.SourceIndexStore
import dev.omalauncher.assistant.TaskArtifactStore
import dev.omalauncher.assistant.TaskCoordinator
import dev.omalauncher.assistant.TaskDiscovery
import dev.omalauncher.assistant.TaskExecutionProfile
import dev.omalauncher.assistant.TaskRun
import dev.omalauncher.assistant.TaskBlockReason
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.assistant.TaskRunStatus
import dev.omalauncher.voice.ScheduledTurn
import dev.omalauncher.assistant.TaskSelection
import dev.omalauncher.assistant.TaskRunner
import dev.omalauncher.assistant.TaskSource
import dev.omalauncher.assistant.TaskSourceCatalog
import dev.omalauncher.assistant.TaskSourceReader
import dev.omalauncher.assistant.TaskSourceType
import dev.omalauncher.assistant.TaskSourceAvailability
import dev.omalauncher.assistant.TaskWakeScheduler
import dev.omalauncher.assistant.WorkManagerTaskWakeBackend
import dev.omalauncher.assistant.resolveAssistantBackend
import dev.omalauncher.system.postNotification
import dev.omalauncher.system.registerNotExported
import dev.omalauncher.system.ShizukuHost
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceControlHostImpl
import dev.omalauncher.voice.AgentConnectionFactory
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.Speaker
import dev.omalauncher.voice.Speech
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.ui.home.TerminalTiles
import dev.omalauncher.ui.terminal.TerminalWindows
import dev.omalauncher.terminal.TerminalLibrary
import dev.omalauncher.ui.WindowManager
import dev.omalauncher.ui.bitmapMask
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.decodeImageIcon
import dev.omalauncher.ui.decodeSvgIcon
import dev.omalauncher.upgrade.Provisioner
import dev.omalauncher.wayland.AndroidClipboard
import dev.omalauncher.wayland.GuestImages
import dev.omalauncher.wayland.OutputInfo
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.runtime.Dictation
import dev.omalauncher.widgets.runtime.PhoneLocation
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.NotificationDots
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.apps.AppUsage
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.apps.androidShortcutKey
import dev.omalauncher.linux.LinuxAppCatalog
import dev.omalauncher.overlay.OverlayDiagnostics
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.ui.applyDotIconLook

class Runtime(
    private val context: Context,
) {
    val proot = Proot(context)
    val wm = WindowManager()
    val server = WaylandServer(proot.waylandSocket.path, wm).also { wm.server = it }
    private val guestImages = GuestImages(context, File(proot.tmpDir, "clipboard"), proot::guestPath)
    val keyboard = KeyboardBridge(wm, guestImages)
    val terminals = TerminalTiles(this)
    val style = StyleStore(context)
    val overlay = OverlayDiagnostics(BuildConfig.DEBUG)
    val terminalFont = TerminalFont(proot, style)
    val launcherFont = LauncherFont(proot, style, context.resources).also { it.restore() }
    val gestures = Gestures(context, style)
    val linuxApps = LinuxAppCatalog(context, proot)
    val androidApps = AndroidAppCatalog(context)
    val usage = AppUsage(context)
    val themes = ThemeStore(context, proot, style, isLinux = { linux }, onConfigChanged = ::syncGuest)
    private val audio = AudioBridge(proot)
    private val sessionBus = SessionBus(proot)
    private val openBridge = OpenBridge(context, proot, onOpenFiles = ::openFiles, onOpenVoice = ::openVoice, onEdit = ::edit)
    val agents = AgentStore(proot, text = { id, arg -> context.getString(id, arg) }, onChanged = { invalidateVerifiedAssistantBackend(); syncGuest() })
    val pacman = Pacman(context, proot)
    val widgets = WidgetEngine(context, proot, this)
    val nativeWidgets by lazy { dev.omalauncher.appwidgets.NativeWidgetHost(context) { widgets } }

    val dictation = Dictation(context)

    val location = PhoneLocation(context)

    val calendar = PhoneCalendar(context)

    val phoneFolders = PhoneFolders(context)

    /** `omalauncher` in the guest; `phone` is its old name. */
    internal val phoneBridge by lazy { PhoneBridge(context, proot, location, calendar, { widgets }, androidApps, phoneFolders, { computerLink }, { deviceSync }, { proxyBridge }, scope, { style }, { assistantTasks.tasksBridge }, deviceControl) }
    val proxyBridge by lazy { ProxyBridge(context, proot, scope) }

    private val gigaChatLazy: Lazy<GigaChatController> =
        lazy {
            GigaChatController.create(context, proot) { linux }.also { controller ->
                controller.onSessionInvalidated = {
                    if (agentHubLazy.isInitialized()) agentHub.release("opencode")
                }
            }
        }
    val gigaChat: GigaChatController by gigaChatLazy

    /** Computers linked through the Omarchy plugin, over SSH to the guest. */
    val computerLink: ComputerLink by lazy { ComputerLink(context, proot, widgets, themes, scope, { deviceSync.devices.isNotEmpty() }).also { it.onPauseChanged = { deviceSync.pauseChanged() } } }

    val deviceSync: DeviceSync by lazy { DeviceSync(context, proot, { computerLink.phoneId }, { computerLink.paused }, scope) }

    val speaker = Speaker(context)

    internal val taskTrace by lazy { TaskTrace.open(context.noBackupFilesDir) }

    private val agentHubLazy: Lazy<AgentHub> =
        lazy {
            AgentHub.create(
                context = context,
                proot = proot,
                agents = agents,
                proxyBridge = proxyBridge,
                canLaunch = { linuxRunning },
                deviceControlAvailable = deviceControl.available,
                onCancelDeviceControl = { deviceControl.cancelActiveSession() },
                onUserPromptStarted = { if (deviceControlLazy.isInitialized()) deviceControl.clearUserStopGuard() },
                mascotNameProvider = { style.style[Style.MASCOT_NAME] },
                sharedFacts = { liveStore.sharedFacts },
            ).also { hub ->
                hub.taskTrace = taskTrace
                hub.onTranscriptSaved = { _, _ ->
                    onAssistantSessionEvent("transcript_updated")
                }
                hub.onUserTurnCompleted = { _ ->
                    onAssistantSessionEvent("user_turn_completed")
                }
            }
        }
    val agentHub by agentHubLazy
    internal val voiceCalls by lazy { dev.omalauncher.digitalassistant.vis.PetrCallOwner(context.applicationContext, this) }
    internal val liveAgent by lazy { dev.omalauncher.voice.live.CallAgent(context.applicationContext, this) }
    internal val liveStore by lazy { dev.omalauncher.voice.live.LiveStore(context) }

    private val assistantWakeScheduler by lazy { TaskWakeScheduler(WorkManagerTaskWakeBackend(context)) }

    private val assistantChatProvider by lazy {
        AgentHubChatProvider(
            hubProvider = { if (agentHubLazy.isInitialized()) agentHub else null },
            voiceStorageDir = File(context.filesDir, "voice"),
            includeSummaries = true,
        )
    }

    private val assistantTasksLazy: Lazy<TaskCoordinator> =
        lazy {
            val dir = LauncherData.assistantDir(context)
            val taskStore = AssistantTaskStore(dir)
            val indexStore = SourceIndexStore(dir)
            val artifacts = TaskArtifactStore(dir)
            val reader =
                TaskSourceReader(
                    indexStore = indexStore,
                    chatProvider = assistantChatProvider,
                    fileProvider = PhoneFolderFileProvider({ phoneFolders }, { uri -> context.contentResolver.openInputStream(uri) }),
                    context = context,
                )
            val transport =
                ProotTaskExecutionTransport(
                    connectionFactory = AgentConnectionFactory(proot, dispatchOnMain = false),
                    awaitProxyReady = { bin -> proxyBridge.awaitReadyForBin(bin) },
                )
            val discovery =
                TaskDiscovery(
                    SnapshotDiscoveryModelClient(
                        transport = transport,
                        sandboxBaseDir = dir,
                        environmentProvider = ::currentAssistantEnvironment,
                    ),
                )
            val runner = TaskRunner(artifacts, transport).also { it.tracing = taskTrace }
            TaskCoordinator(
                store = taskStore,
                sourceIndexStore = indexStore,
                artifactStore = artifacts,
                sourceReader = reader,
                discovery = discovery,
                runner = runner,
                wakeScheduler = assistantWakeScheduler,
                sandboxBaseDir = dir,
                canInspectSources = { context.voiceUnlocked() && voiceCalls.current == null },
                ownsConversation = { key ->
                    context.voiceUnlocked() && agentHubLazy.isInitialized() &&
                        agentHub.tabs.any { it.followKey == key && it.busy && !it.guarded }
                },
                onCallStopped = { id -> scope.launch(Dispatchers.Main.immediate) { liveAgent.stop(id) } },
                contextChats = { state ->
                    val connected = state.sources.values.filter { it.type == TaskSourceType.CHAT_SESSION }
                    val live = if (agentHubLazy.isInitialized()) agentHub.tabs.toList() else emptyList()
                    val chats = live.mapNotNull { tab ->
                        if (tab.guarded || connected.any { it.targetChat == tab.followKey && it.availability == TaskSourceAvailability.REVOKED }) {
                            return@mapNotNull null
                        }
                        tab.bin to dev.omalauncher.assistant.ChatConversationSnapshot(
                            tab.followKey, tab.transcript.toList(), tab.sessionId, activeTurn = tab.busy,
                        )
                    }
                    val known = live.mapTo(hashSetOf()) { it.followKey }
                    val saved = connected.filter { it.enabled && it.availability == TaskSourceAvailability.AVAILABLE &&
                        it.targetChat != null && it.targetChat !in known && !it.isAmbiguousLegacyChat }
                    chats + saved.groupBy { it.reference.substringBefore(':') }.flatMap { (bin, sources) ->
                        val allowed = sources.mapTo(hashSetOf()) { it.targetChat }
                        assistantChatProvider.readConversations("$bin:*").orEmpty()
                            .filter { it.conversationId in allowed }
                            .distinctBy { it.conversationId }
                            .map { bin to it }
                    }
                },
                onScheduledStopped = { id ->
                    scope.launch(Dispatchers.Main.immediate) {
                        if (agentHubLazy.isInitialized()) {
                            agentHub.tabs.firstOrNull { it.scheduledTurn?.id == id }?.let { agentHub.cancel(it.bin) }
                        }
                    }
                },
            ).also { coordinator ->
                coordinator.tracing = taskTrace
                coordinator.recoverAfterCrash()
                taskTrace.maintain(coordinator.uiState.runs.filter { it.isActive }.mapTo(mutableSetOf()) { it.taskId })
            }
        }
    val assistantTasks: TaskCoordinator by assistantTasksLazy

    private val digitalAssistantLazy =
        lazy {
            dev.omalauncher.digitalassistant.state.AssistantController(
                dev.omalauncher.digitalassistant.state.AssistantPrefsStore(
                    File(context.filesDir, dev.omalauncher.digitalassistant.state.AssistantPrefsStore.FILE_NAME),
                ),
            )
        }
    val digitalAssistant: dev.omalauncher.digitalassistant.state.AssistantController by digitalAssistantLazy

    internal fun assistantAttachments(tab: dev.omalauncher.voice.AgentTab): dev.omalauncher.voice.DeckAttachmentStore =
        tab.assistantStore ?: dev.omalauncher.voice.DeckAttachmentStore(context, proot).also { tab.assistantStore = it }

    internal fun deckAttachments(tab: dev.omalauncher.voice.AgentTab?): dev.omalauncher.voice.DeckAttachmentStore =
        tab?.attachmentStore ?: dev.omalauncher.voice.DeckAttachmentStore(context, proot).also { tab?.attachmentStore = it }

    private val voiceSession =
        lazy {
            VoiceSession(
                context = context,
                proot = proot,
                agents = agents,
                speaker = speaker,
                hub = agentHub,
                deviceControlAvailable = deviceControl.available,
                initialSttPausedForDeviceControl = mainDeviceControlActive,
            ) { style.style[Style.AGENT_DECK] == "on" }
        }
    val voice by voiceSession

    @Volatile
    private var activeVoiceActivity = WeakReference<VoiceActivity>(null)

    @Volatile
    internal var mainDeviceControlActive = false
        private set

    @MainThread
    fun attachVoiceActivity(activity: VoiceActivity) {
        activeVoiceActivity = WeakReference(activity)
        if (mainDeviceControlActive) {
            if (voiceSession.isInitialized()) {
                voice.pauseSttForDeviceControl(backgroundedVoice = false)
            } else {
                Speech.cancelActive()
            }
        }
    }

    @MainThread
    fun detachVoiceActivity(activity: VoiceActivity) {
        if (activeVoiceActivity.get() === activity) activeVoiceActivity.clear()
    }

    val glance by lazy { GlanceStore(context, calendar, location, widgets.services, scope) }

    private val notificationShade by lazy {
        dev.omalauncher.system.NotificationShadeOpener(
            context,
            dev.omalauncher.system.PhoneControlHost(context),
            dev.omalauncher.system.ShizukuHost(context),
            scope,
        )
    }

    private val deviceControlLazy: Lazy<DeviceControlHost> =
        lazy {
            DeviceControlHostImpl(
                context = context,
                proot = proot,
                shizuku = ShizukuHost(context),
                androidApps = androidApps,
                scope = scope,
                onMainSessionStart = {
                    scope.launch(Dispatchers.Main.immediate) {
                        mainDeviceControlActive = true
                        val activity = activeVoiceActivity.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                        if (voiceSession.isInitialized()) {
                            voice.pauseSttForDeviceControl(backgroundedVoice = activity != null)
                        } else {
                            Speech.cancelActive()
                        }
                        activity?.let { runCatching { it.moveTaskToBack(true) } }
                    }
                },
                onMainSessionEnd = {
                    scope.launch(Dispatchers.Main.immediate) {
                        mainDeviceControlActive = false
                        if (voiceSession.isInitialized()) voice.resumeSttAfterDeviceControl()
                        dev.omalauncher.voice.WakeListening.sync(context)
                    }
                },
                onTaskStoppedByUser = { id ->
                    scope.launch(Dispatchers.Main.immediate) { assistantTasks.stopCallTask(id) }
                },
                onAllVirtualSessionsStoppedByUser = {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (agentHubLazy.isInitialized()) {
                            agentHub.cancelIfDeviceControlOnly()
                        }
                    }
                },
            )
        }
    val deviceControl: DeviceControlHost by deviceControlLazy

    fun expandNotificationShade() = notificationShade.expand()

    init {
        proot.extraEnv = { if (gigaChatLazy.isInitialized()) gigaChat.bridgeEnv() else emptyList() }
        agents.release = { agent ->
            val releasedHub = agentHubLazy.isInitialized() && agentHub.release(agent.bin)
            val releasedVoice = voiceSession.isInitialized() && voice.release(agent.bin)
            releasedHub || releasedVoice
        }
    }
    val updates = SystemUpdates(proot, pacman, agents)

    val launcherUpdates = LauncherUpdates(context)

    val announcements = dev.omalauncher.net.Announcements(context)
    val gpu = Gpu(context, proot, pacman)

    private val dns = LinuxDns(context, proot.rootfs)

    private val launcherFiles = Provisioner(proot.filesDir, LauncherData.LAUNCHER_MANIFEST, listOf(themes::launcherManaged, widgets::managed, style::managed))

    private val provisioner: Provisioner =
        Provisioner(
            proot.filesDir,
            LauncherData.GUEST_MANIFEST,
            listOf(
                { defaultApps(proot.applications) },
                { rootFlags(proot.home) },
                { bundledIcons(context, proot.home) },
                openBridge::managed,
                { phoneBridge.managed() },
                { computerLink.managed() },
                { deviceSync.managed() },
                proot::managed,
                pacman::managed,
                { agents.managed(deviceControl.available) },
                { DeviceGuestAssets.managed(context, proot, deviceControl.available) },
                themes::managed,
                { widgets.guestManaged(deviceControl.available) },
            ),
        )
    val bootstrap = Bootstrap(context, proot, agents, pacman, provisioner)

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e(TAG, "background job failed", e) })

    init {
        scope.launch(Dispatchers.IO) { runCatching { liveStore.read() } }
    }

    val terminalWindows = TerminalWindows(proot, scope)
    private var started = false
    private var prepared = false

    private val prefs = LauncherData.prefs(context)

    /** Installs from before Linux was optional count as done. */
    var launcherReady by mutableStateOf(prefs.getBoolean(SETUP_DONE, false) || bootstrap.wanted)
        private set

    private var linux by mutableStateOf(false)

    val linuxRunning get() = linux && !linuxStopped && !proot.stopped && !linuxPreparing

    internal var linuxPreparing by mutableStateOf(false)
        private set
    private var linuxGeneration by mutableStateOf(0L)
    private var startup: Job? = null

    private var linuxJob: Job? = null

    var linuxStopped by mutableStateOf(prefs.getBoolean(LINUX_STOPPED, false))
        private set

    private fun saveStopped(stopped: Boolean) {
        linuxStopped = stopped
        prefs.edit().putBoolean(LINUX_STOPPED, stopped).apply()
    }

    init {
        proot.stopped = linuxStopped
        // Saved, so removing Linux later doesn't bring the first-run screen back.
        if (launcherReady) prefs.edit().putBoolean(SETUP_DONE, true).apply()
        // Android's share sheet lists Linux only while it's installed; ShareInActivity's alias starts off
        scope.launch {
            bootstrap.state.collect { state ->
                when (state) {
                    LinuxState.Installed -> ShareInActivity.listedInShareSheet(context, true)
                    LinuxState.NotInstalled, LinuxState.Removing -> ShareInActivity.listedInShareSheet(context, false)
                    else -> Unit
                }
            }
        }
        themes.loadPalette()
        style.onExternalChange = { old, new ->
            val changed = new.changed(old)
            if (Style.THEME.key in changed || Style.BACKGROUND.key in changed) scope.launch { themes.followStyle() }
        }
        scope.launch {
            snapshotFlow { style.style[Style.TERMINAL_FONT] to style.style[Style.TERMINAL_TEXT] }.drop(1).collect { terminalFont.write() }
        }
        scope.launch {
            snapshotFlow { style.style[Style.FONT] }.drop(1).collect { launcherFont.apply() }
        }
        scope.launch {
            snapshotFlow {
                Triple(
                    style.style[Style.APPEARANCE],
                    style.style[Style.WALLPAPER_PATTERN],
                    style.style[Style.ACCENT_SOURCE],
                )
            }.drop(1).collect { ThemeStore.changeListeners.forEach { it() } }
        }
        androidApps.iconsFirst = {
            usage.recent.take(20).filter { it.startsWith("a:") }.mapTo(HashSet()) { it.substringAfter(':') } + widgets.shortcuts.items.mapNotNull(::androidKeyOf)
        }
        androidApps.iconPack = style.style[Style.ICON_PACK]
        scope.launch {
            snapshotFlow { style.style[Style.ICON_PACK] }.drop(1).collect { androidApps.iconPack = it }
        }
        androidApps.start()
        keyboard.onShortcut = { code ->
            when (code) {
                KeyEvent.KEYCODE_ENTER -> true.also { terminal(null, "Terminal") }
                KeyEvent.KEYCODE_W -> wm.focused?.let { wm.close(it) } != null
                else -> false
            }
        }
        wm.created = { window -> if (followsTerminalFont(window.appId)) terminalFont.track(window) }
        wm.focusGained = { window -> wm.zoom(window, terminalFont.catchUp(window)) }
        wm.openAppWindow = { handle ->
            // Recents shows the activity's manifest label, not the task description's: hence the aliases in the manifest.
            val window = wm.windowByHandle(handle)
            val name = window?.let { displayName(it.appId, it.title) }
            openWindowTask(name, agentOf(window?.appId.orEmpty(), name), "omarchy://window/$handle")
        }
    }

    private fun openWindowTask(
        name: String?,
        agent: Agent?,
        uri: String,
    ) {
        val activity =
            when (name) {
                "Terminal" -> "TerminalWindow"
                "btop" -> "BtopWindow"
                else -> agent?.windowAlias ?: "LinuxWindowActivity"
            }
        InstantActivity.startInstantly(
            context,
            Intent()
                .setClassName(context, "dev.omalauncher.$activity")
                .setData(Uri.parse(uri))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
        )
    }

    private val verifiedBackendLock = Any()

    @Volatile
    private var verifiedBackend: Pair<String, String>? = null

    @Volatile
    private var verifiedBackendBins: List<String> = emptyList()

    internal var assistantBackendProbe: (List<String>) -> Pair<String, String>? = { installedBins ->
        resolveAssistantBackend(proot, installedBins)
    }

    private fun invalidateVerifiedAssistantBackend() {
        synchronized(verifiedBackendLock) {
            verifiedBackend = null
            verifiedBackendBins = emptyList()
        }
    }

    internal fun launchFollowUpAction(block: suspend () -> Unit): Job = scope.launch { block() }

    private var unlockReceiverRegistered = false
    private var clockReceiverRegistered = false

    @Volatile
    private var lastVoiceSessionSignature: String? = null

    private fun hasAssistantState(): Boolean =
        assistantTasksLazy.isInitialized() ||
            File(LauncherData.assistantDir(context), AssistantTaskStore.STATE_FILE_NAME).isFile

    private fun checkVoiceSessionChange(): Boolean {
        val current = voiceSessionSignature(File(context.filesDir, "voice"))
        val previous = lastVoiceSessionSignature
        lastVoiceSessionSignature = current
        return previous != null && previous != current
    }

    private fun evaluateAssistantNotifications(coordinator: TaskCoordinator) {
        val allowed = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        coordinator.evaluatePendingNotifications(allowed) { decision ->
            notifyTask(decision)
        }
    }

    private fun onAssistantSessionEvent(reason: String) {
        if (!hasAssistantState()) return
        scope.launch(Dispatchers.IO) {
            lastVoiceSessionSignature = voiceSessionSignature(File(context.filesDir, "voice"))
            val coordinator = assistantTasks
            val state = coordinator.store.snapshot()
            if (!state.settings.backgroundEnabled) return@launch
            coordinator.onEventTrigger(reason, linux)
            assistantWakeScheduler.syncNextWake(state, linux, reason)
        }
    }

    private val unlockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                ctx: Context?,
                intent: Intent?,
            ) {
                if (intent?.action != Intent.ACTION_USER_PRESENT || !hasAssistantState()) return
                scope.launch(Dispatchers.IO) {
                    val coordinator = assistantTasks
                    if (coordinator.hasTasksWaitingForUnlock()) {
                        evaluateScheduledTasks()
                    }
                    val changed = checkVoiceSessionChange()
                    val state = coordinator.store.snapshot()
                    if (state.settings.backgroundEnabled) {
                        val reason = if (changed) "saved_session_updated" else "device_unlocked"
                        coordinator.onEventTrigger(reason, linux)
                        assistantWakeScheduler.syncNextWake(state, linux, reason)
                    }
                    evaluateAssistantNotifications(coordinator)
                }
            }
        }

    fun start() {
        if (started) return
        started = true
        registerUnlockReceiver()
        registerClockReceiver()
        val initialGeneration = ++linuxGeneration
        startup = scope.launch {
            withContext(Dispatchers.IO) {
                launcherFiles.sync()
                agents.load()
                gigaChat.load()
                lastVoiceSessionSignature = voiceSessionSignature(File(context.filesDir, "voice"))
                if (hasAssistantState()) {
                    val coordinator = assistantTasks
                    coordinator.resyncScheduledWakes()
                    assistantWakeScheduler.resync(coordinator.store.snapshot(), linux, "startup")
                    if (!isDeviceLocked() && coordinator.hasTasksWaitingForUnlock()) {
                        scope.launch { evaluateScheduledTasks() }
                    }
                }
            }
            if (bootstrap.wanted) scope.launch { linuxApps.refresh() } else linuxApps.listed = true
            widgets.start()
            themes.load()
            style.start()
            if (launcherReady) scope.launch { themes.ensureRelease() }
            if (initialGeneration == linuxGeneration) {
                when {
                    !bootstrap.wanted -> bootstrap.run()
                    linuxStopped -> bootstrap.installedWhileStopped()
                    else -> runLinux(initialGeneration) { bootstrap.run() }
                }
            }
        }
    }

    fun finishWelcome() {
        prefs.edit().putBoolean(SETUP_DONE, true).apply()
        launcherReady = true
        scope.launch { themes.ensureRelease() }
    }

    fun installLinux(agents: List<Agent>) = runLinux { bootstrap.install(agents) }

    internal fun retryLinuxService() {
        if (linuxRunning) setService(true)
    }

    fun retryLinux() = if (linuxStopped) startLinux() else runLinux { bootstrap.run() }

    fun cancelLinux() {
        val install = linuxJob
        if (!bootstrap.cancel()) return
        linuxGeneration++
        linuxPreparing = false
        invalidateVerifiedAssistantBackend()
        linuxJob =
            scope.launch {
                install?.cancel()
                withContext(Dispatchers.IO) { proot.killAll() }
                install?.join()
                bootstrap.remove()
                setService(false)
            }
    }

    private fun runLinux(reserved: Long? = null, work: suspend () -> Unit) {
        if (linuxStopped || linuxJob?.isActive == true) return
        val generation = reserved ?: ++linuxGeneration
        linuxPreparing = true
        linuxJob = scope.launch { withService(generation, work) }
    }

    private suspend fun withService(generation: Long, work: suspend () -> Unit) {
        if (generation != linuxGeneration || linuxStopped) return
        try {
            setService(true)
            withContext(Dispatchers.IO) {
                if (!prepared) {
                    proot.prepare()
                    prepared = true
                }
            }
            if (generation != linuxGeneration) return
            work()
            if (generation == linuxGeneration && bootstrap.isInstalled && bootstrap.rootfsReady) onLinuxReady(generation)
        } finally {
            if (generation == linuxGeneration) {
                linuxPreparing = false
                if (!linux) setService(false)
            }
        }
    }

    fun stopLinux() {
        if (linuxStopped || !bootstrap.isInstalled) return
        saveStopped(true)
        linuxGeneration++
        linuxPreparing = false
        linux = false
        invalidateVerifiedAssistantBackend()
        val before = linuxJob
        linuxJob =
            scope.launch {
                before?.join()
                linux = false
                if (agentHubLazy.isInitialized()) agentHub.closeAll()
                if (deviceControlLazy.isInitialized()) deviceControl.cancelActiveSession()
                if (hasAssistantState()) withContext(Dispatchers.IO) { assistantTasks.onLinuxUnavailable() }
                widgets.linuxChanged(false)
                audio.stop()
                sessionBus.stop()
                proxyBridge.stop()
                if (gigaChatLazy.isInitialized()) gigaChat.stop()
                computerLink.linuxChanged(false)
                deviceSync.linuxChanged(false)
                withContext(Dispatchers.IO) { proot.stop() }
                setService(false)
            }
    }

    fun startLinux(onReady: (() -> Unit)? = null) {
        if (!linuxStopped) {
            if (onReady != null) runWhenLinuxReady(onReady)
            return
        }
        val generation = ++linuxGeneration
        linuxPreparing = true
        saveStopped(false)
        val before = linuxJob
        linuxJob =
            scope.launch {
                before?.join()
                if (generation != linuxGeneration) return@launch
                proot.stopped = false
                withService(generation) { bootstrap.run() }
                if (generation == linuxGeneration && linuxRunning) onReady?.invoke()
            }
    }

    fun runWhenLinuxReady(action: () -> Unit) {
        when {
            linuxRunning -> action()
            bootstrap.rootfsReady && linuxStopped -> startLinux(action)
            bootstrap.rootfsReady -> scope.launch { if (awaitLinuxReady()) action() }
        }
    }

    internal suspend fun awaitLinuxReady(): Boolean {
        if (linuxStopped || !bootstrap.rootfsReady) return false
        val attempt = linuxGeneration
        startup?.join()
        if (linuxStopped || attempt != linuxGeneration) return false
        snapshotFlow { !linuxPreparing || attempt != linuxGeneration }.first { it }
        return linuxRunning && attempt == linuxGeneration
    }

    fun removeLinux() {
        if (!bootstrap.isInstalled || linuxJob?.isActive == true) return
        linuxGeneration++
        linux = false
        invalidateVerifiedAssistantBackend()
        linuxJob =
            scope.launch {
                linux = false
                if (agentHubLazy.isInitialized()) agentHub.closeAll()
                if (deviceControlLazy.isInitialized()) deviceControl.cancelActiveSession()
                if (hasAssistantState()) withContext(Dispatchers.IO) { assistantTasks.onLinuxUnavailable() }
                launcherFont.forget()
                widgets.linuxChanged(false)
                audio.stop()
                sessionBus.stop()
                proxyBridge.stop()
                if (gigaChatLazy.isInitialized()) gigaChat.stop()
                computerLink.linuxChanged(false)
                deviceSync.linuxChanged(false)
                withContext(Dispatchers.IO) { proot.killAll() }
                bootstrap.remove()
                withContext(Dispatchers.IO) {
                    updates.forget()
                    agents.load()
                }
                gpu.turnOff()
                linuxApps.clear()
                setService(false)
                saveStopped(false)
                proot.stopped = false
            }
    }

    private fun setService(on: Boolean) {
        // Android 12+ refuses a foreground service started from the background; the work then goes on without it.
        runCatching { LinuxService.set(context, on) }.onFailure { Log.w(TAG, "cannot start the service", it) }
    }

    private fun syncGuest() {
        if (linux) provisioner.sync()
    }

    private var servicesStarted = false

    private suspend fun onLinuxReady(generation: Long) {
        if (linux) return
        if (!servicesStarted) {
            updateOutput()
            val clipboard = AndroidClipboard(context, guestImages, server::clipboardChanged)
            synchronized(server) { server.selection.system = clipboard }
            context.registerComponentCallbacks(
                object : ComponentCallbacks {
                    override fun onConfigurationChanged(newConfig: Configuration) = updateOutput()

                    @Deprecated("Deprecated in Java")
                    override fun onLowMemory() = Unit
                },
            )
            withContext(Dispatchers.IO) {
                server.start()
                proot.procShim.start()
                openBridge.start()
                phoneBridge.start()
                dns.start()
            }
            servicesStarted = true
        } else {
            terminalFont.write()
        }
        if (linuxGeneration != generation) return
        withContext(Dispatchers.IO) {
            provisioner.sync()
            proxyBridge.start()
            synchronized(server) { server.input.setKeymap(proot.keymap.path) }
            agents.load()
        }
        if (linuxGeneration != generation) return
        withContext(Dispatchers.IO) {
            audio.start()
            sessionBus.start()
            gigaChat.onLinuxReady()
        }
        if (linuxGeneration != generation) return
        invalidateVerifiedAssistantBackend()
        linux = true
        linuxPreparing = false
        scope.launch { launcherFont.apply() }
        themes.renderGuest()
        widgets.linuxChanged(true)
        computerLink.linuxChanged(true)
        deviceSync.linuxChanged(true)
        if (hasAssistantState()) {
            withContext(Dispatchers.IO) {
                val coordinator = assistantTasks
                val state = coordinator.store.snapshot()
                if (state.settings.backgroundEnabled) {
                    coordinator.setBackgroundEnabled(true, linuxAvailable = true)
                }
                coordinator.resyncScheduledWakes()
                val refreshed = coordinator.store.snapshot()
                assistantWakeScheduler.resync(refreshed, linuxAvailable = true, reason = "linux_ready")
                if (refreshed.settings.backgroundEnabled && (checkVoiceSessionChange() || refreshed.sources.values.any { it.enabled })) {
                    coordinator.onEventTrigger("linux_ready", linuxAvailable = true)
                }
            }
            scope.launch { evaluateScheduledTasks() }
        }
        refreshApps()
        withContext(Dispatchers.IO) { updates.load() }
        scope.launch {
            bootstrap.runBacklog()
            updates.check()
        }
        scope.launch { gpu.recheck() }
    }

    fun setGpu(on: Boolean) {
        if (!linux) return
        if (on) scope.launch { gpu.turnOn() } else gpu.turnOff()
    }

    fun checkUpdates() {
        if (linux) scope.launch { updates.check(force = true) }
        launcherUpdates.check(force = true)
    }

    fun updateSystem() {
        scope.launch {
            updates.updateAll()
            invalidateVerifiedAssistantBackend()
            refreshApps()
        }
    }

    private fun updateOutput() {
        val metrics = context.resources.displayMetrics
        val mmPerPx = 25.4f / metrics.xdpi
        val scale = outputScale()
        server.updateOutput(
            OutputInfo(
                metrics.widthPixels,
                metrics.heightPixels,
                scale,
                (metrics.widthPixels * mmPerPx).toInt(),
                (metrics.heightPixels * mmPerPx).toInt(),
            ),
        )
        terminalFont.update(metrics.density, context.resources.configuration.fontScale, scale, metrics.widthPixels)
    }

    /** wl_output scales are integers. */
    private fun outputScale() =
        context.resources.displayMetrics.density
            .toInt()
            .coerceIn(1, 4)

    fun retryUpdates() {
        if (linux) scope.launch { bootstrap.runBacklog() }
    }

    private var screens = 0

    fun screenStarted() {
        if (screens++ == 0) proot.procShim.setActive(true)
        if (linux) scope.launch { updates.check() }
        if (hasAssistantState()) {
            scope.launch(Dispatchers.IO) {
                val coordinator = assistantTasks
                val changed = checkVoiceSessionChange()
                val state = coordinator.store.snapshot()
                if (state.settings.backgroundEnabled) {
                    val reason = if (changed) "saved_session_updated" else "foreground"
                    coordinator.onEventTrigger(reason, linux)
                    assistantWakeScheduler.syncNextWake(state, linux, reason)
                }
                coordinator.resyncScheduledWakes()
                evaluateScheduledTasks()
                evaluateAssistantNotifications(coordinator)
            }
        }
    }

    fun screenStopped() {
        screens = (screens - 1).coerceAtLeast(0)
        if (screens == 0) proot.procShim.setActive(false)
    }

    val appsListed get() = androidApps.listed && linuxApps.listed && widgets.loaded

    suspend fun refreshApps() {
        if (linux) linuxApps.refresh()
    }

    fun shortcutIcon(
        shortcut: Shortcut,
        mono: Boolean,
    ): ImageBitmap? {
        androidKeyOf(shortcut)?.let { return applyDotIconLook(if (mono) androidApps.masks[it] else androidApps.icons[it], mono) }
        shortcut.owl?.let { file -> return applyDotIconLook(widgets.specs.app(file)?.let { owlIcon(it, mono) }, mono) }
        val id = shortcut.linux?.id ?: return null
        return applyDotIconLook(if (mono) linuxApps.masks[id] else linuxApps.icons[id], mono)
    }

    private val owlIcons = mutableStateMapOf<Pair<String, Int>, Pair<ImageBitmap, ImageBitmap>>()

    private val owlIconsAsked = ConcurrentHashMap.newKeySet<Pair<String, Int>>()

    fun owlIcon(
        spec: WidgetSpec,
        mono: Boolean,
    ): ImageBitmap? {
        val program = spec.program ?: return null
        val key = program.iconKey ?: return null
        val accent = Palette.accent.toArgb()
        val drawn =
            owlIcons[key to accent] ?: run {
                if (owlIconsAsked.add(key to accent)) {
                    scope.launch {
                        val icon = withContext(Dispatchers.Default) { drawOwlIcon(program, accent) } ?: return@launch
                        owlIcons[key to accent] = icon
                        owlIcons.keys.removeAll { it.first == key && it.second != accent }
                        owlIconsAsked.removeAll { it.first == key && it.second != accent }
                    }
                }
                owlIcons.entries.firstOrNull { it.key.first == key }?.value
            }
        return if (mono) drawn?.second else drawn?.first
    }

    suspend fun drawOwlIcons(specs: List<WidgetSpec>) {
        val accent = Palette.accent.toArgb()
        val programs = specs.mapNotNull { it.program }.filter { p -> p.iconKey.let { it != null && owlIconsAsked.add(it to accent) } }
        val drawn = withContext(Dispatchers.Default) { programs.map { p -> async { p.iconKey!! to drawOwlIcon(p, accent) } }.awaitAll() }
        for ((key, icon) in drawn) if (icon != null) owlIcons[key to accent] = icon
    }

    private fun drawOwlIcon(
        program: Program,
        accent: Int,
    ): Pair<ImageBitmap, ImageBitmap>? {
        val size = (52 * context.resources.displayMetrics.density).toInt()
        val image = program.iconImage
        val bmp = if (image != null) decodeImageIcon(image, size) else decodeSvgIcon(program.icon!!, size, accent)
        return bmp?.let { it.asImageBitmap() to bitmapMask(it).asImageBitmap() }
    }

    fun shortcutLabel(shortcut: Shortcut) =
        androidKeyOf(shortcut)?.let { androidApps.labels[it] }
            ?: shortcut.owl?.let { widgets.specs.app(it)?.name }
            ?: shortcut.label

    fun hasDot(shortcut: Shortcut) =
        shortcut.component?.let { NotificationDots.has(it.packageName, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { NotificationDots.has(it.packageName, shortcut.profile, it.id) }
            ?: false

    private fun androidKeyOf(shortcut: Shortcut) =
        shortcut.component?.let { androidApps.pinned(it, shortcut.profile)?.key ?: androidAppKey(it, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { androidShortcutKey(it, shortcut.profile) }

    private val launchedNames = ConcurrentHashMap<String, String>()

    private val launchedAgents = ConcurrentHashMap<String, Agent>()

    private fun followsTerminalFont(appId: String) =
        when {
            appId == "foot" -> true
            launchedNames.containsKey(appId) -> !terminalFont.hasOwnSize(appId)
            appId.startsWith(TerminalTiles.APP_ID_PREFIX) -> !terminals.hasOwnFont(appId)
            else -> false
        }

    fun terminal(
        command: String?,
        name: String,
        agent: Agent? = null,
    ) {
        if (!linuxRunning) {
            if (bootstrap.rootfsReady && !linuxStopped) {
                scope.launch { if (awaitLinuxReady()) terminal(command, name, agent) }
            } else openSettings(SettingsPage.Linux)
            return
        }
        if (builtInTerminal) {
            val runs = agent ?: AGENTS.firstOrNull { it.name == name }
            val window = terminalWindows.add(command, name, runs, terminalFont.sizeOf(command))
            openWindowTask(name, runs, "omarchy://${TerminalWindows.HOST}/${window.id}")
            return
        }
        val slug = if (agent == null || agent.name == name) name else "${agent.bin} $name"
        val appId = "omarchy." + slug.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        launchedNames[appId] = name
        if (agent != null) launchedAgents[appId] = agent
        val args = command?.let { " -e bash -c " + shellQuote(it) }.orEmpty()
        launch("foot --app-id=$appId${terminalFont.optionFor(appId, command)}$args")
    }

    private val builtInTerminal get() = style.style[Style.TERMINAL_BUILT_IN] && TerminalLibrary.available

    fun open(
        shortcut: Shortcut,
        anchorView: android.view.View? = null,
        sourceBounds: android.graphics.Rect? = null,
    ) {
        shortcut.linux?.let { pinned -> launch(linuxApps.apps.firstOrNull { it.id == pinned.id } ?: pinned) }
        shortcut.component?.let { c ->
            androidApps.pinned(c, shortcut.profile)?.let { androidApps.open(it, anchorView, sourceBounds) }
                ?: androidApps.open(c, shortcut.profile, anchorView, sourceBounds)
        }
        shortcut.androidShortcut?.let { androidApps.open(it, shortcut.profile, anchorView, sourceBounds) }
        shortcut.owl?.let(::openOwlApp)
    }

    fun launch(app: LinuxApp) {
        if (app.exec == FILES_COMMAND) return openFiles()
        if (app.exec == EDIT_COMMAND) return edit()
        if (app.exec == VOICE_COMMAND) return openVoice()
        if (app.terminal) return terminal(app.exec, app.name)
        if (app.exec == TERMINAL_COMMAND && builtInTerminal) return terminal(null, app.name)
        // Single-instance apps exit on a second launch, showing nothing. Quickshell apps (App Finder) all share the
        // app_id org.quickshell; their window title is their name.
        wm.appWindows
            .firstOrNull { (it.appId.isNotEmpty() && app.matches(it.appId)) || it.title.equals(app.name, ignoreCase = true) }
            ?.let { if (bringToFront(it)) return }
        launchApp(app.exec)
    }

    private fun bringToFront(window: XdgToplevel): Boolean {
        val handle = wm.handleOf(window) ?: return false
        val task =
            context.getSystemService(ActivityManager::class.java).appTasks.firstOrNull {
                runCatching { it.taskInfo?.baseIntent?.data?.lastPathSegment }.getOrNull() == handle
            } ?: return false
        return runCatching { task.moveToFront() }.isSuccess
    }

    fun displayName(
        appId: String,
        title: String,
    ): String {
        launchedNames[appId]?.let { return it }
        linuxApps.apps.firstOrNull { it.matches(appId) }?.let { return it.name }
        return title.ifEmpty { appId.ifEmpty { context.getString(R.string.home_linux_window) } }
    }

    fun agentOf(
        appId: String,
        name: String?,
    ): Agent? = launchedAgents[appId] ?: AGENTS.firstOrNull { it.name == name }

    fun iconNamed(name: String): ImageBitmap? = linuxApps.apps.firstOrNull { it.name == name }?.let { linuxApps.icons[it.id] }

    fun openSettings(
        page: SettingsPage = SettingsPage.Settings,
        homePage: Int? = null,
    ) {
        InstantActivity.startInstantly(context, SettingsActivity.intent(context, page, homePage))
    }

    fun openOwlApp(name: String) {
        if (widgets.isApp(name)) InstantActivity.startInstantly(context, OwlAppActivity.intent(context, name))
    }

    internal class HomePrompt(val widget: String?) {
        val token = java.util.UUID.randomUUID().toString()
    }

    private var homePrompt: HomePrompt? = null

    internal fun takeHomePrompt(intent: Intent): HomePrompt? {
        val request = homePrompt ?: return null
        if (intent.getStringExtra("dev.omalauncher.HOME_PROMPT") != request.token) return null
        homePrompt = null
        return request
    }

    internal fun openHomePrompt(widget: String? = null) {
        val request = HomePrompt(widget)
        homePrompt = request
        val intent = Intent(context, MainActivity::class.java).putExtra("dev.omalauncher.HOME_PROMPT", request.token)
        InstantActivity.startInstantly(context, intent)
    }

    fun openVoice() {
        if (homeVoiceRoute(HomeVoiceEntry.Shortcut) == HomeVoiceRoute.Compose) return openHomePrompt()
        InstantActivity.startInstantly(context, Intent(context, VoiceActivity::class.java))
    }

    fun editByVoice(spec: WidgetSpec) {
        if (homeVoiceRoute(HomeVoiceEntry.Widget) == HomeVoiceRoute.Edit) return openHomePrompt(spec.file.name)
        InstantActivity.startInstantly(context, VoiceActivity.edit(context, spec.file.name))
    }

    fun openFiles(path: String? = null) {
        InstantActivity.startInstantly(context, Intent(context, FilesActivity::class.java).putExtra(FilesActivity.EXTRA_PATH, path))
    }

    private fun notifyTask(decision: dev.omalauncher.assistant.NotificationDecision.Deliver): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val posted = context.postNotification(
            "assistant_tasks", context.getString(R.string.assistant_tasks_title), decision.title, decision.summary,
            dev.omalauncher.assistant.TaskResultActivity.intent(context, decision.taskId, decision.resultRevision),
        )
        taskTrace.mark(when {
            posted -> TraceKind.Posted
            manager?.areNotificationsEnabled() != true -> TraceKind.PermissionDenied
            manager.getNotificationChannel("assistant_tasks")?.importance == NotificationManager.IMPORTANCE_NONE -> TraceKind.ChannelBlocked
            else -> TraceKind.PostFailed
        }, TraceRef(task = decision.taskId, result = decision.resultRevision))
        return posted
    }

    suspend fun runAssistantBackgroundTick(retry: BackgroundRetry? = null, wakeId: String? = null): BackgroundTickOutcome {
        val snapshot = withContext(Dispatchers.IO) { assistantTasks.store.snapshot() }
        val env =
            if (snapshot.settings.backgroundEnabled && linuxRunning) {
                verifiedAssistantEnvironment()
            } else {
                currentAssistantEnvironment()
            }
        val notificationsAllowed = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        return try {
            assistantTasks.evaluateBackgroundTick(env, notificationsAllowed, retry, wakeId) { decision ->
                notifyTask(decision)
            }
        } finally {
            assistantWakeScheduler.syncNextWake(
                state = assistantTasks.store.snapshot(),
                linuxAvailable = linux,
                reason = "background_tick",
                force = true,
            )
        }
    }

    private var scheduledDispatchWakeLock: PowerManager.WakeLock? = null

    fun onScheduledAlarmFired(
        taskId: String?,
        wakeId: String? = null,
        onDone: () -> Unit,
    ) {
        scope.launch {
            try {
                start()
                evaluateScheduledTasks(triggerTaskId = taskId, wakeId = wakeId)
            } finally {
                onDone()
            }
        }
    }

    suspend fun evaluateScheduledTasks(triggerTaskId: String? = null, wakeId: String? = null) {
        val locked = isDeviceLocked()
        val hasDueDeviceTask =
            locked &&
                isUserUnlocked() &&
                withContext(Dispatchers.IO) { assistantTasks.hasDueDeviceScheduledTasks(triggerTaskId) }
        val canRunLockedDevice = hasDueDeviceTask && deviceControl.canRunLockedVirtualScreen()
        val actions =
            withContext(Dispatchers.IO) {
                assistantTasks.claimDueScheduledTasks(
                    isDeviceLocked = locked,
                    targetTaskId = triggerTaskId,
                    canRunDeviceWhileLocked = canRunLockedDevice,
                )
            }
        if (wakeId != null) {
            val ref = TraceRef(task = triggerTaskId, attempt = wakeId, source = dev.omalauncher.assistant.TraceSource.Background)
            taskTrace.mark(TraceKind.Wake, ref)
            if (actions.isEmpty()) taskTrace.mark(TraceKind.Stale, ref)
            for (action in actions) when (action) {
                is ScheduledDispatchAction.NotifyWaitingUnlock ->
                    taskTrace.mark(TraceKind.Deferred, ref.copy(task = action.task.taskId, version = action.task.revision))
                is ScheduledDispatchAction.DispatchNow ->
                    taskTrace.mark(TraceKind.Slot, ref.copy(task = action.task.taskId, version = action.task.revision))
            }
        }
        if (actions.isEmpty()) return
        if (locked && actions.any { it is ScheduledDispatchAction.DispatchNow }) {
            acquireScheduledDispatchWakeLock()
        }
        withContext(Dispatchers.Main.immediate) {
            for (action in actions) {
                when (action) {
                    is ScheduledDispatchAction.NotifyWaitingUnlock -> {
                        ScheduledTaskNotifier.postWaitingUnlock(context, action.task)
                    }
                    is ScheduledDispatchAction.DispatchNow -> {
                        ScheduledTaskNotifier.cancel(context, action.task.taskId)
                        dispatchScheduledTaskToAgent(action.task)
                    }
                }
            }
        }
    }

    fun runScheduledTaskNow(taskId: String) {
        scope.launch {
            val claimed =
                withContext(Dispatchers.IO) {
                    assistantTasks.claimScheduledTaskNow(taskId)
                } ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                ScheduledTaskNotifier.cancel(context, taskId)
                dispatchScheduledTaskToAgent(claimed)
            }
        }
    }

    fun snoozeScheduledTask(
        taskId: String,
        delayMs: Long = 15L * 60_000L,
    ) {
        scope.launch(Dispatchers.IO) {
            assistantTasks.snoozeScheduledTask(taskId, delayMs)
        }
        ScheduledTaskNotifier.cancel(context, taskId)
    }

    fun cancelScheduledTask(taskId: String) {
        scope.launch(Dispatchers.IO) {
            assistantTasks.cancelTask(taskId)
        }
        ScheduledTaskNotifier.cancel(context, taskId)
    }

    private fun dispatchScheduledTaskToAgent(task: AssistantTask) {
        val claim = assistantTasks.scheduledClaim(task) ?: return
        scope.launch(Dispatchers.Main.immediate) {
            suspend fun defer(reason: TaskBlockReason) = withContext(Dispatchers.IO) {
                assistantTasks.dispatchNotSent(claim, reason)
            }
            if (!linuxRunning) {
                if (linuxStopped || !bootstrap.rootfsReady) return@launch defer(TaskBlockReason.LINUX_UNAVAILABLE)
                start()
                if (!awaitLinuxReady()) return@launch defer(TaskBlockReason.LINUX_UNAVAILABLE)
            }
            val installed = agents.installed.map { it.bin }
            val bin = task.targetAgentBin ?: agentHub.activeBin.takeIf { it in installed } ?: installed.firstOrNull()
            val tab = bin?.takeIf { it in installed }?.let(agentHub::tab)
            if (tab == null || tab.willQueue || tab.queuePaused || tab.turns != 0) {
                return@launch defer(TaskBlockReason.EXECUTOR_UNAVAILABLE)
            }
            val chat = tab.followKey
            val run = withContext(Dispatchers.IO) { assistantTasks.prepareDispatch(claim, tab.bin) } ?: return@launch
            val current = { assistantTasks.scheduledCurrent(run) }
            val turn = ScheduledTurn(run.runId, task.goal, current) { report ->
                scope.launch(Dispatchers.IO) {
                    when {
                        report.failure != null -> assistantTasks.dispatchNotSent(run, report.failure)
                        report.cancelled -> assistantTasks.updateCallTask(run, task.goal, TaskStatus.Cancelled, report.operations)
                        report.summary == null -> assistantTasks.updateCallTask(run, task.goal, TaskStatus.Blocked, report.operations)
                        else -> assistantTasks.updateCallTask(run, task.goal, TaskStatus.Completed, report.operations,
                            report.summary, if (report.basis == null) TaskRunStatus.PARTIAL else TaskRunStatus.SUCCEEDED, basis = report.basis)
                    }
                }
            }
            val prompt = buildString {
                appendLine("Scheduled task triggered now.")
                if (task.requiresDevice) appendLine("Prefer native MCP servers and CLI. Use android-operator on a virtual screen only as fallback.")
                appendLine(ScheduledTurn.CONTRACT)
                append(task.goal)
            }
            val sent = agentHub.sendPrompt(
                text = prompt, bin = tab.bin, displayText = task.goal, promptId = run.runId,
                admission = { current() && agentHub.tab(tab.bin) === tab && tab.followKey == chat },
                scheduled = turn,
            )
            if (!sent) turn.end(notSent = TaskBlockReason.EXECUTOR_UNAVAILABLE)
        }
    }

    private fun registerUnlockReceiver() {
        if (unlockReceiverRegistered) return
        unlockReceiverRegistered =
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    unlockReceiver,
                    IntentFilter(Intent.ACTION_USER_PRESENT),
                    ContextCompat.RECEIVER_EXPORTED,
                )
                true
            }.getOrDefault(false)
    }

    private fun registerClockReceiver() {
        if (clockReceiverRegistered) return
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
        clockReceiverRegistered =
            runCatching {
                context.registerNotExported(filter) {
                    if (!hasAssistantState()) return@registerNotExported
                    scope.launch(Dispatchers.IO) {
                        val coordinator = assistantTasks
                        coordinator.resyncScheduledWakes(force = true)
                        assistantWakeScheduler.resync(coordinator.store.snapshot(), linux, "timezone_changed")
                    }
                }
                true
            }.getOrDefault(false)
    }

    private fun isDeviceLocked(): Boolean =
        runCatching {
            val km = context.getSystemService(KeyguardManager::class.java)
            km?.isKeyguardLocked == true
        }.getOrDefault(false)

    private fun isUserUnlocked(): Boolean =
        runCatching {
            val um = context.getSystemService(UserManager::class.java)
            um == null || um.isUserUnlocked
        }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun acquireScheduledDispatchWakeLock() {
        if (!context.declares(Manifest.permission.WAKE_LOCK)) return
        runCatching {
            val wl =
                scheduledDispatchWakeLock
                    ?: context.getSystemService(PowerManager::class.java)
                        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, SCHEDULED_DISPATCH_WAKE_TAG)
                        ?.apply { setReferenceCounted(false) }
                        ?.also { scheduledDispatchWakeLock = it }
            wl?.acquire(SCHEDULED_DISPATCH_WAKE_MS)
        }
    }

    internal var manualTaskIds by mutableStateOf(emptySet<String>())
        private set

    fun continueAssistantTask(taskId: String) = continueAssistantTask(taskId, null) {}

    internal fun continueAssistantTask(
        taskId: String,
        expected: TaskSelection?,
        finished: (TaskRun?) -> Unit,
    ): Boolean {
        if (!linuxRunning || taskId in manualTaskIds) return false
        val state = assistantTasks.store.snapshot()
        val task = state.tasks[taskId] ?: return false
        if (state.runs.any { it.taskId == taskId && it.isActive }) return false
        if (expected != null && (expected.id != taskId || !expected.current(state) || task.isScheduledDispatch)) return false
        if (task.isScheduledDispatch) {
            runScheduledTaskNow(taskId)
            return true
        }
        if (agents.installed.isEmpty()) return false
        val profile =
            if (task.scope.allowWebResearch) {
                TaskExecutionProfile.RESTRICTED_RESEARCH
            } else {
                TaskExecutionProfile.SNAPSHOT_ONLY
            }
        manualTaskIds = manualTaskIds + taskId
        scope.launch(Dispatchers.Main.immediate) {
            var runId: String? = null
            try {
                withContext(Dispatchers.IO) {
                    val env = verifiedAssistantEnvironment()
                    val bin = env.verifiedBackgroundBin ?: agents.installed.firstOrNull()?.bin ?: return@withContext
                    assistantTasks.continueTaskManually(
                        taskId = taskId,
                        agentBin = bin,
                        agentVersion = env.verifiedBackgroundVersion,
                        profile = profile,
                        expected = expected,
                        onClaim = { runId = it.runId },
                    )
                }
            } finally {
                manualTaskIds = manualTaskIds - taskId
                finished(runId?.let { id -> assistantTasks.uiState.runs.lastOrNull { it.runId == id } })
            }
        }
        return true
    }

    fun syncAssistantSources() {
        val liveSnapshot = snapshotLiveTabs()
        if (isMainThread()) {
            scope.launch(Dispatchers.IO) { syncAssistantSourcesOnIo(liveSnapshot = liveSnapshot) }
            return
        }
        syncAssistantSourcesOnIo(liveSnapshot = liveSnapshot)
    }

    private data class LiveTabSourceSnapshot(
        val bin: String,
        val followKey: String,
        val agentLabel: String,
        val sessionLabel: String,
    )

    private fun isMainThread(): Boolean =
        runCatching { Looper.getMainLooper()?.thread === Thread.currentThread() }.getOrDefault(false)

    private fun snapshotLiveTabs(): List<LiveTabSourceSnapshot> =
        if (agentHubLazy.isInitialized()) {
            agentHub.tabs.toList().map { tab ->
                LiveTabSourceSnapshot(
                    bin = tab.bin,
                    followKey = tab.followKey,
                    agentLabel = tab.label,
                    sessionLabel = formatChatSessionLabel(tab.label, tab.sessionTitle, tab.bin),
                )
            }
        } else {
            emptyList()
        }

    internal fun syncAssistantSourcesOnIo(
        coordinator: TaskCoordinator = assistantTasks,
        chatProvider: AgentHubChatProvider = assistantChatProvider,
        nativeSpecsProvider: () -> List<TaskSource> = { TaskSourceCatalog.nativeSourceSpecs(context) },
        voiceDir: File = File(context.filesDir, "voice"),
        includeRuntimeDiscovery: Boolean = true,
    ) {
        syncAssistantSourcesOnIo(
            coordinator = coordinator,
            chatProvider = chatProvider,
            nativeSpecsProvider = nativeSpecsProvider,
            voiceDir = voiceDir,
            liveSnapshot = if (includeRuntimeDiscovery) snapshotLiveTabs() else emptyList(),
            includeRuntimeDiscovery = includeRuntimeDiscovery,
        )
    }

    private fun syncAssistantSourcesOnIo(
        coordinator: TaskCoordinator = assistantTasks,
        chatProvider: AgentHubChatProvider = assistantChatProvider,
        nativeSpecsProvider: () -> List<TaskSource> = { TaskSourceCatalog.nativeSourceSpecs(context) },
        voiceDir: File = File(context.filesDir, "voice"),
        liveSnapshot: List<LiveTabSourceSnapshot>,
        includeRuntimeDiscovery: Boolean = true,
    ) {
        val bins = LinkedHashMap<String, String>()
        for (tab in liveSnapshot) {
            bins[tab.bin] = tab.agentLabel
        }
        if (includeRuntimeDiscovery) {
            for (agent in agents.installed) bins.putIfAbsent(agent.bin, agent.name)
            for (bin in discoverSavedVoiceBins(voiceDir)) {
                val label = AGENTS.firstOrNull { it.bin == bin }?.name ?: bin
                bins.putIfAbsent(bin, label)
            }
        }
        val registeredSessionIds = HashSet<String>()
        for (spec in TaskSourceCatalog.chatSessionSpecs(chatProvider)) {
            val normalized = normalizeChatSessionSpec(spec, chatProvider, bins) ?: continue
            if (!registeredSessionIds.add(normalized.sourceId)) continue
            coordinator.registerSource(
                sourceId = normalized.sourceId,
                type = TaskSourceType.CHAT_SESSION,
                reference = normalized.reference,
                label = normalized.label,
                enabled = false,
                targetChat = normalized.targetChat,
                targetAgentBin = normalized.targetAgentBin,
            )
        }
        for (tab in liveSnapshot) {
            val followKey = tab.followKey.trim()
            if (!isSafeSessionSegment(tab.bin) || !isSafeSessionSegment(followKey)) continue
            val sourceId = "chat:${tab.bin}:$followKey"
            if (!registeredSessionIds.add(sourceId)) continue
            coordinator.registerSource(
                sourceId = sourceId,
                type = TaskSourceType.CHAT_SESSION,
                reference = "${tab.bin}:$followKey",
                label = tab.sessionLabel,
                enabled = false,
                targetChat = followKey,
                targetAgentBin = tab.bin,
            )
        }
        for ((bin, label) in bins) {
            if (!isSafeSessionSegment(bin)) continue
            coordinator.registerSource(
                sourceId = TaskSourceCatalog.allSessionsSourceId(bin),
                type = TaskSourceType.CHAT_SESSION,
                reference = TaskSourceCatalog.allSessionsReference(bin),
                label = context.getString(R.string.deck_follow_all_chats, label),
                enabled = false,
            )
        }
        for (spec in nativeSpecsProvider()) {
            val label = formatNativeSourceLabel(context, spec.sourceId, spec.label)
            coordinator.registerSource(
                sourceId = spec.sourceId,
                type = spec.type,
                reference = spec.reference,
                label = label,
                enabled = false,
            )
        }
    }

    private fun normalizeChatSessionSpec(
        spec: TaskSource,
        chatProvider: AgentHubChatProvider,
        bins: MutableMap<String, String>,
    ): TaskSource? {
        if (spec.type != TaskSourceType.CHAT_SESSION || ':' !in spec.reference) return null
        val bin = spec.reference.substringBefore(':')
        val selector = spec.reference.substringAfter(':', "")
        if (!isSafeSessionSegment(bin) || selector.isBlank() || selector == "*" || selector == "all") return null
        val agentLabel = bins.getOrPut(bin) { AGENTS.firstOrNull { it.bin == bin }?.name ?: bin }
        val resolvedFollowKey =
            chatProvider.conversation(spec.reference)?.trim()?.takeIf { isSafeSessionSegment(it) }
                ?: selector.takeIf { it != "previous" && isSafeSessionSegment(it) }
                ?: return null
        return TaskSource(
            sourceId = "chat:$bin:$resolvedFollowKey",
            type = TaskSourceType.CHAT_SESSION,
            enabled = false,
            revision = 1L,
            reference = "$bin:$resolvedFollowKey",
            label = formatChatSessionLabel(agentLabel, spec.label, bin),
            targetChat = resolvedFollowKey,
            targetAgentBin = bin,
        )
    }

    fun addAssistantFileSource(relativePath: String): Boolean = addAssistantFileSource(relativePath, null, null)

    fun addAssistantFileSource(
        relativePath: String,
        targetChat: String?,
        targetAgentBin: String?,
    ): Boolean {
        val added = assistantTasks.addFileSource(relativePath, targetChat = targetChat, targetAgentBin = targetAgentBin) != null
        if (added) onAssistantSourcesChanged()
        return added
    }

    fun onAssistantSourcesChanged() {
        if (!hasAssistantState()) return
        scope.launch(Dispatchers.IO) {
            val coordinator = assistantTasks
            val state = coordinator.store.snapshot()
            assistantWakeScheduler.syncNextWake(state, linux, "source_changed", force = true)
            if (state.settings.backgroundEnabled && state.sources.values.any { it.enabled }) {
                coordinator.onEventTrigger("source_changed", linux)
            }
        }
    }

    fun enableAssistantBackgroundAndCheck() {
        assistantTasks.setBackgroundEnabled(true, linuxAvailable = linux)
        scope.launch(Dispatchers.IO) {
            assistantWakeScheduler.resync(assistantTasks.store.snapshot(), linux, "background_enabled")
            if (linux) {
                runAssistantBackgroundTick()
            }
        }
    }

    fun scanAssistantSources() {
        if (!context.voiceUnlocked() || voiceCalls.current != null) return
        scope.launch(Dispatchers.IO) {
            val env = if (linuxRunning && assistantTasks.store.snapshot().sources.values.any { it.enabled }) {
                verifiedAssistantEnvironment()
            } else null
            if (context.voiceUnlocked() && voiceCalls.current == null) {
                assistantTasks.scanPermittedSources(allowModel = env?.canAnalyzeSnapshot == true)
            }
        }
    }

    internal suspend fun verifiedAssistantEnvironment(): EnvironmentAvailability =
        withContext(Dispatchers.IO) {
            if (agents.installed.isEmpty()) agents.load()
            val installedBins = agents.installed.map { it.bin }
            if (!linuxRunning) {
                invalidateVerifiedAssistantBackend()
            } else {
                val cached =
                    synchronized(verifiedBackendLock) {
                        verifiedBackend?.takeIf { verifiedBackendBins == installedBins && it.first in installedBins }
                    }
                if (cached == null) {
                    val resolved = assistantBackendProbe(installedBins)
                    synchronized(verifiedBackendLock) {
                        if (linuxRunning) {
                            verifiedBackend = resolved
                            verifiedBackendBins = installedBins
                        } else {
                            verifiedBackend = null
                            verifiedBackendBins = emptyList()
                        }
                    }
                }
            }
            currentAssistantEnvironment()
        }

    fun currentAssistantEnvironment(): EnvironmentAvailability {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val networkOk = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val userBusy = agentHubLazy.isInitialized() && agentHub.hasActiveUserInteraction()
        val installedBins = agents.installed.map { it.bin }
        val cached =
            synchronized(verifiedBackendLock) {
                verifiedBackend?.takeIf { linuxRunning && verifiedBackendBins == installedBins && it.first in installedBins }
            }
        val verifiedBin = cached?.first
        val verifiedVersion = cached?.second
        val unverifiedReason =
            if (verifiedBin == null) {
                val other = installedBins.firstOrNull()
                if (other != null) "unverified_backend_protocol:$other" else "no_installed_agent"
            } else {
                null
            }
        return EnvironmentAvailability(
            linuxReady = linuxRunning,
            networkAvailable = networkOk,
            userAgentBusy = userBusy,
            verifiedBackgroundBin = verifiedBin,
            verifiedBackgroundVersion = verifiedVersion,
            unverifiedReason = unverifiedReason,
        )
    }

    fun edit(
        path: String? = null,
        done: String? = null,
    ) {
        InstantActivity.startInstantly(context, EditorActivity.intent(context, path, done))
    }

    fun launch(
        command: String,
        onExit: () -> Unit = {},
    ) = start(command, keepChildren = false, onExit)

    /** Some apps' commands only start the app and exit. */
    fun launchApp(command: String) = start(command, keepChildren = true) {}

    private fun start(
        command: String,
        keepChildren: Boolean,
        onExit: () -> Unit,
    ) {
        if (!linuxRunning) {
            if (bootstrap.rootfsReady && !linuxStopped) {
                scope.launch { if (awaitLinuxReady()) start(command, keepChildren, onExit) else onExit() }
            } else {
                openSettings(SettingsPage.Linux)
                onExit()
            }
            return
        }
        val name = LogText.command(command)
        Log.i(TAG, "launch: $name")
        thread(name = "guest-launch", isDaemon = true) {
            var lines = 0
            val code =
                runCatching {
                    proot.run("exec $command", keepChildren) {
                        lines++
                        if (BuildConfig.DEBUG) Log.i(TAG, "[${command.take(24)}] $it")
                    }
                }.getOrElse { -1 }
            Log.i(TAG, "exited $code: $name, $lines lines of output")
            onExit()
        }
    }

    companion object {
        private const val TAG = "runtime"
        private const val SETUP_DONE = "setup_done"
        private const val LINUX_STOPPED = "linux_stopped"
        private const val SCHEDULED_DISPATCH_WAKE_TAG = "omalauncher:scheduled-dispatch"
        private const val SCHEDULED_DISPATCH_WAKE_MS = 60_000L
    }
}

internal fun formatNativeSourceLabel(
    context: Context,
    sourceId: String,
    rawLabel: String,
): String =
    formatNativeSourceLabel(
        sourceId = sourceId,
        rawLabel = rawLabel,
        calendarLabel = context.getString(R.string.deck_follow_calendar),
        smsLabel = context.getString(R.string.deck_follow_sms),
    )

internal fun formatNativeSourceLabel(
    sourceId: String,
    rawLabel: String,
    calendarLabel: String,
    smsLabel: String,
): String {
    val clean = rawLabel.trim()
    val (prefix, generic) =
        when {
            sourceId.startsWith("calendar:android") -> calendarLabel to "calendar"
            sourceId.startsWith("messages:android-sms") -> smsLabel to "sms"
            else -> return clean
        }
    return when {
        clean.isEmpty() || clean.equals(generic, ignoreCase = true) || clean.equals(prefix, ignoreCase = true) -> prefix
        clean.startsWith("$prefix · ") -> clean
        else -> "$prefix · $clean"
    }
}

private val SAFE_SESSION_SEGMENT = Regex("[a-zA-Z0-9._-]{1,80}")

private fun isSafeSessionSegment(value: String): Boolean =
    SAFE_SESSION_SEGMENT.matches(value) && ".." !in value

internal fun formatChatSessionLabel(
    agentLabel: String,
    sessionLabel: String?,
    bin: String = "",
): String {
    val cleanAgent = agentLabel.trim()
    val cleanSession = sessionLabel?.trim().orEmpty()
    if (cleanSession.isEmpty() ||
        cleanSession.equals(cleanAgent, ignoreCase = true) ||
        (bin.isNotBlank() && cleanSession.equals(bin, ignoreCase = true))
    ) {
        return cleanAgent.ifEmpty { bin }
    }
    if (cleanAgent.isEmpty()) return cleanSession
    if (cleanSession.startsWith("$cleanAgent · ") || cleanSession.startsWith("$cleanAgent (")) return cleanSession
    if (bin.isNotBlank() && cleanSession.startsWith("$bin (")) {
        return cleanAgent + cleanSession.removePrefix(bin)
    }
    return "$cleanAgent · $cleanSession"
}

private val SAVED_VOICE_FILE_PATTERN = Regex("""^(?:previous-)?(?:session|transcript)-([a-zA-Z0-9._-]{1,80})\.json$""")

internal fun discoverSavedVoiceBins(voiceDir: File): Set<String> {
    val files = voiceDir.listFiles() ?: return emptySet()
    val out = LinkedHashSet<String>()
    for (file in files) {
        if (!file.isFile) continue
        SAVED_VOICE_FILE_PATTERN.matchEntire(file.name)?.groupValues?.getOrNull(1)?.let { out += it }
    }
    return out
}

internal fun voiceSessionSignature(voiceDir: File): String {
    val files = voiceDir.listFiles() ?: return ""
    return files
        .filter { it.isFile && SAVED_VOICE_FILE_PATTERN.matches(it.name) }
        .sortedBy { it.name }
        .joinToString("|") { "${it.name}:${it.length()}:${it.lastModified()}" }
}
