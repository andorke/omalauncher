package dev.omalauncher.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class IconMaskTest {
    @Test fun dotMatrixMaskPreservesEmptyAndConvertsSolidSquareToDiscreteDots() {
        val size = 44
        val empty = ByteArray(size * size)
        assertTrue(dotMatrixMask(empty, size, size, 11).all { it == 0.toByte() })

        val solid = ByteArray(size * size) { 0xFF.toByte() }
        val dotted = dotMatrixMask(solid, size, size, 11)
        val lit = dotted.count { (it.toInt() and 0xFF) >= 128 }
        assertTrue("center of cells lit", lit > 0)
        assertTrue("gaps between dots stay unlit", lit < size * size / 2)
    }
}
