package dev.omalauncher.theme

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.max

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class DotFieldAgslRenderer {
    private val shader = RuntimeShader(AGSL_SOURCE)
    private val brush = ShaderBrush(shader)

    fun draw(
        scope: DrawScope,
        spacingPx: Float,
        radiusPx: Float,
        modShiftPx: Float,
        bg: Color,
        fg: Color,
        sig: Color,
        ripples: List<DotRipple>,
        nowNanos: Long,
    ) {
        val w = scope.size.width.coerceAtLeast(1f)
        val h = scope.size.height.coerceAtLeast(1f)
        val maxDim = max(w, h)
        val bandWidth = (maxDim * 0.12f).coerceAtLeast(1f)
        shader.setFloatUniform("uSize", w, h)
        shader.setFloatUniform("uSpacing", spacingPx)
        shader.setFloatUniform("uRadius", radiusPx)
        shader.setFloatUniform("uShift", modShiftPx)
        shader.setFloatUniform("uBg", bg.red, bg.green, bg.blue, bg.alpha)
        shader.setFloatUniform("uFg", fg.red, fg.green, fg.blue, fg.alpha)
        shader.setFloatUniform("uSig", sig.red, sig.green, sig.blue, sig.alpha)
        shader.setFloatUniform("uBandWidth", bandWidth)

        var active = 0
        for (i in 0 until 4) {
            val rp = ripples.getOrNull(i)
            val ageNs = if (rp != null) nowNanos - rp.startNanos else -1L
            if (rp != null && ageNs in 0L until DotFieldGeometry.RIPPLE_DURATION_NS) {
                val progress = ageNs.toFloat() / DotFieldGeometry.RIPPLE_DURATION_NS
                val ox = rp.originX * w
                val oy = rp.originY * h
                val waveR = progress * maxDim * 1.45f
                val fade = (1f - progress).coerceIn(0f, 1f)
                shader.setFloatUniform("uRipple$active", ox, oy, waveR, fade)
                active++
            }
        }
        for (i in active until 4) {
            shader.setFloatUniform("uRipple$i", 0f, 0f, -1000f, 0f)
        }
        shader.setIntUniform("uRippleCount", active)
        scope.drawRect(brush = brush)
    }

    companion object {
        internal const val AGSL_SOURCE =
            """
            uniform float2 uSize;
            uniform float uSpacing;
            uniform float uRadius;
            uniform float uShift;
            uniform float4 uBg;
            uniform float4 uFg;
            uniform float4 uSig;
            uniform float uBandWidth;
            uniform int uRippleCount;
            uniform float4 uRipple0;
            uniform float4 uRipple1;
            uniform float4 uRipple2;
            uniform float4 uRipple3;

            float rippleEnergy(float2 p, float4 r, float bw) {
                float d = length(p - r.xy);
                return clamp(1.0 - abs(d - r.z) / bw, 0.0, 1.0) * r.w;
            }

            half4 main(float2 fragCoord) {
                float2 shifted = float2(fragCoord.x - uShift, fragCoord.y);
                float2 cell = floor(shifted / uSpacing);
                float2 center = (cell + 0.5) * uSpacing;
                float dist = length(shifted - center);

                float2 screenPos = float2(center.x + uShift, center.y);
                float2 norm = clamp(screenPos / max(uSize, float2(1.0)), 0.0, 1.0);
                float2 centered = (norm - 0.5) * 2.0;
                float vig = clamp(0.21 - length(centered) * 0.11, 0.06, 0.22);

                float boost = 0.0;
                if (uRippleCount > 0) boost = max(boost, rippleEnergy(screenPos, uRipple0, uBandWidth));
                if (uRippleCount > 1) boost = max(boost, rippleEnergy(screenPos, uRipple1, uBandWidth));
                if (uRippleCount > 2) boost = max(boost, rippleEnergy(screenPos, uRipple2, uBandWidth));
                if (uRippleCount > 3) boost = max(boost, rippleEnergy(screenPos, uRipple3, uBandWidth));

                float radius = uRadius * (1.0 + boost * 0.85);
                float aa = 1.0 - smoothstep(radius - 0.75, radius + 0.75, dist);
                float useSig = step(0.04, boost);
                float3 dotRgb = mix(uFg.rgb, uSig.rgb, useSig);
                float dotAlpha = mix(vig, min(0.95, 0.24 + boost * 0.72), useSig) * aa;

                float outA = dotAlpha + uBg.a * (1.0 - dotAlpha);
                float3 premul = dotRgb * dotAlpha + uBg.rgb * uBg.a * (1.0 - dotAlpha);
                return half4(premul, outA);
            }
            """
    }
}
