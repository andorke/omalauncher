package dev.omalauncher.system.devicecontrol.overlay

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.SweepGradient
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Display
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import dev.omalauncher.system.devicecontrol.OverlayPalette
import dev.omalauncher.system.devicecontrol.OverlayPhase
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class PhaseTargets(
    val fade: Float,
    val warm: Float,
    val beam: Float,
    val triggerBurst: Boolean = false,
)

data class PaletteStops(
    val c1: FloatArray,
    val c2: FloatArray,
    val c3: FloatArray,
    val c4: FloatArray,
)

object GeminiEdgeShaders {
    const val BURST_DURATION_SEC = 0.90f
    const val EXIT_DURATION_SEC = 0.35f
    const val STOP_FADE_THRESHOLD = 0.005f

    private val auroraC1 = floatArrayOf(0.259f, 0.522f, 0.957f)
    private val auroraC2 = floatArrayOf(0.000f, 0.824f, 1.000f)
    private val auroraC3 = floatArrayOf(0.608f, 0.318f, 0.878f)
    private val auroraC4 = floatArrayOf(1.000f, 0.420f, 0.616f)

    fun targetsFor(phase: OverlayPhase): PhaseTargets =
        when (phase) {
            OverlayPhase.Idle -> PhaseTargets(fade = 0f, warm = 0f, beam = 0f)
            OverlayPhase.Invocation -> PhaseTargets(fade = 1f, warm = 0f, beam = 0.55f, triggerBurst = true)
            OverlayPhase.Processing -> PhaseTargets(fade = 1f, warm = 0f, beam = 1.0f)
            OverlayPhase.Acting -> PhaseTargets(fade = 1f, warm = 0f, beam = 0.85f)
            OverlayPhase.AwaitingUser -> PhaseTargets(fade = 1f, warm = 1f, beam = 0.40f)
            OverlayPhase.Manual -> PhaseTargets(fade = 0.44f, warm = 0f, beam = 0.24f)
            OverlayPhase.Exit -> PhaseTargets(fade = 0f, warm = 0f, beam = 0f)
        }

    fun resolvePalette(
        palette: OverlayPalette,
        themeAccentRgb: FloatArray,
    ): PaletteStops {
        if (palette == OverlayPalette.Aurora) {
            return PaletteStops(
                c1 = auroraC1.copyOf(),
                c2 = auroraC2.copyOf(),
                c3 = auroraC3.copyOf(),
                c4 = auroraC4.copyOf(),
            )
        }
        val base =
            if (themeAccentRgb.size >= 3) {
                floatArrayOf(
                    themeAccentRgb[0].coerceIn(0f, 1f),
                    themeAccentRgb[1].coerceIn(0f, 1f),
                    themeAccentRgb[2].coerceIn(0f, 1f),
                )
            } else {
                floatArrayOf(0.478f, 0.635f, 0.969f)
            }
        val bright =
            floatArrayOf(
                (base[0] * 0.72f + 0.28f).coerceIn(0f, 1f),
                (base[1] * 0.75f + 0.25f).coerceIn(0f, 1f),
                (base[2] * 0.80f + 0.20f).coerceIn(0f, 1f),
            )
        val companion =
            floatArrayOf(
                (base[2] * 0.75f + base[0] * 0.25f).coerceIn(0f, 1f),
                (base[0] * 0.55f + base[1] * 0.45f).coerceIn(0f, 1f),
                (base[1] * 0.35f + base[2] * 0.65f).coerceIn(0f, 1f),
            )
        val soft =
            floatArrayOf(
                (base[0] * 0.60f + 0.40f).coerceIn(0f, 1f),
                (base[1] * 0.65f + 0.35f).coerceIn(0f, 1f),
                (base[2] * 0.70f + 0.30f).coerceIn(0f, 1f),
            )
        return PaletteStops(c1 = base, c2 = bright, c3 = companion, c4 = soft)
    }

    fun rgbToColor(
        rgb: FloatArray,
        warm: Float = 0f,
        alpha: Float = 1f,
    ): Int {
        val w = warm.coerceIn(0f, 1f)
        val r = (rgb[0] * (1f - w) + 1.00f * w).coerceIn(0f, 1f)
        val g = (rgb[1] * (1f - w) + 0.66f * w).coerceIn(0f, 1f)
        val b = (rgb[2] * (1f - w) + 0.16f * w).coerceIn(0f, 1f)
        return Color.argb(
            (alpha.coerceIn(0f, 1f) * 255f).roundToInt(),
            (r * 255f).roundToInt(),
            (g * 255f).roundToInt(),
            (b * 255f).roundToInt(),
        )
    }

    val AGSL_SOURCE: String =
        """
        uniform float2 uRes;
        uniform float uTime;
        uniform float uBurstT;
        uniform float uFade;
        uniform float uWarm;
        uniform float uBeamAmt;
        uniform float uIntensity;
        uniform float4 uCorners;
        uniform float3 uC1;
        uniform float3 uC2;
        uniform float3 uC3;
        uniform float3 uC4;

        const float PI = 3.14159265359;
        const float TWO_PI = 6.28318530718;

        float hash21(float2 p) {
            p = fract(p * float2(127.1, 311.7));
            p += dot(p, p + 34.23);
            return fract(p.x * p.y);
        }

        float valueNoise(float2 p) {
            float2 i = floor(p);
            float2 f = fract(p);
            float2 u = f * f * (3.0 - 2.0 * f);
            float a = hash21(i);
            float b = hash21(i + float2(1.0, 0.0));
            float c = hash21(i + float2(0.0, 1.0));
            float d = hash21(i + float2(1.0, 1.0));
            return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
        }

        float2x2 rot2(float a) {
            float s = sin(a);
            float c = cos(a);
            return float2x2(c, -s, s, c);
        }

        float sdRoundedBox(float2 p, float2 halfSize, float4 r) {
            float2 side = (p.x >= 0.0) ? float2(r.y, r.z) : float2(r.x, r.w);
            float rad = (p.y >= 0.0) ? side.y : side.x;
            float2 q = abs(p) - halfSize + rad;
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;
        }

        float appearDisappear(float a, float b, float c, float d, float t) {
            return smoothstep(a, b, t) * (1.0 - smoothstep(c, d, t));
        }

        float3 paletteGrad(float x) {
            float s = fract(x);
            float3 col = mix(uC1, uC2, smoothstep(0.0, 0.33, s));
            col = mix(col, uC3, smoothstep(0.33, 0.66, s));
            col = mix(col, uC4, smoothstep(0.66, 0.88, s));
            col = mix(col, uC1, smoothstep(0.88, 1.0, s));
            float3 amberA = float3(1.00, 0.72, 0.18);
            float3 amberB = float3(0.98, 0.45, 0.14);
            float3 warmCol = mix(amberA, amberB, 0.5 + 0.5 * sin(s * TWO_PI));
            return mix(col, warmCol, uWarm);
        }

        float neuralDots(float2 px, float t) {
            float2 p = rot2(0.785398) * (px / 11.5);
            float2 cell = floor(p);
            float2 local = fract(p) - 0.5;
            float n = valueNoise(cell * 0.32 + float2(t * 0.85, -t * 1.15));
            float r = mix(0.05, 0.24, smoothstep(0.38, 0.88, n));
            float d = length(local);
            float dotMask = 1.0 - smoothstep(r - 0.09, r + 0.06, d);
            float twinkle = smoothstep(0.42, 0.92, valueNoise(cell * 0.65 - float2(0.0, t * 1.9)));
            return dotMask * twinkle;
        }

        half4 main(float2 fragCoord) {
            float2 safeRes = max(uRes, float2(1.0, 1.0));
            float2 uv = fragCoord / safeRes;
            float2 halfSize = safeRes * 0.5;
            float2 centered = fragCoord - halfSize;

            float maxR = min(halfSize.x, halfSize.y);
            float4 corners = clamp(uCorners, float4(0.0), float4(maxR));
            float d = sdRoundedBox(centered, halfSize, corners);
            float distIn = max(-d, 0.0);

            float dpr = max(min(safeRes.x, safeRes.y) / 360.0, 0.5);
            float angle = atan(centered.y, centered.x + 1e-6);
            float angleNorm = (angle + PI) / TWO_PI;

            float pulseRate = uWarm > 0.5 ? 1.8 : 2.2;
            float pulse = 0.88 + 0.12 * sin(uTime * pulseRate);
            float wideGlow = exp(-distIn / (21.0 * dpr)) * 0.42;
            float crispEdge = (1.0 - smoothstep(0.0, 3.6 * dpr, distIn)) * 0.80;
            float3 rimCol = paletteGrad(angleNorm + uTime * 0.09);
            float rimA = clamp((wideGlow + crispEdge) * pulse, 0.0, 0.86);

            float beamPhase = fract(uTime / 4.2);
            float beamDist = abs(fract(angleNorm - beamPhase + 0.5) - 0.5);
            float beamDist2 = abs(fract(angleNorm - beamPhase - 0.48 + 0.5) - 0.5);
            float beamArc = exp(-beamDist * beamDist * 38.0);
            float beamArc2 = exp(-beamDist2 * beamDist2 * 52.0) * 0.62;
            float beamBand = exp(-distIn / (22.0 * dpr));
            float beamTight = 1.0 - smoothstep(0.0, 5.0 * dpr, distIn);
            float beamA = clamp((beamArc + beamArc2) * (beamBand * 0.46 + beamTight * 0.68) * uBeamAmt, 0.0, 0.72);
            float3 beamCol = mix(paletteGrad(angleNorm + uTime * 0.18), float3(1.0), 0.20);

            float innerShadow = clamp(exp(-distIn / (11.0 * dpr)) * 0.09 * max(uBeamAmt, 0.20), 0.0, 0.16);

            float bt = clamp(uBurstT, 0.0, 1.0);
            float3 waveRgb = float3(0.0);
            float waveA = 0.0;
            if (uBurstT >= 0.0 && uBurstT < 0.999) {
                float envMain = appearDisappear(0.0, 0.16, 0.56, 0.98, bt);
                float envSide = appearDisappear(0.06, 0.24, 0.62, 0.99, bt);

                float dxCenter = (uv.x - 0.5) * 2.0;
                float bCurve = 0.16 * exp(-dxCenter * dxCenter) * (0.65 + 0.85 * bt);
                float bFront = (1.0 - uv.y) - (0.06 + 0.21 * smoothstep(0.0, 0.72, bt) + bCurve);
                float bBlur = 0.11 + 0.18 * smoothstep(0.32, 0.95, bt);
                float wBottomA = (1.0 - smoothstep(-0.05, bBlur, bFront)) * envMain;
                float wBottomB = (1.0 - smoothstep(-0.04, bBlur * 1.5, bFront + 0.04)) * envMain * 0.55;

                float climb = 0.94 - 0.86 * smoothstep(0.04, 0.80, bt);
                float dyClimb = (uv.y - climb) * 2.2;
                float sideY = exp(-dyClimb * dyClimb);
                float sBlur = 0.11 + 0.15 * smoothstep(0.42, 0.95, bt);
                float wLeftA = (1.0 - smoothstep(-0.025, sBlur, uv.x - 0.05 * sideY)) * sideY * envSide;
                float wRightA = (1.0 - smoothstep(-0.025, sBlur, (1.0 - uv.x) - 0.05 * sideY)) * sideY * envSide;
                float wLeftB = (1.0 - smoothstep(-0.025, sBlur * 1.55, uv.x - 0.08 * sideY)) * sideY * envSide * 0.48;
                float wRightB = (1.0 - smoothstep(-0.025, sBlur * 1.55, (1.0 - uv.x) - 0.08 * sideY)) * sideY * envSide * 0.48;

                float auroraMask = clamp(wBottomA * 0.56 + wLeftA * 0.48 + wRightA * 0.48, 0.0, 0.68);
                float deepMask = clamp(wBottomB * 0.40 + wLeftB * 0.35 + wRightB * 0.35, 0.0, 0.52);

                float3 colAurora = paletteGrad(uv.x * 0.65 + (1.0 - uv.y) * 0.45 + bt * 0.5);
                float3 colDeep = mix(uC1, uC3, 0.35);

                waveA = clamp(auroraMask + deepMask * (1.0 - auroraMask), 0.0, 0.58);
                waveRgb = mix(colDeep, colAurora, clamp(auroraMask / max(waveA, 0.001), 0.0, 1.0));
            }

            float4 col = float4(0.0, 0.0, 0.0, innerShadow);

            float4 rimLayer = float4(rimCol * rimA, rimA);
            col = rimLayer + col * (1.0 - rimLayer.a);

            float4 beamLayer = float4(beamCol * beamA, beamA);
            col = beamLayer + col * (1.0 - beamLayer.a);

            if (waveA > 0.001) {
                float4 wLayer = float4(waveRgb * waveA, waveA);
                col = wLayer + col * (1.0 - wLayer.a);
            }

            if (col.a > 0.04) {
                float dotBurst = (uBurstT >= 0.0 && uBurstT < 0.999) ? appearDisappear(0.05, 0.20, 0.60, 0.95, bt) : 0.0;
                float dotAmbient = 0.10 * uBeamAmt;
                float dotVis = clamp(dotBurst * 0.40 + dotAmbient, 0.0, 0.52);
                float dMask = neuralDots(fragCoord, uTime);
                float da = clamp(dMask * col.a * dotVis, 0.0, 1.0);
                float3 baseRgb = clamp(col.rgb / max(col.a, 0.001), 0.0, 1.0);
                float3 sparkRgb = mix(baseRgb, float3(1.0), 0.24);
                float4 sparkLayer = float4(sparkRgb * da, da);
                col = sparkLayer + col * (1.0 - sparkLayer.a);
            }

            float insideMask = 1.0 - smoothstep(-1.0, 1.0, d);
            col *= insideMask * clamp(uFade, 0.0, 1.0) * clamp(uIntensity, 0.0, 1.0);
            float outA = clamp(col.a, 0.0, 1.0);
            float3 outRgb = clamp(col.rgb, 0.0, outA);
            return half4(outRgb, outA);
        }
        """.trimIndent()
}

class GeminiEdgeOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val cornerRadiiPx = FloatArray(4) { 36f * density }
    private var intensity = DEFAULT_INTENSITY

    private var currentPhase = OverlayPhase.Idle
    private var palette = OverlayPalette.Aurora
    private var themeAccentRgb = floatArrayOf(0.478f, 0.635f, 0.969f)
    private var paletteStops = GeminiEdgeShaders.resolvePalette(palette, themeAccentRgb)

    private var targetFade = 0f
    private var targetWarm = 0f
    private var targetBeam = 0f

    private var fade = 0f
    private var warm = 0f
    private var beam = 0f
    private var elapsedSec = 0f
    private var burstStartSec = -10f
    private var lastFrameNs = 0L
    private var running = false

    private var onExitFinished: (() -> Unit)? = null

    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var runtimeShader: Any? = null
    private var shaderFailed = false

    private val fallbackRect = RectF()
    private val fallbackPath = Path()
    private var fallbackPathDirty = true
    private val fallbackMatrix = Matrix()
    private val fallbackHaloPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 15f * density
            maskFilter = BlurMaskFilter(13f * density, BlurMaskFilter.Blur.NORMAL)
        }
    private val fallbackCrispPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.2f * density
        }
    private var fallbackShader: SweepGradient? = null
    private var fallbackShaderW = 0
    private var fallbackShaderH = 0
    private var fallbackShaderWarm = -1f
    private var fallbackPaletteDirty = true

    private val frameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                val dt =
                    if (lastFrameNs == 0L) {
                        1f / 60f
                    } else {
                        ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    }
                lastFrameNs = frameTimeNanos
                stepAnimation(dt)
                invalidate()
                if (running) {
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            initRuntimeShader()
        }
        refreshCornerRadii()
    }

    fun setIntensity(value: Float) {
        val clamped = value.coerceIn(0.15f, 1.0f)
        if (intensity == clamped) return
        intensity = clamped
        invalidate()
    }

    fun setOnExitFinishedListener(listener: (() -> Unit)?) {
        onExitFinished = listener
    }

    fun setPalette(
        palette: OverlayPalette,
        themeAccentRgb: FloatArray,
    ) {
        if (this.palette == palette && this.themeAccentRgb.contentEquals(themeAccentRgb)) return
        this.palette = palette
        this.themeAccentRgb = themeAccentRgb.copyOf()
        paletteStops = GeminiEdgeShaders.resolvePalette(palette, this.themeAccentRgb)
        fallbackPaletteDirty = true
        invalidate()
    }

    fun setPhase(phase: OverlayPhase) {
        val previous = currentPhase
        if (phase == previous && (running || phase == OverlayPhase.Idle || (phase == OverlayPhase.Exit && fade <= GeminiEdgeShaders.STOP_FADE_THRESHOLD))) {
            return
        }
        currentPhase = phase
        val targets = GeminiEdgeShaders.targetsFor(phase)
        targetFade = targets.fade
        targetWarm = targets.warm
        targetBeam = targets.beam

        if (targets.triggerBurst && previous != OverlayPhase.Invocation) {
            burstStartSec = elapsedSec
            if (fade < 0.05f) {
                fade = 0.05f
            }
        }
        if (phase == OverlayPhase.Idle) {
            stopImmediately()
            return
        }
        if (phase == OverlayPhase.Exit && (fade <= GeminiEdgeShaders.STOP_FADE_THRESHOLD || !isAttachedToWindow)) {
            fade = 0f
            stopLoop()
            invalidate()
            onExitFinished?.invoke()
            return
        }
        ensureRunning()
    }

    fun pauseLoop() {
        stopLoop()
    }

    fun resumeLoop() {
        if (currentPhase != OverlayPhase.Idle && (targetFade > 0f || fade > GeminiEdgeShaders.STOP_FADE_THRESHOLD)) {
            ensureRunning()
        }
    }

    fun stopImmediately() {
        currentPhase = OverlayPhase.Idle
        targetFade = 0f
        targetWarm = 0f
        targetBeam = 0f
        fade = 0f
        warm = 0f
        beam = 0f
        burstStartSec = -10f
        stopLoop()
        invalidate()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        refreshCornerRadii(insets)
        return super.onApplyWindowInsets(insets)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshCornerRadii(rootWindowInsets)
        if (currentPhase != OverlayPhase.Idle && (targetFade > 0f || fade > GeminiEdgeShaders.STOP_FADE_THRESHOLD)) {
            ensureRunning()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        fallbackRect.set(0f, 0f, w.toFloat(), h.toFloat())
        fallbackPathDirty = true
        fallbackPaletteDirty = true
        refreshCornerRadii(rootWindowInsets)
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0 || fade <= GeminiEdgeShaders.STOP_FADE_THRESHOLD) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !shaderFailed) {
            if (drawAgsl(canvas)) return
        }
        drawFallback(canvas)
    }

    private fun stepAnimation(dt: Float) {
        elapsedSec += dt
        val k = 1f - exp(-dt * 6.5f)
        fade =
            if (currentPhase == OverlayPhase.Exit || targetFade == 0f) {
                (fade - dt / GeminiEdgeShaders.EXIT_DURATION_SEC).coerceAtLeast(0f)
            } else {
                fade + (targetFade - fade) * k
            }
        warm += (targetWarm - warm) * k
        beam += (targetBeam - beam) * k

        if (targetFade <= 0f && fade <= GeminiEdgeShaders.STOP_FADE_THRESHOLD) {
            fade = 0f
            stopLoop()
            if (currentPhase == OverlayPhase.Exit) {
                onExitFinished?.invoke()
            }
        }
    }

    private fun ensureRunning() {
        if (running || !isAttachedToWindow) return
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        running = false
        lastFrameNs = 0L
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
    }

    private fun refreshCornerRadii(insets: WindowInsets? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val fromInsets = insets?.let(::readCornersFromInsets)
        val fromRoot = rootWindowInsets?.let(::readCornersFromInsets)
        val fromMetrics =
            runCatching {
                context.getSystemService(WindowManager::class.java)
                    ?.currentWindowMetrics
                    ?.windowInsets
                    ?.let(::readCornersFromInsets)
            }.getOrNull()
        val fromDisplay =
            runCatching {
                val activeDisplay: Display? = display ?: context.display
                activeDisplay?.let(::readCornersFromDisplay)
            }.getOrNull()
        val chosen =
            listOfNotNull(fromInsets, fromRoot, fromMetrics, fromDisplay)
                .firstOrNull { radii -> radii.any { it > 0f } }
                ?: return
        if (!cornerRadiiPx.contentEquals(chosen)) {
            chosen.copyInto(cornerRadiiPx)
            fallbackPathDirty = true
            invalidate()
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun readCornersFromInsets(insets: WindowInsets): FloatArray =
        floatArrayOf(
            insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f,
            insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f,
            insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f,
            insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f,
        )

    @RequiresApi(Build.VERSION_CODES.S)
    private fun readCornersFromDisplay(display: Display): FloatArray =
        floatArrayOf(
            display.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f,
            display.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f,
            display.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f,
            display.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f,
        )

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun initRuntimeShader() {
        runtimeShader =
            runCatching {
                RuntimeShader(GeminiEdgeShaders.AGSL_SOURCE)
            }.onFailure {
                shaderFailed = true
            }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgsl(canvas: Canvas): Boolean {
        val shader = (runtimeShader as? RuntimeShader) ?: return false
        return runCatching {
            val w = width.toFloat()
            val h = height.toFloat()
            val burstRaw = (elapsedSec - burstStartSec) / GeminiEdgeShaders.BURST_DURATION_SEC
            val burstParam = if (burstRaw in 0f..1f) burstRaw else 1.5f
            val stops = paletteStops
            shader.setFloatUniform("uRes", w, h)
            shader.setFloatUniform("uTime", elapsedSec)
            shader.setFloatUniform("uBurstT", burstParam)
            shader.setFloatUniform("uFade", fade)
            shader.setFloatUniform("uWarm", warm)
            shader.setFloatUniform("uBeamAmt", beam)
            shader.setFloatUniform("uIntensity", intensity)
            val maxR = min(w, h) * 0.5f
            shader.setFloatUniform(
                "uCorners",
                min(cornerRadiiPx[0], maxR),
                min(cornerRadiiPx[1], maxR),
                min(cornerRadiiPx[2], maxR),
                min(cornerRadiiPx[3], maxR),
            )
            shader.setFloatUniform("uC1", stops.c1[0], stops.c1[1], stops.c1[2])
            shader.setFloatUniform("uC2", stops.c2[0], stops.c2[1], stops.c2[2])
            shader.setFloatUniform("uC3", stops.c3[0], stops.c3[1], stops.c3[2])
            shader.setFloatUniform("uC4", stops.c4[0], stops.c4[1], stops.c4[2])
            shaderPaint.shader = shader
            canvas.drawRect(0f, 0f, w, h, shaderPaint)
            true
        }.getOrElse {
            shaderFailed = true
            false
        }
    }

    private fun drawFallback(canvas: Canvas) {
        val w = width
        val h = height
        val warmBucket = (warm * 20f).roundToInt() / 20f
        if (fallbackShader == null || fallbackPaletteDirty || fallbackShaderW != w || fallbackShaderH != h || fallbackShaderWarm != warmBucket) {
            val stops = paletteStops
            val c1 = GeminiEdgeShaders.rgbToColor(stops.c1, warmBucket)
            val c2 = GeminiEdgeShaders.rgbToColor(stops.c2, warmBucket)
            val c3 = GeminiEdgeShaders.rgbToColor(stops.c3, warmBucket)
            val c4 = GeminiEdgeShaders.rgbToColor(stops.c4, warmBucket)
            fallbackShader = SweepGradient(w * 0.5f, h * 0.5f, intArrayOf(c1, c2, c3, c4, c1), null)
            fallbackShaderW = w
            fallbackShaderH = h
            fallbackShaderWarm = warmBucket
            fallbackPaletteDirty = false
        }
        val sweep = fallbackShader ?: return
        val angleDeg = (elapsedSec / 4.6f) * 360f
        fallbackMatrix.setRotate(angleDeg, w * 0.5f, h * 0.5f)
        sweep.setLocalMatrix(fallbackMatrix)

        val pulse = 0.88f + 0.12f * sin(elapsedSec * (if (warm > 0.5f) 1.8f else 2.2f))
        val effectiveAlpha = (fade * pulse * intensity).coerceIn(0f, 1f)
        val maxR = min(w, h) * 0.5f
        if (fallbackPathDirty) {
            fallbackRect.set(0f, 0f, w.toFloat(), h.toFloat())
            val tl = min(cornerRadiiPx[0], maxR)
            val tr = min(cornerRadiiPx[1], maxR)
            val br = min(cornerRadiiPx[2], maxR)
            val bl = min(cornerRadiiPx[3], maxR)
            fallbackPath.reset()
            fallbackPath.addRoundRect(
                fallbackRect,
                floatArrayOf(tl, tl, tr, tr, br, br, bl, bl),
                Path.Direction.CW,
            )
            fallbackPathDirty = false
        }

        fallbackHaloPaint.shader = sweep
        fallbackHaloPaint.alpha = (effectiveAlpha * 125f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(fallbackPath, fallbackHaloPaint)

        fallbackCrispPaint.shader = sweep
        fallbackCrispPaint.alpha = (effectiveAlpha * 195f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(fallbackPath, fallbackCrispPaint)
    }

    companion object {
        const val DEFAULT_INTENSITY = 0.88f
        const val VIEWER_INTENSITY = 0.96f
    }
}
