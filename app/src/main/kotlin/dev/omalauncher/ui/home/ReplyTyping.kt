package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.ui.markdown.MarkdownContent
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.openui.LocalOpenUiReducedMotion
import dev.omalauncher.voice.ReplyCursor
import java.text.BreakIterator
import kotlinx.coroutines.delay

internal class ReplyTyping {
    private val words = BreakIterator.getLineInstance()
    private var target = ""
    private var step = 1

    fun advance(shown: String, text: String, streaming: Boolean): String {
        if (shown.length >= text.length || !text.startsWith(shown)) {
            step = 1
            return text
        }
        val pending = text.length - shown.length
        if (text !== target) {
            words.setText(text)
            target = text
        }
        val frames = if (streaming) 48 else ReplyCursor.MAX_FRAMES
        step = maxOf(step, (pending + frames - 1) / frames)
        val candidate = (shown.length + step).coerceAtMost(text.length)
        var end = words.following(candidate - 1)
        if (end == BreakIterator.DONE) end = text.length
        val rowStart = text.lastIndexOf('\n', end - 1) + 1
        val rowEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        val pipe = text.indexOf('|', rowStart)
        if (rowStart < end && pipe in rowStart until rowEnd && text.indexOf('|', pipe + 1) in rowStart until rowEnd) {
            end = (rowEnd + 1).coerceAtMost(text.length)
        }
        if (end >= text.length) {
            step = 1
            return text
        }
        return text.substring(0, end)
    }
}

@Composable
internal fun ReplyMarkdown(
    text: String,
    sources: List<SourcePart>,
    streaming: Boolean,
    arrived: Boolean = false,
    cursor: ReplyCursor? = null,
) {
    val visible = typedReply(text, arrived || cursor != null, streaming, cursor?.visible)
    if (cursor != null) SideEffect {
        val previous = cursor.visible
        if (previous == null || !text.startsWith(previous) || visible.length > previous.length) cursor.visible = visible
    }
    val live = streaming || visible.length < text.length
    if (!live) {
        MarkdownContent(markdown = text, citations = sources, streaming = false)
        return
    }
    val (finished, tail) = remember(visible) { splitFrozenMarkdownPrefix(visible) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((index, part) in finished.withIndex()) {
            key(index) { MarkdownContent(markdown = part, citations = sources, streaming = false) }
        }
        if (tail.isNotBlank()) {
            key(-1) { MarkdownContent(markdown = tail, citations = sources, streaming = true) }
        }
    }
}

@Composable
internal fun typedReply(text: String, arrived: Boolean, streaming: Boolean = false, previous: String? = null): String {
    if (LocalReduceMotion.current || LocalOpenUiReducedMotion.current) return text
    val target by rememberUpdatedState(text)
    val live by rememberUpdatedState(streaming)
    val typing = remember { ReplyTyping() }
    var shown by remember {
        val initial = when {
            previous != null -> if (text.startsWith(previous)) previous else text
            arrived -> typing.advance("", text, streaming)
            else -> text
        }
        mutableStateOf(initial)
    }
    if (shown != text) {
        LaunchedEffect(Unit) {
            snapshotFlow { target }.collect {
                while (shown != target) {
                    if (target.startsWith(shown)) delay(ReplyCursor.FRAME_MS)
                    shown = typing.advance(shown, target, live)
                }
            }
        }
    }
    return if (text.startsWith(shown)) shown else text
}
