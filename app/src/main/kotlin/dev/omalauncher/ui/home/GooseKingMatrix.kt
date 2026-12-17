package dev.omalauncher.ui.home

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.Trace
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.home.openui.isSystemReducedMotion
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

private class GooseCue(val action: GooseAction) {
    private val start = System.nanoTime()
    fun elapsedMs() = (System.nanoTime() - start) / 1_000_000f
}

private data class GooseScene(
    val state: GooseState,
    val activity: MascotActivityKind?,
    val egg: GooseEasterEgg?,
    val eggSeq: Int,
    val cue: GooseCue?,
)

private data class GooseMotionPolicy(val visible: Boolean, val reduced: Boolean)

@Composable
private fun agentMotionPolicy(): GooseMotionPolicy {
    val view = LocalView.current
    val context = view.context
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    var interactive by remember(power) { mutableStateOf(power?.isInteractive != false) }
    var locked by remember(keyguard) { mutableStateOf(keyguard?.isKeyguardLocked == true) }
    var saving by remember(power) { mutableStateOf(power?.isPowerSaveMode == true) }
    var thermal by remember(power) { mutableIntStateOf(power?.currentThermalStatus ?: 0) }
    DisposableEffect(context, power) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                interactive = power?.isInteractive != false
                locked = keyguard?.isKeyguardLocked == true
                saving = power?.isPowerSaveMode == true
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(receiver, filter)
        val listener = PowerManager.OnThermalStatusChangedListener { thermal = it }
        power?.addThermalStatusListener(listener)
        onDispose {
            context.unregisterReceiver(receiver)
            power?.removeThermalStatusListener(listener)
        }
    }
    val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
    var started by remember(lifecycle) {
        mutableStateOf(lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { owner, _ ->
            started = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            interactive = power?.isInteractive != false
            locked = keyguard?.isKeyguardLocked == true
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val covered = LocalHomeCovered.current
    val obscured by remember(covered) { derivedStateOf { covered() } }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, power, keyguard) {
        interactive = power?.isInteractive != false
        locked = keyguard?.isKeyguardLocked == true
    }
    LaunchedEffect(started, obscured, interactive, locked, power, keyguard) {
        if (!shouldPollKeyguardUnlock(started, obscured, interactive, locked)) return@LaunchedEffect
        repeat(KEYGUARD_POLL_MAX_ATTEMPTS) {
            delay(KEYGUARD_POLL_INTERVAL_MS)
            interactive = power?.isInteractive != false
            val nowLocked = keyguard?.isKeyguardLocked == true
            locked = nowLocked
            if (!nowLocked) return@LaunchedEffect
        }
    }
    return GooseMotionPolicy(started && !obscured && interactive && !locked, saving || thermal >= PowerManager.THERMAL_STATUS_MODERATE)
}

@Composable
internal fun agentMotionVisible(): Boolean = agentMotionPolicy().visible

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
    onPoke: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    exposed: Boolean = true,
    modifier: Modifier = Modifier,
    faceModifier: Modifier = Modifier,
    lightFace: Boolean = false,
) {
    val policy = agentMotionPolicy()
    val visible = policy.visible && exposed
    val view = LocalView.current
    val reducedMotion = remember(view.context) { isSystemReducedMotion(view.context) }
    val animate = ValueAnimator.areAnimatorsEnabled() && !reducedMotion
    val haptics = LocalHapticFeedback.current
    val shape = if (mini) CircleShape else RoundedCornerShape((size.value * 0.22f).dp)
    val light = Palette.isLight
    val housing = when {
        lightFace -> Color.White
        light -> Color(0xFF141518)
        else -> Color(0xFF0A0B0D)
    }
    val signal = if (LauncherStyle.isNothing) MaterialTheme.colorScheme.primary else LauncherStyle.signalColor
    val colors = remember(light, lightFace, signal) {
        if (lightFace) {
            arrayOf(
                Color(0xFFE6E8ED), Color(0xFF11141A), Color(0xFF778399), signal,
                Color(0xFFD14343), Color(0xFFEDA50A), Color(0xFFDE4A05),
            )
        } else {
            arrayOf(
                Color(0xFF1C1E24), Color(0xFFF6F7FA), Color(0xFF6A7282), signal,
                if (light) Color(0xFFD14343) else Color(0xFFE85D5D), Color(0xFFFFD04A), Color(0xFFFF7E29),
            )
        }
    }
    val latestColors by rememberUpdatedState(colors)
    val inset = if (mini) 2.dp else 3.dp
    var clayVideoFailed by remember(is3d, snapActive) { mutableStateOf(false) }
    var clayFrameReady by remember { mutableStateOf(false) }
    var clayRecoveryAttempts by remember(is3d, snapActive) { mutableIntStateOf(0) }
    var wasVisible by remember { mutableStateOf(visible) }
    LaunchedEffect(visible, clayVideoFailed) {
        if (shouldRecoverClayVideoOnVisible(wasVisible, visible, clayVideoFailed, clayRecoveryAttempts)) {
            clayRecoveryAttempts++
            clayFrameReady = false
            clayVideoFailed = false
        }
        wasVisible = visible
    }
    val clayVoiceBeat = remember { mutableFloatStateOf(0f) }
    val latestAudioLevel by rememberUpdatedState(audioLevel)
    val wantsVolume = is3d && !mini && !snapActive
    val volume = remember { mutableStateOf(wantsVolume) }
    val sceneMs = remember { mutableFloatStateOf(0f) }
    val breath = remember { mutableFloatStateOf(0f) }
    val idleEvent = remember { mutableStateOf<GooseIdleEvent?>(null) }
    val idleMs = remember { mutableFloatStateOf(0f) }
    val projection = remember(sharedProjection) { sharedProjection ?: GooseProjection() }
    DisposableEffect(projection) {
        onDispose {
            projection.finishStage()
        }
    }
    val snapWasVisible = remember { mutableStateOf(false) }
    val frame = remember { ByteArray(GooseKingFrames.SIZE * GooseKingFrames.SIZE) }
    val gaze = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val jolt = remember { Animatable(0f) }
    var poke by remember { mutableStateOf(GoosePoke.entries.last()) }
    var pokeSeq by remember { mutableIntStateOf(0) }
    var pokeState by remember { mutableStateOf(state) }
    val pokeMs = remember { mutableFloatStateOf(-1f) }

    var cue by remember(actions) { mutableStateOf<GooseCue?>(null) }
    val snapRunning by rememberUpdatedState(snapActive)
    LaunchedEffect(actions, visible, animate) {
        cue = null
        if (!visible || !animate) return@LaunchedEffect
        actions?.collect {
            snapshotFlow { !projection.clayTo3dActive.value && !snapRunning }.first { ready -> ready }
            cue = GooseCue(it)
            delay(it.durationMs)
            cue = null
        }
    }

    val sceneActivity = activity.takeIf { wantsVolume }
    val requested = remember(state, sceneActivity, activeEgg, eggSeq, cue) {
        GooseScene(state, sceneActivity, activeEgg, eggSeq, cue)
    }
    val latestScene by rememberUpdatedState(requested)
    val clayTargetClip = remember(requested.state, requested.activity, requested.egg) {
        GooseClayCatalog.resolveClip(requested.state, requested.activity, requested.egg)
    }
    val lastScene = remember { mutableStateOf(requested) }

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
                lastScene.value = latestScene
                sceneMs.floatValue = 0f
            }
            snapWasVisible.value = snapActive
            projection.finishStage()
            volume.value = wantsVolume
            return@LaunchedEffect
        }
        if (volume.value == wantsVolume) return@LaunchedEffect

        val source = latestScene
        val awake = source.state.awakeForTransition()
        val waking = awake != source.state
        val asleepBeforeSwitch = waking || lastScene.value.state == GooseState.Off
        val pose = source.copy(state = awake, activity = source.activity.takeUnless { waking }, egg = null, cue = null)
        if (wantsVolume && sharedProjection != null) {
            val flat = if (!asleepBeforeSwitch && frame.any { it != GooseKingFrames.OFF }) {
                frame.copyOf()
            } else {
                GooseKingFrames.render(pose.state, 0f)
            }
            projection.clayTo3dFlatFrame.value = flat
            projection.clayTo3dColors.value = latestColors
            projection.clayTo3dElapsedMs.floatValue = 0f
            projection.clayTo3dV1Playing.value = false
            projection.clayTo3dV2Playing.value = false
            projection.clayTo3dActive.value = true
            projection.stageActive.value = true
            val traceId = System.identityHashCode(flat)
            Trace.beginAsyncSection("Goose clay lift", traceId)
            var completed = false
            try {
                val start = withFrameNanos { it }
                var v1Started = false
                var v2Started = false
                var contacted = false
                while (true) {
                    val elapsed = withFrameNanos { (it - start) / 1_000_000f }.coerceAtMost(GOOSE_CLAY_TO3D_TOTAL_MS)
                    projection.clayTo3dElapsedMs.floatValue = elapsed
                    projection.stageDim.floatValue = sampleGooseClayTo3d(elapsed).dimAlpha
                    if (!v1Started && elapsed >= GOOSE_CLAY_TO3D_V1_START_MS) {
                        v1Started = true
                        projection.clayTo3dV1Playing.value = true
                    }
                    if (!contacted && elapsed >= GOOSE_CLAY_TO3D_HAPTIC_MS) {
                        contacted = true
                        triggerGooseHaptic(view, haptics)
                    }
                    if (!v2Started && elapsed >= GOOSE_CLAY_TO3D_V2_START_MS) {
                        v2Started = true
                        projection.clayTo3dV2Playing.value = true
                    }
                    if (elapsed >= GOOSE_CLAY_TO3D_TOTAL_MS) {
                        completed = true
                        break
                    }
                }
            } finally {
                Trace.endAsyncSection("Goose clay lift", traceId)
                if (!completed) {
                    projection.finishStage()
                }
            }
            lastScene.value = pose
            sceneMs.floatValue = 0f
            volume.value = true
            projection.finishStage()
            return@LaunchedEffect
        }
        lastScene.value = pose
        sceneMs.floatValue = 0f
        volume.value = wantsVolume
        projection.finishStage()
    }

    val changingMode = projection.clayTo3dActive.value
    val atVolume = volume.value
    val claySteady = !mini && atVolume && !clayVideoFailed
    LaunchedEffect(clayTargetClip, wantsVolume, atVolume, visible, animate, changingMode, snapActive, clayVideoFailed) {
        if (mini || !wantsVolume || !atVolume || !visible || !animate || changingMode || snapActive || clayVideoFailed || clayTargetClip != GooseClayClipId.R04_VOICE) {
            val from = clayVoiceBeat.floatValue
            if (from > 0.001f && visible && animate) {
                val start = withFrameNanos { it }
                while (true) {
                    val elapsed = withFrameNanos { (it - start) / 1_000_000f }
                    val k = 1f - gooseEase(elapsed, 0f, 180f)
                    clayVoiceBeat.floatValue = from * k
                    if (elapsed >= 180f) break
                }
            }
            clayVoiceBeat.floatValue = 0f
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (true) {
            val sec = withFrameNanos { (it - start) / 1_000_000f } / 1_000f
            clayVoiceBeat.floatValue = abs(sin(sec * 7.14f)) * latestAudioLevel.coerceIn(0f, 1f)
        }
    }
    LaunchedEffect(requested, visible, animate, changingMode, atVolume, wantsVolume, snapActive, policy.reduced, claySteady) {
        if (!visible || changingMode || atVolume != wantsVolume || snapActive || claySteady) return@LaunchedEffect
        val changed = lastScene.value != requested
        val offsetMs = if (changed) 0f else sceneMs.floatValue
        sceneMs.floatValue = offsetMs
        lastScene.value = requested
        if (!animate) return@LaunchedEffect

        val continuous = requested.egg == null && requested.cue == null && gooseMatrixHasContinuousPose(requested.state)
        val cueEnd = requested.cue?.let { (offsetMs + it.action.durationMs - it.elapsedMs()).toLong() }
        val budget = requested.egg?.durationMs ?: cueEnd ?: gooseMatrixActivityMs(requested.state)
        if (!continuous && offsetMs >= budget) return@LaunchedEffect

        val start = withFrameNanos { it }
        var elapsed = offsetMs
        val poseEnd = budget.toFloat()
        while (continuous || elapsed < poseEnd) {
            delay(if (policy.reduced) 92L else 56L)
            elapsed = withFrameNanos { (it - start) / 1_000_000f + offsetMs }
            sceneMs.floatValue = if (continuous) elapsed else elapsed.coerceAtMost(poseEnd)
        }
    }

    val resting = !mini && !claySteady && !changingMode && !snapActive && requested.egg == null && requested.cue == null &&
        (requested.state == GooseState.Ready || requested.state == GooseState.Off)
    LaunchedEffect(resting, requested.state, visible, animate, snapActive, policy.reduced) {
        idleEvent.value = null
        idleMs.floatValue = 0f
        if (!resting || !visible || !animate) {
            val fromBreath = breath.floatValue
            if (fromBreath > 0.001f && visible && animate) {
                val startDecay = withFrameNanos { it }
                while (true) {
                    val elapsed = withFrameNanos { (it - startDecay) / 1_000_000f }
                    breath.floatValue = fromBreath * (1f - gooseEase(elapsed, 0f, 220f))
                    if (elapsed >= 220f) break
                }
            }
            breath.floatValue = 0f
            return@LaunchedEffect
        }
        val fromBreath = breath.floatValue
        if (fromBreath > 0.001f) {
            val startDecay = withFrameNanos { it }
            while (true) {
                val elapsed = withFrameNanos { (it - startDecay) / 1_000_000f }
                breath.floatValue = fromBreath * (1f - gooseEase(elapsed, 0f, 220f))
                if (elapsed >= 220f) break
            }
        }
        breath.floatValue = 0f
        val schedule = GooseIdleSchedule(System.nanoTime().toInt(), breathingOnly = requested.state != GooseState.Ready)
        try {
            while (true) {
                val event = schedule.next()
                delay(event.waitMs * if (policy.reduced) 2L else 1L)
                if (event.gesture != GooseIdleGesture.Breathe) idleEvent.value = event
                val start = withFrameNanos { it }
                var elapsed = 0f
                while (elapsed < event.durationMs) {
                    delay(if (policy.reduced) 56L else 40L)
                    elapsed = withFrameNanos { (it - start) / 1_000_000f }.coerceAtMost(event.durationMs.toFloat())
                    if (event.gesture == GooseIdleGesture.Breathe) {
                        breath.floatValue = sampleGooseIdle(event, elapsed).breath
                    } else idleMs.floatValue = elapsed
                }
                breath.floatValue = 0f
                idleEvent.value = null
                idleMs.floatValue = 0f
            }
        } finally {
            idleEvent.value = null
            idleMs.floatValue = 0f
        }
    }

    LaunchedEffect(pokeSeq, visible, changingMode, wantsVolume, snapActive, state, animate) {
        if (pokeSeq <= 0) return@LaunchedEffect
        if (!visible || changingMode || snapActive || wantsVolume || pokeState != state) {
            pokeMs.floatValue = -1f
            pokeSeq = 0
            return@LaunchedEffect
        }
        if (animate) {
            pokeMs.floatValue = 0f
            val start = withFrameNanos { it }
            do {
                val elapsed = withFrameNanos { (it - start) / 1_000_000f }
                if (elapsed - pokeMs.floatValue >= 30f) pokeMs.floatValue = elapsed
            } while (elapsed < GooseKingFrames.POKE_MS)
        } else {
            pokeMs.floatValue = 450f
            delay(600L)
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
                        if (!projection.clayTo3dActive.value && tap != null) {
                            if (!volume.value) {
                                pokeState = latestScene.state
                                poke = poke.next()
                                pokeSeq++
                            }
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            tap?.invoke()
                        }
                    },
                    onLongPress = {
                        if (longPress != null) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            longPress?.invoke()
                        }
                    },
                )
            }
        }

    val targetRim = when {
        snapActive -> Color(0xFFFBBF24).copy(alpha = 0.8f)
        wantsVolume && !mini && clayTargetClip != GooseClayClipId.S00_IDLE ->
            GooseClayCatalog.spec(clayTargetClip).rimColor.copy(alpha = if (activeEgg != null) 0.88f else 0.55f)
        wantsVolume -> signal.copy(alpha = if (activeEgg != null) 0.88f else 0.55f)
        else -> Palette.border
    }
    val rim by animateColorAsState(
        targetValue = targetRim,
        animationSpec = tween(if (animate) 320 else 0),
        label = "gooseRim",
    )

    Box(
        modifier
            .graphicsLayer {
                val nudge = jolt.value
                translationX = nudge * 3.5.dp.toPx()
                translationY = abs(nudge) * 4.dp.toPx()
                rotationZ = nudge * 2.2f
            }
            .size(size)
            .then(gestures),
    ) {
        Box(
            Modifier.matchParentSize()
                .background(housing, shape)
                .border(if (!mini && activeEgg != null) 1.6.dp else 1.dp, rim, shape)
                .padding(inset),
        ) {
            if (!mini) {
                Box(Modifier.matchParentSize().drawWithCache {
                    val grid = GooseGrid(this.size.width, this.size.height, colors)
                    onDrawBehind {
                        drawPoints(grid.points, PointMode.Points, colors[0], grid.cell * 0.36f, cap = StrokeCap.Round)
                    }
                })
            }
        }
        Box(
            Modifier
                .matchParentSize()
                .padding(inset)
                .then(faceModifier)
                .graphicsLayer {
                    val amount = breath.floatValue
                    translationY = -0.85.dp.toPx() * amount
                    scaleY = 1f + 0.013f * amount
                }
                .drawWithCache {
                    val grid = GooseGrid(this.size.width, this.size.height, colors)
                    val groups = Array(7) { ArrayList<Offset>() }
                    onDrawBehind {
                        if (grid.cell <= 0f) return@onDrawBehind
                        val clockMs = if (lastScene.value == requested) sceneMs.floatValue else 0f
                        val look = gaze.value
                        val idle = idleEvent.value?.let { sampleGooseIdle(it, idleMs.floatValue) } ?: GooseIdlePose.Rest
                        when {
                            snapActive -> {
                                drawSnapAssembly(grid, snapAssemblyPlan, gooseClayAssemblyTimeSec(snapElapsedProvider()))
                            }
                            projection.clayTo3dActive.value -> Unit
                            (volume.value || snapWasVisible.value && wantsVolume) && !shouldDraw2dFallbackIn3dMode(mini, clayVideoFailed, clayFrameReady) -> Unit
                            else -> {
                                GooseKingFrames.render(
                                    state = state,
                                    timeSec = clockMs / 1_000f,
                                    pokeElapsedSec = (pokeMs.floatValue / 1_000f).takeIf { it >= 0f },
                                    audioLevel = audioLevel,
                                    poke = poke,
                                    gazeX = look.x,
                                    gazeY = look.y,
                                    reuse = frame,
                                    idlePose = idle,
                                )
                                requested.cue?.let { paintGooseAction(frame, it.action, it.elapsedMs()) }
                                drawFlatGoose(grid, frame, groups, signals = !mini)
                            }
                        }
                    }
                },
        )
        val useClayVideo = !mini && !clayVideoFailed &&
            (volume.value || projection.clayTo3dActive.value || (snapActive && projection.claySnapActive.value))
        LaunchedEffect(useClayVideo) {
            if (!useClayVideo) clayFrameReady = false
        }
        if (useClayVideo) {
            val portalClip = when {
                projection.clayTo3dActive.value -> GooseClayClipId.V2_IN
                snapActive && projection.claySnapActive.value && projection.claySnapV3Visible.value -> GooseClayClipId.V3_OUT
                else -> null
            }
            val portalPlaying = when (portalClip) {
                GooseClayClipId.V2_IN -> projection.clayTo3dV2Playing.value
                GooseClayClipId.V3_OUT -> !projection.claySnapRewinding.value
                else -> false
            }
            val videoActive = visible && (!snapActive || projection.claySnapV3Visible.value)
            GooseClayTileVideo(
                targetClip = clayTargetClip,
                clipTrigger = requested.eggSeq,
                portalClip = portalClip,
                portalPlaying = portalPlaying,
                portalRewinding = portalClip == GooseClayClipId.V3_OUT && projection.claySnapRewinding.value,
                portalProgressProvider = {
                    (snapElapsedProvider() / GOOSE_CLAY_TO2D_V3_DURATION_SEC).coerceIn(0f, 1f)
                },
                animate = animate,
                active = videoActive,
                audioLevelProvider = { latestAudioLevel },
                onFrameReady = { ready ->
                    clayFrameReady = ready
                    if (ready) clayRecoveryAttempts = 0
                },
                onFailed = {
                    clayFrameReady = false
                    clayVideoFailed = true
                },
                modifier = Modifier
                    .matchParentSize()
                    .padding(inset)
                    .graphicsLayer {
                        val hideForLedFlight = projection.clayTo3dActive.value && !projection.clayTo3dV2Playing.value
                        val hideForAssembly = snapActive && projection.claySnapActive.value && !projection.claySnapV3Visible.value
                        alpha = if (shouldShowClayVideoLayer(clayFrameReady, hideForLedFlight, hideForAssembly)) 1f else 0f
                        val maxShift = 2.5.dp.toPx()
                        val look = gaze.value
                        translationX = look.x.coerceIn(-1f, 1f) * maxShift
                        translationY = look.y.coerceIn(-1f, 1f) * maxShift * 0.65f
                        val beat = clayVoiceBeat.floatValue
                        scaleX = 1f - beat * 0.018f
                        scaleY = 1f + beat * 0.035f
                    },
            )
        }
    }
}

private fun DrawScope.drawFlatGoose(
    grid: GooseGrid,
    frame: ByteArray,
    groups: Array<ArrayList<Offset>>,
    signals: Boolean = true,
) {
    for (points in groups) points.clear()
    for (i in frame.indices) {
        val code = frame[i].toInt()
        if (code != 0) groups[code].add(grid.points[i])
    }
    for (i in 1 until groups.size) {
        val points = groups[i]
        if (points.isEmpty()) continue
        val code = i.toByte()
        val color = grid.color(code)
        if (signals && i >= GooseKingFrames.SIGNAL) {
            drawPoints(points, PointMode.Points, color.copy(alpha = 0.27f), grid.dot * 1.42f, cap = StrokeCap.Round)
        }
        drawPoints(points, PointMode.Points, color, grid.radius(code) * 2f, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawSnapAssembly(grid: GooseGrid, plan: List<ThanosAssemblyPixel>, elapsed: Float) {
    val gold = Color(0xFFFDE047)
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
