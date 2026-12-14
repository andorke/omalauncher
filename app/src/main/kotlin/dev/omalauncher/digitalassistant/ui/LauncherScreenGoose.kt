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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.physics.PerimeterSample
import dev.omalauncher.digitalassistant.physics.PerimeterWall
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.ui.GooseFacePainter.drawLedWhiteNeckPetr
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.ui.LocalReduceMotion
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun LauncherScreenGoose(runtime: Runtime) {
    val host = runtime.deviceControl
    if (!host.available) return
    val hasScreens by remember(host) {
        host.sessionsState.map { it.virtualSessions.isNotEmpty() }.distinctUntilChanged()
    }.collectAsState(initial = false)
    if (!hasScreens) return

    val controller = runtime.digitalAssistant
    val drawn by controller.windowDrawn.collectAsState()
    val viewing by host.viewerVisible.collectAsState()
    if (drawn || viewing) return
    LifecycleStartEffect(controller) {
        controller.launcherShowingScreens.value = true
        onStopOrDispose { controller.launcherShowingScreens.value = false }
    }
    val state by controller.state.collectAsStateWithLifecycle()
    val right = state.lastSideEdge == DockEdge.Right
    val top = if (right) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft
    val reduced = LocalReduceMotion.current
    var expanded by remember { mutableStateOf(false) }
    BackHandler(expanded) { expanded = false }
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(1f).systemBarsPadding().imePadding()) {
        val space = maxHeight
        if (expanded) {
            Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { expanded = false })
        }
        val panelHeight = if (expanded) 360.dp else 122.dp
        val y by animateDpAsState(
            (space * state.dockYFraction - 45.dp).coerceIn(0.dp, (space - panelHeight).coerceAtLeast(0.dp)),
            tween(if (reduced) 0 else 240), label = "petrPosition",
        )
        ScreenGoosePanel(host, right, expanded, { expanded = !expanded }, minOf(360.dp, maxWidth),
            space - y, Modifier.align(top).padding(top = y))
    }
}

@Composable
internal fun ScreenGoosePanel(
    host: DeviceControlHost,
    right: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val ui by host.sessionsState.collectAsStateWithLifecycle()
    val screens = ui.virtualSessions
    if (screens.isEmpty()) return
    val reduced = LocalReduceMotion.current
    val direction = if (right) 1 else -1
    val edge = if (right) AbsoluteAlignment.Right else AbsoluteAlignment.Left
    val top = if (right) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft
    Column(
        modifier.widthIn(max = width).verticalScroll(rememberScrollState()),
        horizontalAlignment = edge,
    ) {
        val label = stringResource(R.string.device_control_screens)
        val shape = if (right) AbsoluteRoundedCornerShape(38.dp, 0.dp, 0.dp, 38.dp)
            else AbsoluteRoundedCornerShape(0.dp, 38.dp, 38.dp, 0.dp)
        Box(
            Modifier.size(88.dp, 122.dp).clip(shape).background(Color.Black)
                .semantics { contentDescription = label }.clickable(role = Role.Button, onClick = onToggle),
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
                VirtualScreenTabs(host, ui.focusedSessionId, screens, (height - 130.dp).coerceAtLeast(120.dp), width - 16.dp)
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
