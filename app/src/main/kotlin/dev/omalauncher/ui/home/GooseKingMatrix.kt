package dev.omalauncher.ui.home

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val ACTIVE_STEP_MS = 32L
private const val CALM_STEP_MS = 95L

@Composable
fun GooseKingMatrix(
    state: GooseState,
    size: Dp,
    mini: Boolean = false,
    audioLevel: Float = 0f,
    is3d: Boolean = false,
    activeEgg: GooseEasterEgg? = null,
    eggSeq: Int = 0,
    activity: MascotActivityKind? = null,
    snapActive: Boolean = false,
    snapElapsedProvider: () -> Float = { 0f },
    snapAssemblyPlan: List<ThanosAssemblyPixel> = emptyList(),
    gazeX: Float = 0f,
    gazeY: Float = 0f,
    gazeProvider: (() -> Offset)? = null,
    pokeCombo: Int = 1,
    onPoke: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val covered = LocalHomeCovered.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val timeSec = remember(state) { mutableFloatStateOf(0f) }
    var pokeStartNanos by remember { mutableStateOf<Long?>(null) }
    val pokeElapsed = remember { mutableStateOf<Float?>(null) }
    var eggStartNanos by remember { mutableStateOf<Long?>(null) }
    val eggElapsed = remember { mutableFloatStateOf(0f) }
    val jolt = remember { Animatable(0f) }

    val smoothGazeX = remember { Animatable(0f) }
    val smoothGazeY = remember { Animatable(0f) }
    LaunchedEffect(gazeProvider, gazeX, gazeY) {
        if (mini) {
            smoothGazeX.snapTo(0f)
            smoothGazeY.snapTo(0f)
            return@LaunchedEffect
        }
        snapshotFlow {
            gazeProvider?.invoke() ?: Offset(gazeX, gazeY)
        }.collectLatest { target ->
            val tx = target.x.coerceIn(-1f, 1f)
            val ty = target.y.coerceIn(-1f, 1f)
            coroutineScope {
                launch { smoothGazeX.animateTo(tx, spring(dampingRatio = 0.78f, stiffness = 420f)) }
                launch { smoothGazeY.animateTo(ty, spring(dampingRatio = 0.78f, stiffness = 420f)) }
            }
        }
    }
    val morph3dState =
        animateFloatAsState(
            targetValue = if (!mini && is3d && !snapActive) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.76f, stiffness = 300f),
            label = "gooseMorph3d",
        )
    val expandProgressState =
        animateFloatAsState(
            targetValue = if (!mini && activeEgg != null) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.74f, stiffness = 340f),
            label = "gooseExpandProgress",
        )

    LaunchedEffect(activeEgg, eggSeq) {
        if (activeEgg == null) {
            eggStartNanos = null
            eggElapsed.floatValue = 0f
            return@LaunchedEffect
        }
        eggStartNanos = System.nanoTime()
        eggElapsed.floatValue = 0f
        if (activeEgg == GooseEasterEgg.FootKnock || activeEgg == GooseEasterEgg.GoldenLegend) {
            delay(420L)
            triggerGooseHaptic(view, haptics)
            jolt.snapTo(1f)
            jolt.animateTo(0f, tween(210))
            if (activeEgg == GooseEasterEgg.FootKnock) {
                delay(300L)
                triggerGooseHaptic(view, haptics)
                jolt.snapTo(-1f)
                jolt.animateTo(0f, tween(210))
            }
        }
    }

    LaunchedEffect(snapActive) {
        if (snapActive) {
            timeSec.floatValue = 0.2f
        }
    }

    LaunchedEffect(state, pokeStartNanos, is3d, activeEgg, eggSeq, snapActive) {
        var lastNanos = System.nanoTime()
        while (isActive) {
            if (snapActive) {
                delay(CALM_STEP_MS)
                lastNanos = System.nanoTime()
                continue
            }
            val ps = pokeStartNanos
            val morph = morph3dState.value
            val gazeMoving = smoothGazeX.isRunning || smoothGazeY.isRunning
            val hasActiveMotion =
                ps != null ||
                    activeEgg != null ||
                    morph in 0.02f..0.98f ||
                    gazeMoving
            val calm2d = !hasActiveMotion && morph <= 0.02f && GooseKingFrames.isCalmPhase(state, timeSec.floatValue)
            if (calm2d) {
                delay(CALM_STEP_MS)
                val now = System.nanoTime()
                val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.25f)
                lastNanos = now
                if (!covered()) timeSec.floatValue += dt
            } else {
                delay(ACTIVE_STEP_MS)
                withFrameNanos {
                    val now = System.nanoTime()
                    val dtNanos = now - lastNanos
                    lastNanos = now
                    if (covered()) return@withFrameNanos
                    timeSec.floatValue += (dtNanos / 1_000_000_000f).coerceIn(0f, 0.1f)
                    val activePoke = pokeStartNanos
                    if (activePoke != null) {
                        val pe = (now - activePoke) / 1_000_000_000f
                        if (pe > 0.85f) {
                            pokeStartNanos = null
                            pokeElapsed.value = null
                        } else {
                            pokeElapsed.value = pe
                        }
                    }
                    val activeEggStart = eggStartNanos
                    if (activeEggStart != null) {
                        eggElapsed.floatValue = ((now - activeEggStart) / 1_000_000_000f).coerceAtLeast(0f)
                    }
                }
            }
        }
    }

    val shape = if (mini) CircleShape else RoundedCornerShape((size.value * 0.22f).dp)
    val housingBg = if (Palette.isLight) Color(0xFF141518) else Color(0xFF0A0B0D)
    val fgColor = Color(0xFFF6F7FA)
    val dimColor = Color(0xFF6A7282)
    val padColor = Color(0xFF1C1E24)
    val signalColor = if (LauncherStyle.isNothing) MaterialTheme.colorScheme.primary else LauncherStyle.signalColor
    val errorColor = if (Palette.isLight) Color(0xFFD14343) else Color(0xFFE85D5D)
    val crownColor = Color(0xFFFFD04A)
    val beakColor = Color(0xFFFF7E29)
    val borderCol =
        when {
            !mini && snapActive -> Color(0xFFFBBF24).copy(alpha = 0.80f)
            !mini && (is3d || activeEgg != null) -> signalColor.copy(alpha = if (activeEgg != null) 0.88f else 0.55f)
            else -> Palette.border
        }

    val interactive =
        if (onPoke != null || onLongPress != null) {
            Modifier.pointerInput(onPoke, onLongPress) {
                detectTapGestures(
                    onTap = {
                        if (onPoke != null) {
                            pokeStartNanos = System.nanoTime()
                            pokeElapsed.value = 0f
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPoke()
                        }
                    },
                    onLongPress = {
                        if (onLongPress != null) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress()
                        }
                    },
                )
            }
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
    val spherePool = remember { ArrayList<ProjectedSphere>(240) }

    Box(
        modifier
            .graphicsLayer {
                val j = jolt.value
                translationX = j * 3.5.dp.toPx()
                translationY = abs(j) * 4.dp.toPx()
                rotationZ = j * 2.2f
                val s = 1f + abs(j) * 0.045f
                scaleX = s
                scaleY = s
            }
            .size(size)
            .clip(shape)
            .background(housingBg)
            .border(if (!mini && activeEgg != null) 1.6.dp else 1.dp, borderCol, shape)
            .then(interactive)
            .padding(if (mini) 2.dp else 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val n = GooseKingFrames.SIZE
            val cell = minOf(this.size.width, this.size.height) / n
            val ox = (this.size.width - cell * n) * 0.5f
            val oy = (this.size.height - cell * n) * 0.5f
            val dotD = cell * if (mini) 0.86f else 0.84f
            val padD = cell * 0.36f

            val morph3d = morph3dState.value
            val expandProgress = expandProgressState.value
            val gx = smoothGazeX.value
            val gy = smoothGazeY.value
            if (!mini && snapActive) {
                val snapElapsed = snapElapsedProvider()
                val center = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            0f to Color(0x38FBBF24),
                            1f to Color.Transparent,
                            center = center,
                            radius = this.size.minDimension * 0.68f,
                        ),
                    radius = this.size.minDimension * 0.68f,
                    center = center,
                )
                padPts.clear()
                for (y in 0 until n) {
                    val cy = oy + (y + 0.5f) * cell
                    for (x in 0 until n) {
                        padPts += Offset(ox + (x + 0.5f) * cell, cy)
                    }
                }
                if (padPts.isNotEmpty()) drawPoints(padPts, PointMode.Points, padColor, strokeWidth = padD, cap = StrokeCap.Round)
                for (pixel in snapAssemblyPlan) {
                    if (!pixel.isLanded(snapElapsed)) continue
                    val flash = pixel.flashProgress(snapElapsed)
                    val targetCol =
                        when (pixel.code) {
                            GooseKingFrames.FG -> fgColor
                            GooseKingFrames.DIM -> dimColor
                            GooseKingFrames.SIGNAL -> signalColor
                            GooseKingFrames.ERROR -> errorColor
                            GooseKingFrames.CROWN -> crownColor
                            GooseKingFrames.BEAK -> beakColor
                            else -> continue
                        }
                    val col = lerp(Color(0xFFFDE047), targetCol, flash)
                    val pt = Offset(ox + (pixel.gx + 0.5f) * cell, oy + (pixel.gy + 0.5f) * cell)
                    val boost = 1f - flash
                    if (boost > 0.08f) {
                        drawCircle(
                            color = Color(0xFFFDE047).copy(alpha = boost * 0.45f),
                            radius = dotD * (0.65f + boost * 0.40f),
                            center = pt,
                        )
                    } else if (
                        pixel.code == GooseKingFrames.BEAK ||
                        pixel.code == GooseKingFrames.CROWN ||
                        pixel.code == GooseKingFrames.SIGNAL ||
                        pixel.code == GooseKingFrames.ERROR
                    ) {
                        drawCircle(
                            color = targetCol.copy(alpha = 0.28f),
                            radius = dotD * 0.72f,
                            center = pt,
                        )
                    }
                    drawCircle(
                        color = col,
                        radius = dotD * (0.48f + boost * 0.22f),
                        center = pt,
                    )
                }
            } else if (!mini && morph3d > 0.02f) {
                padPts.clear()
                for (y in 0 until n) {
                    val cy = oy + (y + 0.5f) * cell
                    for (x in 0 until n) {
                        padPts += Offset(ox + (x + 0.5f) * cell, cy)
                    }
                }
                if (padPts.isNotEmpty()) drawPoints(padPts, PointMode.Points, padColor, strokeWidth = padD, cap = StrokeCap.Round)
                drawGoose3DLedSpheres(
                    state = state,
                    timeSec = timeSec.floatValue,
                    morph3d = morph3d,
                    expandProgress = expandProgress,
                    gazeX = gx,
                    gazeY = gy,
                    pokeElapsedSec = pokeElapsed.value,
                    activeEgg = activeEgg,
                    eggElapsedSec = eggElapsed.floatValue,
                    accent = signalColor,
                    pool = spherePool,
                    activity = activity,
                    audioLevel = audioLevel,
                    hasRecentGaze = abs(gx) > 0.08f || abs(gy) > 0.08f,
                )
            } else {
                val frame =
                    GooseKingFrames.render(
                        state = state,
                        timeSec = timeSec.floatValue,
                        pokeElapsedSec = pokeElapsed.value,
                        audioLevel = audioLevel,
                        pokeCombo = pokeCombo,
                        gazeX = if (mini) 0f else gx,
                        gazeY = if (mini) 0f else gy,
                    )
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
}

internal fun triggerGooseHaptic(
    view: View,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
) {
    val constant =
        if (Build.VERSION.SDK_INT >= 30) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
    if (!view.performHapticFeedback(constant)) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
}
