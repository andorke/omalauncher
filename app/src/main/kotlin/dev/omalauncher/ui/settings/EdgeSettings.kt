package dev.omalauncher.ui.settings

import android.media.audiofx.AcousticEchoCanceler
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
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.TextSize
import dev.omalauncher.voice.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EdgeSettings(speaker: Speaker) {
    if (!EdgeNative.available) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<EdgePack?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val damaged = stringResource(R.string.voice_parakeet_damaged)
    val storage = stringResource(R.string.voice_parakeet_space)

    fun change(pack: EdgePack, on: Boolean, action: () -> Unit) {
        if (busy) return
        busy = true
        failure = null
        Speech.cancelActive()
        speaker.stop()
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                EdgePrefs.set(context, pack.key, on)
            } catch (e: EdgePack.Space) {
                failure = storage.format(Formatter.formatShortFileSize(context, e.missing))
            } catch (_: Exception) {
                failure = damaged
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pack = selected
        selected = null
        if (pack != null && uri != null) change(pack, true) {
            checkNotNull(context.contentResolver.openInputStream(uri)).use { pack.install(context, it) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.edge_title))
        for (pack in EdgePack.entries) {
            val name = stringResource(when (pack) {
                EdgePack.Asr -> R.string.edge_asr
                EdgePack.Male -> R.string.edge_male
                EdgePack.Third -> R.string.edge_third
            })
            val size = remember(pack) { Formatter.formatShortFileSize(context, pack.bytes(context)) }
            BasicText(stringResource(R.string.edge_size, name, size), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small))
            val download = remember(pack) { pack.download(context) }
            if (download != null) {
                LaunchedEffect(download.changes, busy) {
                    if (!busy && download.downloaded(context)) change(pack, true) {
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
                    val enabled = EdgePrefs.enabled(context, pack.key)
                    BracketAction(stringResource(if (enabled) R.string.style_on else R.string.style_off), if (enabled) Palette.accent else Palette.muted) {
                        change(pack, !enabled) {}
                    }
                    BracketAction(stringResource(R.string.files_delete), Palette.red) { change(pack, false) { pack.delete(context) } }
                }
            }
        }
        if (busy) BasicText(stringResource(R.string.voice_listening_preparing), style = Mono.copy(color = Palette.muted))
        failure?.let { BasicText(it, style = Mono.copy(color = Palette.red)) }
        if (EdgePrefs.enabled(context, "asr") && EdgePack.Asr.directory(context) != null) {
            EdgeToggle("enhance", R.string.edge_filter)
            EdgeToggle("commands", R.string.edge_commands)
            if (!busy) ProfileSettings(speaker)
            if (AcousticEchoCanceler.isAvailable()) EdgeToggle("barge", R.string.edge_barge)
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
