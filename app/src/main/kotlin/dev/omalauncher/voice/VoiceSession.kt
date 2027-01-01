package dev.omalauncher.voice

import dev.omalauncher.voice.live.persisted
import dev.omalauncher.voice.live.readEntry
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.BuildConfig
import dev.omalauncher.R
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import dev.omalauncher.ui.home.GooseState
import dev.omalauncher.wayland.GuestImages
import dev.omalauncher.widgets.WidgetEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.Reference
import java.util.concurrent.Executors

@MainThread
class VoiceSession(
    private val context: Context,
    private val proot: Proot,
    private val agents: AgentStore,
    private val speaker: Speaker,
    private val hub: AgentHub? = null,
    private val deviceControlAvailable: Boolean = false,
    initialSttPausedForDeviceControl: Boolean = false,
    private val keepHubAlive: () -> Boolean = { true },
) {
    enum class Phase { Off, Starting, Idle, Thinking, Working, Approval }

    /**
     * A line of the conversation: [who] is "you", "agent", "note", "image" (one the agent read: [text] is a file in
     * [dir], a bar, then its guest path) or "you-image" (one the user attached: [text] is its file, a bar, its guest path).
     */
    data class Entry(
        val who: String,
        val text: String,
        val model: String? = null,
        val call: dev.omalauncher.voice.live.CallStamp? = null,
        val promptId: String? = null,
    )

    data class Approval(
        val id: String,
        val act: Act,
        val label: String,
        val said: String,
        val detail: String,
        val key: String,
        val choices: List<String>? = null,
        val guarded: Boolean = false,
    )

    data class About(
        val note: String,
        val prompt: String,
    )

    sealed interface Attachment {
        data class Picture(
            val file: File,
            val guestPath: String,
        ) : Attachment

        data class Pasted(
            val text: String,
        ) : Attachment
    }

    val voiceAgents: List<Agent> get() = agents.installed.filter { it.bin in VOICE_LINKS }

    val linked: List<Agent> get() = AGENTS.filter { it.bin in VOICE_LINKS }

    fun talksTo(agent: Agent?) = agent != null && agent.bin in VOICE_LINKS

    var installing by mutableStateOf<Agent?>(null)
        private set

    val installState: JobState get() = installing?.let { agents.states[it.bin] } ?: JobState.Idle

    private val scope = MainScope()

    fun install(to: Agent) {
        installing = to
        if (agents.states[to.bin] is JobState.Working) return
        scope.launch {
            if (!agents.install(to) || installing != to) return@launch
            installing = null
            if (agent == null) {
                wanted = to
                if (screens > 0) wake()
            } else if (screens > 0) {
                switchTo(to)
            } else {
                prefer(to)
            }
        }
    }

    fun opensFor(agent: Agent?) = talksTo(agent) && Speech.available(context)

    val canTalk get() = voiceAgents.isNotEmpty() && Speech.available(context)

    private var wanted: Agent? = null

    fun prefer(to: Agent) {
        if (!talksTo(to) || busy) return
        if (hub != null) {
            hub.syncInstalled(voiceAgents)
            agent = to
            hub.selectTab(to.bin)
            saveSettings()
            if (screens > 0) hub.ensureStarted(to.bin)
            return
        }
        if (agent == null) {
            wanted = to
        } else if (to.bin != agent?.bin) {
            stopAgent()
            load(to)
            saveSettings()
            if (screens > 0) start()
        }
    }

    var agent by mutableStateOf<Agent?>(null)
        private set

    val activeTab: AgentTab?
        get() = hub?.tab(agent?.bin)

    private var localPhase by mutableStateOf(Phase.Off)
    val phase: Phase
        get() = activeTab?.phase ?: localPhase

    private val localTranscript = mutableStateListOf<Entry>()
    val transcript
        get() = activeTab?.transcript ?: localTranscript

    val attached = mutableStateListOf<Attachment>()

    var attaching by mutableIntStateOf(0)
        private set

    /** Not in /tmp, which is emptied as the launcher starts. */
    private val pictures = GuestImages(context, File(proot.home, ".cache/omalauncher/voice-images"), proot::guestPath, prefix = "picture")

    /** Content a keyboard sends can only be read while the object it came with lives: [keep] is held until it's copied. */
    fun attachPicture(
        uri: Uri,
        mime: String? = null,
        keep: Any? = null,
    ) {
        attaching++
        scope.launch {
            val picture = withContext(Dispatchers.IO) {
                savePicture(uri, mime).also { Reference.reachabilityFence(keep) }
            }
            attaching--
            if (picture == null) {
                notice = str(R.string.voice_attach_failed)
                return@launch
            }
            attached += picture
        }
    }

    @WorkerThread
    internal fun savePicture(uri: Uri, mime: String?): Attachment.Picture? {
        pictures.dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(MAX_PICTURES - 1)?.forEach { it.delete() }
        val file = pictures.save(uri, mime) ?: return null
        val guest = pictures.guestPath(file)
        if (guest == null) {
            file.delete()
            return null
        }
        return Attachment.Picture(file, guest)
    }

    fun attachText(text: String) {
        if (text.isNotBlank()) attached += Attachment.Pasted(text.trim())
    }

    fun detach(a: Attachment) {
        attached.remove(a)
        if (a is Attachment.Picture) files.execute { a.file.delete() }
    }

    private var localReply by mutableStateOf("")
    val reply: String
        get() = activeTab?.reply ?: localReply

    private val localSteps = mutableStateListOf<String>()
    val steps
        get() = activeTab?.steps ?: localSteps

    private val localApprovals = mutableStateListOf<Approval>()
    val approvals
        get() = activeTab?.approvals ?: localApprovals

    private var localNotice by mutableStateOf<String?>(null)
    var notice: String?
        get() = localNotice ?: activeTab?.notice
        set(value) {
            localNotice = value
            if (value == null) activeTab?.notice = null
        }

    val gooseState: GooseState
        get() =
            activeTab?.gooseState ?: when (phase) {
                Phase.Off -> GooseState.Off
                Phase.Starting -> GooseState.Starting
                Phase.Idle -> GooseState.Ready
                Phase.Thinking -> GooseState.Thinking
                Phase.Working -> GooseState.Working
                Phase.Approval -> GooseState.Ask
            }

    val model: String? get() = activeTab?.model

    val contextPercent: Int? get() = activeTab?.contextPercent

    val gitBranch: String? get() = activeTab?.gitBranch

    val needsLogin get() = notice?.let(::needsLogin) == true

    fun loggingIn() {
        if (hub != null) {
            agent?.let { hub.release(it.bin) }
        } else {
            stopAgent()
        }
        notice = null
        aboutSent?.let { about = it }
    }

    var since by mutableLongStateOf(0L)
        private set

    private var localTurns by mutableIntStateOf(0)
    val turns: Int
        get() = activeTab?.turns ?: localTurns
    val busy get() = turns > 0

    var approveAll by mutableStateOf(true)
        private set

    var typing by mutableStateOf(false)
        private set

    var sttPausedForDeviceControl by mutableStateOf(initialSttPausedForDeviceControl)
        private set

    private var backgroundedForDeviceControl = false

    private val canSpeakFromHub: Boolean
        get() = screens > 0 || backgroundedForDeviceControl

    fun pauseSttForDeviceControl(backgroundedVoice: Boolean = false) {
        sttPausedForDeviceControl = true
        if (backgroundedVoice && screens > 0) backgroundedForDeviceControl = true
        Speech.cancelActive()
        speaker.stop()
    }

    fun resumeSttAfterDeviceControl() {
        sttPausedForDeviceControl = false
    }

    private var toldTyping = false

    var canResume by mutableStateOf(false)
        private set

    private var anew = false

    private var about: About? = null

    private var aboutNoted = false

    private var aboutSent: About? = null

    private var sent = 0

    private var link: AgentLink? = null
    private var process: Process? = null

    private var session: String? = null
    private val always = HashSet<String>()
    private var buffer = ""
    private var afterTool = false

    private var keptEarly = false

    private var hushed = false
    private var lastEvent = 0L
    private var doneAt = 0L

    private var asked = 0L
    private var heardBack = false

    private var silentNotice: String? = null
    private var restarts = 0
    private var screens = 0
    private val complaints = ArrayDeque<String>()
    private val main = Handler(Looper.getMainLooper())

    /** A write to a full pipe blocks. */
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "voice-write").apply { isDaemon = true } }

    private val files = Executors.newSingleThreadExecutor { Thread(it, "voice-files").apply { isDaemon = true } }

    val dir get() = File(context.filesDir, "voice")

    /** Not in /tmp, which is emptied as the launcher starts. */
    private fun trace(
        way: Char,
        line: String,
    ) = files.execute {
        runCatching {
            val log = File(proot.home, ".cache/omalauncher/voice-agent.log").apply { parentFile?.mkdirs() }
            if (log.length() > 1_000_000) log.writeText(log.readText().takeLast(500_000))
            log.appendText("${System.currentTimeMillis() % 100_000_000} $way ${line.take(4000)}\n")
        }
    }
    private val settingsFile get() = File(dir, "settings.json")

    /**
     * Compose: the first to ask for the session can be the drawer's snapshotFlow, whose snapshot is read-only, and a
     * write there throws: the states below start with these settings instead of being written in init.
     */
    private val saved = readJson(settingsFile)

    // Saved in three letters ("deu") before Speaker named the engine's languages in two.
    var language by mutableStateOf(saved?.optString("language")?.ifEmpty { null }?.let(AppLanguage::short))
        private set

    var voice by mutableStateOf(saved?.optString("voice")?.ifEmpty { null })
        private set

    var rate by mutableFloatStateOf(saved?.optDouble("rate", DEFAULT_RATE.toDouble())?.toFloat()?.takeIf { it in 0.5f..2f } ?: DEFAULT_RATE)
        private set

    var sendAfter by mutableLongStateOf(saved?.optLong("sendAfter", DEFAULT_SEND_AFTER)?.takeIf { it in SEND_AFTER } ?: DEFAULT_SEND_AFTER)
        private set

    init {
        speaker.use(language, voice, rate)
        hub?.listener =
            object : AgentHubListener {
                override fun onHubText(
                    bin: String,
                    chunk: String,
                    speak: Boolean,
                ) {
                    if (bin != agent?.bin || !speak || !canSpeakFromHub) return
                    buffer += chunk
                    handOver(final = false)
                }

                override fun onHubWorking(
                    bin: String,
                    speak: Boolean,
                ) {
                    if (bin != agent?.bin || !speak || !canSpeakFromHub) return
                    handOver(final = true)
                }

                override fun onHubApproval(
                    bin: String,
                    approval: Approval,
                    speak: Boolean,
                ) {
                    if (bin != agent?.bin || !speak || !canSpeakFromHub) return
                    announce(approval)
                }

                override fun onHubDone(
                    bin: String,
                    error: String?,
                    cancelled: Boolean,
                    hadReply: Boolean,
                    replySnapshot: String,
                    speak: Boolean,
                ) {
                    if (bin != agent?.bin) return
                    val speakNow = speak && canSpeakFromHub
                    backgroundedForDeviceControl = false
                    if (speakNow) {
                        handOver(final = true)
                        if (error != null) say(spoken(R.string.voice_say_failed))
                    } else {
                        buffer = ""
                    }
                }

                override fun onHubImage(
                    bin: String,
                    guestPath: String,
                ) {
                    if (bin == agent?.bin) keepImage(guestPath)
                }
            }
    }

    fun useVoice(
        language: String?,
        voice: String?,
        rate: Float,
    ) {
        this.language = language
        this.voice = voice
        this.rate = rate
        speaker.use(language, voice, rate)
        saveSettings()
    }

    fun useSendAfter(ms: Long) {
        sendAfter = ms
        saveSettings()
    }

    private fun transcriptFile(bin: String) = File(dir, "transcript-$bin.json")

    private fun sessionFile(bin: String) = File(dir, "session-$bin.json")

    private fun previousTranscriptFile(bin: String) = File(dir, "previous-transcript-$bin.json")

    private fun previousSessionFile(bin: String) = File(dir, "previous-session-$bin.json")

    fun opened() {
        screens++
        backgroundedForDeviceControl = false
        main.removeCallbacks(idleStop)
        wake()
    }

    fun wake() {
        if (hub != null) {
            hub.syncInstalled(voiceAgents)
            val current = agent?.takeIf { a -> voiceAgents.any { it.bin == a.bin } }
            val pick =
                wanted?.takeIf { it in voiceAgents }
                    ?: voiceAgents.firstOrNull { it.bin == hub.activeBin }
                    ?: current
                    ?: voiceAgents.firstOrNull { it.bin == readJson(settingsFile)?.optString("agent") }
                    ?: voiceAgents.firstOrNull { it.bin == agents.default?.bin }
                    ?: voiceAgents.firstOrNull()
            wanted = null
            if (pick != null) {
                agent = pick
                hub.selectTab(pick.bin)
                val settings = readJson(settingsFile)
                approveAll = hub.approveAll
                typing = settings?.optBoolean("typing") == true
                canResume = previousSessionFile(pick.bin).isFile
                if (anew) {
                    anew = false
                    if (!busy && approvals.isEmpty()) putAside()
                }
                noteAbout()
                hub.ensureStarted(pick.bin)
            }
            return
        }
        agent?.let { a ->
            if (voiceAgents.none { it.bin == a.bin }) {
                stopAgent()
                agent = null
                transcript.clear()
                notice = null
            }
        }
        if (agent == null) {
            val settings = readJson(settingsFile)
            approveAll = settings?.optBoolean("approveAll", true) ?: true
            typing = settings?.optBoolean("typing") == true
            val pick = wanted?.takeIf { it in voiceAgents } ?: voiceAgents.firstOrNull { it.bin == settings?.optString("agent") } ?: voiceAgents.firstOrNull { it.bin == agents.default?.bin } ?: voiceAgents.firstOrNull()
            wanted = null
            pick?.let { load(it, anyAge = anew) }
        }
        if (anew && agent != null) {
            anew = false
            if (!busy && approvals.isEmpty()) putAside()
        }
        noteAbout()
        if (agent != null && process?.isAlive != true) start()
    }

    fun closed() {
        screens = (screens - 1).coerceAtLeast(0)
        scheduleIdleStop()
    }

    fun ask(text: String) {
        tryAsk(text)
    }

    internal class AssistantTarget(val tab: AgentTab) {
        private val epoch = tab.chat.epoch
        private val approval = tab.approvals.firstOrNull()

        fun sameConversation() = tab.chat.epoch == epoch && tab.approvals.firstOrNull() === approval

        fun isCurrent(hub: AgentHub): Boolean = hub.activeTab === tab && sameConversation()

        fun resolve(hub: AgentHub, installed: List<Agent>): Agent? {
            if (!isCurrent(hub)) return null
            return installed.firstOrNull { it.bin == tab.bin }
        }
    }

    internal fun tryAsk(
        text: String,
        target: AssistantTarget? = null,
        screen: List<Attachment> = emptyList(),
        files: List<DeckAttachment> = emptyList(),
        spoken: Boolean = false,
        guarded: Boolean = false,
        comparison: Double? = null,
        options: VoiceOptions = AssistantVoice.options(context),
        admission: (() -> Boolean)? = null,
        displayText: String? = null,
        correction: QueueTarget? = null,
    ): Boolean {
        val source = if (target != null) VoiceSource.Assistant else VoiceSource.Voice
        val ticket = admission ?: if (spoken && options.checks(source)) {
            { context.voiceUnlocked() && AssistantVoice.options(context) == options }
        } else null
        if (ticket?.invoke() == false || correction != null && approvals.isNotEmpty()) return false
        val said = text.trim()
        if (said.isEmpty() && (approvals.isNotEmpty() || if (target != null) files.isEmpty() else attached.isEmpty())) return false
        if (target != null) {
            val selected = target.resolve(hub ?: return false, voiceAgents) ?: return false
            if (agent != selected) {
                buffer = ""
                agent = selected
            }
        }
        val currentAgent = agent ?: return false
        val pending = approvals.firstOrNull()
        if (spoken && pending != null && pending.choices == null && (guarded || pending.guarded)) {
            notice = str(R.string.edge_manual) + (comparison?.let { " · ≈ %.2f".format(it) } ?: "")
            return false
        }
        if (guarded && pending == null && !voiceGuardSupported(currentAgent.bin)) {
            notice = str(R.string.edge_manual)
            return false
        }
        notice = null
        hushed = false
        if (hub != null) {
            approvals.firstOrNull()?.let { a ->
                when {
                    a.choices != null -> hub.answerQuestion(a.id, said, currentAgent.bin)
                    ALWAYS.containsMatchIn(said) -> {
                        hub.appendUser(currentAgent.bin, said)
                        hub.approve(a.id, allow = true, always = true, bin = currentAgent.bin)
                    }
                    YES.containsMatchIn(said) -> {
                        hub.appendUser(currentAgent.bin, said)
                        hub.approve(a.id, allow = true, bin = currentAgent.bin)
                    }
                    NO.matches(said) -> {
                        hub.appendUser(currentAgent.bin, said)
                        hub.approve(a.id, allow = false, bin = currentAgent.bin)
                    }
                    else -> {
                        hub.appendUser(currentAgent.bin, said)
                        hub.approve(a.id, allow = false, instead = said, bin = currentAgent.bin)
                    }
                }
                return true
            }
            if (turns == 0) since = System.currentTimeMillis()
            val parts = if (target == null) attached.toList() else screen
            val extra =
                parts.map { a ->
                    when (a) {
                        is Attachment.Picture -> Entry("you-image", a.file.path + "|" + a.guestPath)
                        is Attachment.Pasted -> Entry("you", a.text)
                    }
                }
            val message = withAttachments(said, parts)
            val payload = about?.let { "${it.prompt}\n\n$message" } ?: message
            val accepted = hub.sendPrompt(
                correction = correction,
                text = notedMessage(payload),
                speakReplies = !typing && !hushed,
                replyVoice = options.engines(source).let { it.copy(language = it.locale(speaker.locale).toLanguageTag()) },
                admission = ticket,
                bin = currentAgent.bin,
                displayText = displayText ?: said,
                attachments = files,
                extraEntries = extra,
                guarded = guarded,
            )
            if (accepted) {
                sent++
                toldTyping = typing
                if (target == null) attached.clear()
                about?.let { aboutSent = it }
                about = null
            }
            return accepted
        }
        val kept = localReply.isNotBlank()
        keepReply()
        approvals.firstOrNull()?.let { a ->
            if (kept) keptEarly = true
            transcript += Entry("you", said)
            saveTranscript()
            when {
                a.choices != null -> reply(a.id, said)
                ALWAYS.containsMatchIn(said) -> answer(a.id, true, always = true)
                YES.containsMatchIn(said) -> answer(a.id, true)
                NO.matches(said) -> answer(a.id, false)
                else -> answer(a.id, false, instead = said)
            }
            return true
        }
        if (process?.isAlive != true) start()
        if (process == null) return false
        val fresh = localTurns == 0
        keptEarly = !fresh && (keptEarly || kept)
        if (fresh) {
            localSteps.clear()
            since = System.currentTimeMillis()
        }
        localTurns++
        val parts = attached.toList()
        attached.clear()
        for (a in parts) {
            localTranscript +=
                when (a) {
                    is Attachment.Picture -> Entry("you-image", a.file.path + "|" + a.guestPath)
                    is Attachment.Pasted -> Entry("you", a.text)
                }
        }
        if (said.isNotEmpty()) localTranscript += Entry("you", said)
        saveTranscript()
        saveSession()
        localPhase = Phase.Thinking
        lastEvent = System.currentTimeMillis()
        if (fresh) {
            asked = lastEvent
            heardBack = false
        }
        val message = withAttachments(said, parts)
        val text = about?.let { "${it.prompt}\n\n$message" } ?: message
        about?.let { aboutSent = it }
        about = null
        val connection = link ?: return false
        connection.guarded = guarded
        connection.prompt(withNote(text))
        return true
    }

    private fun noteAbout() {
        val a = about ?: return
        val current = agent ?: return
        if (aboutNoted) return
        aboutNoted = true
        if (hub != null) {
            hub.appendNote(current.bin, a.note)
            return
        }
        transcript += Entry("note", a.note)
        saveTranscript()
    }

    private fun withNote(said: String): String {
        val message = notedMessage(said)
        sent++
        toldTyping = typing
        return message
    }

    private fun notedMessage(said: String): String {
        val note =
            when {
                typing != toldTyping -> if (typing) TYPING_NOTE else TALKING_NOTE
                !typing && link?.instructed == false && (sent + 1) % REMIND_EVERY == 0 -> VOICE_REMINDER
                else -> null
            }
        return if (note == null) said else "($note)\n\n$said"
    }

    fun stopReading() {
        buffer = ""
        val tab = activeTab ?: return hush()
        tab.muteCurrentReply()
        speaker.stop()
    }

    fun hush() {
        hushed = true
        backgroundedForDeviceControl = false
        speaker.stop()
    }

    fun type(on: Boolean) {
        if (on == typing) return
        typing = on
        if (on) speaker.stop()
        saveSettings()
    }

    fun stop() {
        backgroundedForDeviceControl = false
        speaker.stop()
        if (hub != null) {
            agent?.let { hub.cancel(it.bin) }
            buffer = ""
            return
        }
        for (a in localApprovals.toList()) if (a.choices != null) reply(a.id, null) else answer(a.id, false)
        if (localTurns > 0) link?.cancel()
        localTurns = 0
        endReply()
        localPhase = if (process?.isAlive == true) Phase.Idle else Phase.Off
        scheduleIdleStop()
    }

    fun answer(
        id: String,
        allow: Boolean,
        always: Boolean = false,
        instead: String? = null,
    ) {
        if (hub != null) {
            agent?.let { hub.approve(id, allow, always, instead, it.bin) }
            return
        }
        val a = localApprovals.firstOrNull { it.id == id } ?: return
        localApprovals.remove(a)
        if (always && !a.guarded) this.always += a.key
        val what = if (a.act.verb == Act.Verb.Run) a.act.what else a.label
        localTranscript += Entry("note", (if (allow) "✓ " else "✗ ") + what + if (always && !a.guarded) " · " + str(R.string.voice_always) else "")
        saveTranscript()
        val took = link?.answer(id, allow, always && !a.guarded, instead) ?: true
        // ACP can't take what to do instead with the refusal.
        if (!took && instead != null) {
            localTurns++
            lastEvent = System.currentTimeMillis()
            link?.prompt(withNote(instead))
        }
        for (other in localApprovals.toList()) if (!other.guarded && other.choices == null && (approveAll || Steps.covered(other.key, this.always))) answer(other.id, true)
        settle()
        localApprovals.firstOrNull()?.let(::announce)
    }

    fun reply(
        id: String,
        answer: String?,
    ) {
        if (hub != null) {
            agent?.let { hub.answerQuestion(id, answer, it.bin) }
            return
        }
        val a = localApprovals.firstOrNull { it.id == id } ?: return
        localApprovals.remove(a)
        if (answer == null) {
            localTranscript += Entry("note", "✗ " + str(R.string.voice_skipped))
            saveTranscript()
        }
        link?.answerQuestion(id, answer)
        settle()
        localApprovals.firstOrNull()?.let(::announce)
    }

    fun approveEverything(on: Boolean) {
        approveAll = on
        hub?.approveAll = on
        saveSettings()
        val msg = if (on) str(R.string.voice_note_allow_all, name) else str(R.string.voice_note_ask_again)
        if (hub != null) {
            val bin = agent?.bin ?: return
            hub.appendNote(bin, msg)
            if (on) for (a in approvals.toList()) if (!a.guarded && a.choices == null) hub.approve(a.id, allow = true, bin = bin)
            return
        }
        localTranscript += Entry("note", msg)
        saveTranscript()
        if (on) for (a in localApprovals.toList()) if (!a.guarded && a.choices == null) answer(a.id, true)
    }

    /** mise won't delete a running agent. */
    fun release(bin: String): Boolean {
        if (hub != null) return hub.release(bin)
        if (agent?.bin != bin || process == null) return false
        stopAgent()
        return true
    }

    fun switchTo(to: Agent) {
        installing = null
        if (to.bin == agent?.bin || busy) return
        if (hub != null) {
            hub.syncInstalled(voiceAgents)
            agent = to
            hub.selectTab(to.bin)
            canResume = previousSessionFile(to.bin).isFile
            saveSettings()
            noteAbout()
            hub.ensureStarted(to.bin)
            return
        }
        stopAgent()
        load(to)
        saveSettings()
        noteAbout()
        start()
    }

    fun openedAnew(about: About? = null) {
        val old = this.about
        if (old != null && aboutNoted) {
            if (hub != null) {
                agent?.let { hub.removeLastNote(it.bin, old.note) }
            } else if (transcript.lastOrNull() == Entry("note", old.note)) {
                transcript.removeAt(transcript.lastIndex)
                saveTranscript()
            }
        }
        this.about = about
        aboutSent = null
        aboutNoted = false
        anew = true
        if (screens > 0) wake()
    }

    fun startOver() {
        val a = agent ?: return
        if (busy) return
        if (hub != null) {
            if (said()) {
                val tab = activeTab
                val id = tab?.sessionId
                if (tab != null && id != null) keepPrevious(a, id, transcript.toList(), tab.followKey, tab.sessionTitle)
            }
            hub.newSession(a.bin)
            aboutNoted = false
            noteAbout()
            hub.ensureStarted(a.bin)
            return
        }
        putAside()
        noteAbout()
        if (process?.isAlive != true) start()
    }

    fun resume() {
        val a = agent ?: return
        if (busy || !canResume) return
        runCatching { files.submit {}.get() }
        val verified = readVerifiedPreviousSession(dir, a.bin)
        if (verified == null) {
            canResume = false
            return
        }
        val last = verified.sessionId
        val prevFollowKey = verified.followKey
        val lines = verified.lines
        val keepTab = activeTab
        val keep = (keepTab?.sessionId ?: session)?.takeIf { said() }
        about = null
        aboutSent = null
        if (hub != null) {
            if (keep != null) {
                keepPrevious(a, keep, transcript.toList(), keepTab?.followKey, keepTab?.sessionTitle)
            } else {
                files.execute {
                    previousSessionFile(a.bin).delete()
                    previousTranscriptFile(a.bin).delete()
                }
                canResume = false
            }
            hub.setSessionId(a.bin, last, lines, followKey = prevFollowKey)
            notice = null
            hub.ensureStarted(a.bin)
            return
        }
        stopAgent()
        if (keep != null) {
            keepPrevious(a, keep, localTranscript.toList())
        } else {
            files.execute {
                previousSessionFile(a.bin).delete()
                previousTranscriptFile(a.bin).delete()
            }
            canResume = false
        }
        localTranscript.clear()
        localTranscript += lines
        session = last
        notice = null
        saveTranscript()
        saveSession()
        start()
    }

    private fun said() = said(transcript)

    private fun putAside() {
        val a = agent ?: return
        if (!said()) return
        if (hub != null) {
            val tab = activeTab
            val id = tab?.sessionId
            if (tab != null && id != null) keepPrevious(a, id, transcript.toList(), tab.followKey, tab.sessionTitle)
            hub.newSession(a.bin)
            aboutNoted = false
            notice = null
            return
        }
        val id = session
        stopAgent()
        if (id != null) keepPrevious(a, id, transcript.toList())
        transcript.clear()
        aboutNoted = false
        saveTranscript()
        files.execute { sessionFile(a.bin).delete() }
        session = null
        notice = null
    }

    private fun keepPrevious(
        a: Agent,
        id: String,
        lines: List<Entry>,
        followKey: String? = null,
        title: String? = null,
    ) {
        val snapshot = lines.takeLast(200)
        val transcriptTarget = previousTranscriptFile(a.bin)
        val sessionTarget = previousSessionFile(a.bin)
        val atMs = System.currentTimeMillis()
        files.execute {
            val transcriptPayload = JSONArray(snapshot.map { it.persisted() }).toString()
            val digest = dev.omalauncher.assistant.AssistantHashing.sha256Hex(transcriptPayload)
            fun buildMeta(sha: String, pendingSha: String? = null) =
                json("id" to id, "at" to atMs, "transcriptSha256" to sha).apply {
                    pendingSha?.let { put("pendingTranscriptSha256", it) }
                    followKey?.takeIf { it.matches(AgentHub.FOLLOW_KEY_REGEX) }?.let { put("followKey", it) }
                    title?.takeIf { it.isNotBlank() }?.let { put("title", it) }
                }.toString()
            val existing = readJson(sessionTarget)
            val existingSameId = existing != null && existing.optString("id") == id
            val existingHash =
                if (existingSameId) {
                    val existingRaw = runCatching { transcriptTarget.readText() }.getOrNull()
                    if (existingRaw != null && AgentHub.verifyTranscriptPair(existing, existingRaw) != TranscriptPairStatus.Mismatch) {
                        dev.omalauncher.assistant.AssistantHashing.sha256Hex(existingRaw)
                    } else {
                        null
                    }
                } else {
                    null
                }
            val sameSessionUpdate = existingHash != null && existingHash != digest
            if (sameSessionUpdate) {
                if (!writeAtomicSync(sessionTarget, buildMeta(existingHash, pendingSha = digest))) return@execute
                if (!writeAtomicSync(transcriptTarget, transcriptPayload)) return@execute
                writeAtomicSync(sessionTarget, buildMeta(digest))
            } else {
                if (!writeAtomicSync(sessionTarget, buildMeta(digest))) return@execute
                writeAtomicSync(transcriptTarget, transcriptPayload)
            }
        }
        canResume = true
    }

    private fun load(
        to: Agent,
        anyAge: Boolean = false,
    ) {
        agent = to
        aboutNoted = false
        always.clear()
        notice = null
        transcript.clear()
        canResume = previousSessionFile(to.bin).isFile
        val last = readJson(sessionFile(to.bin))
        val fresh = last != null && (anyAge || System.currentTimeMillis() - last.optLong("at") < RESUME_MS)
        val raw = if (fresh) runCatching { transcriptFile(to.bin).readText() }.getOrNull() else null
        val pairOk = fresh && AgentHub.verifyTranscriptPair(last, raw) != TranscriptPairStatus.Mismatch
        session = if (pairOk) last!!.optString("id").ifEmpty { null } else null
        if (pairOk) {
            transcript += raw?.let { runCatching { JSONArray(it).objects().map(::readEntry) }.getOrNull() }.orEmpty()
            if (last!!.optBoolean("busy")) transcript += Entry("note", str(R.string.voice_note_task_stopped))
        }
    }

    private fun start() {
        val a = agent ?: return
        var to: Process? = null
        val prompt = composeVoicePrompt(VOICE_PROMPT, WidgetEngine.userPromptText(proot.home))
        val l = voiceLink(a.bin, { line -> to?.let { p -> writer.execute { write(p, line) } } }, prompt, deviceControl = deviceControlAvailable) ?: return
        link = l
        toldTyping = false
        sent = 0
        complaints.clear()
        localPhase = Phase.Starting
        val p =
            runCatching { proot.process(l.command(session)).redirectErrorStream(false).start() }.getOrElse {
                localPhase = Phase.Off
                notice = str(R.string.voice_cant_start, a.name, it.message.orEmpty())
                return
            }
        process = p
        to = p
        (l as? RpcLink)?.watchRequests(main) { method ->
            if (process === p) events(listOf(LinkEvent.Failed("$method timed out")))
        }
        val opening = l.open(session)
        trace('$', "start ${a.bin}" + (session?.let { " resuming $it" } ?: ""))
        // Stopping the agent closes its pipes under these readers: that ends them, it isn't an error.
        Thread({
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    trace('<', line)
                    main.post {
                        if (process === p) {
                            runCatching { events(read(l, line)) }.onFailure { Log.w(TAG, "couldn't handle the agent's line", it) }
                        }
                    }
                }
            }
            runCatching { p.waitFor() }
            main.post { exited(p) }
        }, "voice-read").apply { isDaemon = true }.start()
        Thread({
            runCatching {
                p.errorStream.bufferedReader().forEachLine { line ->
                    trace('!', line)
                    main.post { if (process === p) complain(line) }
                }
            }
        }, "voice-err").apply { isDaemon = true }.start()
        events(opening)
        startWatch()
    }

    private fun read(
        l: AgentLink,
        line: String,
    ): List<LinkEvent> =
        runCatching { l.read(line) }.getOrElse {
            Log.w(TAG, "couldn't read the agent's line", it)
            emptyList()
        }

    private fun write(
        p: Process,
        line: String,
    ) {
        trace('>', line)
        runCatching {
            p.outputStream.write((line + "\n").toByteArray())
            p.outputStream.flush()
        }.onFailure { Log.w(TAG, "couldn't write to the agent", it) }
    }

    private fun stopAgent() {
        val p = process ?: return
        process = null
        (link as? RpcLink)?.stopPendingRequests()
        if (localTurns > 0) saveSession(busy = true)
        speaker.stop()
        localApprovals.clear()
        localTurns = 0
        endReply()
        localPhase = Phase.Off
        files.execute { killTree(p) }
    }

    private val idleStop =
        Runnable {
            if (screens == 0 && !busy && approvals.isEmpty()) {
                if (hub != null) {
                    if (!keepHubAlive()) agent?.let { hub.release(it.bin) }
                } else {
                    stopAgent()
                }
            }
        }

    private fun scheduleIdleStop() {
        main.removeCallbacks(idleStop)
        if (screens == 0) main.postDelayed(idleStop, IDLE_STOP_MS)
    }

    private fun exited(p: Process) {
        if (process !== p) return
        process = null
        (link as? RpcLink)?.stopPendingRequests()
        val code = runCatching { p.exitValue() }.getOrDefault(-1)
        val said = complaints.joinToString(" ").lowercase()
        // The agent's output can quote the conversation: release logs get only its length.
        Log.i(TAG, "${agent?.bin} exited $code" + if (BuildConfig.DEBUG) ": ${said.takeLast(300)}" else ", ${said.length} chars of output")
        val wasBusy = busy
        localTurns = 0
        localApprovals.clear()
        endReply()
        if (session != null && Regex("no conversation|not found|invalid session").containsMatchIn(said)) {
            agent?.let { sessionFile(it.bin).delete() }
            session = null
            localTranscript += Entry("note", str(R.string.voice_note_cant_continue))
            saveTranscript()
            return start()
        }
        if (restarts < 3 && screens > 0) {
            restarts++
            start()
            if (wasBusy) notice = str(R.string.voice_restarted, name)
        } else {
            localPhase = Phase.Off
            if (wasBusy || screens > 0) notice = str(R.string.voice_stopped, name, complaints.lastOrNull().orEmpty().take(200))
        }
    }

    private fun complain(line: String) {
        complaints.addLast(line)
        while (complaints.size > 20) complaints.removeFirst()
    }

    private fun events(list: List<LinkEvent>) {
        if (list.isEmpty()) return
        lastEvent = System.currentTimeMillis()
        if (notice != null && notice == silentNotice) notice = null
        silentNotice = null
        for (e in list) {
            when (e) {
                is LinkEvent.Session -> {
                    session = e.id
                    saveSession()
                }
                LinkEvent.Ready -> if (localPhase == Phase.Starting) localPhase = Phase.Idle
                LinkEvent.ResumeFailed -> {
                    localTranscript += Entry("note", str(R.string.voice_note_cant_continue))
                    saveTranscript()
                }
                is LinkEvent.Text -> {
                    heardBack = true
                    var d = e.text
                    if (afterTool && localReply.isNotEmpty() && !localReply.last().isWhitespace()) d = " " + d.trimStart()
                    afterTool = false
                    buffer += d
                    localReply += d
                    handOver(final = false)
                    if (localPhase != Phase.Approval) localPhase = Phase.Working
                }
                LinkEvent.Thinking -> heardBack = true
                LinkEvent.Working -> {
                    heardBack = true
                    handOver(final = true)
                    afterTool = true
                    if (localPhase != Phase.Approval) localPhase = Phase.Working
                }
                is LinkEvent.Step -> {
                    localSteps += (if (e.sub) "  " else "") + shown(e.act)
                    while (localSteps.size > 50) localSteps.removeAt(0)
                    for (path in e.images) keepImage(path)
                }
                is LinkEvent.StepUpdate -> {
                    for (path in e.images) keepImage(path)
                }
                is LinkEvent.PlanUpdate -> Unit
                is LinkEvent.SteerFailed, is LinkEvent.CorrectionSent, is LinkEvent.Correction -> Unit
                is LinkEvent.Ask -> {
                    heardBack = true
                    val protected = link?.guarded == true
                    val a = Approval(e.id, e.act, guardedLabel(shown(e.act), protected), said(e.act), e.detail.take(400), e.key, guarded = protected)
                    if (!a.guarded && (approveAll || Steps.covered(e.key, always))) {
                        link?.answer(e.id, true, false, null)
                    } else {
                        localApprovals += a
                        if (localApprovals.size == 1) {
                            localPhase = Phase.Approval
                            announce(a)
                        }
                    }
                }
                is LinkEvent.Question -> {
                    heardBack = true
                    endReply()
                    keptEarly = true
                    localTranscript += Entry("agent", e.question)
                    saveTranscript()
                    localApprovals += Approval(e.id, Act(Act.Verb.Tool), e.question, e.question, "", "", e.choices)
                    if (localApprovals.size == 1) {
                        localPhase = Phase.Approval
                        announce(localApprovals.first())
                    }
                }
                is LinkEvent.Done -> {
                    // Claude ends a failed --resume with an error result.
                    val prompted = localTurns > 0
                    localTurns = (localTurns - 1).coerceAtLeast(0)
                    doneAt = System.currentTimeMillis()
                    restarts = 0
                    val had = localReply.isNotBlank() || keptEarly || localTranscript.lastOrNull()?.who == "image"
                    val said = localReply
                    keptEarly = false
                    endReply()
                    saveSession()
                    if (prompted && e.error != null) {
                        say(spoken(R.string.voice_say_failed))
                        notice = failure(e.error, said).take(200).ifEmpty { str(R.string.voice_failed) }
                    } else if (prompted && !had && !e.cancelled) {
                        notice = str(R.string.voice_nothing_to_say, name)
                    }
                    if (localTurns == 0) {
                        settle()
                        scheduleIdleStop()
                    }
                }
                is LinkEvent.Retrying -> notice = str(R.string.voice_retrying, e.error)
                is LinkEvent.Failed -> {
                    stopAgent()
                    notice = "$name: " + e.message.ifEmpty { str(R.string.voice_failed) }
                    return
                }
                is LinkEvent.Telemetry -> Unit
            }
        }
    }

    private fun settle() {
        localPhase = if (localApprovals.isNotEmpty()) Phase.Approval else if (localTurns > 0) Phase.Working else Phase.Idle
    }

    private fun announce(a: Approval) {
        if (a.choices == null) return say(spoken(R.string.voice_say_wants, name, said(a.act, aloud = true)))
        say(a.label)
        if (a.choices.isNotEmpty()) say(spoken(R.string.voice_say_choices, a.choices.joinToString(", ")))
    }

    private val name get() = agent?.name ?: str(R.string.voice_the_agent)

    private fun str(
        id: Int,
        vararg args: Any,
    ) = context.getString(id, *args)

    private fun spoken(
        id: Int,
        vararg args: Any,
    ) = AppLanguage.stringIn(context, speaker.locale, id, *args) ?: str(id, *args)

    fun shown(act: Act): String = formatStep(context, act)

    private fun said(
        act: Act,
        aloud: Boolean = false,
    ): String {
        val id = if (act.verb == Act.Verb.Tool && act.what.isEmpty()) R.string.voice_do_tool_unknown else DOES.getValue(act.verb)
        return if (aloud) spoken(id, act.what) else str(id, act.what)
    }

    private fun handOver(final: Boolean) {
        if (!final && hasUnclosedOpenUiFence(buffer)) return
        while (true) {
            val m = SENTENCE.find(buffer) ?: break
            if (m.range.last + 1 == buffer.length && !final && !buffer.endsWith("\n")) break
            say(buffer.substring(0, m.range.last + 1))
            buffer = buffer.substring(m.range.last + 1)
        }
        if (final && buffer.isNotBlank()) say(buffer)
        if (final) buffer = ""
    }

    private fun say(text: String) {
        if (typing || hushed) return
        val clean = spokenText(text)
        if (clean.isEmpty()) return
        if (activeTab?.admission?.invoke() == false) return
        speaker.speakWith(clean, activeTab?.replyVoice ?: AssistantVoice.options(context).home, reply = true)
    }

    private fun endReply() {
        handOver(final = true)
        keepReply()
        afterTool = false
    }

    private fun keepReply() {
        if (localReply.isNotBlank()) {
            localTranscript += Entry("agent", localReply.trim())
            saveTranscript()
        }
        localReply = ""
    }

    /** The next owl-check overwrites it. */
    private fun keepImage(guestPath: String) {
        val source = proot.guestFile(guestPath)?.takeIf { it.isFile } ?: return
        val images = File(dir, "images").apply { mkdirs() }
        images.listFiles()?.sortedBy { it.name }?.dropLast(29)?.forEach { it.delete() }
        val copy = File(images, "${System.nanoTime()}.${source.extension.lowercase()}")
        runCatching { source.copyTo(copy) }.onFailure { return }
        if (hub != null) {
            handOver(final = true)
            agent?.let { hub.appendImage(it.bin, copy.path, guestPath) }
            return
        }
        endReply()
        transcript.lastOrNull()?.takeIf { it.who == "image" && it.text.substringAfterLast('|') == guestPath }?.let {
            File(it.text.substringBefore('|')).delete()
            transcript.removeAt(transcript.lastIndex)
        }
        transcript += Entry("image", copy.path + "|" + guestPath)
        saveTranscript()
    }

    private val watch =
        object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                // Claude can fold a prompt sent mid-task into that task, with no answer of its own.
                if (link?.foldsPrompts == true && localTurns > 0 && doneAt > 0 && lastEvent <= doneAt && now - doneAt > 4000) {
                    localTurns = 0
                    doneAt = 0
                    settle()
                }
                // Nothing at all since the prompt: OpenCode out of its free quota leaves a prompt hanging without a word.
                if (localTurns > 0 && !heardBack && now - asked > SILENT_MS && notice == null) silent(R.string.voice_no_answer)
                if (localTurns > 0 && now - lastEvent > QUIET_MS && notice == null) silent(R.string.voice_quiet)
                if (process != null) main.postDelayed(this, 1000)
            }

            /** Agents just wait when the phone is offline. */
            private fun silent(why: Int) {
                silentNotice = str(if (online()) why else R.string.voice_offline, name)
                notice = silentNotice
            }
        }

    private fun online(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun startWatch() {
        main.removeCallbacks(watch)
        main.postDelayed(watch, 1000)
    }

    private fun saveTranscript() {
        val a = agent ?: return
        writeLines(transcriptFile(a.bin), transcript)
    }

    private fun saveSession(busy: Boolean = this.busy) {
        val a = agent ?: return
        val id = session ?: return
        writeFile(sessionFile(a.bin), json("id" to id, "at" to System.currentTimeMillis(), "busy" to busy).toString())
    }

    private fun saveSettings() =
        writeFile(
            settingsFile,
            json("agent" to agent?.bin, "approveAll" to approveAll, "typing" to typing, "language" to language, "voice" to voice, "rate" to rate.toDouble(), "sendAfter" to sendAfter).toString(),
        )

    private fun writeAtomicSync(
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

    private fun writeFile(
        file: File,
        text: String,
    ) = files.execute {
        writeAtomicSync(file, text)
    }

    private fun readJson(file: File) = runCatching { JSONObject(file.readText()) }.getOrNull()

    private fun writeLines(
        file: File,
        lines: List<Entry>,
    ) = writeFile(file, JSONArray(lines.takeLast(200).map { it.persisted() }).toString())

    private fun readLines(file: File) =
        runCatching { JSONArray(file.readText()).objects().map(::readEntry) }.getOrNull().orEmpty()

    companion object {
        private const val TAG = "voice"

        internal data class PreviousSessionPayload(
            val sessionId: String,
            val followKey: String?,
            val lines: List<Entry>,
        )

        internal fun readVerifiedPreviousSession(
            dir: File,
            bin: String,
        ): PreviousSessionPayload? {
            val prev = runCatching { JSONObject(File(dir, "previous-session-$bin.json").readText()) }.getOrNull() ?: return null
            val last = prev.optString("id").ifEmpty { null } ?: return null
            val raw = runCatching { File(dir, "previous-transcript-$bin.json").readText() }.getOrNull()
            if (AgentHub.verifyTranscriptPair(prev, raw) == TranscriptPairStatus.Mismatch) return null
            val lines = raw?.let { runCatching { JSONArray(it).objects().map(::readEntry) }.getOrNull() }.orEmpty()
            val followKey = prev.optString("followKey").takeIf { it.matches(AgentHub.FOLLOW_KEY_REGEX) }
            return PreviousSessionPayload(last, followKey, lines)
        }

        internal fun resumePreviousIntoHub(
            dir: File,
            bin: String,
            hub: AgentHub,
            onVerified: () -> Unit = {},
        ): Boolean {
            val verified = readVerifiedPreviousSession(dir, bin) ?: return false
            onVerified()
            hub.setSessionId(bin, verified.sessionId, verified.lines, followKey = verified.followKey)
            return true
        }

        /**
         * An agent's error that it isn't signed in: Claude's "Not logged in", Grok's "Authentication required", Hermes's
         * "not connected to any AI provider yet".
         */
        private val LOGIN = Regex("log ?in|sign ?in|authenticat|api key|credential|not connected to any (ai )?provider", RegexOption.IGNORE_CASE)

        /**
         * Hermes answers "⚠️ Hermes is not connected to any AI provider yet. Run `hermes model`…" and then fails with
         * just "admitted_turn_failed".
         */
        internal fun failure(
            error: String,
            said: String,
        ): String {
            if (LOGIN.containsMatchIn(error)) return error
            val line = said.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return error
            val sentence = line.split(SENTENCE_END, limit = 2).first()
            return if (LOGIN.containsMatchIn(sentence)) sentence else error
        }

        private val SENTENCE_END = Regex("(?<=[.!?])\\s+")

        internal fun needsLogin(notice: String) = LOGIN.containsMatchIn(notice)

        internal fun formatStep(
            context: Context,
            act: Act,
        ): String =
            if (act.verb == Act.Verb.Tool) {
                act.what.ifEmpty { context.getString(R.string.voice_step_tool) }
            } else {
                context.getString(STEP.getValue(act.verb), act.what)
            }

        private val STEP =
            mapOf(
                Act.Verb.Run to R.string.voice_step_run,
                Act.Verb.Read to R.string.voice_step_read,
                Act.Verb.Write to R.string.voice_step_write,
                Act.Verb.Edit to R.string.voice_step_edit,
                Act.Verb.Delete to R.string.voice_step_delete,
                Act.Verb.Search to R.string.voice_step_search,
                Act.Verb.SearchWeb to R.string.voice_step_web,
                Act.Verb.Subtask to R.string.voice_step_subtask,
                Act.Verb.Plan to R.string.voice_step_plan,
            )
        private val DOES =
            mapOf(
                Act.Verb.Run to R.string.voice_do_run,
                Act.Verb.Read to R.string.voice_do_read,
                Act.Verb.Write to R.string.voice_do_write,
                Act.Verb.Edit to R.string.voice_do_edit,
                Act.Verb.Delete to R.string.voice_do_delete,
                Act.Verb.Search to R.string.voice_do_search,
                Act.Verb.SearchWeb to R.string.voice_do_web,
                Act.Verb.Subtask to R.string.voice_do_subtask,
                Act.Verb.Plan to R.string.voice_do_plan,
                Act.Verb.Tool to R.string.voice_do_tool,
            )

        internal fun withAttachments(
            said: String,
            parts: List<Attachment>,
        ): String {
            if (parts.isEmpty()) return said
            val lines = mutableListOf<String>()
            for (a in parts) {
                when (a) {
                    is Attachment.Picture -> lines += "[Пользователь прикрепил изображение: ${a.guestPath} — посмотри его.]"
                    is Attachment.Pasted -> {
                        // Longer than any run of backticks in it, so a code block inside doesn't end the fence.
                        val fence = "`".repeat(maxOf(3, (Regex("`+").findAll(a.text).maxOfOrNull { it.value.length } ?: 0) + 1))
                        lines += "[Пользователь вставил текст:]\n$fence\n${a.text}\n$fence"
                    }
                }
            }
            if (said.isNotEmpty()) lines += said
            return lines.joinToString("\n\n")
        }

        internal fun said(lines: List<Entry>) = lines.any { it.who == "you" || it.who == "you-image" }

        private const val MAX_PICTURES = 30

        const val DEFAULT_RATE = 1f

        val SEND_AFTER = listOf(0L, 1_000L, 2_000L, 4_000L)

        const val DEFAULT_SEND_AFTER = 0L
        const val IDLE_STOP_MS = 10 * 60_000L
        const val RESUME_MS = 12 * 3_600_000L
        const val QUIET_MS = 120_000L
        const val SILENT_MS = 45_000L
        private const val REMIND_EVERY = 5
        private const val VOICE_REMINDER = "Это по-прежнему голосовой разговор: отвечай кратко."
        private const val TYPING_NOTE =
            "Пользователь переключился на ввод текста: он печатает и читает ответы с экрана, вслух сейчас ничего не " +
                "озвучивается. Можно отвечать чуть подробнее, но обычным текстом без markdown."
        private const val TALKING_NOTE = "Пользователь снова говорит голосом: ответы озвучиваются. Держи их короткими и разговорными."
        private val SENTENCE = Regex("[.!?:;](\\s|$)|\\n")
        /*
         * Yes and no to a question, in the screen's languages, as speech-to-text writes them. Not \W or \b: Android's
         * ICU counts CJK as word characters and the JVM doesn't, and Chinese has no word breaks to find anyway.
         */
        private const val EDGE = "[\\s\\p{P}]*"

        /** How an Arabic word in -an ends, as speech-to-text writes it: a bare alef, or with the tanween before or after it. */
        private const val AN = "(?:ا\\u064B?|\\u064Bا)"

        /** Persian ی and ک, or the Arabic letters speech-to-text may write for them. */
        private const val Y = "[یي]"
        private const val K = "[کك]"

        /** Inside a Persian compound (نمی‌خوام): a half-space, a space or nothing. */
        private const val ZW = "[\\u200C ]?"

        /** تأیید as it's spelled: تأیید, تایید, تائید. */
        private const val TAYID = "ت[أا][یيئ]${Y}د"

        /**
         * After an Arabic yes that is also the first word of Persian sentences: not when a Persian sentence goes on,
         * told by a letter only Persian has before any punctuation ("تمام فایل‌ها…" is all files, "موافق نیستم" I don't agree).
         */
        private const val NOT_PERSIAN = "(?!\\s+[^\\p{P}]*[پچژگکی\\u200C])"
        internal val YES =
            Regex(
                "^$EDGE(?:(?:yes|yeah|yep|sure|ok|okay|allow|allowed|approve|go ahead|do it|go|fine|alright|please do|" +
                    "ja|klar|si|sí|vale|claro|oui|ouais|d'accord|d’accord|vas-y|vas y|bien sûr|sim|pode|ya|iya|boleh|oke|да|конечно|давай|хорошо|ладно|можно|" +
                    "звісно|гаразд|добре|можна|evet|tamam|tamamdır|olur|tabii|tabi|elbette|onayla|onaylıyorum|izin ver|devam et|sì|certo|certamente|va bene|d'accordo|d’accordo|vai pure|procedi|fallo|consenti|autorizza|" +
                    // Vietnamese; capitals listed where speech-to-text may start with one (no UNICODE_CASE).
                    "vâng|ừ|Ừ|ừm|Ừm|dạ được|đồng ý|Đồng ý|cho phép|làm đi|tiếp tục|được rồi|Được rồi|chắc chắn rồi)(?![\\p{L}\\p{N}])" +
                    // Vietnamese yes, but only alone: "có thể…" (can …) and "được…" start other sentences.
                    "|(?:có|Có|được|Được|dạ|Dạ)(?=$EDGE$)" +
                    // Arabic, with the spellings speech-to-text gives a hamza (أ ا إ). The letter check after it keeps
                    // "نعمل…" (we work …) and "تماما…" from counting as نعم and تمام.
                    "|(?:نعم|[أاإ]يو[هةا]|موافق$NOT_PERSIAN|[أا]وافق|تمام$NOT_PERSIAN|حسن$AN|طيب|ماشي|[أا]كيد|بالت[أا]كيد|طبع$AN|بالطبع|تفضل|[أاإ]سمح|سماح|السماح|مسموح|" +
                    "[أا]وكي|[أا]وكيه|[أا]وك|[اإ]فعلها|[اإ]فعل ذلك|[اإ]فعل هذا|نفذ ذلك|نفذه|نفذها|لا ب[أا]س|لا مانع|لا مشكل[ةه])(?![\\p{L}\\p{N}])" +
                    // Arabic yes, but only alone: "أجل المهمة" (postpone the task), "ممكن…" (could you …), "تابع…" and
                    // "افعل…" start other sentences.
                    "|(?:[أا]جل|ممكن|جيد|صح|صحيح|تابع|[أا]كمل|كمل|[اإ]ستمر|[اإ]فعل|نفذ|[إاأ]ي|[إا]يه|[آأا]ه|يلا|هيا)(?=$EDGE$)" +
                    // Persian, with ی / ي, ک / ك and the half-space as speech-to-text writes them.
                    "|(?:بله|بل$Y|[آا]ره|[آا]ر$Y|باشه|باشد|حتم$AN|او$K$Y|او$K${Y}ه|ا$K$Y|قبوله|قبول دارم|قبول م$Y$ZW${K}نم|موافقم|" +
                    "$TAYID م$Y$ZW${K}نم|$TAYID شد|$TAYID${K}ن|$TAYID ${K}ن|اجازه بده|اجازه م$Y${ZW}ده?م|اجازه دادم|مجازه|مجاز است|" +
                    "انجام بده|انجامش بده|اجرا ${K}ن|اجراش ${K}ن|ادامه بده|شروع ${K}ن|بزن بر${Y}م|بفرما|بفرما[یيئ]${Y}د|" +
                    "درسته|خوبه|عال${Y}ه|حله|مش${K}ل$Y ن${Y}ست|اش${K}ال$Y ندار[هد]|ع${Y}ب$Y ندار[هد]|مانع$Y ندار[هد]|چرا ${K}ه نه)(?![\\p{L}\\p{N}])" +
                    // Persian yes, but only alone: the "not" comes after these ("اجازه نده" don't allow, "قبول نمی‌کنم",
                    // "تایید نکن"), "البته که نه" is of course not, and "برو به…" (go to …) starts another sentence.
                    "|(?:اجازه|مجاز|قبول|$TAYID|البته|انجام|ادامه|اجرا|درست|خوب|عال$Y|برو|ب${K}ن)(?=$EDGE$)" +
                    // Ukrainian yes, but only alone: a Russian sentence often starts with it ("so, …").
                    "|так(?=$EDGE$)" +
                    "|是|好|可以|行|对|嗯|はい|ええ|うん|いいよ|どうぞ|お願い)",
                RegexOption.IGNORE_CASE,
            )
        internal val NO =
            Regex(
                "^$EDGE(?:no|nope|deny|don't|do not|stop|cancel|never mind|nevermind|nein|non|não|nao|tidak|jangan|" +
                    "non merci|annule|arrête|laisse tomber|pas question|" +
                    // Turkish İ has no lower case match without UNICODE_CASE, so both are listed.
                    "no grazie|annulla|lascia perdere|lascia stare|non farlo|fermati|assolutamente no|" +
                    "hayır|hayır teşekkürler|yok|olmaz|istemiyorum|İstemiyorum|gerek yok|iptal|iptal et|İptal|İptal et|dur|vazgeç|boş ver|yapma|" +
                    "không|không cần|không được|không, cảm ơn|thôi|thôi khỏi|khỏi|hủy|hủy bỏ|đừng|Đừng|đừng làm|Đừng làm|dừng lại|bỏ qua|" +
                    "nggak|gak|enggak|нет|не надо|не нужно|стоп|отмена|ні|не треба|скасуй|" +
                    // Arabic, with the spellings speech-to-text gives a hamza (أ ا إ), ة / ه and ى / ي.
                    "لا|ل[أا]ء?|كلا|لا،? شكر$AN|[إاأ]لغاء|[أا]لغ[يه]?|[أا]لغها|توقف|قف|وقف|[أا]وقف|[أا]وقفه|[أا]وقفها|كف[ىي]|كفاي[ةه]|" +
                    "لا تفعل|لا تفعل ذلك|لا تفعل هذا|لا تفعلها|لا تنفذ|لا تنفذه|لا تنفذها|لا تسمح|لا [أا]ريد|لا [أا]وافق|غير موافق|[أا]رفض|رفض|مرفوض|ممنوع|" +
                    "لا داعي|لا يهم|[اإ]نس[ىي]?|[اإ]نس[ىي]? ال[أا]مر|دعك من ذلك|دعك من هذا|خلاص|بلاش|" +
                    // Persian, with ی / ي, ک / ك and the half-space as speech-to-text writes them. توقف is in the Arabic.
                    "نه|نه نه|نه[،,]? ممنون|نه[،,]? مرس$Y|نه[،,]? متش${K}رم|نخ${Y}ر|نه خ${Y}ر|لغو|لغو ${K}ن|لغوش ${K}ن|${K}نسل|${K}نسل ${K}ن|${K}نسلش ${K}ن|" +
                    "متوقف ${K}ن|متوقفش ${K}ن|متوقف شو|وا${Y}سا|وا${Y}ستا|ا${Y}ست|ب[ایي]?${Y}ست|بس ${K}ن|بسه|بس است|${K}اف${Y}ه|${K}اف$Y است|" +
                    "ن${K}ن|ا${Y}ن ${K}ار رو ن${K}ن|ا${Y}ن ${K}ار را ن${K}ن|انجام نده|انجامش نده|اجرا ن${K}ن|اجراش ن${K}ن|ادامه نده|اجازه نده|اجازه نم$Y${ZW}ده?م|اجازه ن${Y}ست|مجاز ن${Y}ست|" +
                    "نم$Y${ZW}خواه?م|لازم ن${Y}ست|ن${Y}از$Y? ن${Y}ست|موافق ن${Y}ستم|مخالفم|قبول ن${Y}ست|قبول ن${K}ن|قبول نم$Y$ZW${K}نم|$TAYID ن${K}ن|$TAYID نم$Y$ZW${K}نم|" +
                    "رد|رد ${K}ن|ردش ${K}ن|رد م$Y$ZW${K}نم|ب$Y${ZW}خ${Y}ال|ب$Y${ZW}خ${Y}الش|ب$Y${ZW}خ${Y}ال شو|ب$Y${ZW}خ${Y}الش شو|ولش|ولش ${K}ن|مهم ن${Y}ست|فراموشش ${K}ن|فراموش ${K}ن|" +
                    "ه${Y}چ$Y|اصل$AN|ابد$AN|هرگز|به ه${Y}چ وجه|" +
                    "不要|不用|不行|不|别|算了|いいえ|いや|だめ|ダメ|やめて|キャンセル)$EDGE$",
                RegexOption.IGNORE_CASE,
            )

        internal val ALWAYS =
            Regex(
                "^$EDGE(?:(?:yes|yeah|yep|sure|ok|okay|ja|si|sí|sì|certo|oui|sim|ya|iya|да|так|evet|tamam|có|Có|vâng|ừ|Ừ|được|Được|نعم|[أا]جل|[أاإ]يو[هةا]|موافق|تمام|طيب|[أا]وكي|بله|[آا]ره|باشه|حتم$AN|البته|او$K$Y)$EDGE|(?:是|好|はい)$EDGE)?" +
                    "(?:allow always|always|immer|siempre|toujours|sempre|selalu|всегда|завжди|总是|始终|一直|永远|いつも|常に|ずっと|her zaman|hep|daima|consenti sempre|luôn luôn|luôn cho phép|cho phép luôn|luôn|" +
                    // Arabic: دائما with ئ or ي, and "allow always" in the orders it is said.
                    "(?:(?:[أاإ]سمح|[أاإ]سمح به|[أاإ]سمح بذلك|السماح|سماح)$EDGE)?دا[ئي]م$AN|سماح دائم|دوم$AN|على الدوام|في كل مر[ةه]|كل مر[ةه]|" +
                    // Persian: همیشه, the card's word, and "allow always" in the orders it is said. دائما is in the Arabic.
                    "(?:(?:اجازه بده|اجازه|مجاز)$EDGE)?(?:برا$Y )?هم${Y}شه|اجازه هم${Y}شگ$Y|هم${Y}شگ$Y|همواره|هر بار|هر دفعه|دا\\u06CCم$AN)" +
                    "(?:$EDGE(?:allow it|allow|erlauben|autoriser|izin ver|consenti|autorizza|cho phép|[أاإ]سمح|[أاإ]سمح به|[أاإ]سمح بذلك|السماح|سماح|مسموح|اجازه بده|اجازه م$Y${ZW}ده?م|اجازه|مجاز|مجازه|مجاز است|مجاز باشه|مجاز باشد|允许|許可))?$EDGE$",
                RegexOption.IGNORE_CASE,
            )

        private fun hasUnclosedOpenUiFence(s: String): Boolean {
            var inOpenUi = false
            var fenceChar = '`'
            var fenceLen = 3
            for (line in s.lines()) {
                val trimmed = line.trim()
                if (inOpenUi) {
                    if (trimmed.length >= fenceLen && trimmed.all { it == fenceChar }) inOpenUi = false
                    continue
                }
                val match = Regex("""^\s*(`{3,}|~{3,})\s*(openui(?:-lang)?)\b.*$""", RegexOption.IGNORE_CASE).matchEntire(line)
                if (match != null) {
                    fenceChar = match.groupValues[1][0]
                    fenceLen = match.groupValues[1].length
                    inOpenUi = true
                }
            }
            return inOpenUi
        }

        private val price = Regex("""(?<![\d.,])(\d+(?:[ \u00a0\u202f]\d{3})*)\s*₽""")
        private val clockTime = Regex("""(?<![\d:])([01]?\d|2[0-3]):([0-5]\d)(?![\d:])""")

        private fun counted(digits: String, one: String, few: String, many: String): String {
            val n = digits.takeLast(2).toInt()
            val word = when {
                n in 11..14 -> many
                n % 10 == 1 -> one
                n % 10 in 2..4 -> few
                else -> many
            }
            return "$digits $word"
        }

        private fun pronounce(text: String): String {
            if ('₽' !in text && text.none { it in 'А'..'я' }) return text
            val amounts = price.replace(text) { match ->
                counted(match.groupValues[1].filter(Char::isDigit), "рубль", "рубля", "рублей")
            }
            return clockTime.replace(amounts) { match ->
                val hours = counted(match.groupValues[1].toInt().toString(), "час", "часа", "часов")
                val minutes = match.groupValues[2].toInt()
                if (minutes == 0) hours else hours + " " + counted(minutes.toString(), "минута", "минуты", "минут")
            }
        }

        fun spokenText(s: String): String =
            dev.omalauncher.ui.home.stripOpenUiBlocks(s)
                .replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), " ")
                .replace(Regex("~~~.*?~~~", RegexOption.DOT_MATCHES_ALL), " ")
                .replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")
                .replace(Regex("https?://\\S+"), "ссылка")
                .replace(Regex("[*_#`>|~]"), "")
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .joinToString(" ")
                .let(::pronounce)
    }
}
