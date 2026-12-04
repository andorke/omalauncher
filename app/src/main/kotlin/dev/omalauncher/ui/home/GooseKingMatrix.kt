package dev.omalauncher.ui.home

import android.animation.ValueAnimator
import android.os.Build
import android.os.Trace
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt

private class GooseCue(val action: GooseAction) {
    private val start = System.nanoTime()
    fun elapsedMs() = (System.nanoTime() - start) / 1_000_000f
}

private data class GooseScene(
    val state: GooseState,
    val activity: MascotActivityKind?,
    val model: GooseModel,
    val egg: GooseEasterEgg?,
    val eggSeq: Int,
    val cue: GooseCue?,
)

private class GooseSceneMotion(
    val scene: GooseScene,
    val blendMs: Long = 0L,
    val poseOffsetMs: Float = 0f,
)

private class GooseModeMotion(
    val to3d: Boolean,
    val scene: GooseScene,
    val sceneMs: Float,
    val flat: ByteArray,
) {
    val duration = if (to3d) GOOSE_LIFT_MS else GOOSE_FOLD_MS
}

@Composable
internal fun agentMotionVisible(): Boolean {
    val view = LocalView.current
    val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
    var started by remember(lifecycle) {
        mutableStateOf(lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { owner, _ ->
            started = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val covered = LocalHomeCovered.current
    val obscured by remember(covered) { derivedStateOf { covered() } }
    return started && !obscured
}

@Composable
internal fun GooseKingMatrix(
    state: GooseState,
    size: Dp,
    mini: Boolean = false,
    audioLevel: Float = 0f,
    is3d: Boolean = false,
    activeEgg: GooseEasterEgg? = null,
    eggSeq: Int = 0,
    activity: MascotActivityKind? = null,
    actions: Flow<GooseAction>? = null,
    snapActive: Boolean = false,
    snapElapsedProvider: () -> Float = { 0f },
    snapAssemblyPlan: List<ThanosAssemblyPixel> = emptyList(),
    sharedProjection: GooseProjection? = null,
    gazeProvider: (() -> Offset)? = null,
    pokeCombo: Int = 1,
    onPoke: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val visible = agentMotionVisible()
    val animate = ValueAnimator.areAnimatorsEnabled()
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val model = GooseModel.fromKey(LauncherStyle.mascotModel)
    val wantsVolume = is3d && !mini && !snapActive
    val volume = remember { mutableStateOf(wantsVolume) }
    val dimension = remember { mutableStateOf<GooseModeMotion?>(null) }
    val dimensionMs = remember { mutableFloatStateOf(0f) }
    val sceneMs = remember { mutableFloatStateOf(0f) }
    val projection = remember(sharedProjection) { sharedProjection ?: GooseProjection() }
    val snapWasVisible = remember { mutableStateOf(false) }
    val kick = remember { GooseKickPose() }
    val frame = remember { ByteArray(GooseKingFrames.SIZE * GooseKingFrames.SIZE) }
    val gaze = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val jolt = remember { Animatable(0f) }
    var pokeSeq by remember { mutableIntStateOf(0) }
    var pokeState by remember { mutableStateOf(state) }
    val pokeMs = remember { mutableFloatStateOf(-1f) }

    var cue by remember(actions) { mutableStateOf<GooseCue?>(null) }
    val snapRunning by rememberUpdatedState(snapActive)
    LaunchedEffect(actions, visible, animate) {
        cue = null
        if (!visible || !animate) return@LaunchedEffect
        actions?.collect {
            snapshotFlow { dimension.value == null && !snapRunning }.first { ready -> ready }
            cue = GooseCue(it)
            delay(it.durationMs)
            cue = null
        }
    }

    val sceneModel = if (wantsVolume) model else GooseModel.LedSpheres
    val sceneActivity = activity.takeIf { wantsVolume }
    val requested = remember(state, sceneActivity, sceneModel, activeEgg, eggSeq, cue) {
        GooseScene(state, sceneActivity, sceneModel, activeEgg, eggSeq, cue)
    }
    val latestScene by rememberUpdatedState(requested)
    val track = remember { mutableStateOf(GooseSceneMotion(requested)) }

    LaunchedEffect(gazeProvider, mini, visible, animate, snapActive) {
        if (mini || !visible || !animate || gazeProvider == null || snapActive) {
            gaze.snapTo(Offset.Zero)
            return@LaunchedEffect
        }
        snapshotFlow { gazeProvider() }.collectLatest { target ->
            val x = (target.x.coerceIn(-1f, 1f) * 50f).roundToInt() / 50f
            val y = (target.y.coerceIn(-1f, 1f) * 50f).roundToInt() / 50f
            gaze.animateTo(Offset(x, y), spring(dampingRatio = 0.78f, stiffness = 420f))
        }
    }

    LaunchedEffect(wantsVolume, snapActive, visible, animate) {
        if (snapActive || snapWasVisible.value || !visible || !animate) {
            if (snapActive || snapWasVisible.value) {
                track.value = GooseSceneMotion(latestScene)
                sceneMs.floatValue = 0f
            }
            snapWasVisible.value = snapActive
            dimension.value = null
            volume.value = wantsVolume
            return@LaunchedEffect
        }
        if (volume.value == wantsVolume && dimension.value == null) return@LaunchedEffect

        val pose = latestScene.copy(egg = null, cue = null)
        val time = if (wantsVolume) sceneMs.floatValue + track.value.poseOffsetMs else 0f
        val flat = if (wantsVolume && !projection.hasVolume) frame.copyOf() else {
            GooseKingFrames.render(pose.state, 0f)
        }
        val run = GooseModeMotion(wantsVolume, pose, time, flat)
        dimensionMs.floatValue = 0f
        dimension.value = run
        val section = if (run.to3d) "Goose lift" else "Goose fold"
        val id = System.identityHashCode(run)
        Trace.beginAsyncSection(section, id)
        try {
            val start = withFrameNanos { it }
            var contacted = false
            while (true) {
                val elapsed = withFrameNanos { (it - start) / 1_000_000f }
                dimensionMs.floatValue = elapsed
                if (run.to3d && !contacted && elapsed >= GOOSE_KICK_CONTACT_MS) {
                    contacted = true
                    Trace.beginSection("Goose kick contact")
                    try {
                        triggerGooseHaptic(view, haptics)
                    } finally {
                        Trace.endSection()
                    }
                }
                if (elapsed >= run.duration) break
            }
        } finally {
            Trace.endAsyncSection(section, id)
        }
        track.value = GooseSceneMotion(run.scene)
        sceneMs.floatValue = run.sceneMs
        volume.value = run.to3d
        dimension.value = null
    }

    val changingMode = dimension.value != null
    val atVolume = volume.value
    LaunchedEffect(requested, visible, animate, changingMode, atVolume, snapActive) {
        if (!visible || changingMode || snapActive) return@LaunchedEffect
        val earlier = track.value
        val changed = earlier.scene != requested
        if (!changed && earlier.poseOffsetMs > 0f) {
            sceneMs.floatValue = earlier.blendMs.toFloat()
            return@LaunchedEffect
        }

        val blend = if (animate && atVolume && changed) {
            gooseSceneBlendMs(requested.state, earlier.scene.state, requested.model != earlier.scene.model)
        } else 0L
        val offsetMs = if (changed) 0f else sceneMs.floatValue
        sceneMs.floatValue = offsetMs
        track.value = GooseSceneMotion(requested, blend)
        if (!animate) return@LaunchedEffect

        val settleAt = if (atVolume && requested.egg == null && requested.cue == null) {
            gooseSettleMs(requested.state, requested.activity)
        } else null
        val cueEnd = requested.cue?.let { (offsetMs + it.action.durationMs - it.elapsedMs()).toLong() }
        val motionMs = requested.egg?.durationMs ?: cueEnd ?: settleAt ?: gooseActivityMs(requested.state)
        val budget = maxOf(blend, motionMs)
        if (offsetMs >= budget) return@LaunchedEffect

        val start = withFrameNanos { it }
        var elapsed = offsetMs
        val poseEnd = budget.toFloat() - if (settleAt == null) 0f else 1f
        while (elapsed < poseEnd) {
            elapsed = if (elapsed < blend) {
                withFrameNanos { (it - start) / 1_000_000f + offsetMs }
            } else {
                delay(if (atVolume) 32L else 62L)
                (System.nanoTime() - start) / 1_000_000f + offsetMs
            }
            sceneMs.floatValue = elapsed.coerceAtMost(poseEnd)
        }

        if (settleAt != null) {
            val settleMs = gooseSceneBlendMs(GooseState.Ready, requested.state, changedModel = false)
            track.value = GooseSceneMotion(requested, settleMs, settleAt.toFloat())
            sceneMs.floatValue = 0f
            val startRest = withFrameNanos { it }
            while (sceneMs.floatValue < settleMs) {
                sceneMs.floatValue = withFrameNanos { (it - startRest) / 1_000_000f }.coerceAtMost(settleMs.toFloat())
            }
        }
    }

    LaunchedEffect(pokeSeq, visible, changingMode, wantsVolume, snapActive, state, animate) {
        pokeMs.floatValue = -1f
        if (pokeSeq <= 0) return@LaunchedEffect
        if (!visible || !animate || changingMode || snapActive || wantsVolume || pokeState != state) {
            pokeSeq = 0
            return@LaunchedEffect
        }
        val start = System.nanoTime()
        var elapsed = 0f
        while (elapsed <= 850f) {
            pokeMs.floatValue = elapsed
            delay(47)
            elapsed = (System.nanoTime() - start) / 1_000_000f
        }
        pokeMs.floatValue = -1f
        pokeSeq = 0
    }

    LaunchedEffect(activeEgg, eggSeq, visible, animate, changingMode) {
        jolt.snapTo(0f)
        if (!visible || !animate || changingMode) return@LaunchedEffect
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

    val tap by rememberUpdatedState(onPoke)
    val longPress by rememberUpdatedState(onLongPress)
    val gestures =
        if (onPoke == null && onLongPress == null) Modifier else {
            Modifier.pointerInput(onPoke != null, onLongPress != null) {
                detectTapGestures(
                    onTap = {
                        if (dimension.value == null && tap != null) {
                            if (!volume.value) {
                                pokeState = latestScene.state
                                pokeSeq++
                            }
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            tap?.invoke()
                        }
                    },
                    onLongPress = {
                        if (dimension.value == null && longPress != null) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            longPress?.invoke()
                        }
                    },
                )
            }
        }

    val shape = if (mini) CircleShape else RoundedCornerShape((size.value * 0.22f).dp)
    val light = Palette.isLight
    val housing = if (light) Color(0xFF141518) else Color(0xFF0A0B0D)
    val signal = if (LauncherStyle.isNothing) MaterialTheme.colorScheme.primary else LauncherStyle.signalColor
    val colors = remember(light, signal) {
        arrayOf(
            Color(0xFF1C1E24), Color(0xFFF6F7FA), Color(0xFF6A7282), signal,
            if (light) Color(0xFFD14343) else Color(0xFFE85D5D), Color(0xFFFFD04A), Color(0xFFFF7E29),
        )
    }
    val rim = when {
        snapActive -> Color(0xFFFBBF24).copy(alpha = 0.8f)
        wantsVolume -> signal.copy(alpha = if (activeEgg != null) 0.88f else 0.55f)
        else -> Palette.border
    }

    Box(
        modifier
            .graphicsLayer {
                val nudge = jolt.value
                translationX = nudge * 3.5.dp.toPx()
                translationY = abs(nudge) * 4.dp.toPx()
                rotationZ = nudge * 2.2f
            }
            .size(size)
            .background(housing, shape)
            .border(if (!mini && activeEgg != null) 1.6.dp else 1.dp, rim, shape)
            .then(gestures)
            .padding(if (mini) 2.dp else 3.dp),
    ) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawWithCache {
                    val grid = GooseGrid(this.size.width, this.size.height, colors)
                    val groups = Array(7) { ArrayList<Offset>() }
                    val impactStroke = Stroke(1.7.dp.toPx())
                    onDrawBehind {
                        if (grid.cell <= 0f) return@onDrawBehind
                        val mode = dimension.value
                        val billboard = track.value
                        val clockMs = if (billboard.scene == requested) sceneMs.floatValue else 0f
                        val look = gaze.value
                        when {
                            snapActive -> {
                                projection.clear()
                                drawSnapAssembly(grid, snapAssemblyPlan, snapElapsedProvider())
                            }
                            mode != null && !mode.to3d -> {
                                projection.begin(mode)
                                val progress = gooseFoldVolume(dimensionMs.floatValue)
                                if (projection.hasVolume && progress > 0f) {
                                    drawPoints(grid.points, PointMode.Points, colors[0], grid.cell * 0.36f, cap = StrokeCap.Round)
                                    val count = projection.fold(progress, grid, mode.flat)
                                    with(projection) { drawUnpairedDots(grid, mode.flat, 1f - progress) }
                                    drawSortedSpheres(projection.pool, count, 0f, 0f, grid.cell * GooseKingFrames.SIZE / 236f)
                                    projection.record(count, grid)
                                } else {
                                    drawMatrix(grid, mode.flat, groups, mini)
                                }
                            }
                            mode?.to3d == true || volume.value || snapWasVisible.value && wantsVolume -> {
                                val elapsed = dimensionMs.floatValue
                                val pose = mode?.scene ?: if (snapWasVisible.value) requested else billboard.scene
                                val motionMs = sceneMs.floatValue
                                val poseMs = mode?.sceneMs ?: (motionMs + billboard.poseOffsetMs)
                                val blending = billboard.blendMs > 0L && motionMs < billboard.blendMs
                                val progress = if (blending) motionMs / billboard.blendMs else 1f
                                if (mode != null && elapsed <= 24f && !projection.hasVolume) {
                                    drawMatrix(grid, mode.flat, groups, mini)
                                    return@onDrawBehind
                                }
                                projection.begin(mode ?: billboard.takeIf { blending })
                                drawPoints(grid.points, PointMode.Points, colors[0], grid.cell * 0.36f, cap = StrokeCap.Round)
                                if (mode != null) kick.at(elapsed)
                                val drawGoose: DrawScope.() -> Unit = {
                                    drawGoose3DLedSpheres(
                                        state = pose.state,
                                        timeSec = poseMs / 1_000f,
                                        expandProgress = if (pose.egg != null) gooseEase(poseMs, 0f, 190f) else 0f,
                                        gazeX = look.x,
                                        gazeY = look.y,
                                        pokeElapsedSec = null,
                                        activeEgg = pose.egg,
                                        eggElapsedSec = poseMs / 1_000f,
                                        accent = signal,
                                        projection = projection,
                                        grid = grid,
                                        model = pose.model,
                                        sceneBlend = progress,
                                        kick = kick.takeIf { mode != null },
                                        kickMs = elapsed,
                                        flatFrame = mode?.flat,
                                        action = pose.cue?.action,
                                        actionMs = pose.cue?.elapsedMs() ?: 0f,
                                        activity = pose.activity,
                                        audioLevel = audioLevel,
                                        hasRecentGaze = abs(look.x) > 0.08f || abs(look.y) > 0.08f,
                                    )
                                }
                                if (mode == null) {
                                    clipRect { drawGoose() }
                                } else {
                                    drawGoose()
                                    val impact = 1f - gooseEase(elapsed, GOOSE_KICK_CONTACT_MS, 730f)
                                    if (elapsed >= GOOSE_KICK_CONTACT_MS && impact > 0f) {
                                        drawRoundRect(
                                            Color(0xFFFFD49D).copy(alpha = impact * 0.74f),
                                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(grid.cell * 4f),
                                            style = impactStroke,
                                        )
                                    }
                                }
                            }
                            else -> {
                                projection.clear()
                                GooseKingFrames.render(
                                    state = state,
                                    timeSec = clockMs / 1_000f,
                                    pokeElapsedSec = (pokeMs.floatValue / 1_000f).takeIf { it >= 0f },
                                    audioLevel = audioLevel,
                                    pokeCombo = pokeCombo,
                                    gazeX = look.x,
                                    gazeY = look.y,
                                    reuse = frame,
                                )
                                requested.cue?.let { paintGooseAction(frame, it.action, it.elapsedMs()) }
                                drawMatrix(grid, frame, groups, mini)
                            }
                        }
                    }
                },
        )
    }
}

private fun DrawScope.drawMatrix(grid: GooseGrid, frame: ByteArray, groups: Array<ArrayList<Offset>>, mini: Boolean) {
    for (points in groups) points.clear()
    for (i in frame.indices) {
        val code = frame[i].toInt()
        if (code != 0 || !mini) groups[code].add(grid.points[i])
    }
    for (i in groups.indices) {
        val points = groups[i]
        if (points.isEmpty()) continue
        val code = i.toByte()
        val color = grid.color(code)
        if (!mini && i >= GooseKingFrames.SIGNAL) {
            drawPoints(points, PointMode.Points, color.copy(alpha = 0.27f), grid.dot * 1.42f, cap = StrokeCap.Round)
        }
        val stroke = if (i == 0) grid.cell * 0.36f else grid.radius(code) * 2f
        drawPoints(points, PointMode.Points, color, stroke, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawSnapAssembly(grid: GooseGrid, plan: List<ThanosAssemblyPixel>, elapsed: Float) {
    val gold = Color(0xFFFDE047)
    drawPoints(grid.points, PointMode.Points, grid.color(0), grid.cell * 0.36f, cap = StrokeCap.Round)
    for (pixel in plan) {
        if (!pixel.isLanded(elapsed)) continue
        val center = grid.points[pixel.gy * GooseKingFrames.SIZE + pixel.gx]
        val flash = pixel.flashProgress(elapsed)
        val color = grid.color(pixel.code)
        val boost = 1f - flash
        if (boost > 0.08f || pixel.code >= GooseKingFrames.SIGNAL) {
            drawCircle(
                lerp(gold, color, flash).copy(alpha = if (boost > 0.08f) boost * 0.45f else 0.27f),
                grid.dot * (0.72f + boost * 0.33f),
                center,
            )
        }
        drawCircle(lerp(gold, color, flash), grid.radius(pixel.code) + grid.dot * boost * 0.22f, center)
    }
}

internal fun triggerGooseHaptic(view: View, haptics: HapticFeedback) {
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
