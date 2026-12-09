package dev.omalauncher.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.DeviceActionKind
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase

@Composable
fun VirtualScreenLiveChip(
    deviceControl: DeviceControlHost?,
    modifier: Modifier = Modifier,
) {
    if (deviceControl == null || !deviceControl.available) return
    val uiState by deviceControl.state.collectAsState()
    val visible =
        uiState.active &&
            uiState.mode == DisplayMode.Virtual &&
            uiState.phase != OverlayPhase.Idle &&
            uiState.phase != OverlayPhase.Exit

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier,
    ) {
        val needsAttention = uiState.pendingApproval != null || uiState.pendingQuestion != null || uiState.heldForChat
        val nothing = LauncherStyle.isNothing
        val scheme = MaterialTheme.colorScheme
        val dotColor =
            when {
                needsAttention -> Color(0xFFF59E0B)
                uiState.paused || uiState.phase == OverlayPhase.Manual -> Palette.green
                else -> if (nothing) scheme.primary else Palette.accent
            }
        val bg =
            when {
                needsAttention -> Color(0x2EF59E0B)
                nothing -> scheme.surfaceContainerHigh
                else -> Palette.surface
            }
        val stroke =
            when {
                needsAttention -> Color(0xB3F59E0B)
                nothing -> scheme.primary.copy(alpha = 0.5f)
                else -> Palette.accent.copy(alpha = 0.6f)
            }
        val primaryText = if (nothing) scheme.onSurface else Palette.foreground
        val actionText =
            when {
                needsAttention -> Color(0xFFFBBF24)
                nothing -> scheme.primary
                else -> Palette.accent
            }
        val actionDetail =
            when (uiState.actionKind) {
                DeviceActionKind.Starting -> ""
                DeviceActionKind.Opening ->
                    if (uiState.actionTarget.isNotBlank()) {
                        stringResource(R.string.device_control_action_opening, uiState.actionTarget)
                    } else {
                        ""
                    }
                DeviceActionKind.Observing -> stringResource(R.string.device_control_action_observing)
                DeviceActionKind.Tapping ->
                    if (uiState.actionTarget.isNotBlank()) {
                        stringResource(R.string.device_control_action_tapping, uiState.actionTarget)
                    } else {
                        stringResource(R.string.device_control_action_tapping_generic)
                    }
                DeviceActionKind.Typing -> stringResource(R.string.device_control_action_typing)
                DeviceActionKind.Swiping -> stringResource(R.string.device_control_action_swiping)
                DeviceActionKind.KeyPress -> stringResource(R.string.device_control_action_key)
            }
        val statusLabel =
            when {
                uiState.pendingApproval != null -> stringResource(R.string.device_control_notif_needs_confirmation)
                uiState.pendingQuestion != null -> stringResource(R.string.device_control_notif_needs_reply)
                uiState.heldForChat -> uiState.heldQuestion.ifBlank { stringResource(R.string.device_control_notif_waiting_chat) }
                uiState.step > 0 && actionDetail.isNotEmpty() ->
                    stringResource(
                        R.string.device_control_confirm_action_in_app,
                        stringResource(R.string.device_control_step_n, uiState.step),
                        actionDetail,
                    )
                uiState.step > 0 -> stringResource(R.string.device_control_chip_active, uiState.step)
                actionDetail.isNotEmpty() -> actionDetail
                else -> stringResource(R.string.device_control_notif_title_idle)
            }

        Row(
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(bg)
                    .border(1.dp, stroke, CircleShape)
                    .clickable { deviceControl.openViewer() }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
            )
            BasicText(
                text = statusLabel,
                modifier = Modifier.weight(1f),
                style = Mono.copy(color = primaryText, fontSize = TextSize.Small, fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                text = "${stringResource(R.string.device_control_chip_open)} ↗",
                style = Mono.copy(color = actionText, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
    }
}
