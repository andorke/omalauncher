package dev.omalauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxServiceStateTest {
    @Test fun startStopStartWaitsForOneForegroundCallback() {
        val state = LinuxServiceState()
        assertTrue(state.request(true))
        assertFalse(state.request(true))
        assertFalse(state.request(false))
        assertFalse(state.request(true))
        assertTrue(state.started(true))
        assertEquals(ServiceStatus.Running, state.status)
        assertFalse(state.request(true))
        assertTrue(state.request(false))
        state.destroyed()
        assertEquals(ServiceStatus.Off, state.status)
    }

    @Test fun refusalAndServiceLossAllowRetryAndNeverOverrideStop() {
        val state = LinuxServiceState()
        assertTrue(state.request(true))
        assertFalse(state.started(false))
        assertEquals(ServiceStatus.Restricted, state.status)
        assertTrue(state.request(true))
        state.destroyed()
        assertEquals(ServiceStatus.Starting, state.status)
        assertTrue(state.started(true))
        state.destroyed()
        assertEquals(ServiceStatus.Restricted, state.status)
        assertTrue(state.request(true))
        assertFalse(state.request(false))
        assertFalse(state.started(true))
        assertEquals(ServiceStatus.Off, state.status)
    }
}
