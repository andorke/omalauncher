package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.linux.LinuxProxy
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import kotlinx.coroutines.withContext

@Composable
internal fun ProxyRow(home: File? = null) {
    val context = LocalContext.current
    var stored by remember { mutableStateOf(runCatching { LinuxProxy.saved(context) }) }
    val saved = stored.getOrNull()
    val configured = saved != null || stored.isFailure
    if (stored.isFailure) BasicText(stringResource(R.string.goose_proxy_error), style = Mono.copy(color = Palette.red))
    var edit by remember { mutableStateOf(false) }
    var manual by remember(home) { mutableStateOf(home != null && LinuxProxy.hasManualConfig(home)) }
    if (manual) {
        BasicText(stringResource(R.string.goose_manual_proxy), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        if (configured) {
            BasicText(saved?.endpoint ?: stringResource(R.string.goose_proxy), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small))
            BracketAction(stringResource(R.string.linux_gpu_turn_off), Palette.accent) {
                if (LinuxProxy.save(context, null)) stored = Result.success(null)
            }
        }
        return
    }
    val title = stringResource(R.string.goose_proxy)
    BracketAction(saved?.endpoint ?: title, Palette.accent) { edit = true }
    if (!edit) return
    var input by remember { mutableStateOf(saved?.endpoint.orEmpty()) }
    var testing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(stored.isFailure) }
    var checked by remember { mutableStateOf<LinuxProxy?>(null) }
    val scope = rememberCoroutineScope()
    fun save(value: LinuxProxy?) {
        if (value != null && home != null && LinuxProxy.hasManualConfig(home)) {
            manual = true
            return
        }
        failed = !LinuxProxy.save(context, value)
        if (!failed) {
            stored = Result.success(value)
            edit = false
        }
    }
    AlertDialog(
        onDismissRequest = { edit = false },
        title = { BasicText(title, style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item)) },
        text = {
            Column {
                BasicText(stringResource(R.string.goose_proxy_help), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                OutlinedTextField(
                    input,
                    { input = it; checked = null; failed = false },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !testing,
                    placeholder = { BasicText(stringResource(R.string.goose_endpoint), style = Mono.copy(color = Palette.muted)) },
                )
                when {
                    testing -> BasicText(stringResource(R.string.settings_checking), style = Mono.copy(color = Palette.muted))
                    failed -> BasicText(stringResource(R.string.goose_proxy_error), style = Mono.copy(color = Palette.red))
                }
                if (!testing && configured) BracketAction(stringResource(R.string.linux_gpu_turn_off), Palette.muted) { save(null) }
            }
        },
        confirmButton = {
            if (checked != null) BracketAction(stringResource(R.string.editor_save), Palette.accent) { save(checked) }
            else if (!testing) BracketAction(stringResource(R.string.settings_check), Palette.accent) {
                val proxy = LinuxProxy.parse(input)
                testing = true
                scope.launch {
                    checked = withContext(Dispatchers.IO) { proxy?.takeIf { it.test() } }
                    failed = checked == null
                    testing = false
                }
            }
        },
        dismissButton = { BracketAction(stringResource(R.string.linux_cancel), Palette.muted) { edit = false } },
    )
}
