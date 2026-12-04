package dev.omalauncher.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRevealTest {
    @Test fun rapidTapsReverseTheSameTransition() {
        val reveal = ToolReveal(initiallyExpanded = false)
        val state = reveal.visibility

        reveal.toggle()
        assertTrue(reveal.expanded)
        assertTrue(reveal.animating)

        reveal.toggle()
        assertFalse(reveal.expanded)
        assertSame(state, reveal.visibility)

        reveal.toggle()
        assertTrue(reveal.expanded)
        assertSame(state, reveal.visibility)
    }

    @Test fun disposedRevealKeepsTheLastTargetWithoutAQueuedAnimation() {
        val reveal = ToolReveal(initiallyExpanded = false)
        reveal.toggle()
        reveal.settle()

        assertTrue(reveal.expanded)
        assertFalse(reveal.animating)

        reveal.toggle()
        reveal.settle()

        assertFalse(reveal.expanded)
        assertFalse(reveal.animating)
    }
}
