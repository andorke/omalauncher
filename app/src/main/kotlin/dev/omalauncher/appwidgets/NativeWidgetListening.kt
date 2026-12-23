package dev.omalauncher.appwidgets

import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class NativeWidgetListening<T : Any>(
    private val start: () -> Unit,
    private val stop: () -> Unit,
    private val clearViews: () -> Unit,
    private val unavailable: () -> Unit,
) {
    class Display<T>(val owner: T)

    private val owners = linkedSetOf<T>()
    private var listening = false
    var display by mutableStateOf<Display<T>?>(null)
        private set

    @MainThread
    fun started(owner: T) {
        if (owners.add(owner)) show(owner)
        if (!listening) {
            listening = runCatching { start() }.onFailure { unavailable() }.isSuccess
        }
    }

    @MainThread
    fun stopped(owner: T) {
        if (!owners.remove(owner)) return
        if (owners.isEmpty()) {
            if (listening) {
                listening = false
                runCatching { stop() }.onFailure { unavailable() }
            }
        } else if (display?.owner === owner) {
            show(owners.last())
        }
    }

    @MainThread
    fun destroyed(owner: T) {
        stopped(owner)
        if (display?.owner === owner) show(null)
    }

    private fun show(owner: T?) {
        if (display?.owner === owner) return
        if (display != null) clearViews()
        display = owner?.let { Display(it) }
    }
}
