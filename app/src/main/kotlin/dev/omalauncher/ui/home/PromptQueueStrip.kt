package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.voice.QueuedPrompt

@Composable
internal fun PromptQueueStrip(
    items: List<QueuedPrompt>,
    paused: Boolean,
    onRemove: (String) -> Unit,
    onEdit: ((String) -> Unit)?,
    onSendNow: (String) -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val colors = LocalNothingSurfaceColors.current
    val reduced = LocalReduceMotion.current
    val shape = RoundedCornerShape(DeckBubbleShape.OUTER_DP.dp)
    val remove = stringResource(R.string.home_remove)
    Column(
        modifier.fillMaxWidth().padding(bottom = 6.dp)
            .clip(shape).background(colors.cardFill).border(1.dp, colors.border, shape)
            .then(if (reduced) Modifier else Modifier.animateContentSize(spring(dampingRatio = .9f, stiffness = 520f)))
            .heightIn(max = 206.dp).verticalScroll(rememberScrollState()).padding(ChatStyle.padding),
        verticalArrangement = Arrangement.spacedBy(ChatStyle.gap),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicText(
                stringResource(if (paused) R.string.deck_queue_paused else R.string.deck_queue_title, items.size),
                Modifier.weight(1f), style = ChatStyle.title,
            )
            if (paused) ChatAction(stringResource(R.string.deck_queue_resume), onResume)
        }
        for (item in items.take(3)) key(item.id) {
            val label = item.displayText?.trim().orEmpty().ifEmpty { item.text.trim() }.ifEmpty {
                item.attachments.joinToString(", ") { it.displayName }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Column(
                    Modifier.weight(1f)
                        .then(if (onEdit == null) Modifier else Modifier.clickable(role = Role.Button) { onEdit(item.id) })
                        .heightIn(min = 48.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    BasicText(label, style = ChatStyle.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (item.attachments.isNotEmpty()) BasicText("+${item.attachments.size}", style = ChatStyle.caption)
                }
                ChatAction(stringResource(R.string.deck_queue_send_now), { onSendNow(item.id) })
                Box(
                    Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = remove }
                        .clickable(role = Role.Button) { onRemove(item.id) },
                    contentAlignment = Alignment.Center,
                ) { QueueRemoveGlyph(scheme.onSurfaceVariant) }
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
