package dev.omalauncher.ui

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NothingMotionPolicyTest {
    @Test fun reduceMotionCollapsesSpecsToSnap() {
        assertTrue(MotionSpecs.floatSpec(MotionSpecs.HomeReturnSpring, reduceMotion = true) is SnapSpec)
        assertTrue(MotionSpecs.floatSpec(MotionSpecs.HomeReturnSpring, reduceMotion = false) is SpringSpec)
        assertTrue(MotionSpecs.colorSpec(reduceMotion = true) is SnapSpec)
        assertTrue(MotionSpecs.colorSpec(reduceMotion = false) is TweenSpec)
    }

    @Test fun staggerDelayRespectsBudgetAndReduceMotion() {
        assertEquals(0, MotionSpecs.staggerDelayMs(0, reduceMotion = false))
        assertEquals(22, MotionSpecs.staggerDelayMs(1, reduceMotion = false))
        assertEquals(132, MotionSpecs.staggerDelayMs(6, reduceMotion = false))
        assertTrue(MotionSpecs.staggerDelayMs(20, reduceMotion = false) <= MotionSpecs.StaggerBudgetMs)
        assertEquals(0, MotionSpecs.staggerDelayMs(4, reduceMotion = true))
    }
}
