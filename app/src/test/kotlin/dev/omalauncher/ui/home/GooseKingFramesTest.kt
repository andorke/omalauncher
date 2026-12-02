package dev.omalauncher.ui.home

import dev.omalauncher.voice.Act
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GooseKingFramesTest {
    @Test fun everyGooseStateProducesValid24x24MatrixAndCalmOffFrame() {
        assertEquals(24, GooseState.entries.size)
        for (s in GooseState.entries) {
            val f0 = GooseKingFrames.render(s, 0.2f)
            assertEquals(576, f0.size)
            assertTrue("${s.name} must have lit pixels", f0.any { it.toInt() in 1..4 })
            assertTrue("${s.name} values within 0..4", f0.all { it.toInt() in 0..4 })
            assertTrue(GooseKingFrames.quoteRes(s) != 0)
            assertTrue(GooseKingFrames.badgeRes(s) != 0)
        }
        assertArrayEquals(GooseKingFrames.render(GooseState.Off, 0.0f), GooseKingFrames.render(GooseState.Off, 5.0f))
        assertFalse(GooseKingFrames.render(GooseState.Run, 0.0f).contentEquals(GooseKingFrames.render(GooseState.Run, 0.25f)))
        assertTrue(GooseKingFrames.render(GooseState.Failed, 0.1f).any { it == 4.toByte() })
        assertEquals(GooseState.Run, GooseState.fromVerb(Act.Verb.Run))
        assertEquals(GooseState.SearchWeb, GooseState.fromVerb(Act.Verb.SearchWeb))
    }
}
