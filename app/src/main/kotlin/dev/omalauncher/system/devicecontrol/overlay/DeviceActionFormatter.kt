package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.DeviceActionKind
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPhase

object DeviceActionFormatter {
    fun format(
        context: Context,
        state: DeviceSessionUiState,
    ): String {
        val approval = state.pendingApproval
        if (approval != null) {
            return context.getString(R.string.device_control_confirm_action, approval.label)
        }
        if (state.pendingQuestion != null) {
            return state.pendingQuestion.question.ifBlank { context.getString(R.string.device_control_notif_needs_reply) }
        }
        if (state.heldForChat) {
            return state.heldQuestion.trim().ifEmpty { context.getString(R.string.device_control_notif_waiting_chat) }
        }
        if (state.paused || state.phase == OverlayPhase.Manual) {
            return context.getString(R.string.device_control_paused_short)
        }
        if (state.mode == DisplayMode.Main &&
            (state.actionKind == DeviceActionKind.Starting || state.actionKind == DeviceActionKind.Opening && state.actionTarget.isBlank())
        ) {
            return context.getString(R.string.device_control_starting_main)
        }
        return formatActionOnly(
            context = context,
            kind = state.actionKind,
            target = state.actionTarget,
            screenContext = state.screenContext,
            appLabel = state.currentAppLabel,
        )
    }

    fun formatActionOnly(
        context: Context,
        kind: DeviceActionKind,
        target: String,
        screenContext: String = "",
        appLabel: String = "",
    ): String {
        val cleanTarget = target.trim()
        return when (kind) {
            DeviceActionKind.Starting -> context.getString(R.string.device_control_action_starting)
            DeviceActionKind.Opening ->
                if (cleanTarget.isNotEmpty()) {
                    context.getString(R.string.device_control_action_opening, cleanTarget)
                } else {
                    context.getString(R.string.device_control_action_starting)
                }
            DeviceActionKind.Observing -> {
                val contextLabel = screenContext.trim().ifEmpty { appLabel.trim() }
                if (contextLabel.isNotEmpty()) {
                    context.getString(R.string.device_control_action_observing_context, contextLabel)
                } else {
                    context.getString(R.string.device_control_action_observing)
                }
            }
            DeviceActionKind.Tapping ->
                if (cleanTarget.isNotEmpty()) {
                    context.getString(R.string.device_control_action_tapping, cleanTarget)
                } else {
                    context.getString(R.string.device_control_action_tapping_generic)
                }
            DeviceActionKind.Typing ->
                if (cleanTarget.isNotEmpty()) {
                    context.getString(R.string.device_control_action_typing_value, cleanTarget)
                } else {
                    context.getString(R.string.device_control_action_typing)
                }
            DeviceActionKind.Swiping ->
                when (cleanTarget.lowercase()) {
                    "down" -> context.getString(R.string.device_control_action_swiping_down)
                    "up" -> context.getString(R.string.device_control_action_swiping_up)
                    "left" -> context.getString(R.string.device_control_action_swiping_left)
                    "right" -> context.getString(R.string.device_control_action_swiping_right)
                    else -> context.getString(R.string.device_control_action_swiping)
                }
            DeviceActionKind.KeyPress ->
                when (cleanTarget.lowercase()) {
                    "back" -> context.getString(R.string.device_control_action_key_back)
                    "home" -> context.getString(R.string.device_control_action_key_home)
                    "enter" -> context.getString(R.string.device_control_action_key_enter)
                    "recents" -> context.getString(R.string.device_control_action_key_recents)
                    "hide_keyboard" -> context.getString(R.string.device_control_action_key_hide_keyboard)
                    else -> context.getString(R.string.device_control_action_key)
                }
        }
    }
}
