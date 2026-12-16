package dev.omalauncher.ui.settings

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.*
import dev.omalauncher.ui.voice.Reading
import dev.omalauncher.ui.voice.Recognition
import dev.omalauncher.voice.*
import java.util.Locale

@Composable
private fun <T> VoiceChoice(label: String, value: T, labels: Map<T, String>, pick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        BracketAction(listOf(label, labels.getValue(value)).joinToString(" · "), Palette.accent) { open = true }
        if (open) ChoicePopup(labels.keys.toList(), value, BelowAnchorEnd, onDismiss = { open = false },
            onPick = { open = false; if (it != value) pick(it) }, label = labels::getValue)
    }
}

@Composable
internal fun EngineControls(speaker: Speaker, source: VoiceSource, offlineModels: Boolean = false) {
    val context = LocalContext.current
    val options = AssistantVoice.options(context)
    val profile = options.engines(source)
    val assistant = source == VoiceSource.Assistant
    val language = profile.locale(if (assistant) LocalConfiguration.current.locales[0] else speaker.locale)
    val auto = stringResource(R.string.edge_auto)
    val android = stringResource(R.string.edge_android)
    val test = remember(source, language) { Speech(context.applicationContext, source) { language } }
    val missingPermission = stringResource(R.string.prompt_speech_mic_permission)
    val sampleText = stringResource(R.string.voice_sample)
    var sample by remember(profile) { mutableStateOf("") }
    fun save(next: Engines) {
        speaker.stop()
        AssistantVoice.save(context, if (assistant) options.copy(assistant = next) else options.copy(home = next))
    }
    if (!offlineModels) SectionLabel(stringResource(if (assistant) R.string.edge_engines else R.string.edge_home_voice))
    VoiceChoice(stringResource(R.string.voice_language), profile.language,
        mapOf("" to auto, "ru" to Locale.forLanguageTag("ru").displayLanguage, "en" to Locale.ENGLISH.displayLanguage)) { save(profile.copy(language = it)) }
    if (offlineModels) {
        Recognition(language, profile) { save(profile.copy(input = it)) }
        if (options.checks(source)) BasicText(stringResource(R.string.edge_owner_required), style = Mono.copy(color = Palette.red))
    } else {
        val local = stringResource(R.string.edge_asr)
        val input = mapOf(InputEngine.Auto to auto, InputEngine.Android to android, InputEngine.GigaAM to local)
        VoiceChoice(stringResource(R.string.edge_listen), profile.input, input) { save(profile.copy(input = it)) }
        val ready = profile.asr(context, language) != null
        if (!ready && (profile.input == InputEngine.GigaAM || options.checks(source))) {
            BasicText(stringResource(R.string.edge_need_asr), style = Mono.copy(color = Palette.red))
        }
        val inputName = when {
            ready -> local
            profile.input == InputEngine.Auto && ParakeetModel.used(context, language) -> stringResource(R.string.edge_parakeet)
            profile.input == InputEngine.GigaAM -> stringResource(R.string.style_off)
            else -> android
        }
        BasicText(listOf(inputName, language.displayLanguage).joinToString(" · "), style = Mono.copy(color = Palette.muted))
    }
    fun probe() {
        sample = ""
        speaker.stop()
        test.start(false, quietStop = 1500, waitStop = 4500, command = false) { sample = it }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) probe() else test.error = missingPermission
    }
    LifecycleResumeEffect(test) { onPauseOrDispose { if (!test.awaitingSystemInput) test.cancel() } }
    DisposableEffect(test) { onDispose { test.cancel() } }
    val testLabel = if (offlineModels) R.string.voice_test_mic else R.string.edge_test
    BracketAction(stringResource(if (test.listening) R.string.voice_stop else testLabel), Palette.accent) {
        if (test.listening) test.stop()
        else if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) probe()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val status = if (test.listening) test.text.ifBlank { stringResource(R.string.edge_live) } else test.error ?: sample
    if (status.isNotBlank()) BasicText(status, style = Mono.copy(color = Palette.foreground))
    if (offlineModels) {
        Reading(language.language, profile) { save(profile.copy(output = it)) }
        if (profile.output == OutputEngine.Vits2 || profile.output == OutputEngine.Vits3) return
    } else {
        val output = mapOf(OutputEngine.Auto to auto, OutputEngine.Android to android,
            OutputEngine.Vits2 to stringResource(R.string.edge_male), OutputEngine.Vits3 to stringResource(R.string.edge_third))
        VoiceChoice(stringResource(R.string.edge_speak), profile.output, output) { save(profile.copy(output = it)) }
        val dir = profile.tts(context, language)
        val unavailable = dir == null && (profile.output == OutputEngine.Vits2 || profile.output == OutputEngine.Vits3)
        val engine = when {
            unavailable -> stringResource(R.string.style_off)
            dir != null && dir == EdgePack.Male.directory(context) -> output.getValue(OutputEngine.Vits2)
            dir != null -> output.getValue(OutputEngine.Vits3)
            profile.output == OutputEngine.Auto && speaker.supertonic(language.language) -> stringResource(R.string.edge_supertonic)
            else -> android
        }
        BasicText(listOf(engine, language.displayLanguage).joinToString(" · "), style = Mono.copy(color = if (unavailable) Palette.red else Palette.muted))
        if (unavailable) {
            BasicText(stringResource(R.string.edge_import_zip), style = Mono.copy(color = Palette.red))
            return
        }
    }
    val playLabel = if (offlineModels) R.string.voice_play_sample else R.string.edge_speak
    BracketAction(stringResource(if (speaker.speaking) R.string.voice_stop else playLabel), Palette.accent) {
        test.cancel()
        if (speaker.speaking) speaker.stop() else {
            val text = dev.omalauncher.system.AppLanguage.stringIn(context, language, R.string.voice_sample) ?: sampleText
            speaker.speakWith(text, profile)
        }
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun rememberOwnerConfirmation(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val ownerLabel = stringResource(R.string.edge_owner)
    val credential = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val action = pending
        pending = null
        if (result.resultCode == Activity.RESULT_OK && context.voiceUnlocked()) action?.invoke()
    }
    return { action ->
        val intent = context.getSystemService(KeyguardManager::class.java)
            .createConfirmDeviceCredentialIntent(ownerLabel, null)
        if (intent == null) Toast.makeText(context, R.string.edge_credential, Toast.LENGTH_LONG).show()
        else {
            pending = action
            credential.launch(intent)
        }
    }
}

@Composable
internal fun OwnerControls(speaker: Speaker, setup: Boolean) {
    val context = LocalContext.current
    val current = AssistantVoice.options(context)
    val confirm = rememberOwnerConfirmation()
    val assistant = stringResource(R.string.digital_assistant_title)
    SectionLabel(stringResource(R.string.edge_owner))
    VoiceChoice(stringResource(R.string.edge_scope), current.scope, mapOf(
        OwnerScope.Assistant to assistant,
        OwnerScope.Conversation to stringResource(R.string.edge_with_voice, assistant),
        OwnerScope.Everywhere to stringResource(R.string.edge_all),
    )) { scope ->
        val save = { AssistantVoice.save(context, current.copy(scope = scope)); Unit }
        if (current.protected) confirm(save) else save()
    }
    BasicText(stringResource(R.string.edge_risk), style = Mono.copy(color = Palette.muted))
    val bound = (setup || OwnerVoice.files.downloaded(context)) && current.binding.isNotBlank() && Profile.Speaker.exists(context)
    if (!bound) BasicText(listOf(assistant, stringResource(R.string.edge_owner_required)).joinToString(" · "), style = Mono.copy(color = Palette.muted))
    if (bound || current.protected) {
        val label = stringResource(if (current.protected) R.string.permissions_on else R.string.permissions_off, stringResource(R.string.edge_owner))
        BracketAction(label, if (current.protected) Palette.accent else Palette.muted) {
            confirm {
                speaker.stop()
                AssistantVoice.save(context, current.copy(protected = !current.protected))
            }
        }
    }
}

@Composable
internal fun WakeControls(enrolled: Boolean) {
    val context = LocalContext.current
    val options = AssistantVoice.options(context)
    val area = options.area
    VoiceChoice(stringResource(R.string.edge_area), area, mapOf(
        WakeArea.Home to stringResource(R.string.edge_home),
        WakeArea.Apps to stringResource(R.string.edge_background),
        WakeArea.Locked to stringResource(R.string.edge_locked),
    )) { AssistantVoice.save(context, options.copy(area = it)) }
    val enabled = AssistantVoice.wakeEnabled(context)
    val label = stringResource(if (enabled) R.string.permissions_on else R.string.permissions_off, stringResource(R.string.edge_wake))
    BracketAction(label, if (enabled) Palette.accent else Palette.muted) {
        AssistantVoice.setWakeEnabled(context, !enabled)
    }
    if (!enrolled || !enabled) return
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) AssistantVoice.setWakeEnabled(context, true)
        else Toast.makeText(context, R.string.prompt_speech_mic_permission, Toast.LENGTH_LONG).show()
    }
    val reason = WakeListening.unavailable(context, options)
    val error = if (reason != 0) reason else WakeListening.failure
    if (error == 0) {
        BasicText(stringResource(WakeListening.status), style = Mono.copy(color = Palette.foreground))
        return
    }
    BasicText(stringResource(error), style = Mono.copy(color = Palette.red))
    if (reason == 0 || reason == R.string.prompt_speech_mic_permission) {
        BracketAction(stringResource(R.string.edge_wake_start), Palette.accent) {
            if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) AssistantVoice.setWakeEnabled(context, true)
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
