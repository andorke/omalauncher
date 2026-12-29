package dev.omalauncher.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import dev.ai.elements.core.model.SourcePart
import dev.ai.elements.ui.markdown.MarkdownContent
import dev.ai.elements.ui.theme.AiSpacing
import dev.ai.elements.ui.theme.AiType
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
    val fresh = arrived || cursor != null
    val visible = typedReply(text, fresh, streaming, cursor?.visible)
    if (cursor != null) SideEffect {
        val previous = cursor.visible
        if (previous == null || !text.startsWith(previous) || visible.length > previous.length) cursor.visible = visible
    }
    val reduced = LocalReduceMotion.current || LocalOpenUiReducedMotion.current
    val initial = remember { cursor?.visible?.takeIf { text.startsWith(it) } ?: if (fresh) "" else visible }
    val live = streaming || visible.length < text.length
    var settled by remember(text, live, reduced) { mutableStateOf(!live && (reduced || initial == text)) }
    if (settled) {
        MarkdownContent(markdown = text, citations = sources, streaming = false)
        return
    }
    if (!live) LaunchedEffect(text) {
        delay(REPLY_REVEAL_MS.toLong())
        settled = true
    }
    val (finished, tail) = remember(visible) { splitFrozenMarkdownPrefix(visible) }
    val resize = if (reduced) Modifier else Modifier.animateContentSize(tween(110))
    Column(Modifier.fillMaxWidth().then(resize), verticalArrangement = Arrangement.spacedBy(AiSpacing.m)) {
        var offset = 0
        for (index in 0..finished.size) {
            val part = finished.getOrNull(index) ?: tail
            if (part.isBlank()) continue
            val start = visible.indexOf(part, offset).coerceAtLeast(offset)
            offset = start + part.length
            key(index) {
                val plain = remember(part) { canRevealAsText(part) }
                if (plain && sources.isEmpty()) {
                    val seen = remember { part.take((initial.length - start).coerceIn(0, part.length)) }
                    RevealedText(part, seen, AiType.body.copy(color = MaterialTheme.colorScheme.onSurface))
                } else {
                    MarkdownContent(markdown = part, citations = sources, streaming = live && index == finished.size)
                }
            }
        }
    }
}

private val MARKDOWN = Regex("""[\n\r\t`*_~|<>&\\#\[\]$]|^\s*(?:[-+]|\d+[.)])\s|://|  """)

internal fun canRevealAsText(text: String) = !MARKDOWN.containsMatchIn(text)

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
