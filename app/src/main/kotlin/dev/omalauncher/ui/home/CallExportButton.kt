package dev.omalauncher.ui.home

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.voice.live.CallDiagnostics
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.voiceUnlocked
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CallExportButton(call: CallStamp? = null) {
    val context = LocalContext.current
    val job = rememberCoroutineScope()
    val label = stringResource(if (call == null) R.string.petr_export_latest else R.string.petr_export_title)
    var visible by remember(call?.id) { mutableStateOf(false) }
    var include by remember(call?.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    fun notifyUser(resource: Int) = Toast.makeText(context, resource, Toast.LENGTH_SHORT).show()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = pending
        pending = null
        if (uri == null) {
            saving = false
        } else if (payload == null || !context.voiceUnlocked()) {
            saving = false
            notifyUser(R.string.files_failed)
        } else {
            job.launch {
                val success = withContext(Dispatchers.IO) {
                    runCatching {
                        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                            it.write(payload.toByteArray(Charsets.UTF_8))
                        }
                    }.isSuccess
                }
                saving = false
                notifyUser(if (success) R.string.petr_call_saved else R.string.files_failed)
            }
        }
    }
    fun open() {
        if (context.voiceUnlocked() && !saving) {
            include = false
            visible = true
        }
    }
    if (call == null) {
        OutlinedButton(onClick = ::open, enabled = !saving) { Text(label) }
    } else {
        IconButton(onClick = ::open, enabled = !saving, modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
            DetailGlyph(DetailMark.Download, MaterialTheme.colorScheme.onSurface, Modifier.size(20.dp))
        }
    }
    if (visible) AlertDialog(
        onDismissRequest = { visible = false },
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.petr_export_explain))
                if (call?.journal?.any { it.kind != "end" } == true) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(include, role = Role.Checkbox) { include = it }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(checked = include, onCheckedChange = null)
                        Text(stringResource(R.string.petr_export_include))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (saving || !context.voiceUnlocked()) return@TextButton
                val withText = include
                include = false
                visible = false
                saving = true
                job.launch {
                    val json = withContext(Dispatchers.IO) {
                        runCatching { CallDiagnostics.export(context.noBackupFilesDir, call, withText) }.getOrNull()
                    }
                    if (json == null || !context.voiceUnlocked()) {
                        saving = false
                        notifyUser(R.string.petr_export_missing)
                    } else {
                        pending = json
                        runCatching { picker.launch("petr-call-" + System.currentTimeMillis() + ".json") }.onFailure {
                            pending = null
                            saving = false
                            notifyUser(R.string.files_failed)
                        }
                    }
                }
            }) { Text(stringResource(R.string.assistant_tasks_action_save)) }
        },
        dismissButton = { TextButton(onClick = { visible = false }) { Text(stringResource(R.string.files_cancel)) } },
    )
}
