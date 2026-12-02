package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import dev.omalauncher.linux.Proot
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession
import kotlin.math.ceil

@Composable
fun AgentDeckStatusBar(
    tab: AgentTab,
    onOpenTerminal: () -> Unit,
    onToggleFull: (() -> Unit)? = null,
    fullMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var showMeta by remember(tab.bin) { mutableStateOf(false) }
    val wave = remember { Animatable(6f) }
    LaunchedEffect(tab.bin) {
        wave.snapTo(0f)
        wave.animateTo(6f, tween(280))
    }

    val statusDot =
        when (tab.gooseState) {
            GooseState.Failed -> if (Palette.isLight) Color(0xFFB84A4A) else Color(0xFFD96B6B)
            GooseState.Off -> Palette.muted
            else -> LauncherStyle.signalColor
        }
    val shortCwd =
        remember(tab.cwd) {
            when {
                tab.cwd == Proot.GUEST_HOME -> "~"
                tab.cwd.startsWith(Proot.GUEST_HOME + "/") -> "~/" + tab.cwd.removePrefix(Proot.GUEST_HOME + "/").substringAfterLast('/')
                else -> tab.cwd.substringAfterLast('/').ifEmpty { "~" }
            }
        }
    val shortModel =
        remember(tab.model) {
            tab.model?.substringAfterLast('/')?.take(14)
        }

    Row(
        modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.background)
            .border(1.dp, Palette.border, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(statusDot))

        BasicText(
            shortCwd,
            style = MonoCode.copy(color = Palette.muted, fontSize = 10.sp),
            maxLines = 1,
            softWrap = false,
        )

        tab.gitBranch?.let { branch ->
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(LauncherStyle.signalSoftColor)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                BasicText(
                    branch.take(14),
                    style = MonoCode.copy(color = LauncherStyle.signalColor, fontSize = 9.5.sp),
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
                style = MonoCode.copy(color = Palette.foreground.copy(alpha = 0.82f), fontSize = 10.sp),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (tab.phase == VoiceSession.Phase.Off) {
            BasicText(
                stringResource(R.string.deck_status_offline),
                Modifier.weight(1f, fill = false),
                style = MonoCode.copy(color = Palette.muted, fontSize = 10.sp),
                maxLines = 1,
                softWrap = false,
            )
        }

        Spacer(Modifier.weight(1f))

        Row(
            Modifier
                .clip(CircleShape)
                .clickable { showMeta = !showMeta }
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (showMeta) {
                BasicText(
                    "${tab.proto} · ${stringResource(R.string.deck_turns, tab.totalTurns)}",
                    style = MonoCode.copy(color = Palette.muted, fontSize = 9.5.sp),
                    maxLines = 1,
                    softWrap = false,
                )
            } else {
                val pct = tab.contextPercent
                val lit = if (pct == null) 0 else ceil((pct / 100f) * 6f).toInt().coerceIn(0, 6)
                val sig = LauncherStyle.signalColor
                val dim = Palette.border
                Canvas(Modifier.width(34.dp).height(8.dp)) {
                    val r = 2.2.dp.toPx()
                    val step = (size.width - r * 2f) / 5f
                    val cy = size.height / 2f
                    val reveal = wave.value
                    for (i in 0 until 6) {
                        val on = i < lit && i < reveal
                        drawCircle(if (on) sig else dim, r, Offset(r + i * step, cy))
                    }
                }
                if (pct != null) {
                    BasicText(
                        "$pct%",
                        style = MonoCode.copy(color = Palette.muted, fontSize = 9.5.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Palette.surface)
                .border(1.dp, Palette.border, CircleShape)
                .tactilePress(onTap = onOpenTerminal, hapticOnTap = true),
            contentAlignment = Alignment.Center,
        ) {
            TerminalGlyph(Palette.foreground)
        }

        if (onToggleFull != null) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Palette.surface)
                    .border(1.dp, Palette.border, CircleShape)
                    .tactilePress(onTap = onToggleFull, hapticOnTap = true),
                contentAlignment = Alignment.Center,
            ) {
                ExpandGlyph(fullMode, Palette.foreground)
            }
        }
    }
}

@Composable
private fun TerminalGlyph(color: Color) {
    Canvas(Modifier.size(12.dp)) {
        val u = size.width / 12f
        val s = 1.4f * u
        drawLine(color, Offset(2f * u, 3.2f * u), Offset(5.2f * u, 6f * u), s, StrokeCap.Round)
        drawLine(color, Offset(5.2f * u, 6f * u), Offset(2f * u, 8.8f * u), s, StrokeCap.Round)
        drawLine(color, Offset(6.4f * u, 8.8f * u), Offset(10.2f * u, 8.8f * u), s, StrokeCap.Round)
    }
}

@Composable
private fun ExpandGlyph(
    full: Boolean,
    color: Color,
) {
    Canvas(Modifier.size(12.dp)) {
        val u = size.width / 12f
        val s = 1.35f * u
        if (full) {
            drawLine(color, Offset(2.5f * u, 5.2f * u), Offset(5.2f * u, 5.2f * u), s, StrokeCap.Round)
            drawLine(color, Offset(5.2f * u, 2.5f * u), Offset(5.2f * u, 5.2f * u), s, StrokeCap.Round)
            drawLine(color, Offset(9.5f * u, 6.8f * u), Offset(6.8f * u, 6.8f * u), s, StrokeCap.Round)
            drawLine(color, Offset(6.8f * u, 9.5f * u), Offset(6.8f * u, 6.8f * u), s, StrokeCap.Round)
        } else {
            drawLine(color, Offset(7.2f * u, 2.4f * u), Offset(9.6f * u, 2.4f * u), s, StrokeCap.Round)
            drawLine(color, Offset(9.6f * u, 2.4f * u), Offset(9.6f * u, 4.8f * u), s, StrokeCap.Round)
            drawLine(color, Offset(6.4f * u, 5.6f * u), Offset(9.4f * u, 2.6f * u), s, StrokeCap.Round)
            drawLine(color, Offset(2.4f * u, 7.2f * u), Offset(2.4f * u, 9.6f * u), s, StrokeCap.Round)
            drawLine(color, Offset(2.4f * u, 9.6f * u), Offset(4.8f * u, 9.6f * u), s, StrokeCap.Round)
            drawLine(color, Offset(5.6f * u, 6.4f * u), Offset(2.6f * u, 9.4f * u), s, StrokeCap.Round)
        }
    }
}
