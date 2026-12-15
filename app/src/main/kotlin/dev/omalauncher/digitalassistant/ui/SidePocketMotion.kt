package dev.omalauncher.digitalassistant.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics

internal data class PocketFrame(
    val width: Float,
    val height: Float,
    val cardHeight: Float,
    val cardOffset: Float,
    val cardOverhang: Float,
    val coils: Float,
    val compact: Float,
    val chat: Float,
) {
    val rail get() = (compact + coils).coerceIn(0f, 1f)
}

@Composable
internal fun pocketMotion(target: PocketFrame, reduced: Boolean): PocketFrame {
    if (reduced) return target
    val transition = updateTransition(target, label = "sidePocket")
    @Composable
    fun channel(label: String, value: (PocketFrame) -> Float) = transition.animateFloat(
        transitionSpec = { tween(if (targetState.coils > initialState.coils) 360 else 280) },
        label = label,
    ) { value(it) }.value
    return PocketFrame(
        channel("width") { it.width },
        channel("height") { it.height },
        channel("cardHeight") { it.cardHeight },
        channel("cardOffset") { it.cardOffset },
        channel("cardOverhang") { it.cardOverhang },
        channel("coils") { it.coils }.coerceIn(0f, 1f),
        channel("compact") { it.compact }.coerceIn(0f, 1f),
        channel("chat") { it.chat }.coerceIn(0f, 1f),
    )
}

internal fun Modifier.pocketActions(enabled: Boolean): Modifier =
    if (enabled) zIndex(1f) else clearAndSetSemantics {}.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            }
        }
    }
