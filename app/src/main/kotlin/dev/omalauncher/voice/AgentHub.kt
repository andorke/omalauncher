package dev.omalauncher.voice

import dev.omalauncher.assistant.TaskBlockReason
import dev.omalauncher.assistant.TraceKind
import dev.omalauncher.assistant.TraceRef
import dev.omalauncher.assistant.TraceSource
import dev.omalauncher.assistant.TaskTrace

import dev.omalauncher.voice.live.persisted
import dev.omalauncher.voice.live.readEntry
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.ProxyBridge
import dev.omalauncher.linux.ProxyReadiness
import dev.omalauncher.linux.killTree
import dev.omalauncher.ui.home.DeckImageCache
import dev.omalauncher.ui.home.GooseAction
import dev.omalauncher.ui.home.GooseState
import dev.omalauncher.widgets.WidgetEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import dev.omalauncher.upgrade.Versioned
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private val gitDiffCommand = Regex("""(?:^|[;&|]\s*)\s*(?:/[^\s]+/)?git\s+(?:(?:--no-pager|-C\s+\S+)\s+)*diff(?:\s|$)""")

internal enum class TurnStepDomain {
    DeviceControl,
    Neutral,
    Other,
}

private val DEVICE_CONTROL_TOKENS =
    listOf(
        "android-operator",
        "android-device-control",
        "omalauncher-device",
        "device_start",
        "device_observe",
        "device_tap",
        "device_type",
        "device_swipe",
        "device_key",
        "device_open",
        "device_ask_user",
        "device_wait",
        "device_hold",
        "device_finish",
    )

private val DEVICE_PREFLIGHT_TOKENS =
    listOf(
        "phonecontrolservice",
        "enabled_accessibility_services",
        "accessibility_enabled",
        "omalauncher ui",
        "omalauncher-device",
        "/phone/shots/",
    )

internal fun classifyTurnStep(
    step: LinkEvent.Step,
    insideDeviceControlSubtask: Boolean,
): TurnStepDomain {
    if (step.act.verb == Act.Verb.Plan) return TurnStepDomain.Neutral
    val combined =
        buildString {
            append(step.act.what)
            append(' ')
            append(step.detail)
            append(' ')
            append(step.location.orEmpty())
            append(' ')
            append(step.inputJson.orEmpty())
        }.lowercase()
    if (DEVICE_CONTROL_TOKENS.any { it in combined }) {
        return TurnStepDomain.DeviceControl
    }
    if (step.sub && insideDeviceControlSubtask) {
        return TurnStepDomain.DeviceControl
    }
    if ((step.act.verb == Act.Verb.Run || step.act.verb == Act.Verb.Read) &&
        DEVICE_PREFLIGHT_TOKENS.any { it in combined }
    ) {
        return TurnStepDomain.DeviceControl
    }
    return TurnStepDomain.Other
}

internal fun isReadingDiff(step: LinkEvent.Step): Boolean {
    if (step.act.verb == Act.Verb.Read) {
        val path = (step.location ?: step.act.what).lowercase()
        return path.endsWith(".diff") || path.endsWith(".patch")
    }
    if (step.act.verb != Act.Verb.Run) return false
    val command = step.inputJson?.let { runCatching { JSONObject(it).optString("command") }.getOrNull() }
    return gitDiffCommand.containsMatchIn(command.orEmpty().ifEmpty { step.act.what })
}

private fun isPlanStepTerminalSuccess(status: PlanStepStatus): Boolean =
    status == PlanStepStatus.Completed || status == PlanStepStatus.Skipped

internal fun goosePlanCompleted(previous: List<PlanStep>, current: List<PlanStep>): Boolean =
    previous.isNotEmpty() &&
        previous.size == current.size &&
        previous.any { !isPlanStepTerminalSuccess(it.status) } &&
        current.any { it.status == PlanStepStatus.Completed } &&
        current.all { done -> isPlanStepTerminalSuccess(done.status) && previous.any { it.id == done.id && it.label == done.label } }

enum class ApprovalMode(val id: String) {
    Auto("auto"),
    Safe("safe"),
    Ask("ask"),
    ;

    fun allowsAutomatically(act: Act): Boolean =
        when (this) {
            Auto -> true
            Safe -> act.verb in SAFE_VERBS
            Ask -> false
        }

    companion object {
        private val SAFE_VERBS = setOf(Act.Verb.Read, Act.Verb.Search, Act.Verb.SearchWeb, Act.Verb.Plan)

        fun fromId(id: String?): ApprovalMode =
            when (id?.trim()?.lowercase()) {
                "safe", "read_only", "readonly" -> Safe
                "ask", "manual" -> Ask
                else -> Auto
            }
    }
}

data class AgentTabSpec(
    val bin: String,
    val label: String,
    val proto: String,
    val cwd: String,
    val effort: String? = null,
    val promptChanged: Boolean = false,
    val call: CallAgentConfig? = null,
    val followKey: String? = null,
)

interface AgentSessionHandle {
    val correctionReady: Boolean get() = true
    val readyForPrompt: Boolean get() = true
    fun guardVoiceTurn(on: Boolean) {}
    fun sendPrompt(text: String)
    fun sendCallReply(answer: String) = sendPrompt(answer)
    fun sendCallStep(step: String) = sendCallReply(step)
    fun requestCallReport(): Boolean = false

    fun sendAnswer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ): Boolean

    fun sendQuestionAnswer(
        id: String,
        answer: String?,
    )

    fun sendCancel()

    fun sendModel(configId: String, value: String, request: Long): Boolean = false

    fun sendEffort(effort: String?): Boolean = false

    fun sendSteer(text: String): Boolean = false

    fun correct(id: String, text: String): Boolean = sendSteer(text)

    fun close()
}

interface AgentHubListener {
    fun onHubText(
        bin: String,
        chunk: String,
        speak: Boolean,
    )

    fun onHubWorking(
        bin: String,
        speak: Boolean,
    )

    fun onHubApproval(
        bin: String,
        approval: VoiceSession.Approval,
        speak: Boolean,
    )

    fun onHubDone(
        bin: String,
        error: String?,
        cancelled: Boolean,
        hadReply: Boolean,
        replySnapshot: String,
        speak: Boolean,
    )

    fun onHubImage(
        bin: String,
        guestPath: String,
    )
}

internal class DeckStreamCoalescer(
    private val windowMs: Long = 33L,
    private val schedule: (delayMs: Long, action: () -> Unit) -> () -> Unit,
    private val onFlush: (String) -> Unit,
) {
    private val buffer = StringBuilder()
    private var cancelPending: (() -> Unit)? = null

    val hasPending: Boolean
        get() = buffer.isNotEmpty()

    fun append(chunk: String) {
        if (chunk.isEmpty()) return
        buffer.append(chunk)
        if (windowMs <= 0L) {
            flushNow()
            return
        }
        if (cancelPending == null) {
            cancelPending =
                schedule(windowMs) {
                    cancelPending = null
                    flushNow()
                }
        }
    }

    fun flushNow() {
        cancelPending?.invoke()
        cancelPending = null
        if (buffer.isEmpty()) return
        val payload = buffer.toString()
        buffer.setLength(0)
        onFlush(payload)
    }

    fun clear() {
        cancelPending?.invoke()
        cancelPending = null
        buffer.setLength(0)
    }
}

internal enum class ModelStage { Waiting, Sending, Rejected, Uncertain }

internal data class ModelChange(val id: String, val request: Long, val stage: ModelStage)

@Stable
class AgentTab(
    val bin: String,
    val label: String,
    val proto: String,
    val cwd: String,
) {
    var phase by mutableStateOf(VoiceSession.Phase.Off)
        internal set

    var gooseState by mutableStateOf(GooseState.Off)
        internal set

    internal val gooseActions = MutableSharedFlow<GooseAction>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal var lastGoosePlan: List<PlanStep> = emptyList()
    internal var lastDiffCallId: String? = null

    var lastAct by mutableStateOf<Act?>(null)
        internal set

    var statusDetail by mutableStateOf("")
        internal set

    var gitBranch by mutableStateOf<String?>(null)
        internal set

    internal var modelMenu by mutableStateOf<AgentModelMenu?>(null)
    internal var modelChange by mutableStateOf<ModelChange?>(null)
    internal var cancelModelTimeout: (() -> Unit)? = null

    internal fun resetModelChoice() {
        cancelModelTimeout?.invoke()
        cancelModelTimeout = null
        modelMenu = null
        modelChange = null
    }

    var model by mutableStateOf<String?>(null)
        internal set

    var effort by mutableStateOf<String?>(null)
        internal set

    var preferredEffort by mutableStateOf<String?>(null)
        internal set

    var effortOptions by mutableStateOf<List<String>>(emptyList())
        internal set

    internal var pendingEffortReconnect: Boolean = false
    internal var effortExplicitlySet: Boolean = false

    var contextPercent by mutableStateOf<Int?>(null)
        internal set

    var contextUsedTokens by mutableStateOf<Long?>(null)
        internal set

    var contextWindowTokens by mutableStateOf<Long?>(null)
        internal set

    var sessionTitle by mutableStateOf<String?>(null)
        internal set

    var activeCwd by mutableStateOf(cwd)
        internal set

    var refreshingQuota by mutableStateOf(false)
        internal set

    var usageState by mutableStateOf<UsageQuotaState>(UsageQuotaState.Empty)
        internal set

    var turns by mutableIntStateOf(0)
        internal set

    var totalTurns by mutableIntStateOf(0)
        internal set

    val transcript = mutableStateListOf<VoiceSession.Entry>()

    val chat = AgentChatProjection()
    internal var conversationGeneration = 0L
    internal var followKey by mutableStateOf(java.util.UUID.randomUUID().toString())
    internal fun resetFollowKey(session: String?) {
        followKey = session?.let { dev.omalauncher.assistant.AssistantHashing.sha256Hex("$bin|$it").take(32) }
            ?: java.util.UUID.randomUUID().toString()
    }
    internal var draft by mutableStateOf("")
    internal var attachmentStore by mutableStateOf<DeckAttachmentStore?>(null)

    internal var assistantPick: String? = null
    internal var assistantStore by mutableStateOf<DeckAttachmentStore?>(null)

    internal fun discardAttachments() {
        assistantPick = null
        assistantStore?.discard()
        assistantStore = null
        attachmentStore?.discard()
        attachmentStore = null
    }

    internal var assistantDraft by mutableStateOf("")

    internal fun finishAssistantDraft(original: String, submitted: String, sent: Boolean) {
        if (assistantDraft != original) return
        if (sent && original.trim() == submitted) assistantDraft = ""
        if (!sent && original.isBlank()) assistantDraft = submitted
    }

    internal var arrival by mutableStateOf(0L)

    val steps = mutableStateListOf<String>()

    var reply by mutableStateOf("")
        internal set

    internal val replyBuf = StringBuilder()

    internal fun hasReplyText(): Boolean = replyBuf.any { !it.isWhitespace() }

    internal fun currentReplyText(): String = replyBuf.toString()

    internal fun clearReply() {
        replyBuf.setLength(0)
        if (reply.isNotEmpty()) reply = ""
    }

    val approvals = mutableStateListOf<VoiceSession.Approval>()

    val queue = mutableStateListOf<QueuedPrompt>()
    internal var connectingQueued by mutableStateOf<String?>(null)
    internal val willQueue get() = resolveQueueDispatch(
        busy = busy || modelChange != null,
        approvalsPending = approvals.isNotEmpty(),
        queueNonEmpty = queue.any { it.delivery == QueueState.Queued },
    ) == QueueDispatch.Enqueue
    internal val canCorrect get() = turns > 0 && !guarded && bin in setOf("agy", "codex")
    internal val target get() = QueueTarget(
        if (handle == null && proxyWaitJob != null) generation + 1 else generation,
        conversationGeneration, sessionId, totalTurns.toLong(),
    )
    internal fun matches(item: QueuedPrompt): Boolean {
        val saved = item.target ?: return false
        return turns > 0 && saved.copy(session = saved.session ?: sessionId) == target
    }

    var queuePaused by mutableStateOf(false)
        internal set

    var notice by mutableStateOf<String?>(null)
        internal set

    var sessionId by mutableStateOf<String?>(null)
        internal set

    internal val always = HashSet<String>()
    internal var guarded: Boolean = false
    internal var replyVoice: Engines? = null
    internal var admission: (() -> Boolean)? = null
    internal var scheduledTurn: ScheduledTurn? = null
    internal var speakReplies: Boolean = false
    internal var afterTool: Boolean = false
    internal var keptEarly: Boolean = false
    internal var handle: AgentSessionHandle? = null
    var lastTurnDurationMs by mutableStateOf<Long?>(null)
        internal set

    internal var turnStartedAtMs: Long? = null
    internal var generation: Long = 0L
    internal var proxyWaitJob: Job? = null
    internal var lastQuotaRefreshMs: Long = 0L
    internal var promptHash: String? = null
    internal var textCoalescer: DeckStreamCoalescer? = null
    internal var turnHasDeviceControlStep: Boolean = false
    internal var turnHasNonDeviceControlStep: Boolean = false
    internal var turnHasAnyStep: Boolean = false
    internal val persistenceEpoch = AtomicLong(0L)
    internal val persistedTranscriptHash = AtomicReference<Pair<Long, String>?>(null)
    internal var transcriptSaveSeq: Long = 0L
    internal var lastSavedTranscriptSeq: Long = 0L
    internal var lastNotifiedTranscriptSeq: Long = 0L
    internal val pendingNotifySeqs = ArrayDeque<Long>()
    internal val pendingCallRetryIds = LinkedHashSet<String>()
    internal var transcriptDirty: Boolean = false
    internal var pendingTurnCompleted: Boolean = false
    internal var transcriptIntegrityMismatch: Boolean = false
    internal var transcriptRetryAttempt: Int = 0
    internal var cancelTranscriptRetry: (() -> Unit)? = null

    val busy get() = turns > 0 || connectingQueued != null

    internal fun resetTranscriptPersistence(bumpEpoch: Boolean = true) {
        if (bumpEpoch) persistenceEpoch.incrementAndGet()
        cancelTranscriptRetry?.invoke()
        cancelTranscriptRetry = null
        pendingNotifySeqs.clear()
        pendingCallRetryIds.clear()
        transcriptDirty = false
        pendingTurnCompleted = false
        transcriptIntegrityMismatch = false
        transcriptRetryAttempt = 0
        lastSavedTranscriptSeq = transcriptSaveSeq
        lastNotifiedTranscriptSeq = transcriptSaveSeq
    }

    internal fun muteCurrentReply() {
        speakReplies = false
    }

    internal fun resetTurnTracking() {
        scheduledTurn?.end()
        scheduledTurn = null
        turnHasDeviceControlStep = false
        turnHasNonDeviceControlStep = false
        turnHasAnyStep = false
    }

    internal fun isDeviceControlOnlyTurn(): Boolean =
        busy && !turnHasNonDeviceControlStep
}

internal enum class TranscriptPairStatus {
    Matched,
    Legacy,
    SameSessionPending,
    Mismatch,
}

@Stable
class AgentHub(
    initialSpecs: List<AgentTabSpec>,
    private val launcher: (spec: AgentTabSpec, resume: String?, onEvents: (List<LinkEvent>) -> Unit) -> AgentSessionHandle?,
    private val branchReader: (cwd: String) -> String? = { null },
    private val postMain: (() -> Unit) -> Unit = { it() },
    private val storageDir: File? = null,
    private val stepFormatter: (Act) -> String = { act -> if (act.what.isEmpty()) act.verb.name else "${act.verb.name.lowercase()} ${act.what}" },
    private val quotaReader: (bin: String, modelHint: String?, sessionId: String?) -> LinkEvent.Telemetry? = { _, _, _ -> null },
    private val promptHashProvider: () -> String? = { null },
    private val guestFileResolver: (String) -> File? = { null },
    private val canLaunch: () -> Boolean = { true },
    private val proxyFastReady: (bin: String) -> Boolean = { true },
    private val awaitProxyReady: suspend (bin: String) -> ProxyReadiness = { ProxyReadiness.NotRequired },
    private val proxyScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val textCoalesceMs: Long = 0L,
    private val scheduleMainDelayed: (delayMs: Long, action: () -> Unit) -> () -> Unit = { _, action ->
        action()
        val noop: () -> Unit = {}
        noop
    },
    val deviceControlAvailable: Boolean = false,
    private val onCancelDeviceControl: () -> Unit = {},
    private val onUserPromptStarted: () -> Unit = {},
    private val transcriptRetryDelayMs: Long = 0L,
) {
    private val files: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "agent-hub-files").apply { isDaemon = true } }
    private val quotaPool: ExecutorService = Executors.newFixedThreadPool(2) { Thread(it, "agent-hub-quota").apply { isDaemon = true } }
    private val usage = AgentUsageTracker(storageDir?.let { File(it, "usage-daily.json") })
    private val initialTabs =
        initialSpecs.map { spec ->
            AgentTab(spec.bin, spec.label, spec.proto, spec.cwd).also {
                it.usageState = usage.snapshot(spec.bin)
                loadPersisted(it)
            }
        }

    var totalCostToday by mutableStateOf(usage.totalCostToday())
        private set

    var totalTokensToday by mutableStateOf(usage.totalTokensToday())
        private set

    var tabs by mutableStateOf<List<AgentTab>>(initialTabs)
        private set

    private val selectionFile = storageDir?.let { File(it, "selected-tab.json") }
    private var selectedBin = selectionFile?.let { file ->
        runCatching { Versioned.readFile(file, 1)?.optString("bin") }.getOrNull()
    }

    internal val explicitlySelectedTab get() = tabs.firstOrNull { it.bin == selectedBin }

    private fun selectedOrFirst(available: List<AgentTab>) =
        (available.firstOrNull { it.bin == selectedBin } ?: available.firstOrNull())?.bin.orEmpty()

    var activeBin by mutableStateOf(selectedOrFirst(initialTabs))
        private set

    private var approvalModeState by mutableStateOf(loadApprovalMode())

    val approvalMode: ApprovalMode
        get() = approvalModeState

    var approveAll: Boolean
        get() = approvalModeState == ApprovalMode.Auto
        set(value) {
            setApprovalMode(if (value) ApprovalMode.Auto else ApprovalMode.Ask)
        }

    fun setApprovalMode(mode: ApprovalMode) {
        if (approvalModeState != mode) {
            approvalModeState = mode
            saveApprovalMode(mode)
        }
        for (t in tabs) {
            for (pending in t.approvals.toList()) {
                if (!pending.guarded && pending.choices == null && (mode.allowsAutomatically(pending.act) || Steps.covered(pending.key, t.always))) {
                    approve(pending.id, allow = true, always = false, bin = t.bin)
                }
            }
        }
    }

    var listener: AgentHubListener? = null
    internal var taskTrace: TaskTrace? = null
    var onTranscriptSaved: ((bin: String, sessionId: String?) -> Unit)? = null
    var onUserTurnCompleted: ((bin: String) -> Unit)? = null

    fun hasActiveUserInteraction(): Boolean = tabs.any { it.busy || it.approvals.isNotEmpty() }

    val activeTab: AgentTab?
        get() = tabs.firstOrNull { it.bin == activeBin } ?: tabs.firstOrNull()

    fun tab(bin: String?): AgentTab? = bin?.let { b -> tabs.firstOrNull { it.bin == b } }

    private data class DeckTransfer(val token: String, val tab: AgentTab, val target: DeckTarget)

    private var transfer: DeckTransfer? = null

    internal fun prepareDeckTransfer(messageId: String, block: Int?): String? {
        val tab = activeTab ?: return null
        if (tab.chat.state.messages.none { it.id == messageId }) return null
        val token = java.util.UUID.randomUUID().toString()
        transfer = DeckTransfer(token, tab, DeckTarget(messageId, block, tab.chat.epoch))
        return token
    }

    internal fun acceptDeckTransfer(token: String?): Boolean {
        val request = transfer ?: return false
        if (token != request.token) return false
        transfer = null
        val (_, tab, target) = request
        if (activeTab !== tab || tab.chat.epoch != target.epoch) return false
        if (tab.chat.state.messages.none { it.id == target.messageId }) return false
        tab.chat.handoff = target
        return true
    }

    fun syncInstalled(installed: List<Agent>) {
        val specs = specsFor(installed)
        val byBin = tabs.associateBy { it.bin }
        val next =
            specs.map { spec ->
                byBin[spec.bin] ?: AgentTab(spec.bin, spec.label, spec.proto, spec.cwd).also {
                    it.usageState = usage.snapshot(spec.bin)
                    loadPersisted(it)
                }
            }
        val keepBins = specs.mapTo(HashSet()) { it.bin }
        val removed = tabs.filter { it.bin !in keepBins }
        for (old in removed) {
            old.resetTranscriptPersistence(bumpEpoch = true)
            old.discardAttachments()
        }
        if (tabs.map { it.bin } != next.map { it.bin }) {
            tabs = next
        }
        for (old in removed) {
            closeTab(old, persist = false)
        }
        activeBin = selectedOrFirst(tabs)
        if (installed.isNotEmpty()) refreshAllQuotas(force = false)
    }

    fun selectTab(bin: String) {
        val target = tabs.firstOrNull { it.bin == bin } ?: return
        if (activeBin != target.bin) {
            transfer = null
            activeTab?.assistantPick = null
            activeTab?.chat?.apply {
                clearConfirmations()
                handoff = null
            }
        }
        if (selectedBin != bin) {
            selectedBin = bin
            selectionFile?.let { file ->
                files.execute { writeAtomic(file, Versioned.write(1, JSONObject().put("bin", bin))) }
            }
        }
        activeBin = target.bin
        if (target.transcriptDirty) retryPendingTranscriptSave(target.bin)
        refreshBranch(target)
        refreshQuota(target.bin, force = false)
    }

    fun refreshAllQuotas(force: Boolean = false) {
        for (t in tabs) {
            if (t.bin == "agy" || t.bin == "codex") refreshQuota(t.bin, force = force)
        }
    }

    fun refreshQuota(
        bin: String = activeBin,
        force: Boolean = false,
    ) {
        val t = tab(bin) ?: return
        if (t.refreshingQuota || !canLaunch() || !proxyFastReady(bin)) return
        val now = System.currentTimeMillis()
        val hasQuota = t.usageState is UsageQuotaState.QuotaWindow
        val minInterval = if (hasQuota) QUOTA_REFRESH_MIN_MS else QUOTA_RETRY_MIN_MS
        if (!force && now - t.lastQuotaRefreshMs < minInterval) return
        t.refreshingQuota = true
        val modelHint = t.model
        val sid = t.sessionId
        quotaPool.execute {
            val telemetry = runCatching { quotaReader(t.bin, modelHint, sid) }.getOrNull()
            postMain {
                t.refreshingQuota = false
                t.lastQuotaRefreshMs = System.currentTimeMillis()
                if (telemetry != null) applyTelemetry(t, telemetry)
            }
        }
    }

    fun ensureStarted(bin: String = activeBin): AgentTab? =
        if (proxyFastReady(bin)) startAgent(bin) else null

    internal fun openCallAgent(
        origin: dev.omalauncher.voice.live.CallOrigin,
        config: CallAgentConfig,
        onEvents: (List<LinkEvent>) -> Unit,
    ): AgentSessionHandle? {
        val tab = origin.tab
        if (!canLaunch() || !origin.canDelegate(this) || tab.bin != config.bin) return null
        val spec = AgentTabSpec(tab.bin, tab.label, tab.proto, origin.cwd, call = config)
        return launcher(spec, null, onEvents)
    }

    private fun startAgent(bin: String): AgentTab? {
        val t = tab(bin) ?: return null
        if (!canLaunch()) return null
        if (t.handle != null) return t
        loadPersistedIfEmpty(t)
        refreshBranch(t)
        t.phase = VoiceSession.Phase.Starting
        t.gooseState = GooseState.Starting
        t.notice = null
        val gen = ++t.generation
        val currentHash = promptHashProvider()
        val promptChanged = t.sessionId != null && currentHash != null && t.promptHash != currentHash
        val spec = AgentTabSpec(t.bin, t.label, t.proto, t.cwd, t.preferredEffort, promptChanged = promptChanged, followKey = t.followKey)
        val created =
            launcher(spec, t.sessionId) { evs ->
                postMain {
                    if (tab(t.bin) === t && t.generation == gen) handleEvents(t, evs)
                }
            }
        if (created == null) {
            if (t.generation == gen) {
                t.phase = VoiceSession.Phase.Off
                t.gooseState = GooseState.Off
            }
            return null
        }
        if (t.generation == gen) {
            t.handle = created
            if (currentHash != null && t.promptHash != currentHash) {
                t.promptHash = currentHash
                if (t.sessionId != null) saveSession(t, busy = t.busy)
            }
        } else {
            created.close()
            return null
        }
        return t
    }

    fun sendPrompt(
        text: String,
        speakReplies: Boolean = false,
        bin: String = activeBin,
        displayText: String? = null,
        extraEntries: List<VoiceSession.Entry> = emptyList(),
        attachments: List<DeckAttachment> = emptyList(),
        fromQueue: Boolean = false,
        replyVoice: Engines? = null,
        admission: (() -> Boolean)? = null,
        guarded: Boolean = false,
        promptId: String? = null,
        correction: QueueTarget? = null,
        scheduled: ScheduledTurn? = null,
    ): Boolean {
        val requestId = promptId ?: "q${java.util.UUID.randomUUID()}"
        val where = TraceRef(source = TraceSource.Deck, attempt = requestId)
        if (!fromQueue) taskTrace?.mark(TraceKind.Accepted, where)
        fun denied(): Boolean {
            taskTrace?.mark(TraceKind.Declined, where)
            return false
        }
        if (correction != null && tab(bin)?.let { it.canCorrect && !guarded && it.modelChange == null && !it.queuePaused && it.target == correction } != true) return denied()
        if (admission?.invoke() == false) return denied()
        val effectivePrompt =
            if (attachments.isNotEmpty()) {
                formatPromptWithAttachments(text, attachments)
            } else {
                text.trim()
            }
        if (effectivePrompt.isEmpty() || !canLaunch() || (guarded && !voiceGuardSupported(bin))) return denied()
        if (!fromQueue) {
            val existing = tab(bin)
            if (scheduled != null && (existing == null || existing.willQueue || existing.queuePaused || existing.turns != 0)) return denied()
            if (existing != null && existing.willQueue) {
                existing.queue +=
                    QueuedPrompt(
                        id = requestId,
                        anchor = existing.chat.state.messages.lastOrNull()?.id,
                        text = text,
                        attachments = attachments,
                        displayText = displayText,
                        extraEntries = extraEntries,
                        speakReplies = speakReplies,
                        guarded = guarded,
                        queuedAtMs = System.currentTimeMillis(),
                        replyVoice = replyVoice,
                        admission = admission,
                    )
                if (correction == null) {
                    taskTrace?.mark(TraceKind.Queued, where)
                    saveQueue(existing)
                } else sendQueuedNow(requestId, bin)
                return true
            }
        }
        if (!fromQueue && !proxyFastReady(bin)) {
            val t = tab(bin) ?: return denied()
            if (t.handle == null) loadPersistedIfEmpty(t)
            recordOutgoingPrompt(t, text, speakReplies, displayText, extraEntries, attachments, guarded, replyVoice, admission, promptId)
            t.scheduledTurn = scheduled
            t.phase = VoiceSession.Phase.Starting
            t.gooseState = GooseState.Starting
            connect(t, where) { ready -> finishProxyWait(t, effectivePrompt, ready, where) }
            return true
        }
        val t = startAgent(bin) ?: return denied()
        val h = t.handle ?: return denied()
        recordOutgoingPrompt(t, text, speakReplies, displayText, extraEntries, attachments, guarded, replyVoice, admission, promptId)
        t.scheduledTurn = scheduled
        t.phase = VoiceSession.Phase.Thinking
        t.gooseState = GooseState.Thinking
        h.guardVoiceTurn(t.guarded)
        h.sendPrompt(effectivePrompt)
        taskTrace?.mark(TraceKind.Sent, where)
        return true
    }

    private fun recordOutgoingPrompt(
        t: AgentTab,
        text: String,
        speakReplies: Boolean,
        displayText: String?,
        extraEntries: List<VoiceSession.Entry>,
        attachments: List<DeckAttachment>,
        guarded: Boolean,
        replyVoice: Engines?,
        admission: (() -> Boolean)?,
        promptId: String?,
    ) {
        t.replyVoice = replyVoice
        t.admission = admission
        t.guarded = guarded
        refreshBranch(t)
        t.speakReplies = speakReplies
        t.notice = null
        flushPendingText(t)
        if (t.hasReplyText()) {
            t.transcript += VoiceSession.Entry("agent", t.currentReplyText().trim(), t.model)
            t.clearReply()
            if (t.turns > 0) t.keptEarly = true
        } else {
            t.clearReply()
        }
        if (t.turns == 0) {
            t.steps.clear()
            t.resetTurnTracking()
            t.turnStartedAtMs = System.currentTimeMillis()
            t.lastTurnDurationMs = null
        }
        onUserPromptStarted()
        t.turns++
        t.totalTurns++
        t.usageState = usage.recordTurn(t.bin)
        syncUsageTotals()
        saveUsage()
        val shown = (displayText ?: text).trim()
        val allEntries = extraEntries + toTranscriptEntries(attachments)
        for ((index, entry) in allEntries.withIndex()) {
            t.transcript += if (shown.isEmpty() && promptId != null && index == allEntries.lastIndex) {
                entry.copy(promptId = promptId)
            } else entry
        }
        if (shown.isNotEmpty()) {
            t.transcript += VoiceSession.Entry("you", shown, promptId = promptId)
            if (t.sessionTitle.isNullOrBlank()) t.sessionTitle = shown.take(52)
        } else if (t.sessionTitle.isNullOrBlank() && attachments.isNotEmpty()) {
            t.sessionTitle = attachments.first().displayName.take(52)
        }
        val imgs = extraEntries.filter { it.who == "you-image" }.map { it.text.substringBefore('|') }
        t.chat.onUserPrompt(shown, imgs, attachments, model = t.model, promptId = promptId)
        saveTranscript(t)
        t.statusDetail = shown.ifEmpty { attachments.firstOrNull()?.displayName.orEmpty() }.take(64)
    }

    private fun connect(t: AgentTab, ref: TraceRef, complete: (ProxyReadiness) -> Unit) {
        t.proxyWaitJob?.cancel()
        lateinit var job: Job
        job = proxyScope.launch(start = CoroutineStart.LAZY) {
            val ready = try {
                awaitProxyReady(t.bin)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProxyReadiness.Unavailable(e.message ?: "proxy error")
            }
            postMain {
                if (t.proxyWaitJob !== job) {
                    taskTrace?.mark(TraceKind.Stale, ref)
                } else {
                    t.proxyWaitJob = null
                    complete(ready)
                }
            }
        }
        t.proxyWaitJob = job
        job.start()
    }

    private fun finishProxyWait(
        t: AgentTab,
        effectivePrompt: String,
        readiness: ProxyReadiness,
        ref: TraceRef,
    ) {
        if (t.admission?.invoke() == false) {
            taskTrace?.mark(TraceKind.Expired, ref)
            failProxyWait(t, "Voice request expired")
            return
        }
        if (readiness is ProxyReadiness.Unavailable) {
            taskTrace?.mark(TraceKind.NoNetwork, ref)
            failProxyWait(t, readiness.reason, TaskBlockReason.NETWORK_UNAVAILABLE)
            return
        }
        val started = startAgent(t.bin)
        val handle = started?.handle
        if (handle == null) {
            taskTrace?.mark(TraceKind.NoLinux, ref)
            failProxyWait(t, "failed to start ${t.label}")
            return
        }
        t.phase = VoiceSession.Phase.Thinking
        t.gooseState = GooseState.Thinking
        handle.guardVoiceTurn(t.guarded)
        handle.sendPrompt(effectivePrompt)
        taskTrace?.mark(TraceKind.Sent, ref)
        dispatchCorrection(t)
    }

    private fun failProxyWait(
        t: AgentTab,
        reason: String,
        blocked: TaskBlockReason = TaskBlockReason.EXECUTOR_UNAVAILABLE,
    ) {
        t.scheduledTurn?.end(notSent = blocked)
        t.scheduledTurn = null
        endCorrections(t)
        if (t.queue.isNotEmpty()) t.queuePaused = true
        t.turns = 0
        t.notice = reason
        t.chat.onFailed(reason)
        t.phase = if (t.handle != null) VoiceSession.Phase.Idle else VoiceSession.Phase.Off
        t.gooseState = GooseState.Failed
        saveSession(t, busy = false)
    }

    fun approve(
        id: String,
        allow: Boolean,
        always: Boolean = false,
        instead: String? = null,
        bin: String = activeBin,
    ) {
        val t = tab(bin) ?: return
        val a = t.approvals.firstOrNull { it.id == id } ?: return
        if (t.hasReplyText()) {
            flushReply(t)
            t.keptEarly = true
        }
        t.approvals.remove(a)
        if (always && !a.guarded && a.key.isNotEmpty()) t.always += a.key
        val what = if (a.act.verb == Act.Verb.Run) a.act.what else a.label
        t.transcript += VoiceSession.Entry("note", (if (allow) "✓ " else "✗ ") + what)
        t.chat.onApprovalResolved(id, allow, instead)
        saveTranscript(t)
        val took = t.handle?.sendAnswer(id, allow, always && !a.guarded, instead) ?: true
        if (!took && instead != null) {
            t.turns++
            t.handle?.sendPrompt(instead)
        }
        for (other in t.approvals.toList()) {
            if (!other.guarded && other.choices == null && (approvalMode.allowsAutomatically(other.act) || Steps.covered(other.key, t.always))) {
                approve(other.id, allow = true, always = false, bin = t.bin)
            }
        }
        settle(t)
        t.approvals.firstOrNull()?.let { next -> listener?.onHubApproval(t.bin, next, t.speakReplies) }
        drainNext(t)
    }

    fun answerQuestion(
        id: String,
        answer: String?,
        bin: String = activeBin,
    ) {
        val t = tab(bin) ?: return
        val a = t.approvals.firstOrNull { it.id == id } ?: return
        if (t.hasReplyText()) {
            flushReply(t)
            t.keptEarly = true
        }
        t.approvals.remove(a)
        if (answer != null) {
            t.transcript += VoiceSession.Entry("you", answer)
            saveTranscript(t)
        }
        t.chat.onQuestionResolved(id, answer)
        if (answer != null) onUserPromptStarted()
        t.handle?.sendQuestionAnswer(id, answer)
        settle(t)
        t.approvals.firstOrNull()?.let { next -> listener?.onHubApproval(t.bin, next, t.speakReplies) }
        drainNext(t)
    }

    fun removeQueued(
        id: String,
        bin: String = activeBin,
    ) {
        val t = tab(bin) ?: return
        val idx = t.queue.indexOfFirst { it.id == id }
        if (idx < 0 || t.queue[idx].delivery.inFlight) return
        val removed = detachQueued(t, idx)
        val owned =
            removed.attachments.mapNotNull { att ->
                when (att) {
                    is DeckAttachment.Image -> att.hostFile.takeIf { att.ownedByStore }
                    is DeckAttachment.FileItem -> att.hostFile.takeIf { att.ownedByStore }
                    is DeckAttachment.PastedText -> null
                }
            }
        if (owned.isNotEmpty()) files.execute { owned.forEach { it.delete() } }
    }

    fun takeQueuedForEdit(
        id: String,
        bin: String = activeBin,
    ): QueuedPrompt? {
        val t = tab(bin) ?: return null
        val idx = t.queue.indexOfFirst { it.id == id }
        if (idx < 0 || t.queue[idx].delivery.inFlight) return null
        return detachQueued(t, idx)
    }

    private fun detachQueued(t: AgentTab, index: Int): QueuedPrompt {
        val item = t.queue.removeAt(index)
        if (t.queue.none { it.delivery == QueueState.Queued }) t.queuePaused = false
        saveQueue(t)
        if (t.connectingQueued == item.id) {
            t.proxyWaitJob?.cancel()
            t.proxyWaitJob = null
            t.connectingQueued = null
            drainNext(t)
        }
        return item
    }

    fun resumeQueue(bin: String = activeBin) {
        val t = tab(bin) ?: return
        t.queuePaused = false
        drainNext(t)
    }

    private var correctionOrder = 0L

    fun sendQueuedNow(id: String, bin: String = activeBin) {
        val t = tab(bin) ?: return
        val idx = t.queue.indexOfFirst { it.id == id && it.delivery == QueueState.Queued }
        if (idx < 0 || t.queuePaused) return
        val item = t.queue[idx]
        if (!t.busy) {
            if (t.approvals.isEmpty() && t.modelChange == null) drainNext(t)
            return
        }
        if (!t.canCorrect || item.guarded || t.modelChange != null) return
        taskTrace?.mark(TraceKind.Correction, TraceRef(source = TraceSource.Deck, attempt = id))
        t.queue[idx] = item.copy(delivery = QueueState.Waiting, target = t.target, order = ++correctionOrder)
        saveQueue(t)
        dispatchCorrection(t)
    }

    private fun dispatchCorrection(t: AgentTab) {
        if (t.queuePaused || !t.canCorrect || t.approvals.isNotEmpty() || t.modelChange != null ||
            t.queue.any { it.delivery.inFlight } || t.proxyWaitJob != null || t.handle?.correctionReady != true) return
        val entry = t.queue.filter { it.delivery == QueueState.Waiting }.minByOrNull { it.order } ?: return
        val idx = t.queue.indexOf(entry)
        val sending = entry.copy(delivery = QueueState.Sending)
        t.queue[idx] = sending
        saveQueue(t) { written ->
            if (tab(t.bin) !== t || sending !in t.queue) return@saveQueue
            val ok = written && t.matches(sending) && t.canCorrect && !t.queuePaused &&
                t.modelChange == null && t.approvals.isEmpty() && sending.admission?.invoke() != false &&
                sending.attachments.all { it.available() }
            val text = if (sending.attachments.isEmpty()) sending.text.trim() else formatPromptWithAttachments(sending.text, sending.attachments)
            if (ok && text.isNotBlank()) {
                val sent = runCatching { t.handle?.correct(sending.id, text) == true }.getOrNull()
                if (sent == true) return@saveQueue
                if (sent == null) return@saveQueue settleCorrection(t, sending.id, CorrectionResult.Unknown)
            }
            settleCorrection(t, sending.id, CorrectionResult.Refused)
            dispatchCorrection(t)
        }
    }

    private fun settleCorrection(t: AgentTab, id: String, result: CorrectionResult) {
        val idx = t.queue.indexOfFirst { it.id == id && it.delivery.inFlight }
        if (idx < 0) return
        val item = t.queue[idx]
        taskTrace?.mark(when (result) {
            CorrectionResult.Accepted -> if (t.matches(item)) TraceKind.Confirmed else TraceKind.Stale
            CorrectionResult.Unknown -> TraceKind.Unknown
            CorrectionResult.Refused -> TraceKind.Refused
        }, TraceRef(source = TraceSource.Deck, attempt = id))
        if (result == CorrectionResult.Accepted && t.matches(item)) {
            t.queue.removeAt(idx)
            flushPendingText(t)
            for (entry in item.extraEntries + toTranscriptEntries(item.attachments)) t.transcript += entry
            val shown = (item.displayText ?: item.text).trim()
            t.transcript += VoiceSession.Entry("you", shown, promptId = id)
            val imgs = item.extraEntries.filter { it.who == "you-image" }.map { it.text.substringBefore('|') }
            t.chat.onUserPrompt(shown, imgs, item.attachments, now = item.queuedAtMs, promptId = id, correction = true)
            saveTranscript(t)
        } else {
            t.queue[idx] = item.copy(delivery = if (result == CorrectionResult.Refused) QueueState.Refused else QueueState.Unknown)
        }
        saveQueue(t)
    }

    private fun endCorrections(t: AgentTab) {
        var changed = false
        for (i in t.queue.indices) {
            val item = t.queue[i]
            val delivery = when (item.delivery) {
                QueueState.Waiting -> QueueState.Refused
                QueueState.Sending, QueueState.Sent -> QueueState.Unknown
                else -> continue
            }
            t.queue[i] = item.copy(delivery = delivery)
            taskTrace?.mark(if (delivery == QueueState.Unknown) TraceKind.Unknown else TraceKind.Refused,
                TraceRef(source = TraceSource.Deck, attempt = item.id))
            changed = true
        }
        if (changed) saveQueue(t)
    }

    private var nextModelRequest = 0L

    internal fun chooseModel(t: AgentTab, id: String) {
        val menu = t.modelMenu ?: return
        if (tab(t.bin) !== t || menu.options.none { it.id == id }) return
        val previous = t.modelChange
        if (previous?.stage == ModelStage.Sending || t.pendingEffortReconnect) return
        if (previous?.stage == ModelStage.Waiting && previous.id == id) return
        if (previous == null && id == menu.current) return
        t.modelChange =
            if (id == menu.current && previous?.stage != ModelStage.Uncertain) null
            else ModelChange(id, ++nextModelRequest, ModelStage.Waiting)
        drainNext(t)
    }

    private fun dispatchModelChange(t: AgentTab, change: ModelChange) {
        if (change.stage != ModelStage.Waiting || t.busy || t.approvals.isNotEmpty()) return
        val menu = t.modelMenu ?: return
        val sending = change.copy(stage = ModelStage.Sending)
        t.modelChange = sending
        if (t.handle?.sendModel(menu.configId, change.id, change.request) != true) {
            t.modelChange = change.copy(stage = ModelStage.Rejected)
            return
        }
        if (t.modelChange == sending) {
            t.cancelModelTimeout = scheduleMainDelayed(12_000) {
                if (t.modelChange == sending) t.modelChange = change.copy(stage = ModelStage.Uncertain)
            }
        }
    }

    private fun drainNext(t: AgentTab, connected: QueuedPrompt? = null) {
        dispatchCorrection(t)
        t.modelChange?.let {
            dispatchModelChange(t, it)
            return
        }
        if (t.queuePaused || t.busy || t.approvals.isNotEmpty() || t.queue.isEmpty()) return
        val idx = t.queue.indexOfFirst { it.delivery == QueueState.Queued }
        if (idx < 0) return
        val next = t.queue[idx]
        if (next.admission?.invoke() == false) {
            t.queue.removeAt(idx)
            taskTrace?.mark(TraceKind.Expired, TraceRef(source = TraceSource.Deck, attempt = next.id))
            saveQueue(t)
            return drainNext(t)
        }
        if (!next.attachments.all { it.available() }) {
            taskTrace?.mark(TraceKind.Refused, TraceRef(source = TraceSource.Deck, attempt = next.id))
            t.queue[idx] = next.copy(delivery = QueueState.Refused)
            saveQueue(t)
            return drainNext(t)
        }
        if (connected !== next && !proxyFastReady(t.bin)) {
            val ref = TraceRef(source = TraceSource.Deck, attempt = next.id)
            t.connectingQueued = next.id
            connect(t, ref) { ready ->
                t.connectingQueued = null
                if (ready is ProxyReadiness.Unavailable) {
                    taskTrace?.mark(TraceKind.NoNetwork, ref)
                    t.queuePaused = true
                    t.notice = ready.reason
                    t.gooseState = GooseState.Failed
                } else {
                    drainNext(t, next)
                }
            }
            return
        }
        val handle = t.handle ?: startAgent(t.bin)?.handle
        if (handle == null) {
            taskTrace?.mark(TraceKind.NoLinux, TraceRef(source = TraceSource.Deck, attempt = next.id))
            t.queuePaused = true
            return
        }
        if (!handle.readyForPrompt) {
            t.connectingQueued = next.id
            return
        }
        t.queue.removeAt(idx)
        val sent =
            sendPrompt(
                text = next.text,
                speakReplies = next.speakReplies,
                bin = t.bin,
                displayText = next.displayText,
                extraEntries = next.extraEntries,
                attachments = next.attachments,
                fromQueue = true,
                promptId = next.id,
                guarded = next.guarded,
                replyVoice = next.replyVoice,
                admission = next.admission,
            )
        if (sent) {
            t.gooseActions.tryEmit(GooseAction.QueuePickup)
        } else {
            t.queue.add(idx, next)
            t.queuePaused = true
        }
        saveQueue(t)
    }

    private fun saveQueue(t: AgentTab, done: ((Boolean) -> Unit)? = null) {
        val dir = storageDir ?: run { done?.invoke(true); return }
        val payload = encodeQueue(t.queue.toList())
        val target = File(dir, "queue-${t.bin}.json")
        files.execute {
            val success = writeAtomic(target, payload)
            if (done != null) postMain { done(success) }
        }
    }

    fun cancel(bin: String = activeBin) {
        cancelInternal(bin, notifyDeviceCancel = true)
    }

    fun cancelIfDeviceControlOnly(bin: String? = null): Boolean {
        val explicit = bin?.let { tab(it) }
        val candidates =
            if (explicit != null) {
                listOf(explicit)
            } else {
                val busyTabs = tabs.filter { it.busy }
                val deviceTagged = busyTabs.filter { it.turnHasDeviceControlStep && !it.turnHasNonDeviceControlStep }
                when {
                    deviceTagged.isNotEmpty() -> deviceTagged
                    else -> listOfNotNull(activeTab?.takeIf { it.isDeviceControlOnlyTurn() })
                }
            }
        var cancelledAny = false
        for (target in candidates) {
            if (target.isDeviceControlOnlyTurn()) {
                cancelInternal(target.bin, notifyDeviceCancel = false)
                cancelledAny = true
            }
        }
        return cancelledAny
    }

    private fun cancelInternal(
        bin: String,
        notifyDeviceCancel: Boolean,
    ) {
        val t = tab(bin) ?: return
        endCorrections(t)
        if (notifyDeviceCancel && (t.turns > 0 || t.bin == activeBin)) onCancelDeviceControl()
        val connecting = t.proxyWaitJob != null
        val noTurn = connecting || t.handle?.readyForPrompt == false
        if (t.connectingQueued != null) t.queuePaused = true
        t.connectingQueued = null
        t.proxyWaitJob?.cancel()
        t.proxyWaitJob = null
        for (a in t.approvals.toList()) {
            if (a.choices != null) answerQuestion(a.id, null, bin = t.bin) else approve(a.id, allow = false, bin = t.bin)
        }
        t.scheduledTurn?.end(cancelled = true)
        t.scheduledTurn = null
        if (t.turns > 0 && !connecting) t.handle?.sendCancel()
        t.turns = 0
        t.resetTurnTracking()
        flushReply(t)
        t.chat.onDone(error = null, cancelled = true)
        t.phase = if (t.handle != null) VoiceSession.Phase.Idle else VoiceSession.Phase.Off
        t.gooseState = if (t.handle != null) GooseState.Cancelled else GooseState.Off
        saveSession(t, busy = false)
        if (noTurn) drainNext(t)
    }

    fun setEffort(
        effort: String?,
        bin: String = activeBin,
    ) {
        val t = tab(bin) ?: return
        if (t.modelChange != null) return
        val normalized = effort?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
        t.effortExplicitlySet = true
        t.preferredEffort = normalized
        t.effort = normalized
        saveEffortPreference(t)
        saveSession(t, busy = t.busy)
        val handle = t.handle
        if (handle != null) {
            val appliedLive = handle.sendEffort(normalized)
            if (!appliedLive) {
                if (!t.busy) {
                    t.pendingEffortReconnect = false
                    t.resetModelChoice()
                    t.generation++
                    t.handle = null
                    handle.close()
                    t.phase = VoiceSession.Phase.Off
                    t.gooseState = GooseState.Off
                } else {
                    t.pendingEffortReconnect = true
                }
            } else {
                t.pendingEffortReconnect = false
            }
        } else {
            t.pendingEffortReconnect = false
        }
    }

    fun newSession(bin: String = activeBin) {
        val t = tab(bin) ?: return
        t.conversationGeneration++
        t.resetFollowKey(null)
        t.resetTranscriptPersistence(bumpEpoch = true)
        closeTab(t, persist = false)
        t.textCoalescer?.clear()
        t.transcript.clear()
        t.chat.reset()
        t.discardAttachments()
        t.draft = ""
        t.assistantDraft = ""
        t.model = null
        t.steps.clear()
        t.approvals.clear()
        t.clearReply()
        t.notice = null
        t.sessionId = null
        t.sessionTitle = null
        t.contextPercent = null
        t.contextUsedTokens = null
        t.contextWindowTokens = null
        t.activeCwd = t.cwd
        t.turns = 0
        t.resetTurnTracking()
        t.totalTurns = 0
        t.lastAct = null
        t.lastGoosePlan = emptyList()
        t.lastDiffCallId = null
        t.statusDetail = ""
        t.lastTurnDurationMs = null
        t.turnStartedAtMs = null
        t.always.clear()
        t.queue.clear()
        t.queuePaused = false
        saveQueue(t)
        saveTranscript(t, notify = false, clearSession = true)
    }

    fun release(bin: String): Boolean {
        val t = tab(bin) ?: return false
        if (t.handle == null) return false
        closeTab(t)
        return true
    }

    fun closeAll() {
        for (t in tabs) closeTab(t, notifyDeviceCancel = false)
        onCancelDeviceControl()
    }

    fun refreshBranch(tab: AgentTab) {
        if (!canLaunch()) return
        val cwd = tab.activeCwd
        files.execute {
            val branch = runCatching { branchReader(cwd) }.getOrNull()
            postMain { tab.gitBranch = branch }
        }
    }

    fun setSessionId(
        bin: String,
        id: String?,
        lines: List<VoiceSession.Entry>? = null,
        followKey: String? = null,
    ) {
        val t = tab(bin) ?: return
        val validKey = followKey?.takeIf { it.matches(FOLLOW_KEY_REGEX) }
        val replacing = id != t.sessionId || lines != null || (validKey != null && validKey != t.followKey)
        if (replacing) {
            t.resetTranscriptPersistence(bumpEpoch = true)
        }
        closeTab(t, persist = !replacing)
        if (id != t.sessionId) {
            t.conversationGeneration++
            if (validKey != null) {
                t.followKey = validKey
            } else {
                t.resetFollowKey(id)
            }
            t.discardAttachments()
            t.draft = ""
            t.assistantDraft = ""
            t.model = null
        } else if (validKey != null && t.followKey != validKey) {
            t.conversationGeneration++
            t.followKey = validKey
        }
        t.sessionId = id
        if (lines != null) {
            t.transcript.clear()
            t.transcript.addAll(lines)
            restorePending(t, lines)
            t.chat.hydrateFromTranscript(lines)
            saveTranscript(t, clearSession = id == null)
        } else if (id != null) {
            saveSession(t, busy = false)
        } else {
            deleteSessionFile(t)
        }
    }

    internal fun recordCall(tab: AgentTab, entry: VoiceSession.Entry, update: Boolean) {
        val stamp = entry.call ?: return
        val ref = TraceRef(call = stamp.id)
        fun skipped() { taskTrace?.mark(TraceKind.DeckSkipped, ref) }
        if (tab(tab.bin) !== tab) return skipped()
        val index = tab.transcript.indexOfFirst { it.call?.id == stamp.id }
        if (update) {
            if (index < 0 || tab.transcript[index].call?.pending != true) return skipped()
            if (!tab.chat.recordCall(stamp.id, entry.text, true)) return skipped()
            tab.transcript[index] = entry
        } else {
            if (index >= 0 || !tab.chat.recordCall(stamp.id, entry.text, false)) return skipped()
            tab.transcript += entry
        }
        taskTrace?.mark(TraceKind.Published, ref)
        saveTranscript(tab, notify = isReadyCallEntry(entry), call = stamp.id)
    }

    fun appendNote(
        bin: String,
        text: String,
    ) {
        val t = tab(bin) ?: return
        flushPendingText(t)
        t.transcript += VoiceSession.Entry("note", text)
        t.chat.onNote(text)
        saveTranscript(t, notify = false)
    }

    fun appendUser(
        bin: String,
        text: String,
    ) {
        val t = tab(bin) ?: return
        if (t.hasReplyText()) {
            flushReply(t)
            t.keptEarly = true
        }
        t.transcript += VoiceSession.Entry("you", text)
        t.chat.onUserMessage(text)
        saveTranscript(t)
    }

    fun removeLastNote(
        bin: String,
        text: String,
    ) {
        val t = tab(bin) ?: return
        if (t.transcript.lastOrNull() == VoiceSession.Entry("note", text)) {
            t.transcript.removeAt(t.transcript.lastIndex)
            saveTranscript(t, notify = false)
        }
    }

    fun appendImage(
        bin: String,
        copyPath: String,
        guestPath: String,
    ) {
        val t = tab(bin) ?: return
        flushReply(t)
        t.transcript.lastOrNull()?.takeIf { it.who == "image" && it.text.substringAfterLast('|') == guestPath }?.let {
            val oldFile = File(it.text.substringBefore('|'))
            files.execute { oldFile.delete() }
            t.transcript.removeAt(t.transcript.lastIndex)
        }
        t.transcript += VoiceSession.Entry("image", "$copyPath|$guestPath")
        t.chat.onImage(copyPath, guestPath)
        saveTranscript(t)
    }

    private fun closeTab(
        t: AgentTab,
        notifyDeviceCancel: Boolean = true,
        persist: Boolean = true,
    ) {
        endCorrections(t)
        t.chat.clearConfirmations()
        if (t.queue.any { it.delivery == QueueState.Queued }) t.queuePaused = true
        t.connectingQueued = null
        t.resetModelChoice()
        t.generation++
        t.proxyWaitJob?.cancel()
        t.proxyWaitJob = null
        val h = t.handle
        val hadTurns = t.turns > 0
        t.handle = null
        if (persist && hadTurns) saveSession(t, busy = true)
        if (notifyDeviceCancel && (hadTurns || (h != null && t.bin == activeBin))) onCancelDeviceControl()
        t.approvals.clear()
        t.turns = 0
        t.resetTurnTracking()
        if (persist) {
            flushReply(t)
        } else {
            t.textCoalescer?.clear()
            t.clearReply()
            t.afterTool = false
        }
        t.phase = VoiceSession.Phase.Off
        t.gooseState = GooseState.Off
        t.afterTool = false
        h?.close()
    }

    private fun handleEvents(
        t: AgentTab,
        list: List<LinkEvent>,
    ) {
        for (e in list) {
            val scheduled = t.scheduledTurn
            if (scheduled != null) {
                scheduled.event(e)
                if (e is LinkEvent.Text) continue
                if (e is LinkEvent.Done) {
                    t.scheduledTurn = null
                    scheduled.end(e)?.let { appendReply(t, it) }
                }
            }
            when (e) {
                is LinkEvent.Session -> {
                    val hadMismatch = t.transcriptIntegrityMismatch
                    if (t.sessionId != null && t.sessionId != e.id) {
                        t.conversationGeneration++
                        t.resetFollowKey(e.id)
                        t.resetTranscriptPersistence(bumpEpoch = true)
                    } else if (hadMismatch) {
                        t.resetFollowKey(e.id)
                        t.resetTranscriptPersistence(bumpEpoch = true)
                    }
                    t.sessionId = e.id
                    if (hadMismatch) {
                        saveTranscript(t, notify = false)
                    } else {
                        saveSession(t, busy = t.busy)
                    }
                }
                LinkEvent.Ready -> {
                    if (t.phase == VoiceSession.Phase.Starting) {
                        t.phase = VoiceSession.Phase.Idle
                        t.gooseState = GooseState.Ready
                    }
                }
                LinkEvent.ResumeFailed -> {
                    t.gooseState = GooseState.Retrying
                }
                is LinkEvent.Telemetry -> applyTelemetry(t, e)
                is LinkEvent.Text -> appendReply(t, e.text)
                LinkEvent.Thinking -> {
                    flushPendingText(t)
                    t.chat.onThinking()
                    if (t.phase != VoiceSession.Phase.Approval) {
                        t.phase = VoiceSession.Phase.Thinking
                        t.gooseState = GooseState.Thinking
                    }
                }
                LinkEvent.Working -> {
                    flushPendingText(t)
                    if (t.hasReplyText()) flushReply(t)
                    t.afterTool = true
                    if (t.phase != VoiceSession.Phase.Approval) {
                        t.phase = VoiceSession.Phase.Working
                        if (t.gooseState == GooseState.Thinking || t.gooseState == GooseState.Ready || t.gooseState == GooseState.Starting) {
                            t.gooseState = GooseState.Working
                        }
                    }
                    listener?.onHubWorking(t.bin, t.speakReplies)
                }
                is LinkEvent.Step -> {
                    flushPendingText(t)
                    if (t.hasReplyText()) flushReply(t)
                    t.turnHasAnyStep = true
                    when (classifyTurnStep(e, t.turnHasDeviceControlStep)) {
                        TurnStepDomain.DeviceControl -> t.turnHasDeviceControlStep = true
                        TurnStepDomain.Other -> t.turnHasNonDeviceControlStep = true
                        TurnStepDomain.Neutral -> Unit
                    }
                    t.lastAct = e.act
                    if ((e.callId == null || e.callId != t.lastDiffCallId) && isReadingDiff(e)) {
                        t.lastDiffCallId = e.callId
                        t.gooseActions.tryEmit(GooseAction.ReadDiff)
                    }
                    val label = stepFormatter(e.act)
                    t.statusDetail = e.detail.ifEmpty { e.act.what.ifEmpty { label } }
                    t.steps += (if (e.sub) "  " else "") + label
                    t.chat.onStep(
                        act = e.act,
                        label = label,
                        sub = e.sub,
                        callId = e.callId,
                        detail = e.detail,
                        inputJson = e.inputJson,
                        location = e.location,
                    )
                    while (t.steps.size > 50) t.steps.removeAt(0)
                    if (t.phase != VoiceSession.Phase.Approval) {
                        t.gooseState = if (e.sub) GooseState.Subtask else GooseState.fromVerb(e.act.verb)
                    }
                    for (img in e.images) captureGuestImage(t.bin, img)
                }
                is LinkEvent.StepUpdate -> {
                    flushPendingText(t)
                    t.chat.onStepUpdate(
                        callId = e.callId,
                        title = e.title,
                        detail = e.detail,
                        inputJson = e.inputJson,
                        output = e.output,
                        error = e.error,
                        done = e.done,
                    )
                    for (img in e.images) captureGuestImage(t.bin, img)
                }
                is LinkEvent.PlanUpdate -> {
                    flushPendingText(t)
                    if (goosePlanCompleted(t.lastGoosePlan, e.steps)) {
                        t.gooseActions.tryEmit(GooseAction.PlanComplete)
                    }
                    t.lastGoosePlan = e.steps
                    t.chat.onPlanUpdate(e.steps)
                    e.steps.firstOrNull { it.status == PlanStepStatus.InProgress }?.label?.takeIf { it.isNotBlank() }?.let {
                        t.statusDetail = it
                    }
                    upsertTurnPlan(t, e.steps)
                    if (t.phase != VoiceSession.Phase.Approval) {
                        t.gooseState = GooseState.Plan
                    }
                }
                is LinkEvent.Ask -> {
                    flushPendingText(t)
                    if (t.hasReplyText()) flushReply(t)
                    val label = stepFormatter(e.act)
                    val a = VoiceSession.Approval(e.id, e.act, guardedLabel(label, t.guarded), label, e.detail.take(400), e.key, guarded = t.guarded)
                    if (!a.guarded && (approvalMode.allowsAutomatically(e.act) || Steps.covered(e.key, t.always))) {
                        t.handle?.sendAnswer(e.id, true, false, null)
                        t.chat.onAutoApproved(e.act, label, e.detail, callId = e.callId)
                    } else {
                        t.approvals += a
                        t.chat.onAsk(a)
                        if (t.approvals.size == 1) {
                            t.phase = VoiceSession.Phase.Approval
                            t.gooseState = GooseState.Ask
                            t.statusDetail = e.detail.ifEmpty { label }.take(64)
                            listener?.onHubApproval(t.bin, a, t.speakReplies)
                        }
                    }
                }
                is LinkEvent.Question -> {
                    flushReply(t)
                    t.keptEarly = true
                    t.transcript += VoiceSession.Entry("agent", e.question)
                    saveTranscript(t)
                    val a = VoiceSession.Approval(e.id, Act(Act.Verb.Tool), e.question, e.question, "", "", e.choices)
                    t.approvals += a
                    t.chat.onQuestion(a)
                    if (t.approvals.size == 1) {
                        t.phase = VoiceSession.Phase.Approval
                        t.gooseState = GooseState.Question
                        t.statusDetail = e.question.take(64)
                        listener?.onHubApproval(t.bin, a, t.speakReplies)
                    }
                }
                is LinkEvent.Done -> {
                    flushPendingText(t)
                    endCorrections(t)
                    val prompted = t.turns > 0
                    t.turns = (t.turns - 1).coerceAtLeast(0)
                    val had = t.hasReplyText() || t.keptEarly || t.transcript.lastOrNull()?.who == "image"
                    val said = t.currentReplyText()
                    t.keptEarly = false
                    val seqBeforeDone = t.transcriptSaveSeq
                    flushReply(t)
                    val chatErr = e.error?.let { VoiceSession.failure(it, said).take(200) }
                    if (e.error != null) markTurnPlanFailed(t)
                    t.chat.onDone(error = chatErr, cancelled = e.cancelled)
                    if (t.transcriptSaveSeq == seqBeforeDone) saveSession(t, busy = t.busy)
                    if (e.error != null) {
                        t.notice = VoiceSession.failure(e.error, said).take(200)
                        t.gooseState = GooseState.Failed
                    } else if (e.cancelled) {
                        t.gooseState = GooseState.Cancelled
                    } else if (prompted) {
                        val started = t.turnStartedAtMs
                        if (started != null) {
                            t.lastTurnDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(100L)
                            t.turnStartedAtMs = null
                        }
                        t.gooseState = GooseState.Done
                    }
                    if (t.turns == 0) {
                        t.resetTurnTracking()
                        if (t.pendingEffortReconnect) {
                            t.pendingEffortReconnect = false
                            val stale = t.handle
                            t.resetModelChoice()
                            t.generation++
                            t.handle = null
                            stale?.close()
                            t.phase = VoiceSession.Phase.Off
                        } else {
                            t.phase = if (t.approvals.isNotEmpty()) VoiceSession.Phase.Approval else VoiceSession.Phase.Idle
                        }
                        if (t.bin == "agy" || t.bin == "codex") refreshQuota(t.bin, force = false)
                    }
                    val turnToken = captureSessionToken(t)
                    listener?.onHubDone(t.bin, e.error, e.cancelled, had, said, t.speakReplies)
                    if (prompted && t.turns == 0 && isSessionCurrent(turnToken) && hasUserContext(t.transcript)) {
                        notifyUserTurnCompleted(turnToken)
                    }
                    if (t.turns == 0) {
                        if (e.error != null && t.queue.isNotEmpty()) t.queuePaused = true
                        drainNext(t)
                    }
                }
                is LinkEvent.SteerFailed -> Unit
                is LinkEvent.CorrectionSent -> {
                    val idx = t.queue.indexOfFirst { it.id == e.id && it.delivery == QueueState.Sending && t.matches(it) }
                    if (idx >= 0) t.queue[idx] = t.queue[idx].copy(delivery = QueueState.Sent)
                }
                is LinkEvent.Correction -> settleCorrection(t, e.id, e.result)
                is LinkEvent.Retrying -> {
                    t.notice = e.error
                    markRetrying(t)
                }
                is LinkEvent.Failed -> {
                    val interrupted = t.busy || t.approvals.isNotEmpty()
                    if (t.queue.isNotEmpty()) t.queuePaused = true
                    closeTab(t)
                    val msg = e.message.ifEmpty { "failed" }
                    t.notice = msg
                    if (interrupted) {
                        markTurnPlanFailed(t)
                        t.chat.onFailed(msg)
                    }
                    t.gooseState = GooseState.Failed
                    return
                }
            }
        }
        if (t.connectingQueued != null && t.proxyWaitJob == null && t.handle?.readyForPrompt == true) {
            t.connectingQueued = null
            drainNext(t)
        } else dispatchCorrection(t)
    }

    private fun appendReply(t: AgentTab, text: String) {
        t.afterTool = false
        t.replyBuf.append(text)
        coalescerFor(t).append(text)
        if (t.phase != VoiceSession.Phase.Approval) {
            t.phase = VoiceSession.Phase.Working
            t.gooseState = GooseState.Text
        }
        listener?.onHubText(t.bin, text, t.speakReplies)
    }

    private fun markRetrying(tab: AgentTab) {
        if (tab.gooseState != GooseState.Retrying) tab.gooseActions.tryEmit(GooseAction.RetryTimer)
        tab.gooseState = GooseState.Retrying
    }

    private fun applyTelemetry(
        t: AgentTab,
        e: LinkEvent.Telemetry,
    ) {
        val pending = t.modelChange
        if (e.modelRequest != null) {
            if (pending == null || pending.request != e.modelRequest) return
            t.cancelModelTimeout?.invoke()
            t.cancelModelTimeout = null
            if (e.modelMenu?.current != pending.id || e.modelMenu.configId != t.modelMenu?.configId) {
                t.modelChange = pending.copy(stage = if (e.modelUnconfirmed) ModelStage.Uncertain else ModelStage.Rejected)
                return
            }
            t.modelChange = null
        }
        var metaChanged = false
        if (t.modelChange == null && e.modelMenu != null) t.modelMenu = e.modelMenu
        e.model?.takeIf { it.isNotBlank() && t.modelChange == null && (t.modelMenu == null || e.modelMenu != null) }?.let {
            if (t.model != it) {
                t.model = it
                metaChanged = true
            }
        }
        e.effortOptions?.takeIf { it.isNotEmpty() }?.let {
            if (t.effortOptions != it) t.effortOptions = it
        }
        e.effort?.takeIf { it.isNotBlank() }?.let {
            if (t.preferredEffort == null && t.effort != it) {
                t.effort = it
                metaChanged = true
            }
        }
        e.contextPercent?.let {
            if (t.contextPercent != it) {
                t.contextPercent = it
                metaChanged = true
            }
        }
        e.contextUsedTokens?.let {
            if (t.contextUsedTokens != it) {
                t.contextUsedTokens = it
                metaChanged = true
            }
        }
        e.contextWindowTokens?.let {
            if (t.contextWindowTokens != it) {
                t.contextWindowTokens = it
                metaChanged = true
            }
        }
        e.sessionTitle?.takeIf { it.isNotBlank() }?.let {
            if (t.sessionTitle != it) {
                t.sessionTitle = it
                metaChanged = true
            }
        }
        e.cwd?.takeIf { it.isNotBlank() }?.let {
            if (t.activeCwd != it) {
                t.activeCwd = it
                metaChanged = true
                refreshBranch(t)
            }
        }
        if (
            e.inputTokens != null ||
            e.outputTokens != null ||
            e.costUsd != null ||
            e.primaryLimitPercent != null ||
            e.weeklyRemainingPercent != null ||
            e.fiveHourRemainingPercent != null
        ) {
            t.usageState = usage.recordTelemetry(t.bin, e)
            syncUsageTotals()
            saveUsage()
        }
        if (metaChanged) saveSession(t, busy = t.busy)
        if (e.modelRequest != null) drainNext(t)
    }

    private fun settle(t: AgentTab) {
        t.phase =
            when {
                t.approvals.isNotEmpty() -> VoiceSession.Phase.Approval
                t.busy -> VoiceSession.Phase.Working
                t.handle != null -> VoiceSession.Phase.Idle
                else -> VoiceSession.Phase.Off
            }
        t.gooseState =
            when {
                t.approvals.isNotEmpty() -> if (t.approvals.first().choices != null) GooseState.Question else GooseState.Ask
                t.busy -> t.lastAct?.let { GooseState.fromVerb(it.verb) } ?: GooseState.Working
                t.handle != null -> GooseState.Ready
                else -> GooseState.Off
            }
    }

    private fun coalescerFor(t: AgentTab): DeckStreamCoalescer =
        t.textCoalescer ?: DeckStreamCoalescer(
            windowMs = textCoalesceMs,
            schedule = scheduleMainDelayed,
            onFlush = { batched ->
                t.reply = t.currentReplyText()
                t.chat.onText(batched)
            },
        ).also { t.textCoalescer = it }

    private fun flushPendingText(t: AgentTab) {
        t.textCoalescer?.flushNow()
    }

    private fun flushReply(t: AgentTab) {
        flushPendingText(t)
        if (t.hasReplyText()) {
            t.transcript += VoiceSession.Entry("agent", t.currentReplyText().trim(), t.model)
            saveTranscript(t)
        }
        t.clearReply()
        t.afterTool = false
    }

    private fun upsertTurnPlan(
        t: AgentTab,
        steps: List<PlanStep>,
    ) {
        if (steps.isEmpty()) return
        val entry = VoiceSession.Entry("plan", encodePlanSteps(steps))
        for (idx in t.transcript.lastIndex downTo 0) {
            val who = t.transcript[idx].who
            if (who == "you" || who == "you-image" || who == "you-file") break
            if (who == "plan") {
                t.transcript[idx] = entry
                saveTranscript(t)
                return
            }
        }
        t.transcript += entry
        saveTranscript(t)
    }

    private fun markTurnPlanFailed(t: AgentTab) {
        for (idx in t.transcript.lastIndex downTo 0) {
            val who = t.transcript[idx].who
            if (who == "you" || who == "you-image" || who == "you-file") break
            if (who == "plan") {
                val parsed = decodePlanSteps(t.transcript[idx].text)
                if (parsed.any { it.status == PlanStepStatus.InProgress }) {
                    val updated = parsed.map { if (it.status == PlanStepStatus.InProgress) it.copy(status = PlanStepStatus.Failed) else it }
                    t.transcript[idx] = VoiceSession.Entry("plan", encodePlanSteps(updated))
                    t.lastGoosePlan = updated
                    saveTranscript(t)
                }
                return
            }
        }
    }

    private fun loadPersistedIfEmpty(t: AgentTab) {
        if (t.transcript.isEmpty() && t.sessionId == null) loadPersisted(t, restoreQueue = false)
    }

    private fun loadPersisted(t: AgentTab, restoreQueue: Boolean = true) {
        val dir = storageDir ?: return
        if (restoreQueue && t.queue.isEmpty()) {
            val restored = runCatching { decodeQueue(File(dir, "queue-${t.bin}.json").readText()) }.getOrNull().orEmpty()
            if (restored.isNotEmpty()) t.queue.addAll(restored)
        }
        if (!t.effortExplicitlySet) {
            val pref = runCatching { File(dir, "effort-${t.bin}.txt").readText().trim().lowercase() }.getOrNull()?.takeIf { it.isNotEmpty() && it != "auto" }
            if (pref != null) {
                t.preferredEffort = pref
                t.effort = pref
            }
        }
        val sFile = File(dir, "session-${t.bin}.json")
        val last = runCatching { JSONObject(sFile.readText()) }.getOrNull()
        val fresh = last != null && System.currentTimeMillis() - last.optLong("at") < VoiceSession.RESUME_MS
        val callsOnly = last == null && t.transcript.isEmpty()
        val transcriptRaw = if (fresh || callsOnly || restoreQueue && t.queue.isNotEmpty()) {
            runCatching { File(dir, "transcript-${t.bin}.json").readText() }.getOrNull()
        } else null
        val pairStatus = if (last != null) verifyTranscriptPair(last, transcriptRaw) else TranscriptPairStatus.Legacy
        val pairConsistent = pairStatus != TranscriptPairStatus.Mismatch
        val lines = if (transcriptRaw != null && pairConsistent) {
            runCatching {
                JSONArray(transcriptRaw).objects().map(::readEntry)
            }.getOrNull().orEmpty()
        } else emptyList()
        if (callsOnly) {
            val receipts = lines.filter { it.call != null }
            if (receipts.isNotEmpty()) {
                t.transcript.addAll(receipts)
                t.chat.hydrateFromTranscript(receipts)
            }
        }
        if (fresh) {
            if (!pairConsistent) {
                t.transcriptIntegrityMismatch = true
            } else {
                t.transcriptIntegrityMismatch = false
                t.sessionId = last.optString("id").ifEmpty { null }
                t.resetFollowKey(t.sessionId)
                last.optString("followKey").takeIf { it.matches(FOLLOW_KEY_REGEX) }?.let { t.followKey = it }
                if (transcriptRaw != null && (pairStatus == TranscriptPairStatus.Matched || pairStatus == TranscriptPairStatus.SameSessionPending)) {
                    val verifiedHash = dev.omalauncher.assistant.AssistantHashing.sha256Hex(transcriptRaw)
                    t.persistedTranscriptHash.set(t.persistenceEpoch.get() to verifiedHash)
                }
                t.promptHash = last.optString("promptHash").ifEmpty { null }
                last.optString("model").takeIf { it.isNotEmpty() }?.let { t.model = it }
                if (t.preferredEffort == null) {
                    last.optString("effort").takeIf { it.isNotEmpty() }?.let { t.effort = it }
                }
                last.optString("title").takeIf { it.isNotEmpty() }?.let { t.sessionTitle = it }
                last.optString("cwd").takeIf { it.isNotEmpty() }?.let { t.activeCwd = it }
                if (last.has("contextPercent") && !last.isNull("contextPercent")) {
                    t.contextPercent = last.optInt("contextPercent").coerceIn(0, 100)
                }
                if (last.has("contextUsedTokens") && !last.isNull("contextUsedTokens")) {
                    t.contextUsedTokens = last.optLong("contextUsedTokens").takeIf { it >= 0L }
                }
                if (last.has("contextWindowTokens") && !last.isNull("contextWindowTokens")) {
                    t.contextWindowTokens = last.optLong("contextWindowTokens").takeIf { it > 0L }
                }
                t.transcript.clear()
                t.transcript.addAll(lines)
                t.chat.hydrateFromTranscript(lines)
                if (t.sessionTitle.isNullOrBlank()) {
                    t.sessionTitle = lines.firstOrNull { it.who == "you" && it.text.isNotBlank() }?.text?.trim()?.take(52)
                }
            }
        }
        if (restoreQueue) restorePending(t, lines)
    }

    private fun restorePending(t: AgentTab, lines: List<VoiceSession.Entry>) {
        if (t.queue.isEmpty()) return
        val delivered = lines.mapNotNullTo(HashSet()) { it.promptId }
        if (t.queue.removeAll { it.id in delivered }) saveQueue(t)
        t.queuePaused = t.queue.any { it.delivery == QueueState.Queued }
    }

    private data class TranscriptSaveToken(
        val tab: AgentTab,
        val bin: String,
        val seq: Long,
        val persistenceEpoch: Long,
        val conversationGeneration: Long,
        val chatEpoch: Long,
        val followKey: String,
        val sessionId: String?,
    )

    private data class SessionMetaSnapshot(
        val id: String,
        val busy: Boolean,
        val followKey: String,
        val promptHash: String?,
        val model: String?,
        val effort: String?,
        val title: String?,
        val cwd: String?,
        val contextPercent: Int?,
        val contextUsedTokens: Long?,
        val contextWindowTokens: Long?,
    ) {
        fun encode(
            atMs: Long,
            transcriptSha256: String?,
            pendingTranscriptSha256: String? = null,
        ): String =
            json("id" to id, "at" to atMs, "busy" to busy).apply {
                put("followKey", followKey)
                promptHash?.let { put("promptHash", it) }
                model?.let { put("model", it) }
                effort?.let { put("effort", it) }
                title?.let { put("title", it) }
                cwd?.takeIf { it.isNotBlank() }?.let { put("cwd", it) }
                contextPercent?.let { put("contextPercent", it) }
                contextUsedTokens?.let { put("contextUsedTokens", it) }
                contextWindowTokens?.let { put("contextWindowTokens", it) }
                transcriptSha256?.let { put("transcriptSha256", it) }
                pendingTranscriptSha256?.let { put("pendingTranscriptSha256", it) }
            }.toString()
    }

    private fun captureSessionToken(t: AgentTab, seq: Long = t.transcriptSaveSeq): TranscriptSaveToken =
        TranscriptSaveToken(
            tab = t,
            bin = t.bin,
            seq = seq,
            persistenceEpoch = t.persistenceEpoch.get(),
            conversationGeneration = t.conversationGeneration,
            chatEpoch = t.chat.epoch,
            followKey = t.followKey,
            sessionId = t.sessionId,
        )

    private fun captureSessionMeta(t: AgentTab, busy: Boolean = t.busy): SessionMetaSnapshot? {
        val id = t.sessionId ?: return null
        return SessionMetaSnapshot(
            id = id,
            busy = busy,
            followKey = t.followKey,
            promptHash = t.promptHash,
            model = t.model,
            effort = t.effort,
            title = t.sessionTitle,
            cwd = t.activeCwd,
            contextPercent = t.contextPercent,
            contextUsedTokens = t.contextUsedTokens,
            contextWindowTokens = t.contextWindowTokens,
        )
    }

    private fun isSessionCurrent(token: TranscriptSaveToken): Boolean {
        val current = tab(token.bin) ?: return false
        if (current !== token.tab) return false
        if (current.persistenceEpoch.get() != token.persistenceEpoch) return false
        if (current.conversationGeneration != token.conversationGeneration) return false
        if (current.chat.epoch != token.chatEpoch) return false
        if (current.followKey != token.followKey) return false
        if (token.sessionId != null && current.sessionId != token.sessionId) return false
        return true
    }

    private fun isReadyCallEntry(entry: VoiceSession.Entry): Boolean {
        val stamp = entry.call ?: return false
        if (stamp.pending) return false
        if (stamp.tasks.isNotEmpty()) return true
        val body = entry.text.substringAfter('\n').trim()
        if (body.isEmpty()) return false
        return stamp.interrupted.isBlank() || body != stamp.interrupted.trim()
    }

    private fun hasUserContext(entries: List<VoiceSession.Entry>): Boolean =
        entries.any { entry ->
            when (entry.who) {
                "you", "you-image", "you-file", "agent", "image" -> entry.text.isNotBlank()
                "note" -> isReadyCallEntry(entry)
                else -> false
            }
        }

    private fun saveTranscript(
        t: AgentTab,
        notify: Boolean = true,
        call: String? = null,
        clearSession: Boolean = false,
        isRetry: Boolean = false,
    ) {
        val dir = storageDir ?: return
        if (tab(t.bin) !== t) return
        t.cancelTranscriptRetry?.invoke()
        t.cancelTranscriptRetry = null
        if (!isRetry) t.transcriptRetryAttempt = 0
        val snapshot = t.transcript.takeLast(200)
        val seq = ++t.transcriptSaveSeq
        val wantNotify = notify && hasUserContext(snapshot)
        if (wantNotify) t.pendingNotifySeqs.addLast(seq)
        val callIds =
            if (isRetry) {
                t.pendingCallRetryIds.toList()
            } else {
                buildList {
                    if (call != null) add(call)
                    addAll(t.pendingCallRetryIds)
                }.distinct()
            }
        val token = captureSessionToken(t, seq)
        val sessionMeta = if (clearSession) null else captureSessionMeta(t)
        val target = File(dir, "transcript-${t.bin}.json")
        val sessionTarget = File(dir, "session-${t.bin}.json")
        files.execute {
            if (t.persistenceEpoch.get() != token.persistenceEpoch) return@execute
            val payload = JSONArray(snapshot.map { it.persisted() }).toString()
            val digest = dev.omalauncher.assistant.AssistantHashing.sha256Hex(payload)
            val saved =
                if (sessionMeta != null) {
                    val previousHash =
                        t.persistedTranscriptHash.get()?.takeIf { it.first == token.persistenceEpoch }?.second
                            ?: run {
                                val existingSession = runCatching { JSONObject(sessionTarget.readText()) }.getOrNull()
                                if (existingSession?.optString("id") == sessionMeta.id) {
                                    val existingRaw = runCatching { target.readText() }.getOrNull()
                                    if (existingRaw != null && verifyTranscriptPair(existingSession, existingRaw) != TranscriptPairStatus.Mismatch) {
                                        dev.omalauncher.assistant.AssistantHashing.sha256Hex(existingRaw)
                                    } else {
                                        null
                                    }
                                } else {
                                    null
                                }
                            }
                    val sameSessionUpdate = previousHash != null && previousHash != digest
                    val preOk =
                        if (sameSessionUpdate) {
                            writeAtomic(sessionTarget, sessionMeta.encode(System.currentTimeMillis(), previousHash, pendingTranscriptSha256 = digest))
                        } else {
                            writeAtomic(sessionTarget, sessionMeta.encode(System.currentTimeMillis(), digest))
                        }
                    if (!preOk || t.persistenceEpoch.get() != token.persistenceEpoch) {
                        false
                    } else if (!writeAtomic(target, payload) || t.persistenceEpoch.get() != token.persistenceEpoch) {
                        false
                    } else if (sameSessionUpdate) {
                        val finalOk = writeAtomic(sessionTarget, sessionMeta.encode(System.currentTimeMillis(), digest))
                        if (finalOk) t.persistedTranscriptHash.set(token.persistenceEpoch to digest)
                        finalOk
                    } else {
                        t.persistedTranscriptHash.set(token.persistenceEpoch to digest)
                        true
                    }
                } else {
                    if (clearSession || sessionTarget.isFile) {
                        runCatching { sessionTarget.delete() }
                    }
                    val transcriptSaved = writeAtomic(target, payload)
                    if (transcriptSaved && t.persistenceEpoch.get() == token.persistenceEpoch) {
                        t.persistedTranscriptHash.set(token.persistenceEpoch to digest)
                        true
                    } else {
                        false
                    }
                }
            val stillValidEpoch = t.persistenceEpoch.get() == token.persistenceEpoch
            if (callIds.isNotEmpty() && stillValidEpoch) {
                val kind = if (saved) TraceKind.DeckSaved else TraceKind.DeckWriteFailed
                for (callId in callIds) taskTrace?.mark(kind, TraceRef(call = callId))
            }
            if (!stillValidEpoch) return@execute
            postMain {
                onTranscriptWriteCompleted(token, saved, callIds)
            }
        }
    }

    private fun onTranscriptWriteCompleted(
        token: TranscriptSaveToken,
        saved: Boolean,
        callIds: List<String>,
    ) {
        val current = token.tab
        if (!isSessionCurrent(token)) return
        if (!saved) {
            current.pendingCallRetryIds.addAll(callIds)
            if (token.seq >= current.transcriptSaveSeq) {
                current.transcriptDirty = true
                scheduleTranscriptRetry(token)
            }
            return
        }
        val alreadyMarked = callIds.toSet()
        for (pendingId in current.pendingCallRetryIds) {
            if (pendingId !in alreadyMarked) {
                taskTrace?.mark(TraceKind.DeckSaved, TraceRef(call = pendingId))
            }
        }
        current.pendingCallRetryIds.clear()
        if (token.seq > current.lastSavedTranscriptSeq) {
            current.lastSavedTranscriptSeq = token.seq
        }
        if (token.seq >= current.transcriptSaveSeq) {
            current.transcriptDirty = false
            current.transcriptIntegrityMismatch = false
            current.transcriptRetryAttempt = 0
            current.cancelTranscriptRetry?.invoke()
            current.cancelTranscriptRetry = null
        }
        var satisfied = false
        while (current.pendingNotifySeqs.isNotEmpty() && current.pendingNotifySeqs.first() <= token.seq) {
            current.pendingNotifySeqs.removeFirst()
            satisfied = true
        }
        if (satisfied && token.seq > current.lastNotifiedTranscriptSeq && hasUserContext(current.transcript)) {
            current.lastNotifiedTranscriptSeq = token.seq
            onTranscriptSaved?.invoke(current.bin, current.sessionId)
        }
        if (current.pendingTurnCompleted && !current.transcriptDirty && isSessionCurrent(token) && hasUserContext(current.transcript)) {
            current.pendingTurnCompleted = false
            onUserTurnCompleted?.invoke(current.bin)
        }
    }

    private fun scheduleTranscriptRetry(token: TranscriptSaveToken) {
        if (transcriptRetryDelayMs <= 0L) return
        val current = token.tab
        if (current.transcriptRetryAttempt >= MAX_TRANSCRIPT_SAVE_RETRIES) return
        val delayMs = transcriptRetryDelayMs * (1L shl current.transcriptRetryAttempt)
        current.transcriptRetryAttempt++
        current.cancelTranscriptRetry?.invoke()
        current.cancelTranscriptRetry =
            scheduleMainDelayed(delayMs) {
                current.cancelTranscriptRetry = null
                if (!isSessionCurrent(token) || !current.transcriptDirty) return@scheduleMainDelayed
                saveTranscript(current, notify = false, isRetry = true)
            }
    }

    private fun notifyUserTurnCompleted(token: TranscriptSaveToken) {
        val current = token.tab
        if (storageDir == null) {
            onUserTurnCompleted?.invoke(current.bin)
            return
        }
        files.execute {
            if (current.persistenceEpoch.get() != token.persistenceEpoch) return@execute
            postMain {
                if (!isSessionCurrent(token) || !hasUserContext(current.transcript)) return@postMain
                if (current.transcriptDirty || current.lastSavedTranscriptSeq < token.seq) {
                    current.pendingTurnCompleted = true
                    return@postMain
                }
                onUserTurnCompleted?.invoke(current.bin)
            }
        }
    }

    internal fun retryPendingTranscriptSave(bin: String = activeBin): Boolean {
        val t = tab(bin) ?: return false
        if (storageDir == null || !t.transcriptDirty) return false
        saveTranscript(t, notify = false, isRetry = true)
        return true
    }

    internal fun awaitStorageIdle() {
        runCatching { files.submit {}.get() }
    }

    private fun syncUsageTotals() {
        totalCostToday = usage.totalCostToday()
        totalTokensToday = usage.totalTokensToday()
    }

    private fun saveUsage() {
        val dir = storageDir ?: return
        val payload = usage.serializedPayload()
        val target = File(dir, "usage-daily.json")
        files.execute { writeAtomic(target, payload) }
    }

    private fun captureGuestImage(
        bin: String,
        guestPath: String,
    ) {
        val t = tab(bin) ?: return
        val expectedGen = t.generation
        val expectedTurn = t.totalTurns
        val dir = storageDir
        if (dir == null) {
            listener?.onHubImage(bin, guestPath)
            return
        }
        val source = guestFileResolver(guestPath)?.takeIf { it.isFile }
        if (source == null) {
            listener?.onHubImage(bin, guestPath)
            return
        }
        val liveReferenced = referencedImagePaths()
        files.execute {
            val imagesDir = File(dir, "images").apply { mkdirs() }
            val referenced = HashSet<String>(liveReferenced)
            collectDiskReferencedImages(dir, referenced)
            pruneUnreferencedImages(imagesDir, referenced, keepUnreferenced = 39)
            val ext = source.extension.lowercase().ifEmpty { "png" }
            val copy = File(imagesDir, "${System.nanoTime()}.$ext")
            val ok = runCatching { source.copyTo(copy, overwrite = true) }.isSuccess
            if (ok) {
                DeckImageCache.recordFileDimensions(copy)
                postMain {
                    val current = tab(bin)
                    if (current != null && current.generation == expectedGen && current.totalTurns == expectedTurn) {
                        appendImage(bin, copy.path, guestPath)
                    } else {
                        files.execute { copy.delete() }
                    }
                }
            }
        }
    }

    private fun referencedImagePaths(): Set<String> {
        val out = HashSet<String>()
        for (tab in tabs) {
            for (entry in tab.transcript) {
                if (entry.who == "image" || entry.who == "you-image") {
                    val path = entry.text.substringBefore('|').trim()
                    if (path.isNotEmpty()) out += canonicalImageKey(path)
                }
            }
        }
        return out
    }

    private fun collectDiskReferencedImages(
        dir: File,
        out: MutableSet<String>,
    ) {
        val transcriptFiles = dir.listFiles { f -> f.isFile && f.name.startsWith("transcript-") && f.name.endsWith(".json") } ?: return
        for (file in transcriptFiles) {
            val raw = runCatching { file.readText() }.getOrNull() ?: continue
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: continue
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val who = obj.optString("who")
                if (who == "image" || who == "you-image") {
                    val path = obj.optString("text").substringBefore('|').trim()
                    if (path.isNotEmpty()) out += canonicalImageKey(path)
                }
            }
        }
    }

    private fun pruneUnreferencedImages(
        imagesDir: File,
        referenced: Set<String>,
        keepUnreferenced: Int,
    ) {
        val unreferenced =
            imagesDir
                .listFiles()
                ?.filter { it.isFile && canonicalImageKey(it.path) !in referenced }
                ?.sortedBy { it.name }
                ?: return
        unreferenced.dropLast(keepUnreferenced).forEach { it.delete() }
    }

    private fun canonicalImageKey(path: String): String {
        val clean = path.removePrefix("file://").trim()
        return runCatching { File(clean).canonicalPath }.getOrDefault(clean)
    }

    private fun loadApprovalMode(): ApprovalMode {
        val dir = storageDir ?: return ApprovalMode.Auto
        val saved = runCatching { File(dir, "approval-mode.txt").readText().trim() }.getOrNull()
        return ApprovalMode.fromId(saved)
    }

    private fun saveApprovalMode(mode: ApprovalMode) {
        val dir = storageDir ?: return
        val target = File(dir, "approval-mode.txt")
        files.execute { writeAtomic(target, mode.id) }
    }

    private fun saveEffortPreference(t: AgentTab) {
        val dir = storageDir ?: return
        val target = File(dir, "effort-${t.bin}.txt")
        val value = t.preferredEffort ?: "auto"
        files.execute { writeAtomic(target, value) }
    }

    private fun saveSession(
        t: AgentTab,
        busy: Boolean,
    ) {
        val dir = storageDir ?: return
        if (tab(t.bin) !== t) return
        val sessionMeta = captureSessionMeta(t, busy = busy) ?: return
        val expectedEpoch = t.persistenceEpoch.get()
        val target = File(dir, "session-${t.bin}.json")
        files.execute {
            if (t.persistenceEpoch.get() != expectedEpoch) return@execute
            val pairedHash = t.persistedTranscriptHash.get()?.takeIf { it.first == expectedEpoch }?.second
            val payload = sessionMeta.encode(System.currentTimeMillis(), pairedHash)
            writeAtomic(target, payload)
        }
    }

    private fun deleteSessionFile(t: AgentTab) {
        val dir = storageDir ?: return
        if (tab(t.bin) !== t) return
        val expectedEpoch = t.persistenceEpoch.get()
        val target = File(dir, "session-${t.bin}.json")
        files.execute {
            if (t.persistenceEpoch.get() != expectedEpoch) return@execute
            if (target.isFile) runCatching { target.delete() }
        }
    }

    private fun writeAtomic(
        file: File,
        text: String,
    ): Boolean {
        val tmp = File(file.path + ".tmp")
        return runCatching {
            val parent = file.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) return false
            val bytes = text.toByteArray(Charsets.UTF_8)
            tmp.outputStream().use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            val renamed = tmp.renameTo(file)
            if (!renamed) runCatching { tmp.delete() }
            renamed
        }.getOrElse {
            runCatching { tmp.delete() }
            false
        }
    }

    companion object {
        private const val TAG = "agent-hub"
        private const val QUOTA_REFRESH_MIN_MS = 45_000L
        private const val QUOTA_RETRY_MIN_MS = 5_000L
        private const val CODEX_TAIL_BYTES = 65_536L
        internal const val STREAM_COALESCE_WINDOW_MS = 33L
        internal const val TRANSCRIPT_RETRY_BASE_MS = 500L
        private const val MAX_TRANSCRIPT_SAVE_RETRIES = 3
        internal val FOLLOW_KEY_REGEX = Regex("[a-f0-9-]{32,36}")
        internal val SHA256_REGEX = Regex("[a-fA-F0-9]{64}")
        val PREFERRED_BINS = listOf("agy", "codex", "opencode", "claude")

        internal fun verifyTranscriptPair(
            session: JSONObject?,
            transcriptRaw: String?,
        ): TranscriptPairStatus {
            if (session == null || !session.has("transcriptSha256") || session.isNull("transcriptSha256")) {
                return TranscriptPairStatus.Legacy
            }
            val rawSaved = session.optString("transcriptSha256").trim()
            if (rawSaved.isEmpty()) return TranscriptPairStatus.Legacy
            if (!rawSaved.matches(SHA256_REGEX)) return TranscriptPairStatus.Mismatch
            if (transcriptRaw == null) return TranscriptPairStatus.Mismatch
            val actual = dev.omalauncher.assistant.AssistantHashing.sha256Hex(transcriptRaw)
            if (actual.equals(rawSaved, ignoreCase = true)) return TranscriptPairStatus.Matched
            val pending = session.optString("pendingTranscriptSha256").trim()
            if (pending.matches(SHA256_REGEX) && actual.equals(pending, ignoreCase = true)) {
                return TranscriptPairStatus.SameSessionPending
            }
            if (hasMatchingNonEmptyPrefix(transcriptRaw, rawSaved)) {
                return TranscriptPairStatus.SameSessionPending
            }
            return TranscriptPairStatus.Mismatch
        }

        private fun hasMatchingNonEmptyPrefix(
            transcriptRaw: String,
            expectedSha256: String,
        ): Boolean {
            val trimmed = transcriptRaw.trim()
            if (trimmed.length < 2 || trimmed.first() != '[' || trimmed.last() != ']') return false
            var inString = false
            var escape = false
            var depth = 0
            for (i in 1 until trimmed.lastIndex) {
                val c = trimmed[i]
                if (inString) {
                    if (escape) {
                        escape = false
                    } else if (c == '\\') {
                        escape = true
                    } else if (c == '"') {
                        inString = false
                    }
                    continue
                }
                when (c) {
                    '"' -> inString = true
                    '{', '[' -> depth++
                    '}', ']' -> {
                        depth--
                        if (depth < 0) return false
                    }
                    ',' -> if (depth == 0) {
                        val prefix = trimmed.substring(0, i).trimEnd() + "]"
                        if (dev.omalauncher.assistant.AssistantHashing.sha256Hex(prefix).equals(expectedSha256, ignoreCase = true)) {
                            return true
                        }
                    }
                }
            }
            return false
        }

        fun protoFor(bin: String): String =
            when (bin) {
                "claude" -> "STREAM"
                "codex" -> "APP-SRV"
                "pi" -> "RPC"
                else -> "ACP"
            }

        fun specsFor(installed: List<Agent>): List<AgentTabSpec> {
            val linked = installed.filter { it.bin in VOICE_LINKS }
            val ordered =
                PREFERRED_BINS.mapNotNull { b -> linked.firstOrNull { it.bin == b } } +
                    linked.filter { it.bin !in PREFERRED_BINS }
            val source =
                if (ordered.isNotEmpty()) {
                    ordered
                } else {
                    PREFERRED_BINS.mapNotNull { b -> AGENTS.firstOrNull { it.bin == b } }
                }
            return source.map { a ->
                AgentTabSpec(
                    bin = a.bin,
                    label = a.bin,
                    proto = protoFor(a.bin),
                    cwd = effectiveCwd(a.bin),
                )
            }
        }

        fun create(
            context: Context,
            proot: Proot,
            agents: AgentStore,
            proxyBridge: ProxyBridge? = null,
            deviceControlAvailable: Boolean = false,
            onCancelDeviceControl: () -> Unit = {},
            onUserPromptStarted: () -> Unit = {},
            mascotNameProvider: () -> String? = { null },
            sharedFacts: () -> String = { "" },
            canLaunch: () -> Boolean = { true },
        ): AgentHub {
            val main = Handler(Looper.getMainLooper())
            val factory = AgentConnectionFactory(proot, main = main, deviceControlAvailable = deviceControlAvailable, sharedFacts = sharedFacts)
            val storage = File(context.filesDir, "voice")

            return AgentHub(
                initialSpecs = specsFor(agents.installed),
                launcher = { spec, resume, onEvents ->
                    val user = WidgetEngine.userPromptText(proot.home)
                    val prompt = if (spec.call == null) composeVoicePrompt(VOICE_PROMPT, user, mascotNameProvider()) +
                        spec.followKey?.let { "\n\n" + dev.omalauncher.assistant.preferencesGuide(it) }.orEmpty()
                    else composeVoicePrompt(CALL_WORK_RULES, user)
                    factory.open(
                        bin = spec.bin,
                        prompt = prompt,
                        resume = resume,
                        effort = spec.effort,
                        promptChanged = spec.promptChanged,
                        call = spec.call,
                        onEvents = onEvents,
                    )
                },
                branchReader = { cwd ->
                    proot.guestFile(cwd)?.let(::readGitBranch)
                },
                postMain = { block ->
                    if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
                },
                storageDir = storage,
                stepFormatter = { act -> VoiceSession.formatStep(context, act) },
                quotaReader = { bin, modelHint, sessionId ->
                    readGuestQuota(proot, bin, modelHint, sessionId)
                },
                promptHashProvider = {
                    promptDigest(composeVoicePrompt(VOICE_PROMPT, WidgetEngine.userPromptText(proot.home), mascotNameProvider()) +
                        dev.omalauncher.assistant.preferencesGuide("current"))
                },
                guestFileResolver = { path -> proot.guestFile(path) },
                canLaunch = canLaunch,
                proxyFastReady = { bin -> proxyBridge?.isReadyOrNotRequired(bin) ?: true },
                awaitProxyReady = { bin -> proxyBridge?.awaitReadyForBin(bin) ?: ProxyReadiness.NotRequired },
                textCoalesceMs = STREAM_COALESCE_WINDOW_MS,
                scheduleMainDelayed = { delayMs, action ->
                    val runnable = Runnable(action)
                    main.postDelayed(runnable, delayMs)
                    val cancel: () -> Unit = { main.removeCallbacks(runnable) }
                    cancel
                },
                deviceControlAvailable = deviceControlAvailable,
                onCancelDeviceControl = onCancelDeviceControl,
                onUserPromptStarted = onUserPromptStarted,
                transcriptRetryDelayMs = TRANSCRIPT_RETRY_BASE_MS,
            )
        }

        private fun readGuestQuota(
            proot: Proot,
            bin: String,
            modelHint: String?,
            sessionId: String?,
        ): LinkEvent.Telemetry? =
            when (bin) {
                "codex" -> readCodexDiskTelemetry(File(proot.home, ".codex"), sessionId)
                "agy" -> readAgyTelemetry(proot, modelHint)
                else -> null
            }

        private fun readCodexDiskTelemetry(
            codexDir: File,
            sessionId: String?,
        ): LinkEvent.Telemetry? {
            if (!codexDir.isDirectory) return null
            val cfgFile = File(codexDir, "config.toml")
            val (cfgModel, cfgEffort) =
                if (cfgFile.isFile) {
                    AgentUsageTracker.parseCodexConfigToml(runCatching { cfgFile.readText() }.getOrDefault(""))
                } else {
                    null to null
                }
            val indexFile = File(codexDir, "session_index.jsonl")
            val title =
                if (indexFile.isFile) {
                    AgentUsageTracker.parseCodexSessionTitle(readTailLines(indexFile, 32_768L), sessionId)
                } else {
                    null
                }
            val latestSession = findLatestCodexSession(File(codexDir, "sessions"))
            val tail = latestSession?.let { AgentUsageTracker.parseCodexSessionTail(readTailLines(it, CODEX_TAIL_BYTES)) }
            val model = tail?.model ?: cfgModel
            val effort = tail?.effort ?: cfgEffort
            if (tail == null && model == null && effort == null && title == null) return null
            return (tail ?: LinkEvent.Telemetry()).copy(
                model = model,
                effort = effort,
                sessionTitle = tail?.sessionTitle ?: title,
            )
        }

        private fun readAgyTelemetry(
            proot: Proot,
            modelHint: String?,
        ): LinkEvent.Telemetry? {
            val settingsFile = File(proot.home, ".gemini/antigravity-cli/settings.json")
            val (cfgModel, cfgEffort) =
                if (settingsFile.isFile) {
                    AgentUsageTracker.parseAgySettingsJson(runCatching { settingsFile.readText() }.getOrDefault(""))
                } else {
                    null to null
                }
            var usageJson = runGuestCommand(proot, "agy usage --json", timeoutSec = 15L)
            var parsed = usageJson?.let { AgentUsageTracker.parseAgyUsageJson(it, modelHint ?: cfgModel) }
            if (parsed == null) {
                runCatching { Thread.sleep(3_500L) }
                usageJson = runGuestCommand(proot, "agy usage --json", timeoutSec = 15L)
                parsed = usageJson?.let { AgentUsageTracker.parseAgyUsageJson(it, modelHint ?: cfgModel) }
            }
            if (parsed == null && cfgModel == null && cfgEffort == null) return null
            return (parsed ?: LinkEvent.Telemetry()).copy(
                model = parsed?.model ?: cfgModel,
                effort = parsed?.effort ?: cfgEffort,
            )
        }

        private fun runGuestCommand(
            proot: Proot,
            command: String,
            timeoutSec: Long,
        ): String? {
            val proc =
                runCatching { proot.process(command).start() }
                    .getOrNull() ?: return null
            return try {
                val out = StringBuilder()
                val reader =
                    Thread({
                        runCatching {
                            proc.inputStream.bufferedReader().forEachLine { line ->
                                if (out.length < 262_144) out.append(line).append('\n')
                            }
                        }
                    }, "agent-quota-read").apply {
                        isDaemon = true
                        start()
                    }
                val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
                if (!finished) {
                    killTree(proc)
                    return null
                }
                reader.join(1_000L)
                out.toString().takeIf { it.isNotBlank() }
            } catch (_: Throwable) {
                killTree(proc)
                null
            }
        }

        private fun findLatestCodexSession(sessionsDir: File): File? {
            if (!sessionsDir.isDirectory) return null
            var best: File? = null
            var bestTime = Long.MIN_VALUE
            fun scan(dir: File, depth: Int) {
                val children = dir.listFiles() ?: return
                if (depth >= 3) {
                    for (f in children) {
                        if (f.isFile && f.name.endsWith(".jsonl")) {
                            val m = f.lastModified()
                            if (m > bestTime) {
                                bestTime = m
                                best = f
                            }
                        }
                    }
                    return
                }
                val dirs = children.filter { it.isDirectory }.sortedByDescending { it.name }
                for (sub in dirs.take(3)) {
                    scan(sub, depth + 1)
                    if (best != null && depth == 0) return
                }
            }
            scan(sessionsDir, 0)
            return best
        }

        private fun readTailLines(
            file: File,
            maxBytes: Long,
        ): List<String> =
            runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val len = raf.length()
                    val start = (len - maxBytes).coerceAtLeast(0L)
                    raf.seek(start)
                    val buf = ByteArray((len - start).toInt())
                    raf.readFully(buf)
                    val text = String(buf, Charsets.UTF_8)
                    val lines = text.lines()
                    if (start > 0L && lines.size > 1) lines.drop(1) else lines
                }
            }.getOrDefault(emptyList())
    }
}
