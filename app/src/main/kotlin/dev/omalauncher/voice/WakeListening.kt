package dev.omalauncher.voice

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import dev.omalauncher.digitalassistant.vis.AssistantRoleHelper
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal class WakeHandoff(
    val id: Long,
    val options: VoiceOptions,
    private val app: App,
    private val finishRequested: AtomicBoolean = AtomicBoolean(),
    private val microphone: RecordingStop? = null,
) {
    private val tab = app.runtime.agentHub.activeTab
    private val target = tab?.let { VoiceSession.AssistantTarget(it) }
    private var receiver: ((String?) -> Unit)? = null
    private var onProgress: ((Float, String) -> Unit)? = null
    private var level = 0f
    private var preview = ""
    private var complete = false
    private var result: String? = null
    private var consumed = false
    val showing get() = receiver != null
    val canAttach get() = !showing && !consumed
    val guarded = options.checks(VoiceSource.Assistant)
    var needsReview = false
        private set
    var denied = false
        private set

    fun current() = app.voiceUnlocked() && options == AssistantVoice.options(app) &&
        tab === app.runtime.agentHub.activeTab && target?.isCurrent(app.runtime.agentHub) != false &&
        app.hasPermission(Manifest.permission.RECORD_AUDIO) && AssistantRoleHelper.isDefaultAssistant(app)

    fun attach(progress: ((Float, String) -> Unit)? = null, deliver: (String?) -> Unit) {
        if (!canAttach) return
        receiver = deliver
        onProgress = progress
        if (!complete) progress?.invoke(level, preview)
        drain()
    }

    fun progress(volume: Float, text: String) {
        if (complete || consumed || finishRequested.get()) return
        if (!guarded && text != preview && !current()) return WakeListening.cancel(this)
        level = volume.coerceIn(0f, 1f)
        preview = if (guarded) "" else text
        onProgress?.invoke(level, preview)
    }

    val canSend get() = !complete && !consumed && (guarded || preview.isNotBlank())

    fun finishSpeech() {
        if (!complete && !consumed) {
            finishRequested.set(true)
            microphone?.request()
        }
    }

    fun finish(command: String?, score: Double?, draft: String? = null) {
        if (complete || consumed) return
        complete = true
        preview = ""
        onProgress = null
        needsReview = command == null && !guarded && !draft.isNullOrBlank()
        val valid = (if (needsReview) draft else command)?.takeIf { current() }
        denied = valid != null && guarded && !AssistantVoice.accepts(options, score)
        result = valid?.takeUnless { denied }
        drain()
    }

    fun cancel() {
        microphone?.request()
        denied = false
        preview = ""
        onProgress = null
        result = null
        complete = true
        drain()
        consumed = true
    }

    private fun drain() {
        val deliver = receiver ?: return
        if (!complete || consumed) return
        consumed = true
        receiver = null
        WakeListening.consumed(this)
        deliver(result?.takeIf { current() })
        result = null
    }
}

internal object WakeListening {
    const val EXTRA = "dev.omalauncher.WAKE_REQUEST"
    private val main = Handler(Looper.getMainLooper())
    var running by mutableStateOf(false)
        private set
    var background by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var failure by mutableIntStateOf(0)
        private set
    var pending: WakeHandoff? = null
        private set
    var visible by mutableStateOf<((WakeHandoff) -> Unit)?>(null)
    @Volatile private var generation = 0L
    private var service = java.lang.ref.WeakReference<WakeService>(null)
    private var app: App? = null
    private var microphone: RecordingStop? = null
    private var recording = false
    private var failedReading: Readout? = null
    var home = false
        private set
    var starting by mutableStateOf(false)
        private set
    private val again = Runnable { listen() }
    val status get() = when {
        starting -> R.string.voice_starting
        !running || paused -> R.string.edge_idle
        else -> R.string.edge_wake_on
    }

    fun stop() {
        running = false
        background = false
        pause()
        service.get()?.stopSelf()
        service.clear()
        app = null
        paused = false
    }

    fun stopped(owner: WakeService) {
        if (service.get() === owner) stop()
    }

    fun pause() {
        main.removeCallbacks(again)
        generation++
        microphone?.request()
        microphone = null
        recording = false
        val old = pending
        pending = null
        old?.cancel()
        paused = running
    }

    fun resume() {
        if (!running || recording || pending != null) return
        main.removeCallbacks(again)
        main.postDelayed(again, 350)
    }

    fun cancel(request: WakeHandoff) {
        if (pending !== request) return request.cancel()
        pause()
        resume()
    }

    fun consumed(request: WakeHandoff) {
        if (pending !== request) return
        pending = null
        resume()
    }

    fun allowed(context: Context) = context.declares(Manifest.permission.FOREGROUND_SERVICE) &&
        (android.os.Build.VERSION.SDK_INT < 34 || context.declares(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE)) &&
        runCatching { context.packageManager.getServiceInfo(android.content.ComponentName(context, WakeService::class.java), 0) }.isSuccess

    fun homeVisible(context: Context, visible: Boolean) {
        home = visible
        if (visible) sync(context) else if (!background && running) stop()
    }

    fun unavailable(context: Context, options: VoiceOptions): Int = when {
        options.revision < 0 -> R.string.edge_storage
        !Profile.Wake.exists(context) -> R.string.edge_word_hint
        !AssistantRoleHelper.isDefaultAssistant(context) -> R.string.digital_assistant_subtitle_inactive
        !context.hasPermission(Manifest.permission.RECORD_AUDIO) -> R.string.prompt_speech_mic_permission
        options.area != WakeArea.Home && !allowed(context) -> R.string.edge_no_background
        options.assistant.asr(context, options.assistant.locale(java.util.Locale.getDefault())) == null -> R.string.edge_need_asr
        else -> 0
    }

    fun sync(context: Context) {
        val application = context.applicationContext as App
        failure = 0
        if (!Profile.Wake.exists(application) || !AssistantVoice.wakeEnabled(application)) return stop()
        val options = AssistantVoice.options(application)
        failure = unavailable(application, options)
        if (failure != 0 || !options.area.listens(home, application.voiceUnlocked()) ||
            application.runtime.mainDeviceControlActive) return stop()
        val needsService = options.area != WakeArea.Home
        if (running && background == needsService) return
        if (running) stop()
        if (!needsService) return start(application, null)
        if (starting) return
        starting = true
        try {
            application.startForegroundService(Intent(application, WakeService::class.java).setAction(WakeService.START))
        } catch (_: RuntimeException) {
            startFailed()
        }
    }

    fun startFailed() {
        starting = false
        failure = R.string.edge_no_background
    }

    fun serviceReady(owner: WakeService): Boolean {
        starting = false
        val application = owner.application as App
        val options = AssistantVoice.options(application)
        if (!AssistantVoice.wakeEnabled(application) || options.area == WakeArea.Home ||
            !options.area.listens(false, application.voiceUnlocked()) || application.runtime.mainDeviceControlActive ||
            unavailable(application, options) != 0) return false
        if (!running) start(application, owner)
        return running && service.get() === owner
    }

    private fun start(application: App, owner: WakeService?) {
        app = application
        service = java.lang.ref.WeakReference(owner)
        background = owner != null
        failure = 0
        running = true
        listen()
    }

    private fun listen() {
        val context = app ?: return
        if (!running || recording || pending != null) return
        val options = AssistantVoice.options(context)
        if (!AssistantVoice.wakeEnabled(context) || background != (options.area != WakeArea.Home) ||
            !options.area.listens(home, context.voiceUnlocked()) || context.runtime.mainDeviceControlActive) return stop()
        failure = unavailable(context, options)
        if (failure != 0) return stop()
        val dir = options.assistant.asr(context, options.assistant.locale(java.util.Locale.getDefault())) ?: return stop()
        val speaker = context.runtime.speaker
        val reading = speaker.interruptible
        if (!speaker.speaking) failedReading = null
        if (Speech.busy() || speaker.speaking && (reading == null || failedReading === reading || !context.voiceUnlocked())) {
            paused = true
            return resume()
        }
        val id = ++generation
        val recorder = RecordingStop()
        microphone = recorder
        recording = true
        paused = false
        val unlocked = context.voiceUnlocked()
        val interrupted = AtomicBoolean()
        val finishRequested = AtomicBoolean()
        var incomplete: String? = null
        fun alive() = id == generation && context.hasPermission(Manifest.permission.RECORD_AUDIO) &&
            context.voiceUnlocked() == unlocked && options.area.listens(home, unlocked) &&
            (if (interrupted.get()) !speaker.speaking else speaker.readout === reading)
        captureThread.execute {
            val result = runCatching {
                val profile = checkNotNull(Profile.Wake.load(context))
                detect(
                    context, dir, profile, options, ::alive, unlocked,
                    record = { consume -> recordVoice(context, reading != null, recorder, block = consume) },
                    finishRequested = finishRequested::get,
                    onIncomplete = { incomplete = it },
                    progress = { level, preview ->
                        main.post {
                            if (generation == id) pending?.takeIf { it.id == id }?.progress(level, preview)
                        }
                    },
                ) {
                    main.post {
                        if (alive() && AssistantRoleHelper.isDefaultAssistant(context)) {
                            if (reading != null) {
                                if (speaker.interruptible !== reading || reading.echoesWakeWord(profile.word)) return@post
                                interrupted.set(true)
                                if (reading.reply) context.runtime.voice.stopReading() else speaker.stop()
                            }
                            if (unlocked) activate(context, id, options, finishRequested) else service.get()?.notifyLocked()
                        }
                    }
                }
            }
            main.post {
                if (id != generation) return@post
                microphone = null
                recording = false
                if (result.isFailure && reading != null && !interrupted.get()) {
                    failedReading = reading
                    paused = true
                    resume()
                } else if (result.isFailure) {
                    failure = R.string.edge_mic
                    stop()
                } else {
                    val (text, score) = result.getOrThrow()
                    val command = text?.takeUnless { interrupted.get() && (stopReadingOnly(it) || reading?.echoes(it) == true) }
                    pending?.takeIf { it.id == id }?.finish(command.takeIf { alive() }, score, incomplete.takeIf { alive() && !interrupted.get() })
                    resume()
                }
            }
        }
    }

    private fun activate(context: App, id: Long, options: VoiceOptions, finishRequested: AtomicBoolean) {
        if (pending != null) return
        val request = WakeHandoff(id, options, context, finishRequested, microphone)
        pending = request
        val show = visible
        if (show != null) show(request)
        else if (OmalauncherVoiceInteractionService.current()?.requestWake(id) != true) {
            failure = R.string.digital_assistant_subtitle_inactive
            return stop()
        }
        main.postDelayed({
            if (pending === request && !request.showing) {
                failure = R.string.edge_failed
                stop()
            }
        }, 3000)
    }

    internal fun detect(
        context: Context,
        dir: File,
        profile: VoiceProfile,
        options: VoiceOptions,
        alive: () -> Boolean,
        unlocked: Boolean,
        record: ((FloatArray) -> Boolean) -> Unit = { recordVoice(context, false, block = it) },
        finishRequested: () -> Boolean = { false },
        onIncomplete: (String) -> Unit = {},
        progress: (Float, String) -> Unit = { _, _ -> },
        activate: () -> Unit,
    ): Pair<String?, Double?> {
        val frames = mutableListOf<FloatArray>()
        val pcm = mutableListOf<FloatArray>()
        var silence = 0
        var ticks = 0
        var decoder: EdgeDecoder? = null
        var finalized = false
        val result = WakeTranscript(profile.word)
        val announced = AtomicBoolean()
        val audio = if (unlocked && options.checks(VoiceSource.Assistant)) FloatArray(512 * 1900) else null
        var length = 0
        var quiet = 0
        try {
            record recordVoice@{ chunk ->
                if (!alive()) return@recordVoice false
                val current = decoder
                if (current != null) {
                    if (audio != null && length + chunk.size <= audio.size) {
                        chunk.copyInto(audio, length)
                        length += chunk.size
                    }
                    current.push(chunk)
                    ticks++
                    val volume = chunk.energy()
                    if (!result.activated && !result.done) {
                        silence = if (volume < 0.003f) silence + 1 else 0
                        if (silence >= 18 || ticks >= 140) {
                            current.finish()
                            finalized = true
                            if (!alive() || !unlocked || !result.continueAfterWake()) return@recordVoice false
                            current.reset()
                            finalized = false
                        }
                    }
                    if (unlocked && result.activated && !result.done) {
                        quiet = if (volume < 0.003f) quiet + 1 else 0
                        if (ticks % 2 == 0) {
                            progress((volume * 9f).coerceIn(0f, 1f), if (audio == null) result.preview else "")
                        }
                        if (finishRequested()) return@recordVoice false
                    }
                    if (result.activated && !unlocked) return@recordVoice false
                    if (result.done || (audio != null && ticks >= 1900)) return@recordVoice false
                    if (!result.activated) return@recordVoice ticks < 320
                    return@recordVoice quiet < 1900
                }
                val quietChunk = chunk.energy() < 0.003f
                silence = if (quietChunk) silence + 1 else 0
                if (silence >= 8) {
                    pcm.clear()
                    frames.clear()
                    return@recordVoice true
                }
                if (quietChunk && pcm.isEmpty()) return@recordVoice true
                pcm.add(chunk.copyOf())
                frames.add(runCatching { WakeTemplates.frame(chunk) }.getOrElse { FloatArray(16) })
                if (frames.size > 90) {
                    frames.removeAt(0)
                    pcm.removeAt(0)
                }
                if (!quietChunk && frames.size % 2 == 0 && profile.samples.count { WakeTemplates.matches(it, frames) } >= 2) {
                    asrTiming("wake-matched")
                    val engine = AssistantAsr.load(context, dir, unlocked) { id, text, final ->
                        result.accept(id, text, final)
                        if (result.activated && announced.compareAndSet(false, true)) activate()
                    }.get()
                    decoder = engine
                    pcm.forEach(engine::push)
                    pcm.clear()
                }
                alive()
            }
            if (!alive()) return null to null
            if (!finalized) decoder?.finish()
            val command = result.command?.takeIf { unlocked }
            if (unlocked && audio == null && command == null && result.preview.isNotBlank()) onIncomplete(result.preview)
            val score = if (command != null && audio != null) {
                val cut = audio.copyOf(length)
                try { OwnerVoice.score(context, cut, options.binding) } finally { cut.fill(0f) }
            } else null
            return command to score
        } finally {
            audio?.fill(0f)
            decoder?.close()
        }
    }
}

internal class WakeService : Service() {
    private var ongoing: Notification.Builder? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && (intent.action == STOP || intent.action == null)) {
            AssistantVoice.setWakeEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if ((intent != null && intent.action != START) || !WakeListening.allowed(this) || !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            WakeListening.startFailed()
            stopSelf()
            return START_NOT_STICKY
        }
        val channel = "edge-mic"
        val label = getString(R.string.edge_wake)
        val area = if (AssistantVoice.options(this).area == WakeArea.Locked) R.string.edge_locked else R.string.edge_background
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(channel, label, NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, WakeService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label).setContentText(getString(area)).setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.voice_stop), stop).build())
            .setOnlyAlertOnce(true).also { ongoing = it }.build()
        try {
            startForeground(5862, notification)
            if (WakeListening.serviceReady(this)) return START_STICKY
        } catch (_: RuntimeException) {
            WakeListening.startFailed()
        }
        stopSelf()
        return START_NOT_STICKY
    }

    fun notifyLocked() {
        val builder = ongoing ?: return
        val notices = getSystemService(NotificationManager::class.java)
        if (notices.areNotificationsEnabled()) {
            startForeground(5862, builder.setContentText(getString(R.string.edge_unlock)).build())
            Handler(Looper.getMainLooper()).postDelayed({
                if (ongoing === builder && WakeListening.running) {
                    startForeground(5862, builder.setContentText(getString(R.string.edge_locked)).build())
                }
            }, 5000)
        }
    }

    override fun onDestroy() {
        ongoing = null
        WakeListening.stopped(this)
        super.onDestroy()
    }

    companion object {
        const val START = "dev.omalauncher.START_WAKE"
        const val STOP = "dev.omalauncher.STOP_WAKE"
    }
}
