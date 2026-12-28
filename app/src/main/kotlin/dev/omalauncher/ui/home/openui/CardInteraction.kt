package dev.omalauncher.ui.home.openui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

@Stable
internal class CardInteraction {
    var snapshot by mutableStateOf<String?>(null)
        private set
    var revision by mutableStateOf(0L)
        private set
    var pending by mutableStateOf<RunPhone?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    var valid = true
        private set

    fun save(json: String) {
        if (!valid || snapshot == json) return
        dismiss()
        snapshot = json
        revision++
    }

    fun ask(request: RunPhone) {
        if (valid && !running && pending == null) pending = request
    }

    fun deny(request: RunPhone) {
        if (pending === request) dismiss()
    }

    fun dismiss() {
        pending = null
    }

    fun invalidate() {
        valid = false
        dismiss()
    }

    fun begin(request: RunPhone, confirmed: Boolean): Boolean {
        if (!valid || running || (if (confirmed) pending !== request else pending != null)) return false
        pending = null
        running = true
        return true
    }

    fun finish() {
        running = false
    }
}
