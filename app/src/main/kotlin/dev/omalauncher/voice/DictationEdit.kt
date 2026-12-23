package dev.omalauncher.voice

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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

internal class DictationEdit {
    private var field by mutableStateOf(TextFieldValue())
    private var request: Job? = null
    private class Undo(val valid: () -> Boolean, val apply: () -> Unit)
    private var restore by mutableStateOf<Undo?>(null)
    private var revision = 0L
    var pending by mutableStateOf(false)
        private set
    val canUndo get() = restore?.valid?.invoke() == true

    fun value(text: String): TextFieldValue = field.takeIf { it.text == text } ?: TextFieldValue(text, TextRange(text.length))

    fun input(value: TextFieldValue) {
        cancel()
        field = value
    }

    fun cancel() {
        revision++
        request?.cancel()
        request = null
        pending = false
        restore = null
    }

    fun undo() {
        restore?.let { if (it.valid()) it.apply() }
        cancel()
    }

    fun edit(
        context: Context,
        scope: CoroutineScope,
        insertion: DictationDraft,
        spoken: String,
        valid: (String) -> Boolean,
        write: (String) -> Unit,
    ) {
        if (!DictationModel.enabled(context)) return
        val version = DictationModel.version
        start(scope, insertion, spoken, { version == DictationModel.version && valid(it) }, write) {
            DictationModel.edit(context, it)
        }
    }

    internal fun start(
        scope: CoroutineScope,
        insertion: DictationDraft,
        spoken: String,
        valid: (String) -> Boolean,
        write: (String) -> Unit,
        process: suspend (String) -> String?,
    ) {
        cancel()
        if (spoken.isBlank()) return
        val original = insertion.insert(spoken)
        if (!valid(original.text)) return
        val owner = revision
        fun publish(result: DictationDraft.Result) {
            field = TextFieldValue(result.text, TextRange(result.cursor))
            write(result.text)
        }
        request = scope.launch {
            val indicator = launch {
                delay(250)
                if (owner == revision && valid(original.text)) pending = true
            }
            try {
                val words = process(spoken)?.takeIf { it.isNotBlank() } ?: return@launch
                if (!isActive || owner != revision || !valid(original.text)) return@launch
                val result = insertion.insert(words)
                if (result.text == original.text) return@launch
                publish(result)
                restore = Undo({ owner == revision && valid(result.text) }) { publish(original) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            } finally {
                indicator.cancel()
                if (owner == revision) pending = false
            }
        }
    }
}
