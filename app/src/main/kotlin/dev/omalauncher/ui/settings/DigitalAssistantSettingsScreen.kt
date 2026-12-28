package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.vis.AssistantRoleHelper
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card

@Composable
internal fun HomeVoiceSettings(runtime: Runtime, onDismiss: () -> Unit) {
    OverlayPanel(stringResource(R.string.edge_home_voice), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            EdgeSettings(runtime.speaker)
        }
    }
}

@Composable
fun DigitalAssistantSettingsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val state by runtime.digitalAssistant.state.collectAsState()
    val prefs = state.prefs
    val hasKey by runtime.liveStore.configured.collectAsState()
    var roleHeld by remember { mutableStateOf(AssistantRoleHelper.isDefaultAssistant(context)) }

    LifecycleResumeEffect(Unit) {
        roleHeld = AssistantRoleHelper.isDefaultAssistant(context)
        onPauseOrDispose {}
    }

    OverlayPanel(stringResource(R.string.digital_assistant_title), onDismiss, contentWidth = ReadingWidth) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EdgeSettings(runtime.speaker, dev.omalauncher.voice.VoiceSource.Assistant)
            SectionLabel(stringResource(R.string.digital_assistant_role_section))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .card()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText(
                    text = stringResource(
                        if (roleHeld) R.string.digital_assistant_role_active else R.string.digital_assistant_role_inactive,
                    ),
                    style = Mono.copy(
                        fontSize = TextSize.Body,
                        color = if (roleHeld) Palette.accent else Palette.foreground,
                    ),
                )
                BracketAction(stringResource(R.string.digital_assistant_open_role_settings), Palette.accent) {
                    AssistantRoleHelper.openAssistantSettings(context)
                }
            }

            SectionLabel(stringResource(R.string.digital_assistant_behavior_section))
            AssistantToggleRow(
                title = stringResource(R.string.petr_call_mode),
                description = stringResource(R.string.petr_call_details),
                enabled = prefs.usesVoiceCall(hasKey),
                available = hasKey,
                onToggle = {
                    runtime.digitalAssistant.updatePrefs { it.copy(voiceCall = !it.voiceCall) }
                    if (prefs.voiceCall) dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService.current()?.openLocalDeck()
                },
            )
            PetrCallSettings(runtime, hasKey)
            AssistantToggleRow(
                title = stringResource(R.string.digital_assistant_always_on),
                description = stringResource(R.string.digital_assistant_always_on_desc),
                enabled = prefs.alwaysOn,
                onToggle = { runtime.digitalAssistant.updatePrefs { it.copy(alwaysOn = !it.alwaysOn) } },
            )
            AssistantToggleRow(
                title = stringResource(R.string.digital_assistant_screen_context),
                description = stringResource(R.string.digital_assistant_screen_context_desc),
                enabled = prefs.attachScreenContext,
                onToggle = { runtime.digitalAssistant.updatePrefs { it.copy(attachScreenContext = !it.attachScreenContext) } },
            )
            AssistantToggleRow(
                title = stringResource(R.string.digital_assistant_activation_ripple),
                description = stringResource(R.string.digital_assistant_activation_ripple_desc),
                enabled = prefs.activationRipple,
                onToggle = { runtime.digitalAssistant.updatePrefs { it.copy(activationRipple = !it.activationRipple) } },
            )
            AssistantToggleRow(
                title = stringResource(R.string.digital_assistant_haptics),
                description = stringResource(R.string.digital_assistant_haptics_desc),
                enabled = prefs.hapticsEnabled,
                onToggle = { runtime.digitalAssistant.updatePrefs { it.copy(hapticsEnabled = !it.hapticsEnabled) } },
            )
        }
    }
}

@Composable
private fun AssistantToggleRow(
    title: String,
    description: String,
    enabled: Boolean,
    available: Boolean = true,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .card()
            .clickable(enabled = available, onClick = onToggle)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText(
                text = title,
                style = Mono.copy(fontSize = TextSize.Body, color = if (available) Palette.foreground else Palette.muted),
            )
            BasicText(
                text = description,
                style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted),
            )
        }
        BasicText(
            text = stringResource(if (enabled) R.string.digital_assistant_on else R.string.digital_assistant_off),
            style = Mono.copy(
                fontSize = TextSize.Body,
                color = if (enabled) Palette.accent else Palette.muted,
            ),
        )
    }
}
