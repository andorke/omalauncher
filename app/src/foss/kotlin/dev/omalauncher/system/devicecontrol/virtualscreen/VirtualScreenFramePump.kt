package dev.omalauncher.system.devicecontrol.virtualscreen

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

internal class FramePumpEngine<R : Any, F : Any>(
    private val readerProvider: () -> R?,
    private val captureFrame: (R) -> F?,
    private val scope: CoroutineScope,
    private val activePollMs: Long = VirtualScreenFramePump.ACTIVE_POLL_MS,
    private val idlePollMs: Long = VirtualScreenFramePump.IDLE_POLL_MS,
    private val pauseWhenUnwatched: Boolean = false,
) {
    private val stateLock = Any()
    private val captureLock = Any()
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val _frames = MutableStateFlow<F?>(null)
    val frames: StateFlow<F?> = _frames.asStateFlow()

    @Volatile
    private var running = false

    @Volatile
    private var runToken = 0L

    private var pumpJob: Job? = null

    fun start() {
        synchronized(stateLock) {
            if (running && pumpJob?.isActive == true) return
            running = true
            val token = ++runToken
            pumpJob =
                scope.launch(Dispatchers.IO) {
                    while (isActive && running && runToken == token) {
                        if (pauseWhenUnwatched && _frames.subscriptionCount.value == 0) {
                            _frames.subscriptionCount.first { it > 0 || !running || runToken != token }
                            if (!running || runToken != token) break
                        }
                        pollOnce(expectedToken = token)
                        val intervalMs =
                            if (_frames.subscriptionCount.value > 0) {
                                activePollMs
                            } else {
                                idlePollMs
                            }
                        withTimeoutOrNull(intervalMs) {
                            wakeChannel.receive()
                        }
                    }
                }
        }
    }

    fun stop() {
        val job: Job?
        synchronized(stateLock) {
            running = false
            runToken++
            job = pumpJob
            pumpJob = null
        }
        job?.cancel()
        synchronized(captureLock) {
            _frames.value = null
        }
    }

    fun invalidate() {
        synchronized(captureLock) {
            _frames.value = null
        }
        wakeChannel.trySend(Unit)
    }

    fun latest(): F? {
        if (readerProvider() == null) {
            synchronized(captureLock) {
                _frames.value = null
            }
            return null
        }
        return _frames.value ?: pollOnce(expectedToken = null)
    }

    internal fun pollOnce(expectedToken: Long?): F? =
        synchronized(captureLock) {
            if (expectedToken != null && (!running || runToken != expectedToken)) {
                return null
            }
            val reader = readerProvider()
            if (reader == null) {
                _frames.value = null
                return null
            }
            val captured = captureFrame(reader)
            if (expectedToken != null && (!running || runToken != expectedToken)) {
                return null
            }
            if (captured != null) {
                _frames.value = captured
            }
            _frames.value
        }
}

class VirtualScreenFramePump(
    readerProvider: () -> android.media.ImageReader?,
    scope: CoroutineScope,
    pauseWhenUnwatched: Boolean = true,
) {
    constructor(
        controller: VirtualDisplayController,
        scope: CoroutineScope,
    ) : this(
        readerProvider = { controller.imageReader },
        scope = scope,
        pauseWhenUnwatched = true,
    )

    private val engine =
        FramePumpEngine(
            readerProvider = readerProvider,
            captureFrame = VirtualDisplayCapture::capture,
            scope = scope,
            pauseWhenUnwatched = pauseWhenUnwatched,
        )

    val frames: StateFlow<Bitmap?> = engine.frames

    fun start() = engine.start()

    fun stop() = engine.stop()

    fun invalidate() = engine.invalidate()

    fun latest(): Bitmap? = engine.latest()

    companion object {
        const val ACTIVE_POLL_MS = 60L
        const val IDLE_POLL_MS = 250L
    }
}

class VirtualScreenFramePumpPool(
    private val controller: VirtualDisplayController,
    private val scope: CoroutineScope,
) {
    private val pumps = ConcurrentHashMap<Int, VirtualScreenFramePump>()
    private val emptyFrames = MutableStateFlow<Bitmap?>(null).asStateFlow()

    fun start(displayId: Int): VirtualScreenFramePump {
        val pump =
            pumps.computeIfAbsent(displayId) {
                VirtualScreenFramePump(
                    readerProvider = { controller.imageReader(displayId) },
                    scope = scope,
                    pauseWhenUnwatched = true,
                )
            }
        pump.start()
        return pump
    }

    fun stop(displayId: Int) {
        pumps.remove(displayId)?.stop()
    }

    fun stopAll() {
        val keys = pumps.keys.toList()
        for (id in keys) {
            pumps.remove(id)?.stop()
        }
    }

    fun invalidate(displayId: Int) {
        pumps[displayId]?.invalidate()
    }

    fun latest(displayId: Int): Bitmap? =
        pumps[displayId]?.latest() ?: start(displayId).latest()

    fun framesFlow(displayId: Int?): StateFlow<Bitmap?> {
        if (displayId == null) return emptyFrames
        return pumps[displayId]?.frames ?: emptyFrames
    }
}
