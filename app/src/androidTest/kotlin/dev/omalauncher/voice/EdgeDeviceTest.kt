package dev.omalauncher.voice

import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class EdgeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun load(pack: EdgePack): File {
        val zip = File(context.filesDir, "edge-${pack.key}.zip")
        assumeTrue(zip.isFile)
        if (pack.directory(context) == null) zip.inputStream().use { pack.install(context, it) }
        val dir = checkNotNull(pack.directory(context))
        assertTrue(runCatching { pack.install(context, "broken".byteInputStream()) }.isFailure)
        assertEquals(dir, pack.directory(context))
        return dir
    }

    @Test fun backgroundListeningStopsAndDoesNotRestart() {
        assumeTrue(EdgeNative.available && WakeListening.allowed(context))
        assumeTrue(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
        assumeTrue(!Profile.Wake.exists(context))
        load(EdgePack.Asr)
        val prefs = context.getSharedPreferences("edge-voice", android.content.Context.MODE_PRIVATE)
        val saved = prefs.getString("settings", null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(android.content.Intent(context, dev.omalauncher.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        val stop = android.content.Intent(context, WakeService::class.java)
        fun awaitRunning(expected: Boolean) = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(10000) {
                androidx.compose.runtime.snapshotFlow { WakeListening.running && WakeListening.background }.first { it == expected }
            }
        }
        try {
            Profile.Wake.save(context, VoiceProfile("ома", List(10) { FloatArray(16 * 10) }))
            instrumentation.runOnMainSync {
                EdgePrefs.set(context, "asr", true)
                context.startForegroundService(android.content.Intent(stop).setAction(WakeService.START))
            }
            awaitRunning(true)
            instrumentation.runOnMainSync { context.startService(stop) }
            awaitRunning(false)
            instrumentation.waitForIdleSync()
            assertFalse(WakeListening.running)
        } finally {
            instrumentation.runOnMainSync {
                WakeListening.stop()
                context.stopService(stop)
                activity.finish()
                prefs.edit().putString("settings", saved).apply()
            }
            Profile.Wake.delete(context)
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
                one = Speech(context) { locale }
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
