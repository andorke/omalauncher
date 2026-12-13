package dev.omalauncher.digitalassistant.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitalAssistantUiTest {
    @Test
    fun focusSyncWaitsUntilTargetTextLayoutArrives() = runBlocking {
        val sync = TextInputFocusSync()
        sync.onTextLaidOut("привет")
        var focused = false
        val waiter = async {
            sync.awaitLayoutFor("привет мир")
            focused = true
        }
        assertFalse(focused)
        sync.onTextLaidOut("привет мир")
        waiter.await()
        assertTrue(focused)
    }

    @Test
    fun dictationTapGatePreservesFirstTapAndBlocksDuringActiveTurn() {
        val gate = DictationFieldTapGate()
        var tookFromDictation = false

        gate.dictationActive = true
        gate.activeTurn = false
        val consumeDuringDictation = gate.onFieldDown { tookFromDictation = true }
        assertFalse(consumeDuringDictation)
        assertTrue(tookFromDictation)

        tookFromDictation = false
        gate.activeTurn = true
        val consumeDuringWorking = gate.onFieldDown { tookFromDictation = true }
        assertTrue(consumeDuringWorking)
        assertFalse(tookFromDictation)
    }

    @Test
    fun coilsOnlyGrowWithLiveTasksAndClipToWholeTouchTargets() {
        for (n in 1..6) {
            val height = CoilLayout.height(n, false)
            org.junit.Assert.assertEquals(n * CoilLayout.pitch.toFloat(), CoilLayout.stripHeight(n, height.toFloat()), .01f)
            org.junit.Assert.assertTrue(CoilLayout.pitch >= 48)
            org.junit.Assert.assertTrue(CoilLayout.height(n, true) >= height)
        }
        org.junit.Assert.assertEquals(148f, CoilLayout.stripHeight(6, 266f), .01f)
        org.junit.Assert.assertEquals(0f, CoilLayout.stripHeight(6, 20f), .01f)
        org.junit.Assert.assertTrue(CoilLayout.compactHeight - CoilLayout.buttonHeight - CoilLayout.buttonBottom >= 85)
    }

    @Test
    fun coilPreviewKeepsItsIdAndFallsBackToAdjacentTask() {
        val tasks = List(3) { dev.omalauncher.system.devicecontrol.DeviceSessionUiState(sessionId = "s$it", currentPackage = "mail") }
        val ui = dev.omalauncher.system.devicecontrol.DeviceControlUiState(tasks, "s1")
        val ids = tasks.map { it.sessionId }
        org.junit.Assert.assertEquals("s1", tasks.reversed().adjacentScreen(ui.focusedSessionId, ids)?.sessionId)
        org.junit.Assert.assertEquals("s2", tasks.filterNot { it.sessionId == "s1" }.adjacentScreen(ui.focusedSessionId, ids)?.sessionId)
        org.junit.Assert.assertNull(tasks.take(0).adjacentScreen(ui.focusedSessionId, ids))
    }
}
