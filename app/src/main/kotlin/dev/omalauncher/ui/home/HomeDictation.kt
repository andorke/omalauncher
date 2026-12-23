package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal class DictationTurn {
    private enum class End { Save, Send, Closed }

    private var end by mutableStateOf<End?>(null)
    val sending get() = end == End.Send
    val finishing get() = end != null
    val saving get() = end == End.Save
    var preview: String? = null
        private set

    fun savePreview(text: String) {
        end = End.Save
        preview = text
    }

    fun requestFinalSend() {
        if (saving) end = End.Send
    }

    fun finish(send: Boolean, spoken: String): Boolean {
        if (finishing || send && spoken.isBlank()) return false
        end = if (send) End.Send else End.Save
        return true
    }

    fun revoke() {
        end = End.Save
    }

    fun takeSend(final: String, review: Boolean): Boolean {
        val allowed = sending && !review && final.isNotBlank()
        end = End.Closed
        return allowed
    }
}
