package dev.omalauncher.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun GooseKingMatrix(
    state: GooseState,
    size: Dp,
    mini: Boolean = false,
    audioLevel: Float = 0f,
    onPoke: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val covered = LocalHomeCovered.current
    var timeSec by remember(state) { mutableFloatStateOf(0f) }
    var burstDone by remember(state) { mutableStateOf(false) }
    var pokeStartNanos by remember { mutableStateOf<Long?>(null) }
    var pokeElapsed by remember { mutableStateOf<Float?>(null) }

    val finiteBurstSec =
        when (state) {
            GooseState.Done -> 2.2f
            GooseState.Cancelled -> 1.4f
            GooseState.Failed -> 1.4f
            else -> null
        }

    LaunchedEffect(state, pokeStartNanos) {
        if (state == GooseState.Off && pokeStartNanos == null) {
            timeSec = 0f
            return@LaunchedEffect
        }
        if (finiteBurstSec != null && burstDone && pokeStartNanos == null) {
            timeSec = 0f
            return@LaunchedEffect
        }
        if (state == GooseState.Ready && pokeStartNanos == null) {
            timeSec = 0f
            while (isActive) {
                delay(3850L)
                if (!covered()) {
                    timeSec = 3.92f
                    delay(150L)
                    timeSec = 0f
                }
            }
        }
        var origin = 0L
        while (isActive) {
            var finished = false
            withFrameNanos { now ->
                if (covered()) return@withFrameNanos
                if (origin == 0L) origin = now
                val elapsed = (now - origin) / 1_000_000_000f
                timeSec = elapsed
                val ps = pokeStartNanos
                if (ps != null) {
                    val pe = (now - ps) / 1_000_000_000f
                    if (pe > 0.75f) {
                        pokeStartNanos = null
                        pokeElapsed = null
                    } else {
                        pokeElapsed = pe
                    }
                } else if (finiteBurstSec != null && elapsed >= finiteBurstSec) {
                    burstDone = true
                    timeSec = 0f
                    finished = true
                }
            }
            if (finished) break
        }
    }

    val shape = if (mini) CircleShape else RoundedCornerShape((size.value * 0.24f).dp)
    val housingBg = if (Palette.isLight) Color(0xFF141518) else Color(0xFF0A0B0D)
    val fgColor = Color(0xFFF3F3F5)
    val dimColor = Color(0xFF565963)
    val padColor = Color(0xFF1E2026)
    val signalColor = LauncherStyle.signalColor
    val errorColor = if (Palette.isLight) Color(0xFFB84A4A) else Color(0xFFD96B6B)

    val interactive =
        if (onPoke != null) {
            Modifier.tactilePress(
                onTap = {
                    pokeStartNanos = System.nanoTime()
                    pokeElapsed = 0f
                    onPoke()
                },
                hapticOnTap = true,
            )
        } else {
            Modifier
        }

    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(housingBg)
            .border(1.dp, Palette.border, shape)
            .then(interactive)
            .padding(if (mini) 3.dp else 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val frame =
            remember(state, timeSec, pokeElapsed, audioLevel) {
                GooseKingFrames.render(state, timeSec, pokeElapsed, audioLevel)
            }
        Canvas(Modifier.fillMaxSize()) {
            val n = GooseKingFrames.SIZE
            val cell = minOf(this.size.width, this.size.height) / n
            val ox = (this.size.width - cell * n) * 0.5f
            val oy = (this.size.height - cell * n) * 0.5f
            val dotR = cell * if (mini) 0.40f else 0.37f
            val padR = cell * 0.22f
            for (y in 0 until n) {
                val cy = oy + (y + 0.5f) * cell
                val row = y * n
                for (x in 0 until n) {
                    val cx = ox + (x + 0.5f) * cell
                    val code = frame[row + x]
                    when (code) {
                        GooseKingFrames.OFF ->
                            if (!mini) drawCircle(padColor, padR, Offset(cx, cy))
                        GooseKingFrames.FG ->
                            drawCircle(fgColor, dotR, Offset(cx, cy))
                        GooseKingFrames.DIM ->
                            drawCircle(dimColor, dotR * 0.88f, Offset(cx, cy))
                        GooseKingFrames.SIGNAL -> {
                            if (!mini) drawCircle(signalColor.copy(alpha = 0.28f), dotR * 1.45f, Offset(cx, cy))
                            drawCircle(signalColor, dotR, Offset(cx, cy))
                        }
                        GooseKingFrames.ERROR -> {
                            if (!mini) drawCircle(errorColor.copy(alpha = 0.30f), dotR * 1.45f, Offset(cx, cy))
                            drawCircle(errorColor, dotR, Offset(cx, cy))
                        }
                    }
                }
            }
        }
    }
}
