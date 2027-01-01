package dev.omalauncher.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.omalauncher.R
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

internal val captureThread = Executors.newSingleThreadExecutor()

internal fun FloatArray.energy() = sqrt(sumOf { (it * it).toDouble() } / size).toFloat()

internal class RecordingStop {
    private val requested = java.util.concurrent.atomic.AtomicBoolean()
    private var active: AudioRecord? = null
    val stopped get() = requested.get()

    @Synchronized fun start(mic: AudioRecord): Boolean {
        if (stopped) return false
        active = mic
        mic.startRecording()
        check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        return !stopped
    }

    fun request() {
        if (requested.compareAndSet(false, true)) {
            Thread({ stopActive() }, "dictation-stop").start()
        }
    }

    @Synchronized fun stopActive() {
        val mic = active ?: return
        active = null
        try {
            if (mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) mic.stop()
        } catch (failure: IllegalStateException) {
            android.util.Log.w("Speech", "Recorder stop failed", failure)
            mic.release()
        }
    }

    @Synchronized fun release(mic: AudioRecord) {
        stopActive()
        if (mic.state != AudioRecord.STATE_UNINITIALIZED) mic.release()
    }
}

internal class RecordingRouteChanged : IllegalStateException()

internal fun recordVoice(
    context: Context,
    echo: Boolean,
    stop: RecordingStop = RecordingStop(),
    failIfSilenced: Boolean = false,
    framesPerRead: Int = 1,
    block: (FloatArray) -> Boolean,
) {
    if (stop.stopped) return
    check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    val speaker = if (echo) (context.applicationContext as dev.omalauncher.App).runtime.speaker else null
    val needsAec = echo && speaker?.headphones != true
    val source = if (needsAec) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
    val mic = AudioRecord(source, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, 16000 * 4 * 3)
    var aec: AcousticEchoCanceler? = null
    try {
        check(mic.state == AudioRecord.STATE_INITIALIZED)
        if (needsAec) {
            aec = AcousticEchoCanceler.create(mic.audioSessionId)
            aec?.enabled = true
            check(aec?.enabled == true)
        }
        if (!stop.start(mic)) return
        var emptyBlocks = 0
        val route = mic.routedDevice?.id
        val samples = FloatArray(512)
        val buffer = if (framesPerRead == 1) samples else FloatArray(samples.size * framesPerRead)
        capture@ while (!stop.stopped) {
            val count = mic.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
            if (stop.stopped) break
            if (route != null && route != mic.routedDevice?.id) throw RecordingRouteChanged()
            check(count == buffer.size)
            if (failIfSilenced) {
                emptyBlocks = if (buffer.all { it == 0f }) emptyBlocks + framesPerRead else 0
                if (emptyBlocks >= 16) {
                    check(mic.activeRecordingConfiguration?.isClientSilenced != true)
                    emptyBlocks = 0
                }
            }
            if (!needsAec && speaker?.speaking == true) check(speaker.headphones)
            for (offset in buffer.indices step samples.size) {
                if (buffer !== samples) buffer.copyInto(samples, 0, offset, offset + samples.size)
                if (stop.stopped || !block(samples)) break@capture
            }
        }
    } finally {
        stop.release(mic)
        aec?.release()
    }
}

internal class EdgeCapture(
    private val context: Context,
    private val dir: File,
    private val collect: Boolean,
    private val enhance: Boolean,
    private val readout: Readout?,
    private val onInterrupt: (() -> Unit)?,
    private val compare: Boolean,
    private val onLevel: (Float, Boolean) -> Unit,
    private val onText: (String) -> Unit,
    private val onEnd: (String, String?, Double?) -> Unit,
    private val record: ((Context, Boolean, (FloatArray) -> Boolean) -> Unit)? = null,
    private val assistant: Boolean = false,
    private val reuseDecoder: Boolean = assistant,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false
    private val microphone = RecordingStop()
    private val stopping get() = microphone.stopped
    private val erased = AtomicInteger()
    private var score: Double? = null
    var needsReview = false
        private set

    private val began = SystemClock.elapsedRealtime()

    private fun timing(event: String) {
        if (dev.omalauncher.BuildConfig.DEBUG) asrTiming("id=$began $event ms=${SystemClock.elapsedRealtime() - began}")
    }

    fun start() = captureThread.execute {
        if (cancelled) return@execute
        timing("capture")
        val result = runCatching { listen() }
        main.post {
            if (!cancelled) onEnd(result.getOrDefault(""), if (result.isFailure && readout == null) context.getString(R.string.voice_failed) else null, score)
        }
    }

    fun stop() {
        timing("stop")
        microphone.request()
    }
    fun cancel() {
        cancelled = true
        stop()
    }
    fun erase() { erased.incrementAndGet() }

    private fun listen(): String {
        var generation = erased.get()
        var transcript = EdgeTranscript(collect)
        var heard = false
        var quiet = 0
        val barge = readout?.let(::BargeIn)
        val rejected = java.util.concurrent.atomic.AtomicBoolean()
        val preRoll = ArrayDeque<FloatArray>()
        fun rememberFrame(input: FloatArray) {
            val frame = if (preRoll.size == 10) preRoll.removeFirst() else FloatArray(input.size)
            preRoll.addLast(input.copyInto(frame))
        }
        var waitingForVoice = collect && barge == null
        val response = if (compare && Profile.Speaker.exists(context)) FloatArray(16000 * 61) else null
        var length = 0
        var frames = 0
        val clean = FloatArray(512)
        var firstText = true
        timing("load")
        val deliver: (Long, String, Boolean) -> Unit = decoder@{ id, text, final ->
            synchronized(this) {
                val at = generation
                if (cancelled || at != erased.get()) return@decoder
                if (barge != null && !barge.interrupted) {
                    if (!barge.accept(text, final)) {
                        if (final) rejected.set(true)
                        return@decoder
                    }
                    main.post { if (!cancelled) onInterrupt?.invoke() }
                }
                if (final && readout?.echoes(text) == true) {
                    stop()
                    return@decoder
                }
                val update = transcript.accept(id, text, final) ?: return@decoder
                if (firstText && update.isNotBlank()) {
                    firstText = false
                    timing("first")
                }
                main.post { if (!cancelled && at == erased.get()) onText(update) }
                if (transcript.done || (barge != null && final && stopReadingOnly(update))) stop()
            }
        }
        val loading = AssistantAsr.load(context, dir, reuseDecoder, deliver)
        val buffered = ArrayDeque<FloatArray>()
        var decoder: EdgeDecoder? = null
        fun drain(): EdgeDecoder {
            val engine = decoder ?: loading.get().also { decoder = it }
            while (buffered.isNotEmpty() && !cancelled && !transcript.done) engine.push(buffered.removeFirst())
            buffered.clear()
            return engine
        }
        try {
            (if (enhance) EdgeNative.filter(context) else null).use { filter ->
                val captureAudio = record ?: { ctx: Context, echo: Boolean, consume: (FloatArray) -> Boolean ->
                    recordVoice(ctx, echo, microphone, failIfSilenced = assistant, block = consume)
                }
                captureAudio(context, barge != null) capture@{ chunk ->
                    if (cancelled || stopping) return@capture false
                    if (frames == 0) timing("audio")
                    val input = if (filter != null) {
                        filter.process(chunk, clean)
                        clean
                    } else chunk
                    val volume = input.energy()
                    if (rejected.getAndSet(false)) {
                        response?.fill(0f, 0, length)
                        length = 0
                        heard = false
                        frames = 0
                    }
                    if (barge != null && !heard && volume < 0.004f) {
                        rememberFrame(input)
                        return@capture true
                    }
                    if (volume >= (if (barge == null) 0.012f else 0.004f)) {
                        if (!heard) timing("speech")
                        heard = true
                        quiet = 0
                    } else quiet++
                    val pause = heard && quiet >= 4
                    val level = (volume * 9f).coerceIn(0f, 1f)
                    main.post { if (!cancelled) onLevel(level, pause) }
                    if (generation != erased.get()) {
                        buffered.clear()
                        preRoll.clear()
                        waitingForVoice = collect && barge == null
                        decoder?.reset()
                        synchronized(this) {
                            generation = erased.get()
                            transcript = EdgeTranscript(collect)
                        }
                        heard = false
                        length = 0
                        quiet = 0
                        frames = 0
                    } else if (waitingForVoice && (volume < .001f || preRoll.none { it.energy() >= .001f })) {
                        rememberFrame(input)
                    } else if (!cancelled) {
                        waitingForVoice = false
                        while (preRoll.isNotEmpty()) buffered.addLast(preRoll.removeFirst())
                        if (response != null && length + input.size <= response.size) {
                            input.copyInto(response, length)
                            length += input.size
                        }
                        if (loading.isDone || buffered.size >= 125) drain().push(input) else buffered.addLast(input.copyOf())
                    }
                    frames++
                    !cancelled && !stopping && (barge != null && !barge.interrupted ||
                        (response == null || frames < 1900) && (collect || (heard || frames < 155) && frames < 1900))
                }
                timing("record-ended")
                if (!cancelled && (waitingForVoice || (!heard && decoder == null && buffered.isEmpty()))) return ""
                if (!cancelled && generation == erased.get()) {
                    if (buffered.isNotEmpty()) drain()
                    if (filter != null && !transcript.done) {
                        val silence = FloatArray(512)
                        repeat(12) {
                            filter.process(silence, clean)
                            decoder?.push(clean)
                        }
                    }
                    decoder?.finish()
                    timing("final")
                }
            }
            if (!cancelled && response != null && length >= 16000 && transcript.committed.isNotBlank()) {
                val options = AssistantVoice.options(context)
                timing("checking")
                val part = response.copyOf(length)
                score = try { OwnerVoice.score(context, part, if (options.protected) options.binding else "") }
                finally { part.fill(0f) }
                timing("checked")
            }
            return synchronized(this) {
                needsReview = collect && transcript.preview != transcript.committed
                when {
                    generation != erased.get() -> ""
                    needsReview -> transcript.preview
                    else -> transcript.committed
                }
            }
        } finally {
            response?.fill(0f)
            buffered.clear()
            if (decoder == null) {
                AssistantAsr.abandon(loading)
            } else {
                decoder.close()
                timing("closed")
            }
        }
    }
}

internal class EdgePlayback(private val level: (Float) -> Unit, private val ended: (Boolean) -> Unit) {
    private val queue = Executors.newSingleThreadScheduledExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger()
    @Volatile private var output: Output? = null

    val headphones get() = when (runCatching { output?.track?.routedDevice?.type }.getOrNull()) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET -> true
        else -> false
    }

    fun playbackLevel(): Float {
        val audio = output ?: return 0f
        if (audio.id != generation.get()) return 0f
        val player = audio.track ?: return 0f
        val head = runCatching { player.playbackHeadPosition.toLong() and 0xffffffffL }.getOrNull() ?: return 0f
        return audio.envelope.at(head)
    }

    private class Output(val id: Int, val dir: File, val speed: Float) {
        val synth = EdgeNative.synth(dir)
        private val rate = synth.rate
        val envelope = PlaybackEnvelope(rate)
        private val pauses = SpeechPauses(rate)
        var written = 0L
        var pending = 0
        var closeLater: java.util.concurrent.ScheduledFuture<*>? = null
        @Volatile var track: AudioTrack? = null
        private var closed = false

        fun write(samples: FloatArray, current: () -> Boolean) {
            val chunk = pauses.trim(samples)
            if (chunk.isEmpty() || !current()) return
            val player = track ?: AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setBufferSizeInBytes(if (android.os.Build.VERSION.SDK_INT >= 31) rate * 8 else rate)
                .build().also {
                    track = it
                    if (android.os.Build.VERSION.SDK_INT >= 31) it.setStartThresholdInFrames(rate / 20)
                    it.playbackParams = it.playbackParams.setSpeed(speed.coerceIn(0.5f, 2f)).setPitch(1f)
                    it.play()
                }
            var offset = 0
            var lastWrite = SystemClock.elapsedRealtime()
            while (offset < chunk.size && current()) {
                val n = player.write(chunk, offset, chunk.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                check(n >= 0)
                if (n == 0) {
                    check(SystemClock.elapsedRealtime() - lastWrite < 5000)
                    Thread.sleep(8)
                } else {
                    lastWrite = SystemClock.elapsedRealtime()
                    envelope.append(chunk, offset, n)
                    offset += n
                    written += n
                }
            }
        }

        @Synchronized fun cancel() {
            if (!closed) runCatching { synth.cancel() }
        }

        @Synchronized fun close() {
            if (closed) return
            closed = true
            closeLater?.cancel(false)
            runCatching { track?.release() }
            runCatching { synth.close() }
        }
    }

    fun say(dir: File, text: String, speed: Float) {
        val id = generation.get()
        queue.execute {
            if (id != generation.get()) return@execute
            val previous = output
            if (previous != null && (previous.id != id || previous.dir != dir || previous.speed != speed)) release(previous)
            val audio = output ?: runCatching { Output(id, dir, speed) }.getOrNull()?.also { output = it }
            if (audio == null) {
                main.post { if (id == generation.get()) ended(false) }
                return@execute
            }
            if (id != generation.get()) return@execute release(audio)
            audio.closeLater?.cancel(false)
            audio.pending++
            val before = audio.written
            var failed = false
            val success = runCatching {
                audio.synth.play(text) { samples ->
                    if (id == generation.get() && !failed && samples.isNotEmpty()) {
                        val energy = (samples.energy() * 7).coerceAtMost(1f)
                        failed = runCatching { audio.write(samples) { id == generation.get() } }.isFailure
                        main.post { if (id == generation.get()) level(energy) }
                    }
                }
            }.isSuccess && !failed && audio.written > before
            if (id != generation.get()) return@execute release(audio)
            if (!success) release(audio)
            else drain(audio, audio.written, SystemClock.elapsedRealtime() + 7000)
        }
    }

    private fun drain(audio: Output, end: Long, deadline: Long) {
        if (output !== audio || audio.id != generation.get()) return
        val head = (audio.track?.playbackHeadPosition ?: 0).toLong() and 0xffffffffL
        if (head < end) {
            if (SystemClock.elapsedRealtime() >= deadline) return release(audio)
            queue.schedule({ drain(audio, end, deadline) }, 24, java.util.concurrent.TimeUnit.MILLISECONDS)
            return
        }
        audio.pending--
        main.post { if (generation.get() == audio.id) ended(true) }
        if (audio.pending == 0) {
            audio.track?.release()
            audio.track = null
            audio.written = 0
            audio.envelope.clear()
            audio.closeLater = queue.schedule({ release(audio) }, 10, java.util.concurrent.TimeUnit.SECONDS)
        }
    }

    private fun release(audio: Output) {
        if (output !== audio) return
        output = null
        audio.close()
        repeat(audio.pending) { main.post { if (generation.get() == audio.id) ended(false) } }
    }

    fun stop() {
        val next = generation.incrementAndGet()
        val active = output ?: return
        if (active.id == next) return
        val player = active.track
        runCatching { player?.pause(); player?.flush() }
        Thread({ active.cancel() }, "edge-cancel").start()
        queue.execute { release(active) }
    }
}
