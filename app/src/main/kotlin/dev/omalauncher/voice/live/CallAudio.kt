package dev.omalauncher.voice.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioDeviceCallback
import android.os.Handler
import android.os.Looper
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.SystemClock
import dev.omalauncher.voice.PlaybackEnvelope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.concurrent.thread

internal fun fitsPlaybackBuffer(end: Long, heard: Long) = end - heard <= 24_000L * 120

internal fun firstAudibleSample(pcm: ByteArray): Int {
    for (i in 0 until pcm.size - 1 step 2) {
        val sample = (pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)
        if (sample !in -64..64) return i / 2
    }
    return -1
}

private fun headsetSignal(type: Int?) = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "mic-bluetooth"
    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "mic-wired"
    AudioDeviceInfo.TYPE_USB_HEADSET -> "mic-usb"
    else -> null
}

internal fun headsetIndex(selected: Int?, available: List<Int>, speakerRequested: Boolean): Int? {
    if (speakerRequested || headsetSignal(selected) != null) return null
    if (selected != null && selected != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE &&
        selected != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return null
    return available.indices.singleOrNull { headsetSignal(available[it]) != null }
}

private val audioStartup = Mutex()

internal class CallAudio(
    private val context: Context,
    engine: RealtimeVoiceEngine,
    private val failure: () -> Unit,
    private val signal: (String) -> Unit,
    private val mayRecord: () -> Boolean,
    private val routeLost: () -> Unit,
) : AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attrs).setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener(::focusChanged, Handler(Looper.getMainLooper())).build()
    @Volatile private var enabled = false
    @Volatile var captureStarted = false
        private set
    @Volatile var interrupted = false
        private set

    fun enableInput() {
        enabled = true
    }

    private fun focusChanged(change: Int) {
        if (!focused) return
        if (change == AudioManager.AUDIOFOCUS_LOSS || change < 0 && manager.mode == AudioManager.MODE_IN_CALL) {
            outputLock.withLock { applyHoldAction(hold.onFocusLost()) }
            signal("focus-lost")
            return
        }
        val pause = change < 0
        if (pause == interrupted) return
        var ok = true
        outputLock.withLock {
            capture.withLock {
                interrupted = pause
                captureEpoch++
                input.mute(pause || muted || silenced)
                if (!pause) stateChanged.signalAll()
            }
            ok = applyHoldAction(hold.onFocusPaused(pause))
            outputChanged.signalAll()
        }
        if (!ok) return
        signal(if (pause) "focus-paused" else "focus-resumed")
    }
    private val envelope = PlaybackEnvelope(24000)
    private val echo = PlaybackEcho()
    private val packets = LinkedBlockingQueue<Chunk>()
    private var tail: Chunk? = null
    private class Chunk(val epoch: Int, data: ByteArray) {
        val samples = if (data.size < 960) data.copyOf(960) else data
        var size = data.size
            private set

        fun append(data: ByteArray): Boolean {
            if (data.size > samples.size - size) return false
            data.copyInto(samples, size)
            size += data.size
            return true
        }
    }
    private var routingId = 0
    private var lastHeadset = 0
    private var manualSpeaker = false
    private var observedInput: Int? = null
    @Volatile private var silenced = false
    private var recordingCallbackRegistered = false
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            if (running) updateOutput()
        }
    }
    private var registered = false
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (running && routingId != 0 && removed.any { it.id == routingId }) {
                outputLock.withLock { applyHoldAction(hold.onRouteLost()) }
                routeLost()
                if (!routeInternal(false, resumeHeld = false)) failure()
            }
        }
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (!running) return
            if (added.any { it.isSink && headsetSignal(it.type) != null }) preferHeadset()
            updateOutput()
        }
    }
    private var mic: AudioRecord? = null
    private var track: AudioTrack? = null
    private var aec: AcousticEchoCanceler? = null
    @Volatile private var focused = false
    private var previousMode = 0
    private var previousSpeaker = false
    private var routed = false
    private val outputLock = ReentrantLock()
    private val outputChanged = outputLock.newCondition()
    private val hold = OutputHold(SystemClock::elapsedRealtime)
    private var received = 0L
    private var onset = Long.MAX_VALUE

    private fun headPosition(out: AudioTrack?): Long =
        out?.playbackHeadPosition?.toLong()?.and(0xFFFFFFFFL) ?: 0L

    private fun applyHoldAction(action: OutputHold.Action): Boolean {
        if (action == OutputHold.Action.None) return true
        val out = track ?: return false
        val ok = runCatching {
            if (action == OutputHold.Action.Pause) out.pause() else out.play()
        }.isSuccess
        if (ok) {
            if (action == OutputHold.Action.Pause) level = 0f
            outputChanged.signalAll()
        } else if (running) {
            failure()
        }
        return ok
    }

    val outputEpoch: Int get() = outputLock.withLock { hold.epoch }

    val heardMs get() = outputLock.withLock {
        val head = headPosition(track)
        (head - itemStart).coerceAtLeast(0L) / 24
    }
    val audibleStart get() = outputLock.withLock { headPosition(track) > onset }

    fun beginResponse() {
        outputLock.withLock {
            itemId = ""
            itemStart = received
            itemStarts.clear()
            itemOnsets.clear()
            onset = Long.MAX_VALUE
            applyHoldAction(hold.onBeginResponse())
        }
    }

    fun holdOutput(epoch: Int): Boolean = outputLock.withLock {
        if (!running || track == null || itemStarts.isEmpty()) return false
        applyHoldAction(hold.checkTimeout())
        if (!hold.hold(epoch)) return false
        if (!applyHoldAction(OutputHold.Action.Pause)) {
            hold.onStop()
            return false
        }
        true
    }

    fun releaseOutput(epoch: Int) {
        outputLock.withLock {
            applyHoldAction(hold.release(epoch))
        }
    }

    fun playbackItems(): List<PlayedItem> = outputLock.withLock {
        val out = track ?: return emptyList()
        playedItems(itemStarts, headPosition(out), received, itemOnsets)
    }

    val playing get() = running && outputLock.withLock {
        applyHoldAction(hold.checkTimeout())
        hold.held || headPosition(track) < received
    }

    val hasPendingOutput get() = running && outputLock.withLock {
        hold.held || headPosition(track) < received
    }
    @Volatile private var muted = false
    @Volatile private var captureEpoch = 0
    private val capture = ReentrantLock()
    private val stateChanged = capture.newCondition()
    private var itemStart = 0L
    private var itemId = ""
    private val itemStarts = linkedMapOf<String, Long>()
    private val itemOnsets = mutableMapOf<String, Long>()
    @Volatile private var running = false
    @Volatile private var chunkEpoch = 0
    val input = CallInput(engine::input)
    @Volatile var level = 0f
        private set

    suspend fun start(allowed: () -> Boolean): Boolean = audioStartup.withLock {
        try {
            val speaker = withContext(Dispatchers.IO) { prepare() }
            val recorder = checkNotNull(mic)
            while (!muted) {
                val generation = captureEpoch
                withContext(Dispatchers.IO) { record(recorder) }
                if (generation == captureEpoch) break
                withContext(Dispatchers.IO) { recorder.stop() }
            }
            check(allowed())
            activate(recorder, checkNotNull(track))
            speaker
        } catch (failure: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { close() }
            throw failure
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun prepare(): Boolean {
        check(mayRecord() && manager.mode != AudioManager.MODE_IN_CALL)
        previousMode = manager.mode
        previousSpeaker = manager.isSpeakerphoneOn
        check(manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        focused = true
        currentCoroutineContext().ensureActive()
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        preferHeadset()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(24000)
        val output = AudioTrack.Builder().setAudioAttributes(attrs)
            .setAudioFormat(format.setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(4800, AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track = output
        currentCoroutineContext().ensureActive()
        val input = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(format.setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(5760, AudioRecord.getMinBufferSize(24000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))).build()
        mic = input
        input.registerAudioRecordingCallback(context.mainExecutor, recordingCallback)
        recordingCallbackRegistered = true
        currentCoroutineContext().ensureActive()
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(input.audioSessionId) }.getOrNull()
            aec?.enabled = true
        }
        output.play()
        manager.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        registered = true
        return readOutput() ?: false
    }

    private fun record(recorder: AudioRecord) {
        check(mayRecord())
        recorder.startRecording()
        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        captureStarted = true
    }

    private fun activate(input: AudioRecord, output: AudioTrack) {
        outputLock.withLock {
            if (hold.onStart() == OutputHold.Action.Pause) output.pause()
            running = true
        }
        worker {
            val bytes = ByteArray(960)
            while (running) {
                val generation = capture.withLock {
                    while (muted && running) stateChanged.await()
                    captureEpoch
                }
                if (!running) break
                val n = input.read(bytes, 0, bytes.size)
                if (!running) break
                capture.withLock {
                    if (generation == captureEpoch && !muted && !interrupted && !silenced && running) {
                        check(n > 0)
                        val pcm = if (n == bytes.size) bytes else bytes.copyOf(n)
                        if (enabled) this.input.offer(pcm, n == bytes.size && echo.filter(bytes, headPosition(output)))
                        else this.input.observeOpening(pcm)
                    }
                }
            }
        }
        worker {
            while (running) {
                val pollMs = outputLock.withLock {
                    applyHoldAction(hold.checkTimeout())
                    val remaining = hold.remainingMs()
                    if (remaining != null) minOf(20L, remaining.coerceAtLeast(1L)) else 20L
                }
                val chunk = packets.poll(pollMs, TimeUnit.MILLISECONDS)
                outputLock.withLock {
                    applyHoldAction(hold.checkTimeout())
                    if (chunk === tail) tail = null
                    if (running) level = if (hold.outputPaused) 0f else envelope.at(headPosition(output))
                }
                if (chunk != null) write(output, chunk)
            }
        }
    }

    fun mute(value: Boolean) {
        capture.withLock {
            if (muted == value) return
            captureEpoch++
            muted = value
            input.mute(value || interrupted || silenced)
            if (running) {
                val recorder = checkNotNull(mic)
                if (value) recorder.stop() else record(recorder)
            }
            stateChanged.signalAll()
        }
    }

    fun updateOutput(): Boolean? {
        if (!running) return null
        val output = readOutput()
        val recorder = mic ?: return output
        if (muted || recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) return output
        val config = recorder.activeRecordingConfiguration
        val blocked = config?.isClientSilenced == true
        if (blocked != silenced) {
            capture.withLock {
                silenced = blocked
                captureEpoch++
                input.mute(blocked || interrupted || muted)
            }
            signal(if (blocked) "mic-silenced" else "mic-restored")
        }
        val type = recorder.routedDevice?.type ?: return output
        if (observedInput != type) {
            observedInput = type
            val headset = headsetSignal(type)
            input.headset(headset != null)
            signal(headset ?: if (type == AudioDeviceInfo.TYPE_BUILTIN_MIC) "mic-phone" else "mic-other")
        }
        return output
    }

    val farField get() = observedInput == AudioDeviceInfo.TYPE_BUILTIN_MIC && speakerActive
    private var speakerActive = false

    private fun preferHeadset() {
        if (Build.VERSION.SDK_INT < 31 || manualSpeaker) return
        val selected = manager.communicationDevice
        if (headsetSignal(selected?.type) != null) return
        val available = manager.availableCommunicationDevices
        val index = headsetIndex(selected?.type, available.map { it.type }, manualSpeaker) ?: return
        if (manager.setCommunicationDevice(available[index])) {
            routed = true
            if (running) outputLock.withLock { applyHoldAction(hold.onRouteChanged(resumeHeld = true)) }
        } else signal("route-error")
    }

    private fun readOutput(): Boolean? {
        val communication = if (Build.VERSION.SDK_INT >= 31) manager.communicationDevice else null
        val output = communication ?: track?.routedDevice ?: return null
        routingId = when (output.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> 0
            else -> output.id
        }
        if (headsetSignal(output.type) != null) lastHeadset = output.id
        speakerActive = output.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        return speakerActive
    }

    private fun worker(block: () -> Unit) {
        thread(name = "PetrAudio", isDaemon = true) {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO); block() }
                .onFailure { if (running) failure() }
        }
    }

    fun route(speaker: Boolean): Boolean = routeInternal(speaker, resumeHeld = true)

    @Suppress("DEPRECATION")
    private fun routeInternal(speaker: Boolean, resumeHeld: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            val options = manager.availableCommunicationDevices
            val device = if (speaker) {
                options.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            } else {
                options.firstOrNull { it.id == lastHeadset && headsetSignal(it.type) != null }
                    ?: options.singleOrNull { headsetSignal(it.type) != null }
                    ?: options.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            }
            if (device == null || !manager.setCommunicationDevice(device)) return false
            manualSpeaker = speaker
        } else {
            manager.isSpeakerphoneOn = speaker
        }
        routingId = 0
        routed = true
        outputLock.withLock { applyHoldAction(hold.onRouteChanged(resumeHeld)) }
        return true
    }

    private fun write(output: AudioTrack, chunk: Chunk) {
        var offset = 0
        val shorts = ShortArray(480)
        val floats = FloatArray(480)
        while (running && chunk.epoch == chunkEpoch && offset < chunk.size) {
            outputLock.withLock {
                while (running && chunk.epoch == chunkEpoch) {
                    applyHoldAction(hold.checkTimeout())
                    if (!hold.outputPaused) break
                    val waitMs = hold.remainingMs()
                    if (waitMs != null) outputChanged.await(waitMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                    else outputChanged.await()
                }
            }
            if (!running || chunk.epoch != chunkEpoch) return
            val count = minOf(480, (chunk.size - offset) / 2)
            for (i in 0 until count) {
                val index = offset + i * 2
                shorts[i] = ((chunk.samples[index].toInt() and 255) or (chunk.samples[index + 1].toInt() shl 8)).toShort()
                floats[i] = shorts[i] / 32768f
            }
            val n = outputLock.withLock {
                if (!running || chunk.epoch != chunkEpoch) return
                applyHoldAction(hold.checkTimeout())
                if (hold.outputPaused) return@withLock -1
                val result = output.write(shorts, 0, count, AudioTrack.WRITE_NON_BLOCKING)
                check(result >= 0)
                echo.append(shorts, result)
                envelope.append(floats, 0, result)
                level = envelope.at(headPosition(output))
                result
            }
            if (n < 0) continue
            offset += n * 2
            if (n == 0) Thread.sleep(5)
        }
    }

    fun enqueueOrTrim(item: String, data: ByteArray): Long? = outputLock.withLock {
        if (!running || data.isEmpty() || data.size % 2 != 0) return null
        val out = track ?: return null
        val heard = headPosition(out)
        val sampleCount = data.size / 2
        val end = received + sampleCount
        if (!fitsPlaybackBuffer(end, heard)) {
            return if (itemId == item) (received - itemStart) / 24 else 0L
        }
        if (tail?.append(data) != true) {
            val chunk = Chunk(chunkEpoch, data)
            packets.add(chunk)
            tail = chunk
        }
        if (itemId != item) {
            itemId = item
            itemStart = itemStarts.getOrPut(item) { received }
        }
        val trackItem = item in itemStarts && item !in itemOnsets
        if (onset == Long.MAX_VALUE || trackItem) {
            val offset = firstAudibleSample(data)
            if (offset >= 0) {
                val frame = received + offset
                if (onset == Long.MAX_VALUE) onset = frame
                if (trackItem) itemOnsets[item] = frame
            }
        }
        received = end
        applyHoldAction(hold.onSamples(sampleCount.toLong()))
        null
    }

    fun interrupt(resume: Boolean = true): List<Pair<String, Long>>? = outputLock.withLock {
        val out = track ?: return null
        val heard = headPosition(out)
        if (itemId.isBlank()) {
            if (hold.held || hold.outputPaused || !resume) {
                interruptOutputTrack(hold, resume, out::pause, out::flush, out::play)
            } else {
                hold.onInterrupt()
            }
            outputChanged.signalAll()
            level = 0f
            return null
        }
        val truncate = unplayedAudio(itemStarts, heard, received)
        itemStarts.clear()
        itemOnsets.clear()
        chunkEpoch++
        packets.clear()
        tail = null
        echo.clear()
        interruptOutputTrack(hold, resume, out::pause, out::flush, out::play)
        outputChanged.signalAll()
        received = 0
        onset = Long.MAX_VALUE
        itemStart = 0
        itemId = ""
        envelope.clear()
        level = 0f
        truncate
    }

    @Suppress("DEPRECATION")
    override fun close() {
        outputLock.withLock {
            enabled = false
            captureStarted = false
            running = false
            hold.onStop()
            outputChanged.signalAll()
            if (recordingCallbackRegistered) runCatching { mic?.unregisterAudioRecordingCallback(recordingCallback) }
            recordingCallbackRegistered = false
            if (registered) runCatching { manager.unregisterAudioDeviceCallback(devices) }
            registered = false
            capture.withLock {
                captureEpoch++
                input.mute(true)
                stateChanged.signalAll()
            }
            chunkEpoch++
            packets.clear()
            tail = null
            echo.clear()
            itemStarts.clear()
            itemOnsets.clear()
            itemId = ""
            itemStart = 0
            received = 0
            onset = Long.MAX_VALUE
            level = 0f
            runCatching { mic?.stop() }
            runCatching { aec?.release() }
            runCatching { mic?.release() }
            mic = null
            runCatching { track?.pause(); track?.flush() }
            runCatching { track?.release() }
            track = null
            if (focused) {
                if (routed && Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice()
                else if (routed) manager.isSpeakerphoneOn = previousSpeaker
                if (manager.mode == AudioManager.MODE_IN_COMMUNICATION) manager.mode = previousMode
                manager.abandonAudioFocusRequest(focus)
                focused = false
            }
        }
    }
}

internal fun interruptOutputTrack(
    hold: OutputHold,
    resume: Boolean,
    pause: () -> Unit,
    flush: () -> Unit,
    play: () -> Unit,
) {
    if (resume) hold.onInterrupt() else hold.onStop()
    pause()
    flush()
    if (resume && !hold.outputPaused) play()
}

internal class OutputHold(
    private val now: () -> Long,
    private val maxMs: Long = MAX_HOLD_MS,
    private val maxSamples: Long = MAX_HOLD_SAMPLES,
) {
    enum class Action { None, Pause, Resume }

    var epoch: Int = 0
        private set
    var held: Boolean = false
        private set
    private var active = false
    private var focusPaused = false
    private var focusLost = false
    private var routeInvalidated = false
    private var startedAt = 0L
    private var samples = 0L

    val outputPaused: Boolean get() = focusPaused || focusLost || routeInvalidated || held

    fun onStart(): Action {
        active = true
        held = false
        routeInvalidated = false
        samples = 0L
        return if (focusPaused || focusLost) Action.Pause else Action.None
    }

    fun onBeginResponse(): Action {
        val wasPaused = outputPaused
        epoch++
        held = false
        routeInvalidated = false
        samples = 0L
        return if (active && wasPaused && !outputPaused) Action.Resume else Action.None
    }

    fun hold(expectedEpoch: Int): Boolean {
        if (!active || expectedEpoch != epoch || held || outputPaused) return false
        held = true
        startedAt = now()
        samples = 0L
        return true
    }

    fun release(expectedEpoch: Int): Action {
        if (!active || expectedEpoch != epoch || !held) return Action.None
        held = false
        samples = 0L
        return if (!outputPaused) Action.Resume else Action.None
    }

    fun onSamples(count: Long): Action {
        if (!held || count <= 0L) return Action.None
        samples += count
        return if (samples >= maxSamples || now() - startedAt >= maxMs) {
            held = false
            samples = 0L
            if (active && !outputPaused) Action.Resume else Action.None
        } else {
            Action.None
        }
    }

    fun checkTimeout(): Action {
        if (!held || now() - startedAt < maxMs) return Action.None
        held = false
        samples = 0L
        return if (active && !outputPaused) Action.Resume else Action.None
    }

    fun remainingMs(): Long? {
        if (!held || focusPaused || focusLost || routeInvalidated) return null
        return (maxMs - (now() - startedAt)).coerceAtLeast(0L)
    }

    fun onFocusPaused(paused: Boolean): Action {
        val wasPaused = outputPaused
        focusPaused = paused
        epoch++
        if (paused) {
            held = false
            samples = 0L
        }
        val nowPaused = outputPaused
        if (!active) return Action.None
        return when {
            !wasPaused && nowPaused -> Action.Pause
            wasPaused && !nowPaused -> Action.Resume
            else -> Action.None
        }
    }

    fun onFocusLost(): Action {
        val wasPaused = outputPaused
        focusLost = true
        held = false
        samples = 0L
        epoch++
        return if (active && !wasPaused) Action.Pause else Action.None
    }

    fun onRouteLost(): Action {
        val wasPaused = outputPaused
        routeInvalidated = true
        held = false
        samples = 0L
        epoch++
        return if (active && !wasPaused) Action.Pause else Action.None
    }

    fun onRouteChanged(resumeHeld: Boolean): Action {
        val wasPaused = outputPaused
        val wasHeld = held
        held = false
        samples = 0L
        epoch++
        if (!active || !wasHeld || !resumeHeld) return Action.None
        return if (wasPaused && !outputPaused) Action.Resume else Action.None
    }

    fun onInterrupt(): Action {
        val wasPaused = outputPaused
        held = false
        routeInvalidated = false
        samples = 0L
        epoch++
        return if (active && wasPaused && !outputPaused) Action.Resume else Action.None
    }

    fun onStop() {
        active = false
        held = false
        routeInvalidated = false
        samples = 0L
        epoch++
    }

    companion object {
        const val MAX_HOLD_MS = 200L
        const val MAX_HOLD_SAMPLES = 4_800L
    }
}

internal class CallInput(private val send: (ByteArray) -> Unit) {
    private companion object {
        const val NEAR_LEVEL = 112
        const val VOICE_LEVEL = 48
        const val HEADSET_LEVEL = VOICE_LEVEL / 2
        const val REQUIRED_FRAMES = 9
        const val VOICE_MASK = (1 shl 10) - 1
        const val SPEECH_MASK = (1 shl 12) - 1
        const val RECENT_MASK = (1 shl 4) - 1
    }

    private val lead = ArrayDeque<ByteArray>()
    private var threshold = VOICE_LEVEL
    private var closeWindow = 0
    private var window = 0
    private var uncorrelated = 0
    private var independent = 0
    private var echoInFrame = false
    private var samples = 0
    private var energy = 0
    private var voiceAge = Int.MAX_VALUE
    private var overlapAge = Int.MAX_VALUE

    @Synchronized
    fun headset(connected: Boolean) {
        val next = if (connected) HEADSET_LEVEL else VOICE_LEVEL
        if (threshold == next) return
        threshold = next
        forgetVoice()
        lead.clear()
    }

    @Synchronized
    fun sustainedSpeech() = independent.countOneBits() >= REQUIRED_FRAMES && independent and RECENT_MASK != 0

    @Synchronized
    fun forgetVoice() {
        independent = 0
        echoInFrame = false
        closeWindow = 0
        window = 0
        uncorrelated = 0
        samples = 0
        energy = 0
        voiceAge = Int.MAX_VALUE
        overlapAge = Int.MAX_VALUE
    }

    @Synchronized
    fun recentVoice(overPlayback: Boolean): Boolean = (if (overPlayback) overlapAge else voiceAge) < 24_000 / 2

    private fun measure(pcm: ByteArray, correlated: Boolean): Boolean {
        var signal = false
        for (i in pcm.indices step 2) {
            val sample = (pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)
            val magnitude = kotlin.math.abs(sample)
            if (magnitude > threshold) signal = true
            energy += magnitude.coerceAtMost(512)
            if (correlated) echoInFrame = true
            if (++samples < 480) continue
            val near = !echoInFrame && energy >= samples * NEAR_LEVEL
            independent = ((independent shl 1) and SPEECH_MASK) or if (near) 1 else 0
            val quietHeadset = threshold < VOICE_LEVEL && !echoInFrame && energy >= samples * threshold
            val voiced = energy >= samples * VOICE_LEVEL
            uncorrelated = ((uncorrelated shl 1) and VOICE_MASK) or if (voiced && !echoInFrame) 1 else 0
            echoInFrame = false
            window = ((window shl 1) and VOICE_MASK) or if (voiced) 1 else 0
            val frames = window.countOneBits()
            closeWindow = ((closeWindow shl 1) and VOICE_MASK) or if (quietHeadset) 1 else 0
            if (voiced && frames >= 4 || quietHeadset && closeWindow.countOneBits() >= 6) voiceAge = 0 else if (voiceAge < 24_000) voiceAge += samples
            if (uncorrelated and 1 != 0 && frames >= 6 && uncorrelated.countOneBits() >= 4) {
                overlapAge = 0
            } else if (overlapAge < 24_000) overlapAge += samples
            energy = 0
            samples = 0
        }
        return signal
    }
    private var tail = 0
    private var muted = false
    val meter = VoiceMeter()
    @Volatile var inSpeech = false
        @Synchronized set(value) {
            field = value
            if (!value) meter.clear()
        }

    @Synchronized
    fun mute(value: Boolean) {
        muted = value
        inSpeech = false
        lead.clear()
        forgetVoice()
        tail = 0
    }

    @Synchronized
    fun observeOpening(pcm: ByteArray) {
        if (!muted && pcm.size % 2 == 0) measure(pcm, false)
    }

    @Synchronized
    fun offer(pcm: ByteArray, correlated: Boolean = false) {
        if (muted || pcm.isEmpty() || pcm.size % 2 != 0) return
        if (inSpeech) meter.accept(pcm)
        val sound = measure(pcm, correlated)
        if (inSpeech || sound) tail = 24000 * 2
        if (tail > 0) {
            while (lead.isNotEmpty()) send(lead.removeFirst())
            send(pcm)
            tail -= pcm.size / 2
        } else {
            if (lead.size == 10) lead.removeFirst()
            lead.addLast(pcm.copyOf())
        }
    }
}
