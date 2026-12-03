package dev.omalauncher.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import dev.omalauncher.ui.home.GooseState
import dev.omalauncher.widgets.WidgetEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class AgentTabSpec(
    val bin: String,
    val label: String,
    val proto: String,
    val cwd: String,
)

interface AgentSessionHandle {
    fun sendPrompt(text: String)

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

    var lastAct by mutableStateOf<Act?>(null)
        internal set

    var statusDetail by mutableStateOf("")
        internal set

    var gitBranch by mutableStateOf<String?>(null)
        internal set

    var model by mutableStateOf<String?>(null)
        internal set

    var contextPercent by mutableStateOf<Int?>(null)
        internal set

    var turns by mutableIntStateOf(0)
        internal set

    var totalTurns by mutableIntStateOf(0)
        internal set

    val transcript = mutableStateListOf<VoiceSession.Entry>()

    val chat = AgentChatProjection()

    val steps = mutableStateListOf<String>()

    var reply by mutableStateOf("")
        internal set

    val approvals = mutableStateListOf<VoiceSession.Approval>()

    var notice by mutableStateOf<String?>(null)
        internal set

    var sessionId: String? = null
        internal set

    internal val always = HashSet<String>()
    internal var speakReplies: Boolean = false
    internal var afterTool: Boolean = false
    internal var keptEarly: Boolean = false
    internal var handle: AgentSessionHandle? = null
    internal var generation: Long = 0L

    val busy get() = turns > 0
}

class AgentHub(
    initialSpecs: List<AgentTabSpec>,
    private val launcher: (spec: AgentTabSpec, resume: String?, onEvents: (List<LinkEvent>) -> Unit) -> AgentSessionHandle?,
    private val branchReader: (cwd: String) -> String? = { null },
    private val postMain: (() -> Unit) -> Unit = { it() },
    private val storageDir: File? = null,
    private val stepFormatter: (Act) -> String = { act -> if (act.what.isEmpty()) act.verb.name else "${act.verb.name.lowercase()} ${act.what}" },
) {
    private val files: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "agent-hub-files").apply { isDaemon = true } }
    private val initialTabs = initialSpecs.map { spec -> AgentTab(spec.bin, spec.label, spec.proto, spec.cwd) }

    var tabs by mutableStateOf<List<AgentTab>>(initialTabs)
        private set

    var activeBin by mutableStateOf(initialTabs.firstOrNull()?.bin.orEmpty())
        private set

    var approveAll by mutableStateOf(false)

    var listener: AgentHubListener? = null

    val activeTab: AgentTab?
        get() = tabs.firstOrNull { it.bin == activeBin } ?: tabs.firstOrNull()

    fun tab(bin: String?): AgentTab? = bin?.let { b -> tabs.firstOrNull { it.bin == b } }

    fun syncInstalled(installed: List<Agent>) {
        val specs = specsFor(installed)
        val byBin = tabs.associateBy { it.bin }
        val next =
            specs.map { spec ->
                byBin[spec.bin] ?: AgentTab(spec.bin, spec.label, spec.proto, spec.cwd).also(::loadPersisted)
            }
        val keepBins = specs.mapTo(HashSet()) { it.bin }
        for (old in tabs) {
            if (old.bin !in keepBins) closeTab(old)
        }
        if (tabs.map { it.bin } != next.map { it.bin }) {
            tabs = next
        }
        if (activeBin.isEmpty() || tabs.none { it.bin == activeBin }) {
            activeBin = tabs.firstOrNull()?.bin.orEmpty()
        }
    }

    fun selectTab(bin: String) {
        val target = tabs.firstOrNull { it.bin == bin } ?: return
        activeBin = target.bin
        refreshBranch(target)
    }

    fun ensureStarted(bin: String = activeBin): AgentTab? {
        val t = tab(bin) ?: return null
        if (t.handle != null) return t
        loadPersistedIfEmpty(t)
        refreshBranch(t)
        t.phase = VoiceSession.Phase.Starting
        t.gooseState = GooseState.Starting
        t.notice = null
        val gen = ++t.generation
        val spec = AgentTabSpec(t.bin, t.label, t.proto, t.cwd)
        val created =
            launcher(spec, t.sessionId) { evs ->
                postMain {
                    if (t.generation == gen) handleEvents(t, evs)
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
    ): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val t = ensureStarted(bin) ?: return false
        val h = t.handle ?: return false
        refreshBranch(t)
        t.speakReplies = speakReplies
        t.notice = null
        if (t.reply.isNotBlank()) {
            t.transcript += VoiceSession.Entry("agent", t.reply.trim())
            t.reply = ""
            if (t.turns > 0) t.keptEarly = true
        }
        if (t.turns == 0) t.steps.clear()
        t.turns++
        t.totalTurns++
        for (entry in extraEntries) t.transcript += entry
        val shown = (displayText ?: trimmed).trim()
        if (shown.isNotEmpty()) t.transcript += VoiceSession.Entry("you", shown)
        val imgs = extraEntries.filter { it.who == "you-image" }.map { it.text.substringBefore('|') }
        t.chat.onUserPrompt(shown, imgs)
        saveTranscript(t)
        saveSession(t, busy = true)
        t.phase = VoiceSession.Phase.Thinking
        t.gooseState = GooseState.Thinking
        t.statusDetail = shown.take(64)
        h.sendPrompt(trimmed)
        return true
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
        if (t.reply.isNotBlank()) {
            flushReply(t)
            t.keptEarly = true
        }
        t.approvals.remove(a)
        if (always && a.key.isNotEmpty()) t.always += a.key
        val what = if (a.act.verb == Act.Verb.Run) a.act.what else a.label
        t.transcript += VoiceSession.Entry("note", (if (allow) "✓ " else "✗ ") + what)
        t.chat.onApprovalResolved(id, allow, instead)
        saveTranscript(t)
        val took = t.handle?.sendAnswer(id, allow, always, instead) ?: true
        if (!took && instead != null) {
            t.turns++
            t.handle?.sendPrompt(instead)
        }
        for (other in t.approvals.toList()) {
            if (other.choices == null && (approveAll || Steps.covered(other.key, t.always))) {
                approve(other.id, allow = true, always = false, bin = t.bin)
            }
        }
        settle(t)
        t.approvals.firstOrNull()?.let { next -> listener?.onHubApproval(t.bin, next, t.speakReplies) }
    }

    fun answerQuestion(
        id: String,
        answer: String?,
        bin: String = activeBin,
    ) {
        val t = tab(bin) ?: return
        val a = t.approvals.firstOrNull { it.id == id } ?: return
        if (t.reply.isNotBlank()) {
            flushReply(t)
            t.keptEarly = true
        }
        t.approvals.remove(a)
        if (answer != null) {
            t.transcript += VoiceSession.Entry("you", answer)
            saveTranscript(t)
        }
        t.chat.onQuestionResolved(id, answer)
        t.handle?.sendQuestionAnswer(id, answer)
        settle(t)
        t.approvals.firstOrNull()?.let { next -> listener?.onHubApproval(t.bin, next, t.speakReplies) }
    }

    fun cancel(bin: String = activeBin) {
        val t = tab(bin) ?: return
        for (a in t.approvals.toList()) {
            if (a.choices != null) answerQuestion(a.id, null, bin = t.bin) else approve(a.id, allow = false, bin = t.bin)
        }
        if (t.turns > 0) t.handle?.sendCancel()
        t.turns = 0
        flushReply(t)
        t.chat.onDone(error = null, cancelled = true)
        t.phase = if (t.handle != null) VoiceSession.Phase.Idle else VoiceSession.Phase.Off
        t.gooseState = if (t.handle != null) GooseState.Cancelled else GooseState.Off
        saveSession(t, busy = false)
    }

    fun newSession(bin: String = activeBin) {
        val t = tab(bin) ?: return
        closeTab(t)
        t.transcript.clear()
        t.chat.reset()
        t.steps.clear()
        t.approvals.clear()
        t.reply = ""
        t.notice = null
        t.sessionId = null
        t.turns = 0
        t.totalTurns = 0
        t.lastAct = null
        t.statusDetail = ""
        t.always.clear()
        saveTranscript(t)
        storageDir?.let { dir -> files.execute { File(dir, "session-${t.bin}.json").delete() } }
    }

    fun release(bin: String): Boolean {
        val t = tab(bin) ?: return false
        if (t.handle == null) return false
        closeTab(t)
        return true
    }

    fun closeAll() {
        for (t in tabs) closeTab(t)
    }

    fun refreshBranch(tab: AgentTab) {
        val cwd = tab.cwd
        files.execute {
            val branch = runCatching { branchReader(cwd) }.getOrNull()
            postMain { tab.gitBranch = branch }
        }
    }

    fun setSessionId(
        bin: String,
        id: String?,
        lines: List<VoiceSession.Entry>? = null,
    ) {
        val t = tab(bin) ?: return
        closeTab(t)
        t.sessionId = id
        if (lines != null) {
            t.transcript.clear()
            t.transcript.addAll(lines)
            t.chat.hydrateFromTranscript(lines)
            saveTranscript(t)
        }
        saveSession(t, busy = false)
    }

    fun appendNote(
        bin: String,
        text: String,
    ) {
        val t = tab(bin) ?: return
        t.transcript += VoiceSession.Entry("note", text)
        t.chat.onNote(text)
        saveTranscript(t)
    }

    fun appendUser(
        bin: String,
        text: String,
    ) {
        val t = tab(bin) ?: return
        if (t.reply.isNotBlank()) {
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
            saveTranscript(t)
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

    private fun closeTab(t: AgentTab) {
        t.generation++
        val h = t.handle
        t.handle = null
        if (t.turns > 0) saveSession(t, busy = true)
        t.approvals.clear()
        t.turns = 0
        flushReply(t)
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
            when (e) {
                is LinkEvent.Session -> {
                    t.sessionId = e.id
                    saveSession(t, busy = t.busy)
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
                is LinkEvent.Telemetry -> {
                    e.model?.let { t.model = it }
                    e.contextPercent?.let { t.contextPercent = it }
                }
                is LinkEvent.Text -> {
                    var d = e.text
                    if (t.afterTool && t.reply.isNotEmpty() && !t.reply.last().isWhitespace()) d = " " + d.trimStart()
                    t.afterTool = false
                    t.reply += d
                    t.chat.onText(d)
                    if (t.phase != VoiceSession.Phase.Approval) {
                        t.phase = VoiceSession.Phase.Working
                        t.gooseState = GooseState.Text
                    }
                    listener?.onHubText(t.bin, d, t.speakReplies)
                }
                LinkEvent.Thinking -> {
                    t.chat.onThinking()
                    if (t.phase != VoiceSession.Phase.Approval) {
                        t.phase = VoiceSession.Phase.Thinking
                        t.gooseState = GooseState.Thinking
                    }
                }
                LinkEvent.Working -> {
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
                    t.lastAct = e.act
                    val label = stepFormatter(e.act)
                    t.statusDetail = e.act.what.ifEmpty { label }
                    t.steps += (if (e.sub) "  " else "") + label
                    t.chat.onStep(e.act, label, e.sub)
                    while (t.steps.size > 50) t.steps.removeAt(0)
                    if (t.phase != VoiceSession.Phase.Approval) {
                        t.gooseState = if (e.sub) GooseState.Subtask else GooseState.fromVerb(e.act.verb)
                    }
                    for (img in e.images) listener?.onHubImage(t.bin, img)
                }
                is LinkEvent.Ask -> {
                    val label = stepFormatter(e.act)
                    val a = VoiceSession.Approval(e.id, e.act, label, label, e.detail.take(400), e.key)
                    if (approveAll || Steps.covered(e.key, t.always)) {
                        t.handle?.sendAnswer(e.id, true, false, null)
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
                    val prompted = t.turns > 0
                    t.turns = (t.turns - 1).coerceAtLeast(0)
                    val had = t.reply.isNotBlank() || t.keptEarly || t.transcript.lastOrNull()?.who == "image"
                    val said = t.reply
                    t.keptEarly = false
                    flushReply(t)
                    val chatErr = e.error?.let { VoiceSession.failure(it, said).take(200) }
                    t.chat.onDone(error = chatErr, cancelled = e.cancelled)
                    saveSession(t, busy = t.busy)
                    if (e.error != null) {
                        t.notice = VoiceSession.failure(e.error, said).take(200)
                        t.gooseState = GooseState.Failed
                    } else if (e.cancelled) {
                        t.gooseState = GooseState.Cancelled
                    } else if (prompted) {
                        t.gooseState = GooseState.Done
                    }
                    if (t.turns == 0) {
                        t.phase = if (t.approvals.isNotEmpty()) VoiceSession.Phase.Approval else VoiceSession.Phase.Idle
                    }
                    listener?.onHubDone(t.bin, e.error, e.cancelled, had, said, t.speakReplies)
                }
                is LinkEvent.Retrying -> {
                    t.notice = e.error
                    t.gooseState = GooseState.Retrying
                }
                is LinkEvent.Failed -> {
                    closeTab(t)
                    val msg = e.message.ifEmpty { "failed" }
                    t.notice = msg
                    t.chat.onFailed(msg)
                    t.gooseState = GooseState.Failed
                    return
                }
            }
        }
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

    private fun flushReply(t: AgentTab) {
        if (t.reply.isNotBlank()) {
            t.transcript += VoiceSession.Entry("agent", t.reply.trim())
            saveTranscript(t)
        }
        t.reply = ""
        t.afterTool = false
    }

    private fun loadPersistedIfEmpty(t: AgentTab) {
        if (t.transcript.isEmpty() && t.sessionId == null) loadPersisted(t)
    }

    private fun loadPersisted(t: AgentTab) {
        val dir = storageDir ?: return
        val sFile = File(dir, "session-${t.bin}.json")
        val last = runCatching { JSONObject(sFile.readText()) }.getOrNull()
        val fresh = last != null && System.currentTimeMillis() - last.optLong("at") < VoiceSession.RESUME_MS
        if (fresh) {
            t.sessionId = last!!.optString("id").ifEmpty { null }
            val lines =
                runCatching {
                    JSONArray(File(dir, "transcript-${t.bin}.json").readText()).objects().map {
                        VoiceSession.Entry(it.optString("who"), it.optString("text"))
                    }
                }.getOrNull().orEmpty()
            t.transcript.clear()
            t.transcript.addAll(lines)
            t.chat.hydrateFromTranscript(lines)
        }
    }

    private fun saveTranscript(t: AgentTab) {
        val dir = storageDir ?: return
        val payload = JSONArray(t.transcript.takeLast(200).map { json("who" to it.who, "text" to it.text) }).toString()
        val target = File(dir, "transcript-${t.bin}.json")
        files.execute { writeAtomic(target, payload) }
    }

    private fun saveSession(
        t: AgentTab,
        busy: Boolean,
    ) {
        val dir = storageDir ?: return
        val id = t.sessionId ?: return
        val payload = json("id" to id, "at" to System.currentTimeMillis(), "busy" to busy).toString()
        val target = File(dir, "session-${t.bin}.json")
        files.execute { writeAtomic(target, payload) }
    }

    private fun writeAtomic(
        file: File,
        text: String,
    ) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(text)
            tmp.renameTo(file)
        }
    }

    companion object {
        private const val TAG = "agent-hub"
        val PREFERRED_BINS = listOf("agy", "codex", "opencode", "claude")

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
            val source = if (ordered.isNotEmpty()) ordered else AGENTS.filter { it.bin in PREFERRED_BINS }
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
        ): AgentHub {
            val main = Handler(Looper.getMainLooper())
            val writer = Executors.newSingleThreadExecutor { Thread(it, "agent-hub-write").apply { isDaemon = true } }
            val killer = Executors.newSingleThreadExecutor { Thread(it, "agent-hub-kill").apply { isDaemon = true } }
            val storage = File(context.filesDir, "voice")

            return AgentHub(
                initialSpecs = specsFor(agents.installed),
                launcher = { spec, resume, onEvents ->
                    val prompt = composeVoicePrompt(VOICE_PROMPT, WidgetEngine.userPromptText(proot.home))
                    var process: Process? = null
                    val link =
                        voiceLink(
                            spec.bin,
                            { line ->
                                process?.let { p ->
                                    writer.execute {
                                        runCatching {
                                            p.outputStream.write((line + "\n").toByteArray())
                                            p.outputStream.flush()
                                        }.onFailure { Log.w(TAG, "write failed for ${spec.bin}", it) }
                                    }
                                }
                            },
                            prompt,
                        ) ?: return@AgentHub null
                    val started =
                        runCatching { proot.process(link.command(resume)).redirectErrorStream(false).start() }
                            .onFailure { Log.w(TAG, "start failed for ${spec.bin}", it) }
                            .getOrNull() ?: return@AgentHub null
                    process = started
                    val opening = runCatching { link.open(resume) }.getOrDefault(emptyList())
                    if (opening.isNotEmpty()) onEvents(opening)
                    Thread({
                        runCatching {
                            started.inputStream.bufferedReader().forEachLine { line ->
                                main.post {
                                    if (process === started) {
                                        val evs =
                                            runCatching { link.read(line) }
                                                .onFailure { Log.w(TAG, "read failed for ${spec.bin}", it) }
                                                .getOrDefault(emptyList())
                                        if (evs.isNotEmpty()) onEvents(evs)
                                    }
                                }
                            }
                        }
                        val code = runCatching { started.waitFor() }.getOrDefault(-1)
                        main.post {
                            if (process === started && code != 0) onEvents(listOf(LinkEvent.Failed("exited $code")))
                        }
                    }, "hub-read-${spec.bin}").apply { isDaemon = true }.start()
                    Thread({
                        runCatching {
                            started.errorStream.bufferedReader().forEachLine { line ->
                                Log.d(TAG, "${spec.bin}! ${line.take(200)}")
                            }
                        }
                    }, "hub-err-${spec.bin}").apply { isDaemon = true }.start()

                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) {
                            runCatching { link.prompt(text) }.onFailure { Log.w(TAG, "prompt failed for ${spec.bin}", it) }
                        }

                        override fun sendAnswer(
                            id: String,
                            allow: Boolean,
                            always: Boolean,
                            instead: String?,
                        ): Boolean = runCatching { link.answer(id, allow, always, instead) }.getOrDefault(false)

                        override fun sendQuestionAnswer(
                            id: String,
                            answer: String?,
                        ) {
                            runCatching { link.answerQuestion(id, answer) }.onFailure { Log.w(TAG, "answer failed for ${spec.bin}", it) }
                        }

                        override fun sendCancel() {
                            runCatching { link.cancel() }.onFailure { Log.w(TAG, "cancel failed for ${spec.bin}", it) }
                        }

                        override fun close() {
                            val p = process
                            process = null
                            if (p != null) killer.execute { killTree(p) }
                        }
                    }
                },
                branchReader = { cwd ->
                    proot.guestFile(cwd)?.let(::readGitBranch)
                },
                postMain = { block ->
                    if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
                },
                storageDir = storage,
                stepFormatter = { act -> VoiceSession.formatStep(context, act) },
            )
        }
    }
}
