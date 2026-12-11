package dev.omalauncher.digitalassistant.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.physics.ActivationRipple
import dev.omalauncher.digitalassistant.physics.ContourOp
import dev.omalauncher.digitalassistant.physics.DragSnapshot
import dev.omalauncher.digitalassistant.physics.GestureOutcome
import dev.omalauncher.digitalassistant.physics.GooseGestureClassifier
import dev.omalauncher.digitalassistant.physics.GooseLiquidGeometry
import dev.omalauncher.digitalassistant.physics.PerimeterTrack
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.digitalassistant.physics.Spring1D
import dev.omalauncher.digitalassistant.state.AssistantController
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawGooseBeak
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawGooseCrown
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawGooseEyes
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawUnderIndicator
import dev.omalauncher.digitalassistant.vis.IntRectBounds
import dev.omalauncher.digitalassistant.vis.VisKeyboardConnection
import dev.omalauncher.digitalassistant.vis.VisTouchPolicy
import dev.omalauncher.digitalassistant.vis.VisTouchRegion
import dev.omalauncher.digitalassistant.vis.imeHidden
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private class GooseStagePhysics {
    var initialized = false
    var hx = 0f
    var hy = 0f
    var tx = 0f
    var ty = 0f
    var vx = 0f
    var vy = 0f
    var sRoot = 0f
    var sVel = 0f
    var anchorWall = PerimeterWall.Bottom
    var facing = 1f
    var impactWave = 0f
    var timeSec = 0f
    var dragging = false
    var activeSnapshot: DragSnapshot? = null

    val midLagX = Spring1D(0f, stiffness = 140f, damping = 10.5f)
    val midLagY = Spring1D(0f, stiffness = 140f, damping = 10.5f)
    val depthSp = Spring1D(36f, stiffness = 170f, damping = 14f)
    val spanSp = Spring1D(84f, stiffness = 150f, damping = 14f)
    val pocketSp = Spring1D(0f, stiffness = 210f, damping = 15.5f)
    val botBarSp = Spring1D(0f, stiffness = 185f, damping = 16f)
    val crownRotSp = Spring1D(0f, stiffness = 130f, damping = 9.5f)
    val crownYSp = Spring1D(0f, stiffness = 200f, damping = 12f)
    val ripple = ActivationRipple()

    var lastMainOps: List<ContourOp> = emptyList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GooseAssistantStage(
    controller: AssistantController,
    runtime: Runtime,
    touchRegion: VisTouchRegion,
    onConnectKeyboard: (Boolean) -> Unit,
    onHideKeyboard: () -> Unit,
    onUpdateSideExclusion: (IntRectBounds?) -> Unit,
    onAskPrompt: (String) -> Unit,
    onStartListening: () -> Unit,
    onStopAction: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    onChoiceSelected: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onDismissOverlay: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val density = LocalDensity.current
    val view = LocalView.current
    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val imeBottomPx = ime.getBottom(density)

    val phys = remember { GooseStagePhysics() }
    var frameTick by remember { mutableLongStateOf(0L) }
    var lastActivationSeq by remember { mutableLongStateOf(0L) }
    var settledIdle by remember { mutableStateOf(false) }

    val latestState by rememberUpdatedState(state)
    val latestImeBottom by rememberUpdatedState(imeBottomPx)

    BackHandler(enabled = state.inputRequested || state.mode == PresentationMode.Dialog) {
        if (state.inputRequested) {
            controller.requestTextInput(false)
            onHideKeyboard()
        } else {
            controller.setMode(PresentationMode.Idle)
        }
    }

    VisKeyboardConnection(
        requested = state.inputRequested,
        connect = onConnectKeyboard,
        hide = onHideKeyboard,
        hidden = { imeHidden(ime, imeTarget, density) },
    )

    LaunchedEffect(imeBottomPx, state.inputRequested) {
        if (!state.inputRequested) {
            controller.onHostImeChanged(imeBottomPx > 0)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val d = density.density.coerceAtLeast(1f)
        val perimLen = PerimeterTrack.length(widthPx, heightPx)

        LaunchedEffect(widthPx, heightPx) {
            if (!phys.initialized && widthPx > 1f && heightPx > 1f) {
                val initDock = state.dock
                val dockY = (state.dockYFraction * heightPx).coerceIn(104f * d, heightPx - 120f * d)
                phys.hx = when (initDock) {
                    DockEdge.Bottom -> widthPx * 0.5f
                    DockEdge.Left -> 20f * d
                    DockEdge.Right -> widthPx - 20f * d
                }
                phys.hy = if (initDock == DockEdge.Bottom) heightPx - 22f * d else dockY
                phys.tx = phys.hx
                phys.ty = phys.hy
                phys.anchorWall = initDock.toPerimeterWall()
                phys.sRoot = PerimeterTrack.wallToPerimeterS(phys.anchorWall, phys.hx, phys.hy, widthPx, heightPx)
                phys.depthSp.snap((if (initDock == DockEdge.Bottom) 36f else 28f) * d)
                phys.spanSp.snap((if (initDock == DockEdge.Bottom) 84f else 78f) * d)
                phys.initialized = true
                frameTick++
            }
        }

        LaunchedEffect(state.activationSeq) {
            if (state.activationSeq > lastActivationSeq && phys.initialized) {
                lastActivationSeq = state.activationSeq
                settledIdle = false
                if (state.prefs.activationRipple) {
                    phys.ripple.trigger(
                        originS = phys.sRoot,
                        amplitudePx = 14f * d,
                        durationSec = ActivationRipple.DEFAULT_DURATION_SEC,
                    )
                }
                phys.impactWave = 10f * d
                phys.crownYSp.impulse(-95f * d)
                if (state.prefs.hapticsEnabled) {
                    repeat(3) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        delay(45L)
                    }
                }
                frameTick++
            }
        }

        val needsContinuousClock = phys.dragging ||
            phys.ripple.active ||
            state.mode != PresentationMode.Idle && state.mode != PresentationMode.Stealth ||
            !settledIdle

        LaunchedEffect(
            needsContinuousClock,
            state.dock,
            state.mode,
            state.dockYFraction,
            state.inputRequested,
            state.imeOpenInHostApp,
            widthPx,
            heightPx,
        ) {
            if (!phys.initialized) return@LaunchedEffect
            settledIdle = false
            var lastNanos = 0L
            while (true) {
                val now = withFrameNanos { it }
                val dt = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) * 1e-9f).coerceIn(0.001f, 0.033f)
                lastNanos = now
                phys.timeSec += dt

                val cur = latestState
                val curImeBottom = latestImeBottom
                val kbOpen = curImeBottom > 0
                val maxDockY = if (kbOpen) {
                    (heightPx - curImeBottom - 44f * d).coerceAtLeast(104f * d)
                } else {
                    (heightPx - 115f * d).coerceAtLeast(104f * d)
                }
                val desiredDockY = (cur.dockYFraction * heightPx).coerceIn(104f * d, maxDockY)

                if (!phys.dragging) {
                    when (cur.dock) {
                        DockEdge.Bottom -> {
                            phys.tx = if (cur.showsBottomBlackSpace) 54f * d else widthPx * 0.5f
                            phys.ty = if (cur.showsBottomBlackSpace) heightPx - 52f * d else heightPx - 22f * d
                            phys.facing = 1f
                        }
                        DockEdge.Right -> {
                            phys.tx = widthPx - (if (cur.mode == PresentationMode.Stealth) 8f else 20f) * d
                            phys.ty = desiredDockY
                            phys.facing = -1f
                        }
                        DockEdge.Left -> {
                            phys.tx = (if (cur.mode == PresentationMode.Stealth) 8f else 20f) * d
                            phys.ty = desiredDockY
                            phys.facing = 1f
                        }
                    }
                }

                val pStiff = if (phys.dragging) 260f else 148f
                val pDamp = if (phys.dragging) 20f else 14.5f
                phys.vx += ((phys.tx - phys.hx) * pStiff - phys.vx * pDamp) * dt
                phys.vy += ((phys.ty - phys.hy) * pStiff - phys.vy * pDamp) * dt
                phys.hx += phys.vx * dt
                phys.hy += phys.vy * dt

                phys.midLagX.step((-phys.vx * 0.055f).coerceIn(-28f * d, 28f * d), dt)
                phys.midLagY.step((-phys.vy * 0.055f).coerceIn(-28f * d, 28f * d), dt)
                phys.crownRotSp.step((-phys.vx * 0.00075f / d).coerceIn(-0.34f, 0.34f), dt)
                phys.crownYSp.step(0f, dt)
                phys.impactWave *= 0.06f.pow(dt)
                phys.ripple.step(dt)

                val prevWall = phys.anchorWall
                val snap = phys.activeSnapshot
                if (!phys.dragging) {
                    phys.anchorWall = cur.dock.toPerimeterWall()
                } else {
                    phys.anchorWall = PerimeterTrack.resolveAnchorWall(
                        hx = phys.tx,
                        hy = phys.ty,
                        width = widthPx,
                        height = heightPx,
                        currentWall = phys.anchorWall,
                        dragOrigin = snap?.originWall,
                        pullSnapY = snap?.pullSnapY ?: (heightPx - 145f * d),
                    )
                }
                if (prevWall != phys.anchorWall) {
                    phys.crownYSp.impulse(-105f * d)
                    phys.impactWave = 11f * d
                    if (cur.prefs.hapticsEnabled) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }

                val targetS = PerimeterTrack.wallToPerimeterS(phys.anchorWall, phys.hx, phys.hy, widthPx, heightPx)
                val ds = PerimeterTrack.shortestPerimDelta(phys.sRoot, targetS, perimLen)
                phys.sVel += (ds * 255f - phys.sVel * 22f) * dt
                phys.sRoot = PerimeterTrack.wrap(phys.sRoot + phys.sVel * dt, perimLen)

                val tgtDepth = when {
                    cur.dock == DockEdge.Bottom -> 36f * d
                    cur.mode == PresentationMode.Stealth -> 8f * d
                    cur.mode == PresentationMode.Idle -> 28f * d
                    cur.mode == PresentationMode.Working -> 35f * d
                    else -> 37f * d
                }
                val tgtSpan = when {
                    cur.dock == DockEdge.Bottom -> 84f * d
                    cur.mode == PresentationMode.Stealth -> 48f * d
                    cur.mode == PresentationMode.Idle -> 78f * d
                    else -> 94f * d
                }
                val tgtPocket = if (!phys.dragging && cur.showsSidePocket) 1f else 0f
                val tgtBotBar = when {
                    phys.dragging || cur.dock != DockEdge.Bottom -> 0f
                    cur.mode == PresentationMode.Dialog || cur.mode == PresentationMode.Approval || cur.inputRequested -> 178f * d
                    cur.showsBottomBlackSpace -> 104f * d
                    else -> 0f
                }

                phys.depthSp.step(tgtDepth, dt)
                phys.spanSp.step(tgtSpan, dt)
                phys.pocketSp.step(tgtPocket, dt)
                phys.botBarSp.step(tgtBotBar, dt)

                val ops = computeMainContourOps(phys, cur, widthPx, heightPx, d, desiredDockY)
                phys.lastMainOps = ops

                if (!phys.dragging) {
                    val settledNow = !phys.ripple.active &&
                        abs(phys.impactWave) < 0.2f &&
                        abs(phys.hx - phys.tx) < 0.4f &&
                        abs(phys.hy - phys.ty) < 0.4f &&
                        abs(phys.vx) < 1f &&
                        abs(phys.vy) < 1f &&
                        phys.depthSp.isSettled(tgtDepth) &&
                        phys.pocketSp.isSettled(tgtPocket, 0.01f, 0.05f) &&
                        phys.botBarSp.isSettled(tgtBotBar) &&
                        phys.crownYSp.isSettled(0f)

                    if (settledNow && (cur.mode == PresentationMode.Idle || cur.mode == PresentationMode.Stealth)) {
                        touchRegion.updateFromOps(
                            ops = ops,
                            width = widthPx.roundToInt(),
                            height = heightPx.roundToInt(),
                            marginPx = 14f * d,
                            focusable = cur.inputRequested,
                        )
                        onUpdateSideExclusion(
                            VisTouchPolicy.computeSideExclusionRect(
                                edge = cur.dock.toPerimeterWall(),
                                centerY = desiredDockY,
                                width = widthPx.roundToInt(),
                                height = heightPx.roundToInt(),
                                density = d,
                            ),
                        )
                        settledIdle = true
                        frameTick++
                        break
                    }
                }
                frameTick++
            }
        }

        LaunchedEffect(state.dock, state.mode, state.inputRequested, state.dockYFraction, phys.dragging) {
            if (!phys.initialized || phys.dragging) return@LaunchedEffect
            val maxDockY = if (imeBottomPx > 0) {
                (heightPx - imeBottomPx - 44f * d).coerceAtLeast(104f * d)
            } else {
                (heightPx - 115f * d).coerceAtLeast(104f * d)
            }
            val desiredDockY = (state.dockYFraction * heightPx).coerceIn(104f * d, maxDockY)
            val ops = if (phys.lastMainOps.isNotEmpty()) {
                phys.lastMainOps
            } else {
                computeMainContourOps(phys, state, widthPx, heightPx, d, desiredDockY)
            }
            touchRegion.updateFromOps(
                ops = ops,
                width = widthPx.roundToInt(),
                height = heightPx.roundToInt(),
                marginPx = 14f * d,
                focusable = state.inputRequested,
            )
            onUpdateSideExclusion(
                VisTouchPolicy.computeSideExclusionRect(
                    edge = state.dock.toPerimeterWall(),
                    centerY = desiredDockY,
                    width = widthPx.roundToInt(),
                    height = heightPx.roundToInt(),
                    density = d,
                ),
            )
        }

        val mainPath = remember { Path() }
        val scratchPath = remember { Path() }
        val ripplePath = remember { Path() }
        val accent = Palette.accent

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(widthPx, heightPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val cur = latestState
                        val snap = DragSnapshot(
                            pointerId = down.id.value,
                            originWall = cur.dock.toPerimeterWall(),
                            startX = down.position.x,
                            startY = down.position.y,
                            startTimeMs = System.currentTimeMillis(),
                            width = widthPx,
                            height = heightPx,
                            density = d,
                        )
                        phys.activeSnapshot = snap
                        phys.dragging = true
                        settledIdle = false
                        if (phys.botBarSp.value > 24f * d) phys.botBarSp.snap(24f * d)
                        if (phys.pocketSp.value > 0.25f) phys.pocketSp.snap(0.25f)
                        phys.tx = down.position.x.coerceIn(20f * d, widthPx - 20f * d)
                        phys.ty = down.position.y.coerceIn(46f * d, heightPx - 20f * d)
                        touchRegion.expandFullScreen(
                            width = widthPx.roundToInt(),
                            height = heightPx.roundToInt(),
                            focusable = cur.inputRequested,
                        )
                        frameTick++

                        var lastX = phys.tx
                        var lastY = phys.ty
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id.value == snap.pointerId } ?: break
                            if (!change.pressed) {
                                lastX = change.position.x.coerceIn(20f * d, widthPx - 20f * d)
                                lastY = change.position.y.coerceIn(46f * d, heightPx - 20f * d)
                                break
                            }
                            val nx = change.position.x.coerceIn(20f * d, widthPx - 20f * d)
                            val ny = change.position.y.coerceIn(46f * d, heightPx - 20f * d)
                            if (abs(nx - phys.tx) > 1.5f * d) phys.facing = if (nx > phys.tx) 1f else -1f
                            phys.tx = nx
                            phys.ty = ny
                            lastX = nx
                            lastY = ny
                        }

                        phys.dragging = false
                        phys.activeSnapshot = null
                        val curAfter = latestState
                        val outcome = GooseGestureClassifier.classifyRelease(
                            snapshot = snap,
                            endX = lastX,
                            endY = lastY,
                            endTimeMs = System.currentTimeMillis(),
                            kbOpen = latestImeBottom > 0,
                            kbTopY = heightPx - latestImeBottom,
                            lastSideEdge = curAfter.lastSideEdge.toPerimeterWall(),
                        )
                        when (outcome) {
                            GestureOutcome.TapToggle -> {
                                if (curAfter.mode == PresentationMode.Idle || curAfter.mode == PresentationMode.Stealth) {
                                    controller.onSystemActivate()
                                    onStartListening()
                                } else {
                                    controller.setMode(PresentationMode.Idle)
                                    onStopAction()
                                }
                            }
                            GestureOutcome.OpenBottomDialog -> {
                                controller.setMode(PresentationMode.Dialog)
                            }
                            is GestureOutcome.SnapToSide -> {
                                phys.impactWave = 11f * d
                                phys.crownYSp.impulse(-105f * d)
                                if (curAfter.prefs.hapticsEnabled) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                }
                                controller.onDockChanged(
                                    edge = DockEdge.fromPerimeterWall(outcome.edge),
                                    yFraction = outcome.targetY / heightPx,
                                )
                                controller.setMode(PresentationMode.Idle)
                            }
                            GestureOutcome.SnapToBottom -> {
                                phys.impactWave = 10.5f * d
                                phys.crownYSp.impulse(-95f * d)
                                if (curAfter.prefs.hapticsEnabled) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                }
                                controller.onDockChanged(DockEdge.Bottom)
                                controller.setMode(PresentationMode.Idle)
                            }
                            is GestureOutcome.StayOnSide -> {
                                phys.impactWave = 8.5f * d
                                phys.crownYSp.impulse(-80f * d)
                                controller.onDockChanged(
                                    edge = DockEdge.fromPerimeterWall(outcome.edge),
                                    yFraction = outcome.targetY / heightPx,
                                )
                            }
                        }
                        frameTick++
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                frameTick
                if (!phys.initialized) return@Canvas
                val cur = latestState
                val t = phys.timeSec
                val voice = max(0.35f, cur.voiceAmplitude)

                if (phys.ripple.active) {
                    val bands = GooseLiquidGeometry.buildActivationPerimeterBands(widthPx, heightPx, phys.ripple)
                    for (band in bands) {
                        GooseFacePainter.fillPath(band, ripplePath)
                        drawPath(ripplePath, Color.Black)
                    }
                }

                val ops = phys.lastMainOps
                if (ops.isNotEmpty()) {
                    GooseFacePainter.fillPath(ops, mainPath)
                    drawPath(mainPath, Color.Black)
                }

                val eyeMode = when {
                    phys.dragging -> GooseEyeMode.Wide
                    cur.mode == PresentationMode.Working -> GooseEyeMode.Visor
                    cur.mode == PresentationMode.Idle -> GooseEyeMode.Sleep
                    else -> GooseEyeMode.Normal
                }
                val beakOpen = if (!phys.dragging && (cur.mode == PresentationMode.Speaking || cur.mode == PresentationMode.Listening)) {
                    abs(sin(t * 14f)) * (0.35f + 0.45f * voice)
                } else {
                    0.04f
                }
                val indMode = when {
                    phys.dragging -> GooseUnderIndicator.None
                    cur.mode == PresentationMode.Working -> GooseUnderIndicator.Work
                    cur.mode == PresentationMode.Speaking || cur.mode == PresentationMode.Listening -> GooseUnderIndicator.Speak
                    else -> GooseUnderIndicator.None
                }

                if (phys.botBarSp.value > 6f * d && !phys.dragging) {
                    val eyeY = heightPx - min(52f * d, max(24f * d, phys.botBarSp.value * 0.56f))
                    drawGooseCrown(phys.hx, eyeY - 22f * d + phys.crownYSp.value, phys.crownRotSp.value, 0.80f * d, scratchPath)
                    drawGooseEyes(phys.hx, eyeY, t, eyeMode, 0.82f * d, 2f * d, accent)
                    drawGooseBeak(phys.hx + 16f * d, eyeY + 3f * d, beakOpen, 0.80f * d, 1f, scratchPath)
                    drawUnderIndicator(phys.hx, heightPx - 15f * d, indMode, t, voice, accent, 0.90f * d)
                } else if (!phys.dragging && cur.dock == DockEdge.Bottom) {
                    val depth = max(24f * d, phys.depthSp.value)
                    val eyeY = heightPx - depth * 0.52f
                    drawGooseCrown(phys.hx, eyeY - 21f * d + phys.crownYSp.value, phys.crownRotSp.value, 0.72f * d, scratchPath)
                    drawGooseEyes(phys.hx, eyeY, t, eyeMode, 0.78f * d, 0f, accent)
                    if (eyeMode != GooseEyeMode.Sleep || beakOpen > 0.08f) {
                        drawGooseBeak(phys.hx + 15f * d, eyeY + 2.5f * d, beakOpen, 0.73f * d, 1f, scratchPath)
                    }
                    drawUnderIndicator(phys.hx, heightPx - 10f * d, indMode, t, voice, accent, 0.75f * d)
                } else if (!phys.dragging && cur.isSideDocked) {
                    val depth = max(7f * d, phys.depthSp.value)
                    if (cur.mode != PresentationMode.Stealth && depth > 14f * d) {
                        val right = cur.dock == DockEdge.Right
                        val fx = if (right) widthPx - depth * 0.56f else depth * 0.56f
                        val eyeY = phys.hy - if (indMode != GooseUnderIndicator.None) 5f * d else 0f
                        val sc = 0.72f * d
                        val tilt = (if (right) -0.16f else 0.16f) + phys.crownRotSp.value
                        drawGooseCrown(fx, eyeY - 19f * d + phys.crownYSp.value, tilt, sc * 0.88f, scratchPath)
                        drawGooseEyes(fx, eyeY, t, eyeMode, sc, (if (right) -1.4f else 1.4f) * d, accent)
                        if (eyeMode != GooseEyeMode.Sleep || beakOpen > 0.08f) {
                            drawGooseBeak(fx + (if (right) -14f else 14f) * d, eyeY + 2.5f * d, beakOpen, sc * 0.95f, if (right) -1f else 1f, scratchPath)
                        }
                        drawUnderIndicator(fx, eyeY + 18f * d, indMode, t, voice, accent, sc * 1.05f)
                    }
                } else {
                    val root = PerimeterTrack.sampleSmoothRoot(phys.sRoot, widthPx, heightPx, 34f * d)
                    val dx = phys.hx - root.x
                    val dy = phys.hy - root.y
                    val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
                    val faceX = phys.hx - (dx / dist) * 3f * d
                    val faceY = phys.hy - (dy / dist) * 3f * d
                    val sc = 0.72f * d
                    drawGooseCrown(faceX, faceY - 17f * d + phys.crownYSp.value, phys.crownRotSp.value, sc * 0.92f, scratchPath)
                    drawGooseEyes(faceX, faceY, t, eyeMode, sc, phys.facing * 1.4f * d, accent)
                    drawGooseBeak(faceX + phys.facing * 14f * d, faceY + 2.5f * d, beakOpen, sc * 0.94f, phys.facing, scratchPath)
                }
            }

            if (!phys.dragging && state.showsSidePocket && phys.pocketSp.value > 0.45f) {
                val maxDockY = if (imeBottomPx > 0) (heightPx - imeBottomPx - 44f * d).coerceAtLeast(104f * d) else heightPx - 115f * d
                val cy = (state.dockYFraction * heightPx).coerceIn(104f * d, maxDockY)
                val align = if (state.dock == DockEdge.Right) Alignment.TopEnd else Alignment.TopStart
                val padSide = 56.dp
                Box(
                    modifier = Modifier
                        .align(align)
                        .offset { IntOffset(0, (cy - 34f * d).roundToInt()) }
                        .padding(
                            start = if (state.dock == DockEdge.Left) padSide else 12.dp,
                            end = if (state.dock == DockEdge.Right) padSide else 12.dp,
                        )
                        .widthIn(max = 186.dp),
                ) {
                    SidePocketContent(
                        state = state,
                        onTapOpen = {
                            controller.onDockChanged(DockEdge.Bottom)
                            controller.setMode(PresentationMode.Dialog)
                        },
                        onStop = onStopAction,
                        onApprove = onApprove,
                    )
                }
            }

            if (!phys.dragging && state.showsBottomBlackSpace && phys.botBarSp.value > 42f * d) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .imePadding()
                        .padding(start = 94.dp, end = 16.dp, bottom = 14.dp),
                ) {
                    BottomBlackSpaceContent(
                        state = state,
                        onInputChanged = controller::updateInputText,
                        onSubmitInput = { text ->
                            controller.updateInputText("")
                            controller.requestTextInput(false)
                            onAskPrompt(text)
                        },
                        onRequestInput = controller::requestTextInput,
                        onTakeFieldFromDictation = onStopAction,
                        onStop = onStopAction,
                        onApprove = onApprove,
                        onChoiceSelected = onChoiceSelected,
                        onOpenSettings = {
                            onDismissOverlay()
                            onOpenSettings()
                        },
                    )
                }
            }
        }
    }
}

private fun computeMainContourOps(
    phys: GooseStagePhysics,
    state: dev.omalauncher.digitalassistant.state.AssistantOverlayState,
    widthPx: Float,
    heightPx: Float,
    d: Float,
    dockY: Float,
): List<ContourOp> {
    val t = phys.timeSec
    val activeWave = state.mode == PresentationMode.Speaking || state.mode == PresentationMode.Listening || state.mode == PresentationMode.Working
    if (phys.botBarSp.value > 6f * d && !phys.dragging) {
        return GooseLiquidGeometry.buildBottomBlackSpace(
            width = widthPx,
            height = heightPx,
            gooseX = phys.hx,
            barHeight = phys.botBarSp.value,
            scale = d,
            timeSec = t,
            voiceLevel = max(0.35f, state.voiceAmplitude),
            active = activeWave,
        )
    }
    if (!phys.dragging && state.dock == DockEdge.Bottom) {
        return GooseLiquidGeometry.buildSmoothBottomWave(
            height = heightPx,
            centerX = phys.hx,
            depth = max(24f * d, phys.depthSp.value),
            halfSpan = phys.spanSp.value,
            timeSec = t,
            active = activeWave,
            impactWave = phys.impactWave,
        )
    }
    if (!phys.dragging && state.isSideDocked) {
        val side = state.dock.toPerimeterWall()
        val depth = max(7f * d, phys.depthSp.value)
        return if (phys.pocketSp.value > 0.05f && state.mode != PresentationMode.Stealth) {
            val maxW = min(widthPx * 0.72f, 250f * d)
            val pw = max(depth, depth + (maxW - depth) * phys.pocketSp.value)
            val ph = 74f * d * (0.82f + 0.18f * min(1.06f, phys.pocketSp.value))
            GooseLiquidGeometry.buildUnifiedSidePocket(
                width = widthPx,
                side = side,
                centerY = dockY,
                pocketWidth = pw,
                pocketHeight = ph,
                fillet = 44f * d,
            )
        } else {
            GooseLiquidGeometry.buildSmoothSideWave(
                width = widthPx,
                side = side,
                centerY = phys.hy,
                depth = depth,
                halfSpan = phys.spanSp.value,
                timeSec = t,
                active = activeWave,
                impactWave = phys.impactWave,
            )
        }
    }
    val root = PerimeterTrack.sampleSmoothRoot(phys.sRoot, widthPx, heightPx, 34f * d)
    return GooseLiquidGeometry.buildLiquidSNeck(
        root = root,
        headX = phys.hx,
        headY = phys.hy,
        velocityX = phys.vx,
        velocityY = phys.vy,
        midLagX = phys.midLagX.value,
        midLagY = phys.midLagY.value,
        scale = d,
    )
}
