package dev.omalauncher.digitalassistant.ui

import android.os.SystemClock
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
import dev.omalauncher.digitalassistant.vis.VisTouchRegion
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.physics.*
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawLedWhiteNeckPetr
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingTokens
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.home.RecordingStopColors
import dev.omalauncher.ui.home.VoiceIcon
import dev.omalauncher.ui.isAnimatorScaleZero
import dev.omalauncher.voice.live.PetrCall
import kotlin.math.*

private enum class Symbol(val label: Int) {
    Sound(R.string.petr_call_route), End(R.string.petr_call_end), Mic(R.string.permissions_mic),
    Voice(R.string.petr_call_title)
}

@Composable
private fun CallButton(
    icon: Symbol,
    size: Dp = NothingTokens.MinTouch,
    active: Boolean = false,
    pocket: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalNothingSurfaceColors.current
    val scheme = MaterialTheme.colorScheme
    val reduce = LocalReduceMotion.current
    val muted = icon == Symbol.Mic && active
    val fill by animateColorAsState(
        when {
            icon == Symbol.Voice -> scheme.primary
            icon == Symbol.End -> RecordingStopColors.fill
            muted -> colors.headerPillFill
            active -> scheme.onSurface
            else -> colors.headerPillFill
        },
        MotionSpecs.colorSpec(reduce), label = "callControlFill",
    )
    val ink by animateColorAsState(
        when {
            icon == Symbol.Voice -> scheme.onPrimary
            icon == Symbol.End -> RecordingStopColors.ink
            !enabled -> scheme.onSurface.copy(alpha = .38f)
            muted -> if (scheme.surface.luminance() < .5f) Color(0xFFA3A3A3) else Color(0xFF606060)
            active -> scheme.surface
            else -> scheme.onSurface
        },
        MotionSpecs.colorSpec(reduce), label = "callControlInk",
    )
    val toggle = when (icon) {
        Symbol.Mic -> !active
        Symbol.Sound -> active
        else -> null
    }
    GooseButton(
        label = stringResource(icon.label), action = onClick, fill = fill,
        modifier = Modifier.size(maxOf(size, NothingTokens.MinTouch)).semantics {
            if (toggle != null) toggleableState = ToggleableState(toggle)
        },
        enabled = enabled, visualScale = if (icon == Symbol.Voice) .8f else if (pocket) .88f else 1f,
    ) {
        when (icon) {
            Symbol.Mic -> {
                MicGlyph(ink)
                val slash by animateFloatAsState(if (active) 1f else 0f, tween(if (reduce) 0 else 150), label = "micSlash")
                if (slash > 0f) Canvas(Modifier.size(20.dp)) {
                    val start = Offset(2.dp.toPx(), 2.dp.toPx())
                    val end = start + Offset(16.dp.toPx(), 16.dp.toPx()) * slash
                    drawLine(fill, start, end, 4.dp.toPx(), StrokeCap.Round)
                    drawLine(ink, start, end, 1.8.dp.toPx(), StrokeCap.Round)
                }
            }
            Symbol.Voice -> VoiceIcon(ink)
            else -> CallGlyph(icon, ink, active)
        }
    }
}

@Composable
private fun CallGlyph(icon: Symbol, ink: Color, active: Boolean) {
    val wave by animateFloatAsState(if (active) 1f else 0f,
        MotionSpecs.floatSpec(MotionSpecs.HeaderChipSpring, LocalReduceMotion.current), label = "speakerWave")
    val path = remember { Path() }
    Canvas(Modifier.size(if (icon == Symbol.End) 24.dp else 20.dp)) {
        val u = size.width / 24
        fun line(x: Int, y: Int, a: Int, b: Int) {
            drawLine(ink, Offset(x*u, y*u), Offset(a*u, b*u), 2.2f*u, StrokeCap.Round)
        }
        path.reset()
        when (icon) {
            Symbol.End -> {
                path.moveTo(u, 14*u)
                path.cubicTo(2*u, 6*u, 22*u, 6*u, 23*u, 14*u)
                path.lineTo(22*u, 17*u)
                path.lineTo(17*u, 15*u)
                path.lineTo(17*u, 12*u)
                path.quadraticTo(12*u, 10*u, 7*u, 12*u)
                path.lineTo(7*u, 15*u)
                path.lineTo(2*u, 17*u)
                path.close()
                drawPath(path, ink)
            }
            Symbol.Sound -> {
                path.moveTo(2*u, 9*u)
                path.lineTo(7*u, 9*u)
                path.lineTo(12*u, 4*u)
                path.lineTo(12*u, 20*u)
                path.lineTo(7*u, 15*u)
                path.lineTo(2*u, 15*u)
                path.close()
                drawPath(path, ink)
                val stroke = Stroke(2.1f*u, cap = StrokeCap.Round)
                drawArc(ink, -40f, 80f, false, Offset(7*u, 7*u), androidx.compose.ui.geometry.Size(10*u, 10*u), style = stroke)
                if (wave > 0f) {
                    val r = (7 + 2.5f * wave) * u
                    drawArc(ink, -44f, 88f, false, center - Offset(r, r), androidx.compose.ui.geometry.Size(2*r, 2*r),
                        alpha = wave.coerceIn(0f, 1f), style = stroke)
                }
            }
            else -> Unit
        }
    }
}

@Composable
internal fun activeDeckCall(): PetrCall? =
    OmalauncherVoiceInteractionService.ready.collectAsState().value?.activeCall?.takeUnless { it.closed }

@Composable
internal fun DeckCallButton(runtime: dev.omalauncher.Runtime, settings: (@Composable () -> Unit)? = null) {
    val service = OmalauncherVoiceInteractionService.ready.collectAsState().value
    val session = service?.callSession
    val call = service?.activeCall
    if (session != null && call != null && !call.closed && runtime.deviceControl.sessionsState.collectAsState().value.assistantScreens.isNotEmpty()) {
        CallScreens(runtime) { session.showCallScreens(call) }
    } else if (settings != null) {
        settings()
    } else if (call == null && service != null && runtime.digitalAssistant.state.collectAsState().value.prefs.voiceCall) {
        if (runtime.liveStore.configured.collectAsState().value) CallButton(Symbol.Voice) { service.showCall() }
    }
}

@Composable
private fun CallScreens(runtime: dev.omalauncher.Runtime, action: () -> Unit) {
    val sessions by runtime.deviceControl.sessionsState.collectAsState()
    val screens = sessions.assistantScreens
    if (screens.isEmpty()) return
    GooseButton(screensTitle(screens), action, modifier = Modifier.size(48.dp).semantics {
        stateDescription = screens.size.toString()
    }) {
        ScreenBadge(screens, screens.any { it.needsResponse })
    }
}

@Composable
private fun CallStatus(call: PetrCall, clock: Boolean = false, modifier: Modifier = Modifier) {
    val reduced = LocalReduceMotion.current
    val scheme = MaterialTheme.colorScheme
    AnimatedContent(
        targetState = call.status,
        modifier = modifier,
        transitionSpec = {
            val duration = if (reduced) 0 else 210
            (fadeIn(tween(duration)) + slideInVertically(tween(duration)) { it / 4 } togetherWith
                fadeOut(tween(duration / 2)) + slideOutVertically(tween(duration)) { -it / 4 })
                .using(SizeTransform(clip = false) { _, _ -> tween(duration) })
        },
        contentAlignment = Alignment.Center,
        label = "petrStatus",
    ) { text ->
        if (text != 0 || clock) {
            val label = if (text == 0) call.duration else stringResource(text)
            Text(
                label,
                modifier = Modifier.padding(vertical = if (clock) 1.dp else 5.dp).semantics {
                    if (text != 0) liveRegion = LiveRegionMode.Polite
                },
                color = if (text == 0) scheme.onSurfaceVariant else scheme.onSurface,
                style = if (text == 0) MonoCode else Mono, fontSize = TextSize.Body, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val PocketGap = 2.dp
private val PocketRow = NothingTokens.MinTouch * 4 + PocketGap * 3

internal fun callPocketContentWidth(maxWidth: Dp, expanded: Boolean): Dp =
    if (expanded) maxWidth else minOf(maxWidth, PocketRow + PocketGap)

@Composable
internal fun CallPanel(
    call: PetrCall,
    runtime: dev.omalauncher.Runtime,
    pocket: Boolean,
    haptics: Boolean,
    screens: () -> Unit,
    wave: BeakWave? = null,
) {
    BoxWithConstraints {
        val gap = if (pocket || maxWidth < 230.dp) PocketGap else 12.dp
        val required = if (pocket) PocketRow else CallCapsuleWidth + NothingTokens.MinTouch + gap
        val keyboard = call.miniDeck && call.originTab != null && call.originTab === runtime.agentHub.activeTab
        val hasScreens = runtime.deviceControl.sessionsState.collectAsState().value.assistantScreens.isNotEmpty()
        val secondSlot = keyboard && hasScreens
        val separateBadge = maxWidth < required + if (secondSlot) NothingTokens.MinTouch + gap else 0.dp
        val inset = if (separateBadge || maxWidth < 220.dp || secondSlot) 0.dp else NothingTokens.MinTouch + gap
        val controlHeight = if (separateBadge && (keyboard || hasScreens)) 100.dp else 52.dp
        val statusHeight by key(call.miniDeck) {
            androidx.compose.animation.core.animateDpAsState(
                if (call.miniDeck && call.status == 0) 0.dp else if (pocket) 38.dp else 46.dp,
                tween(if (LocalReduceMotion.current) 0 else 175), label = "petrStatusHeight",
            )
        }
        val statusFits = maxHeight >= controlHeight + statusHeight
        val waveHeight = (maxHeight - controlHeight - statusHeight).coerceIn(0.dp, 54.dp)
        val roomForWave = pocket && wave != null && maxHeight >= controlHeight + 46.dp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (roomForWave) Spacer(Modifier.height(waveHeight))
            val direction = if (pocket && call.left) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Column(modifier = wave?.lane ?: Modifier, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (statusFits && statusHeight > 0.dp) {
                        Box(Modifier.padding(start = inset).height(statusHeight), contentAlignment = Alignment.TopCenter) {
                            CallStatus(call)
                        }
                    }
                    if (separateBadge && (keyboard || hasScreens)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            if (keyboard) AssistantKeyboardButton({ call.typeInDeck(!call.typing) }, Modifier.size(NothingTokens.MinTouch))
                            if (hasScreens) CallScreens(runtime, screens)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                        if (!separateBadge && secondSlot) CallScreens(runtime, screens)
                        if (!separateBadge) Box(Modifier.size(NothingTokens.MinTouch)) {
                            if (keyboard) AssistantKeyboardButton({ call.typeInDeck(!call.typing) }, Modifier.size(NothingTokens.MinTouch))
                            else CallScreens(runtime, screens)
                        }
                        if (pocket) CallControls(call, pocket = true, haptics = haptics)
                        else CallCapsule(call, haptics)
                    }
                }
            }
        }
    }
}

internal val CallCapsuleWidth = NothingTokens.MinTouch * 3 + 8.dp

@Composable
internal fun CallCapsule(call: PetrCall, haptics: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(LocalNothingSurfaceColors.current.promptBarFill, RoundedCornerShape(NothingTokens.ComposerRadius))
            .padding(2.dp),
    ) {
        CallControls(call, pocket = true, haptics = haptics, capsule = true)
    }
}

@Composable
private fun CallControls(
    call: PetrCall, pocket: Boolean = false, full: Boolean = false, haptics: Boolean, capsule: Boolean = false,
) {
    val view = LocalView.current
    val button = if (pocket) NothingTokens.MinTouch else if (full) 56.dp else 50.dp
    val end = if (pocket) NothingTokens.MinTouch else if (full) 64.dp else 56.dp
    val gap = if (pocket) PocketGap else if (full) 16.dp else 8.dp
    fun feedback() {
        if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            if (capsule) CallButton(Symbol.Mic, button, call.muted, pocket) { feedback(); call.mute() }
            CallButton(Symbol.Sound, button, call.speaker, pocket, call.ready) { feedback(); call.route() }
            CallButton(Symbol.End, end, pocket = pocket) { feedback(); call.hangUp() }
            if (!capsule) CallButton(Symbol.Mic, button, call.muted, pocket) { feedback(); call.mute() }
        }
    }
}

@Composable
internal fun PetrCallScreen(
    call: PetrCall, haptics: Boolean, touch: VisTouchRegion?, runtime: dev.omalauncher.Runtime, physics: GooseStagePhysics,
    onMinimize: () -> Unit = call::minimize,
) {
    val wave = physics.beakWave
    val density = LocalDensity.current
    val view = LocalView.current
    val colors = LocalNothingSurfaceColors.current
    val scratch = remember { LedDotScratch() }
    val face = physics.face
    LaunchedEffect(call) { physics.resetCallPose() }
    val accessibility = view.context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    val reduce = LocalReduceMotion.current || isAnimatorScaleZero(view.context) || accessibility?.isTouchExplorationEnabled == true
    val direction = if (call.left) 1f else -1f
    var trick by remember(call) { mutableStateOf<CallTrick?>(null) }
    var start by remember(call) { mutableFloatStateOf(0f) }
    var time by remember { mutableFloatStateOf(0f) }
    val request = call.pending
    val label = stringResource(if (request == null) R.string.petr_call_flip else R.string.petr_call_question)
    LaunchedEffect(call, reduce, request) {
        if (reduce || request != null) trick = null
        var previous = 0L
        while (true) withFrameMillis { now ->
            face.step(call.emotion, if (previous == 0L) 0f else (now-previous).coerceIn(0, 60) / 1000f,
                allowIdle = false, reduced = reduce, flying = false, landing = 1f, attentive = call.hearing, level = wave.callLevel, live = call)
            wave.stepCall(now, call, expanded = true, reduced = reduce)
            previous = now
            time = if (reduce) 0f else (SystemClock.elapsedRealtime()-call.started)/1000f
            if (time - start >= (trick?.seconds ?: Float.POSITIVE_INFINITY)) trick = null
        }
    }
    val safe = WindowInsets.safeDrawing.union(WindowInsets.statusBarsIgnoringVisibility)
        .union(WindowInsets.navigationBarsIgnoringVisibility).union(WindowInsets.displayCutout)
    val system = ViewCompat.getRootWindowInsets(view)?.getInsetsIgnoringVisibility(
        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
    val reveal = remember(call, reduce) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(reveal) { if (!reduce) reveal.animateTo(1f, tween(245)) }
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer {
        alpha = reveal.value
        scaleX = .985f + .015f * reveal.value
        scaleY = scaleX
    }.background(colors.backdrop)) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val d = density.density
        val status = maxOf(safe.getTop(density), system?.top ?: 0, (if (h > w) 34*d else 0f).toInt())
        val top = with(density) { status.toDp() }
        val bottom = with(density) { max(safe.getBottom(density), system?.bottom ?: 0).toDp() }
        val short = maxHeight-top-bottom < 420.dp
        val controls = bottom + if (short) 8.dp else 38.dp
        val source = remember(call, w, h, status, controls, reduce) {
            if (reduce) null else CallFold(call.token, androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat()),
                status.toFloat(), with(density) { controls.toPx() }, short)
        }
        LaunchedEffect(w, h) { touch?.expandFullScreen(w, h, false) }
        val deckLabel = stringResource(R.string.deck_expand)
        Canvas(Modifier.fillMaxSize().semantics {
            contentDescription = label
            if (touch != null) customActions = listOf(CustomAccessibilityAction(deckLabel) {
                call.toggleMiniDeck()
                true
            })
        }
            .pointerInput(call, d) {
                var dy = 0f
                detectDragGestures(onDragStart = { dy = 0f }, onDragEnd = { if (dy > 40*d) onMinimize() }) { change, delta ->
                    change.consume()
                    dy += delta.y
                }
            }.combinedClickable(interactionSource = null, indication = null, onDoubleClick = if (touch != null) call::toggleMiniDeck else null) {
                if (trick == null && !call.closed && request == null) {
                    if (haptics) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (!reduce) {
                        start = time
                        trick = CallTrick.entries[call.trickIndex]
                        call.trickIndex = (call.trickIndex + 1) % CallTrick.entries.size
                    }
                    call.left = !call.left
                }
            }) {
            val effect = trick?.takeIf { !reduce && request == null }
            val phase = if (effect == null) 1f else ((time - start) / effect.seconds).coerceIn(0f, 1f)
            val pose = effect?.pose(phase)
            val flip = direction * (pose?.side ?: 1f)
            val dir = if (phase < .5f) -direction else direction
            val space = (size.height - status - controls.toPx() - 64.dp.toPx()).coerceAtLeast(1f)
            val cell = minOf(8.15f * d, size.width / 42, space / 74f)
            val headMotion = if (reduce) 0f else if (effect == null) 1f else (1f - min(phase, 1f - phase) * 7f).coerceAtLeast(0f)
            val hx = size.width * .5f + face.neck.headDx * cell * dir * headMotion
            val hy = status + space * .45f + face.neck.headDy * cell * headMotion
            val x = size.width * .5f - flip * (size.width * .5f + 15 * cell)
            val y = hy + (pose?.drop ?: 16f) * cell
            val root = PerimeterSample(x, y, dir, 0f, 0f, -dir, if (dir < 0) PerimeterWall.Right else PerimeterWall.Left)
            if (source != null) {
                source.root = root
                source.x = hx
                source.y = hy
                source.cell = cell
                source.pose = pose?.neck ?: NeckPose.Rest
                source.time = time
                physics.fullFrame = source
            }
            drawLedWhiteNeckPetr(
                root, hx, hy, cell, dir, time, call.emotion, face, colors, true, false,
                wave.callLevel, wave.callLevel, 0f, (pose?.neck?.pitch ?: 0f) * .6f,
                dir*.4f, -.15f, cell*sin(time*2f), 0f, scratch,
                neckPose = pose?.neck ?: NeckPose.Rest, anchorHead = true, wave = wave,
                flight = pose?.let { CameraJump(x, y, cell, if (it.backwards) direction else -direction, phase, 1f, it) },
                workingPulse = call.working && !reduce && request == null,
                holdingPulse = request != null || reduce && call.working,
            )
        }
        FullCallChrome(call, runtime, haptics, short, top, controls, allowScreens = touch != null)
    }
}

@Composable
internal fun FullCallChrome(
    call: PetrCall, runtime: dev.omalauncher.Runtime, haptics: Boolean, short: Boolean,
    top: Dp, controls: Dp, modifier: Modifier = Modifier, allowScreens: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val horizontal = WindowInsets.safeDrawing.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
    Box(modifier.fillMaxSize()) {
        if (allowScreens) Box(Modifier.align(Alignment.TopStart).windowInsetsPadding(horizontal)
            .padding(top = top + 8.dp, start = 12.dp)) { CallScreens(runtime, call::showScreens) }
        Column(Modifier.align(Alignment.TopCenter).windowInsetsPadding(horizontal)
            .padding(top = top + if (short) 4.dp else 14.dp).padding(horizontal = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.petr_call_title), color = scheme.onSurface, style = Mono,
                fontSize = TextSize.Title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            CallStatus(call, clock = true)
        }
        Box(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(horizontal).padding(bottom = controls)) {
            CallControls(call, full = !short, haptics = haptics)
        }
    }
}
