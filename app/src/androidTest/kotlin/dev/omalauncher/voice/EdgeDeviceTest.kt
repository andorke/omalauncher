package dev.omalauncher.voice

import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.Appearance
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.OmalauncherExpressiveTheme
import dev.omalauncher.ui.home.LauncherState
import dev.omalauncher.ui.home.PromptBar
import dev.omalauncher.ui.settings.EdgeArchivePicker
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class EdgeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun archivePickerStartsInGigaEdgeDownloads() {
        val intent = EdgeArchivePicker.createIntent(context, arrayOf("application/zip"))
        val uri = IntentCompat.getParcelableExtra(intent, DocumentsContract.EXTRA_INITIAL_URI, Uri::class.java)
        assertEquals("com.android.externalstorage.documents", uri?.authority)
        assertEquals("primary:Download/GigaEdge", DocumentsContract.getDocumentId(requireNotNull(uri)))
    }

    private fun load(pack: EdgePack): File {
        val zip = File(context.filesDir, "edge-${pack.key}.zip")
        assumeTrue(zip.isFile)
        if (pack.directory(context) == null) zip.inputStream().use { pack.install(context, it) }
        val dir = checkNotNull(pack.directory(context))
        assertTrue(runCatching { pack.install(context, "broken".byteInputStream()) }.isFailure)
        assertEquals(dir, pack.directory(context))
        return dir
    }

    @Test fun finalDictationUsesOneOptionalTextModel() = kotlinx.coroutines.runBlocking {
        assumeTrue(dev.omalauncher.BuildConfig.GIGA_EDITOR)
        val pack = EdgePack.Editor
        val previous = EdgePrefs.enabled(context, pack.key)
        val installed = pack.directory(context) != null
        try {
            val dir = load(pack)
            assertTrue(File(dir, "weights.gguf").isFile)
            assertNull(pack.download(context))
            EdgePrefs.set(context, pack.key, false)
            assertNull(DictationModel.edit(context, "Привет"))
            EdgePrefs.set(context, pack.key, true)
            val text = "Эээ, ну, ааа, открой вторую задачу."
            val before = android.os.Debug.getPss()
            repeat(31) { turn ->
                val start = SystemClock.elapsedRealtime()
                val output = DictationModel.edit(context, text)
                Log.i("EdgeDevice", "editor turn=$turn ms=${SystemClock.elapsedRealtime()-start} complete=${output != null}")
                if (turn == 0 && output == null) {
                    DictationModel.warm(context)
                    kotlinx.coroutines.delay(2500)
                }
                if (turn > 0 || output != null) assertEquals("Открой вторую задачу.", output)
            }
            assertEquals("Напомни мне в 16:30 позвонить Ване.", DictationModel.edit(context,
                "Напомни мне в пятнадцать, нет, в шестнадцать тридцать позвонить Ване."))
            Log.i("EdgeDevice", "editor pssDeltaKiB=${android.os.Debug.getPss() - before}")
            for (unchanged in listOf(
                "Сделай pull request в main и не трогай API.",
                "Пётр, не отправляй сообщение, просто открой чат.",
                "Мне нужны батарейки ААА.",
                "Сохрани дословно фразу «эээ, ааа», это пример для теста.",
            )) assertEquals(unchanged, DictationModel.edit(context, unchanged))
            val active = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                DictationModel.edit(context, text)
            }
            assertNull(DictationModel.edit(context, "Второй запрос"))
            EdgePrefs.set(context, pack.key, false)
            assertNull(active.await())
            EdgePrefs.set(context, pack.key, true)
            assertNull(DictationModel.edit(context, "Повтори. ".repeat(1000)))
            if (!installed) {
                pack.delete(context)
                assertFalse(DictationModel.enabled(context))
                assertNull(pack.directory(context))
            }
        } finally {
            EdgePrefs.set(context, pack.key, previous)
        }
    }

    @Test fun windowAndCommandCanArriveInEitherOrder() {
        val app = context.applicationContext as dev.omalauncher.App
        val options = AssistantVoice.options(context)
        assumeTrue(!options.protected)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val delivered = mutableListOf<String?>()
            val one = WakeHandoff(1, options, app)
            assertTrue(one.current())
            one.finish("one", null)
            one.attach { delivered.add(it) }
            one.finish("duplicate", null)
            one.attach { delivered.add(it) }
            val two = WakeHandoff(2, options, app)
            two.attach { delivered.add(it) }
            two.finish("two", null)
            val three = WakeHandoff(3, options, app)
            three.attach { delivered.add(it) }
            three.cancel()
            three.finish("late", null)
            assertEquals(listOf("one", "two", null), delivered)
        }
    }

    @Test fun backgroundListeningStopsAndDoesNotRestart() {
        assumeTrue(EdgeNative.available && WakeListening.allowed(context))
        assumeTrue(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        assumeTrue(!Profile.Wake.exists(context))
        load(EdgePack.Asr)
        val prefs = context.getSharedPreferences("edge-voice", android.content.Context.MODE_PRIVATE)
        val saved = prefs.getString("settings", null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(android.content.Intent(context, dev.omalauncher.MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as dev.omalauncher.MainActivity
        val stop = android.content.Intent(context, WakeService::class.java).setAction(WakeService.STOP)
        val options = context.getSharedPreferences("assistant-voice", android.content.Context.MODE_PRIVATE)
        val initial = options.getString("settings", null)
        val initialEnabled = options.getString("wake-enabled", null)
        assertTrue(dev.omalauncher.digitalassistant.vis.AssistantRoleHelper.isDefaultAssistant(context))
        fun awaitRunning(expected: Boolean) = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(10000) {
                androidx.compose.runtime.snapshotFlow { WakeListening.running && WakeListening.background }.first { it == expected }
            }
        }
        fun toggle(checked: Boolean) {
            fun tap(node: AccessibilityNodeInfo?): Boolean {
                if (node == null) return false
                if (node.isCheckable && node.isChecked == checked && node.isClickable) {
                    return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                return (0 until node.childCount).any { tap(node.getChild(it)) }
            }
            val automation = instrumentation.uiAutomation
            val until = SystemClock.uptimeMillis() + 5000
            while (SystemClock.uptimeMillis() < until) {
                if (tap(automation.rootInActiveWindow)) return
                SystemClock.sleep(120)
            }
            fail("Wake switch, checked=$checked, window=${automation.rootInActiveWindow?.packageName}")
        }
        try {
            instrumentation.runOnMainSync {
                options.edit().remove("wake-enabled").commit()
                EdgePrefs.set(context, "asr", true)
                assertTrue(AssistantVoice.save(context, VoiceOptions(area = WakeArea.Apps)))
                assertFalse(WakeListening.running || WakeListening.starting)
            }
            Profile.Wake.save(context, VoiceProfile("ома", List(10) { FloatArray(16 * 10) }))
            instrumentation.runOnMainSync {
                activity.setContent { dev.omalauncher.ui.home.WakeMenuRow() }
                WakeListening.sync(context)
                WakeListening.sync(context)
            }
            awaitRunning(true)
            toggle(true)
            awaitRunning(false)
            instrumentation.runOnMainSync {
                assertFalse(AssistantVoice.wakeEnabled(context))
                WakeListening.sync(context)
                assertFalse(WakeListening.starting)
            }
            toggle(false)
            awaitRunning(true)
            assertEquals(WakeArea.Apps, AssistantVoice.options(context).area)
            assertEquals("ома", Profile.Wake.load(context)?.word)
            instrumentation.runOnMainSync { context.startService(stop) }
            awaitRunning(false)
            instrumentation.runOnMainSync {
                assertFalse(AssistantVoice.wakeEnabled(context))
                assertTrue(AssistantVoice.save(context, AssistantVoice.options(context).copy(area = WakeArea.Locked)))
                WakeListening.sync(context)
                assertFalse(WakeListening.running || WakeListening.starting)
                AssistantVoice.setWakeEnabled(context, true)
            }
            awaitRunning(true)
            if (InstrumentationRegistry.getArguments().getString("screenOff") == "true") {
                val automation = instrumentation.uiAutomation
                fun shell(command: String) {
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
                }
                val epoch = AssistantVoice.screenEpoch
                try {
                    shell("input keyevent KEYCODE_SLEEP")
                    val until = SystemClock.uptimeMillis() + 10000
                    while (AssistantVoice.screenEpoch == epoch && SystemClock.uptimeMillis() < until) SystemClock.sleep(120)
                    assertTrue(AssistantVoice.screenEpoch > epoch)
                    SystemClock.sleep(1000)
                    assertFalse(context.voiceUnlocked())
                    assertTrue(WakeListening.running && WakeListening.background && !WakeListening.paused)
                } finally {
                    shell("input keyevent KEYCODE_WAKEUP")
                    shell("wm dismiss-keyguard")
                }
                val until = SystemClock.uptimeMillis() + 10000
                while (!context.voiceUnlocked() && SystemClock.uptimeMillis() < until) SystemClock.sleep(120)
                assertTrue(context.voiceUnlocked())
                awaitRunning(true)
            }
            instrumentation.runOnMainSync {
                WakeListening.stop()
                WakeListening.sync(context)
            }
            awaitRunning(true)
            instrumentation.runOnMainSync {
                assertTrue(AssistantVoice.save(context, AssistantVoice.options(context).copy(area = WakeArea.Home)))
                WakeListening.homeVisible(context, true)
                assertTrue(WakeListening.running && !WakeListening.background)
                WakeListening.homeVisible(context, false)
                assertFalse(WakeListening.running)
                WakeListening.homeVisible(context, true)
                assertTrue(WakeListening.running && !WakeListening.background)
            }
        } finally {
            instrumentation.runOnMainSync {
                WakeListening.stop()
                context.stopService(stop)
                options.edit().putString("settings", initial).putString("wake-enabled", initialEnabled).commit()
                activity.finish()
                prefs.edit().putString("settings", saved).apply()
            }
            Profile.Wake.delete(context)
        }
    }

    @Test fun recordingStopsWithoutWaitingForTheDecoder() {
        assumeTrue(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        val mic = android.media.AudioRecord(
            android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
            android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_FLOAT, 192000,
        )
        val recording = RecordingStop()
        try {
            val cancelled = RecordingStop()
            cancelled.request()
            assertFalse(cancelled.start(mic))
            assertTrue(recording.start(mic))
            val started = SystemClock.elapsedRealtime()
            recording.request()
            recording.request()
            while (mic.recordingState == android.media.AudioRecord.RECORDSTATE_RECORDING &&
                SystemClock.elapsedRealtime() - started < 1000) SystemClock.sleep(4)
            assertEquals(android.media.AudioRecord.RECORDSTATE_STOPPED, mic.recordingState)
            Log.i("EdgeDeviceTest", "AudioRecord stopped in ${SystemClock.elapsedRealtime() - started} ms")
            assertFalse(recording.start(mic))
        } finally {
            recording.release(mic)
        }
    }

    @Test fun microphoneTransferAndRollback() {
        assumeTrue(EdgeNative.available)
        assumeTrue(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        load(EdgePack.Asr)
        load(EdgePack.Male)
        val prefs = context.getSharedPreferences("edge-voice", android.content.Context.MODE_PRIVATE)
        val saved = prefs.getString("settings", null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(android.content.Intent(context, dev.omalauncher.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        fun awaitMic(speech: Speech) = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(15000) {
                androidx.compose.runtime.snapshotFlow { !speech.preparing || !speech.listening }.first { it }
            }
        }
        val called = java.util.concurrent.atomic.AtomicInteger()
        val done = CountDownLatch(1)
        lateinit var one: Speech
        lateinit var two: Speech
        try {
            instrumentation.runOnMainSync {
                EdgePrefs.set(context, "asr", true)
                EdgePrefs.set(context, "voice_2", true)
                val locale = java.util.Locale.forLanguageTag("ru")
                assertNotNull(EdgePrefs.tts(context, locale))
                assertNull(EdgePrefs.asr(context, java.util.Locale.JAPAN))
                EdgePrefs.set(context, "voice_2", false)
                assertNull(EdgePrefs.tts(context, locale))
                one = Speech(context, VoiceSource.Assistant) { locale }
                two = Speech(context) { locale }
                assertTrue(one.available)
                one.start(true) { called.incrementAndGet() }
            }
            awaitMic(one)
            instrumentation.runOnMainSync {
                assertTrue(one.listening)
                one.erase()
                two.start(true) { done.countDown() }
                assertFalse(one.listening)
            }
            awaitMic(two)
            instrumentation.runOnMainSync {
                assertTrue(two.listening)
                assertFalse(two.preparing)
                two.stop()
            }
            assertTrue(done.await(10, TimeUnit.SECONDS))
            assertNull(two.error)
            assertEquals(0, called.get())
        } finally {
            instrumentation.runOnMainSync {
                Speech.cancelActive()
                activity.finish()
                prefs.edit().putString("settings", saved).apply()
            }
        }
    }

    @Test fun offlineVolume() {
        assumeTrue(EdgeNative.available)
        assumeTrue(android.provider.Settings.Global.getInt(context.contentResolver, "airplane_mode_on", 0) == 1)
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val stream = android.media.AudioManager.STREAM_MUSIC
        val initial = audio.getStreamVolume(stream)
        val max = audio.getStreamMaxVolume(stream)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        lateinit var runtime: dev.omalauncher.Runtime
        instrumentation.runOnMainSync { runtime = (context.applicationContext as dev.omalauncher.App).runtime }
        val previous = EdgePrefs.enabled(context, "commands")
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
        val tab = runtime.agentHub.activeTab
        val before = tab?.queue?.toList()
        try {
            audio.setStreamVolume(stream, Math.round(max * 0.6f), 0)
            instrumentation.runOnMainSync {
                EdgePrefs.set(context, "commands", true)
                assertFalse(runtime.bootstrap.rootfsReady)
                assertTrue(runtime.routeVoice(context, scope, "тише на двадцать"))
            }
            SystemClock.sleep(1200)
            assertEquals(Math.round(max * 0.4f), audio.getStreamVolume(stream))
            assertEquals(before, tab?.queue?.toList())
            assertFalse(runtime.bootstrap.rootfsReady)
        } finally {
            audio.setStreamVolume(stream, initial, 0)
            EdgePrefs.set(context, "commands", previous)
        }
    }

    @Test fun streamingWakeCostOnIdenticalProfiles() {
        val audio = FloatArray(24 * 512) { i -> (kotlin.math.sin(i * 0.1 + (i / 512) * 0.14) * 0.1).toFloat() }
        val frames = audio.asList().chunked(512).map { WakeTemplates.frame(it.toFloatArray()) }
        val samples = List(10) { WakeTemplates.template(audio) }
        val matcher = WakeTemplateMatcher(samples)
        fun measure(streaming: Boolean): Long {
            val start = android.os.Debug.threadCpuTimeNanos()
            repeat(20) {
                matcher.clear()
                val prefix = mutableListOf<FloatArray>()
                var hits = 0
                for (frame in frames) {
                    prefix.add(frame)
                    if (streaming) {
                        if (matcher.push(frame) && prefix.size % 2 == 0) hits++
                    } else if (prefix.size % 2 == 0 && samples.count { WakeTemplates.matches(it, prefix) } >= 2) hits++
                }
                assertEquals(5, hits)
            }
            return android.os.Debug.threadCpuTimeNanos() - start
        }
        measure(false)
        measure(true)
        val before = List(3) { measure(false) }.sorted()[1]
        val after = List(3) { measure(true) }.sorted()[1]
        InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
            putString("wakeCost", "baseline_ns=$before streaming_ns=$after profiles=10 frames=24 repeats=20")
        })
    }

    @Test fun trainingWithBackgroundNoiseReachesBothModels() {
        assumeTrue(EdgeNative.available && OwnerVoice.files.downloaded(context))
        val asr = load(EdgePack.Asr)
        EdgeNative.synth(load(EdgePack.Male)).use { voice ->
            fun record(kind: Profile, text: String): FloatArray {
                val audio = mutableListOf<Float>()
                voice.play(text) { audio.addAll(it.asList()) }
                val noise = kotlin.random.Random(16)
                return trainingSample(kind) { accept ->
                    val samples = audio.size / 3 * 2
                    for (start in -32 * 512 until samples + 32 * 512 step 512) {
                        val chunk = FloatArray(512) { i ->
                            val index = start + i
                            val value = if (index in 0 until samples) audio[index * 3 / 2] else 0f
                            value + (noise.nextFloat() - 0.5f) * 0.016f
                        }
                        if (!accept(chunk)) break
                    }
                }
            }

            val word = record(Profile.Wake, "Ома")
            val heard = transcribeSample(asr, word).trim().trimEnd('.', '?', '!', ',')
            assertTrue("Unexpected wake word: $heard", heard.length in 2..40 && heard.all(Char::isLetter))
            val template = WakeTemplates.template(word)
            assertTrue(template.isNotEmpty())
            val command = record(Profile.Speaker, "Убавь громкость на двадцать процентов")
            val profile = VoiceProfile(heard, List(10) { template })
            fun listen(pause: Int) {
                val stream = word + FloatArray(pause) + command + FloatArray(32000)
                val triggers = java.util.concurrent.atomic.AtomicInteger()
                var peak = 0f
                var candidate = false
                val result = WakeListening.detect(context, asr, profile, VoiceOptions(), { true }, true,
                    prepareCall = { candidate = true; false },
                    record = { consume ->
                        for (i in 0..stream.size - 512 step 512) {
                            if (pause > 0 && i == word.size + (pause / 512) * 512) assertEquals(1, triggers.get())
                            if (!consume(stream.copyOfRange(i, i + 512))) break
                        }
                    },
                    progress = { level, _ ->
                        assertEquals(1, triggers.get())
                        peak = maxOf(peak, level)
                    },
                ) { triggers.incrementAndGet() }
                assertEquals("pause=$pause matched=$candidate samples=${word.size}", 1, triggers.get())
                if (pause > 0) assertTrue("No voice activity after wake word, peak=$peak", peak > 0.05f)
                val text = result.first.orEmpty()
                assertTrue("Missing command after wake word", text.contains("громк", ignoreCase = true))
                assertNull(WakeTemplates.command(text, heard))
            }
            listen(24000)
            listen(0)
            fun locked(stream: FloatArray, expected: Int, commandExpected: Boolean) {
                val triggers = java.util.concurrent.atomic.AtomicInteger()
                val result = WakeListening.detect(context, asr, profile, VoiceOptions(), { true }, false,
                    record = { consume ->
                        for (i in 0..stream.size - 512 step 512) {
                            if (!consume(stream.copyOfRange(i, i + 512))) break
                        }
                    },
                    prepareCall = { true },
                ) { triggers.incrementAndGet() }
                assertEquals(expected, triggers.get())
                if (commandExpected) assertTrue(result.first.orEmpty().contains("громк", ignoreCase = true))
                else assertNull(result.first)
            }
            val quiet = FloatArray(24000)
            locked(quiet + quiet, 0, false)
            locked(command + quiet, 0, false)
            locked(word + quiet, 1, false)
            locked(word + command + quiet, 1, true)
            val steady = FloatArray(512 * 90) { k -> (kotlin.math.sin(k * 0.25) * 0.008).toFloat() }
            locked(steady + quiet, 0, false)
            val soft = FloatArray(word.size) { word[it] * 0.45f }
            locked(quiet + soft + quiet, 1, false)
            val phrase = record(Profile.Speaker, "Сегодня хорошая погода")
            assertTrue(OwnerVoice.vector(context, phrase).isNotEmpty())
        }
    }

    @Test fun independentChoicesAndSpeakerFilter() {
        assumeTrue(EdgeNative.available && OwnerVoice.files.downloaded(context))
        assumeTrue(Profile.entries.none { it.exists(context) })
        val prefs = context.getSharedPreferences("assistant-voice", android.content.Context.MODE_PRIVATE)
        val initial = prefs.getString("settings", null)
        val assistant = Engines(InputEngine.GigaAM, OutputEngine.Vits3, "ru")
        val home = Engines(InputEngine.Android, OutputEngine.Vits2, "ru")
        val instruments = InstrumentationRegistry.getInstrumentation()
        val ru = java.util.Locale.forLanguageTag("ru")
        val owner = OwnerVoice.binding()
        val one = load(EdgePack.Male)
        val two = load(EdgePack.Third)
        assertEquals(load(EdgePack.Asr), assistant.asr(context, ru))
        assertEquals(two, assistant.tts(context, ru))
        assertNull(home.asr(context, ru))
        assertEquals(one, home.tts(context, ru))
        assertNull(home.tts(context, java.util.Locale.ENGLISH))
        fun synth(voice: EdgeSynth, phrase: String): FloatArray {
            val audio = mutableListOf<Float>()
            voice.play(phrase) { audio.addAll(it.asList()) }
            return FloatArray(audio.size * 16000 / voice.rate) { audio[it * voice.rate / 16000] }
        }
        try {
            instruments.runOnMainSync {
                assertTrue(AssistantVoice.save(context, VoiceOptions(assistant, home, true, binding = owner)))
            }
            val saved = AssistantVoice.options(context)
            assertEquals(assistant, saved.assistant)
            assertEquals(home, saved.home)
            assertEquals(OwnerScope.Everywhere, saved.scope)
            assertTrue(saved.protected)
            val check = "Убавь громкость на двадцать процентов"
            EdgeNative.synth(one).use { voice ->
                val refs = listOf("Завтра на улице будет тепло", "Найди мне расписание поездов", "Сегодня хорошая погода")
                    .map { OwnerVoice.vector(context, synth(voice, it)) }
                Profile.Speaker.save(context, VoiceProfile(owner, refs))
                val sample = synth(voice, check)
                assertNull(OwnerVoice.score(context, sample, "stale"))
                assertNull(OwnerVoice.score(context, FloatArray(24000), owner))
                assertTrue("new phrase by enrolled voice", OwnerVoice.matches(OwnerVoice.score(context, sample, owner)))
            }
            EdgeNative.synth(two).use { voice ->
                val sample = synth(voice, check)
                val different = OwnerVoice.score(context, sample, owner)
                assertNotNull(different)
                assertFalse("same command by different voice", OwnerVoice.matches(different))
            }
            prefs.edit().putString("settings", "{").commit()
            assertTrue(AssistantVoice.options(context).protected)
            assertEquals("", AssistantVoice.options(context).binding)
        } finally {
            Profile.Speaker.delete(context)
            prefs.edit().putString("settings", initial).commit()
        }
    }

    @Test fun isolatedProfiles() {
        assumeTrue(EdgeNative.available && OwnerVoice.files.downloaded(context))
        assumeTrue(Profile.entries.none { it.exists(context) })
        val audio = mutableListOf<Float>()
        EdgeNative.synth(load(EdgePack.Male)).use { voice ->
            voice.play("Проверка голосового профиля на телефоне") { audio.addAll(it.asList()) }
        }
        val pcm = FloatArray(audio.size / 3 * 2) { audio[it * 3 / 2] }
        val embedding = OwnerVoice.vector(context, pcm)
        val sample = WakeTemplates.template(pcm.copyOfRange(5120, 15360))
        val frames = sample.asList().chunked(16) { it.toFloatArray() }
        assertTrue(WakeTemplates.matches(sample, frames))
        assertEquals("тише на двадцать", WakeTemplates.command("Ома, тише на двадцать", "ома"))
        assertNull(WakeTemplates.command("Омар, тише на двадцать", "ома"))
        assertNull(WakeTemplates.command("Ома", "ома"))
        try {
            Profile.Speaker.save(context, VoiceProfile("", List(3) { embedding }))
            Profile.Wake.save(context, VoiceProfile("ома", List(10) { sample }))
            assertEquals(1.0, OwnerVoice.compare(checkNotNull(Profile.Speaker.load(context)), embedding), 0.001)
            Profile.Speaker.delete(context)
            assertNull(Profile.Speaker.load(context))
            assertEquals("ома", Profile.Wake.load(context)?.word)
        } finally {
            Profile.entries.forEach { it.delete(context) }
        }
        assertNull(Profile.Wake.load(context))
    }

    @Test fun commands() {
        assumeTrue(EdgeNative.available)
        val command = "тише на двадцать"
        val expected = QuickAction.Volume(-20, true)
        assertEquals(expected, VoiceGrammar.parse(command, native = true))
        val start = SystemClock.elapsedRealtimeNanos()
        repeat(30) { assertEquals(expected, VoiceGrammar.parse(command, native = true)) }
        Log.i("EdgeDevice", "routeUs=${(SystemClock.elapsedRealtimeNanos() - start) / 30000}")
        for (sample in listOf("пауза", "громкость 40", "шумодав", "не включай шумодав", "открой телегу", "когда будильник", "пауза и позвони", "статус прокси")) {
            assertEquals(VoiceGrammar.parse(sample), VoiceGrammar.parse(sample, native = true))
        }
    }

    @Test fun bargeInAfterLongSilenceKeepsTheWholeCommandAndRejectsPlayback() {
        assumeTrue(EdgeNative.available)
        val dir = load(EdgePack.Asr)
        val phrase = "Сделай музыку тише на двадцать процентов."
        val chunks = mutableListOf<Float>()
        EdgeNative.synth(load(EdgePack.Male)).use { voice -> voice.play(phrase) { chunks.addAll(it.asList()) } }
        val samples = FloatArray(chunks.size * 2 / 3) { chunks[it * 3 / 2] }
        val reference = transcribeSample(dir, samples)
        assertTrue(reference.isNotBlank())
        val stream = FloatArray(16000 * 7) + samples + FloatArray(32000)
        fun capture(reading: Readout): Pair<Int, String> {
            val done = CountDownLatch(1)
            var cuts = 0
            var command = ""
            val active = EdgeCapture(context, dir, collect = false, enhance = false, readout = reading,
                onInterrupt = { cuts++ }, compare = false, onLevel = { _, _ -> }, onText = {},
                onEnd = { text, _, _ -> command = text; done.countDown() },
                record = { _, echo, consume ->
                    check(echo)
                    for (i in 0..stream.size - 512 step 512) {
                        if (!consume(stream.copyOfRange(i, i + 512))) break
                    }
                })
            active.start()
            assertTrue(done.await(40, TimeUnit.SECONDS))
            return cuts to command
        }
        val (cuts, heard) = capture(Readout(true).apply { append("Сегодня хорошая погода.") })
        assertEquals(1, cuts)
        assertEquals(reference.trim().substringBefore(' '), heard.trim().substringBefore(' '))
        assertTrue(heard.contains("музык", ignoreCase = true))
        assertEquals(0 to "", capture(Readout(true).apply { append(phrase); append(reference) }))
    }

    @Test fun repeatedDictationPublishesWordsBeforeStop() = streamingDictation(false)

    @Test fun editorWarmsAfterTheFirstPartialAndPreservesStreaming() {
        assumeTrue(dev.omalauncher.BuildConfig.GIGA_EDITOR)
        load(EdgePack.Editor)
        val previous = EdgePrefs.enabled(context, EdgePack.Editor.key)
        try {
            EdgePrefs.set(context, EdgePack.Editor.key, true)
            streamingDictation(true)
        } finally {
            EdgePrefs.set(context, EdgePack.Editor.key, previous)
        }
    }

    private fun streamingDictation(edit: Boolean) {
        assumeTrue(EdgeNative.available)
        val dir = load(EdgePack.Asr)
        val pcm = mutableListOf<Float>()
        EdgeNative.synth(load(EdgePack.Male)).use { voice ->
            voice.play("Сделай музыку тише на двадцать процентов.") { pcm.addAll(it.asList()) }
        }
        val stream = FloatArray(pcm.size * 2 / 3) { pcm[it * 3 / 2] } + FloatArray(8000)
        AssistantAsr.clear()
        if (edit) AssistantAsr.load(context, dir, true) { _, _, _ -> }.get(30, TimeUnit.SECONDS).close()
        repeat(3) { turn ->
            val start = SystemClock.elapsedRealtime()
            val done = CountDownLatch(1)
            var speech = -1L
            var first = -1L
            var stop = -1L
            var result = ""
            val capture = EdgeCapture(context, dir, collect = true, enhance = false, readout = null, onInterrupt = null,
                assistant = turn == 0, reuseDecoder = true,
                compare = false, onLevel = { _, _ -> },
                onText = {
                    if (first < 0 && it.isNotBlank()) {
                        first = SystemClock.elapsedRealtime()
                        if (edit) DictationModel.warm(context)
                    }
                },
                onEnd = { text, _, _ -> result = text; done.countDown() },
                record = { _, _, accept ->
                    for (i in 0..stream.size - 512 step 512) {
                        val block = stream.copyOfRange(i, i + 512)
                        val due = start + (i + 512) / 16
                        SystemClock.sleep((due - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                        if (speech < 0 && block.energy() >= .012f) speech = SystemClock.elapsedRealtime()
                        if (!accept(block)) break
                    }
                    stop = SystemClock.elapsedRealtime()
                })
            capture.start()
            assertTrue(done.await(40, TimeUnit.SECONDS))
            val end = SystemClock.elapsedRealtime()
            Log.i("EdgeDevice", "turn=$turn speechMs=${speech-start} firstMs=${first-start} delayMs=${first-speech} stopMs=${end-stop}")
            assertTrue(speech >= start && first in speech until stop)
            assertTrue(result.trimStart().startsWith("сделай", ignoreCase = true))
            assertTrue(result.contains("музык", ignoreCase = true))
            assertTrue(result.contains("процент", ignoreCase = true) || result.contains("%"))
            if (edit) {
                assertFalse(capture.needsReview)
                val output = kotlinx.coroutines.runBlocking { DictationModel.edit(context, result) }
                Log.i("EdgeDevice", "fromV4 turn=$turn editMs=${SystemClock.elapsedRealtime() - end} complete=${output != null}")
                if (turn > 0) assertNotNull(output)
                if (output != null) {
                    assertTrue(output.contains("музык", ignoreCase = true))
                    assertTrue(output.contains("тише", ignoreCase = true))
                    assertTrue(output.contains("20") || output.contains("двадцать", ignoreCase = true))
                }
            }
        }
    }

    @Test fun cancelledAssistantDoesNotLeakIntoNextDictation() {
        assumeTrue(EdgeNative.available)
        val dir = load(EdgePack.Asr)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        val events = mutableListOf<String>()
        AssistantAsr.clear()
        val cancelled = EdgeCapture(context, dir, collect = true, enhance = false, readout = null, onInterrupt = null,
            assistant = true, compare = false, onLevel = { _, _ -> }, onText = { events.add("old") },
            onEnd = { _, _, _ -> events.add("cancelled") },
            record = { _, _, accept ->
                accept(FloatArray(512) { .1f })
                entered.countDown()
                release.await(5, TimeUnit.SECONDS)
            })
        cancelled.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        cancelled.cancel()
        release.countDown()
        EdgeCapture(context, dir, collect = true, enhance = false, readout = null, onInterrupt = null,
            assistant = true, compare = false, onLevel = { _, _ -> }, onText = { if (it.isNotBlank()) events.add("unexpected") },
            onEnd = { text, error, _ -> events.add(error ?: text); done.countDown() },
            record = { _, _, accept ->
                accept(FloatArray(512) { .1f })
                repeat(140) { accept(FloatArray(512)) }
            }).start()
        assertTrue(done.await(40, TimeUnit.SECONDS))
        assertEquals(listOf(""), events)
    }

    @Test fun manualDictationCollectsBothSidesOfALongPause() {
        assumeTrue(EdgeNative.available)
        val dir = load(EdgePack.Asr)
        val chunks = mutableListOf<Float>()
        EdgeNative.synth(load(EdgePack.Male)).use { voice ->
            voice.play("Сделай музыку тише.") { chunks.addAll(it.asList()) }
            chunks.addAll(FloatArray(24000 * 6).asList())
            voice.play("На двадцать процентов.") { chunks.addAll(it.asList()) }
        }
        val stream = FloatArray(chunks.size * 2 / 3) { chunks[it * 3 / 2] } + FloatArray(24000)
        val completed = CountDownLatch(1)
        val previews = mutableListOf<String>()
        var result = ""
        var blocks = 0
        EdgeCapture(context, dir, collect = true, enhance = false, readout = null, onInterrupt = null,
            assistant = true, compare = false, onLevel = { _, _ -> }, onText = { previews.add(it) },
            onEnd = { text, _, _ -> result = text; completed.countDown() },
            record = { _, _, accept ->
                for (i in 0..stream.size - 512 step 512) {
                    if (!accept(stream.copyOfRange(i, i + 512))) break
                    blocks++
                }
            }).start()
        assertTrue(completed.await(40, TimeUnit.SECONDS))
        assertEquals(stream.size / 512, blocks)
        assertTrue(previews.any { it.contains("музык", ignoreCase = true) })
        assertTrue(result.contains("музык", ignoreCase = true))
        assertTrue(result.contains("процент", ignoreCase = true) || result.contains("%"))
    }

    @Test fun photoAndCaptionStayWithTheirOriginalChat() = kotlinx.coroutines.runBlocking {
        val runtime = (context.applicationContext as dev.omalauncher.App).runtime
        val first = AgentTab("first", "First", "test", "/root")
        val second = AgentTab("second", "Second", "test", "/root")
        val image = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                val store = runtime.deckAttachments(first)
                first.draft = "caption"
                second.draft = "other"
                val other = runtime.deckAttachments(second)
                assertTrue(store.importBitmap(image, "test"))
                first.draft = ""
                assertTrue(dev.omalauncher.ui.home.resolvePromptCanSend(first.draft, store.items.size, false, "send"))
                assertFalse(dev.omalauncher.ui.home.resolvePromptCanSend(first.draft, store.items.size, true, "send"))
                assertEquals("other", second.draft)
                assertTrue(other.items.isEmpty())
                assertSame(store, runtime.deckAttachments(first))
                val photo = (store.items.single() as DeckAttachment.Image).hostFile
                assertTrue(photo.isFile)
                first.discardAttachments()
                assertFalse(photo.exists())
                assertTrue(store.discarded)
                assertTrue(runtime.deckAttachments(first).items.isEmpty())
            }
        } finally {
            first.discardAttachments()
            second.discardAttachments()
            image.recycle()
        }
    }

    @Test fun homeDictationKeepsTheDraftUntilExplicitSend() {
        assumeTrue(EdgeNative.available)
        load(EdgePack.Asr)
        val inst = InstrumentationRegistry.getInstrumentation()
        val prefs = context.getSharedPreferences("edge-voice", android.content.Context.MODE_PRIVATE)
        val saved = prefs.getString("settings", null)
        val savedStyle = LauncherStyle.style
        val activity = inst.startActivitySync(android.content.Intent(context, dev.omalauncher.MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as dev.omalauncher.MainActivity
        val runtime = (context.applicationContext as dev.omalauncher.App).runtime
        val state = LauncherState().apply { agentDeckActive = true }
        val tab = runtime.agentHub.activeTab
        val before = tab?.draft
        val automation = inst.uiAutomation
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) find(node.getChild(i), label)?.let { return it }
            return null
        }
        fun button(id: Int): AccessibilityNodeInfo {
            val label = activity.getString(id)
            val deadline = SystemClock.uptimeMillis() + 5000
            do {
                inst.waitForIdleSync()
                if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
                find(automation.rootInActiveWindow, label)?.let { return it }
                SystemClock.sleep(60)
            } while (SystemClock.uptimeMillis() < deadline)
            error("Missing control $label")
        }
        try {
            inst.runOnMainSync {
                EdgePrefs.set(context, "asr", true)
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            PromptBar(runtime, state)
                        }
                    }
                }
            }
            for (appearance in Appearance.entries) {
                for (draft in listOf("", "первое слово")) {
                    inst.runOnMainSync {
                        LauncherStyle.style = savedStyle.with(Style.APPEARANCE, appearance.id)
                        if (tab == null) state.query = draft else tab.draft = draft
                    }
                    if (draft.isNotEmpty()) button(dev.omalauncher.R.string.deck_clear_text)
                    inst.waitForIdleSync()
                    val micLabel = activity.getString(dev.omalauncher.R.string.edge_wake_start)
                    if (draft.isEmpty()) {
                        val mic = button(dev.omalauncher.R.string.edge_wake_start)
                        assertTrue(mic.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    } else {
                        assertNull(find(automation.rootInActiveWindow, micLabel))
                        inst.runOnMainSync { state.promptRequest = dev.omalauncher.ui.home.PromptRequest.Listen }
                    }
                    val stop = button(dev.omalauncher.R.string.voice_stop)
                    val send = button(dev.omalauncher.R.string.voice_send)
                    val left = Rect().also(stop::getBoundsInScreen)
                    val right = Rect().also(send::getBoundsInScreen)
                    assertTrue("Stop must stay on the left", left.width() > 0 && left.right < right.left)
                    assertTrue(stop.isEnabled && stop.isClickable)
                    assertFalse("Silence cannot send an existing draft", send.isEnabled)
                    SystemClock.sleep(650)
                    assertTrue(Speech.busy())
                    assertEquals(draft, tab?.draft ?: state.query)
                    val start = SystemClock.uptimeMillis()
                    assertTrue(stop.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    if (draft.isEmpty()) {
                        val mic = button(dev.omalauncher.R.string.edge_wake_start)
                        assertTrue(Rect().also(mic::getBoundsInScreen).centerX() > left.right)
                    } else {
                        button(dev.omalauncher.R.string.deck_clear_text)
                        assertNull(find(automation.rootInActiveWindow, micLabel))
                    }
                    Log.i("EdgeDevice", "home=$appearance filled=${draft.isNotEmpty()} stopToEditorMs=${SystemClock.uptimeMillis() - start}")
                    val until = SystemClock.uptimeMillis() + 3000
                    while (Speech.busy() && SystemClock.uptimeMillis() < until) SystemClock.sleep(40)
                    assertFalse(Speech.busy())
                    assertEquals(draft, tab?.draft ?: state.query)
                }
            }
        } finally {
            inst.runOnMainSync {
                Speech.cancelActive()
                LauncherStyle.style = savedStyle
                if (tab != null && before != null) tab.draft = before
                prefs.edit().putString("settings", saved).apply()
                activity.finish()
            }
        }
    }

    @Test fun agentDeckStopsCurrentSpeechAndClearsQueuedSpeech() {
        assumeTrue(EdgeNative.available)
        load(EdgePack.Third)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(android.content.Intent(context, dev.omalauncher.MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as dev.omalauncher.MainActivity
        val runtime = (context.applicationContext as dev.omalauncher.App).runtime
        val speaker = runtime.speaker
        val savedStyle = LauncherStyle.style
        val tab = runtime.agentHub.activeTab
        val draft = tab?.draft
        val automation = instrumentation.uiAutomation
        val label = activity.getString(dev.omalauncher.R.string.deck_action_stop_speak)
        fun find(node: AccessibilityNodeInfo?, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            if (node == null || match(node)) return node
            for (i in 0 until node.childCount) find(node.getChild(i), match)?.let { return it }
            return null
        }
        fun stopButton() = find(automation.rootInActiveWindow) { it.contentDescription?.toString() == label || it.text?.toString() == label }
        val state = LauncherState().apply { agentDeckActive = true }
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    OmalauncherExpressiveTheme {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            PromptBar(runtime, state)
                        }
                    }
                }
            }
            for (appearance in Appearance.entries) {
                instrumentation.runOnMainSync {
                    LauncherStyle.style = savedStyle.with(Style.APPEARANCE, appearance.id)
                    repeat(2) { speaker.speakWith("Сегодня хорошая погода. ".repeat(4), Engines(output = OutputEngine.Vits3, language = "ru"), reply = true) }
                }
                val until = SystemClock.uptimeMillis() + 12000
                while (SystemClock.uptimeMillis() < until && (speaker.amplitude <= 0 || state.barHeight == 0 || stopButton() == null)) {
                    SystemClock.sleep(120)
                }
                assertTrue("Missing bar in $appearance", state.barHeight > 0)
                assertTrue("No active speech in $appearance", speaker.speaking && speaker.amplitude > 0)
                val field = checkNotNull(find(automation.rootInActiveWindow) { it.isEditable })
                val args = android.os.Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, appearance.id)
                }
                assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                instrumentation.waitForIdleSync()
                val height = state.barHeight
                val button = checkNotNull(stopButton()) { "Missing stop button in $appearance" }
                val bounds = Rect().also(button::getBoundsInScreen)
                val input = Rect().also(field::getBoundsInScreen)
                assertTrue("Stop $bounds must be in the input row $input", bounds.centerY() in input.top until input.bottom)
                assertFalse(Rect.intersects(bounds, input))
                val tap = automation.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
                android.os.ParcelFileDescriptor.AutoCloseInputStream(tap).use { it.readBytes() }
                val stoppedBy = SystemClock.uptimeMillis() + 2000
                while (SystemClock.uptimeMillis() < stoppedBy && (speaker.speaking || stopButton() != null)) {
                    SystemClock.sleep(80)
                }
                instrumentation.waitForIdleSync()
                assertFalse("Speech still playing in $appearance", speaker.speaking)
                assertNull(speaker.readout)
                assertNull("Stop button still visible in $appearance", stopButton())
                assertEquals(height, state.barHeight)
                assertEquals(appearance.id, tab?.draft ?: state.query)
                val clear = context.getString(dev.omalauncher.R.string.deck_clear_text)
                instrumentation.waitForIdleSync()
                automation.waitForIdle(250, 3000)
                if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
                val erase = checkNotNull(find(automation.rootInActiveWindow) { it.contentDescription?.toString() == clear })
                val clearBounds = Rect().also(erase::getBoundsInScreen)
                assertTrue("Clear button is unavailable in $appearance", erase.isClickable && erase.isEnabled)
                assertTrue(clearBounds.width() > 0 && clearBounds.height() > 0)
                val clearTap = automation.executeShellCommand("input tap ${clearBounds.centerX()} ${clearBounds.centerY()}")
                android.os.ParcelFileDescriptor.AutoCloseInputStream(clearTap).use { it.readBytes() }
                instrumentation.waitForIdleSync()
                val clearedBy = SystemClock.uptimeMillis() + 2000
                fun clearButton() = find(automation.rootInActiveWindow) { it.contentDescription?.toString() == clear }
                while (SystemClock.uptimeMillis() < clearedBy && clearButton() != null) SystemClock.sleep(80)
                assertEquals("", runtime.agentHub.activeTab?.draft ?: state.query)
                assertNull("Clear button in $appearance after erasing draft. Field size: ${find(automation.rootInActiveWindow) { it.isEditable }?.text?.length}", clearButton())
            }
        } finally {
            instrumentation.runOnMainSync {
                speaker.stop()
                LauncherStyle.style = savedStyle
                if (tab != null && draft != null) tab.draft = draft
                activity.finish()
            }
        }
    }

    @Test fun consecutiveSentencesFinishAndStopDropsTheQueue() {
        assumeTrue(EdgeNative.available)
        val dir = load(EdgePack.Third)
        val start = SystemClock.elapsedRealtime()
        val finished = CountDownLatch(3)
        val completion = mutableListOf<Long>()
        val first = java.util.concurrent.atomic.AtomicLong(-1)
        val playback = EdgePlayback(
            level = { first.compareAndSet(-1, SystemClock.elapsedRealtime() - start) },
            ended = { ok ->
                completion.add(if (ok) SystemClock.elapsedRealtime() - start else -1)
                finished.countDown()
            },
        )
        try {
            repeat(3) { playback.say(dir, "Сегодня хорошая погода.", 1f) }
            assertTrue(finished.await(90, TimeUnit.SECONDS))
            Log.i("EdgeDevice", "three sentences firstChunkMs=${first.get()} endMs=$completion")
            assertTrue(first.get() >= 0)
            assertTrue(completion.all { it > 0 })
            playback.say(dir, "А это читать уже не нужно.", 1f)
            playback.stop()
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            assertEquals(3, completion.size)
        } finally {
            playback.stop()
        }
    }

    @Test fun roundTrip() {
        assumeTrue(EdgeNative.available)
        val asr = load(EdgePack.Asr)
        for (pack in listOf(EdgePack.Male, EdgePack.Third)) {
            val chunks = mutableListOf<FloatArray>()
            val start = SystemClock.elapsedRealtime()
            EdgeNative.synth(load(pack)).use { voice ->
                assertEquals(24000, voice.rate)
                val first = CountDownLatch(1)
                val speaking = thread {
                    voice.play("Открой Telegram и проверь API через Wi-Fi. ".repeat(5)) { first.countDown() }
                }
                assertTrue(first.await(40, TimeUnit.SECONDS))
                val cancel = SystemClock.elapsedRealtime()
                voice.cancel()
                speaking.join(5000)
                assertFalse(speaking.isAlive)
                Log.i("EdgeDevice", "${pack.key} coldMs=${cancel - start} cancelMs=${SystemClock.elapsedRealtime() - cancel}")
                voice.play("Сделай музыку тише на двадцать процентов.") { chunks.add(it) }
                if (InstrumentationRegistry.getArguments().getString("samples") == "true") {
                    File(context.cacheDir, "${pack.key}.pcm").outputStream().buffered().use { out ->
                        voice.play("Открой Telegram и проверь API через Wi-Fi. Тише на двадцать процентов.") { chunk ->
                            for (value in chunk) {
                                val sample = (value.coerceIn(-1f, 1f) * 32767).toInt()
                                out.write(sample and 255)
                                out.write((sample shr 8) and 255)
                            }
                        }
                    }
                }
            }
            assertTrue(chunks.sumOf { it.size } > 24000)
            val pcm = chunks.flatMap { it.asIterable() }
            val downsampled = FloatArray(pcm.size / 3 * 2) { pcm[it * 3 / 2] }
            val finals = mutableListOf<String>()
            var partial = false
            EdgeNative.decoder(asr) { _, text, final ->
                if (text.isNotBlank()) {
                    if (final) finals.add(text) else partial = true
                }
            }.use { decoder ->
                repeat(50) { decoder.push(FloatArray(512)) }
                decoder.finish()
                assertTrue(finals.isEmpty())
                decoder.reset()
                for (offset in downsampled.indices step 512) decoder.push(downsampled.copyOfRange(offset, minOf(offset + 512, downsampled.size)))
                repeat(55) { decoder.push(FloatArray(512)) }
                decoder.finish()
                Log.i("EdgeDevice", "${pack.key} samples=${pcm.size} partial=$partial finals=${finals.size}")
                assertTrue(partial)
                assertEquals(1, finals.size)
                assertTrue(finals.single().contains("тише", ignoreCase = true))
            }
        }
        EdgeNative.filter(context).use { filter ->
            val output = FloatArray(512)
            repeat(140) { filter.process(FloatArray(512) { 0.01f }, output) }
            assertTrue(output.all { it.isFinite() })
        }
    }
}
