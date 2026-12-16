package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginNoticeTest {
    @Test
    fun agentLoginAndConnectionErrorsStaySeparate() {
        assertTrue(VoiceSession.needsLogin("Authentication required"))
        assertTrue(VoiceSession.needsLogin("Not logged in - Please run /login"))
        assertTrue(VoiceSession.needsLogin("Sign in with ChatGPT"))
        assertFalse(VoiceSession.needsLogin("Network is unreachable"))
    }

    @Test
    fun expiredAccountsOfferLoginWithoutMislabelingProxyErrors() {
        for (error in listOf("Not signed in", "You are not logged in", "HTTP 401 Unauthorized", "Your session has expired")) {
            assertTrue(error, VoiceSession.needsLogin(error))
        }
        for (error in listOf("HTTP 407 Proxy Authentication Required", "Invalid proxy credentials", "Catalog index unavailable", "You are signed in", "Logged in successfully")) {
            assertFalse(error, VoiceSession.needsLogin(error))
        }
        val error = "Proxy authentication required"
        assertEquals(error, VoiceSession.failure(error, "Please log in to your account"))
    }

    @Test
    fun hermesWithoutAProviderOffersToLogIn() {
        val said = "⚠️ Hermes is not connected to any AI provider yet. Run `hermes model` to pick one.\n\nThen ask again."
        val notice = VoiceSession.failure("admitted_turn_failed", said)
        assertEquals("⚠️ Hermes is not connected to any AI provider yet.", notice)
        assertTrue(VoiceSession.needsLogin(notice))
    }

    @Test
    fun anErrorThatSaysSoItselfStays() {
        assertEquals("Not logged in · Please run /login", VoiceSession.failure("Not logged in · Please run /login", "anything"))
    }

    @Test
    fun anOrdinaryReplyDoesNotReplaceTheError() {
        assertEquals("rate limited", VoiceSession.failure("rate limited", "I started on the widget."))
        assertEquals("admitted_turn_failed", VoiceSession.failure("admitted_turn_failed", ""))
        assertFalse(VoiceSession.needsLogin("rate limited"))
    }
}
