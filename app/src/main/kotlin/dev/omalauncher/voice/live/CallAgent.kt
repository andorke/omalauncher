package dev.omalauncher.voice.live

import dev.omalauncher.assistant.TraceKind
import dev.omalauncher.assistant.TraceRef

import android.content.Context
import dev.omalauncher.Runtime
import dev.omalauncher.assistant.RunBudget
import dev.omalauncher.assistant.TaskRunStatus
import dev.omalauncher.assistant.TaskStatus
import dev.omalauncher.linux.ProxyReadiness
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.CallAgentConfig
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Files

internal interface CallHost {
    val hub: AgentHub
    val loaded: Boolean
    val openingTab get() = hub.activeTab
    val connected: Boolean
    fun sync()
    fun unavailable(bin: String?): String?
    suspend fun prepare(bin: String): Boolean
}

private class LinuxCallHost(private val runtime: Runtime) : CallHost {
    override val hub get() = runtime.agentHub
    override val loaded get() = runtime.agents.loaded
    override val openingTab get() = if (loaded) hub.activeTab else hub.explicitlySelectedTab
    override val connected get() = runtime.linuxRunning
    override fun sync() = hub.syncInstalled(runtime.voice.voiceAgents)
    override fun unavailable(bin: String?) = when {
        runtime.linuxStopped -> "linux_stopped"
        !runtime.bootstrap.rootfsReady -> "linux_not_installed"
        bin !in setOf("agy", "codex") || runtime.voice.voiceAgents.none { it.bin == bin } -> "no_originating_agent"
        else -> null
    }
    override suspend fun prepare(bin: String): Boolean {
        if (!runtime.awaitLinuxReady()) return false
        val proxy = withTimeoutOrNull(12_000L) { runtime.proxyBridge.awaitReadyForBin(bin) }
        return proxy != null && proxy !is ProxyReadiness.Unavailable
    }
}

internal class CallAgent(
    private val context: Context,
    private val runtime: Runtime,
    val host: CallHost = LinuxCallHost(runtime),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cleanup = scope.launch(Dispatchers.IO) {
        context.cacheDir.listFiles().orEmpty().filter { it.name.matches(Regex("petr-agent-[0-9]+")) }
            .forEach(CallAgentConfig::removeScratch)
    }
    private val active = androidx.compose.runtime.mutableStateMapOf<String, CallWork>()
    private val slots = CallSlots()
    val full get() = active.size >= 10

    suspend fun lookupContext(request: CallAction): String = withContext(Dispatchers.IO) {
        runtime.assistantTasks.tasksBridge.contextPage(request.query, request.page)
    }

    fun history(tab: dev.omalauncher.voice.AgentTab) = CallHistory(runtime.assistantTasks.uiState, tab, active::get)

    fun read(
        tab: dev.omalauncher.voice.AgentTab,
        request: CallAction?,
        excludeActive: Set<String> = emptySet(),
    ): String {
        if (request?.value == "tasks") return history(tab).page(request.query, request.page).toString()
        val data = readCallDeck(tab, request)
        if (request != null) return data
        val activePrior = history(tab).activeReferences(limit = 6, exclude = excludeActive)
        return if (activePrior.length() == 0) data
        else org.json.JSONObject(data).put("active_prior_tasks", activePrior).toString()
    }

    fun activeWork(id: String) = active[id]?.takeUnless { it.ended }

    fun queued(id: String) = active[id]?.queued == true

    fun activity(id: String): Int = active[id]?.let { callActivity(null, it.step, true, 0) } ?: 0

    fun stop(id: String) {
        active[id]?.control("cancel")
    }

    inner class Session(
        private val origin: CallOrigin,
        private val shareDeck: Boolean,
        private val owner: Long,
        private val keepLockedAccess: Boolean = false,
    ) {
        private val bin = origin.tab.bin
        private val hub = host.hub
        private val coordinator = runtime.assistantTasks
        private val primary = Worker()
        private val extra = lazy { Worker() }
        private var stopped = false
        private var outstanding = 0

        private fun valid() = host.unavailable(bin) == null && runtime.liveStore.revision == owner &&
            context.callAudioAllowed() && (keepLockedAccess || context.voiceUnlocked()) &&
            runtime.digitalAssistant.state.value.prefs.voiceCall &&
            origin.canDelegate(hub)

        fun close() {
            stopped = true
            if (outstanding == 0) {
                primary.close()
                if (extra.isInitialized()) extra.value.close()
            }
        }

        fun start(
            task: String,
            question: (CallQuestion) -> Unit,
            complete: (CallOutcome) -> Unit,
            id: String,
            readAloud: Boolean = false,
            attempt: dev.omalauncher.assistant.CallAttempt? = null,
        ): CallWork? {
            if (stopped || full || id in active || !valid()) return null
            val budget = RunBudget(maxDurationMs = 30 * 60_000L, maxOperations = CallSequence.MAX_OPERATIONS)
            var claimed = coordinator.beginCallTask(id, task, bin, budget, attempt) ?: return null
            var connected = false
            fun accepted() = valid() && (!connected || host.connected) &&
                coordinator.uiState.runs.any { it == claimed && it.isActive }
            val work = CallWork(id = id, task = task, valid = ::accepted, question = question, complete = complete)
            work.attempt = attempt
            work.prepareDelivery(readAloud)
            work.progress = { kind ->
                runtime.taskTrace.mark(kind, TraceRef(task = id, run = claimed.runId, version = claimed.taskRevision, owner = claimed.ownerGeneration))
            }
            work.isolatedTools = true
            work.queued = active.size >= CallSlots.PARALLELISM
            if (work.queued) work.progress?.invoke(TraceKind.WaitingSlot)
            outstanding++
            active[work.id] = work
            work.onRevision = { goal ->
                coordinator.updateCallTask(claimed, goal, TaskStatus.Waiting, work.operations)
                    ?.also { claimed = it } != null
            }
            work.onDecisions = { decisions ->
                if (!accepted()) false else coordinator.updateCallTask(
                    claimed, work.goal, TaskStatus.Waiting, work.operations, decisions = decisions,
                )?.also { claimed = it } != null
            }
            work.onFinish = { report ->
                val run = claimed
                val (state, result) = when (report.state) {
                    CallState.Cancelled -> TaskStatus.Cancelled to TaskRunStatus.CANCELLED
                    CallState.Finished -> TaskStatus.Completed to
                        if (report.finding == null && report.content == null) TaskRunStatus.PARTIAL else TaskRunStatus.SUCCEEDED
                    CallState.Submitted -> TaskStatus.Blocked to TaskRunStatus.PARTIAL
                    CallState.Partial -> TaskStatus.Blocked to TaskRunStatus.PARTIAL
                    CallState.Unconfirmed -> TaskStatus.Blocked to TaskRunStatus.INTERRUPTED
                    CallState.Failed -> TaskStatus.Blocked to TaskRunStatus.FAILED
                }
                val text = when (result) {
                    TaskRunStatus.SUCCEEDED -> report.receipt(context)
                    TaskRunStatus.PARTIAL -> report.receipt(context)
                    else -> null
                }
                val blocker = if (state == TaskStatus.Blocked && text == null) report.receipt(context) else null
                if (report.state == CallState.Finished && report.finding.isNullOrBlank() && report.content == null)
                    work.progress?.invoke(TraceKind.Empty)
                else if (text != null) work.progress?.invoke(TraceKind.Returned)
                runCatching { coordinator.updateCallTask(run, work.goal, state, work.operations, text, result, blocker,
                    basis = work.completionBasis(report), material = report.content?.material
                        ?: work.returnedText?.material?.takeIf { report.state == CallState.Partial && report.reason == "missing_text" }) }
                    .onFailure { work.progress?.invoke(TraceKind.WriteFailed) }.getOrNull() != null
            }
            val job = scope.launch {
                try {
                    yield()
                    withTimeout(budget.maxDurationMs) {
                        slots.execute(work) {
                            work.progress?.invoke(TraceKind.Slot)
                            if (!accepted()) return@execute
                            val worker = if (primary.occupied) extra.value else primary
                            worker.run(work, ::accepted, { connected = true }) { state ->
                                coordinator.updateCallTask(claimed, work.goal, state, work.operations)
                                    ?.also { claimed = it } != null
                            }
                        }
                    }
                } catch (_: TimeoutCancellationException) {
                    work.cancel("task_timeout")
                } catch (_: Exception) {
                    work.cancel("agent_unavailable")
                } finally {
                    work.cancel()
                    outstanding--
                    if (stopped) close()
                    active.remove(work.id)
                }
            }
            work.onStop = { job.cancel() }
            return work
        }

        private inner class Worker {
            private val turn = Mutex()
            private var closed = false
            private val retired get() = closed && !occupied
            private var assigned: CallWork? = null
            val occupied get() = assigned != null
            private var channel: CallChannel? = null
            private var config: CallAgentConfig? = null
            private val idle = CallInbox(null, runtime.phoneBridge::callPhone, runtime.deviceControl, shareDeck)
            @Volatile private var inbox = idle
            private val warmup = scope.launch {
                turn.withLock {
                    if (valid()) runCatching { connect() }.onFailure { channel?.close() }
                }
            }

            fun close() {
                closed = true
                if (!occupied) {
                    warmup.cancel()
                    channel?.close()
                }
            }

            private suspend fun connect(): CallChannel? {
                cleanup.join()
                if (retired || !valid() || !host.prepare(bin)) return null
                if (retired || !valid()) return null
                val scratch = Files.createTempDirectory(context.cacheDir.toPath(), "petr-agent-").toFile()
                val directory = java.io.File(scratch, "phone")
                val prepared = CallAgentConfig(bin, origin.cwd, scratch, directory, runtime.deviceControl.available, shareDeck)
                val listener = try {
                    runtime.phoneBridge.callInbox(directory) { inbox }
                } catch (e: Exception) {
                    prepared.clear()
                    throw e
                }
                val connection = CallChannel { listener.stopWatching() }
                channel = connection
                config = prepared
                val handle = runCatching {
                    hub.openCallAgent(origin, prepared) { events ->
                        if (!valid()) connection.close()
                        else runCatching { connection.receive(events) }.onFailure { connection.close() }
                    }
                }.getOrNull()
                if (handle == null) prepared.clear()
                connection.connect(handle)
                return connection
            }

            private suspend fun acquire(work: CallWork, accepted: () -> Boolean): CallChannel? {
                val previous = channel?.takeUnless { it.closed }
                work.progress?.invoke(if (previous?.used == true) TraceKind.Reused else TraceKind.Preparing)
                val starting = previous ?: connect() ?: return null
                return starting.awaitStartup {
                    if (work.ended || !accepted()) return@awaitStartup null
                    work.progress?.invoke(TraceKind.Preparing)
                    connect()
                }
            }

            private fun tools(work: CallWork): CallTools {
                val lookup: (suspend (CallAction) -> String)? = if (!shareDeck) null else { request ->
                    val unavailable = """{"status":"unavailable"}"""
                    if (!work.available()) unavailable
                    else if (request.value == "skills") {
                        val page = withContext(Dispatchers.IO) {
                            runCatching { CallAgentConfig.skillPage(runtime.proot.home, bin, request.query, request.page) }
                                .getOrDefault(unavailable)
                        }
                        if (work.available()) page else unavailable
                    } else if (request.value == "context") {
                        val page = lookupContext(request)
                        if (work.available()) page else unavailable
                    } else if (request.value == "owner") {
                        val rules = lookupOwner(runtime.proot.home, shareDeck, request)
                        if (work.available()) rules else unavailable
                    } else read(origin.tab, request)
                }
                return CallTools(work, runtime.deviceControl, runtime.phoneBridge::callPhone, runtime.phoneBridge::executeCommand, lookup)
            }

            private fun references(goal: String): Pair<String, String> {
                val home = runtime.proot.home
                val selected = runCatching { CallAgentConfig.selectedSkill(home, bin, goal) }.getOrDefault("")
                val catalog = if (!shareDeck) "" else runCatching {
                    CallAgentConfig.skillPage(home, bin, null, 0)
                }.getOrDefault("")
                return selected to catalog
            }

            suspend fun run(
                work: CallWork,
                accepted: () -> Boolean,
                onConnected: () -> Unit,
                update: (TaskStatus) -> Boolean,
            ) {
                check(!occupied)
                assigned = work
                try {
                    turn.withLock {
                        if (work.ended || !accepted()) return@withLock
                        val tools = tools(work)
                        try {
                            val initial = work.version
                            val goal = work.goal
                            val (prepared, loaded) = coroutineScope {
                                val loading = async(Dispatchers.IO) { references(goal) }
                                acquire(work, accepted) to loading.await()
                            }
                            val link = prepared ?: return@withLock work.cancel("agent_unavailable")
                            onConnected()
                            work.progress?.invoke(TraceKind.Ready)
                            if (work.ended || !accepted() || link.closed) return@withLock
                            val params = requireNotNull(config)
                            do {
                                val current = work.goal
                                val version = work.version
                                val (skill, catalog) = if (version == initial) loaded
                                    else withContext(Dispatchers.IO) { references(current) }
                                if (work.ended || !accepted() || link.closed) return@withLock
                                params.skill = skill
                                params.catalog = catalog
                            } while (version != work.version)
                            val revision = work.version
                            val observe = work.observe
                            if (observe != null && revision == 0) {
                                val observation = withTimeoutOrNull(2600) { observe() }
                                if (work.ended || !accepted() || link.closed) return@withLock
                                if (work.version == revision && work.observe != null) {
                                    withContext(Dispatchers.IO) { params.setScreen(observation) }
                                    if (work.ended || !accepted() || link.closed) return@withLock
                                    if (work.version != revision || work.observe !== observe || !context.voiceUnlocked() ||
                                        !runtime.digitalAssistant.state.value.prefs.attachScreenContext
                                    ) params.clearScreen()
                                    else if (observation?.jpeg != null || !observation?.text.isNullOrBlank()) work.receivedScreen(revision)
                                }
                                work.observe = null
                            }
                            params.deck = if (shareDeck) {
                                callTaskContext(origin.tab, history(origin.tab).activeReferences(limit = 6, exclude = setOf(work.id)))
                            } else ""
                            inbox = CallInbox(tools, runtime.phoneBridge::callPhone, runtime.deviceControl, shareDeck)
                            params.delivery = { work.transfer }
                            work.onPause = tools::pause
                            link.assign(work)
                            var state = TaskStatus.Waiting
                            while (!work.ended && accepted()) {
                                work.expireReport()
                                if (work.ended) break
                                val next = when {
                                    work.paused -> TaskStatus.Paused
                                    work.waiting -> TaskStatus.NeedsInput
                                    else -> TaskStatus.Waiting
                                }
                                if (next != state) {
                                    if (!update(next)) return@withLock
                                    state = next
                                }
                                work.awaitChange()
                            }
                        } finally {
                            inbox = idle
                            config?.apply { clearScreen(); skill = ""; catalog = ""; deck = ""; delivery = null }
                            if (!work.ended) channel?.close()
                            withContext(NonCancellable) { runCatching { tools.close() } }
                        }
                    }
                } finally {
                    assigned = null
                }
            }
        }
    }
}
