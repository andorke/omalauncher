package dev.omalauncher.system.devicecontrol

import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayCapture
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayController
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayLauncher
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFlags
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePump
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenUserService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VirtualDisplayContractTest {
    @Test
    fun displayFlagsMatchAndroid15SafeSet() {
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
        assertEquals(0, flags and VirtualScreenFlags.FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS)
        assertEquals(0, flags and VirtualScreenFlags.FLAG_DEVICE_DISPLAY_GROUP)

        val api33 = VirtualScreenFlags.forSdk(33)
        assertTrue((api33 and VirtualScreenFlags.FLAG_TRUSTED) != 0)
        assertEquals(0, api33 and VirtualScreenFlags.FLAG_OWN_FOCUS)

        val api32 = VirtualScreenFlags.forSdk(32)
        assertEquals(0, api32 and VirtualScreenFlags.FLAG_TRUSTED)
        assertEquals(0, api32 and VirtualScreenFlags.FLAG_OWN_DISPLAY_GROUP)
        assertEquals(0, api32 and VirtualScreenFlags.FLAG_ALWAYS_UNLOCKED)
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
        val hdLine = hdBlack.copyOf().apply {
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
    fun controllerPumpAndUserServiceConstantsAndAidlPlacementMatchSpec() {
        assertEquals(10_000L, VirtualDisplayController.BIND_TIMEOUT_MS)
        assertEquals(60L, VirtualScreenFramePump.ACTIVE_POLL_MS)
        assertEquals(250L, VirtualScreenFramePump.IDLE_POLL_MS)
        assertEquals(90L, VirtualScreenUserService.HOLD_MS)
        assertEquals(5, VirtualScreenUserService.SETTLE_MOVES)
        assertEquals(28L, VirtualScreenUserService.SETTLE_STEP_MS)

        val fossAidl = File("src/foss/aidl/dev/omalauncher/system/devicecontrol/IVirtualScreenService.aidl")
        assertTrue(fossAidl.isFile)
        assertTrue("destroy() = 16777114;" in fossAidl.readText())
        assertFalse(File("src/main/aidl/dev/omalauncher/system/devicecontrol/IVirtualScreenService.aidl").exists())
        assertFalse(File("src/play/aidl/dev/omalauncher/system/devicecontrol/IVirtualScreenService.aidl").exists())
    }
}
