package dev.omalauncher.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.GigaChatCatalog
import dev.omalauncher.linux.GigaChatContour
import dev.omalauncher.linux.GigaChatController
import dev.omalauncher.linux.GigaChatSettings
import dev.omalauncher.linux.JobState
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.takesPassedKeys
import kotlinx.coroutines.launch

@Composable
fun AgentsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onOpen: (Agent) -> Unit,
) {
    val store = runtime.agents
    val gigaChat = runtime.gigaChat
    val scope = rememberCoroutineScope()
    var gigaChatDialogOpen by remember { mutableStateOf(false) }

    if (gigaChatDialogOpen) {
        OpenCodeGigaChatDialog(
            controller = gigaChat,
            onDismiss = { gigaChatDialogOpen = false },
        )
    }

    OverlayPanel(stringResource(R.string.agents_title), onDismiss, contentWidth = ReadingWidth) {
        BasicText(
            stringResource(R.string.agents_intro),
            Modifier.padding(vertical = 8.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(AGENTS, key = { it.bin }) { agent ->
                val isOpenCode = agent.bin == "opencode"
                val gigaSettings = gigaChat.settings
                val gigaStatus =
                    if (isOpenCode && gigaSettings.enabled && gigaChat.hasCredentials) {
                        stringResource(
                            R.string.agents_gigachat_status_active,
                            gigaSettings.contour.id.uppercase(),
                            gigaSettings.defaultModel,
                        )
                    } else {
                        null
                    }
                AgentRow(
                    agent = agent,
                    installed = agent in store.installed,
                    preferred = agent == store.default,
                    onPrefer = {
                        store.choose(agent)
                        runtime.agentHub.selectTab(agent.bin)
                    },
                    state = store.states[agent.bin] ?: JobState.Idle,
                    extraStatus = gigaStatus,
                    onConfigure = if (isOpenCode) ({ gigaChatDialogOpen = true }) else null,
                    onInstall = { runtime.installAgent(agent) },
                    onRemove = { scope.launch { store.remove(agent) } },
                    onOpen = { onOpen(agent) },
                )
            }
        }
    }
}

@Composable
private fun AgentRow(
    agent: Agent,
    installed: Boolean,
    preferred: Boolean,
    onPrefer: () -> Unit,
    state: JobState,
    extraStatus: String?,
    onConfigure: (() -> Unit)?,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit,
) {
    Column(
        Modifier.card(10.dp),
    ) {
        ActionsRow(
            actions = {
                when {
                    state is JobState.Working -> BasicText("${stringResource(state.action)}…", style = Mono.copy(color = Palette.accent))
                    installed -> {
                        if (onConfigure != null) {
                            BracketAction(stringResource(R.string.agents_gigachat), Palette.accent, Modifier.passesKeys(), onConfigure)
                        }
                        BracketAction(stringResource(R.string.agents_open), Palette.green, Modifier.takesPassedKeys(), onOpen)
                        BracketAction(stringResource(R.string.agents_remove), Palette.red, Modifier.passesKeys(), onRemove)
                    }
                    else -> {
                        if (onConfigure != null) {
                            BracketAction(stringResource(R.string.agents_gigachat), Palette.muted, Modifier.passesKeys(), onConfigure)
                        }
                        BracketAction(stringResource(R.string.agents_install), Palette.accent, Modifier.takesPassedKeys().passesKeys(), onInstall)
                    }
                }
            },
        ) {
            Column {
                BasicText(agent.name, style = Mono.copy(fontSize = TextSize.Item))
                if (installed) {
                    val mark = stringResource(R.string.voice_default)
                    if (preferred) BasicText(mark, style = Mono.copy(color = Palette.green, fontSize = TextSize.Small))
                    else BracketAction(stringResource(R.string.goose_set_default), Palette.accent, Modifier.passesKeys(), onPrefer)
                }
                BasicText(stringResource(agent.description), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                if (extraStatus != null) {
                    BasicText(extraStatus, style = Mono.copy(color = Palette.green, fontSize = TextSize.Small))
                }
            }
        }
        JobLog(state)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenCodeGigaChatDialog(
    controller: GigaChatController,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val initial = controller.settings
    var enabled by remember { mutableStateOf(initial.enabled) }
    var contour by remember { mutableStateOf(initial.contour) }
    var model by remember { mutableStateOf(initial.defaultModel) }
    var setAsDefault by remember { mutableStateOf(initial.setAsDefault) }
    var login by remember { mutableStateOf(controller.savedLogin) }
    var password by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }

    val testOkTemplate = stringResource(R.string.agents_gigachat_test_ok)
    val testFailTemplate = stringResource(R.string.agents_gigachat_test_failed)
    val saveFailTemplate = stringResource(R.string.agents_gigachat_save_failed)

    DialogFrame(onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(stringResource(R.string.agents_gigachat_title), style = Mono.copy(fontSize = TextSize.Title))
            BasicText(stringResource(R.string.agents_gigachat_intro), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(stringResource(R.string.agents_gigachat_enabled), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Body))
                BracketAction(
                    stringResource(if (enabled) R.string.agents_gigachat_on else R.string.agents_gigachat_off),
                    if (enabled) Palette.green else Palette.muted,
                ) { enabled = !enabled }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(stringResource(R.string.agents_gigachat_contour), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Body))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (option in GigaChatContour.entries) {
                        val label = option.id.uppercase()
                        BracketAction(
                            label,
                            if (contour == option) Palette.accent else Palette.muted,
                        ) { contour = option }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(stringResource(R.string.agents_gigachat_model), style = Mono.copy(fontSize = TextSize.Body))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (spec in GigaChatCatalog.MODELS) {
                        BracketAction(
                            spec.displayName,
                            if (model == spec.id) Palette.accent else Palette.muted,
                        ) { model = spec.id }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(stringResource(R.string.agents_gigachat_default), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Body))
                BracketAction(
                    stringResource(if (setAsDefault) R.string.agents_gigachat_on else R.string.agents_gigachat_off),
                    if (setAsDefault) Palette.green else Palette.muted,
                ) { setAsDefault = !setAsDefault }
            }

            GigaChatInputField(
                label = stringResource(R.string.agents_gigachat_login),
                value = login,
                onValueChange = { login = it },
                placeholder = "",
                isPassword = false,
            )

            GigaChatInputField(
                label = stringResource(R.string.agents_gigachat_password),
                value = password,
                onValueChange = { password = it },
                placeholder = if (controller.hasCredentials) stringResource(R.string.agents_gigachat_password_saved) else "",
                isPassword = true,
            )

            statusText?.let { msg ->
                BasicText(msg, style = Mono.copy(color = if (statusError) Palette.red else Palette.green, fontSize = TextSize.Small))
            }

            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (controller.hasCredentials) {
                    BracketAction(stringResource(R.string.agents_gigachat_clear), Palette.red) {
                        if (!saving && !testing) {
                            scope.launch {
                                saving = true
                                controller.clear()
                                saving = false
                                onDismiss()
                            }
                        }
                    }
                }
                BracketAction(
                    stringResource(if (testing) R.string.agents_gigachat_testing else R.string.agents_gigachat_test),
                    Palette.accent,
                ) {
                    if (!testing && !saving) {
                        scope.launch {
                            testing = true
                            statusText = null
                            val res = controller.verify(contour, login, password)
                            testing = false
                            if (res.ok) {
                                val g4List = res.gigaChat4Models.joinToString(", ").ifEmpty { contour.id.uppercase() }
                                statusText = testOkTemplate.format(res.modelsCount, g4List)
                                statusError = false
                            } else {
                                statusText = testFailTemplate.format(res.error.orEmpty())
                                statusError = true
                            }
                        }
                    }
                }
                BracketAction(stringResource(R.string.linux_cancel), Palette.muted, onClick = onDismiss)
                BracketAction(stringResource(R.string.agents_gigachat_save), Palette.green) {
                    if (!saving && !testing) {
                        scope.launch {
                            saving = true
                            statusText = null
                            val res =
                                controller.save(
                                    newSettings = GigaChatSettings(enabled = enabled, contour = contour, defaultModel = model, setAsDefault = setAsDefault),
                                    loginInput = login,
                                    passwordInput = password,
                                )
                            saving = false
                            res.fold(
                                onSuccess = { onDismiss() },
                                onFailure = { err ->
                                    statusText = saveFailTemplate.format(err.message ?: err.javaClass.simpleName)
                                    statusError = true
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GigaChatInputField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isPassword: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(label, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(LauncherStyle.shape(12.dp))
                .background(Palette.background)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                BasicText(placeholder, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = Mono.copy(fontSize = TextSize.Body),
                cursorBrush = SolidColor(Palette.accent),
                visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions =
                    KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = if (isPassword) KeyboardType.Password else KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
