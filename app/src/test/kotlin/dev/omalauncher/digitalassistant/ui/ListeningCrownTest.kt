package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.voice.live.VoiceBands
import dev.omalauncher.voice.live.VoiceMeter
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ListeningCrownTest {
    private val quiet = VoiceBands.Quiet

    @Test fun fourStretchTicketsOneBeakAndNoRerollOnBargeIn() {
        assertEquals(4, (0 until 5).count { CrownMove.pick(it) == CrownMove.Taffy })
        for (hz in listOf(30, 60, 90, 120)) {
            val crown = ListeningCrown()
            crown.begin(CrownMove.Hiccup)
            fun run(frames: Int, speech: Boolean, busy: Boolean = false) {
                repeat(frames) { crown.step(1f / hz, speech, busy, quiet) }
            }
            run(hz, true)
            assertEquals(1f, crown.open, 0f)
            run(hz / 5, false)
            assertEquals(1f, crown.open, 0f)
            run(hz / 3, false)
            val midway = crown.open
            assertTrue(midway in .1f.. .96f)
            run(1, true)
            assertTrue(abs(crown.open - midway) < .09f)
            run(hz, true)
            assertEquals(CrownMove.Hiccup, crown.move)
            crown.reset(keepMove = true)
            assertEquals(0f, crown.open, 0f)
            run(hz, true)
            assertEquals(CrownMove.Hiccup, crown.move)
            run(hz / 3, false, true)
            assertEquals(0f, crown.open, 0f)
            assertNull(crown.move)
            crown.begin(CrownMove.Taffy)
            run(hz, true)
            run(hz * 2, false)
            assertEquals(0f, crown.open, 0f)
            assertNull(crown.move)
        }
    }

    @Test fun theMicrophoneMeasuresThreeBandsAndClearsWithoutAffectingPcm() {
        val meter = VoiceMeter()
        for ((index, hz) in listOf(145, 740, 4100).withIndex()) {
            val bytes = ByteArray(960)
            repeat(480) { i ->
                val sample = (1700 * sin(i * Math.PI * hz / 12000)).toInt()
                bytes[i * 2] = sample.toByte()
                bytes[i * 2 + 1] = (sample shr 8).toByte()
            }
            val original = bytes.copyOf()
            meter.accept(bytes)
            assertArrayEquals(original, bytes)
            val levels = with(meter.bands) { listOf(low, mid, high) }
            assertEquals(index, levels.indices.maxBy { levels[it] })
            assertTrue(levels.all { it in 0f..1f })
        }
        meter.clear()
        assertEquals(quiet, meter.bands)
        meter.accept(byteArrayOf(12))
        meter.accept(ByteArray(960))
        assertEquals(quiet, meter.bands)
    }

    @Test fun noMotionNoInputAndNoOffPanelCoordinates() {
        for (move in CrownMove.entries) for (side in listOf(-1f, 1f)) {
            val crown = ListeningCrown()
            crown.place(150f, 0f, 300f, 142f, 1f)
            crown.begin(move)
            repeat(145) { frame ->
                crown.step(1f / 60, frame < 62 || frame in 91..111, false, VoiceBands(1f, .8f, .9f))
                if (crown.open > 0f) {
                    crown.prepare(frame / 60f, side, 150f - 87f * side, 51f, 4.65f)
                    for (x in -2..2) for (row in 0..if (x % 2 == 0) 2 else 1) {
                        crown.point(x, row, 150f - 115f * side + side * x * 4.65f, 38f - row * 4.65f)
                    }
                    crown.fit()
                    assertEquals(13, crown.count)
                    for (i in 0 until 13) {
                        assertTrue(crown.xy[2 * i] in 0f..300f)
                        assertTrue(crown.xy[2 * i + 1] in 0f..84f)
                    }
                }
            }
            crown.reset()
            assertEquals(0f, crown.open, 0f)
            assertNull(crown.move)
        }
    }
}
