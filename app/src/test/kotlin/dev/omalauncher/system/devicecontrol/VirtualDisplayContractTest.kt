package dev.omalauncher.system.devicecontrol

import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.system.devicecontrol.virtualscreen.DisplaySpec
import dev.omalauncher.system.devicecontrol.virtualscreen.FramePumpEngine
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayCapture
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayController
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayLauncher
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayPowerCoordinator
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayPowerOps
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFlags
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePump
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenUserService
import dev.omalauncher.system.devicecontrol.virtualscreen.virtualDisplaySpec
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class VirtualDisplayContractTest {
    @Test
    fun virtualDisplaysRenderAtObservationSizeAndPreserveLayout() {
        assertEquals(DisplaySpec(720, 1280, 320), virtualDisplaySpec(720, 1280, 320))
        for ((width, height, dpi) in listOf(
            Triple(1080, 2410, 420), Triple(2280, 1080, 440), Triple(2560, 1600, 320),
            Triple(1080, 1080, 300), Triple(2160, 3840, 560),
        )) {
            val spec = virtualDisplaySpec(width, height, dpi)
            assertTrue(spec.width in 1 until width && spec.height in 1 until height)
            assertEquals(1f, ScreenScale.factor(spec.width, spec.height), 0f)
            assertEquals(width * 160f / dpi, spec.width * 160f / spec.densityDpi, 1f)
            assertEquals(height * 160f / dpi, spec.height * 160f / spec.densityDpi, 1f)
            assertEquals(spec, virtualDisplaySpec(spec.width, spec.height, spec.densityDpi))
            assertEquals(DisplaySpec(spec.height, spec.width, spec.densityDpi), virtualDisplaySpec(height, width, dpi))
        }
    }

    @Test
    fun displayFlagsMatchAndroid15SafeSet() {
        for (api in listOf(28, 32, 34, 35, 37)) {
            assertTrue(VirtualScreenFlags.forSdk(api) and (1 shl 8) != 0)
        }
        val flags = VirtualScreenFlags.forSdk(35)
        assertTrue((flags and VirtualScreenFlags.FLAG_PUBLIC) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_PRESENTATION) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_OWN_CONTENT_ONLY) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_SUPPORTS_TOUCH) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_ROTATES_WITH_CONTENT) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_TRUSTED) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_OWN_DISPLAY_GROUP) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_ALWAYS_UNLOCKED) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_TOUCH_FEEDBACK_DISABLED) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_OWN_FOCUS) != 0)
        assertTrue((flags and VirtualScreenFlags.FLAG_STEAL_TOP_FOCUS_DISABLED) != 0)
        assertEquals(0, flags and VirtualScreenFlags.FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS)
        assertEquals(0, flags and VirtualScreenFlags.FLAG_DEVICE_DISPLAY_GROUP)

        val api34 = VirtualScreenFlags.forSdk(34)
        assertTrue((api34 and VirtualScreenFlags.FLAG_OWN_FOCUS) != 0)
        assertTrue((api34 and VirtualScreenFlags.FLAG_STEAL_TOP_FOCUS_DISABLED) != 0)

        val api33 = VirtualScreenFlags.forSdk(33)
        assertTrue((api33 and VirtualScreenFlags.FLAG_TRUSTED) != 0)
        assertEquals(0, api33 and VirtualScreenFlags.FLAG_OWN_FOCUS)
        assertEquals(0, api33 and VirtualScreenFlags.FLAG_STEAL_TOP_FOCUS_DISABLED)

        val api32 = VirtualScreenFlags.forSdk(32)
        assertEquals(0, api32 and VirtualScreenFlags.FLAG_TRUSTED)
        assertEquals(0, api32 and VirtualScreenFlags.FLAG_OWN_DISPLAY_GROUP)
        assertEquals(0, api32 and VirtualScreenFlags.FLAG_ALWAYS_UNLOCKED)
        assertEquals(0, api32 and VirtualScreenFlags.FLAG_STEAL_TOP_FOCUS_DISABLED)
    }

    @Test
    fun blackDetectorCatchesAllBlackAndAcceptsThinStroke() {
        val black = IntArray(128 * 128) { 0xFF000000.toInt() }
        assertTrue(VirtualDisplayCapture.isBlackPixels(black, 128, 128))
        val zeroed = IntArray(128 * 128)
        assertTrue(VirtualDisplayCapture.isBlackPixels(zeroed, 128, 128))
        val stroked = black.copyOf().apply { this[64 * 128 + 64] = 0xFFFFFFFF.toInt() }
        assertFalse(VirtualDisplayCapture.isBlackPixels(stroked, 128, 128))

        val hdBlack = IntArray(256 * 256) { 0xFF000000.toInt() }
        assertTrue(VirtualDisplayCapture.isBlackPixels(hdBlack, 256, 256))
        val hdLine =
            hdBlack.copyOf().apply {
                for (x in 0 until 256) this[128 * 256 + x] = 0xFFFFFFFF.toInt()
            }
        assertFalse(VirtualDisplayCapture.isBlackPixels(hdLine, 256, 256))
    }

    @Test
    fun amStartFailureParserIgnoresErrorInComponentName() {
        assertFalse(VirtualDisplayLauncher.isAmError(0, "Starting: Intent { cmp=com.app/.ErrorViewActivity }"))
        assertFalse(
            VirtualDisplayLauncher.isAmError(
                0,
                "Starting: Intent { cmp=com.app/.MainActivity }\nWarning: Activity not started, its current task has been brought to the front",
            ),
        )
        assertTrue(VirtualDisplayLauncher.isAmError(0, "Error type 3\nError: Activity class does not exist."))
        assertTrue(VirtualDisplayLauncher.isAmError(0, "Exception occurred while executing 'start':"))
        assertTrue(VirtualDisplayLauncher.isAmError(1, ""))
    }

    @Test
    fun amStartCommandBuildersQuoteArgumentsAndTargetDisplay() {
        val appCmd = VirtualDisplayLauncher.buildLaunchAppCommand("com.app", "com.app/.MainActivity", 7)
        assertTrue("--display 7" in appCmd)
        assertTrue("'com.app/.MainActivity'" in appCmd)

        val fallbackCmd = VirtualDisplayLauncher.buildLaunchAppCommand("com.app", null, 7)
        assertTrue("--display 7" in fallbackCmd)
        assertTrue("-p 'com.app'" in fallbackCmd)

        val urlCmd = VirtualDisplayLauncher.buildLaunchUrlCommand("https://example.com/?q=a'b", 9)
        assertTrue("--display 9" in urlCmd)
        assertTrue("android.intent.action.VIEW" in urlCmd)
        assertFalse("https://example.com/?q=a'b" in urlCmd)
    }

    @Test
    fun urlAllowlistRejectsDangerousAndMalformedSchemes() {
        assertTrue(VirtualDisplayLauncher.isAllowedLaunchUrl("https://example.com/path"))
        assertTrue(VirtualDisplayLauncher.isAllowedLaunchUrl("http://localhost:8080"))
        assertTrue(VirtualDisplayLauncher.isAllowedLaunchUrl("tg://resolve?domain=omalauncher"))
        assertTrue(VirtualDisplayLauncher.isAllowedLaunchUrl("custom+app-1.0://open"))

        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl(""))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("example.com"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("://missing"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("1http://digit-start"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("file:///etc/hosts"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("content://media/1"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("javascript:alert(1)"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("data:text/html,hi"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("intent://scan/#Intent"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("blob:https://example.com/1"))
        assertFalse(VirtualDisplayLauncher.isAllowedLaunchUrl("about:blank"))
    }

    @Test
    fun parseAnswerHandlesOkDeniedErrorAndAmFailures() {
        assertTrue(VirtualDisplayLauncher.parseAnswer(PhoneBridge.Answer.Denied("denied")).isFailure)
        assertTrue(VirtualDisplayLauncher.parseAnswer(PhoneBridge.Answer.Error("failed")).isFailure)
        assertTrue(VirtualDisplayLauncher.parseAnswer(PhoneBridge.Answer.Ok(null)).isFailure)

        val okAnswer =
            PhoneBridge.Answer.Ok(
                Obj(
                    mapOf(
                        "exitCode" to Num(0.0),
                        "stdout" to Str("Starting: Intent { cmp=com.app/.ErrorViewActivity }"),
                        "stderr" to Str(""),
                        "truncated" to bool(false),
                    ),
                ),
            )
        val okParsed = VirtualDisplayLauncher.parseAnswer(okAnswer)
        assertTrue(okParsed.isSuccess)
        assertTrue("ErrorViewActivity" in okParsed.getOrThrow())

        val amErrorAnswer =
            PhoneBridge.Answer.Ok(
                Obj(
                    mapOf(
                        "exitCode" to Num(0.0),
                        "stdout" to Str("Error type 3\nError: Activity class does not exist."),
                        "stderr" to Str(""),
                        "truncated" to bool(false),
                    ),
                ),
            )
        assertTrue(VirtualDisplayLauncher.parseAnswer(amErrorAnswer).isFailure)

        val nonZeroAnswer =
            PhoneBridge.Answer.Ok(
                Obj(
                    mapOf(
                        "exitCode" to Num(1.0),
                        "stdout" to Str(""),
                        "stderr" to Str("boom"),
                        "truncated" to bool(false),
                    ),
                ),
            )
        assertTrue(VirtualDisplayLauncher.parseAnswer(nonZeroAnswer).isFailure)
    }

    @Test
    fun framePumpClearsStaleFramesOnMissingReaderAndOnInvalidate() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val reader = AtomicReference<String?>("reader-1")
                val nextFrame = AtomicReference<String?>("frame-1")
                val engine =
                    FramePumpEngine(
                        readerProvider = { reader.get() },
                        captureFrame = { nextFrame.getAndSet(null) },
                        scope = scope,
                        activePollMs = 20L,
                        idlePollMs = 5_000L,
                    )

                assertEquals("frame-1", engine.latest())
                assertEquals("frame-1", engine.frames.value)

                reader.set(null)
                assertNull(engine.latest())
                assertNull(engine.frames.value)

                reader.set("reader-2")
                nextFrame.set("frame-2")
                engine.start()
                engine.start()
                withTimeout(2_000L) {
                    engine.frames.first { it == "frame-2" }
                }

                engine.invalidate()
                assertNull(engine.frames.value)
                nextFrame.set("frame-3")
                engine.invalidate()
                withTimeout(1_000L) {
                    engine.frames.first { it == "frame-3" }
                }

                engine.stop()
                assertNull(engine.frames.value)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun observationRefreshesAnUnwatchedDisplayAndKeepsTheLastStillFrame() =
        runBlocking {
            val next = AtomicReference<String?>("clock")
            val engine =
                FramePumpEngine(
                    readerProvider = { "reader" },
                    captureFrame = { next.getAndSet(null) },
                    scope = this,
                    pauseWhenUnwatched = true,
                )
            assertEquals("clock", engine.latest())
            next.set("stopwatch")
            assertEquals("stopwatch", engine.latest())
            assertEquals("stopwatch", engine.latest())
            assertEquals("stopwatch", engine.frames.value)
        }

    @Test
    fun framePumpStopPreventsInFlightCaptureFromRepopulatingFrames() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val entered = CountDownLatch(1)
                val release = CountDownLatch(1)
                val finished = CountDownLatch(1)
                val calls = AtomicInteger(0)
                val engine =
                    FramePumpEngine(
                        readerProvider = { "reader" },
                        captureFrame = {
                            if (calls.incrementAndGet() == 1) {
                                entered.countDown()
                                release.await(2, TimeUnit.SECONDS)
                            }
                            try {
                                "late-frame"
                            } finally {
                                finished.countDown()
                            }
                        },
                        scope = scope,
                        activePollMs = 20L,
                        idlePollMs = 20L,
                    )

                engine.start()
                assertTrue(entered.await(2, TimeUnit.SECONDS))
                val stopper = Thread { engine.stop() }.apply { start() }
                release.countDown()
                assertTrue(finished.await(2, TimeUnit.SECONDS))
                stopper.join(2_000L)
                assertNull(engine.frames.value)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun controllerPumpAndUserServiceConstantsAndAidlPlacementMatchSpec() {
        assertEquals(10_000L, VirtualDisplayController.BIND_TIMEOUT_MS)
        assertEquals(60L, VirtualScreenFramePump.ACTIVE_POLL_MS)
        assertEquals(250L, VirtualScreenFramePump.IDLE_POLL_MS)
        assertEquals(30f, VirtualScreenUserService.REQUESTED_REFRESH_HZ, 0f)
        assertEquals(90L, VirtualScreenUserService.HOLD_MS)
        assertEquals(5, VirtualScreenUserService.SETTLE_MOVES)
        assertEquals(28L, VirtualScreenUserService.SETTLE_STEP_MS)

        val fossAidl = File("src/foss/aidl/dev/omalauncher/system/devicecontrol/IVirtualScreenService.aidl")
        assertTrue(fossAidl.isFile)
        val aidlText = fossAidl.readText()
        assertTrue("destroy() = 16777114;" in aidlText)
        assertTrue("ensureDisplayAwake(int displayId) = 8;" in aidlText)
        assertTrue("setDisplayKeepAwake(int displayId, boolean awake) = 9;" in aidlText)
        assertTrue("grantTempDozeWhitelist(String packageName, long durationMs) = 10;" in aidlText)
        assertTrue("typeText(int displayId, String text) = 11;" in aidlText)
        assertFalse(File("src/main/aidl/dev/omalauncher/system/devicecontrol/IVirtualScreenService.aidl").exists())
        assertFalse(File("src/play/aidl/dev/omalauncher/system/devicecontrol/IVirtualScreenService.aidl").exists())
    }

    @Test
    fun powerCoordinatorNeverTouchesDefaultDisplayAndRecoversSleepingVirtualDisplay() {
        var nowMs = 1_000L
        val interactive = mutableMapOf(7 to false)
        val wokeIds = mutableListOf<Int>()
        val poweredIds = mutableListOf<Int>()
        val userActivityIds = mutableListOf<Int>()
        val acquired = mutableListOf<Pair<Any, Int>>()
        val released = mutableListOf<Any>()
        val whitelisted = mutableListOf<Pair<String, Long>>()
        val ops =
            object : VirtualDisplayPowerOps {
                override fun isDisplayInteractive(displayId: Int): Boolean? = interactive[displayId]

                override fun wakeUpDisplay(
                    displayId: Int,
                    uptimeMs: Long,
                ): Boolean {
                    wokeIds += displayId
                    interactive[displayId] = true
                    return true
                }

                override fun requestDisplayOn(displayId: Int): Boolean {
                    poweredIds += displayId
                    return true
                }

                override fun userActivity(
                    displayId: Int,
                    uptimeMs: Long,
                ): Boolean {
                    userActivityIds += displayId
                    return true
                }

                override fun acquireDisplayWakeLock(
                    token: Any,
                    displayId: Int,
                    tag: String,
                ): Boolean {
                    acquired += token to displayId
                    return true
                }

                override fun releaseWakeLock(token: Any): Boolean {
                    released += token
                    return true
                }

                override fun grantTempDozeWhitelist(
                    packageName: String,
                    durationMs: Long,
                ): Boolean {
                    whitelisted += packageName to durationMs
                    return true
                }
            }
        var seq = 0
        val coordinator =
            VirtualDisplayPowerCoordinator(
                ops = ops,
                tokenFactory = { "tok-${++seq}" },
                clockMs = { nowMs },
            )

        assertFalse(coordinator.onDisplayCreated(0))
        assertFalse(coordinator.ensureDisplayAwake(0, forceWake = true))
        assertFalse(coordinator.onDisplayChanged(0))
        assertFalse(coordinator.noteUserActivity(0))
        assertTrue(wokeIds.isEmpty())
        assertTrue(poweredIds.isEmpty())
        assertTrue(acquired.isEmpty())

        assertTrue(coordinator.onDisplayCreated(7))
        assertEquals(listOf(7), wokeIds)
        assertEquals(listOf(7), poweredIds)
        assertEquals(1, coordinator.heldWakeLockCount())

        interactive[7] = false
        assertTrue(coordinator.onDisplayChanged(7))
        assertEquals(listOf(7, 7), wokeIds)

        interactive[7] = false
        nowMs += 200L
        assertFalse(coordinator.onDisplayChanged(7))
        assertEquals(listOf(7, 7), wokeIds)

        nowMs += VirtualDisplayPowerCoordinator.RECOVERY_DEBOUNCE_MS
        assertTrue(coordinator.onDisplayChanged(7))
        assertEquals(listOf(7, 7, 7), wokeIds)

        coordinator.setKeepAwake(7, false)
        assertEquals(0, coordinator.heldWakeLockCount())
        assertEquals(1, released.size)
        assertFalse(coordinator.ensureDisplayAwake(7, forceWake = true))
        assertFalse(coordinator.noteUserActivity(7))

        coordinator.setKeepAwake(7, true)
        assertEquals(1, coordinator.heldWakeLockCount())

        coordinator.onDisplayReleased(7)
        assertEquals(0, coordinator.heldWakeLockCount())
        assertEquals(2, released.size)

        assertFalse(coordinator.grantTempDozeWhitelist("   ", 60_000L))
        assertFalse(coordinator.grantTempDozeWhitelist("dev.omalauncher", 0L))
        assertTrue(coordinator.grantTempDozeWhitelist("dev.omalauncher", 300_000L))
        assertTrue(coordinator.grantTempDozeWhitelist("dev.omalauncher", 300_000L))
        assertEquals(1, whitelisted.size)

        nowMs += VirtualDisplayPowerCoordinator.WHITELIST_DEBOUNCE_MS
        assertTrue(coordinator.grantTempDozeWhitelist("dev.omalauncher", 300_000L))
        assertEquals(2, whitelisted.size)
    }
}
