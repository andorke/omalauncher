package dev.omalauncher.voice

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.util.Locale

enum class VoiceSource { Assistant, Voice, Home, Other }
internal enum class OwnerScope { Assistant, Conversation, Everywhere }
internal enum class WakeArea {
    Home, Apps, Locked;

    fun listens(home: Boolean, unlocked: Boolean) = when (this) {
        Home -> home && unlocked
        Apps -> unlocked
        Locked -> true
    }
}

enum class InputEngine { Auto, Android, GigaAM }
enum class OutputEngine { Auto, Android, Vits2, Vits3 }
internal enum class DeviceVoice { Android, Model, Off }

data class Engines(
    val input: InputEngine = InputEngine.Auto,
    val output: OutputEngine = OutputEngine.Auto,
    val language: String = "",
) {
    fun locale(default: Locale) = language.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag) ?: default

    internal fun recognitionChoice(enabled: Boolean) = when (input) {
        InputEngine.Auto -> if (enabled) DeviceVoice.Model else DeviceVoice.Android
        InputEngine.Android -> DeviceVoice.Android
        InputEngine.GigaAM -> DeviceVoice.Off
    }

    internal fun readingChoice(enabled: Boolean) = when (output) {
        OutputEngine.Auto -> if (enabled) DeviceVoice.Model else DeviceVoice.Android
        OutputEngine.Android -> DeviceVoice.Android
        OutputEngine.Vits2, OutputEngine.Vits3 -> DeviceVoice.Off
    }

    fun asr(context: Context, locale: Locale) = when (input) {
        InputEngine.Auto -> EdgePrefs.asr(context, locale)
        InputEngine.Android -> null
        InputEngine.GigaAM -> if (locale.language in setOf("ru", "en") && EdgeNative.available) EdgePack.Asr.directory(context) else null
    }

    fun tts(context: Context, locale: Locale) = when (output) {
        OutputEngine.Auto -> EdgePrefs.tts(context, locale)
        OutputEngine.Android -> null
        OutputEngine.Vits2, OutputEngine.Vits3 -> if (locale.language == "ru" && EdgeNative.available) {
            (if (output == OutputEngine.Vits2) EdgePack.Male else EdgePack.Third).directory(context)
        } else null
    }
}

internal data class VoiceOptions(
    val assistant: Engines = Engines(),
    val home: Engines = Engines(),
    val protected: Boolean = false,
    val scope: OwnerScope = OwnerScope.Everywhere,
    val area: WakeArea = WakeArea.Locked,
    val revision: Long = 0,
    val binding: String = "",
    val screenEpoch: Long = AssistantVoice.screenEpoch,
) {
    fun engines(source: VoiceSource) = when (source) {
        VoiceSource.Assistant -> assistant
        VoiceSource.Home, VoiceSource.Voice -> home
        VoiceSource.Other -> Engines()
    }

    fun checks(source: VoiceSource) = protected && when (source) {
        VoiceSource.Assistant -> true
        VoiceSource.Voice -> scope != OwnerScope.Assistant
        VoiceSource.Home -> scope == OwnerScope.Everywhere
        VoiceSource.Other -> false
    }
}

internal fun Context.voiceUnlocked() =
    getSystemService(PowerManager::class.java).isInteractive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked

internal class VoiceAttempt(private val snapshot: VoiceOptions, private val source: VoiceSource) {
    private var spent = false

    @Synchronized
    fun accept(current: VoiceOptions, unlocked: Boolean, matched: Boolean): Boolean {
        if (spent) return false
        spent = true
        return snapshot == current && unlocked && (!snapshot.checks(source) || matched)
    }
}

internal object AssistantVoice {
    @Volatile var screenEpoch = 0L
        private set
    private var speaker = java.lang.ref.WeakReference<Speaker>(null)

    fun audioStarted(current: Speaker) {
        speaker = java.lang.ref.WeakReference(current)
    }

    fun observeLock(context: Context) {
        androidx.core.content.ContextCompat.registerReceiver(context, object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                if (intent.action != android.content.Intent.ACTION_SCREEN_OFF) {
                    if (context.voiceUnlocked()) WakeListening.sync(context)
                    return
                }
                screenEpoch++
                AssistantAsr.clear()
                Speech.releaseForLock()
                if (options(context).protected) speaker.get()?.stop()
                if (!WakeListening.running) return
                if (options(context).area == WakeArea.Locked) {
                    WakeListening.pause()
                    WakeListening.resume()
                } else WakeListening.stop()
            }
        }, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF).apply {
            addAction(android.content.Intent.ACTION_USER_PRESENT)
            addAction(android.content.Intent.ACTION_SCREEN_ON)
        },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private var changes by mutableIntStateOf(0)
    private var failures = 0
    private var retryAt = 0L
    fun accepts(options: VoiceOptions, score: Double?): Boolean {
        if (android.os.SystemClock.elapsedRealtime() < retryAt) return false
        if (options.binding.isNotBlank() && OwnerVoice.matches(score)) {
            failures = 0
            return true
        }
        if (++failures >= 3) {
            retryAt = android.os.SystemClock.elapsedRealtime() + 5000
            failures = 0
        }
        return false
    }
    private fun store(context: Context) = context.getSharedPreferences("assistant-voice", Context.MODE_PRIVATE)

    internal fun readWake(raw: String?): Boolean = raw == null || Versioned.read(raw, 1) == true

    fun wakeEnabled(context: Context): Boolean {
        changes
        return readWake(store(context).getString("wake-enabled", null))
    }

    fun setWakeEnabled(context: Context, enabled: Boolean) {
        store(context).edit().putString("wake-enabled", Versioned.write(1, enabled)).apply()
        changes++
        WakeListening.sync(context)
    }

    fun options(context: Context): VoiceOptions {
        changes
        val prefs = store(context)
        if (!prefs.contains("settings")) return VoiceOptions(area = if (WakeListening.allowed(context)) WakeArea.Locked else WakeArea.Home)
        return runCatching {
            val json = Versioned.read(prefs.getString("settings", null), 1) as JSONObject
            fun engines(key: String) = json.getJSONObject(key).let {
                Engines(InputEngine.valueOf(it.getString("asr")), OutputEngine.valueOf(it.getString("tts")), it.getString("lang"))
            }
            VoiceOptions(engines("assistant"), engines("home"), json.getBoolean("owner"),
                OwnerScope.valueOf(json.getString("scope")), WakeArea.valueOf(json.getString("area")),
                json.getLong("revision"), json.getString("binding"))
        }.getOrElse { VoiceOptions(protected = true, revision = -1) }
    }

    fun save(context: Context, next: VoiceOptions): Boolean {
        fun Engines.json() = JSONObject().put("asr", input.name).put("tts", output.name).put("lang", language)
        val data = JSONObject().put("assistant", next.assistant.json()).put("home", next.home.json())
            .put("owner", next.protected).put("scope", next.scope.name).put("area", next.area.name)
            .put("revision", options(context).revision + 1).put("binding", next.binding)
        Speech.cancelActive()
        AssistantAsr.clear()
        speaker.get()?.stop()
        val ok = store(context).edit().putString("settings", Versioned.write(1, data)).commit()
        changes++
        WakeListening.sync(context)
        return ok
    }
}
