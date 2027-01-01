package dev.omalauncher.voice

import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.App
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.ui.FAREWELL_SECONDS
import dev.omalauncher.digitalassistant.ui.swipeGooseAway
import dev.omalauncher.digitalassistant.vis.AssistantDeckActivity
import dev.omalauncher.digitalassistant.vis.CallCard
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
import dev.omalauncher.digitalassistant.vis.ScreenRequest
import kotlinx.coroutines.*
import dev.omalauncher.voice.live.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PetrCallDeviceTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app get() = runner.targetContext.applicationContext as App

    @Before fun optIn() {
        assumeTrue(Build.HARDWARE == "ranchu" && InstrumentationRegistry.getArguments().getString("petrLive") == "true")
        runner.runOnMainSync { app.runtime.start() }
    }

    @Test fun appUidCannotReadTheShellSnapshot() {
        val uri = android.net.Uri.parse("content://${app.packageName}.diagnostics/v1/snapshot")
        val provider = app.packageManager.resolveContentProvider(requireNotNull(uri.authority), 0)
        assumeTrue(provider != null)
        assertEquals(android.Manifest.permission.DUMP, requireNotNull(provider).readPermission)
        val error = runCatching { app.contentResolver.openInputStream(uri)?.close() }.exceptionOrNull()
        assertTrue(error is SecurityException)
    }

    @Test fun shellReadsTheRunningCallWithoutItsJournal() = replayCall(assistant = true) { call, _, _ ->
        val uri = "content://${app.packageName}.diagnostics/v1/snapshot"
        assumeTrue(app.packageManager.resolveContentProvider("${app.packageName}.diagnostics", 0) != null)
        val data = withContext(Dispatchers.IO) {
            val pipe = runner.uiAutomation.executeShellCommand("content read --uri $uri")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe).bufferedReader().use { it.readText() }
        }
        val value = JSONObject(data)
        val current = value.getJSONArray("calls").getJSONObject(0)
        assertTrue(current.getBoolean("active"))
        assertTrue(current.getJSONArray("events").length() > 0)
        assertFalse(value.getBoolean("journal_included"))
        assertFalse(current.has("journal"))
        assertFalse(data.contains(call.token))
    }

    @Test fun callResultsOnAndroidPreserveTheStageWithoutDisclosingOrderDetails() {
        val privateOrder = """{"status":"submitted","summary":"Заказ 12345678 принят."}"""
        val accepted = """{"status":"submitted","summary":"Ищут машину."}"""
        assertNull(CallWork.parseFinding(privateOrder, "test", "submitted"))
        assertEquals("Ищут машину.", CallWork.parseFinding(accepted, "test", "submitted"))
        assertNull(CallWork.parseFinding(accepted.replace("submitted", "failed\",\"status\":\"submitted"), "test", "submitted"))
    }

    @Test fun provisionEmulator() {
        val store = app.runtime.liveStore
        check(store.read().key.isEmpty())
        val pipe = File(app.cacheDir, "petr-live-input")
        check(OsConstants.S_ISFIFO(Os.lstat(pipe.path).st_mode))
        val secret = pipe.bufferedReader().use { it.readLine() }
        check(pipe.delete() && secret.startsWith("sk-"))
        val configured = LiveProfile(secret)
        store.save(configured)
        assertTrue(store.read() == configured && store.configured.value)
        store.save(configured.copy(key = ""))
        assertFalse(store.configured.value)
        store.save(configured)
        assertTrue(store.read() == configured && store.configured.value)
    }

    @Test fun virtualScreenDuringCall() = runBlocking {
        val runtime = app.runtime
        val host = runtime.deviceControl
        assumeTrue(host.available)
        val service = withTimeout(12_000) {
            while (OmalauncherVoiceInteractionService.current() == null) delay(100)
            OmalauncherVoiceInteractionService.current()!!
        }
        val attached = withContext(Dispatchers.Main) {
            withTimeout(24_000) {
                while (service.callSession == null) delay(100)
                requireNotNull(service.callSession)
            }
        }
        fun createWork(): CallWork {
            lateinit var job: CallWork
            job = CallWork(task = "Open Android settings on a test screen", valid = { true },
                question = { job.answer(it, "once") }, complete = {})
            job.attach(object : AgentSessionHandle {
                override fun sendPrompt(text: String) = Unit
                override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                override fun sendQuestionAnswer(id: String, answer: String?) = Unit
                override fun sendCancel() = Unit
                override fun close() = Unit
            })
            job.receive(listOf(LinkEvent.Ready))
            return job
        }
        val job = createWork()
        val secondJob = createWork()
        val second = CallTools(secondJob, host, runtime.phoneBridge::callPhone)
        val tools = CallTools(job, host, runtime.phoneBridge::callPhone)
        suspend fun invoke(tool: String, args: JSONObject, owner: CallTools = tools): JSONObject = withContext(Dispatchers.Main) {
            val request = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
                .put("params", JSONObject().put("name", tool).put("arguments", args))
            val response = owner.handle(listOf("device-mcp", "test", "0", request.toString()))
            val json = JSONObject(response.text.substringAfter('\n'))
            json.optJSONObject("error")?.let { return@withContext it }
            JSONObject(json.getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"))
        }
        try {
            val start = JSONObject().put("goal", "Open Android settings").put("mode", "main")
            assertEquals("virtual_only", invoke("device_start", start).getString("message"))
            val result = invoke("device_start", start.put("mode", "auto"))
            val sid = result.optString("session_id")
            assertTrue("display: " + result.optString("status").take(40) + " " + result.optString("error").take(48), sid.isNotBlank())
            val screen = host.sessionsState.value.sessions.single { it.sessionId == sid }
            assertEquals(DisplayMode.Virtual, screen.mode)
            assertEquals(job.id, screen.taskId)
            assertTrue((screen.displayId ?: 0) > 0)
            val target = JSONObject().put("session_id", sid)
            assertEquals("not_owned_or_unsupported", invoke("device_observe", JSONObject().put("session_id", "foreign")).getString("message"))
            val open = invoke("device_open", JSONObject(target.toString()).put("app", "com.android.settings"))
            assertEquals("ok", open.optString("status"))
            delay(5_000)
            val end = JSONObject().put("status", "done").put("summary", "Test finished")
            val other = invoke("device_start", JSONObject().put("mode", "virtual").put("goal", "Review a test screen"), second)
            val otherId = other.getString("session_id")
            assertNotEquals(sid, otherId)
            assertEquals("not_owned_or_unsupported", invoke("device_observe", JSONObject().put("session_id", otherId)).getString("message"))
            assertTrue(host.sessionsState.value.sessions.count { it.mode == DisplayMode.Virtual } >= 2)
            if (InstrumentationRegistry.getArguments().getString("petrDeckScreens") == "true") {
                withContext(Dispatchers.Main) {
                    withTimeout(12_000) { while (!attached.showingDeck) delay(100) }
                    withTimeout(15_000) { while (attached.showingDeck) delay(100) }
                    delay(2800)
                    assertEquals(CallSurface.Pocket, attached.call?.surface)
                    assertTrue(attached.call?.screensOpen == true)
                }
            } else delay(8_000)
            assertEquals("ok", invoke("device_finish", end.put("session_id", otherId), second).optString("status"))
            assertSame(attached, service.callSession)
            assertTrue(attached.call?.ready == true)
            assertTrue(host.sessionsState.value.sessions.any { it.sessionId == sid })
            assertEquals("ok", invoke("device_finish", target.put("status", "done").put("summary", "Settings opened")).optString("status"))
            withContext(Dispatchers.Main) {
                job.receive(listOf(LinkEvent.Failed("disconnect")))
                assertEquals(CallState.Partial, job.outcome.state)
                assertEquals("Settings opened", job.outcome.detail)
            }
            delay(1250)
            assertSame(attached, service.callSession)
        } finally {
            withContext(Dispatchers.Main) {
                second.close()
                secondJob.cancel()
                tools.close()
                job.cancel()
                service.stopCall()
            }
        }
    }

    @Test fun memoryDirectlyFromDeck() = runBlocking {
        val audio = File(app.cacheDir, "petr-memory.pcm")
        assumeTrue(audio.isFile)
        val before = app.runtime.liveStore.read()
        val session = withContext(Dispatchers.Main) {
            withTimeout(24_000) {
                while (OmalauncherVoiceInteractionService.current()?.callSession?.call?.ready != true) delay(100)
                requireNotNull(OmalauncherVoiceInteractionService.current()?.callSession)
            }
        }
        val call = requireNotNull(session.call)
        try {
            withContext(Dispatchers.Main) {
                call.openDeck?.invoke()
                withTimeout(6_000) {
                    while (!session.showingDeck) delay(100)
                }
            }
            val bytes = audio.readBytes() + ByteArray(240_000)
            for (i in bytes.indices step 1920) {
                call.engine.input(bytes.copyOfRange(i, minOf(i + 1920, bytes.size)))
                delay(40)
            }
            withTimeout(12_000) {
                while (app.runtime.liveStore.read() == before && !call.closed) delay(100)
            }
            assertSame(call, session.call)
            assertTrue(call.ready && !call.closed)
            assertNull(call.pending)
            assertNotEquals(before.facts, app.runtime.liveStore.read().facts)
        } finally {
            withContext(Dispatchers.Main) { session.endCall() }
            app.runtime.liveStore.save(before)
        }
    }

    @Test fun waveDuringPlayback() = runBlocking {
        val session = withContext(Dispatchers.Main) {
            withTimeout(24_000) {
                while (OmalauncherVoiceInteractionService.current()?.callSession?.call?.ready != true) delay(100)
                requireNotNull(OmalauncherVoiceInteractionService.current()?.callSession)
            }
        }
        val call = requireNotNull(session.call)
        try {
            val speech = "Speak slowly in Russian. Recite these sentences, verbatim, without tools. " +
                "Однажды я решил полететь на Луну. Взял с собой два бутерброда, компас и запасную корону. " +
                "Первый бутерброд я съел по дороге. Второй остался в кармане. А потом оказалось, что Луна отражалась в пруду."
            withContext(Dispatchers.Main) {
                call.turns.request()
                check(call.turns.takeResponse(false))
                call.engine.send(event("response.create").put("response", JSONObject().put("instructions", speech)))
                for (surface in listOf(CallSurface.Tide, CallSurface.Full, CallSurface.Pocket, CallSurface.Side)) {
                    call.surface = surface
                    withTimeout(8_000) { while (!call.audible || call.level <= .05f) delay(30) }
                    delay(2250)
                    assertSame(call, session.call)
                    assertFalse(call.closed)
                }
                withTimeout(20_000) { while (call.audible) delay(50) }
            }
        } finally {
            withContext(Dispatchers.Main) { session.endCall() }
        }
    }

    @Test fun recreatingTheAssistantWindowDoesNotHangUpTheCall() = replayCall(assistant = true, panel = CallSurface.Tide) { call, _, sent ->
        val service = requireNotNull(OmalauncherVoiceInteractionService.current())
        val panel = requireNotNull(service.callSession)
        val manager = app.getSystemService(NotificationManager::class.java)
        withTimeout(8000) { while (panel.window?.window?.decorView?.isShown != true) delay(30) }
        assertTrue(call.background && call.ready)
        panel.finish()
        withTimeout(8000) { while (service.callSession === panel) delay(30) }
        assertFalse("Assistant teardown ended the call", call.closed)
        assertEquals(CallSurface.Hidden, call.surface)
        val notification = manager.activeNotifications.single { it.id == CallCard.ID }.notification
        notification.contentIntent.send()
        withTimeout(8000) { while (call.surface != CallSurface.Full) delay(30) }
        assertSame(call, service.callSession?.call)
        assertNotSame(panel, service.callSession)
        assertEquals(1, sent.count { it.optJSONObject("session")?.has("type") == true && it.optJSONObject("session")?.has("output_modalities") == true })
    }

    @Test fun callUsesTheHeadsetMicAndReturnsFromSpeaker() {
        val profile = InstrumentationRegistry.getArguments().getString("petrHeadset")
        assumeTrue(Build.VERSION.SDK_INT >= 31 && profile != null)
        val audio = app.getSystemService(AudioManager::class.java)
        val headset = when (profile) {
            "wired" -> android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
            "usb" -> android.media.AudioDeviceInfo.TYPE_USB_HEADSET
            "ble" -> android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
            "sco" -> android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            else -> error("Expected wired, usb, ble or sco")
        }
        val speaker = android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        assertTrue(audio.availableCommunicationDevices.any { it.type == headset })
        replayCall(assistant = true) { call, _, sent ->
            fun mic() = audio.activeRecordingConfigurations.firstOrNull { !it.isClientSilenced }?.audioDevice?.type
            suspend fun awaitRoute(type: Int) {
                val matched = withTimeoutOrNull(6000) {
                    while (audio.communicationDevice?.type != type || call.speaker != (type == speaker) ||
                        mic() == null || type == headset && mic() != headset) delay(50)
                    true
                }
                assertTrue("requested=$type output=${audio.communicationDevice?.type} microphone=${mic()}", matched == true)
            }
            awaitRoute(headset)
            assertFalse(call.audio.farField)
            val quiet = ByteArray(960) { if (it % 2 == 0) 33 else 0 }
            repeat(10) { call.input.offer(quiet) }
            assertTrue(call.input.recentVoice(false))
            assertFalse(call.input.recentVoice(true))
            call.route()
            awaitRoute(speaker)
            call.route()
            awaitRoute(headset)
            call.mute()
            assertTrue(call.muted)
            call.mute()
            awaitRoute(headset)
            assertTrue(call.ready && !call.closed && !call.muted)
            assertEquals(1, sent.count { it.optJSONObject("session")?.optJSONObject("audio")?.has("output") == true })
        }
    }

    @Test fun transientAudioFocusKeepsTheCallAndMute() = replayCall(assistant = true) { call, _, _ ->
        val manager = app.getSystemService(AudioManager::class.java)
        val focus = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setOnAudioFocusChangeListener { }.build()
        call.mute()
        try {
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(focus))
            delay(450)
            assertFalse("Temporary interruption ended the call", call.closed)
        } finally {
            manager.abandonAudioFocusRequest(focus)
        }
        delay(300)
        assertTrue(call.muted && call.ready && !call.closed)
        assertFalse(manager.activeRecordingConfigurations.any { !it.isClientSilenced })
        call.mute()
        assertTrue(!call.closed && !call.muted)
    }

    @Test fun routeFlushCannotRestartPlaybackDuringTransientFocusLoss() = replayCall { call, _, _ ->
        val manager = app.getSystemService(AudioManager::class.java)
        val focus = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setOnAudioFocusChangeListener { }.build()
        val audio = call.audio
        val packet = ByteArray(48 * 800)
        try {
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(focus))
            withTimeout(3000) { while (!audio.interrupted) delay(40) }
            audio.enqueueOrTrim("before", packet)
            assertNotNull(audio.interrupt())
            audio.enqueueOrTrim("after", packet)
            delay(450)
            assertEquals(0L, audio.heardMs)
        } finally {
            manager.abandonAudioFocusRequest(focus)
        }
        withTimeout(3000) { while (audio.heardMs == 0L) delay(40) }
        assertFalse(call.closed)
    }

    @Test fun lockedWhileWaitingForRealtimeKeepsAuthorizedCapture() {
        try {
            replayCall(assistant = true, beforeReady = { call, acknowledge ->
                val audio = app.getSystemService(AudioManager::class.java)
                assertTrue("No microphone before network acknowledgement", withTimeoutOrNull(3000) {
                    while (!call.background || audio.activeRecordingConfigurations.none { !it.isClientSilenced }) delay(40)
                    true
                } == true)
                power("KEYCODE_SLEEP")
                withTimeout(6000) { while (app.voiceUnlocked()) delay(40) }
                delay(350)
                acknowledge()
            }) { call, _, sent ->
                assertFalse(call.closed)
                assertTrue(call.ready)
                assertEquals(CallSurface.Hidden, call.surface)
                val tools = sent.last { it.optJSONObject("session")?.has("tools") == true }.getJSONObject("session").getJSONArray("tools")
                assertEquals(1, tools.length())
                assertEquals("wait_for_user", tools.getJSONObject(0).getString("name"))
            }
        } finally {
            power("KEYCODE_WAKEUP")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(runner.uiAutomation.executeShellCommand("wm dismiss-keyguard")).use { it.readBytes() }
        }
    }

    private fun power(key: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(runner.uiAutomation.executeShellCommand("input keyevent $key")).use { it.readBytes() }
    }

    @Test fun lockKeepsTheSameConversationUntilNotificationHangup() = replayCall(assistant = true) { call, emit, sent ->
        val service = requireNotNull(OmalauncherVoiceInteractionService.current())
        val manager = app.getSystemService(NotificationManager::class.java)
        val audio = app.getSystemService(AudioManager::class.java)
        fun recording() = audio.activeRecordingConfigurations.any { !it.isClientSilenced }
        fun tools() = sent.last { it.optJSONObject("session")?.has("tools") == true }.getJSONObject("session").getJSONArray("tools")
        fun notice() = manager.activeNotifications.singleOrNull { it.id == CallCard.ID }?.notification
        suspend fun until(step: String, test: () -> Boolean) {
            assertTrue(step, withTimeoutOrNull(8000) { while (!test()) delay(40); true } == true)
        }
        suspend fun shell(command: String) = withContext(Dispatchers.IO) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(runner.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
            Unit
        }
        suspend fun unlock() {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            until("unlock") { app.voiceUnlocked() }
        }
        suspend fun lock() {
            shell("input keyevent KEYCODE_SLEEP")
            until("lock") { !app.voiceUnlocked() }
            until("hide and restrict") { call.closed || call.surface == CallSurface.Hidden && tools().length() == 1 }
            delay(600)
            assertFalse(call.closed)
            assertSame(call, service.callSession?.call)
            assertEquals(CallSurface.Hidden, call.surface)
            assertNotNull(notice())
        }
        assertTrue(call.background)
        until("call notification") { notice() != null }
        try {
            lock()
            if (call.turns.greeting && call.turns.responding) {
                val greeting = JSONObject().put("id", "greeting")
                emit(event("response.created").put("response", greeting))
                emit(event("response.done").put("response", greeting))
            }
            val requests = sent.count { it.optString("type") == "response.create" }
            call.word(emit, "locked", true)
            until("new reply while locked") { sent.count { it.optString("type") == "response.create" } > requests }
            assertEquals(1, tools().length())
            assertEquals("wait_for_user", tools().getJSONObject(0).getString("name"))
            assertTrue(recording())
            val reply = JSONObject().put("id", "continuation")
            emit(event("response.created").put("response", reply))
            emit(event("response.output_audio.delta").put("response_id", "continuation").put("item_id", "voice")
                .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(48000) { 40 })))
            until("sound while locked") { call.audio.heardMs >= 120 }
            emit(event("response.function_call_arguments.done").put("name", "memory_read").put("arguments", "{}")
                .put("response_id", "continuation").put("call_id", "late"))
            val output = sent.spokenItems().map { it.getJSONObject("item") }.single { it.optString("call_id") == "late" }
            assertEquals("denied", output.getString("output"))
            emit(event("response.done").put("response", reply))
            val mute = requireNotNull(notice()).actions.single { it.getIcon().resId == dev.omalauncher.R.drawable.ic_petr_mic }
            mute.actionIntent.send()
            until("mute") { call.muted && !recording() }
            call.mute()
            assertTrue(call.muted)
            requireNotNull(notice()).contentIntent.send()
            delay(180)
            assertEquals(CallSurface.Hidden, call.surface)
            unlock()
            until("restore tools") { tools().length() > 1 }
            assertEquals(CallSurface.Hidden, call.surface)
            requireNotNull(notice()).contentIntent.send()
            until("reopen") { call.surface == CallSurface.Full }
            assertSame(call, service.callSession?.call)
            assertTrue(call.muted)
            call.mute()
            assertFalse(call.muted)
            until("unmute") { recording() }
            call.surface = CallSurface.Side
            lock()
            assertFalse(call.muted)
            requireNotNull(notice()).actions.single { it.getIcon().resId != dev.omalauncher.R.drawable.ic_petr_mic }
                .actionIntent.send()
            until("hang up") { call.closed && notice() == null }
            assertNull(service.callSession)
            val audioUpdates = sent.mapNotNull { it.optJSONObject("session")?.optJSONObject("audio") }
            assertEquals(1, audioUpdates.count { it.has("output") })
            assertEquals(1, audioUpdates.count { it.getJSONObject("input").has("turn_detection") })
            for (patch in audioUpdates.drop(1)) {
                assertEquals(setOf("input"), patch.keys().asSequence().toSet())
                assertEquals(setOf("noise_reduction"), patch.getJSONObject("input").keys().asSequence().toSet())
            }
        } finally {
            unlock()
        }
    }

    @Test fun losingTheCallNotificationWhileHiddenStopsRecording() = replayCall { call, _, _ ->
        var available = true
        call.background = true
        call.backgroundAllowed = { available }
        call.lostWindow()
        assertFalse(call.closed)
        available = false
        withTimeout(3000) { while (!call.closed) delay(50) }
    }

    @Test fun withoutTheCallNotificationTheMicrophoneCannotContinueInBackground() = replayCall { call, _, _ ->
        call.lostWindow()
        assertTrue(call.closed)
    }

    @Test fun bottomHangupDoesNotBlankTheApplication() = panelExit(CallSurface.Tide)

    @Test fun hangupDoesNotReopenAFullCallOnALateReturn() = replayCall(assistant = true, panel = CallSurface.Full) { call, _, _ ->
        val service = requireNotNull(OmalauncherVoiceInteractionService.current())
        val view = requireNotNull(service.callSession?.window?.window?.decorView)
        withTimeout(6000) { while (!view.isShown || call.surface != CallSurface.Full) delay(30) }
        call.hangUp()
        service.restoreCall(call.token, 1L)
        withTimeout(5000) { while (view.isShown) delay(30) }
        delay(300)
        assertFalse(view.isShown)
        assertNull(service.callSession)
    }

    @Test fun sideHangupDoesNotBlankTheApplication() = panelExit(CallSurface.Pocket)

    @Test fun swipeDownKeepsTheAppVisibleDuringTheCall() = panelExit(CallSurface.Tide, DockEdge.Bottom)

    @Test fun swipeLeftKeepsTheAppVisibleDuringTheCall() = panelExit(CallSurface.Side, DockEdge.Left)

    @Test fun swipeRightKeepsTheAppVisibleDuringTheCall() = panelExit(CallSurface.Pocket, DockEdge.Right)

    @Test fun swipeLeftPocketKeepsTheAppVisibleDuringTheCall() = panelExit(CallSurface.Pocket, DockEdge.Left)

    @Test fun swipeRightSideKeepsTheAppVisibleDuringTheCall() = panelExit(CallSurface.Side, DockEdge.Right)

    private fun panelExit(surface: CallSurface, swipe: DockEdge? = null) = replayCall(
        assistant = true, panel = surface, left = swipe == DockEdge.Left,
    ) { call, _, _ ->
        val session = requireNotNull(OmalauncherVoiceInteractionService.current()?.callSession)
        val window = requireNotNull(session.window?.window)
        val view = window.decorView
        assertTrue(withTimeoutOrNull(6000) {
            while (!view.isShown || call.surface != surface || call.pause.headCell == 0f) delay(25)
            true
        } == true)
        delay(400)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var frames = 0
        var opaque = 0
        val listener = android.view.ViewTreeObserver.OnDrawListener {
            val image = Bitmap.createBitmap(12, 24, Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(window, image, { status ->
                if (status == android.view.PixelCopy.SUCCESS) {
                    frames++
                    if ((2..9).all { x -> (3..17).all { y -> Color.alpha(image.getPixel(x, y)) > 240 } }) opaque++
                }
                image.recycle()
            }, handler)
        }
        val observer = view.viewTreeObserver
        observer.addOnDrawListener(listener)
        try {
            if (swipe != null) {
                assertTrue(call.background && call.ready)
                val startX = call.pause.headX
                withContext(Dispatchers.IO) { swipeGooseAway(call, swipe) }
                assertEquals("Swipe $swipe from $startX in $surface", CallSurface.Hidden, call.surface)
                delay((FAREWELL_SECONDS * 1000).toLong() + 100)
                assertTrue(call.ready && call.background && !call.closed)
                assertSame(call, session.call)
                assertEquals(CallSurface.Hidden, call.surface)
            } else {
                if (surface == CallSurface.Pocket) {
                    OmalauncherVoiceInteractionService.current()?.restoreCall(call.token, 1L)
                    delay(500)
                }
                call.hangUp()
                assertTrue(call.closed)
                assertTrue(withTimeoutOrNull(5000) { while (view.isShown) delay(30); true } == true)
                delay(100)
                assertEquals(surface, call.surface)
            }
            assertEquals("surface=$surface swipe=$swipe frames=$frames", 0, opaque)
            assertTrue("frames=$frames", frames >= 3)
        } finally {
            if (observer.isAlive) observer.removeOnDrawListener(listener)
        }
        if (swipe != null) {
            requireNotNull(OmalauncherVoiceInteractionService.current()).showCall(call.token)
            withTimeout(6000) { while (!view.isShown || call.surface != CallSurface.Full) delay(30) }
            assertSame(call, session.call)
            assertTrue(call.ready && !call.closed)
        }
    }

    @Test fun functionCallWithoutOptionalStatusRunsAndBriefDeduplicatesWithOmittedDelivery() {
        val prompts = mutableListOf<String>()
        val started = mutableListOf<String>()
        val host = object : CallHost {
            override val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { spec, _, emit ->
                started += spec.bin
                emit(listOf(LinkEvent.Ready))
                object : AgentSessionHandle {
                    override fun sendPrompt(text: String) { prompts += text }
                    override fun sendCancel() = Unit
                    override fun close() = Unit
                    override fun sendQuestionAnswer(id: String, answer: String?) = fail()
                    override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                }
            })
            override val loaded = true
            override val connected = true
            override fun sync() = Unit
            override fun unavailable(bin: String?): String? = null
            override suspend fun prepare(bin: String) = true
        }
        replayCall(host = host) { call, emit, sent ->
            call.word(emit, "fast", true)
            withTimeout(3000) { while (sent.none { it.optString("type") == "response.create" }) delay(20) }
            val noDelivery = event("function_call")
                .put("call_id", "no-status-1")
                .put("name", "delegate_task")
                .put("arguments", """{"operation":"create","task":"Проверь задачи"}""")
            val briefDelivery = event("function_call")
                .put("call_id", "no-status-2")
                .put("name", "delegate_task")
                .put("arguments", """{"operation":"create","task":"Проверь задачи","delivery":"brief"}""")
            emit(event("response.created").put("response", JSONObject().put("id", "fast-r")))
            emit(completedToolDone("fast-r", noDelivery, briefDelivery))
            fun outputs(cid: String) = sent.spokenItems().map { it.getJSONObject("item") }.filter { it.optString("call_id") == cid }
            withTimeout(4000) { while (outputs("no-status-1").isEmpty() || outputs("no-status-2").isEmpty()) delay(20) }
            val firstTaskId = JSONObject(outputs("no-status-1").single().getString("output")).getString("task_id")
            val secondTaskId = JSONObject(outputs("no-status-2").single().getString("output")).getString("task_id")
            val tasks = app.runtime.assistantTasks
            try {
                withTimeout(4000) { while (prompts.isEmpty()) delay(20) }
                delay(150)
                assertEquals(firstTaskId, secondTaskId)
                assertEquals(1, prompts.size)
                assertEquals(1, started.size)
            } finally {
                tasks.deleteTask(firstTaskId, forgetSuppression = true)
            }
        }
    }

    @Test fun committedOverlapDefersToolUntilResolvedWithoutLosingEchoOrRunningAfterStop() {
        val prompts = mutableListOf<String>()
        val host = object : CallHost {
            override val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { _, _, emit ->
                emit(listOf(LinkEvent.Ready))
                object : AgentSessionHandle {
                    override fun sendPrompt(text: String) { prompts += text }
                    override fun sendCancel() = Unit
                    override fun close() = Unit
                    override fun sendQuestionAnswer(id: String, answer: String?) = fail()
                    override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                }
            })
            override val loaded = true
            override val connected = true
            override fun sync() = Unit
            override fun unavailable(bin: String?): String? = null
            override suspend fun prepare(bin: String) = true
        }
        replayCall(host = host) { call, emit, sent ->
            fun creates() = sent.count { it.optString("type") == "response.create" }
            val args = """{"operation":"create","task":"Check open items"}"""
            call.word(emit, "first", true)
            withTimeout(3000) { while (creates() < 1) delay(20) }
            emit(event("response.created").put("response", JSONObject().put("id", "r-stop")))
            emit(event("response.output_audio.delta").put("response_id", "r-stop").put("item_id", "pre-stop")
                .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(96000) { 40 })))
            emit(event("response.output_audio_transcript.done").put("response_id", "r-stop").put("item_id", "pre-stop")
                .put("transcript", "Посмотрю."))
            withTimeout(2000) { while (!call.audible) delay(20) }
            call.word(emit, "short-stop", true)
            emit(event("response.done").put(
                "response",
                JSONObject().put("id", "r-stop").put("status", "completed").put(
                    "output",
                    org.json.JSONArray()
                        .put(JSONObject().put("type", "message").put("id", "pre-stop").put("phase", "commentary"))
                        .put(functionCallItem("stop-call", "delegate_task", args)),
                ),
            ))
            delay(150)
            assertTrue(prompts.isEmpty())
            assertFalse(call.working)
            assertFalse(sent.spokenItems().any { it.optJSONObject("item")?.optString("call_id") == "stop-call" })
            emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "short-stop").put("transcript", "Стоп"))
            withTimeout(3000) { while (creates() < 2) delay(20) }
            delay(150)
            assertTrue(prompts.isEmpty())
            assertFalse(call.working)
            assertFalse(sent.spokenItems().any { it.optJSONObject("item")?.optString("call_id") == "stop-call" })

            emit(event("response.created").put("response", JSONObject().put("id", "r-echo")))
            emit(event("response.output_audio.delta").put("response_id", "r-echo").put("item_id", "pre-echo")
                .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(48000) { 40 })))
            emit(event("response.output_audio_transcript.done").put("response_id", "r-echo").put("item_id", "pre-echo")
                .put("transcript", "Посмотрю."))
            withTimeout(2000) { while (!call.audible) delay(20) }
            call.word(emit, "echo-word", true)
            emit(event("response.done").put(
                "response",
                JSONObject().put("id", "r-echo").put("status", "completed").put(
                    "output",
                    org.json.JSONArray()
                        .put(JSONObject().put("type", "message").put("id", "pre-echo").put("phase", "commentary"))
                        .put(
                            event("function_call")
                                .put("call_id", "echo-call")
                                .put("name", "delegate_task")
                                .put("arguments", args),
                        ),
                ),
            ))
            assertTrue(prompts.isEmpty())
            emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "echo-word").put("transcript", "Посмотрю"))
            fun echoOutput() = sent.spokenItems().map { it.getJSONObject("item") }.singleOrNull { it.optString("call_id") == "echo-call" }
            withTimeout(4000) { while (echoOutput() == null || prompts.isEmpty()) delay(20) }
            val taskId = JSONObject(requireNotNull(echoOutput()).getString("output")).getString("task_id")
            try {
                assertEquals(listOf("Check open items"), prompts)
            } finally {
                app.runtime.assistantTasks.deleteTask(taskId, forgetSuppression = true)
            }
        }
    }

    @Test fun confirmedBargeInDuringHoldFlushesWithoutReleasingHeldOutput() = replayCall { call, emit, _ ->
        call.word(emit, "first", true)
        val reply = JSONObject().put("id", "hold-barge")
        emit(event("response.created").put("response", reply))
        emit(event("response.output_audio.delta").put("response_id", "hold-barge").put("item_id", "voice")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(192000) { 40 })))
        emit(event("response.output_audio_transcript.delta").put("response_id", "hold-barge").put("item_id", "voice")
            .put("delta", "Длинный ответ Петра."))
        withTimeout(2000) { while (!call.audible || call.audio.heardMs < 100) delay(20) }
        fun traceEvents(): List<String> {
            val events = CallDiagnostics.snapshot(app.noBackupFilesDir, call.diagnostics)
                .getJSONArray("calls").getJSONObject(0).getJSONArray("events")
            return List(events.length()) { events.getJSONObject(it).getString("event") }
        }
        call.word(emit, "barge", commit = false)
        withTimeout(1000) { while ("output-held" !in traceEvents()) delay(10) }
        val speech = ByteArray(960) { if (it % 2 == 0) 0 else (16 * kotlin.math.sin(it * .029)).toInt().toByte() }
        repeat(12) { call.input.offer(speech) }
        withTimeout(1000) { while (call.audio.playing || !call.hearing) delay(20) }
        val events = traceEvents()
        val heldIndex = events.indexOf("output-held")
        val cutIndex = events.indexOf("cut")
        assertTrue(heldIndex >= 0)
        assertTrue(cutIndex > heldIndex)
        assertTrue("flush-ms" in events.subList(heldIndex, events.size))
        assertFalse("output-released" in events.subList(heldIndex, cutIndex))
    }

    @Test fun shortStopCommittedBeforeAudibleStartInterruptsHoldWithoutPlayingOldReply() = replayCall { call, emit, sent ->
        fun traceEvents(): List<String> {
            val events = CallDiagnostics.snapshot(app.noBackupFilesDir, call.diagnostics)
                .getJSONArray("calls").getJSONObject(0).getJSONArray("events")
            return List(events.length()) { events.getJSONObject(it).getString("event") }
        }
        call.word(emit, "first", true)
        withTimeout(3000) { while (sent.none { it.optString("type") == "response.create" }) delay(20) }
        val reply = JSONObject().put("id", "pre-sound")
        emit(event("response.created").put("response", reply))
        val delayedAudio = ByteArray(24_000) + ByteArray(96_000) { 40 }
        emit(event("response.output_audio.delta").put("response_id", "pre-sound").put("item_id", "voice")
            .put("delta", java.util.Base64.getEncoder().encodeToString(delayedAudio)))
        call.word(emit, "short-stop", commit = true)
        emit(event("response.done").put("response", reply.put("status", "cancelled")))
        emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "short-stop").put("transcript", "Стоп"))
        withTimeout(3000) { while (sent.count { it.optString("type") == "response.create" } < 2) delay(20) }
        assertFalse(call.audio.playing)
        assertFalse(call.audio.audibleStart)
        assertEquals(1, sent.count { it.optString("type") == "response.cancel" && it.optString("response_id") == "pre-sound" })
        val events = traceEvents()
        val heldIndex = events.indexOf("output-held")
        val cutIndex = events.indexOf("cut")
        assertTrue(heldIndex >= 0)
        assertTrue(cutIndex > heldIndex)
        assertTrue("flush-ms" in events.subList(heldIndex, events.size))
        assertFalse("output-released" in events.subList(heldIndex, cutIndex))
        assertFalse(call.closed)
    }

    @Test fun audioSetupLeavesTheMainThreadFreeForMute() = replayCall(beforeReady = { call, acknowledge ->
        acknowledge()
        assertFalse("Opening audio blocked the UI", call.ready)
        call.mute()
        acknowledge()
        assertFalse(call.ready)
    }) { call, _, _ ->
        assertTrue(call.ready && call.muted)
        call.mute()
        assertFalse(call.closed || call.muted)
    }

    @Test fun hangupDuringAudioSetupCannotReopenTheCall() {
        replayCall(beforeReady = { call, acknowledge ->
            acknowledge()
            call.stop()
            acknowledge()
        }) { call, _, _ ->
            assertTrue(call.closed && !call.ready)
        }
        replayCall { call, _, _ -> assertTrue(call.ready && !call.closed) }
    }

    private fun replayCall(
        shareDeck: Boolean = false,
        rulesHome: File = app.runtime.proot.home,
        host: CallHost? = null,
        assistant: Boolean = false,
        panel: CallSurface? = null,
        left: Boolean = false,
        autoAckTruncate: Boolean = true,
        autoAckSession: Boolean = true,
        sendResponseHook: ((JSONObject) -> Boolean?)? = null,
        beforeReady: (suspend (PetrCall, () -> Unit) -> Unit)? = null,
        scenario: suspend (PetrCall, (JSONObject) -> Unit, List<JSONObject>) -> Unit,
    ) = runBlocking {
        val store = app.runtime.liveStore
        val original = store.read()
        assumeTrue(original.key.isBlank())
        val activity = runner.startActivitySync(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val sent = mutableListOf<JSONObject>()
        lateinit var emit: (JSONObject) -> Unit
        val configured = CompletableDeferred<JSONObject>()
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val sessionState = JSONObject().put("model", REALTIME_MODEL)
        var autoAckSessionReady = beforeReady == null
        var initialSessionAcked = false
        val transport = object : RealtimeVoiceEngine {
            override fun connect(profile: LiveProfile, home: File, event: (JSONObject) -> Unit, failure: () -> Unit) {
                emit = event
                event(JSONObject().put("type", "session.created").put("session", JSONObject().put("model", REALTIME_MODEL)))
            }
            override fun send(message: JSONObject) {
                sent.add(message)
                if (message.optString("type") == "session.update") {
                    val patch = message.optJSONObject("session")?.let { JSONObject(it.toString()) }
                    if (patch != null) {
                        val keys = patch.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val value = patch.get(key)
                            if (key == "audio" && value is JSONObject && sessionState.optJSONObject("audio") != null) {
                                val currentAudio = sessionState.getJSONObject("audio")
                                val audioKeys = value.keys()
                                while (audioKeys.hasNext()) {
                                    val audioKey = audioKeys.next()
                                    val audioVal = value.get(audioKey)
                                    if (audioKey == "input" && audioVal is JSONObject && currentAudio.optJSONObject("input") != null) {
                                        val currentInput = currentAudio.getJSONObject("input")
                                        val inputKeys = audioVal.keys()
                                        while (inputKeys.hasNext()) {
                                            val inputKey = inputKeys.next()
                                            currentInput.put(inputKey, audioVal.get(inputKey))
                                        }
                                    } else {
                                        currentAudio.put(audioKey, audioVal)
                                    }
                                }
                            } else {
                                sessionState.put(key, value)
                            }
                        }
                    }
                    val ack = event("session.updated").put("session", JSONObject(sessionState.toString()))
                    if (!autoAckSessionReady) {
                        configured.complete(ack)
                    } else if (!initialSessionAcked || autoAckSession) {
                        initialSessionAcked = true
                        val sendEvent = emit
                        mainHandler.post { sendEvent(ack) }
                    }
                }
                if (autoAckTruncate) {
                    when (message.optString("type")) {
                        "conversation.item.truncate" -> emit(event("conversation.item.truncated")
                            .put("item_id", message.getString("item_id"))
                            .put("content_index", message.optInt("content_index", 0))
                            .put("audio_end_ms", message.getLong("audio_end_ms")))
                        "conversation.item.delete" -> if (!message.optString("event_id").startsWith("discard-")) {
                            val itemId = message.optString("item_id")
                            if (itemId.isNotBlank()) {
                                val sendEvent = emit
                                mainHandler.post { sendEvent(event("conversation.item.deleted").put("item_id", itemId)) }
                            }
                        }
                    }
                }
            }
            override fun sendResponse(message: JSONObject): Boolean? {
                if (sendResponseHook != null) {
                    sent.add(message)
                    return sendResponseHook.invoke(message)
                }
                send(message)
                return null
            }
            override fun input(bytes: ByteArray) = Unit
            override fun close() = Unit
        }
        store.save(original.copy(key = "instrumentation", shareDeck = shareDeck))
        try {
            var deck: AssistantDeckActivity? = null
            val session = if (assistant) {
                val monitor = runner.addMonitor(AssistantDeckActivity::class.java.name, null, false)
                try {
                    val service = withTimeout(15_000) {
                        while (OmalauncherVoiceInteractionService.current() == null) delay(50)
                        requireNotNull(OmalauncherVoiceInteractionService.current())
                    }
                    runner.runOnMainSync { service.openLocalDeck() }
                    val hostActivity = runner.waitForMonitorWithTimeout(monitor, 12_000) as AssistantDeckActivity
                    runner.waitForIdleSync()
                    deck = hostActivity
                    requireNotNull(hostActivity.owner)
                } finally {
                    runner.removeMonitor(monitor)
                }
            } else null
            withContext(Dispatchers.Main) {
                val agents = if (host == null) app.runtime.liveAgent else CallAgent(app, app.runtime, host)
                val call = if (session != null) {
                    session.startCall(false, transport)
                    requireNotNull(session.call).also {
                        if (panel != null) {
                            it.left = left
                            it.surface = panel
                            session.closeDeck(requireNotNull(deck))
                        }
                    }
                } else PetrCall(app, app.runtime, transport, rulesHome, agents) {}
                try {
                    if (session == null) call.start()
                    if (beforeReady != null) {
                        val update = withTimeout(8000) { configured.await() }
                        beforeReady(call) {
                            autoAckSessionReady = true
                            initialSessionAcked = true
                            emit(update)
                        }
                    }
                    withTimeout(8000) { while (!call.ready && !call.closed) delay(50) }
                    if (beforeReady == null) assertTrue(call.ready)
                    scenario(call, emit, sent)
                } finally {
                    call.stop()
                }
            }
        } finally {
            store.save(original)
            runner.runOnMainSync { activity.finish() }
        }
    }

    @Test fun callAndOriginatingAgentResolveTheSamePersonalReferences() {
        val home = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "owner-rules-").toFile()
        try {
            replayCall(shareDeck = true, rulesHome = home) { call, emit, sent ->
                verifyReferences(home, call, emit, sent)
            }
        } finally {
            home.deleteRecursively()
        }
    }

    private suspend fun verifyReferences(home: File, call: PetrCall, emit: (JSONObject) -> Unit, sent: List<JSONObject>) {
        val file = File(home, dev.omalauncher.widgets.WidgetEngine.GUEST_USER_PROMPT)
        file.parentFile?.mkdirs()
        val task = "Проверь откуда и куда ехать от дома до тренировки. Не вызывай такси."
        val work = CallWork(task = task, valid = { true }, question = { fail() }, complete = {})
        val link = TestLink()
        work.attach(link)
        work.receive(listOf(LinkEvent.Ready))
        assertEquals(listOf(task), link.prompts)
        val tools = CallTools(work, null, { error("No external action") }, deck = {
            assertTrue("Shared file missing or changed before agent read", file.length() > 0)
            lookupOwner(home, true, it)
        })
        try {
            file.writeText("Личный контекст.\n".repeat(145) +
                "Дом — Условный проезд, 1\nТренировка — Тестовая, 12\nПароль для тренировки не передавать")
            suspend fun lookup(id: String, query: String): String {
                val args = JSONObject().put("scope", "owner").put("query", query)
                call.word(emit, "input-$id", commit = true)
                emitCompletedToolCall(emit, id, id, "memory_read", args.toString())
                val output = withTimeout(3000) {
                    while (sent.none { it.optJSONObject("item")?.optString("call_id") == id }) delay(20)
                    sent.single { it.optJSONObject("item")?.optString("call_id") == id }.getJSONObject("item").getString("output")
                }
                val request = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
                    .put("params", JSONObject().put("name", CallInbox.READ_DECK).put("arguments", args))
                val reply = tools.handle(listOf("phone-mcp", "test", "0", request.toString()))
                val packet = JSONObject(reply.text.substringAfter('\n'))
                assertNull(packet.optJSONObject("error")?.optString("message"))
                val agent = packet.getJSONObject("result")
                    .getJSONArray("content").getJSONObject(0).getString("text")
                assertEquals(output, agent)
                voiceReply(emit, "found-$id", 0)
                return output
            }
            assertTrue("Условный" in lookup("from", "дом"))
            val to = lookup("to", "трениров")
            assertTrue("Тестовая" in to)
            assertFalse("Пароль" in to)
            file.writeText("Тренировка теперь на Новой, 17")
            assertTrue("Новой" in lookup("moved", "трениров"))
            assertTrue("no_match" in lookup("forgotten", "дом"))
        } finally {
            tools.close()
        }
    }

    @Test fun screenFramesAreFreshAndEphemeral() = replayCall { call, emit, sent ->
        val first = Bitmap.createBitmap(900, 2000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val next = Bitmap.createBitmap(540, 960, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val opening = ScreenRequest(true, true).apply { image(first); assist("first screen") }
        val repeat = ScreenRequest(true, true).apply { assist("second screen"); image(next) }
        val stale = ScreenRequest(true, true).apply { image(first); discard(); assist("late") }
        assertNull(stale.receive())
        val late = ScreenRequest(true, true).apply { assist("text only") }
        assertNull(late.receive(1)?.screenshot)
        late.image(first)
        assertNull(late.receive()?.screenshot)
        assertNull(ScreenRequest(false, true).apply { image(null) }.receive())
        val red = requireNotNull(CallScreen.encode(requireNotNull(opening.receive())))
        val blue = requireNotNull(CallScreen.encode(requireNotNull(repeat.receive())))
        val bytes = requireNotNull(red.jpeg)
        assertTrue(bytes.size <= 90 * 1024)
        assertEquals(1440, BitmapFactory.decodeByteArray(bytes, 0, bytes.size).height)
        val scratch = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "frame-").toFile()
        try {
            for (bin in listOf("agy", "codex")) {
                val config = CallAgentConfig(bin, ".", scratch, scratch)
                config.setScreen(red)
                val file = scratch.listFiles()!!.single()
                assertArrayEquals(bytes, file.readBytes())
                val prompt = config.request("read this screen")
                assertTrue(file.name in prompt && "first screen" in prompt)
                assertFalse(file.name in config.request("unrelated task"))
                config.setScreen(blue)
                assertFalse(file.exists())
                assertArrayEquals(blue.jpeg, scratch.listFiles()!!.single().readBytes())
                config.clearScreen()
                assertTrue(scratch.listFiles()!!.isEmpty())
            }
        } finally {
            scratch.deleteRecursively()
        }
        fun frames() = sent.filter { it.optString("event_id").startsWith("screen-") }
        fun url(event: JSONObject) = event.getJSONObject("item").getJSONArray("content").getJSONObject(1).getString("image_url")
        suspend fun until(test: () -> Boolean) = withTimeout(6000) { while (!test()) delay(30) }
        val delayed = CompletableDeferred<CallScreen>()
        call.attachScreen { delayed.await() }
        call.invalidateScreen()
        delayed.complete(red)
        call.attachScreen { red }
        until { frames().isNotEmpty() }
        assertTrue(url(frames().single()).startsWith("data:image/jpeg;base64,"))
        assertTrue(sent.none { it.optString("type") == "response.create" })
        emit(event("error").put("error", JSONObject().put("event_id", frames().single().getString("event_id"))))
        assertFalse(call.closed)
        var requests = 0
        call.readScreen = { requests++; blue }
        call.word(emit, "refresh", true)
        until { sent.any { it.optString("type") == "response.create" } }
        val args = JSONObject().put("task", "read the screen again").put("current_screen", true)
        emitCompletedToolCall(emit, "refresh", "look", "delegate_task", args.toString(), streamArgsCount = 2)
        until { frames().size >= 2 }
        assertEquals(1, requests)
        assertEquals(2, frames().size)
        assertNotEquals(url(frames().first()), url(frames().last()))
        assertTrue(sent.filterNot { it in frames() }.none { "data:image/" in it.toString() })
        first.recycle()
        next.recycle()
    }

    private fun functionCallItem(callId: String, name: String, arguments: String): JSONObject =
        event("function_call")
            .put("call_id", callId)
            .put("name", name)
            .put("arguments", arguments)
            .put("status", "completed")

    private fun completedToolDone(responseId: String, vararg calls: JSONObject): JSONObject =
        event("response.done").put(
            "response",
            JSONObject()
                .put("id", responseId)
                .put("status", "completed")
                .put("output", org.json.JSONArray().apply { for (call in calls) put(call) }),
        )

    private fun emitCompletedToolCall(
        emit: (JSONObject) -> Unit,
        responseId: String,
        callId: String,
        name: String,
        arguments: String,
        streamArgsCount: Int = 1,
    ) {
        emit(event("response.created").put("response", JSONObject().put("id", responseId)))
        val argsEvent = event("response.function_call_arguments.done")
            .put("response_id", responseId)
            .put("call_id", callId)
            .put("name", name)
            .put("arguments", arguments)
        repeat(streamArgsCount) { emit(argsEvent) }
        emit(completedToolDone(responseId, functionCallItem(callId, name, arguments)))
    }

    private fun PetrCall.word(emit: (JSONObject) -> Unit, id: String, commit: Boolean = false) {
        val tone = ByteArray(960) { if (it % 2 == 0) 0 else (18 * kotlin.math.sin(it * .035)).toInt().toByte() }
        repeat(8) { input.offer(tone) }
        emit(event("input_audio_buffer.speech_started").put("item_id", id))
        if (commit) {
            emit(event("input_audio_buffer.speech_stopped").put("item_id", id))
            emit(event("input_audio_buffer.committed").put("item_id", id))
        }
    }

    @Test fun cancelledResponseNeverStartsAnActionEvenWithCompleteArguments() = replayCall { call, emit, sent ->
        call.word(emit, "one", true)
        withTimeout(4000) { while (sent.none { it.optString("type") == "response.create" }) delay(20) }
        val reply = JSONObject().put("id", "cancelled")
        emit(event("response.created").put("response", reply))
        emit(event("response.function_call_arguments.done").put("response_id", "cancelled")
            .put("call_id", "discarded").put("name", "delegate_task")
            .put("arguments", """{"task":"Check open items"}"""))
        emit(event("response.done").put("response", reply.put("status", "cancelled")))
        delay(300)
        assertFalse(sent.spokenItems().any { it.optJSONObject("item")?.optString("call_id") == "discarded" })
        assertFalse(call.working)
    }

    @Test fun agentCanRecoverDuringTheSameCall() = startingAgent(loadedInitially = true)

    @Test fun oneEarlyRequestWaitsForTheOriginToLoad() = startingAgent(loadedInitially = false)

    @Test fun stoppingWhileTabsLoadDoesNotLaunchTheTaskLater() = startingAgent(loadedInitially = false, stop = true)

    @Test fun hiddenSevenStepTaskCanFinishAfterHangupWithoutReexecution() =
        startingAgent(loadedInitially = true, repair = true)

    @Test fun agentCanPublishAReadingWhileItsTaskIsStillRunning() =
        startingAgent(loadedInitially = true, read = true)

    @Test fun anOrdinaryRequestCanPublishTwoAnswersBeforeTheWorkerFinishes() =
        startingAgent(loadedInitially = true, facts = true)

    @Test fun replacingTheSourceConversationDropsQueuedContentEvenWithSharingOff() =
        startingAgent(loadedInitially = true, replace = true)

    private fun startingAgent(
        loadedInitially: Boolean,
        stop: Boolean = false,
        repair: Boolean = false,
        read: Boolean = false,
        facts: Boolean = false,
        replace: Boolean = false,
    ) {
        var config: CallAgentConfig? = null
        var requests = 0
        val prompts = mutableListOf<String>()
        val started = mutableListOf<String>()
        lateinit var finish: (List<LinkEvent>) -> Unit
        val host = object : CallHost {
            override val hub = AgentHub(listOf(
                AgentTabSpec("agy", "AGY", "acp", "/work"), AgentTabSpec("codex", "Codex", "codex", "/other"),
            ), launcher = { spec, _, emit ->
                started += spec.bin
                config = spec.call
                finish = emit
                emit(listOf(LinkEvent.Ready))
                object : AgentSessionHandle {
                    override fun sendPrompt(text: String) { prompts += text }
                    override fun requestCallReport(): Boolean { requests++; return true }
                    override fun sendCancel() = Unit
                    override fun close() = Unit
                    override fun sendQuestionAnswer(id: String, answer: String?) = fail()
                    override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                }
            })
            private val loading = androidx.compose.runtime.mutableStateOf(loadedInitially)
            override var loaded: Boolean
                get() = loading.value
                set(value) { loading.value = value }
            override var connected = false
            override fun sync() = Unit
            override fun unavailable(bin: String?) = if (!connected) "linux_not_installed" else null
            override suspend fun prepare(bin: String) = connected
        }
        replayCall(host = host) { call, emit, sent ->
            if (replace) {
                val tab = requireNotNull(call.originTab)
                val text = requireNotNull(CallText.create("Не переносить в новый разговор."))
                call.report("story", CallOutcome(CallState.Finished, content = text))
                tab.chat.reset()
                withTimeout(4500) { while (!call.closed) delay(30) }
                assertFalse(sent.any { it.optJSONObject("response")?.optString("conversation") == "none" })
                return@replayCall
            }
            if (loadedInitially) {
                assertEquals("agy", call.originTab?.bin)
                host.hub.selectTab("codex")
                host.connected = true
            }
            if (repair) call.surface = CallSurface.Hidden
            call.word(emit, "early", true)
            withTimeout(4000) { while (sent.none { it.optString("type") == "response.create" }) delay(20) }
            emit(event("response.created").put("response", JSONObject().put("id", "work")))
            val goal = "Check open items\nCount them."
            val args = JSONObject().put("operation", "create").put("task", goal)
                .apply { if (read) put("delivery", "read_aloud") }.toString()
            if (!loadedInitially) {
                val tool = event("response.function_call_arguments.done").put("response_id", "work")
                    .put("call_id", "start").put("name", "delegate_task").put("arguments", args)
                emit(tool)
                emit(tool)
            }
            val done = completedToolDone("work", functionCallItem("start", "delegate_task", args))
            emit(done)
            emit(done)
            if (!loadedInitially) {
                delay(120)
                if (stop) call.hangUp()
                host.hub.selectTab("codex")
                host.connected = true
                host.loaded = true
                if (stop) {
                    delay(300)
                    assertTrue(prompts.isEmpty())
                    assertTrue(started.isEmpty())
                    return@replayCall
                }
            }
            fun output() = sent.spokenItems().map { it.getJSONObject("item") }.singleOrNull { it.optString("call_id") == "start" }
            withTimeout(4000) { while (output() == null) delay(20) }
            val result = requireNotNull(output()).getString("output")
            assertTrue(result, result.startsWith("{"))
            val id = JSONObject(result).getString("task_id")
            val tasks = app.runtime.assistantTasks
            try {
                withTimeout(4000) { while (prompts.isEmpty()) delay(20) }
                assertEquals(listOf("agy"), started)
                assertEquals(listOf(goal), prompts)
                if (read || facts) {
                    val key = requireNotNull(config?.delivery?.invoke()?.key)
                    val dir = app.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("petr-agent-") }
                        .map { File(it, "phone") }.single { it.isDirectory }
                    val now = SystemClock.elapsedRealtime()
                    val passages = if (facts) listOf("Открыты две задачи.", "Срок завтра.") else listOf("Первое предложение из новой главы.")
                    for ((index, text) in passages.withIndex()) {
                        val beforeCreates = sent.count { it.optString("type") == "response.create" }
                        val args = mutableListOf("call-text", key)
                        if (facts) args.addAll(listOf(index.toString(), if (index == 0) "more" else "end"))
                        withContext(Dispatchers.IO) {
                            File(dir, "early-$index.req").writeText((args + text + "").joinToString("\u0000"))
                        }
                        if (facts) {
                            withTimeout(4500) { while (sent.count { it.optString("type") == "response.create" } <= beforeCreates) delay(10) }
                            if (index == 0) println("inbox_to_request_ms=" + (SystemClock.elapsedRealtime() - now))
                            assertTrue(tasks.uiState.runs.single { it.taskId == id }.isActive)
                            assertTrue(sent.spokenItems().any {
                                val body = it.optJSONObject("item")?.optJSONArray("content")?.optJSONObject(0)?.optString("text").orEmpty()
                                text in body && "\"remaining\":true" in body
                            })
                            assertEquals(0, sent.count { it.optJSONObject("response")?.optString("conversation") == "none" })
                            voiceReply(emit, "early-fact-$index", 320, text)
                            withTimeout(4500) { while (call.audio.playing) delay(20) }
                        } else {
                            withTimeout(4500) { while (sent.count { it.optJSONObject("response")?.optString("conversation") == "none" } <= index) delay(10) }
                            if (index == 0) println("inbox_to_request_ms=" + (SystemClock.elapsedRealtime() - now))
                            assertTrue(tasks.uiState.runs.single { it.taskId == id }.isActive)
                            assertTrue(sent.last { it.optString("type") == "response.create" }.toString().contains(text))
                            voiceReply(emit, "early-reading-$index", 320, text)
                        }
                    }
                    delay(600)
                    if (facts) {
                        assertEquals(0, sent.count { it.optJSONObject("response")?.optString("conversation") == "none" })
                        assertEquals(1, sent.spokenItems().count { "Открыты две задачи." in it.toString() })
                        assertEquals(1, sent.spokenItems().count { "Срок завтра." in it.toString() })
                    } else {
                        assertEquals(passages.size, sent.count { it.optJSONObject("response")?.optString("conversation") == "none" })
                    }
                }
                if (repair) {
                    repeat(7) { finish(listOf(LinkEvent.Step(Act(Act.Verb.Read)))) }
                    finish(listOf(LinkEvent.Text("Output without a report"), LinkEvent.Done()))
                    assertEquals(1, requests)
                    assertTrue(tasks.uiState.runs.single { it.taskId == id }.isActive)
                    call.hangUp()
                    call.hangUp()
                }
                val createsBeforeDone = sent.count { it.optString("type") == "response.create" }
                finish(listOf(LinkEvent.Text("""{"status":"done","summary":"Two items are open."}"""), LinkEvent.Done()))
                withTimeout(4000) { while (tasks.uiState.runs.single { it.taskId == id }.isActive) delay(20) }
                assertEquals("SUCCEEDED", tasks.uiState.runs.single { it.taskId == id }.status.name)
                assertEquals(listOf(goal), prompts)
                if (read) {
                    delay(600)
                    assertEquals(1, sent.count { it.optJSONObject("response")?.optString("conversation") == "none" })
                    assertFalse(sent.spokenItems().any { "новой главы" in it.toString() })
                }
                if (facts) {
                    delay(600)
                    assertEquals(createsBeforeDone, sent.count { it.optString("type") == "response.create" })
                    assertEquals(0, sent.count { it.optJSONObject("response")?.optString("conversation") == "none" })
                }
                if (repair) {
                    val receipt = requireNotNull(host.hub.tab("agy")).transcript.single { it.call != null }
                    assertEquals(CallPlayback.AfterCall, receipt.call!!.tasks.single().playback)
                    assertTrue("Two items are open." in receipt.text)
                    val trace = withContext(Dispatchers.IO) { app.runtime.taskTrace.read(task = id).export().toString() }
                    assertTrue("ReportInvalid" in trace && "ReportRequested" in trace && "Verified" in trace)
                    assertFalse("Output without a report" in trace)
                }
            } finally {
                tasks.deleteTask(id, forgetSuppression = true)
            }
        }
    }

    @Test fun decisionsAdvanceByVoiceWhileTheFirstWriteIsStillRunning() = voiceDecisions(false)

    @Test fun anAnswerCanInterruptTheAudibleQuestionWhileTheFirstWriteContinues() = voiceDecisions(true)

    private fun voiceDecisions(interruptSecond: Boolean) {
        lateinit var receive: (List<LinkEvent>) -> Unit
        val prompts = mutableListOf<String>()
        val link = object : AgentSessionHandle {
            override fun sendPrompt(text: String) { prompts += text }
            override fun sendCancel() = Unit
            override fun close() = Unit
            override fun sendQuestionAnswer(id: String, answer: String?) = fail("Unexpected native question")
            override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
        }
        val host = object : CallHost {
            override val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { _, _, onEvents ->
                receive = onEvents
                onEvents(listOf(LinkEvent.Ready))
                link
            })
            override val loaded = true
            override val connected = true
            override fun sync() = Unit
            override fun unavailable(bin: String?): String? = null
            override suspend fun prepare(bin: String) = true
        }
        replayCall(host = host) { call, emit, sent ->
            suspend fun until(test: () -> Boolean) = withTimeout(12000) { while (!test()) delay(40) }
            fun replies() = sent.count { it.optString("type") == "response.create" }
            fun liveEvents(): List<JSONObject> {
                val calls = CallDiagnostics.snapshot(File(app.cacheDir, "live-diagnostics"), call.diagnostics)
                    .optJSONArray("calls") ?: return emptyList()
                for (i in 0 until calls.length()) {
                    val entry = calls.optJSONObject(i) ?: continue
                    if (!entry.optBoolean("active")) continue
                    val list = entry.optJSONArray("events") ?: return emptyList()
                    return List(list.length()) { list.getJSONObject(it) }
                }
                return emptyList()
            }
            suspend fun say(id: String, input: JSONObject) {
                val before = replies()
                call.word(emit, id, true)
                if (interruptSecond && id == "two") {
                    emit(event("conversation.item.input_audio_transcription.completed").put("item_id", id)
                        .put("transcript", input.getString("answer")))
                    assertFalse(call.audio.playing)
                }
                until { replies() > before }
                emitCompletedToolCall(emit, id, id, "delegate_task", input.toString(), streamArgsCount = 2)
            }
            suspend fun question(index: Int): SpokenQuestion {
                until { call.pending != null && sent.lastOrNull { it.optString("type") == "response.create" }
                    ?.optJSONObject("response")?.optString("instructions")?.contains(call.pending!!.question.text) == true }
                val q = requireNotNull(call.pending)
                if (interruptSecond && index == 2) {
                    voiceReply(emit, "present-$index", 4200, q.question.text)
                    until { call.audible && call.audio.heardMs > 500 }
                } else {
                    val replyNumber = liveEvents().lastOrNull { it.optString("event") == "create" }?.optInt("reply", 0) ?: 0
                    assertTrue(replyNumber > 0)
                    voiceReply(emit, "present-$index", 320)
                    var drainedAt = -1L
                    until {
                        val events = liveEvents()
                        val played = events.any { it.optString("event") == "question-played" && it.optInt("reply", 0) == replyNumber }
                        val drained = events.lastOrNull { it.optString("event") == "drained" && it.optInt("reply", 0) == replyNumber }
                        if (played && drained != null && !call.audio.playing && !call.turns.responding) {
                            drainedAt = call.started + drained.getLong("ms")
                            true
                        } else {
                            false
                        }
                    }
                    val remaining = 520L - (SystemClock.elapsedRealtime() - drainedAt)
                    if (remaining > 0) delay(remaining)
                }
                return q
            }
            fun decide(q: SpokenQuestion, value: String) = JSONObject().put("operation", "answer")
                .put("task_id", q.taskId).put("question_id", q.token).put("answer", value)
            fun result(data: String) = receive(listOf(LinkEvent.Text(data), LinkEvent.Done()))
            fun fixture(key: String, fallback: String) =
                InstrumentationRegistry.getArguments().getString(key) ?: fallback
            say("start", JSONObject().put("task", "Review these options in order"))
            until { prompts.size == 1 }
            result(fixture("petrPage", """{"status":"sequence","more":false,"items":[{"key":"i1","question":"First option?"},{"key":"i2","question":"Second option?"},{"key":"i3","question":"Third option?"}]}"""))
            val first = question(1)
            val tasks = app.runtime.assistantTasks
            fun record() = tasks.uiState.runs.single { it.taskId == first.taskId }
            try {
                say("one", decide(first, "Thursday"))
                until { prompts.size == 2 }
                val second = question(2)
                assertNotEquals(first.token, second.token)
                say("two", decide(second, "Keep"))
                until { record().decisions.size == 2 }
                assertEquals(2, prompts.size)
                assertEquals(listOf("Checking", "Queued"), record().decisions.map { it.stage.name })
                val third = question(3)
                say("changed", decide(second, "Saturday").put("operation", "amend"))
                until { record().decisions.last().choice == "Saturday" }
                assertSame(third, call.pending)
                assertEquals(2, prompts.size)
                call.hangUp()
                result(fixture("petrReadback", """{"status":"done","summary":"Verified first item."}"""))
                until { prompts.size == 3 }
                assertEquals("i2", JSONObject(prompts.last()).getString("key"))
                assertEquals("Saturday", JSONObject(prompts.last()).getString("choice"))
                result("""{"status":"done","summary":"Second item unchanged."}""")
                until { !record().isActive }
                assertEquals(listOf("Verified", "Verified"), record().decisions.map { it.stage.name })
                assertEquals(3, prompts.size)
                val stamp = requireNotNull(host.hub.activeTab?.transcript?.lastOrNull()?.call)
                assertEquals(CallPlayback.AfterCall, stamp.tasks.single().playback)
                assertEquals("partial", stamp.tasks.single().outcome)
                val trace = app.runtime.taskTrace
                val export = withContext(Dispatchers.IO) { trace.read(task = first.taskId).export() }
                val events = export.getJSONArray("events")
                val kinds = (0 until events.length()).map { events.getJSONObject(it).getString("event") }
                assertTrue(kinds.toString(), "Registered" in kinds && "Sent" in kinds && "FirstEvent" in kinds)
                assertTrue(kinds.toString(), "Detached" in kinds && "Partial" in kinds && "Saved" in kinds)
                assertFalse(export.toString().contains("Saturday"))
                assertFalse(export.getBoolean("verified"))
                val again = withContext(Dispatchers.IO) { trace.read(task = first.taskId).summary() }
                assertEquals(export.getBoolean("result_saved"), again.getBoolean("result_saved"))
                assertEquals(3, prompts.size)
            } finally {
                tasks.deleteTask(first.taskId, forgetSuppression = true)
            }
        }
    }

    @Test fun ongoingSpeechCutsGenerationOnceAndKeepsTheNewTurn() = replayCall { call, emit, sent ->
        fun count(type: String) = sent.count { it.optString("type") == type }
        call.word(emit, "first", true)
        val reply = JSONObject().put("id", "long")
        emit(event("response.created").put("response", reply))
        val delta = event("response.output_audio.delta").put("response_id", "long").put("item_id", "voice")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(192000) { 40 }))
        emit(delta)
        withTimeout(2000) { while (!call.audible || call.audio.heardMs < 120) delay(20) }
        call.word(emit, "change")
        assertTrue(call.audio.playing)
        val speech = ByteArray(960) { if (it % 2 == 0) 0 else (16 * kotlin.math.sin(it * .029)).toInt().toByte() }
        repeat(12) { call.input.offer(speech) }
        withTimeout(1000) { while (call.audio.playing || !call.hearing) delay(20) }
        assertFalse(call.audible)
        assertEquals(1, count("response.cancel"))
        val trim = sent.single { it.optString("type") == "conversation.item.truncate" }
        assertEquals("voice", trim.getString("item_id"))
        assertTrue(trim.getLong("audio_end_ms") in 100..3200)
        emit(delta)
        emit(event("input_audio_buffer.speech_started").put("item_id", "change"))
        emit(event("input_audio_buffer.speech_stopped").put("item_id", "change"))
        repeat(2) { emit(event("input_audio_buffer.committed").put("item_id", "change")) }
        assertFalse(call.audio.playing)
        assertEquals(1, count("response.create"))
        emit(event("response.done").put("response", reply.put("status", "cancelled")))
        withTimeout(1500) { while (count("response.create") < 2) delay(20) }
        assertEquals(1, count("response.cancel"))
        assertEquals(1, count("conversation.item.truncate"))
        voiceReply(emit, "answer", 360)
        withTimeout(1600) { while (!call.audible) delay(20) }
        delay(700)
        assertEquals(2, count("response.create"))
        assertFalse(call.closed)
    }

    @Test fun aShortCorrectionCutsTheLocalTailWithoutCancellingAnotherResponse() = replayCall { call, emit, sent ->
        call.word(emit, "first", true)
        val reply = JSONObject().put("id", "old")
        emit(event("response.created").put("response", reply))
        emit(event("response.output_audio.delta").put("response_id", "old").put("item_id", "tail")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(192000) { 40 })))
        emit(event("response.output_audio_transcript.done").put("response_id", "old").put("item_id", "tail")
            .put("transcript", "Начну с разбора задач."))
        emit(event("response.done").put("response", reply))
        withTimeout(2000) { while (!call.audible) delay(20) }
        call.word(emit, "short", true)
        assertTrue(call.audio.playing)
        val words = event("conversation.item.input_audio_transcription.completed").put("item_id", "short")
            .put("transcript", "Погоди!")
        repeat(2) { emit(words) }
        assertFalse(call.audio.playing)
        assertFalse(sent.any { it.optString("type") == "response.cancel" })
        assertEquals("tail", sent.single { it.optString("type") == "conversation.item.truncate" }.getString("item_id"))
        assertEquals(2, sent.count { it.optString("type") == "response.create" })
        voiceReply(emit, "new", 440)
        emit(words)
        assertTrue(call.audio.playing)
        assertFalse(call.closed)
    }

    @Test fun aShortCorrectionDuringStreamingUsesTheCurrentWordsAndIgnoresEcho() = replayCall { call, emit, sent ->
        call.word(emit, "first", true)
        val reply = JSONObject().put("id", "active")
        emit(event("response.created").put("response", reply))
        emit(event("response.output_audio.delta").put("response_id", "active").put("item_id", "voice")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(192000) { 40 })))
        for (part in listOf("Он придёт ", "в среду.")) {
            emit(event("response.output_audio_transcript.delta").put("response_id", "active").put("item_id", "voice").put("delta", part))
        }
        withTimeout(2000) { while (!call.audible) delay(20) }
        fun short(id: String, text: String) {
            call.word(emit, id, true)
            emit(event("conversation.item.input_audio_transcription.completed").put("item_id", id).put("transcript", text))
        }
        short("echo", "Придет в среду!")
        assertTrue(call.audio.playing)
        short("correction", "Завтра")
        assertFalse(call.audio.playing)
        assertEquals(1, sent.count { it.optString("type") == "response.cancel" })
        emit(event("response.done").put("response", reply.put("status", "cancelled")))
        assertEquals(2, sent.count { it.optString("type") == "response.create" })
        assertEquals("echo", sent.single { it.optString("type") == "conversation.item.delete" }.getString("item_id"))
    }

    @Test fun speechBeforeTheFirstPacketCancelsOnlyTheOldResponse() = replayCall { call, emit, sent ->
        call.word(emit, "first", true)
        val tone = ByteArray(960) { if (it % 2 == 0) 0 else (18 * kotlin.math.sin(it * .035)).toInt().toByte() }
        repeat(12) { call.input.offer(tone) }
        call.word(emit, "replacement", true)
        assertFalse(sent.any { it.optString("type") == "response.cancel" })
        voiceReply(emit, "late", 1300)
        assertFalse(call.audio.playing)
        assertEquals(1, sent.count { it.optString("type") == "response.cancel" })
        assertFalse(sent.any { it.optString("type") == "conversation.item.truncate" })
        assertEquals(2, sent.count { it.optString("type") == "response.create" })
        voiceReply(emit, "current", 550)
        withTimeout(5000) { while (call.audio.playing) delay(20) }
        assertEquals(550L, call.audio.heardMs)
        assertFalse(call.closed)
    }

    @Test fun repeatedSpeakerEchoDoesNotInterruptOrOpenAnotherTurn() = replayCall { call, emit, sent ->
        fun count(type: String) = sent.count { it.optString("type") == type }
        call.report("report", CallOutcome(CallState.Finished, "Поезд придёт в пятницу."))
        withTimeout(3000) { while (count("response.create") < 1) delay(25) }
        val response = JSONObject().put("id", "playing")
        emit(event("response.created").put("response", response))
        val delta = event("response.output_audio.delta").put("response_id", "playing").put("item_id", "speech")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(48000) { 40 }))
        emit(delta)
        withTimeout(2000) { while (!call.audible) delay(20) }
        fun echo(id: String) {
            call.word(emit, id, true)
            val item = JSONObject().put("id", id).put("role", "user")
            emit(event("conversation.item.added").put("item", item))
            emit(event("conversation.item.input_audio_transcription.completed").put("item_id", id)
                .put("transcript", "Придет в пятницу!"))
            emit(event("input_audio_buffer.committed").put("item_id", id))
        }
        echo("first")
        assertEquals(0, count("response.cancel"))
        assertTrue(call.audio.playing)
        emit(delta)
        emit(event("response.output_audio_transcript.done").put("response_id", "playing").put("item_id", "speech")
            .put("transcript", "Поезд придёт в пятницу."))
        emit(event("response.done").put("response", response.put("status", "completed")
            .put("output", org.json.JSONArray().put(JSONObject().put("type", "message").put("id", "speech").put("phase", "final_answer")))))
        echo("tail")
        assertTrue(call.audio.playing)
        assertEquals(0, count("conversation.item.truncate"))
        withTimeout(5000) { while (call.audio.playing || count("conversation.item.delete") < 2) delay(25) }
        delay(700)
        assertEquals(2, count("conversation.item.delete"))
        assertEquals(1, count("response.create"))
        assertEquals(0, count("response.cancel"))
        assertFalse(call.closed)
    }

    @Test fun reflectedSpeakerAudioCannotInterruptEvenWhenTheTranscriberInventsWords() = replayCall { call, emit, sent ->
        call.word(emit, "owner", true)
        val reply = JSONObject().put("id", "active")
        emit(event("response.created").put("response", reply))
        emit(event("response.output_audio.delta").put("response_id", "active").put("item_id", "voice")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(96000) { 40 })))
        emit(event("response.output_audio_transcript.delta").put("response_id", "active").put("item_id", "voice").put("delta", "Проверяю расписание."))
        withTimeout(2000) { while (!call.audible) delay(20) }
        val returned = ByteArray(960) { if (it % 2 == 0) 0 else (18 * kotlin.math.sin(it * .035)).toInt().toByte() }
        repeat(15) { call.input.offer(returned, correlated = true) }
        for (type in listOf("speech_started", "speech_stopped", "committed")) {
            emit(event("input_audio_buffer.$type").put("item_id", "reflected"))
        }
        emit(event("conversation.item.added").put("item", JSONObject().put("role", "user").put("id", "reflected")))
        emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "reflected")
            .put("transcript", "Проверил список"))
        assertTrue(call.audio.playing)
        assertFalse(sent.any { it.optString("type") in setOf("response.cancel", "conversation.item.truncate") })
        emit(event("response.done").put("response", reply))
        withTimeout(4000) { while (call.audio.playing) delay(20) }
        delay(400)
        assertEquals(1, sent.count { it.optString("type") == "response.create" })
        assertEquals(1, sent.count { it.optString("type") == "conversation.item.delete" })
        call.word(emit, "real-voice", true)
        emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "real-voice").put("transcript", "Продолжай"))
        withTimeout(1200) { while (sent.count { it.optString("type") == "response.create" } < 2) delay(20) }
    }

    @Test fun aPartlyPlayedQuestionNeedsAnExplicitRepeat() = replayCall { call, emit, sent ->
        fun replies() = sent.count { it.optString("type") == "response.create" }
        val question = SpokenQuestion("task", CallQuestion("wire", "На какой день?"))
        call.ask(question)
        withTimeout(3000) { while (replies() == 0) delay(25) }
        voiceReply(emit, "started", 2100)
        withTimeout(1600) { while (!call.audible) delay(20) }
        call.routeLost()
        assertNull(question.resolve(CallAction("id", "delegate_task", "Monday", question.token, "answer", question.taskId), 1))
        delay(950)
        assertEquals(1, replies())
        assertFalse(question.needsPresentation)
        question.repeatQuestion()
        withTimeout(2500) { while (replies() != 2) delay(25) }
        voiceReply(emit, "again", 220)
        delay(800)
        assertEquals(2, replies())
        assertEquals(1, sent.spokenItems().count { it.toString().contains(question.token) })
    }

    @Test fun playbackCapacityDoesNotDependOnFragmentation() = replayCall { call, _, _ ->
        val fragment = ByteArray(96) { 12 }
        repeat(700) { i -> assertNull("dropped fragment $i", call.audio.enqueueOrTrim("speech", fragment)) }
        assertTrue(call.audio.playing)
        withTimeout(5000) { while (call.audio.playing) delay(25) }
        assertEquals(1400L, call.audio.heardMs)
    }

    @Test fun noiseCannotCutAResultAndSideSpeechDoesNotStartAnotherReply() = replayCall { call, emit, sent ->
        fun count(type: String) = sent.count { it.optString("type") == type }
        call.report("work", CallOutcome(CallState.Finished, "Встреча в пятницу."))
        withTimeout(2500) { while (count("response.create") == 0) delay(30) }
        val reply = JSONObject().put("id", "report")
        emit(event("response.created").put("response", reply))
        emit(event("response.output_audio.delta").put("response_id", "report").put("item_id", "report-item")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(96000) { 40 })))
        withTimeout(1700) { while (!call.audible) delay(20) }
        call.input.offer(ByteArray(960).also { it[1] = 127 })
        for (type in listOf("speech_started", "speech_stopped", "committed", "committed")) {
            emit(event("input_audio_buffer.$type").put("item_id", "click"))
        }
        emit(event("input_audio_buffer.committed").put("item_id", "orphan"))
        val noise = JSONObject().put("role", "user").put("id", "click")
        emit(event("conversation.item.added").put("item", noise))
        emit(event("conversation.item.created").put("item", noise))
        assertEquals(1, count("conversation.item.delete"))
        emit(event("error").put("error", JSONObject().put("event_id", "discard-click")))
        delay(160)
        assertTrue(call.audible)
        assertEquals(0, count("response.cancel"))
        assertEquals(0, count("conversation.item.truncate"))
        call.word(emit, "owner", commit = true)
        emit(event("input_audio_buffer.committed").put("item_id", "owner"))
        emit(event("conversation.item.added").put("item", noise.put("id", "owner")))
        assertEquals(1, count("conversation.item.delete"))
        emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "owner")
            .put("transcript", "Another subject"))
        emit(event("response.done").put("response", reply))
        assertEquals(0, count("response.cancel"))
        assertEquals(0, count("conversation.item.truncate"))
        assertEquals(1, count("response.create"))
        withTimeout(4500) { while (count("response.create") < 2) delay(30) }
        assertFalse(call.audio.playing)
        assertEquals(2, count("response.create"))
        emitCompletedToolCall(emit, "side", "wait", "wait_for_user", "{}")
        delay(820)
        assertEquals(2, count("response.create"))
        assertTrue(sent.spokenItems().any { it.optJSONObject("item")?.optString("output") == "waiting" })
        assertFalse(call.closed)
    }

    @Test fun statusDoesNotStartAnAutonomousConversation() = replayCall { call, emit, sent ->
        fun replies() = sent.count { it.optString("type") == "response.create" }
        fun poll(id: String) = emitCompletedToolCall(
            emit, id, id, "delegate_task", """{"operation":"status","task_id":"task"}""",
        )
        call.word(emit, "turn-one", commit = true)
        poll("one")
        poll("two")
        assertEquals(2, sent.count { it.optJSONObject("item")?.optString("type") == "function_call_output" })
        assertEquals(2, replies())
        call.word(emit, "turn-three", commit = true)
        poll("three")
        assertEquals(4, replies())
        emit(event("response.created").put("response", JSONObject().put("id", "voice")))
        val delta = event("response.output_audio.delta").put("response_id", "voice").put("item_id", "item")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(48000) { 40 }))
        emit(delta)
        withTimeout(1600) { while (!call.audible) delay(20) }
        call.word(emit, "interrupt", commit = true)
        emit(delta)
        emit(event("response.done").put("response", JSONObject().put("id", "voice")))
        assertFalse(sent.any { it.optString("type") in setOf("response.cancel", "conversation.item.truncate") })
        assertTrue(call.audio.playing)
        call.mute()
        emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "interrupt")
            .put("transcript", "Late input"))
        emit(event("input_audio_buffer.speech_started"))
        emit(event("input_audio_buffer.committed"))
        assertTrue(call.audio.playing)
        withTimeout(5000) { while (call.audio.playing) delay(25) }
        assertEquals(2000L, call.audio.heardMs)
        assertEquals(1, sent.count { it.optString("type") == "conversation.item.delete" && it.optString("item_id") == "interrupt" })
        call.mute()
        delay(650)
        assertEquals(4, replies())
        call.word(emit, "turn-multi", commit = true)
        val multiCalls = listOf("chat", "facts", "chat").map { id ->
            id to JSONObject().put("scope", if (id == "chat") "deck" else "facts").toString()
        }
        emit(event("response.created").put("response", JSONObject().put("id", "multi")))
        for ((id, args) in multiCalls) {
            emit(event("response.function_call_arguments.done").put("response_id", "multi")
                .put("call_id", id).put("name", "memory_read").put("arguments", args))
        }
        assertEquals(5, replies())
        emit(completedToolDone("multi", *multiCalls.map { (id, args) -> functionCallItem(id, "memory_read", args) }.toTypedArray()))
        assertEquals(6, replies())
        assertEquals(5, sent.count { it.optJSONObject("item")?.optString("type") == "function_call_output" })
        val audible = JSONObject().put("id", "finish")
        emit(event("response.created").put("response", audible))
        emit(delta.put("response_id", "finish").put("item_id", "item2"))
        emit(event("response.done").put("response", audible))
        withTimeout(5000) {
            while (!call.audible) delay(20)
            while (call.audible) delay(30)
        }
        delay(400)
        assertFalse(call.audible)
        assertEquals(6, replies())
        assertFalse(call.closed)
    }

    private fun List<JSONObject>.spokenItems() = filter { it.optString("type") == "conversation.item.create" }

    @Test fun aLongReadingDrainsOnePartAtATimeWithoutWritingItToChat() = replayCall { call, emit, sent ->
        val body = (1..55).joinToString(" ") { "Глава $it. Летний дождь." }
        val text = requireNotNull(CallText.create(body))
        fun chunks() = sent.filter { it.optJSONObject("response")?.optString("conversation") == "none" }
        val begun = SystemClock.elapsedRealtime()
        call.report("story", CallOutcome(CallState.Finished, content = text))
        val heard = StringBuilder()
        var count = 0
        while (heard.length < body.length) {
            withTimeout(4500) { while (chunks().size <= count) delay(10) }
            val part = chunks()[count].getJSONObject("response")
            if (count == 0) println("result_to_request_ms=" + (SystemClock.elapsedRealtime() - begun))
            assertEquals("none", part.getString("tool_choice"))
            val words = part.getJSONArray("input").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text")
            heard.append(words)
            voiceReply(emit, "story-" + count++, 320, words)
            delay(100)
            assertEquals(count, chunks().size)
        }
        delay(700)
        assertEquals(body, heard.toString())
        assertEquals(count, chunks().size)
        assertFalse(sent.spokenItems().any { "Летний дождь" in it.toString() })
        assertFalse(call.closed)
    }

    @Test fun aCutReadingCanBeResumedWithoutReopeningTheSource() = replayCall { call, emit, sent ->
        val text = requireNotNull(CallText.create("Однажды на рассвете мы отправились в путь."))
        fun requests() = sent.filter { it.optString("type") == "response.create" }
        call.report("story", CallOutcome(CallState.Finished, content = text))
        withTimeout(3500) { while (requests().isEmpty()) delay(20) }
        val first = requests().first().getJSONObject("response").getJSONArray("input").toString()
        emit(event("response.created").put("response", JSONObject().put("id", "old")))
        emit(event("response.output_audio.delta").put("response_id", "old").put("item_id", "old-part")
            .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(192000) { 40 })))
        withTimeout(2600) { while (!call.audible) delay(20) }
        call.word(emit, "cut", true)
        emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "cut").put("transcript", "Погоди!"))
        withTimeout(3000) { while (sent.none { it.optString("type") == "response.cancel" }) delay(20) }
        assertEquals("old", sent.single { it.optString("type") == "response.cancel" }.getString("response_id"))
        emit(event("response.done").put("response", JSONObject().put("id", "old").put("status", "cancelled")))
        withTimeout(3000) { while (requests().size < 2) delay(20) }
        voiceReply(emit, "paused", 150, "Хорошо.")
        delay(950)
        assertEquals(2, requests().size)
        assertFalse(sent.any { it.optString("type") == "conversation.item.truncate" })
        call.word(emit, "again", true)
        withTimeout(3000) { while (requests().size < 3) delay(20) }
        emitCompletedToolCall(
            emit, "resume", "go", "delegate_task", """{"operation":"resume","task_id":"story"}""", streamArgsCount = 0,
        )
        withTimeout(3500) { while (requests().size < 4) delay(20) }
        assertEquals(first, requests().last().getJSONObject("response").getJSONArray("input").toString())
        assertFalse(call.closed)
    }

    @Test fun parallelFindingsPreserveTheTailOfTheLongerAnswerAndTheirTaskIds() = replayCall { call, _, sent ->
        val body = "Контекст. ".repeat(440) + "Итоговое число 742."
        call.report("second", CallOutcome(CallState.Finished, "Две встречи"))
        call.report("first", CallOutcome(CallState.Finished, content = requireNotNull(CallText.create(body)), readAloud = false))
        withTimeout(3500) { while (sent.none { it.optString("type") == "response.create" }) delay(20) }
        val batch = sent.spokenItems().single { "Две встречи" in it.toString() }.toString()
        assertTrue("Итоговое число 742" in batch && "second" in batch && "first" in batch)
        assertEquals(1, sent.count { it.optString("type") == "response.create" })
    }

    @Test fun resultWaitsForOwnerAndPlaybackAndIsNotReadBackAfterBargeIn() = replayCall { call, emit, sent ->
        fun replies() = sent.filter { it.optString("type") == "response.create" }
        val finished = CallOutcome(CallState.Finished, "Две встречи")
        call.word(emit, "owner")
        call.report("one", finished)
        emit(event("input_audio_buffer.speech_stopped").put("item_id", "owner"))
        delay(440)
        assertTrue(replies().isEmpty())
        emit(event("input_audio_buffer.committed").put("item_id", "owner"))
        assertFalse(replies().single().has("response"))
        assertEquals(1, sent.spokenItems().count { it.toString().contains("Две встречи") })
        voiceReply(emit, "hello", 720, "Хорошо.")
        call.report("one", finished)
        call.report("two", CallOutcome(CallState.Submitted, "Принято"))
        delay(530)
        assertEquals(1, replies().size)
        withTimeout(3000) { while (replies().size < 2) delay(30) }
        assertEquals("none", replies().last().getJSONObject("response").getString("tool_choice"))
        assertTrue(replies().last().getJSONObject("response").getString("instructions").contains("one"))
        assertTrue(replies().last().getJSONObject("response").getString("instructions").contains("two"))
        assertEquals(1, sent.spokenItems().count { it.toString().contains("Две встречи") })
        assertEquals(1, sent.spokenItems().count { it.toString().contains("Принято") })
        voiceReply(emit, "report", 1200)
        withTimeout(1700) { while (!call.audible) delay(20) }
        emit(event("input_audio_buffer.committed").put("item_id", "owner"))
        emit(event("response.created").put("response", JSONObject().put("id", "hello")))
        emit(event("response.done").put("response", JSONObject().put("id", "hello")))
        call.report("two", finished)
        delay(180)
        assertTrue(call.audible)
        assertEquals(2, replies().size)
        call.word(emit, "next")
        assertTrue(call.audible)
        assertTrue(call.audio.playing)
        emit(event("input_audio_buffer.speech_stopped").put("item_id", "next"))
        emit(event("input_audio_buffer.committed").put("item_id", "next"))
        emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "next")
            .put("transcript", "Next question"))
        assertEquals(2, replies().size)
        withTimeout(3500) { while (replies().size < 3) delay(25) }
        assertFalse(call.audio.playing)
        assertFalse(sent.any { it.optString("type") in setOf("response.cancel", "conversation.item.truncate") })
        voiceReply(emit, "owner-reply", 220)
        delay(980)
        assertEquals(3, replies().size)
        assertFalse(replies().last().has("response"))
        assertFalse(sent.spokenItems().any { it.toString().contains("report was interrupted") })
        call.report("three", CallOutcome(CallState.Partial, "Обновлены две записи"))
        withTimeout(2000) { while (replies().size < 4) delay(30) }
        voiceReply(emit, "last", 580)
        withTimeout(1650) { while (!call.audible) delay(20) }
        call.report("four", CallOutcome(CallState.Failed, "Не нашёл событие"))
        delay(400)
        assertEquals(4, replies().size)
        withTimeout(2000) { while (replies().size < 5) delay(40) }
        voiceReply(emit, "next-report", 240)
        delay(970)
        assertEquals(5, replies().size)
        assertEquals(1, sent.spokenItems().count { it.toString().contains("Не нашёл событие") })
        assertFalse(call.closed)
    }

    @Test fun unheardResultHasOneRetryAfterAnInterruptionAndNeverLoops() = replayCall { call, emit, sent ->
        fun count() = sent.count { it.optString("type") == "response.create" }
        call.report("first", CallOutcome(CallState.Finished, "Ничего не изменилось"))
        withTimeout(2000) { while (count() == 0) delay(30) }
        call.routeLost()
        call.word(emit, "mic")
        emit(event("input_audio_buffer.speech_stopped").put("item_id", "mic"))
        emit(event("input_audio_buffer.committed").put("item_id", "mic"))
        voiceReply(emit, "late", 400)
        assertEquals(1, sent.count { it.optString("type") == "response.cancel" })
        assertEquals(2, count())
        voiceReply(emit, "answer", 260)
        withTimeout(2500) { while (count() < 3) delay(30) }
        val retry = sent.last { it.optString("type") == "response.create" }.getJSONObject("response")
        val instructions = retry.getString("instructions")
        assertTrue(instructions.contains("first"))
        assertFalse(instructions.contains("Ничего не изменилось"))
        assertEquals("none", retry.getString("tool_choice"))
        voiceReply(emit, "silent", 0)
        delay(870)
        assertEquals(3, count())
        assertEquals(1, sent.spokenItems().count { it.toString().contains("Ничего не изменилось") })
        assertFalse(sent.any { it.optString("type") == "conversation.item.truncate" })
        call.report("second", CallOutcome(CallState.Partial, "Первая часть"))
        call.stop()
        emit(event("input_audio_buffer.committed"))
        delay(540)
        assertEquals(3, count())
    }

    @Test fun muteAndChangingRoutePreserveOnlyUnheardResults() = replayCall { call, emit, sent ->
        fun count() = sent.count { it.optString("type") == "response.create" }
        call.word(emit, "muted")
        call.report("first", CallOutcome(CallState.Finished, "Есть данные"))
        call.mute()
        withTimeout(2200) { while (count() == 0) delay(30) }
        val response = JSONObject().put("id", "route")
        emit(event("response.created").put("response", response))
        call.routeLost()
        call.routeLost()
        emit(event("response.done").put("response", response.put("status", "cancelled")))
        call.mute()
        emit(event("input_audio_buffer.committed").put("item_id", "muted"))
        assertEquals(1, sent.count { it.optString("type") == "response.cancel" })
        withTimeout(2200) { while (count() < 2) delay(30) }
        voiceReply(emit, "retry", 720)
        withTimeout(1500) { while (!call.audible) delay(20) }
        call.routeLost()
        delay(780)
        assertEquals(2, count())
        assertFalse(call.closed)
    }

    @Test fun reportsStayQueuedDuringAnUnansweredQuestion() = replayCall { call, emit, sent ->
        fun count() = sent.count { it.optString("type") == "response.create" }
        fun liveEvents(): List<JSONObject> {
            val calls = CallDiagnostics.snapshot(File(app.cacheDir, "live-diagnostics"), call.diagnostics)
                .optJSONArray("calls") ?: return emptyList()
            for (i in 0 until calls.length()) {
                val entry = calls.optJSONObject(i) ?: continue
                if (!entry.optBoolean("active")) continue
                val list = entry.optJSONArray("events") ?: return emptyList()
                return List(list.length()) { list.getJSONObject(it) }
            }
            return emptyList()
        }
        suspend fun awaitDrained(replyNumber: Int, requireQuestionPlayed: Boolean, settleMs: Long) {
            var drainedAt = -1L
            withTimeout(5000) {
                while (true) {
                    val events = liveEvents()
                    val questionOk = !requireQuestionPlayed ||
                        events.any { it.optString("event") == "question-played" && it.optInt("reply", 0) == replyNumber }
                    val drained = events.lastOrNull { it.optString("event") == "drained" && it.optInt("reply", 0) == replyNumber }
                    if (questionOk && drained != null && !call.audio.playing && !call.turns.responding) {
                        drainedAt = call.started + drained.getLong("ms")
                        break
                    }
                    delay(30)
                }
            }
            val remaining = settleMs - (SystemClock.elapsedRealtime() - drainedAt)
            if (remaining > 0) delay(remaining)
        }
        call.report("other", CallOutcome(CallState.Finished, "Четыре записи"))
        val prompt = SpokenQuestion("task", CallQuestion("wire", "Куда?", listOf("Омск", "Тула")))
        call.ask(prompt)
        withTimeout(2200) { while (count() == 0) delay(30) }
        assertTrue(sent.spokenItems().any { it.toString().contains(prompt.token) })
        assertFalse(sent.spokenItems().any { it.toString().contains("Четыре записи") })
        val questionReply = liveEvents().lastOrNull { it.optString("event") == "create" }?.optInt("reply", 0) ?: 0
        assertTrue(questionReply > 0)
        voiceReply(emit, "question", 350)
        awaitDrained(questionReply, requireQuestionPlayed = true, settleMs = 520L)
        assertEquals(1, count())
        call.word(emit, "another-topic", commit = true)
        withTimeout(2200) { while (count() < 2) delay(30) }
        val topicReply = liveEvents().lastOrNull { it.optString("event") == "create" }?.optInt("reply", 0) ?: 0
        assertTrue(topicReply > questionReply)
        voiceReply(emit, "another-topic", 180)
        awaitDrained(topicReply, requireQuestionPlayed = false, settleMs = 400L)
        assertSame(prompt, call.pending)
        assertEquals(2, count())
        assertEquals(1, sent.spokenItems().count { it.toString().contains(prompt.token) })
        assertFalse(sent.spokenItems().any { it.toString().contains("Четыре записи") })
    }

    private fun voiceReply(emit: (JSONObject) -> Unit, id: String, ms: Int, transcript: String? = null) {
        val itemId = "item-$id"
        val response = JSONObject().put("id", id).put("status", "completed")
        emit(event("response.created").put("response", response))
        if (ms > 0) {
            val pcm = ByteArray(48 * ms) { if (it / 48 % 2 == 0) 38 else -38 }
            emit(event("response.output_audio.delta").put("response_id", id).put("item_id", itemId)
                .put("delta", java.util.Base64.getEncoder().encodeToString(pcm)))
            emit(event("response.output_audio.done").put("response_id", id).put("item_id", itemId))
        }
        if (transcript != null) {
            emit(event("response.output_audio_transcript.done").put("response_id", id).put("item_id", itemId)
                .put("transcript", transcript))
        }
        if (ms > 0 || transcript != null) {
            val message = JSONObject().put("type", "message").put("id", itemId).put("phase", "final_answer")
            response.put("output", org.json.JSONArray().put(message))
        }
        emit(event("response.done").put("response", response))
    }

    @Test fun readyFactAnswersOwnerTurnWithoutDuplicateAndReverseOrderTasksStayIndependent() = replayCall { call, emit, sent ->
        fun replies() = sent.filter { it.optString("type") == "response.create" }
        call.word(emit, "ask")
        call.report("fast", CallOutcome(CallState.Finished, "Две встречи."))
        emit(event("input_audio_buffer.speech_stopped").put("item_id", "ask"))
        emit(event("input_audio_buffer.committed").put("item_id", "ask"))
        withTimeout(3000) { while (replies().isEmpty()) delay(20) }
        assertFalse(replies().single().has("response"))
        assertEquals(1, sent.spokenItems().count {
            val body = it.optJSONObject("item")?.optJSONArray("content")?.optJSONObject(0)?.optString("text").orEmpty()
            "Две встречи." in body && "\"remaining\":false" in body
        })
        call.report("slow", CallOutcome(CallState.Finished, "Писем нет."))
        voiceReply(emit, "owner-ans", 260, "Две встречи.")
        withTimeout(3000) { while (call.audio.playing) delay(20) }
        withTimeout(3000) { while (replies().size < 2) delay(20) }
        val secondInstructions = replies().last().getJSONObject("response").getString("instructions")
        assertTrue(secondInstructions.contains("slow"))
        assertFalse(secondInstructions.contains("fast"))
        voiceReply(emit, "slow-ans", 260, "Писем нет.")
        withTimeout(3000) { while (call.audio.playing) delay(20) }
        delay(600)
        assertEquals(2, replies().size)
        assertFalse(call.closed)
    }

    @Test fun protocolRejectsCreateFailedResponseAndRecoversTruncateViaDelete() {
        var rejectNextSend = true
        replayCall(autoAckTruncate = false, sendResponseHook = {
            if (rejectNextSend) {
                rejectNextSend = false
                false
            } else {
                true
            }
        }) { call, emit, sent ->
            fun creates() = sent.filter { it.optString("type") == "response.create" }
            call.word(emit, "first", true)
            withTimeout(3000) { while (creates().isEmpty()) delay(20) }
            assertFalse(call.closed)

            call.word(emit, "second", true)
            withTimeout(3000) { while (creates().size < 2) delay(20) }
            val rejectedId = creates().last().getString("event_id")
            emit(event("error").put("error", JSONObject().put("event_id", rejectedId).put("code", "invalid_request")))
            delay(150)
            assertFalse(call.closed)

            call.word(emit, "third", true)
            withTimeout(3000) { while (creates().size < 3) delay(20) }
            val failed = JSONObject().put("id", "fail-r").put("status", "failed").put("output", org.json.JSONArray().put(
                event("function_call").put("call_id", "never-run").put("name", "delegate_task")
                    .put("arguments", """{"task":"Should not start"}""").put("status", "completed"),
            ))
            emit(event("response.created").put("response", JSONObject().put("id", "fail-r")))
            emit(event("response.done").put("response", failed))
            delay(150)
            assertFalse(call.closed)
            assertFalse(call.working)
            assertFalse(sent.spokenItems().any { it.optJSONObject("item")?.optString("call_id") == "never-run" })

            call.word(emit, "fourth", true)
            withTimeout(3000) { while (creates().size < 4) delay(20) }
            val activeCreateId = creates().last().getString("event_id")
            val activeResp = JSONObject().put("id", "active-r")
            emit(event("response.created").put("response", activeResp))
            emit(event("error").put("error", JSONObject().put("event_id", rejectedId).put("code", "server_error")))
            emit(event("error").put("error", JSONObject().put("event_id", activeCreateId).put("code", "server_error")))
            assertFalse(call.closed)
            emit(event("response.output_audio.delta").put("response_id", "active-r").put("item_id", "cut-item")
                .put("delta", java.util.Base64.getEncoder().encodeToString(ByteArray(192000) { 40 })))
            withTimeout(2000) { while (!call.audible) delay(20) }
            call.routeLost()
            val trunc = withTimeout(2000) {
                while (sent.none { it.optString("type") == "conversation.item.truncate" }) delay(20)
                sent.single { it.optString("type") == "conversation.item.truncate" }
            }
            emit(event("response.done").put("response", activeResp.put("status", "cancelled")))
            call.word(emit, "fifth", true)
            emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "fifth").put("transcript", "Дальше"))
            delay(250)
            assertEquals(4, creates().size)
            emit(event("error").put("error", JSONObject().put("event_id", trunc.getString("event_id")).put("code", "invalid_truncate")))
            val del = withTimeout(2000) {
                while (sent.none { it.optString("type") == "conversation.item.delete" && it.optString("item_id") == "cut-item" }) delay(20)
                sent.single { it.optString("type") == "conversation.item.delete" && it.optString("item_id") == "cut-item" }
            }
            assertEquals("cut-item", del.getString("item_id"))
            delay(200)
            assertEquals(4, creates().size)
            emit(event("conversation.item.deleted").put("item_id", "cut-item"))
            withTimeout(3000) { while (creates().size < 5) delay(20) }
            assertFalse(call.closed)

            emit(event("error").put("error", JSONObject().put("code", "invalid_api_key")))
            withTimeout(2000) { while (!call.closed) delay(20) }
            assertTrue(call.closed)
        }
    }

    @Test fun duplicateCreateWhileLoadingRunsOnceAndRevisionDeletesOldSnapshot() {
        var config: CallAgentConfig? = null
        val prompts = mutableListOf<String>()
        val started = mutableListOf<String>()
        lateinit var finish: (List<LinkEvent>) -> Unit
        val host = object : CallHost {
            override val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { spec, _, emit ->
                started += spec.bin
                config = spec.call
                finish = emit
                emit(listOf(LinkEvent.Ready))
                object : AgentSessionHandle {
                    override fun sendPrompt(text: String) { prompts += text }
                    override fun sendCancel() = Unit
                    override fun close() = Unit
                    override fun sendQuestionAnswer(id: String, answer: String?) = fail()
                    override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                }
            })
            private val loading = androidx.compose.runtime.mutableStateOf(false)
            override var loaded: Boolean
                get() = loading.value
                set(value) { loading.value = value }
            override var connected = false
            override fun sync() = Unit
            override fun unavailable(bin: String?) = if (!connected) "linux_not_installed" else null
            override suspend fun prepare(bin: String) = connected
        }
        replayCall(host = host) { call, emit, sent ->
            call.word(emit, "dup-turn", true)
            withTimeout(3000) { while (sent.none { it.optString("type") == "response.create" }) delay(20) }
            val args = """{"operation":"create","task":"Проверь встречу во вторник"}"""
            emit(event("response.created").put("response", JSONObject().put("id", "r1")))
            emit(completedToolDone("r1", functionCallItem("c1", "delegate_task", args), functionCallItem("c2", "delegate_task", args)))
            delay(100)
            host.connected = true
            host.loaded = true
            fun outputs(cid: String) = sent.spokenItems().map { it.getJSONObject("item") }.filter { it.optString("call_id") == cid }
            withTimeout(4000) { while (outputs("c1").isEmpty() || outputs("c2").isEmpty()) delay(20) }
            assertEquals(1, outputs("c1").size)
            assertEquals(1, outputs("c2").size)
            val taskId = JSONObject(outputs("c1").single().getString("output")).getString("task_id")
            val tasks = app.runtime.assistantTasks
            try {
                withTimeout(4000) { while (prompts.isEmpty()) delay(20) }
                assertEquals(1, prompts.size)
                assertEquals(1, started.size)
                val key = requireNotNull(config?.delivery?.invoke()?.key)
                val dir = app.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("petr-agent-") }
                    .map { File(it, "phone") }.single { it.isDirectory }
                withContext(Dispatchers.IO) {
                    File(dir, "rev0.req").writeText(listOf("call-text", key, "0", "more", "Встреча во вторник.", "").joinToString("\u0000"))
                }
                withTimeout(4000) { while (sent.spokenItems().none { "Встреча во вторник." in it.toString() }) delay(20) }
                val oldItemId = sent.spokenItems().first { "Встреча во вторник." in it.toString() }.getJSONObject("item").getString("id")
                val createsBeforeRev = sent.count { it.optString("type") == "response.create" }
                emit(event("response.created").put("response", JSONObject().put("id", "r-fact")))
                emit(event("response.done").put("response", JSONObject().put("id", "r-fact").put("status", "cancelled")))
                call.word(emit, "fix-turn", true)
                withTimeout(4000) { while (sent.count { it.optString("type") == "response.create" } <= createsBeforeRev) delay(20) }
                val updArgs = JSONObject().put("operation", "update").put("task_id", taskId).put("task", "Проверь встречу в среду").toString()
                emitCompletedToolCall(emit, "r2", "u1", "delegate_task", updArgs, streamArgsCount = 0)
                withTimeout(4000) { while (sent.none { it.optString("type") == "conversation.item.delete" && it.optString("item_id") == oldItemId }) delay(20) }
                finish(listOf(LinkEvent.Text("""{"status":"done","summary":"Встреча во вторник."}"""), LinkEvent.Done()))
                withTimeout(4000) { while (prompts.size < 2) delay(20) }
                assertEquals("Проверь встречу в среду", prompts[1])
                finish(listOf(LinkEvent.Text("""{"status":"done","summary":"Встреча в среду."}"""), LinkEvent.Done()))
                withTimeout(4000) { while (tasks.uiState.runs.single { it.taskId == taskId }.isActive) delay(20) }
            } finally {
                tasks.deleteTask(taskId, forgetSuppression = true)
            }
        }
    }

    @Test fun shortStopAfterArgumentsBeforeDoneNeverStartsTheStaleAction() {
        val prompts = mutableListOf<String>()
        val host = object : CallHost {
            override val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { _, _, emit ->
                emit(listOf(LinkEvent.Ready))
                object : AgentSessionHandle {
                    override fun sendPrompt(text: String) { prompts += text }
                    override fun sendCancel() = Unit
                    override fun close() = Unit
                    override fun sendQuestionAnswer(id: String, answer: String?) = fail()
                    override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                }
            })
            override val loaded = true
            override val connected = true
            override fun sync() = Unit
            override fun unavailable(bin: String?): String? = null
            override suspend fun prepare(bin: String) = true
        }
        replayCall(host = host) { call, emit, sent ->
            fun creates() = sent.count { it.optString("type") == "response.create" }
            val args = """{"operation":"create","task":"Check open items"}"""
            call.word(emit, "first", true)
            withTimeout(3000) { while (creates() < 1) delay(20) }
            emit(event("response.created").put("response", JSONObject().put("id", "stale-work")))
            emit(event("response.function_call_arguments.done").put("response_id", "stale-work")
                .put("call_id", "stale-call").put("name", "delegate_task").put("arguments", args))
            call.word(emit, "stop", true)
            emit(event("conversation.item.input_audio_transcription.completed").put("item_id", "stop").put("transcript", "Стоп"))
            assertEquals(1, sent.count { it.optString("type") == "response.cancel" && it.optString("response_id") == "stale-work" })
            emit(completedToolDone("stale-work", functionCallItem("stale-call", "delegate_task", args)))
            withTimeout(3000) { while (creates() < 2) delay(20) }
            delay(150)
            assertTrue(prompts.isEmpty())
            assertFalse(call.working)
            assertFalse(sent.spokenItems().any { it.optJSONObject("item")?.optString("call_id") == "stale-call" })

            emit(event("response.created").put("response", JSONObject().put("id", "missing-status")))
            emit(event("response.function_call_arguments.done").put("response_id", "missing-status")
                .put("call_id", "unverified-call").put("name", "delegate_task").put("arguments", args))
            emit(event("response.done").put("response", JSONObject().put("id", "missing-status")))
            delay(150)
            assertTrue(prompts.isEmpty())
            assertFalse(call.working)
            assertFalse(sent.spokenItems().any { it.optJSONObject("item")?.optString("call_id") == "unverified-call" })
            assertFalse(call.closed)
        }
    }

    @Test fun silentAudioNeverConfirmsPlaybackEvenWithExactTranscript() {
        val host = object : CallHost {
            override val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { _, _, _ -> error("unexpected") })
            override val loaded = true
            override val connected = true
            override fun sync() = Unit
            override fun unavailable(bin: String?): String? = null
            override suspend fun prepare(bin: String) = true
        }
        replayCall(host = host) { call, emit, sent ->
            fun creates() = sent.filter { it.optString("type") == "response.create" }
            val zeros = java.util.Base64.getEncoder().encodeToString(ByteArray(48 * 260))
            val audible = java.util.Base64.getEncoder().encodeToString(ByteArray(48 * 260) { if (it / 48 % 2 == 0) 38 else -38 })
            call.report("silent-fact", CallOutcome(CallState.Finished, "Две встречи."))
            withTimeout(3000) { while (creates().isEmpty()) delay(20) }

            emit(event("response.created").put("response", JSONObject().put("id", "zero-pcm")))
            emit(event("response.output_audio.delta").put("response_id", "zero-pcm").put("item_id", "zero-item").put("delta", zeros))
            emit(event("response.output_audio.done").put("response_id", "zero-pcm").put("item_id", "zero-item"))
            emit(event("response.output_audio_transcript.done").put("response_id", "zero-pcm").put("item_id", "zero-item")
                .put("transcript", "Две встречи."))
            emit(event("response.done").put("response", JSONObject().put("id", "zero-pcm").put("status", "completed")
                .put("output", org.json.JSONArray().put(
                    JSONObject().put("type", "message").put("id", "zero-item").put("status", "completed").put("phase", "final_answer"),
                ))))

            withTimeout(4000) { while (creates().size < 2) delay(20) }
            assertTrue(creates().last().getJSONObject("response").getString("instructions").contains("silent-fact"))

            emit(event("response.created").put("response", JSONObject().put("id", "audible-preamble")))
            emit(event("response.output_audio.delta").put("response_id", "audible-preamble").put("item_id", "pre-item").put("delta", audible))
            emit(event("response.output_audio.done").put("response_id", "audible-preamble").put("item_id", "pre-item"))
            emit(event("response.output_audio_transcript.done").put("response_id", "audible-preamble").put("item_id", "pre-item")
                .put("transcript", "Смотрю."))
            emit(event("response.output_audio.delta").put("response_id", "audible-preamble").put("item_id", "silent-ans").put("delta", zeros))
            emit(event("response.output_audio.done").put("response_id", "audible-preamble").put("item_id", "silent-ans"))
            emit(event("response.output_audio_transcript.done").put("response_id", "audible-preamble").put("item_id", "silent-ans")
                .put("transcript", "Две встречи."))
            emit(event("response.done").put("response", JSONObject().put("id", "audible-preamble").put("status", "completed")
                .put("output", org.json.JSONArray()
                    .put(JSONObject().put("type", "message").put("id", "pre-item").put("status", "completed").put("phase", "commentary"))
                    .put(JSONObject().put("type", "message").put("id", "silent-ans").put("status", "completed").put("phase", "final_answer")))))

            withTimeout(4000) { while (call.audio.playing || call.turns.responding) delay(20) }
            delay(500)
            assertEquals(2, creates().size)
            assertFalse(call.closed)
            call.stop()
            val receipt = requireNotNull(host.hub.activeTab?.transcript?.lastOrNull()?.call)
            assertEquals(CallPlayback.Silent, receipt.tasks.single { it.id == "silent-fact" }.playback)
        }
    }

    @Test fun lateFinalTranscriptDuringPlaybackAdvancesReading() = replayCall { call, emit, sent ->
        val body = (1..18).joinToString(" ") { "Глава $it. Тёплый ветер." }
        val text = requireNotNull(CallText.create(body))
        fun chunks() = sent.filter { it.optJSONObject("response")?.optString("conversation") == "none" }
        call.report("story", CallOutcome(CallState.Finished, content = text))
        withTimeout(4000) { while (chunks().isEmpty()) delay(20) }
        val firstWords = chunks()[0].getJSONObject("response").getJSONArray("input")
            .getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text")
        assertTrue(firstWords.length < body.length)

        val pcm = java.util.Base64.getEncoder().encodeToString(ByteArray(48 * 1500) { if (it / 48 % 2 == 0) 38 else -38 })
        emit(event("response.created").put("response", JSONObject().put("id", "late-0")))
        emit(event("response.output_audio.delta").put("response_id", "late-0").put("item_id", "item-late-0").put("delta", pcm))
        emit(event("response.output_audio.done").put("response_id", "late-0").put("item_id", "item-late-0"))
        emit(event("response.done").put("response", JSONObject().put("id", "late-0").put("status", "completed")
            .put("output", org.json.JSONArray().put(
                JSONObject().put("type", "message").put("id", "item-late-0").put("status", "completed").put("phase", "final_answer"),
            ))))
        assertFalse(call.turns.responding)
        assertTrue(call.audio.playing)
        emit(event("response.output_audio_transcript.done").put("response_id", "other-response")
            .put("item_id", "item-late-0").put("transcript", "Неподходящий текст."))
        emit(event("response.output_audio_transcript.done").put("response_id", "late-0")
            .put("item_id", "item-late-0").put("transcript", firstWords))

        withTimeout(5000) { while (chunks().size < 2) delay(20) }
        val secondWords = chunks()[1].getJSONObject("response").getJSONArray("input")
            .getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text")
        assertEquals(body, firstWords + secondWords)
        voiceReply(emit, "late-1", 260, secondWords)
        withTimeout(4000) { while (call.audio.playing || call.turns.responding) delay(20) }
        delay(450)
        assertEquals(2, chunks().size)
        assertFalse(call.closed)
    }

    @Test fun pastCallsAndSkillSelectionStayBoundToTheSourceTab() {
        val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/root"), AgentTabSpec("codex", "Codex", "rpc", "/root")),
            launcher = { _, _, _ -> error("interactive") })
        val tab = requireNotNull(hub.activeTab)
        tab.chat.recordCall("one", "Встреча в Перми", false)
        tab.chat.onUserPrompt("Выбрали поезд 57")
        repeat(13) { tab.chat.onUserPrompt("Ещё одна мысль $it") }
        val origin = CallOrigin(tab)
        val receipt = CallReceipt(hub, origin, "two", "unknown")
        hub.selectTab("codex")
        hub.appendUser("codex", "Другой разговор")
        val snapshot = callDeckContext(tab)
        assertTrue("Перми" in snapshot && "Другой разговор" !in snapshot)
        val older = parseCallAction("a", "memory_read", JSONObject().put("scope", "deck").put("query", "поезд"))
        assertTrue("поезд 57" in readCallDeck(tab, requireNotNull(older)))
        val fact = LiveProfile().editFact("save", "Люблю чай", null)
        assertEquals("Люблю кофе", fact.editFact("replace", "Люблю кофе", "Люблю чай").facts)
        val dir = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "skill").toFile()
        try {
            for ((bin, root) in listOf("agy" to ".gemini", "codex" to ".codex")) {
                val skill = File(dir, "$root/skills/morning/SKILL.md")
                skill.parentFile.mkdirs()
                skill.writeText("Morning report for $bin")
                assertTrue(CallAgentConfig.selectedSkill(dir, bin, "Запомни, что я люблю чай").isEmpty())
                assertEquals(skill.readText(), CallAgentConfig.selectedSkill(dir, bin, "Обнови навык morning"))
            }
        } finally {
            dir.deleteRecursively()
        }
        val before = tab.chat.state.messages.size
        receipt.end("00:19", "Смотрю билеты", true)
        receipt.complete("Нашёл поезд")
        receipt.complete("Лишний итог")
        assertEquals(before + 1, tab.chat.state.messages.size)
        assertEquals("00:19\nНашёл поезд", tab.transcript.last().text)
        assertEquals("Другой разговор", hub.activeTab!!.transcript.single().text)
        tab.chat.reset()
        assertFalse(origin.current(hub))
    }

    private class TestLink : AgentSessionHandle {
        val prompts = mutableListOf<String>()
        val replies = mutableListOf<String>()
        override fun sendPrompt(text: String) { prompts += text }
        override fun sendCallReply(answer: String) { replies += answer }
        override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
        override fun sendQuestionAnswer(id: String, answer: String?) = Unit
        override fun sendCancel() = Unit
        override fun close() = Unit
    }

    @Test fun revisedGoalAndSpokenAnswerShareOneSessionWithoutResubmission() {
        val link = TestLink()
        val channel = CallChannel {}
        channel.connect(link)
        channel.receive(listOf(LinkEvent.Ready))
        val questions = mutableListOf<CallQuestion>()
        val results = mutableListOf<CallOutcome>()
        val first = "Прочитай задачи на завтра в Фокусе, ничего не меняй"
        val revised = "Прочитай задачи на сегодня в Фокусе, ничего не меняй"
        val task = CallWork(task = first, valid = { true }, question = questions::add, complete = results::add)
        channel.assign(task)
        assertEquals("queued_for_next_step", task.control("update", revised))
        fun answer(status: String, text: String) = channel.receive(listOf(
            LinkEvent.Text(JSONObject().put("status", status).put("summary", text).toString()), LinkEvent.Done()))
        answer("done", "На завтра 2 дела.")
        assertEquals(listOf(first, revised), link.prompts)
        answer("question", "Учитывать завершённые дела?")
        val question = questions.single()
        task.answer(question, "Только открытые")
        task.answer(question, "Повтор")
        assertEquals(listOf("Только открытые"), link.replies)
        answer("done", "На сегодня 3 открытых дела.")
        assertEquals("На сегодня 3 открытых дела.", results.single().finding)
        val next = CallWork(task = "Проверь результат заявки", valid = { true }, question = questions::add, complete = results::add)
        channel.assign(next)
        assertTrue(next.beginOperation("phone_submit"))
        assertEquals("busy", next.control("update", "Новая цель"))
        next.endOperation()
        answer("unconfirmed", "Пока нет подтверждения.")
        answer("done", "Старая реплика.")
        assertEquals(CallState.Unconfirmed, results.last().state)
        assertEquals(2, results.size)
        assertEquals(3, link.prompts.size)
        channel.close()
    }

    @Test fun stoppingOneTaskDoesNotCancelAnotherOrReopenTheCall() {
        val late = mutableListOf<CallOutcome>()
        val now = mutableListOf<CallOutcome>()
        fun job(goal: String) = CallWork(task = goal, valid = { true }, question = { fail() }, complete = now::add).also {
            it.attach(TestLink())
            it.receive(listOf(LinkEvent.Ready))
        }
        val first = job("Сверь прогноз")
        val second = job("Проверь задачи")
        assertEquals("paused_at_tool_boundary", first.control("pause"))
        assertFalse(first.beginOperation("phone_read"))
        assertEquals("resumed", first.control("resume"))
        assertEquals("cancelled", first.control("cancel"))
        assertTrue(second.detach(late::add))
        val result = listOf(LinkEvent.Text("""{"status":"done","summary":"Осталось 2 дела."}"""), LinkEvent.Done())
        first.receive(result)
        second.receive(result)
        second.receive(result)
        assertEquals(CallState.Cancelled, first.outcome.state)
        assertEquals("Осталось 2 дела.", late.single().finding)
        assertTrue(now.none { it.state == CallState.Finished })
        val offline = job("Разобрать список")
        offline.receive(listOf(LinkEvent.Failed("linux_stopped")))
        offline.receive(result)
        assertEquals(CallState.Unconfirmed, offline.outcome.state)
        assertNull(offline.outcome.finding)
    }

    @Test fun liveAssistantSessions() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("petrVis") == "true")
        val store = app.runtime.liveStore
        val before = store.read()
        check(before.key.isEmpty() && before.facts.isEmpty())
        val activity = runner.startActivitySync(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            provisionEmulator()
            val service = withTimeout(12000) {
                while (OmalauncherVoiceInteractionService.current() == null) delay(100)
                OmalauncherVoiceInteractionService.current()!!
            }
            suspend fun launch() = withContext(Dispatchers.Main) {
                check(service.showCall())
                withTimeout(17000) { while (service.callSession?.call?.ready != true) delay(100) }
            }
            check(app.runtime.deviceControl.available)
            check(File(app.cacheDir, "petr-memory.pcm").isFile)
            launch()
            virtualScreenDuringCall()
            runner.sendStatus(0, android.os.Bundle().apply { putString("virtual", "passed") })
            delay(3400)
            launch()
            memoryDirectlyFromDeck()
            runner.sendStatus(0, android.os.Bundle().apply { putString("memory", "passed") })
        } finally {
            runner.runOnMainSync {
                OmalauncherVoiceInteractionService.current()?.stopCall()
                activity.finish()
            }
            store.save(before)
            check(store.read() == before)
        }
    }

    @Test fun liveConversationKeepsIdentityImplicit() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("petrSpoken") == "true")
        val cycle = InstrumentationRegistry.getArguments().getString("petrCycle")?.toIntOrNull() ?: 0
        if (cycle == 6 || cycle == 7) {
            liveStreamedDelivery(cycle)
            return
        }
        val store = app.runtime.liveStore
        val previous = store.read()
        assumeTrue(previous.key.isEmpty() && previous.facts.isEmpty())
        val pipe = File(app.cacheDir, "petr-live-input")
        check(OsConstants.S_ISFIFO(Os.lstat(pipe.path).st_mode))
        val secret = pipe.bufferedReader().use { it.readLine() }
        check(pipe.delete() && secret.startsWith("sk-"))
        val activity = runner.startActivitySync(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val engine = OpenAiVoice()
        val messages = java.util.concurrent.LinkedBlockingQueue<String>()
        val responseText = StringBuilder()
        val commits = java.util.concurrent.atomic.AtomicInteger()
        val ready = CountDownLatch(1)
        val audio = java.util.concurrent.atomic.AtomicInteger()
        val status = java.util.concurrent.atomic.AtomicReference("waiting")
        val tasks = app.runtime.assistantTasks
        val original = tasks.store.snapshot().followThrough
        val tools = java.util.concurrent.CopyOnWriteArrayList<String>()
        val tap = object : RealtimeVoiceEngine by engine {
            override fun connect(profile: LiveProfile, home: File, event: (JSONObject) -> Unit, failure: () -> Unit) {
                engine.connect(profile.copy(key = secret), home, { data ->
                    when (data.optString("type")) {
                        "session.updated" -> ready.countDown()
                        "response.output_audio.delta" -> audio.incrementAndGet()
                        "input_audio_buffer.committed" -> commits.incrementAndGet()
                        "response.output_audio_transcript.done" -> responseText.append(data.getString("transcript"))
                        "response.function_call_arguments.done" -> tools.add(data.getString("name"))
                        "response.done" -> {
                            val response = data.getJSONObject("response")
                            val output = response.getJSONArray("output")
                            val handoff = (0 until output.length()).any { output.getJSONObject(it).optString("type") == "function_call" }
                            if (!handoff && response.optString("status") == "completed" && responseText.isNotBlank()) messages.offer(responseText.toString())
                            responseText.clear()
                        }
                        "error" -> status.set(data.optJSONObject("error")?.optString("code")?.take(48))
                    }
                    event(data)
                }) { status.set("disconnected"); failure() }
            }
            override fun input(bytes: ByteArray) = Unit
        }
        val options = InstrumentationRegistry.getArguments()
        val custom = options.getString("petrCustom") == "true"
        val limit = options.getString("petrTurns")?.toIntOrNull()?.coerceIn(if (cycle == 0) 3 else 1, 20) ?: 20
        val introductions = mutableListOf<Int>()
        val technical = mutableListOf<Int>()
        val name = Regex("(?iu)гу[сш]ь?\\s+п[её]тр|меня зовут|\\bп[её]тр\\b|\\bкоржик\\b")
        val internals = Regex("(?iu)\\b(agy|codex|proot|mcp|agentdeck|linux|api|json|delegate_task|омалаунчер|агенту|харнесс)\\b")
        store.save(previous.copy(key = "instrumentation", shareDeck = cycle != 0))
        val call = PetrCall(app, app.runtime, tap) {}
        try {
            if (cycle != 0) {
                check(android.os.Build.MODEL.contains("sdk", ignoreCase = true))
                tasks.store.updateState { it.copy(followThrough = dev.omalauncher.assistant.FollowThrough()) }
                tasks.refreshState()
            }
            runner.runOnMainSync { call.start() }
            assertTrue(status.get(), ready.await(30, TimeUnit.SECONDS))
            if (custom) engine.send(liveConfiguration("", "14:20", displayName = "Коржик"))
            for (turn in 1..limit) {
                val input = File(app.cacheDir, "t$turn.pcm").readBytes()
                val pcm = input + ByteArray(240_000)
                val used = tools.size
                val before = audio.get()
                for (i in pcm.indices step 1920) {
                    if (i >= input.size && audio.get() > before) break
                    val samples = pcm.copyOfRange(i, minOf(i + 1920, pcm.size))
                    call.input.offer(samples)
                    engine.input(samples)
                    SystemClock.sleep(40)
                }
                val reply = messages.poll(18, TimeUnit.SECONDS).orEmpty()
                assertTrue("turn=$turn ${status.get()}", reply.isNotBlank() && audio.get() > before)
                assertEquals(turn, commits.get())
                if (name.containsMatchIn(reply)) introductions.add(turn)
                if (turn == 3 && custom) assertTrue(reply.contains("Коржик", ignoreCase = true))
                if (internals.containsMatchIn(reply)) technical.add(turn)
                runner.sendStatus(0, android.os.Bundle().apply {
                    putString("turn", "$turn tools=${tools.drop(used).joinToString()} speech=${audio.get() - before} identity=${turn in introductions} jargon=${turn in technical}")
                })
                val saved = tasks.store.snapshot().followThrough
                val rule = saved.rules["all"]
                when (cycle) {
                    1, 5 -> {
                        assertTrue("turn=$turn preferences missing", "manage_preferences" in tools.drop(used))
                        assertEquals((turn - 1).toLong(), saved.version)
                        assertEquals(turn != 2, rule?.enabled ?: true)
                    }
                    2 -> {
                        assertEquals(1L, saved.version)
                        assertEquals((1..5).toSet(), rule?.days)
                        assertEquals("09:00", rule?.start)
                        assertEquals("11:00", rule?.end)
                        assertFalse(rule?.suggest.isNullOrBlank())
                    }
                    3 -> {
                        assertEquals(0L, saved.version)
                        if (turn == 2) assertTrue(reply.contains("бирюз", true))
                        assertEquals(turn == 3, store.read().facts.isEmpty())
                    }
                    4 -> {
                        assertEquals(0L, saved.version)
                        assertTrue(tools.isEmpty())
                        assertTrue(listOf("180|сто восемьдесят", "160|сто шестьдесят", "80|восемьдесят")[turn - 1].toRegex(RegexOption.IGNORE_CASE).containsMatchIn(reply))
                    }
                }
                val deadline = SystemClock.elapsedRealtime() + 14_000
                SystemClock.sleep(350)
                while (call.audible && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(120)
                assertFalse(call.closed)
            }
            assertEquals(if (cycle == 0) listOf(3) else emptyList<Int>(), introductions)
            assertTrue(technical.toString(), technical.isEmpty())
        } finally {
            runner.runOnMainSync { call.stop(); activity.finish() }
            store.save(previous)
            if (cycle != 0) {
                tasks.store.updateState { it.copy(followThrough = original) }
                tasks.refreshState()
            }
        }
    }

    private fun liveStreamedDelivery(cycle: Int) {
        val store = app.runtime.liveStore
        val previous = store.read()
        assumeTrue(previous.key.isEmpty() && previous.facts.isEmpty())
        check(android.os.Build.MODEL.contains("sdk", ignoreCase = true))
        val pipe = File(app.cacheDir, "petr-live-input")
        check(OsConstants.S_ISFIFO(Os.lstat(pipe.path).st_mode))
        val secret = pipe.bufferedReader().use { it.readLine() }
        check(pipe.delete() && secret.startsWith("sk-"))
        val inputFile = File(app.cacheDir, "t1.pcm")
        check(inputFile.isFile)
        val input = inputFile.readBytes()
        val activity = runner.startActivitySync(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val engine = OpenAiVoice()
        val tasks = app.runtime.assistantTasks
        val beforeTaskIds = tasks.uiState.runs.mapTo(mutableSetOf()) { it.taskId }
        val existingAgentDirs = app.cacheDir.listFiles().orEmpty()
            .filter { it.name.startsWith("petr-agent-") }.mapTo(mutableSetOf()) { it.name }
        val ready = CountDownLatch(1)
        val commits = java.util.concurrent.atomic.AtomicInteger()
        val status = java.util.concurrent.atomic.AtomicReference("ok")
        val argsReadyAt = java.util.concurrent.atomic.AtomicLong(0L)
        val toolDoneAt = java.util.concurrent.atomic.AtomicLong(0L)
        val promptArrivedAt = java.util.concurrent.atomic.AtomicLong(0L)
        val firstPartSentAt = java.util.concurrent.atomic.AtomicLong(0L)
        val resultCreateAt = java.util.concurrent.atomic.AtomicLong(0L)
        val firstResultPacketAt = java.util.concurrent.atomic.AtomicLong(0L)
        val firstResultAudibleAt = java.util.concurrent.atomic.AtomicLong(0L)
        val firstFactAt = java.util.concurrent.atomic.AtomicLong(0L)
        val correctAnswerAt = java.util.concurrent.atomic.AtomicLong(0L)
        val doneEmittedAt = java.util.concurrent.atomic.AtomicLong(0L)
        val delegateCallCount = java.util.concurrent.atomic.AtomicInteger()
        val resultCreates = java.util.concurrent.atomic.AtomicInteger()
        val readingCreates = java.util.concurrent.atomic.AtomicInteger()
        val resultCreatesAfterDone = java.util.concurrent.atomic.AtomicInteger()
        val waitingResultCreate = java.util.concurrent.atomic.AtomicBoolean(false)
        val resultResponseIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val finishedResultIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val completedResultIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val incompleteResultIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val audioByResponse = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        val transcriptByItem = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentSkipListMap<Int, String>>()
        val heardReplies = java.util.concurrent.CopyOnWriteArrayList<String>()
        val promptArrived = CountDownLatch(1)
        val promptCount = java.util.concurrent.atomic.AtomicInteger()
        val started = java.util.concurrent.atomic.AtomicInteger()
        val configRef = java.util.concurrent.atomic.AtomicReference<CallAgentConfig?>(null)
        val workerFinish = java.util.concurrent.atomic.AtomicReference<((List<LinkEvent>) -> Unit)?>(null)
        fun extractItemText(item: JSONObject): String {
            val itemId = item.optString("id")
            val byIndex = if (itemId.isNotEmpty()) transcriptByItem[itemId] else null
            val content = item.optJSONArray("content")
            if (content != null && content.length() > 0) {
                val parts = mutableListOf<String>()
                for (j in 0 until content.length()) {
                    val part = content.optJSONObject(j) ?: continue
                    val type = part.optString("type")
                    if (type != "output_audio" && type != "audio") continue
                    val fromDone = byIndex?.get(j)?.takeIf { it.isNotBlank() }
                    val value = fromDone ?: if (part.isNull("transcript")) "" else part.optString("transcript")
                    if (value.isNotBlank()) parts += value
                }
                if (parts.isNotEmpty()) return parts.joinToString(" ")
            }
            if (byIndex != null && byIndex.isNotEmpty()) {
                return byIndex.values.filter { it.isNotBlank() }.joinToString(" ")
            }
            return ""
        }
        val tap = object : RealtimeVoiceEngine by engine {
            override fun connect(profile: LiveProfile, home: File, event: (JSONObject) -> Unit, failure: () -> Unit) {
                engine.connect(profile.copy(key = secret), home, { data ->
                    when (data.optString("type")) {
                        "session.updated" -> ready.countDown()
                        "input_audio_buffer.committed" -> commits.incrementAndGet()
                        "response.function_call_arguments.done" -> {
                            if (data.optString("name") == "delegate_task") {
                                delegateCallCount.incrementAndGet()
                                argsReadyAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                            }
                        }
                        "response.created" -> {
                            val id = data.optJSONObject("response")?.optString("id").orEmpty()
                            if (id.isNotEmpty() && (waitingResultCreate.compareAndSet(true, false) || firstPartSentAt.get() > 0L)) {
                                resultResponseIds.add(id)
                            }
                        }
                        "response.output_audio.delta" -> {
                            val rid = data.optString("response_id")
                            if (rid.isNotEmpty()) {
                                audioByResponse.computeIfAbsent(rid) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
                            }
                            if (rid in resultResponseIds) {
                                firstResultPacketAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                            }
                        }
                        "response.output_audio_transcript.done" -> {
                            val itemId = data.optString("item_id")
                            val text = data.optString("transcript")
                            val contentIndex = data.optInt("content_index", 0)
                            if (itemId.isNotEmpty() && text.isNotBlank()) {
                                transcriptByItem.computeIfAbsent(itemId) { java.util.concurrent.ConcurrentSkipListMap() }[contentIndex] = text
                            }
                        }
                        "response.done" -> {
                            val response = data.optJSONObject("response")
                            val rid = response?.optString("id").orEmpty()
                            val output = response?.optJSONArray("output")
                            if (rid.isNotEmpty() && rid in resultResponseIds) {
                                finishedResultIds.add(rid)
                                if (response?.optString("status") != "completed") incompleteResultIds.add(rid)
                            }
                            if (output != null) {
                                for (i in 0 until output.length()) {
                                    val item = output.optJSONObject(i) ?: continue
                                    if (item.optString("type") == "function_call" && item.optString("name") == "delegate_task") {
                                        toolDoneAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                                    }
                                }
                                if (rid in resultResponseIds && response.optString("status") == "completed" &&
                                    (audioByResponse[rid]?.get() ?: 0) > 0
                                ) {
                                    val substantive = mutableListOf<String>()
                                    for (i in 0 until output.length()) {
                                        val item = output.optJSONObject(i) ?: continue
                                        if (item.optString("type") != "message" || item.optString("phase") == "commentary") continue
                                        val text = extractItemText(item)
                                        if (text.isNotBlank()) substantive += text
                                    }
                                    if (substantive.isNotEmpty()) {
                                        completedResultIds.add(rid)
                                        heardReplies.add(substantive.joinToString(" "))
                                    }
                                }
                            }
                        }
                        "error" -> status.set(data.optJSONObject("error")?.optString("code")?.take(32)?.ifBlank { "error" } ?: "error")
                    }
                    event(data)
                }) { status.set("disconnected"); failure() }
            }

            override fun sendResponse(message: JSONObject): Boolean? {
                if (message.optString("type") == "response.create" && firstPartSentAt.get() > 0L) {
                    val now = SystemClock.elapsedRealtime()
                    resultCreateAt.compareAndSet(0L, now)
                    resultCreates.incrementAndGet()
                    if (message.optJSONObject("response")?.optString("conversation") == "none") readingCreates.incrementAndGet()
                    if (doneEmittedAt.get() > 0L) resultCreatesAfterDone.incrementAndGet()
                    waitingResultCreate.set(true)
                }
                return engine.sendResponse(message)
            }

            override fun input(bytes: ByteArray) = Unit
        }
        val parts = if (cycle == 6) {
            listOf(
                "Репетиция начнётся в полдень.",
                "Номер зала семь.",
            )
        } else {
            listOf(
                "Первый абзац заметки о поездке. Поезд отправляется 5 марта с северного вокзала. Место выбрано в переднем вагоне у окна. Дорога до горного озера занимает немного времени. Проводник заранее предупредит о нашей остановке.",
                "Второй абзац заметки о поездке. Встреча с группой назначена в зелёной галерее рядом с каменным мостом. Ключ от комнаты хранится на стойке у дежурного. После обеда запланирована короткая прогулка по старому городскому парку.",
                "Третий абзац заметки о поездке. Обратный автобус уходит через 25 минут от южной площади. Билет уже оплачен заранее и лежит в папке. Перед выездом нужно проверить заряд фонарика и закрыть окно в нашей комнате.",
            )
        }
        val checks = if (cycle == 6) {
            listOf(
                Regex("""(?ius)(?:\bполдень\b|полудн|12(?:\s*[:.]\s*00|\s+час|\s+дня)|двенадцат)"""),
                Regex("""(?ius)(?:зал\w*[\s:—–-№]*(?:номер[\s:—–-№]*)?(?:7|семь|седьм\w*)|(?:7|семь|седьм\w*)(?:-?[йм])?[\s—–-]+зал\w*)"""),
            )
        } else {
            listOf(
                Regex("""(?ius)(?:5(?:-?го)?|пят\w*)\s+март\w*.*северн\w*\s+вокзал|северн\w*\s+вокзал.*(?:5(?:-?го)?|пят\w*)\s+март"""),
                Regex("""(?ius)зел[её]н\w*\s+галере.*каменн\w*\s+мост|каменн\w*\s+мост.*зел[её]н\w*\s+галере"""),
                Regex("""(?ius)(?:25|двадцат\w*\s+пят\w*)\s+минут.*южн\w*\s+площад|южн\w*\s+площад.*(?:25|двадцат\w*\s+пят\w*)\s+минут"""),
            )
        }
        val tailCheck = if (cycle == 7) {
            Regex("""(?ius)закрыть[\s,.;:!?—–-]+окно[\s,.;:!?—–-]+в[\s,.;:!?—–-]+нашей[\s,.;:!?—–-]+комнате""")
        } else null
        store.save(previous.copy(key = "instrumentation", shareDeck = false))
        lateinit var call: PetrCall
        runner.runOnMainSync {
            val host = object : CallHost {
                override val hub = AgentHub(listOf(AgentTabSpec("agy", "AGY", "acp", "/work")), launcher = { spec, _, emit ->
                    started.incrementAndGet()
                    configRef.set(spec.call)
                    workerFinish.set(emit)
                    emit(listOf(LinkEvent.Ready))
                    object : AgentSessionHandle {
                        override fun sendPrompt(text: String) {
                            promptCount.incrementAndGet()
                            promptArrivedAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                            promptArrived.countDown()
                        }
                        override fun sendCancel() = Unit
                        override fun close() = Unit
                        override fun sendQuestionAnswer(id: String, answer: String?) = Unit
                        override fun sendAnswer(id: String, allow: Boolean, always: Boolean, instead: String?) = false
                    }
                })
                override val loaded = true
                override val connected = true
                override fun sync() = Unit
                override fun unavailable(bin: String?): String? = null
                override suspend fun prepare(bin: String) = true
            }
            val agents = CallAgent(app, app.runtime, host)
            call = PetrCall(app, app.runtime, tap, agents = agents) {}
            call.start()
        }
        var tailMatched = cycle == 6
        fun pollMatches(): List<Boolean> {
            if (firstResultAudibleAt.get() == 0L && firstResultPacketAt.get() > 0L && call.audio.audibleStart) {
                firstResultAudibleAt.compareAndSet(0L, SystemClock.elapsedRealtime())
            }
            val spoken = heardReplies.joinToString(" ")
            val matched = checks.map { it.containsMatchIn(spoken) }
            tailMatched = tailCheck == null || tailCheck.containsMatchIn(spoken)
            if (firstResultAudibleAt.get() > 0L) {
                val now = SystemClock.elapsedRealtime()
                if (matched.any { it }) firstFactAt.compareAndSet(0L, now)
                if (matched.all { it } && tailMatched) correctAnswerAt.compareAndSet(0L, now)
            }
            return matched
        }
        class DeliveryState(
            val taskNumber: Int,
            val taskFinished: Boolean,
            val readingStartedReplies: List<Int>,
            val readingPlayedReplies: List<Int>,
            val readingDrainedReplies: List<Int>,
            val readingFinished: Boolean,
            val readingPaused: Boolean,
            val readingMismatch: Boolean,
            val reportReplies: List<Int>,
            val reportDrainedReplies: List<Int>,
            val playedParts: Int,
            val cutCount: Int,
            val partCutCount: Int,
            val ready: Boolean,
        )
        fun readDeliveryState(): DeliveryState {
            val calls = CallDiagnostics.snapshot(app.noBackupFilesDir, call.diagnostics).optJSONArray("calls")
            val events = mutableListOf<JSONObject>()
            if (calls != null) {
                for (i in 0 until calls.length()) {
                    val entry = calls.optJSONObject(i) ?: continue
                    if (!entry.optBoolean("active")) continue
                    val list = entry.optJSONArray("events") ?: break
                    for (j in 0 until list.length()) {
                        list.optJSONObject(j)?.let(events::add)
                    }
                    break
                }
            }
            val startEvent = if (cycle == 7) "text-ready" else "first-fact"
            val taskNumber = events.firstOrNull {
                it.optString("event") == startEvent && it.optInt("part", -1) == 0 && it.optInt("task", 0) > 0
            }?.optInt("task", 0)
                ?: events.firstOrNull {
                    it.optString("event") in setOf("started", "queued") && it.optInt("task", 0) > 0
                }?.optInt("task", 0)
                ?: 0
            val playedReplies = events.asSequence()
                .filter { it.optString("event") == "played" }
                .map { it.optInt("reply", 0) }.filter { it > 0 }.toSet()
            val drainedReplies = events.asSequence()
                .filter { it.optString("event") == "drained" }
                .map { it.optInt("reply", 0) }.filter { it > 0 }.toSet()
            val cutReplies = events.asSequence()
                .filter { it.optString("event") == "cut" }
                .map { it.optInt("reply", 0) }.filter { it > 0 }.toSet()
            val taskFinished = taskNumber > 0 && events.any {
                it.optString("event") == "task-finished" && it.optInt("task", 0) == taskNumber
            }
            val readingStartedReplies = if (taskNumber <= 0) emptyList() else events.asSequence()
                .filter { it.optString("event") == "reading-start" && it.optInt("task", 0) == taskNumber }
                .map { it.optInt("reply", 0) }.filter { it > 0 }.distinct().toList()
            val readingPlayedReplies = readingStartedReplies.filter { it in playedReplies }
            val readingDrainedReplies = readingStartedReplies.filter { it in drainedReplies && it !in cutReplies }
            val readingFinished = taskNumber > 0 && events.any {
                it.optString("event") == "reading-finished" && it.optInt("task", 0) == taskNumber
            }
            val readingPaused = taskNumber > 0 && events.any {
                it.optString("event") == "reading-paused" && it.optInt("task", 0) == taskNumber
            }
            val readingMismatch = taskNumber > 0 && events.any {
                it.optString("event") == "reading-mismatch" && it.optInt("task", 0) == taskNumber
            }
            val reportReplies = if (taskNumber <= 0) emptyList() else events.asSequence()
                .filter { it.optString("event") in setOf("report", "report-retry") && it.optInt("task", 0) == taskNumber }
                .map { it.optInt("reply", 0) }.filter { it > 0 }.distinct().toList()
            val reportDrainedReplies = reportReplies.filter { it in drainedReplies && it !in cutReplies }
            val partCutCount = if (taskNumber <= 0) 0 else events.count {
                it.optString("event") == "part-cut" && it.optInt("task", 0) == taskNumber
            }
            val playedParts = if (taskNumber <= 0) 0 else parts.indices.count { partIdx ->
                val partReplies = events.asSequence()
                    .filter {
                        it.optString("event") in setOf("report", "report-retry") &&
                            it.optInt("task", 0) == taskNumber && it.optInt("part", -1) == partIdx
                    }
                    .map { it.optInt("reply", 0) }.filter { it > 0 }.toSet()
                val settledReplies = events.asSequence()
                    .filter {
                        it.optString("event") in setOf("part-confirmed", "part-unconfirmed") &&
                            it.optInt("task", 0) == taskNumber && it.optInt("part", -1) == partIdx
                    }
                    .map { it.optInt("reply", 0) }.filter { it > 0 }.toSet()
                partReplies.any { it in playedReplies && it in drainedReplies && it !in cutReplies && it in settledReplies }
            }
            val trackedReplies = if (cycle == 7) readingStartedReplies else reportReplies
            val cutCount = trackedReplies.count { it in cutReplies }
            val creates = resultCreates.get()
            val rCreates = readingCreates.get()
            val responseIdsSnapshot = resultResponseIds.toSet()
            val allCreatedResponsesFinished = creates > 0 &&
                responseIdsSnapshot.size >= creates &&
                finishedResultIds.containsAll(responseIdsSnapshot) &&
                incompleteResultIds.isEmpty()
            val ready = if (cycle == 7) {
                taskNumber > 0 &&
                    taskFinished &&
                    readingFinished &&
                    !readingPaused &&
                    !readingMismatch &&
                    cutCount == 0 &&
                    rCreates > 0 &&
                    creates >= rCreates &&
                    readingStartedReplies.size == rCreates &&
                    readingPlayedReplies.size == readingStartedReplies.size &&
                    readingDrainedReplies.size == readingStartedReplies.size &&
                    allCreatedResponsesFinished &&
                    completedResultIds.size >= creates &&
                    heardReplies.size >= creates
            } else {
                taskNumber > 0 &&
                    taskFinished &&
                    partCutCount == 0 &&
                    cutCount == 0 &&
                    playedParts == parts.size &&
                    reportReplies.size >= parts.size &&
                    reportDrainedReplies.size == reportReplies.size &&
                    creates >= parts.size &&
                    allCreatedResponsesFinished &&
                    completedResultIds.size >= parts.size &&
                    heardReplies.size >= parts.size
            }
            return DeliveryState(
                taskNumber = taskNumber,
                taskFinished = taskFinished,
                readingStartedReplies = readingStartedReplies,
                readingPlayedReplies = readingPlayedReplies,
                readingDrainedReplies = readingDrainedReplies,
                readingFinished = readingFinished,
                readingPaused = readingPaused,
                readingMismatch = readingMismatch,
                reportReplies = reportReplies,
                reportDrainedReplies = reportDrainedReplies,
                playedParts = playedParts,
                cutCount = cutCount,
                partCutCount = partCutCount,
                ready = ready,
            )
        }
        fun sendCallText(dir: File, key: String, index: Int, marker: String, body: String): Boolean {
            val reqId = "live-$cycle-$index"
            val req = File(dir, "$reqId.req")
            val done = File(dir, "$reqId.done")
            done.delete()
            req.writeText(listOf("call-text", key, index.toString(), marker, body, "").joinToString("\u0000"))
            val deadline = SystemClock.elapsedRealtime() + 5_000L
            while (!done.isFile && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(15)
            if (!done.isFile) return false
            val ok = done.readText().startsWith("ok")
            done.delete()
            File(dir, "$reqId.ack").delete()
            return ok
        }
        fun callClosedOrBusy(): Pair<Boolean, Boolean> {
            var isClosed = false
            var isResponding = false
            runner.runOnMainSync {
                isClosed = call.closed
                isResponding = call.turns.responding
            }
            return isClosed to isResponding
        }
        var partsOk = 0
        var readAloud = false
        var startedBeforeDone = false
        var allBeforeDone = false
        var matched = List(checks.size) { false }
        try {
            assertTrue("cycle=$cycle status=${status.get()}", ready.await(30, TimeUnit.SECONDS))
            val readyDeadline = SystemClock.elapsedRealtime() + 10_000L
            while (!call.ready && !callClosedOrBusy().first && SystemClock.elapsedRealtime() < readyDeadline) SystemClock.sleep(25)
            assertTrue("cycle=$cycle not_ready status=${status.get()}", call.ready && !callClosedOrBusy().first)
            val pcm = input + ByteArray(240_000)
            for (i in pcm.indices step 1920) {
                if (i >= input.size && commits.get() > 0) break
                val samples = pcm.copyOfRange(i, minOf(i + 1920, pcm.size))
                call.input.offer(samples)
                engine.input(samples)
                SystemClock.sleep(40)
            }
            assertTrue("cycle=$cycle status=${status.get()} commits=${commits.get()} delegates=${delegateCallCount.get()}",
                promptArrived.await(25, TimeUnit.SECONDS))
            assertTrue("cycle=$cycle missing_args", argsReadyAt.get() > 0L)
            val transfer = requireNotNull(configRef.get()?.delivery?.invoke())
            readAloud = transfer.readAloud
            val key = transfer.key
            val phoneDir = app.cacheDir.listFiles().orEmpty()
                .filter { it.name.startsWith("petr-agent-") }
                .let { all -> all.filter { it.name !in existingAgentDirs }.ifEmpty { all } }
                .map { File(it, "phone") }
                .filter { it.isDirectory }
                .maxBy { it.lastModified() }
            val runId = tasks.uiState.runs.firstOrNull { it.taskId !in beforeTaskIds }?.taskId
            assertNotNull("cycle=$cycle missing_run", runId)
            fun runActive() = tasks.uiState.runs.single { it.taskId == runId }.isActive

            assertEquals("cycle=$cycle unexpected_mode", cycle == 7, readAloud)
            firstPartSentAt.set(SystemClock.elapsedRealtime())
            assertTrue("cycle=$cycle part0_rejected", sendCallText(phoneDir, key, 0, "more", parts[0]))
            partsOk++

            val firstDeadline = SystemClock.elapsedRealtime() + 14_000L
            while (SystemClock.elapsedRealtime() < firstDeadline) {
                matched = pollMatches()
                if (firstResultAudibleAt.get() > 0L && (cycle == 6 || readingCreates.get() >= 1)) break
                if (callClosedOrBusy().first) break
                SystemClock.sleep(15)
            }
            startedBeforeDone = firstResultAudibleAt.get() > 0L && (cycle == 6 || readingCreates.get() >= 1)
            assertTrue("cycle=$cycle run_ended_before_part1", runActive())

            for (index in 1 until parts.size) {
                val marker = if (index == parts.lastIndex) "end" else "more"
                assertTrue("cycle=$cycle part${index}_rejected", sendCallText(phoneDir, key, index, marker, parts[index]))
                partsOk++
            }

            if (cycle == 6) {
                val factsDeadline = SystemClock.elapsedRealtime() + 20_000L
                while (SystemClock.elapsedRealtime() < factsDeadline) {
                    matched = pollMatches()
                    if (matched.all { it } && firstResultAudibleAt.get() > 0L) break
                    if (callClosedOrBusy().first) break
                    SystemClock.sleep(20)
                }
                allBeforeDone = matched.all { it }
                assertTrue("cycle=$cycle run_ended_before_done", runActive())
            }

            val finalSummary = if (cycle == 6) "Репетиция начнётся в полдень, номер зала семь."
            else "Все три абзаца заметки переданы."
            doneEmittedAt.set(SystemClock.elapsedRealtime())
            runner.runOnMainSync {
                workerFinish.get()?.invoke(listOf(
                    LinkEvent.Text(JSONObject().put("status", "done").put("summary", finalSummary).toString()),
                    LinkEvent.Done(),
                ))
            }

            val finishDeadline = SystemClock.elapsedRealtime() + if (cycle == 6) 25_000L else 90_000L
            var lastDiagPollAt = 0L
            var delivery = readDeliveryState()
            var finishedBeforeDeadline = false
            while (SystemClock.elapsedRealtime() < finishDeadline) {
                matched = pollMatches()
                val (closedNow, respondingNow) = callClosedOrBusy()
                if (closedNow) break
                val now = SystemClock.elapsedRealtime()
                if (now - lastDiagPollAt >= 100L) {
                    delivery = readDeliveryState()
                    lastDiagPollAt = now
                }
                if (cycle == 7 && (delivery.readingPaused || delivery.readingMismatch)) break
                if (!runActive() && matched.all { it } && tailMatched && !call.audio.playing && !respondingNow) {
                    if (now != lastDiagPollAt) {
                        delivery = readDeliveryState()
                        lastDiagPollAt = now
                    }
                    if (delivery.ready) {
                        finishedBeforeDeadline = true
                        break
                    }
                }
                SystemClock.sleep(25)
            }
            SystemClock.sleep(1_500L)
            matched = pollMatches()
            val (closedFinal, respondingFinal) = callClosedOrBusy()
            val playingFinal = call.audio.playing
            val deliveryFinal = readDeliveryState()
            val finalResponseIds = resultResponseIds.toSet()
            val runFinal = tasks.uiState.runs.single { it.taskId == runId }
            val argsAt = argsReadyAt.get()
            val part0At = firstPartSentAt.get()
            fun delta(end: Long, start: Long) = if (end > 0L && start > 0L) (end - start).coerceAtLeast(0L) else -1L
            val flags = matched.joinToString("") { if (it) "1" else "0" }
            val summary = "cycle=$cycle commits=${commits.get()} delegates=${delegateCallCount.get()} " +
                "started=${started.get()} prompts=${promptCount.get()} read_aloud=$readAloud parts_ok=$partsOk " +
                "result_creates=${resultCreates.get()} reading_creates=${readingCreates.get()} " +
                "after_done_creates=${resultCreatesAfterDone.get()} heard_replies=${heardReplies.size} " +
                "responses_created=${finalResponseIds.size} responses_finished=${finishedResultIds.size} " +
                "responses_completed=${completedResultIds.size} responses_incomplete=${incompleteResultIds.size} " +
                "started_before_done=$startedBeforeDone all_before_done=$allBeforeDone " +
                "facts_matched=${matched.count { it }}/${matched.size} fact_flags=$flags tail_matched=$tailMatched " +
                "diag_task=${deliveryFinal.taskNumber} task_finished=${deliveryFinal.taskFinished} " +
                "reading_started=${deliveryFinal.readingStartedReplies.size} " +
                "reading_played=${deliveryFinal.readingPlayedReplies.size} " +
                "reading_drained=${deliveryFinal.readingDrainedReplies.size} " +
                "reading_finished=${deliveryFinal.readingFinished} reading_paused=${deliveryFinal.readingPaused} " +
                "reading_mismatch=${deliveryFinal.readingMismatch} " +
                "played_parts=${deliveryFinal.playedParts}/${parts.size} " +
                "report_replies=${deliveryFinal.reportReplies.size} " +
                "report_drained=${deliveryFinal.reportDrainedReplies.size} " +
                "cut_count=${deliveryFinal.cutCount} part_cut_count=${deliveryFinal.partCutCount} " +
                "playing_final=$playingFinal responding_final=$respondingFinal " +
                "finished_before_deadline=$finishedBeforeDeadline delivery_ready=${deliveryFinal.ready} " +
                "args_to_tool_done_ms=${delta(toolDoneAt.get(), argsAt)} " +
                "args_to_prompt_ms=${delta(promptArrivedAt.get(), argsAt)} " +
                "args_to_result_create_ms=${delta(resultCreateAt.get(), argsAt)} " +
                "args_to_result_packet_ms=${delta(firstResultPacketAt.get(), argsAt)} " +
                "args_to_result_audible_ms=${delta(firstResultAudibleAt.get(), argsAt)} " +
                "part0_to_result_audible_ms=${delta(firstResultAudibleAt.get(), part0At)} " +
                "args_to_first_fact_ms=${delta(firstFactAt.get(), argsAt)} " +
                "args_to_correct_answer_ms=${delta(correctAnswerAt.get(), argsAt)} " +
                "part0_to_correct_answer_ms=${delta(correctAnswerAt.get(), part0At)} " +
                "run_status=${runFinal.status.name} closed=$closedFinal status=${status.get()}"
            runner.sendStatus(0, android.os.Bundle().apply { putString("streamed", summary) })

            assertFalse(summary, closedFinal)
            assertEquals(summary, 1, started.get())
            assertEquals(summary, 1, promptCount.get())
            assertEquals(summary, parts.size, partsOk)
            assertEquals(summary, "SUCCEEDED", runFinal.status.name)
            assertTrue(summary, startedBeforeDone)
            assertTrue(summary, firstResultAudibleAt.get() > 0L)
            assertTrue(summary, heardReplies.isNotEmpty())
            assertTrue(summary, matched.all { it })
            if (cycle == 7) assertTrue(summary, readingCreates.get() >= 3)
            assertTrue(summary, finishedBeforeDeadline)
            assertFalse(summary, playingFinal)
            assertFalse(summary, respondingFinal)
            assertTrue(summary, deliveryFinal.taskNumber > 0)
            assertTrue(summary, deliveryFinal.taskFinished)
            assertEquals(summary, 0, deliveryFinal.cutCount)
            assertEquals(summary, 0, deliveryFinal.partCutCount)
            assertTrue(summary, resultCreates.get() > 0)
            assertTrue(summary, finalResponseIds.size >= resultCreates.get())
            assertTrue(summary, finishedResultIds.containsAll(finalResponseIds))
            assertTrue(summary, incompleteResultIds.isEmpty())
            assertTrue(summary, deliveryFinal.ready)
            if (cycle == 7) {
                assertTrue(summary, tailMatched)
                assertTrue(summary, deliveryFinal.readingFinished)
                assertFalse(summary, deliveryFinal.readingPaused)
                assertFalse(summary, deliveryFinal.readingMismatch)
                assertEquals(summary, readingCreates.get(), deliveryFinal.readingStartedReplies.size)
                assertEquals(summary, deliveryFinal.readingStartedReplies.size, deliveryFinal.readingPlayedReplies.size)
                assertEquals(summary, deliveryFinal.readingStartedReplies.size, deliveryFinal.readingDrainedReplies.size)
                assertTrue(summary, resultCreates.get() >= readingCreates.get())
                assertTrue(summary, completedResultIds.size >= resultCreates.get())
                assertTrue(summary, heardReplies.size >= resultCreates.get())
            } else {
                assertEquals(summary, parts.size, deliveryFinal.playedParts)
                assertTrue(summary, deliveryFinal.reportReplies.size >= parts.size)
                assertEquals(summary, deliveryFinal.reportReplies.size, deliveryFinal.reportDrainedReplies.size)
                assertTrue(summary, completedResultIds.size >= parts.size)
                assertTrue(summary, heardReplies.size >= parts.size)
            }
        } finally {
            runner.runOnMainSync {
                call.stop()
                activity.finish()
            }
            tasks.uiState.runs.map { it.taskId }.filter { it !in beforeTaskIds }.distinct().forEach {
                tasks.deleteTask(it, forgetSuppression = true)
            }
            store.save(previous)
        }
    }

    @Test fun liveBattery() {
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        val activity = runner.startActivitySync(launch)
        val connected = CountDownLatch(1)
        val spoken = CountDownLatch(1)
        val transcript = CountDownLatch(1)
        val agent = CountDownLatch(1)
        val agentAnswer = CountDownLatch(1)
        val torchAnswer = CountDownLatch(1)
        val torchId = java.util.concurrent.atomic.AtomicReference("")
        val status = java.util.concurrent.atomic.AtomicReference("waiting")
        val tool = java.util.concurrent.atomic.AtomicReference("")
        val output = java.util.concurrent.atomic.AtomicReference("")
        val engine = OpenAiVoice()
        val tap = object : RealtimeVoiceEngine by engine {
            override fun connect(profile: LiveProfile, home: File, event: (JSONObject) -> Unit, failure: () -> Unit) {
                engine.connect(profile, home, { data ->
                    when (val type = data.optString("type")) {
                        "session.created", "session.updated" -> {
                            if (matchesLiveModel(data.getJSONObject("session").getString("model"))) {
                                status.set(type)
                                if (type == "session.updated") connected.countDown()
                            } else status.set("model_mismatch")
                        }
                        "conversation.item.input_audio_transcription.completed" -> transcript.countDown()
                        "response.function_call_arguments.done" -> when (data.optString("name")) {
                            "phone_action" -> when (JSONObject(data.getString("arguments")).optString("action")) {
                                "battery" -> tool.set("battery")
                                "torch_on" -> torchId.set(data.getString("call_id"))
                            }
                            "delegate_task" -> if (JSONObject(data.getString("arguments")).optString("task").isNotBlank()) agent.countDown()
                        }
                        "response.output_audio.delta" -> if (output.get().isNotBlank()) spoken.countDown()
                        "error" -> status.set("error " + data.optJSONObject("error")?.optString("code")?.take(48))
                    }
                    event(data)
                }, failure)
            }

            override fun send(message: JSONObject) {
                message.optJSONObject("item")?.takeIf { it.optString("type") == "function_call_output" }
                    ?.optString("output")?.takeIf { it.matches(Regex("[0-9]{1,3}%")) }?.let(output::set)
                if (message.optJSONObject("item")?.optString("output") in setOf("linux_stopped", "linux_not_installed", "no_originating_agent")) {
                    agentAnswer.countDown()
                }
                val item = message.optJSONObject("item")
                if (torchId.get().isNotBlank() && item?.optString("call_id") == torchId.get() &&
                    item?.optString("output") == "unavailable") torchAnswer.countDown()
                engine.send(message)
            }

            override fun input(bytes: ByteArray) = Unit
        }
        val call = PetrCall(app, app.runtime, tap) {}
        val pcm = File(app.cacheDir, "petr-battery.pcm").readBytes()
        try {
            runner.runOnMainSync { call.start() }
            val ready = connected.await(16, TimeUnit.SECONDS)
            assertTrue(status.get(), ready)
            runner.waitForIdleSync()
            assertTrue(call.ready)
            val bytes = pcm + ByteArray(72_000)
            for (i in bytes.indices step 1920) {
                engine.input(bytes.copyOfRange(i, minOf(i + 1920, bytes.size)))
                SystemClock.sleep(40)
            }
            val replied = spoken.await(15, TimeUnit.SECONDS)
            assertTrue("Expected battery tool. " + status.get(), tool.get() == "battery")
            val battery = app.getSystemService(android.os.BatteryManager::class.java).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            assertEquals("$battery%", output.get())
            assertTrue("No voice reply. " + status.get(), replied)
            assertTrue(transcript.await(5, TimeUnit.SECONDS))
            val followUp = File(app.cacheDir, "petr-task.pcm")
            if (followUp.isFile && !app.runtime.bootstrap.rootfsReady) {
                val query = followUp.readBytes() + ByteArray(72_000)
                for (i in query.indices step 1920) {
                    engine.input(query.copyOfRange(i, minOf(i + 1920, query.size)))
                    SystemClock.sleep(40)
                }
                assertTrue("Missing agent delegation", agent.await(12, TimeUnit.SECONDS))
                assertTrue("No structured offline result", agentAnswer.await(2, TimeUnit.SECONDS))
                assertTrue(call.ready && !call.closed)
            }
            val torch = File(app.cacheDir, "petr-torch.pcm")
            if (torch.isFile && app.getSystemService(android.hardware.camera2.CameraManager::class.java).cameraIdList.isEmpty()) {
                SystemClock.sleep(1600)
                val query = torch.readBytes() + ByteArray(72_000)
                for (i in query.indices step 1920) {
                    engine.input(query.copyOfRange(i, minOf(i + 1920, query.size)))
                    SystemClock.sleep(40)
                }
                val deadline = SystemClock.elapsedRealtime() + 12000
                while (torchAnswer.count > 0 && !call.closed && SystemClock.elapsedRealtime() < deadline) {
                    assertNull(call.pending)
                    torchAnswer.await(150, TimeUnit.MILLISECONDS)
                }
                assertTrue("Expected torch_on", torchId.get().isNotBlank())
                assertEquals("Missing unavailable result", 0L, torchAnswer.count)
                assertTrue(call.ready && !call.closed)
            }
        } finally {
            runner.runOnMainSync { call.stop(); activity.finish() }
        }
    }
}
