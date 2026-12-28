package dev.omalauncher.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.ModelStage
import dev.omalauncher.voice.VoiceSession

@Composable
internal fun DeckModelPicker(
    hub: AgentHub,
    tab: AgentTab,
    onSelected: () -> Unit = {},
    overflowItems: (@Composable () -> Unit)? = null,
) {
    val menu = tab.modelMenu
    val change = tab.modelChange
    val starting = tab.phase == VoiceSession.Phase.Starting
    val canConnect = tab.proto == "ACP" && (tab.phase == VoiceSession.Phase.Off || starting)
    val canChoose = menu != null || canConnect
    var expanded by remember(tab) { mutableStateOf(false) }
    var retry by remember(tab) { mutableStateOf(false) }
    if (!canChoose && (overflowItems != null || tab.model == null)) {
        overflowItems?.invoke()
        return
    }
    LaunchedEffect(menu, tab.phase) {
        if (expanded && menu == null && !starting) {
            expanded = false
            retry = canConnect
        }
    }
    val model = when {
        retry && menu == null -> stringResource(R.string.home_retry)
        menu == null && starting -> stringResource(R.string.goose_quote_starting)
        else -> tab.model ?: stringResource(R.string.deck_session_auto)
    }
    fun open() {
        if (hub.activeTab !== tab) return
        retry = menu == null && !starting && hub.ensureStarted(tab.bin) == null
        expanded = !retry
    }
    val scheme = MaterialTheme.colorScheme
    val failed = change?.stage == ModelStage.Rejected || change?.stage == ModelStage.Uncertain
    val tint by animateColorAsState(
        if (failed) scheme.error else if (change != null) scheme.primary else scheme.onSurface,
        label = "modelState",
    )
    val label = stringResource(R.string.deck_session_model)
    val status = when (change?.stage) {
        ModelStage.Waiting -> R.string.priliv_next
        ModelStage.Sending -> R.string.priliv_pending
        ModelStage.Rejected, ModelStage.Uncertain -> R.string.priliv_failed
        null -> R.string.deck_session_model
    }
    val pendingName = menu?.options?.firstOrNull { it.id == change?.id }?.name
    val currentLabel = if (pendingName == null) model else stringResource(R.string.priliv_switch, model, pendingName)
    val description = stringResource(status)
    val choices: @Composable () -> Unit = {
        if (menu != null) {
            if (overflowItems != null) {
                DeckMenuRow(description, DetailMark.Back, onClick = { expanded = false })
                DeckMenuDivider()
            } else {
                Text(
                    description,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (failed) scheme.error else scheme.onSurface,
                )
            }
            for (option in menu.options) {
                val current = option.id == menu.current
                DropdownMenuItem(
                    text = { Text(option.name, fontWeight = if (current) FontWeight.Bold else FontWeight.Normal) },
                    modifier = Modifier.semantics { selected = current },
                    trailingIcon = {
                        if (change?.id == option.id) {
                            Text(stringResource(if (failed) R.string.home_retry else status), color = tint)
                        } else if (current) {
                            Box(Modifier.size(7.dp).background(scheme.primary, CircleShape))
                        }
                    },
                    enabled = change?.stage != ModelStage.Sending,
                    onClick = {
                        expanded = false
                        if (hub.activeTab === tab && tab.modelMenu == menu) {
                            hub.chooseModel(tab, option.id)
                            onSelected()
                        }
                    },
                )
            }
        }
    }
    if (overflowItems != null) {
        if (expanded && menu != null) {
            choices()
        } else {
            DeckMenuRow(description, DetailMark.Model, hint = currentLabel, warn = failed, onClick = ::open)
            DeckMenuDivider()
            overflowItems()
        }
        return
    }
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).semantics { if (change != null) stateDescription = description }
                .background(scheme.onSurface.copy(alpha = 0.075f))
                .then(if (canChoose) Modifier.clickable(role = Role.Button, onClickLabel = label) { open() } else Modifier)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(
                    description,
                    style = MaterialTheme.typography.labelSmall.copy(color = if (failed) tint else scheme.onSurfaceVariant),
                )
                BasicText(
                    text = currentLabel,
                    style = Mono.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 17.sp, color = tint),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canChoose) {
                if (change != null) Box(Modifier.size(5.dp).background(tint, CircleShape))
                ChevronDownGlyph(color = tint, flipped = expanded)
            }
        }
        DropdownMenu(expanded = expanded && menu != null, onDismissRequest = { expanded = false }) {
            choices()
        }
    }
}
