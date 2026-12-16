package dev.omalauncher.ui.home

import dev.omalauncher.voice.HomeVoiceEntry
import dev.omalauncher.voice.HomeVoiceRoute
import dev.omalauncher.voice.homeVoiceRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDictationTest {
    @Test fun tapAndRailDictateEvenForConversationalAgents() {
        for (canTalk in listOf(false, true)) {
            assertEquals(HomeVoiceRoute.Dictate, homeVoiceRoute(HomeVoiceEntry.Mic, canTalk))
            assertEquals(HomeVoiceRoute.Compose, homeVoiceRoute(HomeVoiceEntry.Shortcut, canTalk))
            assertEquals(HomeVoiceRoute.Edit, homeVoiceRoute(HomeVoiceEntry.Widget, canTalk))
        }
    }

    @Test fun restoringConversationPreservesLegacyRoutes() {
        for (entry in HomeVoiceEntry.entries) {
            assertEquals(HomeVoiceRoute.Conversation, homeVoiceRoute(entry, true, true))
        }
        assertEquals(HomeVoiceRoute.Dictate, homeVoiceRoute(HomeVoiceEntry.Mic, false, true))
        assertEquals(HomeVoiceRoute.Conversation, homeVoiceRoute(HomeVoiceEntry.Shortcut, false, true))
    }

    @Test fun speechReplacesOnlyTheSelectionAndSpacesWords() {
        val input = DictationDraft("one two three", 7, 4)
        assertEquals("one 2 three", input.insert("2").text)
        assertEquals(5, input.insert("2").cursor)
        assertEquals("one two three", input.insert("  ").text)
        assertEquals("one two", DictationDraft("one", 3, 3).insert("two").text)
        assertEquals("one two!", DictationDraft("one!", 3, 3).insert("two").text)
        assertEquals("one, two", DictationDraft("one", 3, 3).insert(", two").text)
    }

    @Test fun finalWordMustBeConfirmedAndSubmittedOnlyOnce() {
        val recording = DictationTurn()
        assertFalse(recording.finish(send = true, spoken = "  "))
        assertTrue(recording.finish(send = true, spoken = "two"))
        assertFalse(recording.finish(send = true, spoken = "two"))
        assertTrue(recording.takeSend("two three", review = false))
        assertFalse(recording.takeSend("two three", review = false))
    }

    @Test fun stoppedPreviewIsEditableAndRequiresAnotherExplicitTapToSend() {
        val turn = DictationTurn()
        assertTrue(turn.finish(false, "early"))
        turn.savePreview("before early")
        assertTrue(turn.saving)
        assertFalse(turn.sending)
        assertEquals("before early", turn.preview)
        turn.requestFinalSend()
        assertTrue(turn.sending)
        assertTrue(turn.takeSend("early words", false))
        turn.requestFinalSend()
        assertFalse(turn.takeSend("early words", false))
    }

    @Test fun stopCancelErrorAndLateResultCannotSend() {
        val stop = DictationTurn()
        assertTrue(stop.finish(false, "now"))
        assertFalse(stop.finish(true, "now"))
        assertFalse(stop.takeSend("later", false))
        for (reason in listOf("empty", "review", "cancel")) {
            val turn = DictationTurn()
            turn.finish(true, "part")
            if (reason == "cancel") turn.revoke()
            assertFalse(turn.takeSend(if (reason == "empty") "" else "final", reason == "review"))
            assertFalse(turn.takeSend("late", false))
        }
    }
}
