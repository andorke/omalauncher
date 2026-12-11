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
}
