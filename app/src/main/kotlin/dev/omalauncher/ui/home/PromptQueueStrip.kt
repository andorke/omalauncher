package dev.omalauncher.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.voice.QueuedPrompt

@Composable
internal fun PromptQueueStrip(
    items: List<QueuedPrompt>,
    paused: Boolean,
    onRemove: (String) -> Unit,
    onEdit: (String) -> Unit,
    onSendNow: (String) -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(shape)
            .background(lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.08f).copy(alpha = 0.96f))
            .border(1.dp, lerp(scheme.outlineVariant, scheme.primary, if (paused) 0.18f else 0.32f), shape)
            .animateContentSize(spring(dampingRatio = 0.86f, stiffness = 520f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (paused) scheme.onSurfaceVariant else scheme.primary),
                )
                BasicText(
                    stringResource(if (paused) R.string.deck_queue_paused else R.string.deck_queue_title, items.size),
                    style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
            }
            if (paused) {
                BasicText(
                    stringResource(R.string.deck_queue_resume),
                    Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onResume)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MonoCode.copy(color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
            }
        }
        for (item in items.take(3)) {
            val label =
                item.text.trim().ifEmpty { item.displayText?.trim().orEmpty() }.ifEmpty {
                    item.attachments.joinToString(", ") { it.displayName }
                }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onEdit(item.id) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText(
                    label,
                    Modifier.weight(1f),
                    style = Mono.copy(color = scheme.onSurface, fontSize = 13.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.attachments.isNotEmpty()) {
                    BasicText(
                        "+${item.attachments.size}",
                        style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
                        maxLines = 1,
                    )
                }
                BasicText(
                    stringResource(R.string.deck_queue_send_now),
                    Modifier
                        .clip(CircleShape)
                        .clickable { onSendNow(item.id) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MonoCode.copy(color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .clickable { onRemove(item.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    QueueRemoveGlyph(scheme.onSurfaceVariant)
                }
            }
        }
        if (items.size > 3) {
            BasicText(
                "+${items.size - 3}",
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.5.sp),
            )
        }
    }
}

@Composable
private fun QueueRemoveGlyph(color: Color) {
    Canvas(Modifier.size(9.dp)) {
        val w = size.width
        val s = 1.5.dp.toPx()
        drawLine(color, Offset(0f, 0f), Offset(w, w), s, StrokeCap.Round)
        drawLine(color, Offset(w, 0f), Offset(0f, w), s, StrokeCap.Round)
    }
}

@Composable
internal fun QueueSendIcon(color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 20f
        val s = 2f * u
        drawLine(color, Offset(10f * u, 12.5f * u), Offset(10f * u, 3.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(5.6f * u, 7.6f * u), Offset(10f * u, 3.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(14.4f * u, 7.6f * u), Offset(10f * u, 3.5f * u), s, StrokeCap.Round)
        drawLine(color, Offset(4.5f * u, 16.5f * u), Offset(15.5f * u, 16.5f * u), s, StrokeCap.Round)
    }
}
