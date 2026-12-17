package dev.omalauncher.digitalassistant.ui

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitalAssistantUiTest {
    @Test fun sideArrowNeverTakesThePlaybackStopSlot() {
        assertTrue(hasDeckArrowRoom(side = false, speaking = true, heightDp = 80f))
        assertFalse(hasDeckArrowRoom(side = true, speaking = false, heightDp = 127f))
        assertTrue(hasDeckArrowRoom(side = true, speaking = false, heightDp = 128f))
        assertFalse(hasDeckArrowRoom(side = true, speaking = true, heightDp = 215f))
        assertTrue(hasDeckArrowRoom(side = true, speaking = true, heightDp = 216f))
    }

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
    fun coilTopIsIndependentOfSessionCountAndKeepsAWholeRowReachable() {
        for (space in listOf(300f, 520f, 880f)) {
            for (fraction in listOf(.1f, .5f, .95f)) {
                val top = CoilLayout.top(fraction * 930f, 48f, space + 48f)
                for (n in 1..6) {
                    val h = minOf(CoilLayout.height(n, false).toFloat(), space + 48f - top)
                    val center = top + h * .5f
                    org.junit.Assert.assertEquals(top + 69f, center - CoilLayout.extension(h), .01f)
                    org.junit.Assert.assertTrue(CoilLayout.stripHeight(n, h) >= 74f)
                    org.junit.Assert.assertTrue(top >= 48f && top + h <= space + 48f)
                }
            }
        }
    }

    @Test
    fun coilsOnlyGrowWithLiveTasksAndClipToWholeTouchTargets() {
        for (n in 1..7) {
            val height = CoilLayout.height(n, false)
            val top = CoilLayout.top(710f, 35f, 790f, panelHeight = height.toFloat())
            org.junit.Assert.assertTrue(top >= 35f && top + height <= 790f)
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

    @Test fun compactCounterOpensInPlaceAndStaysInsideTheVisiblePanel() {
        org.junit.Assert.assertEquals(172, CoilLayout.compactHeight)
        val center = CoilLayout.counterTop(CoilLayout.compactHeight.toFloat()).toInt() + CoilLayout.buttonHeight / 2
        org.junit.Assert.assertEquals(129, center)
        assertTrue(kotlin.math.abs(center - (CoilLayout.head + CoilLayout.pitch / 2)) <= 2)
        assertTrue(CoilLayout.buttonHeight >= 48)
        for (height in listOf(54f, 78f, 158f, 172f, 340f)) {
            val button = CoilLayout.counterTop(height)
            assertTrue(button >= 0f && button + CoilLayout.buttonHeight <= height)
        }
        for (height in listOf(172f, 260f, 508f)) {
            val top = CoilLayout.top(700f, 42f, 600f, false, height)
            assertTrue(top >= 42f && top + height <= 600f)
        }
    }
}
