package dev.omalauncher.ui.settings

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.omalauncher.BuildConfig
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
import dev.omalauncher.voice.live.LiveProfile
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PetrCallSettings(runtime: Runtime, configured: Boolean) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    if (BuildConfig.PETR_DECK_OPT_IN) {
        Text(stringResource(R.string.petr_call_origin), style = MaterialTheme.typography.bodySmall)
    }
    OutlinedButton(onClick = { if (context.voiceUnlocked()) editing = true }) {
        Text(stringResource(R.string.petr_call_key))
        if (configured) Text(" · " + stringResource(R.string.petr_call_saved))
    }
    dev.omalauncher.ui.home.CallExportButton()
    dev.omalauncher.ui.home.TaskTraceView()
    if (editing) PetrPrivateEditor(runtime, configured) { editing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PetrPrivateEditor(runtime: Runtime, configured: Boolean, dismiss: () -> Unit) {
    val context = LocalContext.current
    val store = runtime.liveStore
    val scope = rememberCoroutineScope()
    var facts by remember { mutableStateOf("") }
    var shared by remember { mutableStateOf(false) }
    var deck by remember { mutableStateOf(false) }
    var hadFacts by remember { mutableStateOf(false) }
    val key = remember { TextFieldState() }
    var loaded by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { dismiss() }
    fun failure() = Toast.makeText(context, R.string.petr_call_error, Toast.LENGTH_LONG).show()
    LaunchedEffect(store) {
        runCatching { withContext(Dispatchers.IO) { store.read() } }
            .onSuccess {
                facts = it.facts
                hadFacts = facts.isNotEmpty()
                deck = it.shareDeck
                shared = it.shareAgents
            }.onFailure { failure(); dismiss() }
        loaded = true
    }
    fun save(clear: Boolean) {
        if (!loaded || !context.voiceUnlocked()) return
        val replacement = key.text.toString().trim()
        if (!clear && replacement.isNotBlank() && (!replacement.startsWith("sk-") || replacement.any { it.isWhitespace() })) {
            failure()
            return
        }
        loaded = false
        OmalauncherVoiceInteractionService.current()?.stopCall()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (clear) store.save(store.read().copy(key = "", shareDeck = false))
                    else store.save(LiveProfile(replacement.ifBlank { store.read().key }, facts.trim(), deck, shared))
                }
            }.onSuccess {
                key.edit { replace(0, length, "") }
                dismiss()
                if (!clear && replacement.isNotBlank()) permission.launch(buildList {
                    add(Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                }.toTypedArray())
            }.onFailure { failure() }
            loaded = true
        }
    }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.petr_call_mode)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedSecureTextField(
                    state = key,
                    inputTransformation = InputTransformation.maxLengthReject(512),
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    label = { Text(stringResource(R.string.petr_call_key)) },
                    placeholder = { if (configured) Text(stringResource(R.string.petr_call_saved)) },
                    modifier = Modifier.fillMaxWidth(), enabled = loaded,
                )
                if (configured || key.text.isNotBlank() || hadFacts) {
                    if (!BuildConfig.PETR_DECK_OPT_IN) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(stringResource(R.string.petr_call_deck_data), modifier = Modifier.weight(1f))
                        Switch(deck, { deck = it }, enabled = loaded && (configured || key.text.isNotBlank()))
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(stringResource(R.string.petr_call_shared), modifier = Modifier.weight(1f))
                        Switch(shared, { shared = it }, enabled = loaded)
                    }
                }
                if (hadFacts || shared) {
                    OutlinedTextField(
                        value = facts, onValueChange = { facts = it.take(1200) },
                        label = { Text(stringResource(R.string.petr_call_memory)) },
                        modifier = Modifier.fillMaxWidth(), maxLines = 6, enabled = loaded,
                    )
                }
                if (configured) {
                    TextButton(onClick = { save(true) }, enabled = loaded) {
                        Text(stringResource(R.string.petr_call_forget), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { save(false) }, enabled = loaded && (configured || hadFacts || key.text.isNotBlank())) {
                Text(stringResource(R.string.assistant_tasks_action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = loaded) {
                Text(stringResource(R.string.assistant_tasks_action_cancel))
            }
        },
    )
}
