package dev.omalauncher.ui.settings

import android.content.Context
import android.os.Environment
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.storage.showingStorage
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.TextSize
import dev.omalauncher.voice.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object EdgeArchivePicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>) =
        super.createIntent(context, input).showingStorage().putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:${Environment.DIRECTORY_DOWNLOADS}/GigaEdge"),
        )
}

@Composable
internal fun EdgeSettings(speaker: Speaker, source: VoiceSource = VoiceSource.Home) {
    if (!EdgeNative.available && !AssistantVoice.options(LocalContext.current).protected) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<EdgePack?>(null) }
    var busy by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<EdgePack?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val damaged = stringResource(R.string.voice_parakeet_damaged)
    val storage = stringResource(R.string.voice_parakeet_space)

    fun change(pack: EdgePack, action: () -> Unit) {
        if (busy) return
        busy = true
        failure = null
        Speech.cancelActive()
        speaker.stop()
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
            removing = null
            } catch (e: EdgePack.Space) {
                failure = storage.format(Formatter.formatShortFileSize(context, e.missing))
            } catch (_: Exception) {
                failure = damaged
            } finally {
                busy = false
                WakeListening.sync(context)
            }
        }
    }

    val picker = rememberLauncherForActivityResult(EdgeArchivePicker) { uri ->
        val pack = selected
        selected = null
        if (pack != null && uri != null) change(pack) {
            checkNotNull(context.contentResolver.openInputStream(uri)).use { pack.install(context, it) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        EngineControls(speaker, source)
        if (!EdgeNative.available) {
            OwnerControls(speaker, false)
            return@Column
        }
        if (!busy && source == VoiceSource.Assistant) ProfileSettings(speaker)
        if (source != VoiceSource.Assistant) OwnerControls(speaker, false)
        SectionLabel(stringResource(R.string.edge_title))
        for (pack in EdgePack.entries) {
            if (pack == EdgePack.Editor && !dev.omalauncher.BuildConfig.GIGA_EDITOR) continue
            val name = stringResource(when (pack) {
                EdgePack.Editor -> R.string.edge_editor
                EdgePack.Asr -> R.string.edge_asr
                EdgePack.Male -> R.string.edge_male
                EdgePack.Third -> R.string.edge_third
            })
            val size = remember(pack) { Formatter.formatShortFileSize(context, pack.bytes(context)) }
            BasicText(stringResource(R.string.edge_size, name, size), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small))
            val download = remember(pack) { pack.download(context) }
            if (download != null) {
                LaunchedEffect(download.changes, busy) {
                    if (!busy && download.downloaded(context)) change(pack) {
                        val zip = java.io.File(download.dir(context), pack.archive)
                        try {
                            zip.inputStream().use { pack.install(context, it) }
                        } finally {
                            zip.delete()
                        }
                    }
                }
                if (download.error != null) BasicText(damaged, style = Mono.copy(color = Palette.red))
            }
            if (!busy) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (pack.directory(context) == null) {
                    if (download != null) {
                        if (download.downloading) {
                            BracketAction(download.size(context, download.done), Palette.red) { download.cancel() }
                        } else {
                            BracketAction(stringResource(R.string.voice_parakeet_download), Palette.accent) { download.download(context) }
                        }
                    }
                    if (download?.downloading != true) BracketAction(stringResource(R.string.edge_import_zip), Palette.accent) {
                        selected = pack
                        picker.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"))
                    }
                } else {
                    if (removing == pack) {
                        Column {
                            BasicText(stringResource(R.string.edge_remove), style = Mono.copy(color = Palette.foreground))
                            Row {
                                BracketAction(stringResource(R.string.files_cancel), Palette.muted) { removing = null }
                                BracketAction(stringResource(R.string.files_delete), Palette.red) {
                                    change(pack) { pack.delete(context) }
                                }
                            }
                        }
                    } else BracketAction(stringResource(R.string.files_delete), Palette.red) { removing = pack }
                }
            }
        }
        if (busy) BasicText(stringResource(R.string.voice_listening_preparing), style = Mono.copy(color = Palette.muted))
        failure?.let { BasicText(it, style = Mono.copy(color = Palette.red)) }
        if (EdgePack.Asr.directory(context) != null) {
            if (dev.omalauncher.BuildConfig.GIGA_EDITOR && EdgePack.Editor.directory(context) != null) {
                EdgeToggle(EdgePack.Editor.key, R.string.edge_editor)
            }
            EdgeToggle("enhance", R.string.edge_filter)
            EdgeToggle("commands", R.string.edge_commands)
            EdgeToggle("barge", R.string.edge_barge)
        }
        EdgeToggle("guard", R.string.edge_manual)
    }
}

@Composable
internal fun EdgeToggle(key: String, label: Int) {
    val context = LocalContext.current
    val on = EdgePrefs.enabled(context, key)
    BracketAction(stringResource(if (on) R.string.permissions_on else R.string.permissions_off, stringResource(label)), if (on) Palette.accent else Palette.muted) {
        EdgePrefs.set(context, key, !on)
    }
}
