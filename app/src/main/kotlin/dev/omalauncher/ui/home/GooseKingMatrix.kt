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
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private const val ACTIVE_STEP_NS = 33_333_333L
private const val CALM_STEP_MS = 95L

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
    var pokeStartNanos by remember { mutableStateOf<Long?>(null) }
    var pokeElapsed by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(state, pokeStartNanos) {
        var lastNanos = System.nanoTime()
        while (isActive) {
            val ps = pokeStartNanos
            val calm = ps == null && GooseKingFrames.isCalmPhase(state, timeSec)
            if (calm) {
                delay(CALM_STEP_MS)
                val now = System.nanoTime()
                val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.25f)
                lastNanos = now
                if (!covered()) timeSec += dt
            } else {
                withFrameNanos {
                    val now = System.nanoTime()
                    val dtNanos = now - lastNanos
                    if (dtNanos < ACTIVE_STEP_NS) return@withFrameNanos
                    lastNanos = now
                    if (covered()) return@withFrameNanos
                    timeSec += (dtNanos / 1_000_000_000f).coerceIn(0f, 0.1f)
                    val activePoke = pokeStartNanos
                    if (activePoke != null) {
                        val pe = (now - activePoke) / 1_000_000_000f
                        if (pe > 0.85f) {
                            pokeStartNanos = null
                            pokeElapsed = null
                        } else {
                            pokeElapsed = pe
                        }
                    }
                }
            }
        }
    }

    val shape = if (mini) CircleShape else RoundedCornerShape((size.value * 0.24f).dp)
    val housingBg = if (Palette.isLight) Color(0xFF141518) else Color(0xFF0A0B0D)
    val fgColor = Color(0xFFF6F7FA)
    val dimColor = Color(0xFF6A7282)
    val padColor = Color(0xFF1C1E24)
    val signalColor = LauncherStyle.signalColor
    val errorColor = if (Palette.isLight) Color(0xFFD14343) else Color(0xFFE85D5D)
    val crownColor = Color(0xFFFFD04A)
    val beakColor = Color(0xFFFF7E29)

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

    val padPts = remember { ArrayList<Offset>(576) }
    val fgPts = remember { ArrayList<Offset>(256) }
    val dimPts = remember { ArrayList<Offset>(128) }
    val sigPts = remember { ArrayList<Offset>(96) }
    val errPts = remember { ArrayList<Offset>(64) }
    val crownPts = remember { ArrayList<Offset>(32) }
    val beakPts = remember { ArrayList<Offset>(48) }

    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(housingBg)
            .border(1.dp, Palette.border, shape)
            .then(interactive)
            .padding(if (mini) 2.dp else 3.dp),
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
            val dotD = cell * if (mini) 0.86f else 0.84f
            val padD = cell * 0.36f
            padPts.clear()
            fgPts.clear()
            dimPts.clear()
            sigPts.clear()
            errPts.clear()
            crownPts.clear()
            beakPts.clear()
            for (y in 0 until n) {
                val cy = oy + (y + 0.5f) * cell
                val row = y * n
                for (x in 0 until n) {
                    val code = frame[row + x]
                    if (mini && code == GooseKingFrames.OFF) continue
                    val pt = Offset(ox + (x + 0.5f) * cell, cy)
                    when (code) {
                        GooseKingFrames.OFF -> padPts += pt
                        GooseKingFrames.FG -> fgPts += pt
                        GooseKingFrames.DIM -> dimPts += pt
                        GooseKingFrames.SIGNAL -> sigPts += pt
                        GooseKingFrames.ERROR -> errPts += pt
                        GooseKingFrames.CROWN -> crownPts += pt
                        GooseKingFrames.BEAK -> beakPts += pt
                    }
                }
            }
            if (padPts.isNotEmpty()) drawPoints(padPts, PointMode.Points, padColor, strokeWidth = padD, cap = StrokeCap.Round)
            if (dimPts.isNotEmpty()) drawPoints(dimPts, PointMode.Points, dimColor, strokeWidth = dotD * 0.90f, cap = StrokeCap.Round)
            if (fgPts.isNotEmpty()) drawPoints(fgPts, PointMode.Points, fgColor, strokeWidth = dotD, cap = StrokeCap.Round)
            if (beakPts.isNotEmpty()) {
                if (!mini) drawPoints(beakPts, PointMode.Points, beakColor.copy(alpha = 0.24f), strokeWidth = dotD * 1.38f, cap = StrokeCap.Round)
                drawPoints(beakPts, PointMode.Points, beakColor, strokeWidth = dotD, cap = StrokeCap.Round)
            }
            if (crownPts.isNotEmpty()) {
                if (!mini) drawPoints(crownPts, PointMode.Points, crownColor.copy(alpha = 0.30f), strokeWidth = dotD * 1.45f, cap = StrokeCap.Round)
                drawPoints(crownPts, PointMode.Points, crownColor, strokeWidth = dotD, cap = StrokeCap.Round)
            }
            if (sigPts.isNotEmpty()) {
                if (!mini) drawPoints(sigPts, PointMode.Points, signalColor.copy(alpha = 0.28f), strokeWidth = dotD * 1.45f, cap = StrokeCap.Round)
                drawPoints(sigPts, PointMode.Points, signalColor, strokeWidth = dotD, cap = StrokeCap.Round)
            }
            if (errPts.isNotEmpty()) {
                if (!mini) drawPoints(errPts, PointMode.Points, errorColor.copy(alpha = 0.30f), strokeWidth = dotD * 1.45f, cap = StrokeCap.Round)
                drawPoints(errPts, PointMode.Points, errorColor, strokeWidth = dotD, cap = StrokeCap.Round)
            }
        }
    }
}
