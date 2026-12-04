package dev.omalauncher.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.AgentUsageTracker

@Composable
fun AgentDeckStatusBar(
    tab: AgentTab,
    onOpenTerminal: () -> Unit,
    onToggleFull: (() -> Unit)? = null,
    fullMode: Boolean = false,
    standalone: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shortModel = remember(tab.model) { tab.model?.substringAfterLast('/')?.take(18) }
    val usageBadge = AgentUsageTracker.formatCompactBadge(tab.usageState)

    val containerMod =
        if (standalone) {
            modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(scheme.surfaceContainerHigh)
                .border(1.dp, scheme.outlineVariant, RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp)
        } else {
            modifier
                .fillMaxWidth()
                .height(46.dp)
                .background(scheme.surfaceContainerHigh.copy(alpha = 0.86f))
                .padding(horizontal = 12.dp)
        }

    Row(
        containerMod,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText(
            tab.label.uppercase(),
            style = Display.copy(color = scheme.onSurface, fontSize = 12.sp),
            maxLines = 1,
            softWrap = false,
        )

        tab.gitBranch?.let { branch ->
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(scheme.primaryContainer)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                BasicText(
                    branch.take(14),
                    style = MonoCode.copy(color = scheme.onPrimaryContainer, fontSize = 11.sp),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (shortModel != null) {
            BasicText(
                shortModel,
                Modifier.weight(1f, fill = false),
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.weight(1f))

        if (usageBadge != null) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHighest)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                BasicText(
                    usageBadge,
                    style = MonoCode.copy(color = scheme.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            BasicText(
                stringResource(R.string.deck_turns, tab.totalTurns),
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 11.5.sp),
                maxLines = 1,
                softWrap = false,
            )
        }

        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(scheme.surfaceContainerHighest)
                .tactilePress(onTap = onOpenTerminal, hapticOnTap = true),
            contentAlignment = Alignment.Center,
        ) {
            TerminalGlyph(scheme.onSurface)
        }

        if (onToggleFull != null) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (fullMode) scheme.primaryContainer else scheme.surfaceContainerHighest)
                    .tactilePress(onTap = onToggleFull, hapticOnTap = true),
                contentAlignment = Alignment.Center,
            ) {
                ExpandGlyph(fullMode, if (fullMode) scheme.onPrimaryContainer else scheme.onSurface)
            }
        }
    }
}

@Composable
internal fun TerminalGlyph(color: Color) {
    Canvas(Modifier.size(16.dp)) {
        val u = size.width / 16f
        val s = 1.8f * u
        drawLine(color, Offset(2.8f * u, 4.2f * u), Offset(6.8f * u, 8f * u), s, StrokeCap.Round)
        drawLine(color, Offset(6.8f * u, 8f * u), Offset(2.8f * u, 11.8f * u), s, StrokeCap.Round)
        drawLine(color, Offset(8.4f * u, 11.8f * u), Offset(13.4f * u, 11.8f * u), s, StrokeCap.Round)
    }
}

@Composable
internal fun ExpandGlyph(
    full: Boolean,
    color: Color,
) {
    Canvas(Modifier.size(16.dp)) {
        val u = size.width / 16f
        val s = 1.75f * u
        if (full) {
            drawLine(color, Offset(3.2f * u, 7f * u), Offset(7f * u, 7f * u), s, StrokeCap.Round)
            drawLine(color, Offset(7f * u, 3.2f * u), Offset(7f * u, 7f * u), s, StrokeCap.Round)
            drawLine(color, Offset(12.8f * u, 9f * u), Offset(9f * u, 9f * u), s, StrokeCap.Round)
            drawLine(color, Offset(9f * u, 12.8f * u), Offset(9f * u, 12.8f * u), s, StrokeCap.Round)
        } else {
            drawLine(color, Offset(9.4f * u, 3.2f * u), Offset(12.8f * u, 3.2f * u), s, StrokeCap.Round)
            drawLine(color, Offset(12.8f * u, 3.2f * u), Offset(12.8f * u, 6.6f * u), s, StrokeCap.Round)
            drawLine(color, Offset(8.6f * u, 7.4f * u), Offset(12.5f * u, 3.5f * u), s, StrokeCap.Round)
            drawLine(color, Offset(3.2f * u, 9.4f * u), Offset(3.2f * u, 12.8f * u), s, StrokeCap.Round)
            drawLine(color, Offset(3.2f * u, 12.8f * u), Offset(6.6f * u, 12.8f * u), s, StrokeCap.Round)
            drawLine(color, Offset(7.4f * u, 8.6f * u), Offset(3.5f * u, 12.5f * u), s, StrokeCap.Round)
        }
    }
}
