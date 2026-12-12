package dev.omalauncher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun SpeechStopPill(
    visible: Boolean,
    modifier: Modifier = Modifier,
    onStop: () -> Unit,
) {
    val reduced = LocalReduceMotion.current
    val enterMs = if (reduced) 0 else 180
    val exitMs = if (reduced) 0 else 120
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(tween(enterMs), Alignment.Bottom) + fadeIn(tween(enterMs)),
        exit = shrinkVertically(tween(exitMs), Alignment.Bottom) + fadeOut(tween(exitMs)),
    ) {
        val scheme = MaterialTheme.colorScheme
        val ink = scheme.onPrimaryContainer
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(enabled = visible, role = Role.Button, onClick = onStop)
                .padding(vertical = 5.dp)
                .background(scheme.primaryContainer, CircleShape)
                .heightIn(min = 38.dp)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val phase = if (reduced) null else rememberInfiniteTransition(label = "reading")
                .animateFloat(0f, 2f * PI.toFloat(), infiniteRepeatable(tween(960, easing = LinearEasing)), label = "wave")
            Canvas(Modifier.size(32.dp, 18.dp)) {
                drawRoundRect(ink, Offset(0f, 4.dp.toPx()), Size(10.dp.toPx(), 10.dp.toPx()), CornerRadius(2.dp.toPx()))
                repeat(4) { i ->
                    val x = (17 + 4 * i).dp.toPx()
                    val h = (4f + 2.5f * sin((phase?.value ?: 0f) - i * 1.6f)).dp.toPx()
                    drawLine(ink, Offset(x, center.y - h), Offset(x, center.y + h), 2.dp.toPx(), StrokeCap.Round)
                }
            }
            Text(
                stringResource(R.string.deck_action_stop_speak),
                color = ink,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
