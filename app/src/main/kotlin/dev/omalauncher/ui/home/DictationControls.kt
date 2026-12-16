package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.keyActivated
import dev.omalauncher.voice.Speech
import kotlinx.coroutines.launch

private const val MIC_HOLD_MS = 260L

internal enum class InputAction(val label: Int) {
    Mic(R.string.edge_wake_start),
    Send(R.string.voice_send),
    Queue(R.string.voice_send),
    StopJob(R.string.deck_stop),
}

@Composable
internal fun Modifier.dictationGlow(speech: Speech, active: Boolean, accent: Color, shape: Shape): Modifier {
    val reduced = LocalReduceMotion.current
    val light = remember { Animatable(0f) }
    LaunchedEffect(speech, active, reduced) {
        if (reduced) {
            light.snapTo(if (active) .42f else 0f)
        } else if (!active) {
            light.animateTo(0f, tween(125))
        } else {
            snapshotFlow {
                if (speech.preparing || speech.pausing) 0f
                else ((speech.level - .09f) * 2.4f).coerceIn(0f, 1f)
            }.collect { target ->
                val stiffness = if (target > light.value) 1250f else 240f
                launch { light.animateTo(target, spring(dampingRatio = 1f, stiffness = stiffness)) }
            }
        }
    }
    if (!active && light.value == 0f) return this
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val shine = Brush.horizontalGradient(
            0f to accent.copy(alpha = .4f),
            .28f to accent,
            .66f to accent.copy(alpha = .55f),
            1f to accent,
        )
        val rim = Stroke(4.dp.toPx())
        val halo = Stroke(10.dp.toPx())
        val wash = Stroke(21.dp.toPx())
        onDrawWithContent {
            val intensity = light.value
            if (intensity > 0f) {
                drawOutline(outline, shine, alpha = .06f * intensity, style = wash)
                drawOutline(outline, shine, alpha = .16f * intensity, style = halo)
            }
            drawContent()
            if (intensity > 0f) drawOutline(outline, shine, alpha = intensity, style = rim)
        }
    }
}

@Composable
internal fun InputControl(
    action: InputAction,
    accent: Color,
    foreground: Color,
    enabled: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
) {
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    val current by rememberUpdatedState(action)
    val available by rememberUpdatedState(enabled)
    val label = stringResource(action.label)
    val lastSend = remember { longArrayOf(-1000L) }
    val bounds = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val timeout = androidx.compose.ui.platform.LocalViewConfiguration.current.doubleTapTimeoutMillis
    fun activate(): Boolean {
        if (!available) return false
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastSend[0] < timeout) return false
        if (current == InputAction.Send || current == InputAction.Queue) lastSend[0] = now
        tap()
        return true
    }
    val reduced = LocalReduceMotion.current
    val send = action == InputAction.Send || action == InputAction.Queue
    val frame = animateFloatAsState(
        targetValue = if (send) 1f else 0f,
        animationSpec = if (reduced) snap() else tween(490, easing = FastOutSlowInEasing),
        label = "homeSend",
    )
    val job = animateFloatAsState(
        if (action == InputAction.StopJob) 1f else 0f,
        if (reduced) snap() else tween(250, easing = FastOutSlowInEasing),
        label = "stopJob",
    )
    val readiness = animateFloatAsState(
        if (enabled) 1f else 0f,
        if (reduced) snap() else tween(195, easing = FastOutSlowInEasing),
        label = "sendReady",
    )
    val palette = remember(accent, foreground) { sendPalette(accent, foreground) }
    val path = remember { Path() }
    Canvas(
        Modifier
            .size(PromptBarHeight)
            .semantics {
                contentDescription = label
                role = Role.Button
                if (!enabled) disabled()
                onClick { activate() }
            }
            .keyActivated({ activate() }, null, ring = true)
            .onGloballyPositioned { bounds[0] = it }
            .pointerInput(Unit) {
                val limit = 48.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val atDown = current
                    val origin = bounds[0]?.takeIf { it.isAttached }?.localToWindow(down.position) ?: return@awaitEachGesture
                    down.consume()
                    if (!available || down.uptimeMillis - lastSend[0] < timeout) return@awaitEachGesture
                    val short = withTimeoutOrNull(if (atDown == InputAction.Mic) MIC_HOLD_MS else viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val p = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                            if (p.isConsumed || event.changes.size > 1 || (p.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                return@withTimeoutOrNull false
                            }
                            if (!p.pressed) {
                                p.consume()
                                return@withTimeoutOrNull atDown != InputAction.Mic || p.uptimeMillis - down.uptimeMillis < MIC_HOLD_MS
                            }
                        }
                        @Suppress("UNREACHABLE_CODE")
                        false
                    }
                    if (!available || current != atDown) return@awaitEachGesture
                    if (short != null) {
                        if (short) activate()
                        return@awaitEachGesture
                    }
                    if (atDown != InputAction.Mic) return@awaitEachGesture
                    hold()
                    while (true) {
                        val p = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (p == null || p.isConsumed) {
                            cancel()
                            break
                        }
                        val layout = bounds[0]
                        if (layout == null || !layout.isAttached) {
                            cancel()
                            break
                        }
                        val delta = layout.localToWindow(p.position) - origin
                        p.consume()
                        when {
                            delta.x < -limit && delta.x <= delta.y -> { cancel(); break }
                            delta.y < -limit -> break
                            !p.pressed -> { release(); break }
                        }
                    }
                }
            },
    ) {
        val scale = size.minDimension / 56f
        withTransform({ scale(scale, scale, Offset.Zero) }) {
            val p = frame.value
            val stop = job.value
            val ready = readiness.value
            val radius = 18f + 8f * p * (1f - stop) + 2f * stop
            val tile = lerp(palette.waiting, palette.active, ready)
            val bounds = Offset(2f, 2f)
            val extent = Size(52f, 52f)
            drawRoundRect(tile, bounds, extent, CornerRadius(radius))
            if (ready < 1f) {
                drawRoundRect(
                    Color.White.copy(alpha = .38f * (1f - ready)),
                    Offset(2.6f, 2.6f), Size(50.8f, 50.8f), CornerRadius(radius - .6f), style = Stroke(1.2f),
                )
            }
            drawCrownedSend(path, p, stop, palette.ink, ready)
        }
    }
}

internal class SendPalette(val waiting: Color, val active: Color, val ink: Color)

internal fun sendPalette(accent: Color, foreground: Color): SendPalette {
    val active = accent.copy(alpha = 1f)
    val darkInk = active.luminance() >= .18f
    val waiting = lerp(if (darkInk) Color(0xFFA6A4B5) else Color(0xFF515061), active, .16f)
    val preferred = foreground.copy(alpha = 1f)
    val luma = preferred.luminance() + .05f
    val worst = if (darkInk) minOf(waiting.luminance(), active.luminance()) + .05f
        else maxOf(waiting.luminance(), active.luminance()) + .05f
    val ink = when {
        darkInk && worst >= 4.5f * luma || !darkInk && luma >= 4.5f * worst -> preferred
        darkInk -> Color.Black
        else -> Color.White
    }
    return SendPalette(waiting, active, ink)
}

private val capsule = floatArrayOf(
    -4f,-3f, -4f,-6.8f, -3.4f,-9.1f, -1.85f,-10.65f, 0f,-11f, 1.85f,-10.65f, 3.4f,-9.1f, 4f,-6.8f,
    4f,-3f, 4f,-.6f, 3.5f,1.3f, 1.9f,3f, 0f,3.4f, -1.9f,3f, -3.5f,1.3f, -4f,-.6f,
)
private val plane = floatArrayOf(
    -10.7f,-.85f, -6f,-3.2f, -2f,-4.95f, 3.8f,-7.5f, 10.6f,-10.3f, 9.7f,-5.1f, 8.7f,.1f, 7.62f,5.3f,
    6.55f,10.45f, 3.35f,8.15f, .4f,5.89f, -2.25f,3.65f, -3.6f,2.45f, -5.7f,1.52f, -7.5f,.71f, -9f,-.08f,
)
private val crown = floatArrayOf(-4f,1.4f, -5.25f,-3.65f, -2.1f,-1.9f, 0f,-5.8f, 2.1f,-1.9f, 5.25f,-3.65f, 4f,1.4f)

private val stopSquare = floatArrayOf(
    -6f,-3.6f, -5.3f,-5.3f, -3.6f,-6f, 0f,-6f, 3.6f,-6f, 5.3f,-5.3f, 6f,-3.6f, 6f,0f,
    6f,3.6f, 5.3f,5.3f, 3.6f,6f, 0f,6f, -3.6f,6f, -5.3f,5.3f, -6f,3.6f, -6f,0f,
)

private fun DrawScope.drawCrownedSend(path: Path, phase: Float, stop: Float, ink: Color, ready: Float) {
    val u = (phase / .76f).coerceIn(0f, 1f)
    val flight = phase * (1f - stop)
    val scale = 1f - (.09f - .055f * ready) * flight
    val x = 28f - flight
    val y = 28f + (3.4f - .85f * ready) * flight
    if (u < 1f && stop < 1f) {
        val half = 8.5f * (1f - u) * (1f - stop)
        val stem = ink.copy(alpha = (1f - u) * (1f - stop))
        path.reset()
        path.moveTo(28f - half, 27f)
        path.cubicTo(28f - half, 38f - u * 8f, 28f + half, 38f - u * 8f, 28f + half, 27f)
        drawPath(path, stem, style = Stroke(2.15f, cap = StrokeCap.Round))
        drawLine(stem, Offset(28f, 35f - 6f * u), Offset(28f, 38.6f - 9f * u), 2.3f, StrokeCap.Round)
    }
    path.reset()
    fun coord(i: Int): Float {
        val point = scale * (capsule[i] + (plane[i] - capsule[i]) * u)
        return point + (stopSquare[i] - point) * stop
    }
    path.moveTo(x + coord(0), y + coord(1))
    for (i in 2 until plane.size step 2) path.lineTo(x + coord(i), y + coord(i + 1))
    path.close()
    if (stop > 0f) drawPath(path, ink, alpha = stop)
    drawPath(path, ink, style = Stroke(2.15f, join = StrokeJoin.Round))
    if (u > 0f && stop < 1f) drawLine(ink.copy(alpha = (1f - stop) * u), Offset(x - 2.7f * u * scale, y + 2.8f * u * scale), Offset(x + 9.1f * u * scale, y - 8.9f * u * scale), 2f * scale, StrokeCap.Round)
    val g = ((phase - .26f) / .74f).coerceIn(0f, 1f) * (1f - stop)
    if (g == 0f) return
    withTransform({ rotate(-9f, Offset(22f, 23f - 4f * g)) }) {
        path.reset()
        path.moveTo(22f + crown[0] * g, 23f + (crown[1] - 4f) * g)
        for (i in 2 until crown.size step 2) path.lineTo(22f + crown[i] * g, 23f + (crown[i + 1] - 4f) * g)
        path.close()
        drawPath(path, lerp(Color(0xFFFFEDBA), Color(0xFFFFCE62), ready))
        drawPath(path, Color(0xFF512B25), style = Stroke(1.3f * g, join = StrokeJoin.Round))
        for (i in 2..10 step 4) drawCircle(Color(0xFF512B25), 1.05f * g, Offset(22f + crown[i] * g, 23f + (crown[i + 1] - 4f) * g))
    }
}
