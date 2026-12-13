package dev.omalauncher.ui.settings

import android.Manifest
import android.content.Intent
import androidx.core.net.toUri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.*
import dev.omalauncher.voice.*
import kotlinx.coroutines.*

@Composable
internal fun ProfileSettings(speaker: Speaker) {
    val context = LocalContext.current
    val files = OwnerVoice.files
    files.changes
    VoiceTraining(Profile.Wake, speaker)
    SectionLabel(stringResource(R.string.edge_bio))
    BasicText(stringResource(R.string.edge_profile), style = Mono.copy(color = Palette.muted))
    if (files.downloading) {
        BracketAction(stringResource(R.string.voice_parakeet_cancel), Palette.muted) { files.cancel() }
    } else if (!files.downloaded(context)) {
        if (files.error != null) BasicText(stringResource(R.string.voice_failed), style = Mono.copy(color = Palette.red))
        BracketAction(stringResource(R.string.edge_size, stringResource(R.string.voice_parakeet_download), files.size(context, files.size)), Palette.accent) {
            files.download(context)
        }
    } else {
        VoiceTraining(Profile.Speaker, speaker)
    }
}

@Composable
private fun VoiceTraining(kind: Profile, speaker: Speaker) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.voice_failed)
    val samples = remember { mutableStateListOf<FloatArray>() }
    val wake = kind == Profile.Wake
    var word by remember { mutableStateOf("") }
    var enrolled by remember { mutableStateOf(kind.exists(context)) }
    var status by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val dispatcher = remember { captureThread.asCoroutineDispatcher() }

    fun record() {
        if (job != null) return
        Speech.cancelActive()
        speaker.stop()
        status = ""
        val testing = enrolled || samples.size == kind.count
        job = scope.launch {
            val current = currentCoroutineContext()
            Speech.training = current.job
            try {
                val pcm = withContext(dispatcher) { trainingSample(context) { !current.isActive } }
                val vector = withContext(Dispatchers.Default) {
                    if (wake) WakeTemplates.template(pcm) else OwnerVoice.vector(context, pcm)
                }
                val stored = if (enrolled) withContext(Dispatchers.IO) { checkNotNull(kind.load(context)) } else null
                val refs = stored?.samples ?: samples.toList()
                if (wake) {
                    val dir = checkNotNull(EdgePack.Asr.directory(context))
                    val heard = withContext(Dispatchers.Default) { transcribeSample(dir, pcm) }.trim().trimEnd('.', '?', '!', ',').lowercase()
                    require(heard.length in 2..40 && heard.all(Char::isLetter))
                    if (refs.isEmpty()) word = heard
                    require(heard == (stored?.word ?: word))
                    if (testing) {
                        val frames = vector.asList().chunked(16) { it.toFloatArray() }
                        require(refs.count { WakeTemplates.matches(it, frames) } >= 2)
                    }
                }
                status = if (testing && !wake) {
                    "≈ %.2f".format(OwnerVoice.compare(VoiceProfile("", refs), vector))
                } else "✓"
                if (!testing) samples.add(vector)
                if ((!wake && samples.size == kind.count || wake && testing) && !enrolled) {
                    val profile = VoiceProfile(word, samples.toList())
                    withContext(Dispatchers.IO) { kind.save(context, profile) }
                    enrolled = true
                    samples.clear()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = failed
            } finally {
                if (Speech.training === current.job) Speech.training = null
                job = null
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) record() }
    LifecycleResumeEffect(Unit) { onPauseOrDispose { job?.cancel() } }
    if (wake) SectionLabel(stringResource(R.string.edge_wake))
    val action = when {
        job != null -> stringResource(R.string.voice_stop)
        enrolled || samples.size == kind.count -> stringResource(R.string.edge_test)
        else -> stringResource(R.string.edge_progress, stringResource(if (wake && samples.size >= 6) R.string.edge_quiet else R.string.edge_sample), samples.size, kind.count)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BracketAction(action, if (job == null) Palette.accent else Palette.red) {
            if (job != null) job?.cancel()
            else if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) record()
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
        if (job == null && (enrolled || samples.isNotEmpty())) {
            BracketAction(stringResource(R.string.style_reset), Palette.red) {
                if (wake) WakeListening.stop()
                kind.delete(context)
                enrolled = false
                samples.clear()
                word = ""
                status = ""
            }
        }
    }
    if (status.isNotEmpty()) BasicText(listOf(word, status).filter(String::isNotEmpty).joinToString(" "), style = Mono.copy(color = Palette.foreground))
    if (wake && enrolled && job == null) {
        if (WakeListening.running) {
            BracketAction(stringResource(R.string.voice_stop), Palette.red) { WakeListening.stop() }
        } else {
            BracketAction(stringResource(R.string.edge_wake), Palette.accent) {
                if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) WakeListening.start(context)
                else permission.launch(Manifest.permission.RECORD_AUDIO)
            }
            if (context.declares(Manifest.permission.SYSTEM_ALERT_WINDOW) && (android.os.Build.VERSION.SDK_INT < 34 || context.declares(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE))) {
                BracketAction(stringResource(R.string.edge_background), Palette.accent) {
                    when {
                        !context.hasPermission(Manifest.permission.RECORD_AUDIO) -> permission.launch(Manifest.permission.RECORD_AUDIO)
                        !Settings.canDrawOverlays(context) -> context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri()))
                        else -> context.startForegroundService(Intent(context, WakeService::class.java).setAction(WakeService.START))
                    }
                }
            }
        }
    }
    if (!wake && job == null) {
        BracketAction(stringResource(R.string.files_delete), Palette.red) {
            kind.delete(context)
            OwnerVoice.files.delete(context)
        }
    }
}
