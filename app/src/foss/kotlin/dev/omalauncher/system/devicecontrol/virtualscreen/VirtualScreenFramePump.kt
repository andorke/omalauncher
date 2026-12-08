package dev.omalauncher.system.devicecontrol.virtualscreen

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class VirtualScreenFramePump(
    private val controller: VirtualDisplayController,
    private val scope: CoroutineScope,
) {
    private val captureLock = Any()
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val _frames = MutableStateFlow<Bitmap?>(null)
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()

    @Volatile
    private var pumpJob: Job? = null

    fun start() {
        if (pumpJob?.isActive == true) return
        pumpJob =
            scope.launch(Dispatchers.IO) {
                while (isActive) {
                    pollOnce()
                    val intervalMs =
                        if (_frames.subscriptionCount.value > 0) {
                            ACTIVE_POLL_MS
                        } else {
                            IDLE_POLL_MS
                        }
                    withTimeoutOrNull(intervalMs) {
                        wakeChannel.receive()
                    }
                }
            }
    }

    fun stop() {
        pumpJob?.cancel()
        pumpJob = null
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

    fun latest(): Bitmap? = _frames.value ?: pollOnce()

    private fun pollOnce(): Bitmap? =
        synchronized(captureLock) {
            val reader = controller.imageReader ?: return null
            val captured = VirtualDisplayCapture.capture(reader)
            if (captured != null) {
                _frames.value = captured
            }
            _frames.value
        }

    companion object {
        const val ACTIVE_POLL_MS = 60L
        const val IDLE_POLL_MS = 250L
    }
}
