package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.AgentChatProjection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal val LocalPromptMotion = staticCompositionLocalOf<PromptMotion?> { null }

internal class PromptMotion {
    var field: LayoutCoordinates? = null
    var flight by mutableStateOf<PromptFlight?>(null)

    fun accepted(chat: AgentChatProjection, id: String, text: String) {
        val from = field?.takeIf { it.isAttached }?.boundsInRoot()
        flight = if (from == null || from.isEmpty || text.length > 240) null else PromptFlight(chat, id, text, from)
    }
}

internal class PromptFlight(val chat: AgentChatProjection, val id: String, val text: String, val from: Rect) {
    var target by mutableStateOf<Rect?>(null)
    val progress = Animatable(0f)

    fun destination() = Modifier.onGloballyPositioned {
        val rect = it.boundsInRoot()
        target = rect.takeIf { !rect.isEmpty && rect.height + 1 >= it.size.height }
    }.graphicsLayer {
        val rect = target ?: return@graphicsLayer
        val t = progress.value
        translationX = (from.left - rect.left) * (1f - t)
        translationY = (from.top - rect.top) * (1f - t)
        alpha = ((t - .62f) / .32f).coerceIn(0f, 1f)
    }
}

@Composable
internal fun PromptFlightOverlay(motion: PromptMotion) {
    val flight = motion.flight ?: return
    val reduced = LocalReduceMotion.current
    LaunchedEffect(flight, reduced) {
        try {
            if (reduced) return@LaunchedEffect
            withTimeoutOrNull(180) { snapshotFlow { flight.target }.first { it != null } } ?: return@LaunchedEffect
            flight.progress.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
        } finally {
            if (motion.flight === flight) motion.flight = null
        }
    }
    val start = flight.from
    val colors = LocalNothingSurfaceColors.current
    BasicText(
        flight.text,
        Modifier.clearAndSetSemantics { }
            .width(with(LocalDensity.current) { start.width.toDp() })
            .graphicsLayer {
                val end = flight.target ?: start
                val t = flight.progress.value
                translationX = start.left + (end.left - start.left) * t
                translationY = start.top + (end.top - start.top) * t
                alpha = if (flight.target == null) 0f else ((.94f - t) / .32f).coerceIn(0f, 1f)
            }
            .background(colors.userBubbleFill, RoundedCornerShape(18.dp))
            .padding(ChatStyle.padding),
        style = ChatStyle.body.copy(color = colors.userBubbleFg),
        maxLines = 4,
    )
}
