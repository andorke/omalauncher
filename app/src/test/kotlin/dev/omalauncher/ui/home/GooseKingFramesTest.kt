package dev.omalauncher.ui.home

import dev.omalauncher.voice.Act
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GooseKingFramesTest {
    @Test fun fiveTapsGiveFiveLivingPosesAndReturnToTheCurrentState() {
        var reaction = GoosePoke.entries.last()
        val poses = mutableSetOf<List<Byte>>()
        for (index in 0 until 5) {
            reaction = reaction.next()
            val pose = GooseKingFrames.render(GooseState.Ready, 2f, pokeElapsedSec = .45f, poke = reaction)
            assertTrue(poses.add(pose.toList()))
            assertTrue(pose.count { it == GooseKingFrames.FG } > 30)
            assertFalse(pose.contentEquals(
                GooseKingFrames.render(GooseState.Ready, 2f, pokeElapsedSec = .14f, poke = reaction),
            ))
        }
        assertEquals(GoosePoke.entries.first(), reaction.next())
        assertTrue(GooseKingFrames.render(GooseState.Run, 2f).contentEquals(
            GooseKingFrames.render(GooseState.Run, 2f, pokeElapsedSec = 2f, poke = reaction),
        ))
    }

    @Test fun everyGooseStateProducesValid24x24MatrixAndLivingCalmTransitions() {
        assertEquals(24, GooseState.entries.size)
        for (s in GooseState.entries) {
            val f0 = GooseKingFrames.render(s, 0.2f)
            assertEquals(576, f0.size)
            assertTrue("${s.name} must have lit pixels", f0.any { it.toInt() in 1..6 })
            assertTrue("${s.name} values within 0..6", f0.all { it.toInt() in 0..6 })
            assertTrue(GooseKingFrames.quoteRes(s) != 0)
            assertTrue(GooseKingFrames.badgeRes(s) != 0)
        }
        assertFalse(GooseKingFrames.render(GooseState.Ready, 0.2f).contentEquals(GooseKingFrames.render(GooseState.Ready, 3.2f)))
        assertFalse(GooseKingFrames.render(GooseState.Ready, 3.2f).contentEquals(GooseKingFrames.render(GooseState.Ready, 8.7f)))
        assertFalse(GooseKingFrames.render(GooseState.Done, 3.2f).contentEquals(GooseKingFrames.render(GooseState.Done, 8.7f)))
        assertFalse(GooseKingFrames.render(GooseState.Off, 0.0f).contentEquals(GooseKingFrames.render(GooseState.Off, 1.0f)))
        assertTrue(GooseKingFrames.isCalmPhase(GooseState.Done, 4.0f))
        assertFalse(GooseKingFrames.isCalmPhase(GooseState.Done, 0.5f))
        assertFalse(GooseKingFrames.render(GooseState.Run, 0.0f).contentEquals(GooseKingFrames.render(GooseState.Run, 0.25f)))
        assertTrue(GooseKingFrames.render(GooseState.Failed, 0.1f).any { it == GooseKingFrames.ERROR })
        assertTrue(GooseKingFrames.render(GooseState.Ready, 0.1f).any { it == GooseKingFrames.CROWN })
        assertTrue(GooseKingFrames.render(GooseState.Ready, 0.1f).any { it == GooseKingFrames.BEAK })
        assertEquals(GooseState.Run, GooseState.fromVerb(Act.Verb.Run))
        assertEquals(GooseState.SearchWeb, GooseState.fromVerb(Act.Verb.SearchWeb))
    }
}
