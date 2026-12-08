package dev.omalauncher.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayProvidersTest {
    private val google = OverlayProvider(GOOGLE_APP_PACKAGE, "Google")
    private val aidlBridge = OverlayProvider("com.amirzaidi.aidlbridge", "Pixel Bridge")
    private val lawnfeed = OverlayProvider("app.lawnchair.lawnfeed", "Lawnfeed")
    private val other = OverlayProvider("com.example.feed", "Other Feed")

    @Test
    fun offSettingReturnsNullEvenWithInstalledProviders() {
        assertNull(selectOverlayProvider(LEFT_FEED_OFF, listOf(google, aidlBridge), debugBuild = false))
        assertNull(selectOverlayProvider(LEFT_FEED_OFF, listOf(google, aidlBridge), debugBuild = true))
        assertNull(selectOverlayProvider("", listOf(google), debugBuild = true))
    }

    @Test
    fun releaseAutoPrioritizesKnownBridgesOverGoogleAppAndOtherProviders() {
        val installed = listOf(other, google, lawnfeed, aidlBridge)
        assertEquals(
            listOf(aidlBridge, lawnfeed, google, other),
            rankOverlayProviders(installed, debugBuild = false),
        )
        assertEquals(aidlBridge, selectOverlayProvider(LEFT_FEED_AUTO, installed, debugBuild = false))
    }

    @Test
    fun releaseAutoFallsBackToGoogleAppBeforeUnknownProviders() {
        val installed = listOf(other, google)
        assertEquals(google, selectOverlayProvider(LEFT_FEED_AUTO, installed, debugBuild = false))
    }

    @Test
    fun debugAutoPrioritizesGoogleAppOverBridges() {
        val installed = listOf(other, lawnfeed, aidlBridge, google)
        assertEquals(
            listOf(google, aidlBridge, lawnfeed, other),
            rankOverlayProviders(installed, debugBuild = true),
        )
        assertEquals(google, selectOverlayProvider(LEFT_FEED_AUTO, installed, debugBuild = true))
    }

    @Test
    fun explicitPackageSelectsMatchingProviderOrNullWhenMissing() {
        val installed = listOf(google, other)
        assertEquals(other, selectOverlayProvider("com.example.feed", installed, debugBuild = false))
        assertNull(selectOverlayProvider("app.lawnchair.lawnfeed", installed, debugBuild = false))
    }

    @Test
    fun rankDeduplicatesRepeatedPackages() {
        val installed = listOf(google, google.copy(label = "Duplicate"), other)
        assertEquals(listOf(google, other), rankOverlayProviders(installed, debugBuild = true))
    }

    @Test
    fun bindUriMatchesLauncherClientFormat() {
        assertEquals(
            "app://dev.omalauncher:10746?v=9&cv=14",
            overlayBindUri("dev.omalauncher", 10746),
        )
    }
}
