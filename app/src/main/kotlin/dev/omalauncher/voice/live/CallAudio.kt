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
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import dev.omalauncher.voice.PlaybackEnvelope
import dev.omalauncher.voice.voiceUnlocked
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.concurrent.thread

internal fun fitsPlaybackBuffer(end: Long, heard: Long) = end - heard <= 24_000L * 120

internal class CallAudio(
    private val context: Context,
    engine: RealtimeVoiceEngine,
    private val failure: () -> Unit,
    private val routeLost: () -> Unit,
) : AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attrs).setOnAudioFocusChangeListener { if (it < 0) failure() }.build()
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
    private var registered = false
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (running && routingId != 0 && removed.any { it.id == routingId }) {
                routeLost()
                if (!route(false)) failure()
            }
        }
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (running) updateOutput()
        }
    }
    private var mic: AudioRecord? = null
    private var track: AudioTrack? = null
    private var aec: AcousticEchoCanceler? = null
    private var focused = false
    private var previousMode = 0
    private var previousSpeaker = false
    private var routed = false
    private var received = 0L
    private var onset = Long.MAX_VALUE
    val heardMs get() = synchronized(this) {
        val head = track?.playbackHeadPosition?.toLong() ?: 0L
        (head - itemStart).coerceAtLeast(0L) / 24
    }
    val audibleStart get() = synchronized(this) { (track?.playbackHeadPosition?.toLong() ?: 0L) > onset }

    @Synchronized
    fun beginResponse() {
        itemId = ""
        onset = Long.MAX_VALUE
    }
    val playing get() = synchronized(this) { (track?.playbackHeadPosition?.toLong() ?: 0L) < received }
    @Volatile private var muted = false
    @Volatile private var captureEpoch = 0
    private val capture = ReentrantLock()
    private val recording = capture.newCondition()
    private var itemStart = 0L
    private var itemId = ""
    @Volatile private var running = false
    @Volatile private var epoch = 0
    val input = CallInput(engine::input)
    @Volatile var level = 0f
        private set

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    @Synchronized
    fun start() {
        check(context.voiceUnlocked() && manager.mode != AudioManager.MODE_IN_CALL)
        check(manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        previousMode = manager.mode
        previousSpeaker = manager.isSpeakerphoneOn
        focused = true
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(24000)
        val output = AudioTrack.Builder().setAudioAttributes(attrs)
            .setAudioFormat(format.setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(4800, AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track = output
        val input = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(format.setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(5760, AudioRecord.getMinBufferSize(24000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))).build()
        mic = input
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(input.audioSessionId) }.getOrNull()
            aec?.enabled = true
        }
        output.play()
        if (!muted) {
            input.startRecording()
            check(input.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        }
        running = true
        manager.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        registered = true
        updateOutput()
        worker {
            val bytes = ByteArray(960)
            while (running) {
                val generation = capture.withLock {
                    while (muted && running) recording.await()
                    captureEpoch
                }
                if (!running) break
                val n = input.read(bytes, 0, bytes.size)
                if (!running) break
                capture.withLock {
                    if (generation == captureEpoch && !muted && running) {
                        check(n > 0 && context.voiceUnlocked())
                        val correlated = n == bytes.size && echo.filter(bytes, output.playbackHeadPosition.toLong())
                        this.input.offer(if (n == bytes.size) bytes else bytes.copyOf(n), correlated)
                    }
                }
            }
        }
        worker {
            while (running) {
                val chunk = packets.poll(20, TimeUnit.MILLISECONDS)
                synchronized(this) {
                    if (chunk === tail) tail = null
                    if (running) level = envelope.at(output.playbackHeadPosition.toLong())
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
            input.mute(value)
            if (running) {
                val recorder = checkNotNull(mic)
                if (value) recorder.stop() else {
                    check(context.mayCall())
                    recorder.startRecording()
                    check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                }
            }
            recording.signalAll()
        }
    }

    fun updateOutput(): Boolean? {
        if (!running) return null
        val communication = if (Build.VERSION.SDK_INT >= 31) manager.communicationDevice else null
        val output = communication ?: track?.routedDevice ?: return null
        routingId = when (output.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> 0
            else -> output.id
        }
        return output.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }

    private fun worker(block: () -> Unit) {
        thread(name = "PetrAudio", isDaemon = true) {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO); block() }
                .onFailure { if (running) failure() }
        }
    }

    @Suppress("DEPRECATION")
    fun route(speaker: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            val type = if (speaker) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            val device = manager.availableCommunicationDevices.firstOrNull { it.type == type } ?: return false
            if (!manager.setCommunicationDevice(device)) return false
        } else {
            manager.isSpeakerphoneOn = speaker
        }
        routingId = 0
        routed = true
        return true
    }

    private fun write(output: AudioTrack, chunk: Chunk) {
        var offset = 0
        val shorts = ShortArray(480)
        val floats = FloatArray(480)
        while (running && chunk.epoch == epoch && offset < chunk.size) {
            val count = minOf(480, (chunk.size - offset) / 2)
            for (i in 0 until count) {
                val index = offset + i * 2
                shorts[i] = ((chunk.samples[index].toInt() and 255) or (chunk.samples[index + 1].toInt() shl 8)).toShort()
                floats[i] = shorts[i] / 32768f
            }
            val n = synchronized(this) {
                if (!running || chunk.epoch != epoch) return
                val result = output.write(shorts, 0, count, AudioTrack.WRITE_NON_BLOCKING)
                check(result >= 0)
                echo.append(shorts, result)
                envelope.append(floats, 0, result)
                level = envelope.at(output.playbackHeadPosition.toLong())
                result
            }
            offset += n * 2
            if (n == 0) Thread.sleep(5)
        }
    }

    @Synchronized
    fun enqueueOrTrim(item: String, data: ByteArray): Long? {
        if (!running || data.isEmpty() || data.size % 2 != 0) return null
        val heard = track?.playbackHeadPosition?.toLong() ?: return null
        val end = received + data.size / 2
        if (!fitsPlaybackBuffer(end, heard)) {
            return if (itemId == item) (received - itemStart) / 24 else 0L
        }
        if (tail?.append(data) != true) {
            val chunk = Chunk(epoch, data)
            packets.add(chunk)
            tail = chunk
        }
        if (itemId != item) {
            itemId = item
            itemStart = received
        }
        if (onset == Long.MAX_VALUE) {
            for (i in data.indices step 2) {
                val sample = (data[i].toInt() and 255) or (data[i + 1].toInt() shl 8)
                if (sample !in -64..64) {
                    onset = received + i / 2
                    break
                }
            }
        }
        received = end
        return null
    }

    @Synchronized
    fun interrupt(): Pair<String, Long>? {
        val out = track ?: return null
        val heard = out.playbackHeadPosition.toLong()
        if (itemId.isBlank()) return null
        val truncate = itemId to (minOf(heard, received) - itemStart).coerceAtLeast(0L) / 24
        epoch++
        packets.clear()
        tail = null
        echo.clear()
        out.pause()
        out.flush()
        out.play()
        received = 0
        onset = Long.MAX_VALUE
        itemStart = 0
        itemId = ""
        envelope.clear()
        level = 0f
        return truncate
    }

    @Suppress("DEPRECATION")
    @Synchronized
    override fun close() {
        running = false
        if (registered) runCatching { manager.unregisterAudioDeviceCallback(devices) }
        registered = false
        capture.withLock {
            captureEpoch++
            input.mute(true)
            recording.signalAll()
        }
        epoch++
        packets.clear()
        tail = null
        echo.clear()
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

internal class CallInput(private val send: (ByteArray) -> Unit) {
    private companion object {
        const val NEAR_LEVEL = 112
        const val REQUIRED_FRAMES = 9
        const val SPEECH_MASK = (1 shl 12) - 1
        const val RECENT_MASK = (1 shl 4) - 1
    }

    private val lead = ArrayDeque<ByteArray>()
    private var window = 0
    private var independent = 0
    private var echoInFrame = false
    private var samples = 0
    private var energy = 0
    private var voiceAge = Int.MAX_VALUE
    private var overlapAge = Int.MAX_VALUE

    @Synchronized
    fun sustainedSpeech() = independent.countOneBits() >= REQUIRED_FRAMES && independent and RECENT_MASK != 0

    @Synchronized
    fun forgetVoice() {
        independent = 0
        echoInFrame = false
        window = 0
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
            if (magnitude > 48) signal = true
            energy += magnitude.coerceAtMost(512)
            if (correlated) echoInFrame = true
            if (++samples < 480) continue
            val near = !echoInFrame && energy >= samples * NEAR_LEVEL
            independent = ((independent shl 1) and SPEECH_MASK) or if (near) 1 else 0
            echoInFrame = false
            val voiced = energy >= samples * 48
            window = ((window shl 1) and 1023) or if (voiced) 1 else 0
            val frames = window.countOneBits()
            if (voiced && frames >= 4) voiceAge = 0 else if (voiceAge < 24_000) voiceAge += samples
            if (voiced && frames >= 6) overlapAge = 0 else if (overlapAge < 24_000) overlapAge += samples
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
