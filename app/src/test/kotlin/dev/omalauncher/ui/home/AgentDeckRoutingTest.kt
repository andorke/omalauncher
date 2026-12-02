package dev.omalauncher.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentDeckRoutingTest {
    @Test fun agentDeckActiveExcludesFacePagesNonHomePagesAndOpenDrawer() {
        assertTrue(isAgentDeckActive(true, faceShowing = false, activePage = 1, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(false, faceShowing = false, activePage = 1, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(true, faceShowing = true, activePage = 0, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(true, faceShowing = false, activePage = 2, homePage = 1, panelShown = false))
        assertFalse(isAgentDeckActive(true, faceShowing = false, activePage = 1, homePage = 1, panelShown = true))
    }
}
