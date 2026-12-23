package dev.omalauncher.appwidgets

import org.junit.Assert.*
import org.junit.Test

class NativeWidgetListeningTest {
    private val first = Any()
    private val home = Any()
    private val events = mutableListOf<String>()
    private var fail = false
    private val listening = NativeWidgetListening<Any>(
        start = { events += "start"; check(!fail) },
        stop = { events += "stop" },
        clearViews = { events += "clear" },
        unavailable = { events += "error" },
    )

    @Test fun stoppingTheOldActivityKeepsHomeSubscribed() {
        listening.started(first)
        listening.started(home)
        val current = listening.display
        listening.stopped(first)
        listening.destroyed(first)
        listening.stopped(first)
        assertSame(current, listening.display)
        assertSame(home, current?.owner)
        assertEquals(listOf("start", "clear"), events)
        listening.stopped(home)
        listening.stopped(home)
        assertEquals(listOf("start", "clear", "stop"), events)
        listening.destroyed(home)
        assertNull(listening.display)
        assertEquals("clear", events.last())
    }

    @Test fun returningToAnOlderActivityCreatesAFreshBindingButOrdinaryRoundTripsReuseIt() {
        listening.started(first)
        val original = listening.display
        listening.started(home)
        listening.stopped(home)
        val returned = listening.display
        assertSame(first, returned?.owner)
        assertNotSame(original, returned)
        listening.stopped(first)
        listening.started(first)
        listening.started(first)
        assertSame(returned, listening.display)
        assertEquals(listOf("start", "clear", "clear", "stop", "start"), events)
    }

    @Test fun failedStartIsRetriedAndTheLastOwnerStopsOnce() {
        fail = true
        listening.started(first)
        fail = false
        listening.started(home)
        listening.stopped(first)
        listening.stopped(home)
        assertEquals(listOf("start", "error", "clear", "start", "stop"), events)
    }

    @Test fun failedStopDoesNotPreventTheNextStart() {
        val session = NativeWidgetListening<Any>(
            start = { events += "start" },
            stop = { error("service unavailable") },
            clearViews = {},
            unavailable = { events += "error" },
        )
        session.started(home)
        session.stopped(home)
        session.started(home)
        assertEquals(listOf("start", "error", "start"), events)
    }
}
