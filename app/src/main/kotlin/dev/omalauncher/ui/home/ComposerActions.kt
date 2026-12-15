package dev.omalauncher.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion

@Composable
internal fun ComposerMediaButton(open: Boolean, attached: Boolean, accent: Color, onClick: () -> Unit) {
    val colors = LocalNothingSurfaceColors.current
    val reduced = LocalReduceMotion.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val frame = animateFloatAsState(if (open) 1f else 0f, tween(if (reduced) 0 else 180), label = "mediaFrame")
    val shrink = animateFloatAsState(if (pressed && !reduced) .86f else 1f, tween(90), label = "mediaPress")
    val label = stringResource(R.string.deck_add_media)
    Box(
        Modifier.size(48.dp).semantics { contentDescription = label }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier.size(38.dp).graphicsLayer { scaleX = shrink.value; scaleY = shrink.value }
                .background(colors.headerPillFill, CircleShape)
                .border(1.dp, if (attached) accent else colors.border, CircleShape),
        ) {
            val p = frame.value
            val u = size.width / 38f
            val ink = lerp(accent, Color.White, .12f * p)
            drawCircle(accent.copy(alpha = if (attached) .18f else .07f + p * .08f))
            repeat(4) { i ->
                rotate(i * 90f) {
                    val joint = center + Offset(-8f, -8f) * (p * u)
                    drawLine(ink, joint, center + Offset(-8f, -2.6f * p) * u, 2.1f * u, StrokeCap.Round)
                    if (p > 0f) drawLine(ink, joint, center + Offset(-2.6f, -8f) * (p * u), 2.1f * u, StrokeCap.Round)
                }
            }
            if (p > 0f) drawCircle(ink, p * 2.4f * u)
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
