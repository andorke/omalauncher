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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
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
    Stop(R.string.voice_stop),
    Revoke(R.string.files_cancel),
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
    primary: Boolean,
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
    val cancelLabel = stringResource(R.string.files_cancel)
    val lastSend = remember { longArrayOf(-1000L) }
    val bounds = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val timeout = androidx.compose.ui.platform.LocalViewConfiguration.current.doubleTapTimeoutMillis
    fun activate(): Boolean {
        if (!available) return false
        val now = android.os.SystemClock.uptimeMillis()
        if (primary && now - lastSend[0] < timeout) return false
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
    val path = remember { Path() }
    Canvas(
        Modifier
            .size(if (primary) PromptBarHeight else 48.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
                if (!enabled) disabled()
                if (action == InputAction.Stop) {
                    customActions = listOf(CustomAccessibilityAction(cancelLabel) { cancel(); true })
                }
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
                    if (!available || primary && down.uptimeMillis - lastSend[0] < timeout) return@awaitEachGesture
                    if (atDown == InputAction.Stop || atDown == InputAction.Revoke) {
                        tap()
                        return@awaitEachGesture
                    }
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
            val center = Offset(28f, 28f)
            if (action == InputAction.Stop || action == InputAction.Revoke || action == InputAction.StopJob) {
                val color = if (action == InputAction.StopJob) accent else Color(0xFFFFBBAA)
                drawCircle(if (action == InputAction.StopJob) foreground else Color(0xFF442C2C), 22f, center)
                if (action == InputAction.Revoke) {
                    drawLine(color, Offset(22f, 22f), Offset(34f, 34f), 2.5f, StrokeCap.Round)
                    drawLine(color, Offset(34f, 22f), Offset(22f, 34f), 2.5f, StrokeCap.Round)
                } else {
                    drawRoundRect(color, Offset(21f, 21f), Size(14f, 14f), CornerRadius(3.2f))
                }
            } else {
                val p = frame.value
                if (primary) {
                    val radius = 18f + 8f * p
                    drawRoundRect(accent.copy(alpha = if (enabled) 1f else .43f), Offset(2f, 2f), Size(52f, 52f), CornerRadius(radius))
                }
                drawCrownedSend(path, p, if (primary) foreground else accent, enabled)
            }
        }
    }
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

private fun DrawScope.drawCrownedSend(path: Path, phase: Float, color: Color, enabled: Boolean) {
    val u = (phase / .76f).coerceIn(0f, 1f)
    val scale = 1f - .17f * phase
    val x = 28f - phase
    val y = 28f + 2.7f * phase
    val ink = color.copy(alpha = if (enabled) 1f else .76f)
    if (u < 1f) {
        val half = 8.5f * (1f - u)
        val stem = ink.copy(alpha = ink.alpha * (1f - u))
        path.reset()
        path.moveTo(28f - half, 27f)
        path.cubicTo(28f - half, 38f - u * 8f, 28f + half, 38f - u * 8f, 28f + half, 27f)
        drawPath(path, stem, style = Stroke(2.15f, cap = StrokeCap.Round))
        drawLine(stem, Offset(28f, 35f - 6f * u), Offset(28f, 38.6f - 9f * u), 2.3f, StrokeCap.Round)
    }
    path.reset()
    fun coord(i: Int) = scale * (capsule[i] + (plane[i] - capsule[i]) * u)
    path.moveTo(x + coord(0), y + coord(1))
    for (i in 2 until plane.size step 2) path.lineTo(x + coord(i), y + coord(i + 1))
    path.close()
    drawPath(path, ink, style = Stroke(2.1f * scale, join = StrokeJoin.Round))
    if (u > 0f) drawLine(ink.copy(alpha = ink.alpha * u), Offset(x - 2.7f * u * scale, y + 2.8f * u * scale), Offset(x + 9.1f * u * scale, y - 8.9f * u * scale), 2f * scale, StrokeCap.Round)
    val g = ((phase - .26f) / .74f).coerceIn(0f, 1f)
    if (g == 0f) return
    withTransform({ rotate(-9f, Offset(22f, 23f - 4f * g)) }) {
        path.reset()
        path.moveTo(22f + crown[0] * g, 23f + (crown[1] - 4f) * g)
        for (i in 2 until crown.size step 2) path.lineTo(22f + crown[i] * g, 23f + (crown[i + 1] - 4f) * g)
        path.close()
        drawPath(path, Color(0xFFFFCE62).copy(alpha = ink.alpha))
        drawPath(path, Color(0xFF512B25).copy(alpha = ink.alpha), style = Stroke(1.3f * g, join = StrokeJoin.Round))
        for (i in 2..10 step 4) drawCircle(Color(0xFF512B25), 1.05f * g, Offset(22f + crown[i] * g, 23f + (crown[i + 1] - 4f) * g))
    }
}
