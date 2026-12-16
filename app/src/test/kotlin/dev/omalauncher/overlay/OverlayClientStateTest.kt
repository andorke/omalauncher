package dev.omalauncher.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayClientStateTest {
    private val google = OverlayProvider(GOOGLE_APP_PACKAGE, "Google")
    private val bridge = OverlayProvider("com.amirzaidi.aidlbridge", "Pixel Bridge")

    @Test
    fun bindHandshakeReachesConnectedAndTracksOpenLatchLikePixelLauncher() {
        var s = OverlayStateSnapshot()
        s = reduceOverlayState(s, OverlayEvent.BindStarted(bridge))
        assertEquals(OverlayStatus.Connecting(bridge), s.status)
        assertFalse(s.canScroll)

        s = reduceOverlayState(s, OverlayEvent.ServiceStatusChanged(OVERLAY_STATUS_ATTACHED))
        assertEquals(OverlayStatus.Connected(bridge), s.status)
        assertTrue(s.canScroll)
        assertFalse(s.open)

        s = reduceOverlayState(s, OverlayEvent.ScrollUpdated(0.45f))
        assertEquals(0.45f, s.progress, 0.0001f)
        assertFalse(s.open)
        assertTrue(s.active)

        s = reduceOverlayState(s, OverlayEvent.ScrollUpdated(1.2f))
        assertEquals(1f, s.progress, 0.0001f)
        assertTrue(s.open)

        s = reduceOverlayState(s, OverlayEvent.ScrollUpdated(0.3f))
        assertEquals(0.3f, s.progress, 0.0001f)
        assertTrue(s.open)

        s = reduceOverlayState(s, OverlayEvent.ScrollUpdated(-0.1f))
        assertEquals(0f, s.progress, 0.0001f)
        assertFalse(s.open)
        assertFalse(s.active)
    }

    @Test
    fun bindFailureNullBindingAndEarlyDisconnectReportRejectedByProvider() {
        val bindFailed = reduceOverlayState(OverlayStateSnapshot(), OverlayEvent.BindFailed(google))
        assertEquals(OverlayStatus.RejectedByProvider(google), bindFailed.status)
        assertFalse(bindFailed.canScroll)

        val nullBind = reduceOverlayState(OverlayStateSnapshot(), OverlayEvent.NullBinding(google))
        assertEquals(OverlayStatus.RejectedByProvider(google), nullBind.status)

        val connecting = reduceOverlayState(OverlayStateSnapshot(), OverlayEvent.BindStarted(google))
        val dropped = reduceOverlayState(connecting, OverlayEvent.Disconnected)
        assertEquals(OverlayStatus.RejectedByProvider(google), dropped.status)
        assertEquals(0f, dropped.progress, 0.0001f)
    }

    @Test
    fun zeroStatusFlagMarksRejectedAndResetsProgress() {
        var s = reduceOverlayState(OverlayStateSnapshot(), OverlayEvent.BindStarted(google))
        s = reduceOverlayState(s, OverlayEvent.ServiceStatusChanged(OVERLAY_STATUS_ATTACHED))
        s = reduceOverlayState(s, OverlayEvent.ScrollUpdated(1f))
        assertTrue(s.open)

        s = reduceOverlayState(s, OverlayEvent.ServiceStatusChanged(0))
        assertEquals(OverlayStatus.RejectedByProvider(google), s.status)
        assertEquals(0f, s.progress, 0.0001f)
        assertFalse(s.open)
        assertFalse(s.canScroll)
    }

    @Test
    fun remoteErrorAfterConnectedResetsProgressWithoutCrashingOrStickingOpen() {
        var s = reduceOverlayState(OverlayStateSnapshot(), OverlayEvent.BindStarted(bridge))
        s = reduceOverlayState(s, OverlayEvent.ServiceStatusChanged(OVERLAY_STATUS_ATTACHED))
        s = reduceOverlayState(s, OverlayEvent.LocalScrollStarted)
        s = reduceOverlayState(s, OverlayEvent.LocalScrollMoved(0.8f))
        assertTrue(s.scrolling)
        assertEquals(0.8f, s.progress, 0.0001f)

        s = reduceOverlayState(s, OverlayEvent.RemoteError)
        assertEquals(OverlayStatus.Connecting(bridge), s.status)
        assertEquals(0f, s.progress, 0.0001f)
        assertFalse(s.open)
        assertFalse(s.scrolling)
    }

    @Test
    fun onlyACompletedSwipeAfterGoogleRejectionOpensGoogle() {
        val rejected = OverlayStateSnapshot(OverlayStatus.RejectedByProvider(google))
        assertTrue(rejected.opensGoogle(0.7f))
        assertFalse(rejected.opensGoogle(0.1f))
        assertFalse(rejected.opensGoogle(0f))
        assertFalse(OverlayStateSnapshot(OverlayStatus.RejectedByProvider(bridge)).opensGoogle(1f))
        assertFalse(OverlayStateSnapshot(OverlayStatus.Connected(google)).opensGoogle(1f))
        assertFalse(OverlayStateSnapshot().opensGoogle(1f))
    }

    @Test
    fun timeoutDoesNotBlockALateSuccessfulConnection() {
        val connecting = reduceOverlayState(OverlayStateSnapshot(), OverlayEvent.BindStarted(bridge))
        val failed = reduceOverlayState(connecting, OverlayEvent.BindFailed(bridge))
        assertFalse(failed.canScroll)
        val connected = reduceOverlayState(failed, OverlayEvent.ServiceStatusChanged(OVERLAY_STATUS_ATTACHED))
        assertTrue(connected.canScroll)
    }

    @Test
    fun scrollEventsAreIgnoredWhenDisconnected() {
        val initial = reduceOverlayState(OverlayStateSnapshot(), OverlayEvent.NoProviderFound)
        val after = reduceOverlayState(initial, OverlayEvent.LocalScrollMoved(0.5f))
        assertEquals(initial, after)
    }
}
