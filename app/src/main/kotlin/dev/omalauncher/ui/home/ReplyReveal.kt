package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.openui.LocalOpenUiReducedMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal const val REPLY_REVEAL_MS = 300

private class ReplyReveal(initial: String, val scope: CoroutineScope) {
    private class Word(val start: Int, val end: Int) {
        val opacity = Animatable(0f)
        lateinit var path: Path
    }

    private var previous = initial
    private val words = mutableStateListOf<Word>()
    private val paint = Paint()

    fun layout(result: TextLayoutResult) {
        val text = result.layoutInput.text.text
        if (!text.startsWith(previous)) {
            words.clear()
        } else if (text.length > previous.length) {
            val word = Word(previous.length, text.length)
            words.add(word)
            scope.launch {
                word.opacity.animateTo(1f, tween(REPLY_REVEAL_MS))
                words.remove(word)
            }
        }
        previous = text
        for (word in words) word.path = result.getPathForRange(word.start, word.end)
    }

    val modifier = Modifier.drawWithContent {
        if (words.isEmpty()) {
            drawContent()
        } else {
            drawContext.canvas.withSaveLayer(Rect(Offset.Zero, size), paint) {
                this@drawWithContent.drawContent()
                for (word in words) {
                    drawPath(word.path, Color.Black, alpha = 1f - word.opacity.value, blendMode = BlendMode.DstOut)
                }
            }
        }
    }
}

@Composable
internal fun ReplyText(
    text: String,
    arrived: Boolean,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val visible = typedReply(text, arrived)
    RevealedText(visible, if (arrived) "" else visible, style, maxLines, overflow)
}

@Composable
internal fun RevealedText(
    visible: String,
    initial: String,
    style: TextStyle,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val reveal = if (LocalReduceMotion.current || LocalOpenUiReducedMotion.current) null else {
        val scope = rememberCoroutineScope()
        remember { ReplyReveal(initial, scope) }
    }
    BasicText(
        text = visible,
        modifier = reveal?.modifier ?: Modifier,
        style = style,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = reveal?.let { it::layout },
    )
}
