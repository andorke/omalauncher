package dev.omalauncher.ui.home

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.Build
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
import androidx.compose.ui.geometry.CornerRadius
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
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
    val startMs: Float,
    val flatFrom: GooseFlatFlight?,
    val flatVelocity: Offset,
    viewport: GooseChatViewport?,
    private val layerFrom: GooseChatLayer?,
    private var wakeFoldSource: Boolean,
) {
    var viewport: GooseChatViewport? by mutableStateOf(viewport)
        private set
    private var correction: GooseChatLayer? = null
    private var correctedAt = 0f
    private var portalFrom: GooseReturnPortalPose? = null
    val liftFlatMs = if (viewport == null) GOOSE_LIFT_FLAT_MS else GOOSE_CHAT_LIFT_FLAT_MS
    val contactMs = if (viewport == null) GOOSE_KICK_CONTACT_MS else GOOSE_CHAT_KICK_CONTACT_MS
    val endMs = when {
        viewport != null && to3d -> GOOSE_CHAT_LIFT_MS
        viewport != null && layerFrom != null -> GOOSE_CHAT_REDIRECT_MS
        viewport != null -> GOOSE_CHAT_FOLD_MS
        to3d -> GOOSE_LIFT_MS.toFloat()
        flatFrom != null -> GOOSE_FLAT_RETURN_MS
        else -> GOOSE_FOLD_MS.toFloat()
    }

    fun takeWakeFoldSource(): Boolean = wakeFoldSource.also { wakeFoldSource = false }

    fun chatLayer(elapsed: Float): GooseChatLayer? {
        val stage = viewport ?: return null
        val base = gooseChatLayer(stage, elapsed, to3d, layerFrom, startMs)
        val delta = correction ?: return base
        val fade = 1f - gooseEase(elapsed, correctedAt, minOf(correctedAt + 365f, endMs))
        return GooseChatLayer(base.offset + delta.offset * fade, base.scale + delta.scale * fade)
    }

    fun retarget(next: GooseChatViewport, elapsed: Float) {
        val previous = viewport ?: return
        if (previous == next) return
        val oldPortal = portalPose(elapsed)
        val from = gooseRebaseLayer(checkNotNull(chatLayer(elapsed)), previous, next)
        viewport = next
        val base = gooseChatLayer(next, elapsed, to3d, layerFrom, startMs)
        correction = GooseChatLayer(from.offset - base.offset, from.scale - base.scale)
        correctedAt = elapsed
        portalFrom = oldPortal
    }

    fun portalPose(elapsed: Float): GooseReturnPortalPose? {
        if (!to3d) return null
        val stage = viewport ?: return null
        val base = gooseReturnPortalPose(elapsed, stage) ?: return null
        val delta = correction
        val keep = 1f - gooseEase(elapsed, correctedAt, minOf(correctedAt + 365f, endMs))
        val layer = if (delta == null) base.layer else GooseChatLayer(base.layer.offset + delta.offset * keep, base.layer.scale + delta.scale * keep)
        val old = portalFrom
        return if (old == null) base.copy(layer = layer) else gooseRebaseReturnPortal(old, base, layer, keep)
    }

    fun readWaitMs(elapsed: Float) = gooseTattooReadWaitMs(elapsed, if (correction == null) Float.NEGATIVE_INFINITY else correctedAt)
}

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
    chatViewport: (() -> GooseChatViewport?)? = null,
    gazeProvider: (() -> Offset)? = null,
    pokeCombo: Int = 1,
    onPoke: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    exposed: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val policy = agentMotionPolicy()
    val visible = policy.visible && exposed
    val view = LocalView.current
    val reducedMotion = remember(view.context) { isSystemReducedMotion(view.context) }
    val animate = ValueAnimator.areAnimatorsEnabled() && !reducedMotion
    val haptics = LocalHapticFeedback.current
    val pawMemory = remember(view.context.resources) { loadGoosePawMemory(view.context.resources) }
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
    val latestColors by rememberUpdatedState(colors)
    val inset = if (mini) 2.dp else 3.dp
    var clayVideoFailed by remember { mutableStateOf(false) }
    var clayFrameReady by remember { mutableStateOf(false) }
    var clayRecoveryAttempts by remember { mutableIntStateOf(0) }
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
    val dimension = remember { mutableStateOf<GooseModeMotion?>(null) }
    val dimensionMs = remember { mutableFloatStateOf(0f) }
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

    val sceneActivity = activity.takeIf { wantsVolume }
    val requested = remember(state, sceneActivity, activeEgg, eggSeq, cue) {
        GooseScene(state, sceneActivity, activeEgg, eggSeq, cue)
    }
    val latestScene by rememberUpdatedState(requested)
    val clayTargetClip = remember(requested.state, requested.activity, requested.egg) {
        GooseClayCatalog.resolveClip(requested.state, requested.activity, requested.egg)
    }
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
            projection.finishStage()
            volume.value = wantsVolume
            return@LaunchedEffect
        }
        if (volume.value == wantsVolume && dimension.value == null) return@LaunchedEffect

        val interrupted = dimension.value
        val fromVolume = projection.hasVolume
        val flatFrom = projection.flatFlight
        if (!wantsVolume && interrupted?.to3d == true && !fromVolume && flatFrom == null) {
            volume.value = false
            dimension.value = null
            projection.finishStage()
            return@LaunchedEffect
        }
        val source = latestScene
        val awake = source.state.awakeForTransition()
        val waking = awake != source.state
        val asleepBeforeSwitch = waking || track.value.scene.state == GooseState.Off
        val pose = source.copy(state = awake, activity = source.activity.takeUnless { waking }, egg = null, cue = null)
        val time = if (wantsVolume && fromVolume) sceneMs.floatValue + track.value.poseOffsetMs else 0f
        val flat = when {
            interrupted != null && (!fromVolume || interrupted.scene.state == pose.state) -> interrupted.flat
            wantsVolume && !fromVolume && !asleepBeforeSwitch && frame.any { it != GooseKingFrames.OFF } -> frame.copyOf()
            else -> GooseKingFrames.render(pose.state, 0f)
        }
        val viewport = interrupted?.viewport ?: chatViewport?.invoke()
        if (wantsVolume && !volume.value && interrupted == null && !mini && !clayVideoFailed) {
            if (viewport != null) {
                projection.clayTo3dFlatFrame.value = flat
                projection.clayTo3dColors.value = latestColors
                projection.clayTo3dElapsedMs.floatValue = 0f
                projection.clayTo3dV1Playing.value = false
                projection.clayTo3dV2Playing.value = false
                projection.clayTo3dActive.value = true
                projection.stageActive.value = true
                projection.returnPortal.value = null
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
                track.value = GooseSceneMotion(pose)
                sceneMs.floatValue = 0f
                volume.value = true
                projection.finishStage()
                return@LaunchedEffect
            } else {
                track.value = GooseSceneMotion(pose)
                sceneMs.floatValue = 0f
                volume.value = true
                projection.finishStage()
                return@LaunchedEffect
            }
        }
        val layerFrom = interrupted?.chatLayer(dimensionMs.floatValue)
        val startMs = if (wantsVolume && fromVolume) {
            if (viewport == null) GOOSE_LIFT_FLAT_MS else GOOSE_CHAT_LIFT_FLAT_MS
        } else 0f
        val run = GooseModeMotion(
            wantsVolume, pose, time, flat, startMs, flatFrom, projection.flatVelocity, viewport, layerFrom,
            wakeFoldSource = !wantsVolume && fromVolume && interrupted == null && asleepBeforeSwitch,
        )
        dimensionMs.floatValue = startMs
        dimension.value = run
        projection.returnPortal.value = null
        projection.stageActive.value = true
        val dimFrom = projection.stageDim.floatValue
        val section = if (run.to3d) "Goose lift" else "Goose fold"
        val id = System.identityHashCode(run)
        Trace.beginAsyncSection(section, id)
        try {
            val start = withFrameNanos { it }
            var contacted = false
            while (true) {
                val elapsed = withFrameNanos { startMs + (it - start) / 1_000_000f }.coerceAtMost(run.endMs)
                if (run.viewport != null) {
                    val next = chatViewport?.invoke() ?: break
                    run.retarget(next, dimensionMs.floatValue)
                }
                dimensionMs.floatValue = elapsed
                val portal = run.portalPose(elapsed)
                projection.returnPortal.value = portal
                projection.stageDim.floatValue = maxOf(gooseFlightDim(elapsed - startMs, run.endMs - startMs, dimFrom), portal?.dim ?: 0f)
                if (run.to3d && !contacted && elapsed >= run.contactMs && (run.viewport == null || elapsed <= GOOSE_KICK_READ_START_MS)) {
                    contacted = true
                    Trace.beginSection("Goose kick contact")
                    try {
                        triggerGooseHaptic(view, haptics)
                    } finally {
                        Trace.endSection()
                    }
                }
                if (elapsed >= run.endMs) break
                if (run.to3d && run.viewport != null) {
                    val wait = run.readWaitMs(elapsed)
                    if (wait > 0L) {
                        val waitingAt = System.nanoTime()
                        val next = withTimeoutOrNull(wait) {
                            snapshotFlow { chatViewport?.invoke() }.first { it != run.viewport }
                        }
                        if (next != null) {
                            val observed = (elapsed + (System.nanoTime() - waitingAt) / 1_000_000f).coerceAtMost(run.endMs)
                            run.retarget(next, observed)
                            dimensionMs.floatValue = observed
                        }
                    }
                }
            }
        } finally {
            Trace.endAsyncSection(section, id)
        }
        track.value = GooseSceneMotion(run.scene)
        sceneMs.floatValue = run.sceneMs
        volume.value = run.to3d
        dimension.value = null
        projection.finishStage()
    }

    val changingMode = dimension.value != null || projection.clayTo3dActive.value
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
        val earlier = track.value
        val changed = earlier.scene != requested
        if (!changed && earlier.poseOffsetMs > 0f) {
            sceneMs.floatValue = earlier.blendMs.toFloat()
            return@LaunchedEffect
        }

        val blend = if (animate && atVolume && changed) {
            gooseSceneBlendMs(requested.state, earlier.scene.state)
        } else 0L
        val offsetMs = if (changed) 0f else sceneMs.floatValue
        sceneMs.floatValue = offsetMs
        track.value = GooseSceneMotion(requested, blend)
        if (!animate) return@LaunchedEffect

        val settleAt = if (atVolume && requested.egg == null && requested.cue == null) {
            gooseSettleMs(requested.state, requested.activity)
        } else null
        val continuous = requested.egg == null && requested.cue == null &&
            if (atVolume) gooseHasContinuousPose(requested.state, requested.activity) else gooseMatrixHasContinuousPose(requested.state)
        val cueEnd = requested.cue?.let { (offsetMs + it.action.durationMs - it.elapsedMs()).toLong() }
        val motionMs = requested.egg?.durationMs ?: cueEnd ?: settleAt ?:
            if (atVolume) 0L else gooseMatrixActivityMs(requested.state)
        val budget = maxOf(blend, motionMs)
        if (!continuous && offsetMs >= budget) return@LaunchedEffect

        val start = withFrameNanos { it }
        var elapsed = offsetMs
        val poseEnd = budget.toFloat() - if (settleAt == null) 0f else 1f
        while (continuous || elapsed < poseEnd) {
            if (elapsed >= blend) delay(if (atVolume) { if (policy.reduced) 44L else 28L } else { if (policy.reduced) 92L else 56L })
            elapsed = withFrameNanos { (it - start) / 1_000_000f + offsetMs }
            sceneMs.floatValue = if (continuous) elapsed else elapsed.coerceAtMost(poseEnd)
        }

        if (settleAt != null) {
            val settleMs = gooseSceneBlendMs(GooseState.Ready, requested.state)
            track.value = GooseSceneMotion(requested, settleMs, settleAt.toFloat())
            sceneMs.floatValue = 0f
            val startRest = withFrameNanos { it }
            while (sceneMs.floatValue < settleMs) {
                sceneMs.floatValue = withFrameNanos { (it - startRest) / 1_000_000f }.coerceAtMost(settleMs.toFloat())
            }
        }
    }

    val settled = atVolume && !gooseHasContinuousPose(requested.state, requested.activity) &&
        (gooseSettleMs(requested.state, requested.activity) == null || track.value.poseOffsetMs > 0f)
    val resting = !mini && !claySteady && !changingMode && !snapActive && requested.egg == null && requested.cue == null &&
        (requested.state == GooseState.Ready || requested.state == GooseState.Off || settled)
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
                        if (dimension.value == null && !projection.clayTo3dActive.value && tap != null) {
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
                .graphicsLayer { alpha = 1f - .95f * (projection.returnPortal.value?.exitGate?.open ?: 0f) }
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
                .graphicsLayer {
                    val amount = breath.floatValue
                    val placement = projection.returnPortal.value?.layer ?: dimension.value?.chatLayer(dimensionMs.floatValue)
                    translationX = placement?.offset?.x ?: 0f
                    translationY = placement?.offset?.y ?: (-0.85.dp.toPx() * amount)
                    scaleX = placement?.scale ?: 1f
                    scaleY = placement?.scale ?: (1f + 0.013f * amount)
                }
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
                        val idle = idleEvent.value?.let { sampleGooseIdle(it, idleMs.floatValue) } ?: GooseIdlePose.Rest
                        when {
                            snapActive -> {
                                projection.clear()
                                if (projection.claySnapActive.value) {
                                    val rawElapsed = snapElapsedProvider()
                                    drawSnapAssembly(grid, snapAssemblyPlan, gooseClayAssemblyTimeSec(rawElapsed))
                                } else {
                                    drawSnapAssembly(grid, snapAssemblyPlan, snapElapsedProvider())
                                }
                            }
                            projection.clayTo3dActive.value -> {
                                projection.clear()
                            }
                            mode != null && !mode.to3d -> {
                                if (mode.takeWakeFoldSource()) {
                                    drawGoose3D(
                                        state = mode.scene.state, timeSec = 0f, expandProgress = 0f, gazeX = 0f, gazeY = 0f,
                                        pokeElapsedSec = null, activeEgg = null, eggElapsedSec = 0f, accent = signal,
                                        projection = projection, grid = grid, projectOnly = true,
                                    )
                                }
                                projection.begin(mode)
                                val elapsed = dimensionMs.floatValue
                                val flight = gooseFlatFlight(false, elapsed, mode.flatFrom, mode.flatVelocity, mode.viewport != null)
                                val progress = if (mode.viewport == null) gooseFoldVolume(elapsed) else gooseChatFoldVolume(elapsed, mode.endMs)
                                drawGooseFlightTrail(grid, flight, signal)
                                if (projection.hasVolume && progress > 0f) {
                                    val count = projection.fold(progress, grid, mode.flat, flight)
                                    with(projection) { drawUnpairedDots(grid, mode.flat, 1f - progress, flight) }
                                    drawSortedSpheres(projection.pool, count, 0f, 0f, grid.cell * GooseKingFrames.SIZE / 236f, pawMemory)
                                    projection.record(count, grid)
                                } else {
                                    drawFlatGoose(grid, mode.flat, groups, flight)
                                    projection.recordFlat(flight)
                                }
                            }
                            mode?.to3d == true || volume.value || snapWasVisible.value && wantsVolume -> {
                                if (shouldSuppressFallbackCanvas(mode != null, mini, clayVideoFailed, clayFrameReady)) {
                                    projection.clear()
                                    return@onDrawBehind
                                }
                                val elapsed = if (mode == null) 0f else dimensionMs.floatValue
                                val pose = mode?.scene ?: if (snapWasVisible.value) requested else billboard.scene
                                val motionMs = sceneMs.floatValue
                                val poseMs = mode?.sceneMs ?: (motionMs + billboard.poseOffsetMs)
                                val blending = billboard.blendMs > 0L && motionMs < billboard.blendMs
                                val progress = if (blending) gooseEase(motionMs, 0f, billboard.blendMs.toFloat()) else 1f
                                val flight = mode?.takeIf { it.startMs == 0f }?.let {
                                    gooseFlatFlight(true, elapsed, it.flatFrom, it.flatVelocity, it.viewport != null)
                                }
                                if (mode != null && flight != null && elapsed <= mode.liftFlatMs) {
                                    drawGooseFlightTrail(grid, flight, signal)
                                    drawFlatGoose(grid, mode.flat, groups, flight)
                                    projection.recordFlat(flight)
                                    return@onDrawBehind
                                }
                                projection.begin(mode ?: billboard.takeIf { blending })
                                if (mode != null) kick.at(elapsed, mode.viewport != null)
                                if (flight != null) drawGooseFlightTrail(grid, flight, signal)
                                val drawGoose: DrawScope.() -> Unit = {
                                    drawGoose3D(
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
                                        sceneBlend = progress,
                                        kick = kick.takeIf { mode != null },
                                        kickMs = elapsed,
                                        flatFrame = mode?.flat,
                                        flight = flight,
                                        action = pose.cue?.action,
                                        actionMs = pose.cue?.elapsedMs() ?: 0f,
                                        activity = pose.activity,
                                        audioLevel = audioLevel,
                                        hasRecentGaze = abs(look.x) > 0.08f || abs(look.y) > 0.08f,
                                        idlePose = idle,
                                        pawMemory = pawMemory,
                                    )
                                }
                                if (mode == null) {
                                    clipRect { drawGoose() }
                                } else {
                                    drawGoose()
                                    val impact = 1f - gooseEase(elapsed, GOOSE_KICK_CONTACT_MS, 730f)
                                    if (mode.viewport == null && elapsed >= GOOSE_KICK_CONTACT_MS && impact > 0f) {
                                        drawRoundRect(
                                            Color(0xFFFFD49D).copy(alpha = impact * 0.74f),
                                            cornerRadius = CornerRadius(grid.cell * 4f),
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
                onFrameReady = { clayFrameReady = it },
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
    flight: GooseFlatFlight? = null,
    signals: Boolean = true,
) {
    for (points in groups) points.clear()
    for (i in frame.indices) {
        val code = frame[i].toInt()
        if (code != 0) groups[code].add(grid.flightPoint(i, flight))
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

private fun DrawScope.drawGooseFlightTrail(grid: GooseGrid, flight: GooseFlatFlight, accent: Color) {
    val travel = (abs(flight.x) / 10.2f).coerceIn(0f, 1f)
    if (travel < 0.12f) return
    for (i in 0..2) {
        val origin = grid.center + Offset(flight.x - 6f - i, flight.y + 2.2f + i * 2.4f) * grid.cell
        val tail = Offset(2.6f - 0.6f * i, -1.6f + 0.34f * i) * grid.cell
        drawLine(accent.copy(alpha = travel * (0.32f - i * 0.08f)), origin - tail, origin, grid.cell * 0.3f, StrokeCap.Round)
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
