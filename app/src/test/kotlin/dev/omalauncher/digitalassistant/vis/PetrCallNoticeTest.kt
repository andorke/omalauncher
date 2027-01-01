package dev.omalauncher.digitalassistant.vis

import dev.omalauncher.R
import org.junit.Assert.*
import org.junit.Test

class PetrCallNoticeTest {
    @Test fun personalUnmuteDoesNotGrantDeckAccessOrToggleTwice() {
        assertTrue(CallCommand.Unmute.allowed(muted = true, unlocked = false, handsFree = true))
        assertFalse(CallCommand.Unmute.allowed(muted = false, unlocked = false, handsFree = true))
        assertFalse(CallCommand.Open.allowed(muted = true, unlocked = false, handsFree = true))
    }

    @Test fun intentRequestsOneStateAndCannotToggleBackOrResumeWhileLocked() {
        assertTrue(CallCommand.Mute.allowed(muted = false, unlocked = true))
        assertFalse(CallCommand.Mute.allowed(muted = true, unlocked = true))
        assertTrue(CallCommand.Unmute.allowed(muted = true, unlocked = true))
        assertFalse(CallCommand.Unmute.allowed(muted = false, unlocked = true))
        assertFalse(CallCommand.Unmute.allowed(muted = true, unlocked = false))
        assertFalse(CallCommand.Open.allowed(muted = false, unlocked = false))
        assertTrue(CallCommand.End.allowed(muted = true, unlocked = false))
    }

    @Test fun requestTakesPriorityWithoutLosingMuteAndNeverEmbedsTaskText() {
        fun state(ready: Boolean = true, muted: Boolean = false, waiting: Boolean = false, working: Boolean = false) =
            callNoticeState(ready, muted, waiting, working)
        assertEquals(R.string.petr_call_connecting, state(ready = false).text)
        assertEquals(R.string.goose_quote_ready, state().text)
        assertEquals(R.string.goose_quote_working, state(working = true).text)
        assertEquals(R.string.petr_call_muted, state(muted = true, working = true).text)
        val question = state(muted = true, waiting = true, working = true)
        assertEquals(R.string.petr_call_question, question.text)
        assertEquals(CallCommand.Unmute, question.microphone)
        assertEquals(CallCommand.Mute, state().microphone)
        assertEquals(question, state(muted = true, waiting = true))
    }
}
