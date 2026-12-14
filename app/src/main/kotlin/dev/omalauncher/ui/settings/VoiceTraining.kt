package dev.omalauncher.ui.settings

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.*
import dev.omalauncher.voice.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

@Composable
internal fun ProfileSettings(speaker: Speaker) {
    val context = LocalContext.current
    val files = OwnerVoice.files
    files.changes
    VoiceTraining(Profile.Wake, speaker)
    SectionLabel(stringResource(R.string.edge_bio))
    OwnerControls(speaker, files.downloaded(context))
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
    val samples = remember { mutableStateListOf<FloatArray>() }
    val wake = kind == Profile.Wake
    var word by remember { mutableStateOf("") }
    val confirm = rememberOwnerConfirmation()
    val retry = stringResource(R.string.edge_owner_retry)
    var authorized by remember { mutableStateOf(false) }
    var enrolled by remember {
        mutableStateOf(kind.exists(context) && (wake || AssistantVoice.options(context).binding.isNotBlank()))
    }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableIntStateOf(0) }
    var level by remember { mutableFloatStateOf(-1f) }
    var checking by remember { mutableStateOf(false) }
    val finish = remember { AtomicBoolean() }
    var job by remember { mutableStateOf<Job?>(null) }
    val dispatcher = remember { captureThread.asCoroutineDispatcher() }

    fun record() {
        if (job != null) return
        Speech.cancelActive()
        speaker.stop()
        status = ""
        error = 0
        level = -1f
        checking = false
        finish.set(false)
        val testing = enrolled || samples.size == kind.count
        job = scope.launch {
            val current = currentCoroutineContext()
            Speech.training = current.job
            var failure = R.string.edge_mic
            try {
                val pcm = withContext(dispatcher) {
                    trainingSample(kind, finish::get, { level = it }) { accept ->
                        recordVoice(context, false) {
                            current.ensureActive()
                            accept(it)
                        }
                    }
                }
                checking = true
                failure = R.string.edge_model
                val vector = withContext(Dispatchers.Default) {
                try {
                    if (wake) WakeTemplates.template(pcm) else OwnerVoice.vector(context, pcm)
                } finally {
                    if (!wake) pcm.fill(0f)
                }
                }
                val stored = if (enrolled) withContext(Dispatchers.IO) {
                    kind.load(context) ?: throw TrainingError(R.string.edge_storage)
                } else null
                val refs = stored?.samples ?: samples.toList()
                if (wake) {
                    val dir = checkNotNull(EdgePack.Asr.directory(context))
                    val heard = withContext(Dispatchers.Default) { transcribeSample(dir, pcm) }.trim().trimEnd('.', '?', '!', ',').lowercase()
                    if (heard.length !in 2..40 || !heard.all(Char::isLetter)) throw TrainingError(R.string.edge_one_word)
                    if (refs.isEmpty()) word = heard
                    if (stored != null) word = stored.word
                    if (!WakeTemplates.sameWord(heard, word)) throw TrainingError(R.string.edge_mismatch)
                    if (testing) {
                        val frames = vector.asList().chunked(16) { it.toFloatArray() }
                        if (refs.count { WakeTemplates.matches(it, frames) } < 2) throw TrainingError(R.string.edge_mismatch)
                    }
                }
            val save = testing
            if (!wake && !enrolled && testing) {
                if (!authorized || !OwnerVoice.matches(OwnerVoice.compare(VoiceProfile("", refs), vector))) {
                    throw TrainingError(R.string.edge_owner_retry)
                }
            }
                if (!enrolled && save) {
                    failure = R.string.edge_storage
                val profile = VoiceProfile(if (wake) word else OwnerVoice.binding(), refs)
                withContext(Dispatchers.IO) { kind.save(context, profile) }
                if (!wake) {
                    check(AssistantVoice.save(context, AssistantVoice.options(context).copy(binding = profile.word)))
                    authorized = false
                }
                    enrolled = true
                    samples.clear()
                } else if (!testing) {
                    samples.add(vector)
                }
                status = if (testing && !wake) {
                val match = OwnerVoice.matches(OwnerVoice.compare(VoiceProfile("", refs), vector))
                if (match) "✓" else retry
                } else "✓"
            } catch (e: CancellationException) {
                throw e
            } catch (e: TrainingError) {
                error = e.reason
            } catch (_: Exception) {
                error = failure
            } finally {
                if (Speech.training === current.job) {
                    Speech.training = null
                    WakeListening.sync(context)
                }
                job = null
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) record() else error = R.string.prompt_speech_mic_permission
    }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose {
            job?.cancel()
            authorized = false
        }
    }
    if (wake) SectionLabel(stringResource(R.string.edge_wake))
    val listening = job != null && !checking && level >= 0f
    val hint = when {
        checking && job != null -> R.string.edge_checking
        listening -> R.string.edge_live
        job != null -> R.string.voice_starting
        enrolled -> null
        wake && samples.size == kind.count -> R.string.edge_repeat
        !wake && samples.size == kind.count -> R.string.edge_verify
        wake -> R.string.edge_word_hint
        else -> R.string.edge_phrase_hint
    }
    if (hint != null) BasicText(stringResource(hint), style = Mono.copy(color = if (job != null) Palette.accent else Palette.foreground))
    if (listening) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(Palette.surface)) {
            Box(Modifier.fillMaxWidth(level).height(4.dp).background(Palette.accent))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (job != null) {
            if (listening) BracketAction(stringResource(R.string.edge_finish), Palette.accent) { finish.set(true) }
            BracketAction(stringResource(R.string.files_cancel), Palette.muted) { job?.cancel() }
        } else {
            val action = if (enrolled || samples.size == kind.count) stringResource(R.string.edge_test) else {
                val label = if (wake && samples.size >= 6) R.string.edge_quiet else R.string.edge_sample
                stringResource(R.string.edge_progress, stringResource(label), samples.size, kind.count)
            }
            BracketAction(action, Palette.accent) {
                val start = {
                    if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) record()
                    else permission.launch(Manifest.permission.RECORD_AUDIO)
                }
                if (!wake && !enrolled && !authorized) confirm {
                    authorized = true
                    start()
                } else start()
            }
        }
        if (job == null && (enrolled || samples.isNotEmpty())) {
            BracketAction(stringResource(R.string.style_reset), Palette.red) {
                val reset = {
                    WakeListening.stop()
                    if (enrolled) kind.delete(context)
                    if (!wake && enrolled) AssistantVoice.save(context, AssistantVoice.options(context).copy(binding = ""))
                    enrolled = false
                    authorized = false
                    samples.clear()
                    word = ""
                    status = ""
                    error = 0
                }
                if (!wake && enrolled) confirm(reset) else reset()
            }
        }
    }
    val message = if (error == 0) status else stringResource(error)
    if (message.isNotEmpty()) {
        BasicText(
            listOf(word, message).filter(String::isNotEmpty).joinToString(" "),
            style = Mono.copy(color = if (error == 0) Palette.foreground else Palette.red),
        )
    }
    if (wake && job == null) WakeControls(enrolled)
    if (!wake && job == null && !enrolled && samples.isEmpty()) {
        BracketAction(stringResource(R.string.files_delete), Palette.red) {
            confirm {
                kind.delete(context)
                OwnerVoice.files.delete(context)
                AssistantVoice.save(context, AssistantVoice.options(context).copy(binding = ""))
            }
        }
    }
}
