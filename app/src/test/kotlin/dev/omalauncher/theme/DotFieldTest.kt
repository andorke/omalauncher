package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DotFieldTest {
    @Test fun dotFieldVignetteBoundedAndShockwaveDecaysToZero() {
        val center = DotFieldGeometry.dotAlpha(0.5f, 0.5f)
        val corner = DotFieldGeometry.dotAlpha(0f, 0f)
        assertTrue(center in 0.07f..0.24f)
        assertTrue(corner in 0.05f..center)

        val ripple = DotRipple(0.5f, 0.9f, startNanos = 0L)
        val mid = DotFieldGeometry.rippleBoost(540f, 1050f, 1080f, 2400f, ripple, nowNanos = 180_000_000L)
        val expired = DotFieldGeometry.rippleBoost(540f, 1050f, 1080f, 2400f, ripple, nowNanos = 700_000_000L)
        assertTrue(mid > 0f)
        assertEquals(0f, expired, 0.0001f)
    }

    @Test fun agslShaderDefinesRequiredUniformsAndMainEntry() {
        val src = DotFieldAgslRenderer.AGSL_SOURCE
        for (token in listOf("uSize", "uSpacing", "uRadius", "uShift", "uBg", "uFg", "uSig", "uRippleCount", "uRipple0", "uRipple3", "half4 main(float2 fragCoord)")) {
            assertTrue("missing $token", token in src)
        }
    }
}
