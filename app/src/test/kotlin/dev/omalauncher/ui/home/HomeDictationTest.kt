package dev.omalauncher.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.omalauncher.voice.DictationDraft
import dev.omalauncher.voice.HomeVoiceEntry
import dev.omalauncher.voice.HomeVoiceRoute
import dev.omalauncher.voice.homeVoiceRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDictationTest {
    @Test fun voiceLightRejectsNoiseAndSettlesAtTheSameSpeedAcrossDisplays() {
        for (noise in listOf(-1f, 0f, .07f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, dictationStrength(noise), 0f)
        }
        assertTrue(dictationStrength(.11f) in .1f.. .4f)
        assertEquals(1f, dictationStrength(1.5f), 0f)
        for (hz in listOf(60, 90, 120)) {
            var value = 0f
            repeat(hz / 15) { value = advanceDictationLight(value, 1f, 1000f / hz) }
            assertEquals(.938f, value, .003f)
            repeat(hz / 5) { value = advanceDictationLight(value, 0f, 1000f / hz) }
            assertEquals(.084f, value, .003f)
            repeat(hz) { value = advanceDictationLight(value, 0f, 1000f / hz) }
            assertEquals(0f, value, 0f)
        }
    }

    @Test fun sendIconStaysReadableWhileSpeechEnablesSending() {
        val accents = listOf(
            Color(0xFFCAB6FF), Color(0xFF594095), Color(0xFF777777), Color(0xFF757575),
            Color.White, Color.Black, Color.Red, Color.Green, Color.Blue,
        )
        for (accent in accents) {
            for (foreground in listOf(Color(0xFF191721), Color.White, accent)) {
                val palette = sendPalette(accent, foreground)
                val ink = palette.ink.luminance() + .05f
                assertEquals(1f, palette.ink.alpha, 0f)
                assertEquals(accent, palette.active)
                assertFalse(palette.waiting == palette.active)
                for (frame in 0..20) {
                    val fill = lerp(palette.waiting, palette.active, frame / 20f)
                    val surface = fill.luminance() + .05f
                    assertEquals(1f, fill.alpha, 0f)
                    assertTrue("accent=$accent frame=$frame", maxOf(surface, ink) / minOf(surface, ink) >= 4.5f)
                }
            }
        }
    }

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
