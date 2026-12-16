package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal data class DictationDraft(val text: String, val start: Int, val end: Int) {
    data class Result(val text: String, val cursor: Int)

    fun insert(words: String): Result {
        val addition = words.trim()
        if (addition.isEmpty()) return Result(text, end)
        val before = text.take(minOf(start, end).coerceIn(0, text.length))
        val after = text.drop(maxOf(start, end).coerceIn(0, text.length))
        val left = if (before.lastOrNull()?.isLetterOrDigit() == true && addition.first().isLetterOrDigit()) " " else ""
        val right = if (after.firstOrNull()?.isLetterOrDigit() == true && addition.last().isLetterOrDigit()) " " else ""
        val prefix = before + left + addition
        return Result(prefix + right + after, prefix.length)
    }
}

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
