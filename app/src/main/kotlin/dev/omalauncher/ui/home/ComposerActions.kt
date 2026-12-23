package dev.omalauncher.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.keyActivated

internal enum class ComposerIcon { Media, Apps, Search }

internal object RecordingStopColors {
    val ink = Color(0xFFFFBBAA)
    val fill = Color(0xFF442C2C)
}

@Composable
internal fun ComposerLeadingButton(
    icon: ComposerIcon,
    recording: Boolean,
    revoking: Boolean,
    open: Boolean,
    attached: Boolean,
    accent: Color,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = LocalNothingSurfaceColors.current
    val reduced = LocalReduceMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    @Composable
    fun phase(active: Boolean, duration: Int, label: String) = animateFloatAsState(
        if (active) 1f else 0f, if (reduced) snap() else tween(duration), label = label,
    )
    val stop = phase(recording, if (recording) 225 else 255, "recordingStop")
    val revoke = phase(recording && revoking, 160, "revoke")
    val frame = phase(open, 180, "mediaFrame")
    val press = phase(pressed && !recording, 90, "mediaPress")
    val stopNow by rememberUpdatedState(onStop)
    val cancelLabel = stringResource(R.string.files_cancel)
    val label = when {
        recording && revoking -> cancelLabel
        recording -> stringResource(R.string.voice_stop)
        icon == ComposerIcon.Media -> stringResource(R.string.deck_add_media)
        else -> stringResource(R.string.home_prompt_hint_short)
    }
    val input = if (recording) {
        Modifier.semantics {
            role = Role.Button
            if (!revoking) customActions = listOf(CustomAccessibilityAction(cancelLabel) { onCancel(); true })
            onClick { stopNow(); true }
        }.keyActivated({ stopNow() }, null, ring = true).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                stopNow()
            }
        }
    } else {
        Modifier.clickable(source, indication = null, role = Role.Button, onClick = onClick)
    }
    Canvas(Modifier.size(48.dp).semantics { contentDescription = label }.then(input)) {
        val p = stop.value
        val rest = 1f - p
        val cross = revoke.value
        val media = icon == ComposerIcon.Media
        val u = size.minDimension / 48f * (1f - .14f * press.value)
        withTransform({ scale(u, u, center) }) {
            val f = frame.value
            val rose = RecordingStopColors.ink
            val ink = lerp(lerp(accent, Color.White, .12f * f), rose, p)
            val radius = if (media) 19f else 19f * p
            if (radius > 0f) {
                val idle = if (media) colors.headerPillFill else Color.Transparent
                drawCircle(lerp(idle, RecordingStopColors.fill, p), radius)
                if (media) drawCircle(accent, radius, alpha = rest * if (attached) .18f else .07f + f * .08f)
                val border = if (attached) accent else colors.border
                drawCircle(lerp(border, rose.copy(alpha = .24f), p), (radius - .5f).coerceAtLeast(0f), style = Stroke(1f))
            }
            if (rest > 0f) {
                when (icon) {
                    ComposerIcon.Media -> {
                        repeat(4) { i ->
                            rotate(i * 90f + 45f * p) {
                                val joint = center + Offset(-8f, -8f) * (f * rest)
                                val arm = center + Offset(-8f, -2.6f * f) * rest
                                drawLine(ink, joint, arm, 2.1f + 3f * p, StrokeCap.Round)
                                if (f > 0f) drawLine(ink, joint, center + Offset(-2.6f, -8f) * (f * rest), 2.1f, StrokeCap.Round)
                            }
                        }
                        if (f > 0f) drawCircle(ink, f * 2.4f * rest)
                    }
                    ComposerIcon.Apps -> repeat(4) { i ->
                        rotate(90f * i + 45f * p) {
                            drawCircle(ink, 2.1f + p, center + Offset(3.6f, 3.6f) * rest)
                        }
                    }
                    ComposerIcon.Search -> {
                        drawCircle(ink, 6f * rest, center - Offset(2f, 2f) * rest, style = Stroke(1.8f + 2f * p))
                        drawLine(ink, center + Offset(2.5f, 2.5f) * rest, center + Offset(8f, 8f) * rest, 1.8f, StrokeCap.Round)
                    }
                }
            }
            val block = 6.2f * p * (1f - cross)
            if (block > 0f) {
                rotate(-24f * rest + 45f * cross) {
                    drawRoundRect(ink, center - Offset(block, block), Size(2f * block, 2f * block), CornerRadius(block * (.42f + .5f * rest)))
                }
            }
            if (cross > 0f) {
                val arm = Offset(5.5f, 5.5f) * cross
                repeat(2) { i -> rotate(90f * i) { drawLine(ink, center - arm, center + arm, 2.3f, StrokeCap.Round) } }
            }
        }
    }
}

@Composable
internal fun ComposerClearButton(visible: Boolean, accent: Color, onClick: () -> Unit) {
    val reduced = LocalReduceMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val progress = animateFloatAsState(if (visible) 1f else 0f, tween(if (reduced) 0 else if (visible) 155 else 110), label = "clearDraft")
    val label = stringResource(R.string.deck_clear_text)
    val press = animateFloatAsState(if (pressed) 1f else 0f, tween(if (reduced) 0 else 90), label = "clearPress")
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(26.dp).graphicsLayer {
            val p = progress.value
            alpha = p
            rotationZ = (p - 1f) * 35f
            scaleX = .65f + .35f * p
            scaleY = scaleX
        }) {
            val arm = size.width * (.155f - if (reduced) 0f else .04f * press.value)
            drawCircle(accent.copy(alpha = .11f + .14f * press.value))
            repeat(2) { i ->
                rotate(90f * i) {
                    val d = Offset(arm, arm)
                    drawLine(accent, center - d, center + d, 1.8.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        if (visible) {
            Box(
                Modifier.matchParentSize().semantics { contentDescription = label }
                    .clickable(source, indication = null, role = Role.Button, onClick = onClick),
            )
        }
    }
}

@Composable
internal fun DictationUndo(edit: dev.omalauncher.voice.DictationEdit, accent: Color) {
    val label = stringResource(R.string.editor_key_undo)
    Box(
        Modifier.size(48.dp).semantics { contentDescription = label }.clickable(role = Role.Button, onClick = edit::undo),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            dev.omalauncher.ui.Icons.Undo, null, Modifier.size(21.dp),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(accent),
        )
    }
}

@Composable
internal fun Modifier.dictationProgress(edit: dev.omalauncher.voice.DictationEdit?, accent: Color): Modifier {
    if (edit == null) return this
    val alpha = animateFloatAsState(if (edit.pending) .7f else 0f, tween(if (LocalReduceMotion.current) 0 else 120), label = "dictation")
    return drawBehind {
        if (alpha.value > 0f) {
            val y = size.height - 2.dp.toPx()
            drawLine(accent, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), StrokeCap.Round, alpha = alpha.value)
        }
    }
}
