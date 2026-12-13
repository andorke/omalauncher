package dev.omalauncher.system.devicecontrol

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceControlCoreTest {
    @Test
    fun scaleRespectsMaxEdgeAndMegapixels() {
        val s = ScreenScale.factor(1280, 2856)
        assertTrue(2856 * s <= 1568.5f)
        assertTrue((1280 * s) * (2856 * s) <= 1_100_500f)
        assertEquals(1.0f, ScreenScale.factor(720, 1280), 0.0001f)
        assertEquals(500 to 1860, ScreenScale.toDevice(250, 930, 0.5f))
    }

    @Test
    fun formatTreeRedactsPasswordsAndMarksLargeContainers() {
        val nodes =
            mapOf(
                1 to UiNode("n1", "EditText", "secret123", null, null, ScreenBounds(0, 0, 400, 100), true, true, false, isPassword = true),
                2 to UiNode("n2", "FrameLayout", "Banner", null, null, ScreenBounds(0, 0, 1000, 1800), true, false, false, isPassword = false),
            )
        val out = ScreenScale.formatTree(nodes, scale = 0.5f, screenArea = 1000L * 2000L)
        assertFalse("secret123" in out)
        assertTrue("•••" in out)
        assertTrue("⚠" in out)
    }

    @Test
    fun sensitiveGuardCatchesMixedCaseRuEnPaymentsAndBlocksNonBlindCoordinateBypass() {
        val payNode = UiNode("n9", "Button", "ОПЛАТИТЬ 349 ₽", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)
        val safeNode = UiNode("n1", "Button", "Молоко", null, null, ScreenBounds(40, 400, 400, 120), true, false, false, false)
        val map = mapOf(1 to safeNode, 9 to payNode)

        val byIndex = SensitiveActionGuard.checkTap(9, null, null, null, map, 0.5f, blindTree = false, 1000L * 2000L)
        assertTrue(byIndex.blocked)
        assertTrue(byIndex.isPayment)

        val byText = SensitiveActionGuard.checkTap(null, "Оформить заказ", null, null, map, 0.5f, blindTree = false, 1000L * 2000L)
        assertTrue(byText.blocked)
        assertTrue(byText.isPayment)

        val coordBypass = SensitiveActionGuard.checkTap(null, null, 250, 930, map, 0.5f, blindTree = false, 1000L * 2000L)
        assertTrue(coordBypass.blocked || coordBypass.disallowedCoordOnLabeledScreen)
        assertTrue(coordBypass.blocked)

        val safeCoordBlocked = SensitiveActionGuard.checkTap(null, null, 120, 230, map, 0.5f, blindTree = false, 1000L * 2000L)
        assertFalse(safeCoordBlocked.blocked)
        assertTrue(safeCoordBlocked.disallowedCoordOnLabeledScreen)

        val blindCoord = SensitiveActionGuard.checkTap(null, null, 120, 230, map, 0.5f, blindTree = true, 1000L * 2000L)
        assertFalse(blindCoord.disallowedCoordOnLabeledScreen)
        assertFalse(blindCoord.blocked)
    }

    @Test
    fun sensitiveGuardAllowsLargeContainerAndInvalidSafeBoundsButCatchesNegativeHeightPaymentAndSwipe() {
        val largeContainer = UiNode("bg", "FrameLayout", "Catalog", null, null, ScreenBounds(0, 0, 1000, 1600), true, false, false, false)
        val invalidSafe = UiNode("inv", "View", "Item", null, null, ScreenBounds(100, 1650, 200, -40), true, false, false, false)
        val invalidPay = UiNode("negPay", "Button", "Checkout Now", null, null, ScreenBounds(40, 1800, 920, -120), true, false, false, false)
        val deleteBtn = UiNode("del", "Button", "Удалить аккаунт", null, null, ScreenBounds(50, 200, 300, 100), true, false, false, false)
        val map = mapOf(1 to largeContainer, 2 to invalidSafe, 3 to invalidPay, 4 to deleteBtn)
        val area = 1000L * 2000L

        val largeTap = SensitiveActionGuard.checkTap(null, null, 250, 400, map, 0.5f, blindTree = false, area)
        assertFalse(largeTap.blocked)
        assertFalse(largeTap.disallowedCoordOnLabeledScreen)

        val invalidSafeTap = SensitiveActionGuard.checkTap(null, null, 100, 815, map, 0.5f, blindTree = false, area)
        assertFalse(invalidSafeTap.blocked)
        assertFalse(invalidSafeTap.disallowedCoordOnLabeledScreen)

        val invalidPayTap = SensitiveActionGuard.checkTap(null, null, 250, 870, map, 0.5f, blindTree = false, area)
        assertTrue(invalidPayTap.blocked)
        assertTrue(invalidPayTap.isPayment)

        val deleteTap = SensitiveActionGuard.checkTap(4, null, null, null, map, 0.5f, blindTree = false, area)
        assertTrue(deleteTap.blocked)
        assertFalse(deleteTap.isPayment)

        val swipeHitsPay = SensitiveActionGuard.checkSwipe(250, 870, 250, 300, map, 0.5f)
        assertTrue(swipeHitsPay.blocked)
        assertTrue(swipeHitsPay.isPayment)

        val swipeSafe = SensitiveActionGuard.checkSwipe(250, 500, 250, 200, map, 0.5f)
        assertFalse(swipeSafe.blocked)

        assertTrue(SensitiveActionGuard.isPaymentLabel("ОПЛАТИТЬ"))
        assertTrue(SensitiveActionGuard.isPaymentLabel("Buy now"))
        assertFalse(SensitiveActionGuard.isPaymentLabel("Удалить"))
        assertFalse(SensitiveActionGuard.isPaymentLabel("Молоко"))
    }

    @Test
    fun elementResolverPrefersExactThenStartsWithThenContains() {
        val nodes =
            listOf(
                UiNode("a", "Button", "Добавить в корзину", null, null, ScreenBounds(0, 0, 100, 50), true, false, false, false),
                UiNode("b", "Button", "Корзина", null, null, ScreenBounds(0, 100, 100, 50), true, false, false, false),
            )
        assertEquals("b", ElementResolver.resolve("корзина", nodes)?.id)

        val tiered =
            listOf(
                UiNode("contains", "Button", "Моя корзина", null, null, ScreenBounds(0, 0, 100, 50), true, false, false, false),
                UiNode("starts", "Button", "Корзина товаров", null, null, ScreenBounds(0, 60, 100, 50), true, false, false, false),
            )
        assertEquals("starts", ElementResolver.resolve("корзина", tiered)?.id)
        assertEquals("contains", ElementResolver.resolve("оя корз", tiered)?.id)

        val descAndId =
            listOf(
                UiNode("pw", "EditText", "secret", null, null, ScreenBounds(0, 0, 100, 50), true, true, false, isPassword = true),
                UiNode("desc", "ImageButton", null, "Search icon", "com.app:id/btn_search", ScreenBounds(0, 50, 50, 50), true, false, false, false),
            )
        assertNull(ElementResolver.resolve("secret", descAndId))
        assertEquals("desc", ElementResolver.resolve("search icon", descAndId)?.id)
        assertEquals("desc", ElementResolver.resolve("btn_search", descAndId)?.id)
    }

    @Test
    fun lumaSignatureSeparatesIdenticalFromChangedFrames() {
        val a = LumaSignature.fromArgb(IntArray(64 * 64) { 0xFF202020.toInt() }, 64, 64)
        val b = LumaSignature.fromArgb(IntArray(64 * 64) { 0xFF222222.toInt() }, 64, 64)
        val c = LumaSignature.fromArgb(IntArray(64 * 64) { 0xFFE0E0E0.toInt() }, 64, 64)
        assertTrue(a.distance(b) < 5)
        assertTrue(a.distance(c) > 100)
    }

    @Test
    fun settingsUsesPrefixedKeysDefaultsAndClampsLimits() {
        val prefs = InMemoryPrefs()
        val settings = DeviceControlSettings(prefs)

        assertEquals(DisplayMode.Auto, settings.displayMode)
        assertTrue(settings.confirmSensitive)
        assertTrue(settings.allowLockedVirtualScreen)
        assertEquals(OverlayPalette.Aurora, settings.overlayPalette)
        assertEquals(20, settings.maxSteps)
        assertFalse(settings.bubbleLeft)
        assertEquals(0.45f, settings.bubbleYFraction, 0.001f)

        settings.displayMode = DisplayMode.Main
        settings.confirmSensitive = false
        settings.allowLockedVirtualScreen = false
        settings.overlayPalette = OverlayPalette.Theme
        settings.maxSteps = 5
        assertEquals(10, settings.maxSteps)
        settings.maxSteps = 99
        assertEquals(40, settings.maxSteps)
        prefs.edit()
            .putBoolean(DeviceControlSettings.KEY_BUBBLE_LEFT, true)
            .putFloat(DeviceControlSettings.KEY_BUBBLE_Y_FRACTION, 1.7f)
            .apply()
        assertEquals(1.0f, settings.bubbleYFraction, 0.001f)

        val reloaded = DeviceControlSettings(prefs)
        assertEquals(DisplayMode.Main, reloaded.displayMode)
        assertFalse(reloaded.confirmSensitive)
        assertFalse(reloaded.allowLockedVirtualScreen)
        assertEquals(OverlayPalette.Theme, reloaded.overlayPalette)
        assertEquals(40, reloaded.maxSteps)
        assertTrue(reloaded.bubbleLeft)
        assertEquals(1.0f, reloaded.bubbleYFraction, 0.001f)
        assertTrue(prefs.all.keys.all { it.startsWith("device_control_") })
    }
}

private class InMemoryPrefs : SharedPreferences {
    private val store = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = store.toMutableMap()

    override fun getString(key: String?, defValue: String?): String? = (store[key] as? String) ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues

    override fun getInt(key: String?, defValue: Int): Int = (store[key] as? Int) ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = (store[key] as? Long) ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = (store[key] as? Float) ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (store[key] as? Boolean) ?: defValue

    override fun contains(key: String?): Boolean = store.containsKey(key)

    override fun edit(): SharedPreferences.Editor =
        object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clear = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }

            override fun clear(): SharedPreferences.Editor = apply { clear = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clear) store.clear()
                for ((k, v) in pending) {
                    if (v == null) store.remove(k) else store[k] = v
                }
            }
        }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}
