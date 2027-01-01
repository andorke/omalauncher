package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.AgentChatProjection
import dev.omalauncher.voice.AgentTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal val LocalPromptMotion = staticCompositionLocalOf<PromptMotion?> { null }

internal class PromptMotion {
    var field: LayoutCoordinates? = null
    var flight by mutableStateOf<PromptFlight?>(null)
        private set

    fun accepted(chat: AgentChatProjection, id: String) {
        val from = field?.takeIf { it.isAttached }?.boundsInRoot()
        flight = if (from == null || from.isEmpty) null else PromptFlight(this, chat, id, from)
    }

    fun finish(expected: PromptFlight? = flight) {
        if (flight === expected) flight = null
    }
}

internal class PromptSubmission(private val tab: AgentTab) {
    private val previous = lastUserId()
    private val pending = tab.queue.mapTo(HashSet()) { it.id }

    private fun lastUserId() = tab.chat.state.messages.lastOrNull { it.role == dev.ai.elements.core.model.Role.USER }?.id

    fun accepted(motion: PromptMotion?): Boolean {
        val queued = tab.queue.lastOrNull()?.id?.takeUnless { it in pending }
        val id = queued ?: lastUserId()?.takeUnless { it == previous }
        if (id != null) motion?.accepted(tab.chat, id)
        return queued != null
    }
}

internal fun promptFlightPosition(from: Rect, to: Rect, viewport: Size, rtl: Boolean, progress: Float): Offset {
    val startX = if (rtl) from.right - to.width else from.left
    val startY = minOf(from.center.y - to.height / 2f, from.bottom - to.height)
    val x = startX.coerceIn(0f, (viewport.width - to.width).coerceAtLeast(0f))
    val y = startY.coerceIn(0f, (viewport.height - to.height).coerceAtLeast(0f)).coerceAtLeast(to.top)
    val remaining = 1f - progress
    return Offset(to.left + (x - to.left) * remaining * remaining, to.top + (y - to.top) * remaining)
}

internal class PromptFlight(
    private val motion: PromptMotion,
    private val chat: AgentChatProjection,
    private val id: String,
    private val from: Rect,
) {
    private val epoch = chat.epoch
    val progress = Animatable(0f)
    var target by mutableStateOf<LayoutCoordinates?>(null)
        private set
    private var destinationBounds by mutableStateOf(Rect.Zero)
        private set
    var layer by mutableStateOf<GraphicsLayer?>(null)
        private set

    fun matches(owner: AgentChatProjection, messageId: String?) =
        chat === owner && chat.epoch == epoch && id == messageId

    fun position(origin: Offset, viewport: Size, rtl: Boolean): Offset? {
        val bubble = target?.takeIf { it.isAttached } ?: return null
        val end = Rect(bubble.positionInRoot() - origin, destinationBounds.size)
        return promptFlightPosition(fieldBounds().translate(-origin), end, viewport, rtl, progress.value)
    }

    private fun fieldBounds(): Rect {
        val editor = motion.field?.takeIf { it.isAttached } ?: return from
        val bottom = editor.positionInRoot().y + editor.size.height
        return from.translate(Offset(0f, bottom - from.bottom))
    }

    fun feedOffset(gap: Float, maxTravel: Float): Float {
        val bubble = target ?: return 0f
        val remaining = 1f - progress.value
        return minOf(maxTravel, bubble.size.height + gap) * remaining * remaining
    }

    @Composable
    fun destination(): Modifier {
        val bubble = rememberGraphicsLayer()
        DisposableEffect(this, bubble) {
            onDispose {
                layer = null
                target = null
                motion.finish(this@PromptFlight)
            }
        }
        return Modifier.onGloballyPositioned {
            if (target == null) {
                val visible = it.boundsInRoot()
                if (visible.isEmpty || visible.width + 1f < it.size.width || visible.height + 1f < it.size.height) {
                    motion.finish(this)
                    return@onGloballyPositioned
                }
            }
            target = it
            destinationBounds = Rect(it.positionInRoot(), it.size.toSize())
            layer = bubble
        }.graphicsLayer().drawWithContent {
            if (motion.flight !== this@PromptFlight || target == null) {
                drawContent()
            } else {
                bubble.record { this@drawWithContent.drawContent() }
            }
        }
    }
}

internal fun Modifier.promptHint(motion: PromptMotion?): Modifier = if (motion == null) this else graphicsLayer {
    val progress = motion.flight?.progress?.value ?: 1f
    alpha = ((progress - .55f) / .4f).coerceIn(0f, 1f)
}

@Composable
internal fun PromptFlightOverlay(motion: PromptMotion) {
    val flight = motion.flight ?: return
    val reduced = LocalReduceMotion.current
    LaunchedEffect(flight, reduced) {
        try {
            if (reduced) return@LaunchedEffect
            withTimeoutOrNull(180) { snapshotFlow { flight.layer }.first { it != null } } ?: return@LaunchedEffect
            flight.progress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        } finally {
            motion.finish(flight)
        }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var host by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { host = it }.graphicsLayer()) {
        val root = host?.takeIf { it.isAttached } ?: return@Canvas
        val layer = flight.layer?.takeUnless { it.isReleased } ?: return@Canvas
        val position = flight.position(root.positionInRoot(), size, rtl) ?: return@Canvas
        translate(position.x, position.y) { drawLayer(layer) }
    }
}
