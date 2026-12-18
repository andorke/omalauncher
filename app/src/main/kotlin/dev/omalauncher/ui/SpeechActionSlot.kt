package dev.omalauncher.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import kotlin.math.PI
import kotlin.math.sin

internal fun Runtime.stopReadout() {
    if (speaker.readout?.reply == true) voice.stopReading() else speaker.stop()
}

@Composable
internal fun SpeechActionSlot(runtime: Runtime) {
    val reading = runtime.speaker.speaking
    val current = runtime.speaker.readout
    val reduced = LocalReduceMotion.current
    AnimatedContent(
        targetState = reading,
        modifier = Modifier.height(48.dp),
        contentAlignment = Alignment.Center,
        transitionSpec = {
            val enter = if (reduced) 0 else 170
            val exit = if (reduced) 0 else 105
            ((fadeIn(tween(enter)) + scaleIn(tween(enter), initialScale = 0.78f)) togetherWith
                (fadeOut(tween(exit)) + scaleOut(tween(exit), targetScale = 0.78f)))
                .using(SizeTransform(clip = false) { _, _ -> tween(enter) })
        },
        label = "speechAction",
    ) { playing ->
        if (!playing) {
            Spacer(Modifier.size(0.dp))
            return@AnimatedContent
        }
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale = animateFloatAsState(if (pressed) 0.87f else 1f, tween(if (reduced) 0 else 120), label = "speechPress")
        val stop: () -> Unit = {
            if (current != null && current === runtime.speaker.readout) runtime.stopReadout()
        }
        val label = stringResource(R.string.deck_action_stop_speak)
        val scheme = MaterialTheme.colorScheme
        val ink = scheme.onPrimary
        val phase = if (reduced) null else rememberInfiniteTransition(label = "reading")
            .animateFloat(0f, 2f * PI.toFloat(), infiniteRepeatable(tween(960, easing = LinearEasing)), label = "wave")
        Box(
            Modifier
                .size(48.dp)
                .then(if (reading) Modifier
                    .semantics { contentDescription = label }
                    .pointerInput(current) {
                        awaitEachGesture {
                            val down = awaitFirstDown(pass = PointerEventPass.Initial)
                            down.consume()
                            stop()
                        }
                    }
                    .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = stop)
                else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                Modifier.size(36.dp)
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                    }
                    .clip(CircleShape)
                    .background(scheme.primary),
            ) {
                val half = 4.5.dp.toPx()
                drawRoundRect(ink, center - Offset(half, half), Size(2 * half, 2 * half), CornerRadius(1.7.dp.toPx()))
                val wave = phase?.value ?: 0f
                for (i in 0..1) {
                    val dx = (8f + 3.5f * i).dp.toPx()
                    val dy = (5f - 1.8f * i + 1.9f * sin(wave - i * 1.6f)).dp.toPx()
                    for (side in -1..1 step 2) {
                        val x = center.x + side * dx
                        drawLine(ink, Offset(x, center.y - dy), Offset(x, center.y + dy), 2.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
    }
}
