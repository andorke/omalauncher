package dev.omalauncher.digitalassistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.physics.PerimeterSample
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawLedWhiteNeckPetr
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun LauncherScreenGoose(runtime: Runtime) {
    val host = runtime.deviceControl
    if (!host.available) return
    val hasScreens by remember(host) {
        host.sessionsState.map { it.virtualSessions.isNotEmpty() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    if (!hasScreens) return

    val controller = runtime.digitalAssistant
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    var useLocal by remember(controller) { mutableStateOf(false) }
    LaunchedEffect(controller, lifecycle) {
        controller.state.first { !it.visible }
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        if (!controller.isOverlayActive && context.voiceUnlocked() && host.sessionsState.value.virtualSessions.isNotEmpty() &&
            OmalauncherVoiceInteractionService.current()?.requestLauncherScreens() == true
        ) {
            withTimeoutOrNull(1200L) { controller.state.first { it.visible } }
        }
        useLocal = true
    }
    if (useLocal) {
        val state by controller.state.collectAsStateWithLifecycle()
        if (!state.visible) LocalScreenGoose(host, state.lastSideEdge == DockEdge.Right, state.dockYFraction)
    }
}

@Composable
private fun LocalScreenGoose(host: DeviceControlHost, right: Boolean, fraction: Float) {
    val ui by host.sessionsState.collectAsStateWithLifecycle()
    val screens = ui.virtualSessions
    if (screens.isEmpty()) return
    val reduced = LocalReduceMotion.current
    val direction = if (right) 1 else -1
    val edge = if (right) AbsoluteAlignment.Right else AbsoluteAlignment.Left
    val top = if (right) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft
    var expanded by remember { mutableStateOf(false) }
    BackHandler(expanded) { expanded = false }
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        val space = maxHeight
        val width = minOf(maxWidth, 360.dp)
        if (expanded) {
            Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { expanded = false })
        }
        val panelHeight = if (expanded) 360.dp else 122.dp
        val y by animateDpAsState(
            (space * fraction - 45.dp).coerceIn(0.dp, (space - panelHeight).coerceAtLeast(0.dp)),
            tween(if (reduced) 0 else 240), label = "petrPosition",
        )
        Column(
            Modifier.align(top).padding(top = y).widthIn(max = width).verticalScroll(rememberScrollState()),
            horizontalAlignment = edge,
        ) {
            val label = stringResource(R.string.device_control_screens)
            val shape = if (right) AbsoluteRoundedCornerShape(38.dp, 0.dp, 0.dp, 38.dp)
                else AbsoluteRoundedCornerShape(0.dp, 38.dp, 38.dp, 0.dp)
            Box(
                Modifier.size(88.dp, 122.dp).clip(shape).background(Color.Black)
                    .semantics { contentDescription = label }.clickable(role = Role.Button) { expanded = !expanded },
                contentAlignment = Alignment.BottomCenter,
            ) {
                LauncherGooseHead(right, reduced, Modifier.align(top).size(88.dp, 80.dp))
                Box(Modifier.padding(bottom = 10.dp)) {
                    ScreenCounter(screens.size, screens.any { it.needsResponse }, animated = !reduced)
                }
            }
            AnimatedVisibility(
                expanded,
                enter = slideInHorizontally(tween(if (reduced) 0 else 240)) { direction * it },
                exit = slideOutHorizontally(tween(if (reduced) 0 else 180)) { direction * it },
            ) {
                Box(Modifier.clip(shape).background(Color.Black).padding(top = 8.dp)) {
                    VirtualScreenTabs(host, ui.focusedSessionId, screens, space - y - 130.dp, width - 16.dp)
                }
            }
        }
    }
}

@Composable
private fun LauncherGooseHead(right: Boolean, reduced: Boolean, modifier: Modifier) {
    val scratch = remember { LedDotScratch() }
    val face = remember { PetrExpression() }
    val phase = if (reduced) null else rememberInfiniteTransition(label = "petr").animateFloat(
        0f, 2f * PI.toFloat(), infiniteRepeatable(tween(4200, easing = LinearEasing)), label = "petrBreath",
    )
    Canvas(modifier) {
        val dir = if (right) -1f else 1f
        val t = phase?.value ?: 0f
        val root = PerimeterSample(
            if (right) size.width + 5.dp.toPx() else -5.dp.toPx(), 67.dp.toPx(), dir, 0f, 0f, -dir,
            if (right) PerimeterWall.Right else PerimeterWall.Left,
        )
        drawLedWhiteNeckPetr(
            root, center.x, center.y + sin(t) * 2.dp.toPx(), 3.65.dp.toPx(), dir, t, GooseEmotion.Work, face,
            Color(0xffcbbaff), inBlackBg = true, compact = true, voiceLevel = 0f, beakOpenAmount = 0f,
            crownYOffsetPx = 0f, crownRotRad = 0f, gazeX = dir, gazeY = .4f, midLagX = 0f, midLagY = 0f, scratch = scratch,
        )
    }
}
