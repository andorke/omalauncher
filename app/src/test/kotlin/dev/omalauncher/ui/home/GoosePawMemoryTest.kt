package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoosePawMemoryTest {
    @Test fun rightFootTipsCarryThreeDifferentMarks() {
        val marked = Goose3DModel.voxels.filter { it.pawMark != null }
        assertEquals(listOf(GoosePawMark.Heart, GoosePawMark.Petya2d, GoosePawMark.Rip), marked.map { it.pawMark })
        assertTrue(marked.all { it.part == Goose3DPart.FootR && it.role == Goose3DColorRole.FootTip })
        assertTrue(marked[0].x3 < marked[1].x3 && marked[1].x3 < marked[2].x3)
    }

    @Test fun pooledMarkIsCopiedAndReset() {
        val source = ProjectedSphere().apply {
            pawMark = GoosePawMark.Petya2d
            pawAlpha = .8f
            pawAngle = .2f
        }
        val target = ProjectedSphere()
        target.copyFrom(source)
        assertEquals(source.pawMark, target.pawMark)
        assertEquals(source.pawAlpha, target.pawAlpha, 0f)
        assertEquals(source.pawAngle, target.pawAngle, 0f)
        target.copyFrom(ProjectedSphere())
        assertEquals(null, target.pawMark)
        assertEquals(0f, target.pawAlpha, 0f)
        assertEquals(0f, target.pawAngle, 0f)
    }

    @Test fun marksFadeWithReachAndAreHiddenOnTheBackAndIn2d() {
        assertEquals(0f, goosePawMemoryAlpha(0f, 1f, 0f), 0f)
        assertEquals(0f, goosePawMemoryAlpha(.69f, 1f, 0f), 0f)
        assertEquals(1f, goosePawMemoryAlpha(1f, 1f, 0f), 0f)
        assertEquals(0f, goosePawMemoryAlpha(1f, -1f, 0f), 0f)
        assertEquals(0f, goosePawMemoryAlpha(1f, 0f, 0f), 0f)
        assertEquals(0f, goosePawMemoryAlpha(1f, 1f, .1f), 0f)
        assertTrue(goosePawMemoryAlpha(.82f, 1f, 0f) in .1f..0.9f)
        var previous = 0f
        for (frame in 0..100) {
            val alpha = goosePawMemoryAlpha(frame / 100f, 1f, 0f)
            assertTrue(alpha >= previous)
            previous = alpha
        }
    }
}
