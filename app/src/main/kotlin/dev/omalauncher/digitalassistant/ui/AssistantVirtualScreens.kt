package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.system.devicecontrol.overlay.DeviceActionFormatter
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.home.DeckBubbleShape

internal val DeviceSessionUiState.needsResponse: Boolean
    get() = pendingQuestion != null || pendingApproval != null || heldForChat

internal val DeviceSessionUiState.isPaused: Boolean
    get() = paused || phase == OverlayPhase.Manual

internal fun List<DeviceSessionUiState>.adjacentScreen(id: String?, previous: List<String>): DeviceSessionUiState? =
    firstOrNull { it.sessionId == id } ?: getOrNull(previous.indexOf(id).coerceAtMost(lastIndex).coerceAtLeast(0))

@Composable
internal fun ScreenAccessActions(runtime: Runtime) {
    val host = runtime.deviceControl
    if (!host.available) return
    val sessions by host.sessionsState.collectAsStateWithLifecycle()
    if (!sessions.hasActiveSession) return
    val drawn by runtime.digitalAssistant.windowDrawn.collectAsStateWithLifecycle()
    if (drawn) return
    val ids = sessions.assistantScreens.mapTo(mutableSetOf()) { it.sessionId }
    var confirm by remember(ids) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    if (confirm) {
        StopAllConfirmation({ confirm = false }) {
            if (host.activeSessionIds() == ids) host.stopAllSessions(ids)
            confirm = false
        }
    } else {
        sessions.mainSession?.let { main ->
            key(main.sessionId) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(LocalNothingSurfaceColors.current.cardFill).padding(8.dp)) {
                    BasicText(stringResource(R.string.device_control_main_screen), style = MaterialTheme.typography.titleSmall.copy(color = MaterialTheme.colorScheme.onSurface))
                    PhoneControls(host, main)
                }
            }
        }
        SessionTextButton(stringResource(R.string.digital_assistant_open_role_settings), scheme.primary) {
            runtime.openSettings(dev.omalauncher.ui.settings.SettingsPage.DigitalAssistant)
        }
        if (sessions.virtualSessions.isNotEmpty()) {
            SessionTextButton(stringResource(R.string.device_control_stop_all), scheme.error) { confirm = true }
        }
    }
}

@Composable
internal fun screensTitle(screens: List<DeviceSessionUiState>): String = stringResource(
    when {
        screens.firstOrNull()?.mode != DisplayMode.Main -> R.string.device_control_screens
        screens.size == 1 -> R.string.device_control_main_screen
        else -> R.string.device_control_all_screens
    },
)

@Composable
internal fun AssistantScreensButton(
    host: DeviceControlHost,
    showCoils: () -> Unit,
    tabWidth: Dp = Dp.Infinity,
) {
    val ui by host.sessionsState.collectAsState()
    val screens = ui.assistantScreens
    if (screens.isEmpty()) return
    val accent = LocalNothingSurfaceColors.current.signal
    val waiting = screens.any { it.needsResponse }
    Row(
        Modifier.clip(DeckBubbleShape.shape(false, false, false)).background(LocalNothingSurfaceColors.current.cardFill)
            .clickable(role = Role.Button, onClick = showCoils)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (screens.size > 1 && tabWidth >= 248.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f) {
            ScreenStack(screens, waiting)
        } else ScreenBadge(screens, waiting)
        BasicText(
            screensTitle(screens), Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelLarge.copy(color = accent),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Canvas(Modifier.size(16.dp)) {
            val u = size.width / 16f
            drawLine(accent, Offset(6 * u, 3 * u), Offset(11 * u, 8 * u), 2 * u, StrokeCap.Round)
            drawLine(accent, Offset(11 * u, 8 * u), Offset(6 * u, 13 * u), 2 * u, StrokeCap.Round)
        }
    }
}

@Composable
internal fun PhoneControls(host: DeviceControlHost, screen: DeviceSessionUiState) {
    if (screen.currentAppLabel.isNotBlank()) {
        BasicText(screen.currentAppLabel, style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface))
    }
    BasicText(
        DeviceActionFormatter.format(LocalContext.current, screen),
        style = MaterialTheme.typography.bodySmall.copy(color = if (screen.needsResponse) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant),
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        SessionActions(host, screen)
    }
}

@Composable
internal fun DeviceSessionUiState.label(index: Int): String =
    if (mode == DisplayMode.Main) stringResource(R.string.device_control_main_screen)
    else currentAppLabel.ifBlank { goal }.ifBlank { stringResource(R.string.device_control_screen_n, index) }

@Composable
internal fun VirtualPreview(
    host: DeviceControlHost,
    screen: DeviceSessionUiState,
    count: Int,
    frameHeight: Dp = 132.dp,
) {
    val id = screen.sessionId
    val inViewer by host.viewerVisible.collectAsState()
    val open = stringResource(R.string.device_control_chip_open)
    var confirmation by remember(id, count) { mutableStateOf<Set<String>?>(null) }
    Box(
        Modifier.fillMaxWidth().height(frameHeight).clip(RoundedCornerShape(14.dp)).background(LocalNothingSurfaceColors.current.deckFill)
            .clickable(enabled = !inViewer, role = Role.Button, onClickLabel = open) {
                if (!host.viewerVisible.value && host.sessionsState.value.actionTarget(id)?.mode == DisplayMode.Virtual) {
                    host.openViewer(id)
                }
            },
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
                        val ink = MaterialTheme.colorScheme.onSurface
                        Canvas(Modifier.size(20.dp)) {
                            for (i in -1..1) drawCircle(ink, 1.8.dp.toPx(), center.copy(x = center.x + i * 6.dp.toPx()))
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
        BasicText(stringResource(R.string.device_control_waiting_frame), style = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface))
    }
}

internal fun DeviceControlHost.activeSessionIds(): Set<String> =
    sessionsState.value.assistantScreens.mapTo(mutableSetOf()) { it.sessionId }

@Composable
internal fun StopAllConfirmation(onCancel: () -> Unit, onConfirm: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        SessionTextButton(stringResource(android.R.string.cancel), MaterialTheme.colorScheme.onSurface, onCancel)
        SessionTextButton(stringResource(R.string.device_control_stop_all), MaterialTheme.colorScheme.error, onConfirm)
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
    val scheme = MaterialTheme.colorScheme
    val paused = screen.isPaused
    val id = screen.sessionId
    val action = stringResource(if (paused) R.string.device_control_resume else R.string.device_control_pause)
    val stop = stringResource(R.string.device_control_stop)
    if (screen.mode == DisplayMode.Virtual) {
        val step = DeviceActionFormatter.format(LocalContext.current, screen)
        BasicText(
            if (host.automaticStepLabels || screen.needsResponse || paused) step else screen.label(1),
            Modifier.weight(1f).padding(horizontal = 5.dp),
            style = MaterialTheme.typography.labelSmall.copy(color = if (screen.needsResponse) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (!screen.needsResponse) {
        val morph by animateFloatAsState(if (paused) 1f else 0f, tween(if (LocalReduceMotion.current) 0 else 160), label = "resume")
        Canvas(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = action }
            .clickable(role = Role.Button) {
                val current = host.sessionsState.value.actionTarget(id) ?: return@clickable
                if (!current.needsResponse && current.isPaused == paused) {
                    if (paused) host.resumeSession(id) else host.pauseSession(id)
                }
            }) {
            val tint = scheme.primary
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
        .clickable(role = Role.Button) {
            if (host.sessionsState.value.actionTarget(id) != null) host.stopSession(id)
        }) {
        val tint = scheme.error
        drawCircle(tint.copy(.13f), 18.dp.toPx())
        val half = 6.dp.toPx()
        drawRoundRect(tint, center - Offset(half, half), androidx.compose.ui.geometry.Size(half * 2, half * 2), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
    }
}
