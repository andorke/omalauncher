package dev.omalauncher.digitalassistant.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.system.devicecontrol.overlay.DeviceActionFormatter
import dev.omalauncher.system.devicecontrol.virtualTabColumns
import dev.omalauncher.ui.home.DeckBubbleShape
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal val DeviceSessionUiState.needsResponse: Boolean
    get() = pendingQuestion != null || pendingApproval != null || heldForChat

internal val DeviceSessionUiState.isPaused: Boolean
    get() = paused || phase == OverlayPhase.Manual

internal fun List<DeviceSessionUiState>.adjacentScreen(id: String?, previous: List<String>): DeviceSessionUiState? =
    firstOrNull { it.sessionId == id } ?: getOrNull(previous.indexOf(id).coerceAtMost(lastIndex).coerceAtLeast(0))

@Composable
internal fun LauncherDeviceControls(runtime: Runtime) {
    val host = runtime.deviceControl
    if (!host.available) return
    val hasSessions by remember(host) {
        host.sessionsState.map { it.hasActiveSession }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val inAssistant = if (hasSessions) {
        val visible by remember(runtime) {
            runtime.digitalAssistant.state.map { it.visible }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = runtime.digitalAssistant.isOverlayActive)
        visible
    } else false
    AnimatedVisibility(visible = hasSessions && !inAssistant) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(6.dp)) {
            val available = maxHeight
            val width = maxWidth - 16.dp
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!inAssistant) AssistantVirtualScreens(host, availableHeight = available, tabWidth = width)
            }
        }
    }
}

@Composable
internal fun AssistantVirtualScreens(
    host: DeviceControlHost,
    showCoils: (() -> Unit)? = null,
    availableHeight: Dp = Dp.Infinity,
    tabWidth: Dp = Dp.Infinity,
) {
    val ui by host.sessionsState.collectAsState()
    val screens = ui.virtualSessions
    ui.mainSession?.let { main ->
        key(main.sessionId) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AssistantCardFill).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SessionActions(host, main)
            }
        }
    }
    val current = screens.adjacentScreen(ui.focusedSessionId, emptyList()) ?: return
    var expanded by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if (showCoils != null) -90f else if (expanded) 180f else 0f, spring(dampingRatio = .8f), label = "screensChevron")
    val accent = Color(0xffcbbaff)
    val label = stringResource(R.string.device_control_screens)
    val waiting = screens.count { it.needsResponse }
    Column(
        Modifier.clip(DeckBubbleShape.shape(false, false, false))
            .background(AssistantCardFill)
            .then(if (showCoils == null) Modifier.animateContentSize() else Modifier),
    ) {
        Row(
            Modifier.clickable(role = Role.Button) {
                if (showCoils == null) expanded = !expanded else showCoils()
            }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showCoils != null && tabWidth >= 248.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f) {
                ScreenStack(screens, waiting > 0)
            } else ScreenCounter(screens.size, waiting > 0)
            BasicText(
                label, Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelLarge.copy(color = accent),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Canvas(Modifier.size(16.dp).graphicsLayer { rotationZ = angle }) {
                val u = size.width / 16f
                drawLine(accent, Offset(3 * u, 6 * u), Offset(8 * u, 11 * u), 2 * u, StrokeCap.Round)
                drawLine(accent, Offset(8 * u, 11 * u), Offset(13 * u, 6 * u), 2 * u, StrokeCap.Round)
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                val useIcons = screens.size > 3 && availableHeight < 360.dp && tabWidth >= 48.dp * screens.size
                if (screens.size > 1) {
                    val columns = if (useIcons) screens.size else virtualTabColumns(screens.size)
                    screens.chunked(columns).forEach { group ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (useIcons) 0.dp else 4.dp)) {
                            group.forEach { screen ->
                                key(screen.sessionId) {
                                    val index = screens.indexOf(screen) + 1
                                    val label = screen.label(index)
                                    val active = current.sessionId == screen.sessionId
                                    val fill by animateColorAsState(if (active) accent else Color.White.copy(.08f), label = "screenTab")
                                    Box(
                                        Modifier.weight(1f).clip(CircleShape).background(fill)
                                            .semantics {
                                                selected = active
                                                if (useIcons) contentDescription = label
                                            }
                                            .clickable(role = Role.Tab) { host.focusSession(screen.sessionId) }
                                            .heightIn(min = 48.dp).padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (useIcons) {
                                            AppMedallion(screen.currentPackage, index)
                                        } else {
                                            BasicText(
                                                label,
                                                style = MaterialTheme.typography.labelMedium.copy(color = if (active) Color.Black else Color.White),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val rows = when {
                    screens.size == 1 -> 0
                    useIcons || screens.size <= 3 -> 1
                    else -> 2
                }
                val reserved = 48.dp + 48.dp + (53.dp * rows) + 17.dp + if (ui.mainSession == null) 0.dp else 48.dp
                key(current.sessionId) {
                    VirtualPreview(host, current, screens.size, frameHeight = (availableHeight - reserved).coerceIn(56.dp, 132.dp))
                }
            }
        }
    }
}

@Composable
internal fun DeviceSessionUiState.label(index: Int): String =
    currentAppLabel.ifBlank { goal }.ifBlank { stringResource(R.string.device_control_screen_n, index) }

@Composable
internal fun VirtualPreview(
    host: DeviceControlHost,
    screen: DeviceSessionUiState,
    count: Int,
    onChat: (() -> Unit)? = null,
    frameHeight: Dp = 132.dp,
) {
    val id = screen.sessionId
    val inViewer by host.viewerVisible.collectAsState()
    val open = stringResource(if (screen.heldForChat && onChat != null) R.string.device_control_notif_open_chat else R.string.device_control_chip_open)
    var confirmation by remember(id, count) { mutableStateOf<Set<String>?>(null) }
    Box(
        Modifier.fillMaxWidth().height(frameHeight).clip(RoundedCornerShape(14.dp)).background(Color.Black)
            .clickable(role = Role.Button, onClickLabel = open) { if (screen.heldForChat && onChat != null) onChat() else host.openViewer(id) },
        contentAlignment = Alignment.Center,
    ) {
        if (!inViewer) PreviewFrame(host, screen)
    }
    AnimatedContent(confirmation, label = "confirmStopAll") { targets ->
        if (targets != null) {
            StopAllConfirmation(
                onCancel = { confirmation = null },
                onConfirm = {
                    if (confirmation == targets) host.stopAllSessions(targets)
                    confirmation = null
                },
            )
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SessionActions(host, screen)
                if (count > 1) {
                    val more = stringResource(R.string.device_control_stop_all)
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = more) {
                            confirmation = host.activeSessionIds()
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(20.dp)) {
                            for (i in -1..1) drawCircle(Color.White, 1.8.dp.toPx(), center.copy(x = center.x + i * 6.dp.toPx()))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewFrame(host: DeviceControlHost, screen: DeviceSessionUiState) {
    val frames = remember(host, screen.sessionId, screen.displayId) { host.framesFlow(screen.sessionId) }
    val frame by frames.collectAsStateWithLifecycle()
    val bitmap = frame
    if (bitmap != null && !bitmap.isRecycled) {
        Image(bitmap.asImageBitmap(), screen.label(1), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    } else {
        BasicText(stringResource(R.string.device_control_waiting_frame), style = MaterialTheme.typography.labelMedium.copy(color = Color.White))
    }
}

internal fun DeviceControlHost.activeSessionIds(): Set<String> =
    sessionsState.value.sessions.filter { it.active }.mapTo(mutableSetOf()) { it.sessionId }

@Composable
internal fun StopAllConfirmation(onCancel: () -> Unit, onConfirm: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        SessionTextButton(stringResource(android.R.string.cancel), Color.White, onCancel)
        SessionTextButton(stringResource(R.string.device_control_stop_all), Color(0xffffb3ac), onConfirm)
    }
}

@Composable
private fun SessionTextButton(text: String, color: Color, onClick: () -> Unit) {
    Box(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
        BasicText(text, style = MaterialTheme.typography.labelMedium.copy(color = color))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SessionActions(host: DeviceControlHost, screen: DeviceSessionUiState) {
    val step = DeviceActionFormatter.format(LocalContext.current, screen)
    val paused = screen.isPaused
    val id = screen.sessionId
    val action = stringResource(if (paused) R.string.device_control_resume else R.string.device_control_pause)
    val stop = stringResource(R.string.device_control_stop)
    BasicText(
        if (host.automaticStepLabels || screen.needsResponse || paused) step else screen.label(1),
        Modifier.weight(1f).padding(horizontal = 5.dp),
        style = MaterialTheme.typography.labelSmall.copy(color = if (screen.needsResponse) Color(0xffffce7b) else Color.White.copy(.84f)),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
    if (!screen.needsResponse) {
        val morph by animateFloatAsState(if (paused) 1f else 0f, label = "resume")
        Canvas(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = action }
            .clickable(role = Role.Button) { if (paused) host.resumeSession(id) else host.pauseSession(id) }) {
            val tint = Color(0xffcebaff)
            drawCircle(tint.copy(.14f), 18.dp.toPx())
            val unit = 6.dp.toPx()
            for (i in 0..6) {
                val u = i / 6f
                val x = center.x + unit * (u * 2f - 1f)
                val half = unit * (if (i == 0 || i == 6) 1f - morph else 0f) + unit * (1f - u) * morph
                if (half > 0f) drawLine(tint, Offset(x, center.y - half), Offset(x, center.y + half), 2.6.dp.toPx(), StrokeCap.Round)
            }
        }
    }
    Canvas(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = stop }
        .clickable(role = Role.Button) { host.stopSession(id) }) {
        val tint = Color(0xffffa79f)
        drawCircle(tint.copy(.13f), 18.dp.toPx())
        val half = 6.dp.toPx()
        drawRoundRect(tint, center - Offset(half, half), androidx.compose.ui.geometry.Size(half * 2, half * 2), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
    }
}
