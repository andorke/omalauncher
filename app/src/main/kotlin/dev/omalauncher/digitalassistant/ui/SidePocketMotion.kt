package dev.omalauncher.digitalassistant.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
    val wave: Float,
) {
    val rail get() = (compact + coils).coerceIn(0f, 1f)
}

@Composable
internal fun pocketMotion(target: PocketFrame, reduced: Boolean): State<PocketFrame> {
    if (reduced) return rememberUpdatedState(target)
    val transition = updateTransition(target, label = "sidePocket")
    @Composable
    fun channel(label: String, value: (PocketFrame) -> Float) = transition.animateFloat(
        transitionSpec = {
            val rail = initialState.coils != targetState.coils
            tween(if (rail) 390 else 270, easing = androidx.compose.animation.core.EaseInOutSine)
        },
        label = label,
    ) { value(it) }
    val width = channel("width") { it.width }
    val height = channel("height") { it.height }
    val cardHeight = channel("cardHeight") { it.cardHeight }
    val offset = channel("cardOffset") { it.cardOffset }
    val overhang = channel("cardOverhang") { it.cardOverhang }
    val coils = channel("coils") { it.coils }
    val compact = channel("compact") { it.compact }
    val chat = channel("chat") { it.chat }
    val wave = channel("wave") { it.wave }
    return remember(transition) {
        derivedStateOf {
            PocketFrame(
                width.value, height.value, cardHeight.value, offset.value, overhang.value,
                coils.value.coerceIn(0f, 1f), compact.value.coerceIn(0f, 1f), chat.value.coerceIn(0f, 1f),
                wave.value.coerceAtLeast(0f),
            )
        }
    }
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
