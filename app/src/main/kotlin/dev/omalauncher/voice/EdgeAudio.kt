package dev.omalauncher.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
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
private val modelThread = Executors.newSingleThreadExecutor()

internal fun FloatArray.energy() = sqrt(sumOf { (it * it).toDouble() } / size).toFloat()

internal fun recordVoice(context: Context, echo: Boolean, block: (FloatArray) -> Boolean) {
    check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    val source = if (echo) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
    val mic = AudioRecord(source, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, 16000 * 4 * 3)
    var aec: AcousticEchoCanceler? = null
    try {
        check(mic.state == AudioRecord.STATE_INITIALIZED)
        if (echo) {
            aec = AcousticEchoCanceler.create(mic.audioSessionId)
            aec?.enabled = true
            check(aec?.enabled == true)
        }
        mic.startRecording()
        check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        val route = mic.routedDevice?.id
        val samples = FloatArray(512)
        do {
            val count = mic.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
            check(count == samples.size && (!echo || route == mic.routedDevice?.id))
        } while (block(samples))
    } finally {
        aec?.release()
        mic.release()
    }
}

internal class EdgeCapture(
    private val context: Context,
    private val dir: File,
    private val collect: Boolean,
    private val enhance: Boolean,
    private val echo: (() -> Unit)?,
    private val compare: Boolean,
    private val onLevel: (Float, Boolean) -> Unit,
    private val onText: (String) -> Unit,
    private val onEnd: (String, String?, Double?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false
    @Volatile private var stopping = false
    private val erased = AtomicInteger()
    private var score: Double? = null

    fun start() = captureThread.execute {
        if (cancelled) return@execute
        val result = runCatching { listen() }
        main.post {
            if (!cancelled) onEnd(result.getOrDefault(""), if (result.isFailure && echo == null) context.getString(R.string.voice_failed) else null, score)
        }
    }

    fun stop() { stopping = true }
    fun cancel() { cancelled = true }
    fun erase() { erased.incrementAndGet() }

    private fun listen(): String {
        var generation = erased.get()
        var transcript = EdgeTranscript(collect)
        var heard = false
        var quiet = 0
        var detected = 0
        val interrupted = java.util.concurrent.atomic.AtomicBoolean(echo == null)
        val response = if (compare && Profile.Speaker.exists(context)) FloatArray(96000) else null
        var length = 0
        var frames = 0
        val clean = FloatArray(512)
        val loading = java.util.concurrent.FutureTask {
            EdgeNative.decoder(dir) { id, text, final ->
                synchronized(this) {
                    val at = generation
                    if (cancelled || at != erased.get() || !interrupted.get()) return@decoder
                    val update = transcript.accept(id, text, final) ?: return@decoder
                    main.post { if (!cancelled && at == erased.get()) onText(update) }
                    if (transcript.done) stopping = true
                }
            }
        }
        modelThread.execute(loading)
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
                recordVoice(context, echo != null) { chunk ->
                    if (cancelled || stopping) return@recordVoice false
                    val input = if (filter != null) {
                        filter.process(chunk, clean)
                        clean
                    } else chunk
                    val volume = input.energy()
                    if (volume >= 0.012f) {
                        detected++
                        heard = true
                        quiet = 0
                    } else {
                        detected = 0
                        quiet++
                    }
                    if (detected >= 5 && interrupted.compareAndSet(false, true)) {
                        main.post { if (!cancelled) echo?.invoke() }
                    }
                    val pause = heard && quiet >= 4
                    val level = (volume * 9f).coerceIn(0f, 1f)
                    main.post { if (!cancelled) onLevel(level, pause) }
                    if (generation != erased.get()) {
                        buffered.clear()
                        decoder?.reset()
                        synchronized(this) {
                            generation = erased.get()
                            transcript = EdgeTranscript(collect)
                        }
                        heard = false
                        length = 0
                        quiet = 0
                        frames = 0
                    } else if (!cancelled) {
                        if (response != null && length + input.size <= response.size) {
                            input.copyInto(response, length)
                            length += input.size
                        }
                        if (loading.isDone || buffered.size >= 125) drain().push(input) else buffered.addLast(input.copyOf())
                    }
                    frames++
                    !cancelled && !stopping && (collect || (heard || frames < 155) && frames < 1900)
                }
                if (!cancelled && !stopping && !heard) return ""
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
                }
            }
            if (!cancelled && response != null && length >= 16000 && transcript.committed.isNotBlank()) {
                score = runCatching {
                    val profile = checkNotNull(Profile.Speaker.load(context))
                    OwnerVoice.compare(profile, OwnerVoice.vector(context, response.copyOf(length)))
                }.getOrNull()
            }
            return synchronized(this) { if (generation == erased.get()) transcript.committed else "" }
        } finally {
            response?.fill(0f)
            buffered.clear()
            if (cancelled && decoder == null) {
                modelThread.execute { runCatching { loading.get().close() } }
            } else {
                (decoder ?: runCatching { loading.get() }.getOrNull())?.close()
            }
        }
    }
}

internal class EdgePlayback(private val level: (Float) -> Unit, private val ended: (Boolean) -> Unit) {
    private val queue = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger()
    @Volatile private var synth: EdgeSynth? = null
    @Volatile private var player: AudioTrack? = null

    fun say(dir: File, text: String, speed: Float) {
        val id = generation.get()
        queue.execute {
            if (id != generation.get()) return@execute
            val result = runCatching {
                EdgeNative.synth(dir).use { engine ->
                    synth = engine
                    if (id != generation.get()) return@use
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(AudioFormat.Builder().setSampleRate(engine.rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                        .setBufferSizeInBytes(engine.rate)
                        .build()
                    try {
                        player = track
                        var written = 0
                        track.playbackParams = track.playbackParams.setSpeed(speed.coerceIn(0.5f, 2f)).setPitch(1f)
                        track.play()
                        var failed = false
                        engine.play(text) { samples ->
                            if (generation.get() == id && !failed) {
                                val energy = (samples.energy() * 7).coerceAtMost(1f)
                                main.post { if (id == generation.get()) level(energy) }
                                val n = runCatching { track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING) }.getOrDefault(-1)
                                if (n != samples.size) failed = true else written += n
                            }
                        }
                        check(!failed && written > 0)
                        val deadline = SystemClock.elapsedRealtime() + 2000
                        while (generation.get() == id && track.playbackHeadPosition < written && SystemClock.elapsedRealtime() < deadline) Thread.sleep(12)
                    } finally {
                        player = null
                        track.release()
                    }
                }
            }
            synth = null
            main.post { if (generation.get() == id) ended(result.isSuccess) }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        val active = player
        runCatching { active?.pause(); active?.flush() }
        val current = synth ?: return
        Thread({ runCatching { current.cancel() } }, "edge-cancel").start()
    }
}
