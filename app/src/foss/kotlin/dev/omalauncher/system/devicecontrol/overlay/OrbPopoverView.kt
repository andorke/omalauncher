package dev.omalauncher.system.devicecontrol.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.ApprovalOutcome
import dev.omalauncher.system.devicecontrol.DeviceActionKind
import dev.omalauncher.system.devicecontrol.DeviceControlUiState
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPalette
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.system.devicecontrol.virtualscreen.DisplaySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class OrbLayoutRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun toRectF(): RectF = RectF(left, top, right, bottom)
}

object OrbCardLayout {
    fun computeCardBounds(
        orbCenterY: Float,
        dockLeft: Boolean,
        screenW: Int,
        screenH: Int,
        topInset: Int,
        bottomInset: Int,
        cardW: Float,
        cardH: Float,
        marginPx: Float,
    ): OrbLayoutRect {
        val safeW = cardW.coerceAtMost((screenW - marginPx * 2f).coerceAtLeast(160f))
        val safeH = cardH.coerceAtMost((screenH - topInset - bottomInset - marginPx * 2f).coerceAtLeast(110f))
        val left =
            if (dockLeft) {
                marginPx.coerceAtMost((screenW - safeW - marginPx).coerceAtLeast(0f))
            } else {
                (screenW - safeW - marginPx).coerceAtLeast(marginPx)
            }
        val minY = topInset + marginPx
        val maxY = (screenH - bottomInset - safeH - marginPx).coerceAtLeast(minY)
        val idealY = (orbCenterY - safeH * 0.36f).coerceIn(minY, maxY)
        return OrbLayoutRect(left, idealY, left + safeW, idealY + safeH)
    }

    fun computeCardRect(
        orbRect: RectF,
        dockLeft: Boolean,
        screenW: Int,
        screenH: Int,
        topInset: Int,
        bottomInset: Int,
        cardW: Float,
        cardH: Float,
        marginPx: Float,
    ): RectF =
        computeCardBounds(
            orbCenterY = orbRect.centerY(),
            dockLeft = dockLeft,
            screenW = screenW,
            screenH = screenH,
            topInset = topInset,
            bottomInset = bottomInset,
            cardW = cardW,
            cardH = cardH,
            marginPx = marginPx,
        ).toRectF()

    fun computeSmartCropOffset(
        focusYDisplay: Float?,
        displayH: Int,
        scaledFrameH: Float,
        viewportH: Float,
    ): Float {
        val maxScroll = (scaledFrameH - viewportH).coerceAtLeast(0f)
        if (maxScroll <= 0.5f || displayH <= 0 || focusYDisplay == null) return 0f
        val normY = (focusYDisplay / displayH.toFloat()).coerceIn(0f, 1f)
        val focusScaledY = normY * scaledFrameH
        return (focusScaledY - viewportH * 0.5f).coerceIn(0f, maxScroll)
    }
}

private const val ORB_CAPSULE_LIGHT_AGSL = """
uniform float4 capsule;
uniform float cornerRadius;
uniform float density;
uniform float strength;
uniform float phase;
uniform float3 c1;
uniform float3 c2;
uniform float3 c3;

half4 main(float2 frag) {
    float2 halfSize = (capsule.zw - capsule.xy) * 0.5;
    if (halfSize.x < 1.0 || halfSize.y < 1.0 || strength < 0.001) return half4(0.0);
    float2 local = frag - (capsule.xy + capsule.zw) * 0.5;
    float r = min(cornerRadius, min(halfSize.x, halfSize.y));
    float2 q = abs(local) - (halfSize - float2(r));
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    float outerBand = 24.0 * density;
    if (d >= outerBand || d <= -10.0 * density) return half4(0.0);

    float t = phase * 6.2831853;
    float x = local.x / max(halfSize.x * 2.0, 1.0);
    float y = local.y / max(halfSize.y * 2.0, 1.0);
    float flow = x * 3.1 + y * 2.2 + t + 0.22 * sin(y * 2.4 + t) + 0.14 * sin(x * 3.8 - t);
    float3 weights = pow(clamp(0.5 + 0.5 * cos(float3(flow, flow - 2.0943951, flow - 4.1887902)), 0.0, 1.0), float3(2.2));
    weights /= max(weights.r + weights.g + weights.b, 0.001);
    float3 tint = c1 * weights.r + c2 * weights.g + c3 * weights.b;
    float drift = 0.88 + 0.12 * sin(flow - y * 0.7);

    float rim = exp(-pow(d / (1.85 * density), 2.0));
    float halo = (1.0 - smoothstep(0.0, outerBand, max(d, 0.0))) * step(-2.0 * density, d);
    float illumination = rim * 0.72 + halo * 0.24;
    float3 rgb = clamp(tint * strength * illumination * drift, 0.0, 1.0);
    float a = clamp(max(rgb.r, max(rgb.g, rgb.b)), 0.0, 1.0);
    return half4(rgb, a);
}
"""

@SuppressLint("ViewConstructor")
class OrbPopoverView(
    context: Context,
    private val orbStartRect: RectF,
    private val dockLeft: Boolean,
    private val screenW: Int,
    private val screenH: Int,
    private val topInset: Int,
    private val bottomInset: Int,
    private val onSelectSession: (String) -> Unit,
    private val onOpenViewer: (String) -> Unit,
    private val onPause: (String) -> Unit,
    private val onResume: (String) -> Unit,
    private val onOpenChat: () -> Unit,
    private val onApprove: (ApprovalOutcome, String) -> Unit,
    private val onHideToShade: () -> Unit,
    private val onToggleSubtitles: () -> Unit = {},
    private val initialSubtitlesEnabled: Boolean = true,
    private val onStop: (String) -> Unit,
    private val onStopAll: () -> Unit,
    private val onCollapsed: () -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val orbRect = RectF(orbStartRect)
    private val cardRect = RectF()
    private val morphRect = RectF(orbStartRect)
    private val morphClipPath = Path()
    private val specularRect = RectF()
    private val orbProxyRect = RectF()

    private var palette = OverlayPalette.Aurora
    private var themeAccentRgb = floatArrayOf(0.478f, 0.635f, 0.969f)
    private var paletteStops = GeminiEdgeShaders.resolvePalette(palette, themeAccentRgb)

    private var morphProgress = 0f
    private var morphVelocity = 0f
    private var targetProgress = 1f
    private var collapsing = false
    private var collapseNotified = false
    private var contentFadeAlpha = 0f
    private var lightPhase = 0f
    private var lastFrameNs = 0L
    private var loopRunning = false
    private var dragOffsetX = 0f
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var draggingCard = false
    private var velocityTracker: VelocityTracker? = null

    private val scrimPaint = Paint().apply { style = Paint.Style.FILL; color = Color.BLACK }
    private val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(242, 13, 17, 29) }
    private val cardTopSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cardSpecularPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.15f * density
            color = Color.argb(56, 255, 255, 255)
        }
    private val fallbackRimPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.0f * density
        }
    private val capsuleLightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var capsuleShader: Any? = null
    private var fallbackShader: SweepGradient? = null
    private val fallbackMatrix = Matrix()

    private var orbProxyIcon: Bitmap = OverlayAppVisuals.appSquircleBitmap(context, "", (32f * density).roundToInt())
    private var orbProxyPackage: String? = null

    private val contentHost: LinearLayout
    private val multiTabRow: LinearLayout
    private val headerRow: LinearLayout
    private val orbAnchorView: MiniOrbAnchorView
    private val locationLineView: TextView
    private val statusLineView: TextView
    private val subtitlesButton: ImageView
    private val subtitlesButtonBg: GradientDrawable
    private val hideButton: ImageView
    private var subtitlesEnabled = initialSubtitlesEnabled
    private val previewView: SmartCropVdPreviewView
    private val actionRow: LinearLayout
    private val primaryButton: LinearLayout
    private val primaryButtonBg: GradientDrawable
    private val primaryButtonIcon: ImageView
    private val primaryButtonLabel: TextView
    private val stopButton: LinearLayout
    private val stopButtonLabel: TextView

    private var frameJob: Job? = null
    private var boundSessionId: String? = null
    private var activeScope: CoroutineScope? = null
    private var framesProvider: ((String) -> StateFlow<Bitmap?>)? = null
    private var displaySpecProvider: ((String) -> DisplaySpec?)? = null
    private var latestUi = DeviceControlUiState()
    private var latestFocused = DeviceSessionUiState()
    private var lastTabSignature = ""

    private val frameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!loopRunning || !isAttachedToWindow) return
                val dt =
                    if (lastFrameNs == 0L) {
                        1f / 60f
                    } else {
                        ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.04f)
                    }
                lastFrameNs = frameTimeNanos

                val paused = latestFocused.paused || latestFocused.phase == OverlayPhase.Manual
                val speed = if (paused) 0.08f else 0.24f
                lightPhase = (lightPhase + dt * speed) % 1f

                if (!draggingCard) {
                    val stiffness = if (targetProgress > 0.5f) OPEN_SPRING_STIFFNESS else CLOSE_SPRING_STIFFNESS
                    val dampingRatio = if (targetProgress > 0.5f) OPEN_SPRING_DAMPING else CLOSE_SPRING_DAMPING
                    val damping = 2f * dampingRatio * sqrt(stiffness)
                    val displacement = morphProgress - targetProgress
                    val force = -stiffness * displacement - damping * morphVelocity
                    morphVelocity += force * dt
                    morphProgress += morphVelocity * dt
                    if (abs(morphProgress - targetProgress) < 0.002f && abs(morphVelocity) < 0.01f) {
                        morphProgress = targetProgress
                        morphVelocity = 0f
                    }
                }

                if (collapsing) {
                    contentFadeAlpha = (contentFadeAlpha - dt / CONTENT_EXIT_SEC).coerceAtLeast(0f)
                } else {
                    val targetContent = ((morphProgress - 0.24f) / 0.62f).coerceIn(0f, 1f)
                    contentFadeAlpha = targetContent
                }

                updateMorphGeometry()
                invalidate()

                if (collapsing && morphProgress <= 0.01f && abs(morphVelocity) < 0.08f) {
                    finishCollapseNow()
                    return
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            capsuleShader = runCatching { RuntimeShader(ORB_CAPSULE_LIGHT_AGSL) }.getOrNull()
        }

        val pad = (12f * density).roundToInt()
        contentHost =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                alpha = 0f
            }

        multiTabRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
            }
        contentHost.addView(
            multiTabRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = (8f * density).roundToInt()
            },
        )

        headerRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

        orbAnchorView =
            MiniOrbAnchorView(context).apply {
                contentDescription = context.getString(R.string.device_control_bubble_collapse)
                attachPressFeel(this)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    collapseToOrb()
                }
            }
        val anchorSize = (38f * density).roundToInt()
        headerRow.addView(
            orbAnchorView,
            LinearLayout.LayoutParams(anchorSize, anchorSize).apply {
                marginEnd = (10f * density).roundToInt()
            },
        )

        val textColumn =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    collapseToOrb()
                }
            }
        locationLineView =
            TextView(context).apply {
                setTextColor(Color.rgb(242, 246, 255))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        statusLineView =
            TextView(context).apply {
                setTextColor(Color.rgb(156, 174, 206))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        textColumn.addView(locationLineView)
        textColumn.addView(
            statusLineView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (2f * density).roundToInt()
            },
        )
        headerRow.addView(
            textColumn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )

        subtitlesButtonBg =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
            }
        subtitlesButton =
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val p = (7f * density).roundToInt()
                setPadding(p, p, p, p)
                background = subtitlesButtonBg
                attachPressFeel(this)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onToggleSubtitles()
                }
            }
        applySubtitlesButtonVisual()
        headerRow.addView(
            subtitlesButton,
            LinearLayout.LayoutParams((32f * density).roundToInt(), (32f * density).roundToInt()).apply {
                marginStart = (6f * density).roundToInt()
            },
        )

        hideButton =
            buildSmallHeaderIconButton(
                iconRes = R.drawable.ic_vd_hide,
                contentDesc = context.getString(R.string.device_control_bubble_hide_to_shade),
            ) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onHideToShade()
            }
        headerRow.addView(
            hideButton,
            LinearLayout.LayoutParams((32f * density).roundToInt(), (32f * density).roundToInt()).apply {
                marginStart = (6f * density).roundToInt()
            },
        )

        contentHost.addView(
            headerRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        previewView =
            SmartCropVdPreviewView(
                context = context,
                onOpenFullScreen = {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onOpenViewer(latestFocused.sessionId)
                },
            ).apply {
                contentDescription = context.getString(R.string.device_control_viewer_title)
                attachPressFeel(this, pressedScale = 0.98f)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onOpenViewer(latestFocused.sessionId)
                }
            }
        contentHost.addView(
            previewView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (PREVIEW_HEIGHT_DP * density).roundToInt(),
            ).apply {
                topMargin = (10f * density).roundToInt()
            },
        )

        actionRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

        val buttonHeightPx = (42f * density).roundToInt()
        val buttonPadH = (12f * density).roundToInt()

        primaryButtonBg =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
            }
        primaryButtonIcon =
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
        primaryButtonLabel =
            TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
        primaryButton =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = primaryButtonBg
                setPadding(buttonPadH, 0, buttonPadH, 0)
                attachPressFeel(this, pressedScale = 0.93f)
                addView(
                    primaryButtonIcon,
                    LinearLayout.LayoutParams((16f * density).roundToInt(), (16f * density).roundToInt()).apply {
                        marginEnd = (6f * density).roundToInt()
                    },
                )
                addView(primaryButtonLabel)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    handlePrimaryClick()
                }
            }
        actionRow.addView(
            primaryButton,
            LinearLayout.LayoutParams(0, buttonHeightPx, 1.3f),
        )

        val stopButtonBg =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(Color.argb(42, 239, 68, 68))
                setStroke((1f * density).roundToInt().coerceAtLeast(1), Color.argb(96, 239, 68, 68))
            }
        val stopButtonIcon =
            ImageView(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_vd_stop)?.mutate())
                setColorFilter(Color.rgb(252, 165, 165))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
        stopButtonLabel =
            TextView(context).apply {
                text = context.getString(R.string.device_control_stop)
                setTextColor(Color.rgb(252, 165, 165))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
        stopButton =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = stopButtonBg
                setPadding(buttonPadH, 0, buttonPadH, 0)
                contentDescription = context.getString(R.string.device_control_stop)
                attachPressFeel(this, pressedScale = 0.93f)
                addView(
                    stopButtonIcon,
                    LinearLayout.LayoutParams((15f * density).roundToInt(), (15f * density).roundToInt()).apply {
                        marginEnd = (6f * density).roundToInt()
                    },
                )
                addView(stopButtonLabel)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    val sid = latestFocused.sessionId
                    if (latestFocused.pendingApproval != null) {
                        onApprove(ApprovalOutcome.Deny, sid)
                    } else {
                        onStop(sid)
                    }
                }
                setOnLongClickListener {
                    if (latestUi.virtualSessions.size > 1 && latestFocused.pendingApproval == null) {
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        onStopAll()
                        true
                    } else {
                        false
                    }
                }
            }
        actionRow.addView(
            stopButton,
            LinearLayout.LayoutParams(0, buttonHeightPx, 0.92f).apply {
                marginStart = (8f * density).roundToInt()
            },
        )

        contentHost.addView(
            actionRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (10f * density).roundToInt()
            },
        )

        addView(contentHost, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        recomputeTargetCardRect()
    }

    fun setPalette(
        palette: OverlayPalette,
        themeAccentRgb: FloatArray,
    ) {
        if (this.palette == palette && this.themeAccentRgb.contentEquals(themeAccentRgb)) return
        this.palette = palette
        this.themeAccentRgb = themeAccentRgb.copyOf()
        paletteStops = GeminiEdgeShaders.resolvePalette(palette, this.themeAccentRgb)
        fallbackShader = null
        orbAnchorView.setPalette(palette, themeAccentRgb)
        invalidate()
    }

    fun bind(
        scope: CoroutineScope,
        framesForSession: (String) -> StateFlow<Bitmap?>,
        specForSession: (String) -> DisplaySpec?,
    ) {
        activeScope = scope
        framesProvider = framesForSession
        displaySpecProvider = specForSession
        syncFrameBinding()
    }

    fun expandFromOrb() {
        collapsing = false
        collapseNotified = false
        targetProgress = 1f
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (isAnimatorDisabled()) {
            morphProgress = 1f
            morphVelocity = 0f
            contentFadeAlpha = 1f
            updateMorphGeometry()
            invalidate()
            return
        }
        startLoop()
    }

    fun collapseToOrb() {
        if (collapsing) return
        collapsing = true
        targetProgress = 0f
        if (isAnimatorDisabled()) {
            finishCollapseNow()
            return
        }
        startLoop()
    }

    fun render(ui: DeviceControlUiState) {
        latestUi = ui
        val focused = ui.focused
        latestFocused = focused
        val virtuals = ui.virtualSessions
        val isVirtual = focused.mode == DisplayMode.Virtual

        val pkg = focused.currentPackage.trim()
        if (orbProxyPackage != pkg) {
            orbProxyPackage = pkg
            orbProxyIcon = OverlayAppVisuals.appSquircleBitmap(context, pkg, (32f * density).roundToInt())
        }
        orbAnchorView.updateState(focused)

        renderMultiTabs(virtuals, focused.sessionId)
        previewView.visibility = if (isVirtual) View.VISIBLE else View.GONE

        locationLineView.text = formatLocation(focused)
        statusLineView.text = formatStatusLine(focused)

        val isApproval = focused.pendingApproval != null
        val isHeld = focused.heldForChat
        val isPaused = focused.paused || focused.phase == OverlayPhase.Manual
        val statusTint =
            when {
                isApproval || isHeld || focused.pendingQuestion != null -> Color.rgb(251, 191, 36)
                isPaused -> Color.rgb(74, 222, 128)
                else -> Color.rgb(156, 174, 206)
            }
        statusLineView.setTextColor(statusTint)

        val borderColor =
            when {
                isApproval || isHeld || focused.pendingQuestion != null -> Color.argb(175, 245, 158, 11)
                isPaused -> Color.argb(160, 34, 197, 94)
                else -> Color.argb(135, 96, 165, 250)
            }
        previewView.setBorderColor(borderColor)
        previewView.updateState(focused, displaySpecProvider?.invoke(focused.sessionId))

        val strokePx = (1f * density).roundToInt().coerceAtLeast(1)
        when {
            isApproval -> {
                primaryButtonBg.setColor(Color.rgb(245, 158, 11))
                primaryButtonBg.setStroke(0, Color.TRANSPARENT)
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_check)
                primaryButtonIcon.setColorFilter(Color.rgb(15, 20, 30))
                primaryButtonLabel.text = context.getString(R.string.device_control_allow)
                primaryButtonLabel.setTextColor(Color.rgb(15, 20, 30))
                stopButtonLabel.text = context.getString(R.string.device_control_deny)
                stopButton.contentDescription = context.getString(R.string.device_control_deny)
            }
            isHeld -> {
                primaryButtonBg.setColor(Color.rgb(245, 158, 11))
                primaryButtonBg.setStroke(0, Color.TRANSPARENT)
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_chat)
                primaryButtonIcon.setColorFilter(Color.rgb(15, 20, 30))
                primaryButtonLabel.text = context.getString(R.string.device_control_notif_open_chat)
                primaryButtonLabel.setTextColor(Color.rgb(15, 20, 30))
                stopButtonLabel.text = context.getString(R.string.device_control_stop)
                stopButton.contentDescription = context.getString(R.string.device_control_stop)
            }
            isPaused -> {
                primaryButtonBg.setColor(Color.rgb(34, 197, 94))
                primaryButtonBg.setStroke(0, Color.TRANSPARENT)
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_play)
                primaryButtonIcon.setColorFilter(Color.rgb(10, 18, 16))
                primaryButtonLabel.text = context.getString(R.string.device_control_resume)
                primaryButtonLabel.setTextColor(Color.rgb(10, 18, 16))
                stopButtonLabel.text = context.getString(R.string.device_control_stop)
                stopButton.contentDescription = context.getString(R.string.device_control_stop)
            }
            else -> {
                primaryButtonBg.setColor(Color.argb(30, 255, 255, 255))
                primaryButtonBg.setStroke(strokePx, Color.argb(54, 255, 255, 255))
                primaryButtonIcon.setImageResource(R.drawable.ic_vd_pause)
                primaryButtonIcon.setColorFilter(Color.rgb(240, 245, 255))
                primaryButtonLabel.text = context.getString(R.string.device_control_pause)
                primaryButtonLabel.setTextColor(Color.rgb(240, 245, 255))
                stopButtonLabel.text = context.getString(R.string.device_control_stop)
                stopButton.contentDescription = context.getString(R.string.device_control_stop)
            }
        }

        recomputeTargetCardRect()
        syncFrameBinding()
        invalidate()
    }

    fun updateSubtitlesEnabled(enabled: Boolean) {
        if (subtitlesEnabled == enabled) return
        subtitlesEnabled = enabled
        applySubtitlesButtonVisual()
    }

    fun dismissSmoothly(onFinished: () -> Unit) {
        stopLoop()
        collapseNotified = true
        if (isAnimatorDisabled()) {
            onFinished()
            return
        }
        animate().cancel()
        pivotX = morphRect.centerX()
        pivotY = morphRect.centerY()
        animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(140L)
            .withEndAction {
                onFinished()
            }
            .start()
    }

    fun release() {
        animate().cancel()
        stopLoop()
        frameJob?.cancel()
        frameJob = null
        boundSessionId = null
        velocityTracker?.recycle()
        velocityTracker = null
        previewView.clear()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (loopRunning) {
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        frameJob?.cancel()
        frameJob = null
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!morphRect.contains(event.x, event.y)) {
                    return true
                }
                dragStartRawX = event.rawX
                dragStartRawY = event.rawY
                draggingCard = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val dx = event.rawX - dragStartRawX
                val dy = event.rawY - dragStartRawY
                val towardEdge = if (dockLeft) dx < 0f else dx > 0f
                if (towardEdge && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.2f) {
                    draggingCard = true
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!draggingCard) {
                    velocityTracker?.recycle()
                    velocityTracker = null
                }
                return false
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!morphRect.contains(x, y)) {
                    collapseToOrb()
                    return true
                }
                dragStartRawX = event.rawX
                dragStartRawY = event.rawY
                draggingCard = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val dx = event.rawX - dragStartRawX
                val dy = event.rawY - dragStartRawY
                val towardEdge = if (dockLeft) dx < 0f else dx > 0f
                if (!draggingCard && towardEdge && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f) {
                    draggingCard = true
                }
                if (draggingCard) {
                    val rawToward = if (dockLeft) (-dx).coerceAtLeast(0f) else dx.coerceAtLeast(0f)
                    dragOffsetX = (if (dockLeft) -1f else 1f) * rawToward * DRAG_RESISTANCE
                    val dragFraction = (rawToward / (140f * density)).coerceIn(0f, 0.72f)
                    morphProgress = (1f - dragFraction).coerceIn(0.28f, 1f)
                    contentFadeAlpha = (1f - dragFraction * 1.35f).coerceIn(0f, 1f)
                    updateMorphGeometry()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null
                if (draggingCard) {
                    draggingCard = false
                    val pulledDist = abs(dragOffsetX)
                    val towardVel = if (dockLeft) -vx else vx
                    dragOffsetX = 0f
                    if (pulledDist > 42f * density || (pulledDist > 18f * density && towardVel > 850f * density)) {
                        collapseToOrb()
                    } else {
                        collapsing = false
                        targetProgress = 1f
                        startLoop()
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val p = morphProgress.coerceIn(0f, 1.08f)
        val scrimAlpha = (p.coerceIn(0f, 1f) * 56f).roundToInt().coerceIn(0, 255)
        if (scrimAlpha > 0) {
            scrimPaint.alpha = scrimAlpha
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }

        val radius = lerp(orbRect.width() * 0.5f, 24f * density, p.coerceIn(0f, 1f))
        drawCapsuleGlow(canvas, morphRect, radius, p.coerceIn(0f, 1f))

        morphClipPath.reset()
        morphClipPath.addRoundRect(morphRect, radius, radius, Path.Direction.CW)

        val save = canvas.save()
        canvas.clipPath(morphClipPath)
        canvas.drawRoundRect(morphRect, radius, radius, cardFillPaint)

        cardTopSheenPaint.shader =
            LinearGradient(
                morphRect.left,
                morphRect.top,
                morphRect.left,
                morphRect.top + (morphRect.height() * 0.42f).coerceAtLeast(1f),
                Color.argb(30, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(morphRect, cardTopSheenPaint)

        super.dispatchDraw(canvas)

        val proxyAlpha = ((0.38f - p) / 0.38f).coerceIn(0f, 1f)
        if (proxyAlpha > 0.01f && !orbProxyIcon.isRecycled) {
            val iconHalf = (15.5f * density) * (0.88f + 0.12f * proxyAlpha)
            orbProxyRect.set(
                morphRect.centerX() - iconHalf,
                morphRect.centerY() - iconHalf,
                morphRect.centerX() + iconHalf,
                morphRect.centerY() + iconHalf,
            )
            bitmapPaint.alpha = (proxyAlpha * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(orbProxyIcon, null, orbProxyRect, bitmapPaint)
            bitmapPaint.alpha = 255
        }
        canvas.restoreToCount(save)

        val inset = cardSpecularPaint.strokeWidth * 0.5f
        specularRect.set(
            morphRect.left + inset,
            morphRect.top + inset,
            morphRect.right - inset,
            morphRect.bottom - inset,
        )
        canvas.drawRoundRect(specularRect, (radius - inset).coerceAtLeast(1f), (radius - inset).coerceAtLeast(1f), cardSpecularPaint)
    }

    private fun drawCapsuleGlow(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        visibility: Float,
    ) {
        val isAmber = latestFocused.pendingApproval != null || latestFocused.pendingQuestion != null || latestFocused.heldForChat
        val isPaused = latestFocused.paused || latestFocused.phase == OverlayPhase.Manual
        val c1 =
            when {
                isAmber -> floatArrayOf(0.96f, 0.62f, 0.04f)
                isPaused -> floatArrayOf(0.06f, 0.72f, 0.50f)
                else -> paletteStops.c1
            }
        val c2 =
            when {
                isAmber -> floatArrayOf(0.98f, 0.75f, 0.14f)
                isPaused -> floatArrayOf(0.20f, 0.83f, 0.60f)
                else -> paletteStops.c2
            }
        val c3 =
            when {
                isAmber -> floatArrayOf(0.92f, 0.45f, 0.05f)
                isPaused -> floatArrayOf(0.18f, 0.83f, 0.75f)
                else -> paletteStops.c3
            }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && capsuleShader is RuntimeShader) {
            val shader = capsuleShader as RuntimeShader
            shader.setFloatUniform("capsule", rect.left, rect.top, rect.right, rect.bottom)
            shader.setFloatUniform("cornerRadius", radius)
            shader.setFloatUniform("density", density)
            shader.setFloatUniform("strength", (0.52f + 0.16f * visibility).coerceAtLeast(0.40f))
            shader.setFloatUniform("phase", lightPhase)
            shader.setFloatUniform("c1", c1[0], c1[1], c1[2])
            shader.setFloatUniform("c2", c2[0], c2[1], c2[2])
            shader.setFloatUniform("c3", c3[0], c3[1], c3[2])
            capsuleLightPaint.shader = shader
            val pad = 26f * density
            canvas.drawRect(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad, capsuleLightPaint)
            return
        }

        val s =
            fallbackShader ?: SweepGradient(
                rect.centerX(),
                rect.centerY(),
                intArrayOf(
                    rgbToArgb(c1, 210),
                    rgbToArgb(c2, 210),
                    rgbToArgb(c3, 210),
                    rgbToArgb(c1, 210),
                ),
                floatArrayOf(0f, 0.33f, 0.66f, 1f),
            ).also { fallbackShader = it }
        fallbackMatrix.setRotate(lightPhase * 360f, rect.centerX(), rect.centerY())
        s.setLocalMatrix(fallbackMatrix)
        fallbackRimPaint.shader = s
        canvas.drawRoundRect(rect, radius, radius, fallbackRimPaint)
    }

    private fun renderMultiTabs(
        virtuals: List<DeviceSessionUiState>,
        focusedId: String,
    ) {
        if (virtuals.size <= 1) {
            if (multiTabRow.visibility != View.GONE) {
                multiTabRow.visibility = View.GONE
                multiTabRow.removeAllViews()
                lastTabSignature = ""
            }
            return
        }
        multiTabRow.visibility = View.VISIBLE
        val signature =
            virtuals.joinToString("|") { s ->
                "${s.sessionId}:${s.currentAppLabel}:${s.paused}:${s.heldForChat}:${s.pendingApproval != null}:${s.sessionId == focusedId}"
            }
        if (signature == lastTabSignature) return
        lastTabSignature = signature
        multiTabRow.removeAllViews()

        virtuals.forEachIndexed { idx, s ->
            val selected = s.sessionId == focusedId
            val label =
                s.currentAppLabel.trim()
                    .ifEmpty { s.goal.trim().take(12) }
                    .ifEmpty { context.getString(R.string.device_control_screen_n, idx + 1) }
            val dotColor =
                when {
                    s.pendingApproval != null || s.pendingQuestion != null || s.heldForChat -> Color.rgb(245, 158, 11)
                    s.paused || s.phase == OverlayPhase.Manual -> Color.rgb(34, 197, 94)
                    else -> Color.rgb(96, 165, 250)
                }
            val pillBg =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 11f * density
                    setColor(if (selected) Color.argb(46, 96, 165, 250) else Color.argb(18, 255, 255, 255))
                    setStroke(
                        (1f * density).roundToInt().coerceAtLeast(1),
                        if (selected) Color.argb(165, 125, 195, 255) else Color.argb(28, 255, 255, 255),
                    )
                }
            val pill =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = pillBg
                    val hPad = (9f * density).roundToInt()
                    val vPad = (5f * density).roundToInt()
                    setPadding(hPad, vPad, hPad, vPad)
                    attachPressFeel(this, pressedScale = 0.94f)
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSelectSession(s.sessionId)
                    }
                }
            val dot =
                View(context).apply {
                    background =
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(dotColor)
                        }
                }
            val dotSize = (6.5f * density).roundToInt()
            pill.addView(
                dot,
                LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginEnd = (5f * density).roundToInt()
                },
            )
            val tv =
                TextView(context).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
                    typeface = if (selected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                    setTextColor(if (selected) Color.rgb(242, 247, 255) else Color.rgb(172, 186, 214))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            pill.addView(tv)
            multiTabRow.addView(
                pill,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = (6f * density).roundToInt()
                },
            )
        }
    }

    private fun recomputeTargetCardRect() {
        val marginPx = 12f * density
        val targetW = (CARD_WIDTH_DP * density).coerceAtMost((screenW - marginPx * 2f).coerceAtLeast(220f * density))
        val widthSpec = MeasureSpec.makeMeasureSpec(targetW.roundToInt(), MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        contentHost.measure(widthSpec, heightSpec)
        val hasTabs = latestUi.virtualSessions.size > 1
        val isVirtual = latestFocused.mode == DisplayMode.Virtual
        val fallbackH =
            (
                (if (isVirtual) 128f + PREVIEW_HEIGHT_DP else 120f) +
                    (if (hasTabs) 38f else 0f)
            ) * density
        val targetH = contentHost.measuredHeight.toFloat().takeIf { it > 1f } ?: fallbackH
        val next =
            OrbCardLayout.computeCardRect(
                orbRect = orbRect,
                dockLeft = dockLeft,
                screenW = screenW,
                screenH = screenH,
                topInset = topInset,
                bottomInset = bottomInset,
                cardW = targetW,
                cardH = targetH,
                marginPx = marginPx,
            )
        if (next != cardRect) {
            cardRect.set(next)
            val lp =
                (contentHost.layoutParams as? LayoutParams ?: LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)).apply {
                    width = cardRect.width().roundToInt()
                    height = cardRect.height().roundToInt()
                    leftMargin = cardRect.left.roundToInt()
                    topMargin = cardRect.top.roundToInt()
                }
            contentHost.layoutParams = lp
            updateMorphGeometry()
        }
    }

    private fun updateMorphGeometry() {
        val p = morphProgress
        val l = lerp(orbRect.left, cardRect.left, p) + dragOffsetX
        val t = lerp(orbRect.top, cardRect.top, p)
        val r = lerp(orbRect.right, cardRect.right, p) + dragOffsetX
        val b = lerp(orbRect.bottom, cardRect.bottom, p)
        morphRect.set(l, t, r, b)

        contentHost.alpha = contentFadeAlpha
        val cScale = lerp(0.88f, 1f, contentFadeAlpha)
        contentHost.pivotX = if (dockLeft) 0f else cardRect.width()
        contentHost.pivotY = cardRect.height() * 0.25f
        contentHost.scaleX = cScale
        contentHost.scaleY = cScale
        contentHost.translationX = dragOffsetX
    }

    private fun syncFrameBinding() {
        val scope = activeScope ?: return
        val provider = framesProvider ?: return
        val focused = latestFocused
        if (focused.mode != DisplayMode.Virtual || !focused.active) {
            frameJob?.cancel()
            frameJob = null
            boundSessionId = null
            previewView.setFrame(null)
            return
        }
        val sid = focused.sessionId
        if (boundSessionId == sid && frameJob?.isActive == true) return
        frameJob?.cancel()
        boundSessionId = sid
        previewView.resetForNewSession()
        val flow = provider(sid)
        frameJob =
            scope.launch(Dispatchers.Main.immediate) {
                flow.collect { bmp ->
                    previewView.setFrame(bmp)
                }
            }
    }

    private fun handlePrimaryClick() {
        val cur = latestFocused
        val sid = cur.sessionId
        when {
            cur.pendingApproval != null -> onApprove(ApprovalOutcome.Allow, sid)
            cur.heldForChat -> onOpenChat()
            cur.paused || cur.phase == OverlayPhase.Manual -> onResume(sid)
            else -> onPause(sid)
        }
    }

    private fun formatLocation(state: DeviceSessionUiState): String {
        val app = state.currentAppLabel.trim()
        val ctx = state.screenContext.trim()
        return when {
            app.isNotEmpty() && ctx.isNotEmpty() && !ctx.equals(app, ignoreCase = true) -> "$app · $ctx"
            app.isNotEmpty() -> app
            ctx.isNotEmpty() -> ctx
            state.goal.isNotBlank() -> state.goal.trim()
            else -> context.getString(R.string.device_control_viewer_title)
        }
    }

    private fun formatStatusLine(state: DeviceSessionUiState): String =
        DeviceActionFormatter.format(context, state)

    private fun applySubtitlesButtonVisual() {
        val iconRes = if (subtitlesEnabled) R.drawable.ic_vd_subtitles else R.drawable.ic_vd_subtitles_off
        subtitlesButton.setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate())
        if (subtitlesEnabled) {
            subtitlesButton.setColorFilter(Color.rgb(219, 234, 254))
            subtitlesButtonBg.setColor(Color.argb(46, 96, 165, 250))
            subtitlesButtonBg.setStroke((1f * density).roundToInt().coerceAtLeast(1), Color.argb(110, 125, 195, 255))
            subtitlesButton.contentDescription = context.getString(R.string.device_control_bubble_subtitles_off)
        } else {
            subtitlesButton.setColorFilter(Color.rgb(142, 158, 188))
            subtitlesButtonBg.setColor(Color.argb(20, 255, 255, 255))
            subtitlesButtonBg.setStroke(0, Color.TRANSPARENT)
            subtitlesButton.contentDescription = context.getString(R.string.device_control_bubble_subtitles_on)
        }
    }

    private fun buildSmallHeaderIconButton(
        @DrawableRes iconRes: Int,
        contentDesc: String,
        onClick: () -> Unit,
    ): ImageView =
        ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate())
            setColorFilter(Color.rgb(176, 192, 222))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val p = (7f * density).roundToInt()
            setPadding(p, p, p, p)
            contentDescription = contentDesc
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(22, 255, 255, 255))
                }
            attachPressFeel(this)
            setOnClickListener { onClick() }
        }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachPressFeel(
        view: View,
        pressedScale: Float = 0.90f,
    ) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(pressedScale).scaleY(pressedScale).alpha(0.76f).setDuration(85L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140L).start()
                }
            }
            false
        }
    }

    private fun startLoop() {
        if (loopRunning) return
        loopRunning = true
        lastFrameNs = 0L
        if (isAttachedToWindow) {
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun stopLoop() {
        loopRunning = false
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
    }

    private fun finishCollapseNow() {
        stopLoop()
        if (collapseNotified) return
        collapseNotified = true
        onCollapsed()
    }

    private fun isAnimatorDisabled(): Boolean =
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)

    private fun rgbToArgb(
        rgb: FloatArray,
        alpha: Int,
    ): Int {
        val r = (rgb.getOrElse(0) { 0.4f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val g = (rgb.getOrElse(1) { 0.7f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val b = (rgb.getOrElse(2) { 1f }.coerceIn(0f, 1f) * 255f).roundToInt()
        return Color.argb(alpha.coerceIn(0, 255), r, g, b)
    }

    private fun lerp(
        a: Float,
        b: Float,
        t: Float,
    ): Float = a + (b - a) * t

    companion object {
        private const val CARD_WIDTH_DP = 304f
        private const val PREVIEW_HEIGHT_DP = 176f
        private const val OPEN_SPRING_STIFFNESS = 520f
        private const val OPEN_SPRING_DAMPING = 0.84f
        private const val CLOSE_SPRING_STIFFNESS = 640f
        private const val CLOSE_SPRING_DAMPING = 0.90f
        private const val CONTENT_EXIT_SEC = 0.095f
        private const val DRAG_RESISTANCE = 0.70f
    }
}

private class MiniOrbAnchorView(
    context: Context,
) : View(context) {
    private val density = resources.displayMetrics.density
    private var palette = OverlayPalette.Aurora
    private var themeAccentRgb = floatArrayOf(0.478f, 0.635f, 0.969f)
    private var stops = GeminiEdgeShaders.resolvePalette(palette, themeAccentRgb)
    private var state = DeviceSessionUiState()
    private var iconBitmap = OverlayAppVisuals.appSquircleBitmap(context, "", (24f * density).roundToInt())
    private var loadedPackage: String? = null
    private var angleDeg = 0f
    private var lastFrameNs = 0L
    private var spinning = true

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(242, 16, 22, 38) }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * density }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val iconRect = RectF()
    private val matrix = Matrix()
    private var shader: SweepGradient? = null

    private val frameCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!spinning || !isAttachedToWindow) return
                val dt = if (lastFrameNs == 0L) 1f / 60f else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastFrameNs = frameTimeNanos
                angleDeg = (angleDeg + dt * 84f) % 360f
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

    init {
        setWillNotDraw(false)
    }

    fun setPalette(
        palette: OverlayPalette,
        themeAccentRgb: FloatArray,
    ) {
        this.palette = palette
        this.themeAccentRgb = themeAccentRgb.copyOf()
        stops = GeminiEdgeShaders.resolvePalette(palette, this.themeAccentRgb)
        shader = null
        invalidate()
    }

    fun updateState(next: DeviceSessionUiState) {
        state = next
        val pkg = next.currentPackage.trim()
        if (loadedPackage != pkg) {
            loadedPackage = pkg
            iconBitmap = OverlayAppVisuals.appSquircleBitmap(context, pkg, (24f * density).roundToInt())
        }
        val shouldSpin = !next.paused && next.phase != OverlayPhase.Manual
        if (spinning != shouldSpin) {
            spinning = shouldSpin
            if (spinning && isAttachedToWindow) {
                lastFrameNs = 0L
                Choreographer.getInstance().postFrameCallback(frameCallback)
            }
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (spinning) {
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onDetachedFromWindow() {
        runCatching { Choreographer.getInstance().removeFrameCallback(frameCallback) }
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = minOf(cx, cy) - 1f * density
        canvas.drawCircle(cx, cy, r, bgPaint)

        val isAmber = state.pendingApproval != null || state.pendingQuestion != null || state.heldForChat
        val isPaused = state.paused || state.phase == OverlayPhase.Manual
        if (isAmber) {
            ringPaint.shader = null
            ringPaint.color = Color.rgb(245, 158, 11)
        } else if (isPaused) {
            ringPaint.shader = null
            ringPaint.color = Color.rgb(34, 197, 94)
        } else {
            val s =
                shader ?: SweepGradient(
                    cx,
                    cy,
                    intArrayOf(
                        stopArgb(stops.c1),
                        stopArgb(stops.c2),
                        stopArgb(stops.c3),
                        stopArgb(stops.c4),
                        stopArgb(stops.c1),
                    ),
                    floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f),
                ).also { shader = it }
            matrix.setRotate(angleDeg, cx, cy)
            s.setLocalMatrix(matrix)
            ringPaint.shader = s
        }
        canvas.drawCircle(cx, cy, r - 1.2f * density, ringPaint)

        val half = 11f * density
        iconRect.set(cx - half, cy - half, cx + half, cy + half)
        if (!iconBitmap.isRecycled) {
            canvas.drawBitmap(iconBitmap, null, iconRect, bmpPaint)
        }
    }

    private fun stopArgb(rgb: FloatArray): Int {
        val r = (rgb.getOrElse(0) { 0.4f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val g = (rgb.getOrElse(1) { 0.7f }.coerceIn(0f, 1f) * 255f).roundToInt()
        val b = (rgb.getOrElse(2) { 1f }.coerceIn(0f, 1f) * 255f).roundToInt()
        return Color.rgb(r, g, b)
    }
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class SmartCropVdPreviewView(
    context: Context,
    private val onOpenFullScreen: () -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val cornerRadiusPx = 16f * density
    private val clipPath = Path()
    private val boundsRect = RectF()
    private val drawMatrix = Matrix()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.rgb(10, 14, 24) }
    private val borderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * density
            color = Color.argb(135, 96, 165, 250)
        }
    private val bottomFadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bottomFadeH = 0

    private val indicatorView = ActionIndicatorView(context)
    private val placeholderView =
        TextView(context).apply {
            text = context.getString(R.string.device_control_waiting_frame)
            setTextColor(Color.rgb(160, 176, 206))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            val p = (12f * density).roundToInt()
            setPadding(p, p, p, p)
        }

    private var currentFrame: Bitmap? = null
    private var lastRenderedMs = 0L
    private var displayW = 0
    private var displayH = 0
    private var currentCropY = 0f
    private var targetCropY = 0f
    private var focusYDisplay: Float? = null
    private var lastTapSeq = -1
    private var lastSwipeSeq = -1
    private var gliding = false

    private val glideCallback =
        object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!gliding || !isAttachedToWindow) return
                val delta = targetCropY - currentCropY
                if (abs(delta) < 0.75f) {
                    currentCropY = targetCropY
                    gliding = false
                    invalidate()
                    return
                }
                currentCropY += delta * 0.22f
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

    private val fullScreenButton =
        ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_vd_expand)?.mutate())
            setColorFilter(Color.rgb(242, 246, 255))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (8f * density).roundToInt()
            setPadding(pad, pad, pad, pad)
            contentDescription = context.getString(R.string.device_control_bubble_fullscreen)
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 11f * density
                    setColor(Color.argb(196, 10, 14, 26))
                    setStroke((1f * density).roundToInt().coerceAtLeast(1), Color.argb(72, 255, 255, 255))
                }
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN ->
                        v.animate().scaleX(0.90f).scaleY(0.90f).alpha(0.80f).setDuration(80L).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(130L).start()
                }
                false
            }
            setOnClickListener { onOpenFullScreen() }
        }

    init {
        setWillNotDraw(false)
        addView(placeholderView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(indicatorView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val fsSize = (34f * density).roundToInt()
        val fsMargin = (8f * density).roundToInt()
        addView(
            fullScreenButton,
            LayoutParams(fsSize, fsSize, Gravity.TOP or Gravity.END).apply {
                topMargin = fsMargin
                marginEnd = fsMargin
            },
        )
    }

    fun setBorderColor(argb: Int) {
        if (borderPaint.color != argb) {
            borderPaint.color = argb
            invalidate()
        }
    }

    fun resetForNewSession() {
        currentFrame = null
        focusYDisplay = null
        currentCropY = 0f
        targetCropY = 0f
        lastTapSeq = -1
        lastSwipeSeq = -1
        indicatorView.clear()
        placeholderView.visibility = View.VISIBLE
        invalidate()
    }

    fun setFrame(bmp: Bitmap?) {
        if (bmp == null || bmp.isRecycled) {
            currentFrame = null
            placeholderView.visibility = View.VISIBLE
            invalidate()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (currentFrame != null && now - lastRenderedMs < FRAME_THROTTLE_MS) return
        lastRenderedMs = now
        currentFrame = bmp
        if (bmp.width > 0 && bmp.height > 0) {
            displayW = bmp.width
            displayH = bmp.height
        }
        placeholderView.visibility = View.GONE
        recomputeTargetCrop()
        invalidate()
    }

    fun updateState(
        state: DeviceSessionUiState,
        spec: DisplaySpec?,
    ) {
        if (displayW <= 0 && spec != null) displayW = spec.width
        if (displayH <= 0 && spec != null) displayH = spec.height
        val w = displayW.takeIf { it > 0 } ?: 1080
        val h = displayH.takeIf { it > 0 } ?: 2400

        val tap = state.lastTap
        if (tap == null) {
            lastTapSeq = -1
        } else if (tap.seq != lastTapSeq) {
            lastTapSeq = tap.seq
            focusYDisplay = tap.y.toFloat()
            recomputeTargetCrop()
            val mapped = mapDisplayToView(tap.x.toFloat(), tap.y.toFloat(), w, h)
            if (mapped != null) {
                indicatorView.showTap(mapped.first, mapped.second, tap.label, tap.isTyping)
            }
        }

        val swipe = state.lastSwipe
        if (swipe == null) {
            lastSwipeSeq = -1
        } else if (swipe.seq != lastSwipeSeq) {
            lastSwipeSeq = swipe.seq
            focusYDisplay = (swipe.y1 + swipe.y2) * 0.5f
            recomputeTargetCrop()
            val p1 = mapDisplayToView(swipe.x1.toFloat(), swipe.y1.toFloat(), w, h)
            val p2 = mapDisplayToView(swipe.x2.toFloat(), swipe.y2.toFloat(), w, h)
            if (p1 != null && p2 != null) {
                indicatorView.showSwipe(p1.first, p1.second, p2.first, p2.second, swipe.label)
            }
        }
    }

    fun clear() {
        gliding = false
        runCatching { Choreographer.getInstance().removeFrameCallback(glideCallback) }
        currentFrame = null
        indicatorView.clear()
    }

    override fun onDetachedFromWindow() {
        gliding = false
        runCatching { Choreographer.getInstance().removeFrameCallback(glideCallback) }
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        boundsRect.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(boundsRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
        if (h != bottomFadeH && h > 0) {
            bottomFadeH = h
            bottomFadePaint.shader =
                LinearGradient(
                    0f,
                    (h - 22f * density).coerceAtLeast(0f),
                    0f,
                    h.toFloat(),
                    Color.TRANSPARENT,
                    Color.argb(140, 9, 12, 22),
                    Shader.TileMode.CLAMP,
                )
        }
        recomputeTargetCrop()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val bmp = currentFrame
        if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            val scale = width.toFloat() / bmp.width.toFloat()
            val scaledH = bmp.height * scale
            val maxScroll = (scaledH - height.toFloat()).coerceAtLeast(0f)
            val clampedY = currentCropY.coerceIn(0f, maxScroll)
            drawMatrix.reset()
            drawMatrix.setScale(scale, scale)
            drawMatrix.postTranslate(0f, -clampedY)
            canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
            if (maxScroll > 2f) {
                canvas.drawRect(0f, (height - 22f * density).coerceAtLeast(0f), width.toFloat(), height.toFloat(), bottomFadePaint)
            }
        }

        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)

        val inset = borderPaint.strokeWidth * 0.5f
        canvas.drawRoundRect(
            inset,
            inset,
            width - inset,
            height - inset,
            (cornerRadiusPx - inset).coerceAtLeast(1f),
            (cornerRadiusPx - inset).coerceAtLeast(1f),
            borderPaint,
        )
    }

    private fun recomputeTargetCrop() {
        val w = width
        val h = height
        val dw = displayW
        val dh = displayH
        if (w <= 0 || h <= 0 || dw <= 0 || dh <= 0) return
        val scale = w.toFloat() / dw.toFloat()
        val scaledH = dh * scale
        targetCropY = OrbCardLayout.computeSmartCropOffset(focusYDisplay, dh, scaledH, h.toFloat())
        if (abs(targetCropY - currentCropY) >= 1f && !gliding && isAttachedToWindow) {
            gliding = true
            Choreographer.getInstance().postFrameCallback(glideCallback)
        }
    }

    private fun mapDisplayToView(
        dx: Float,
        dy: Float,
        dw: Int,
        dh: Int,
    ): Pair<Float, Float>? {
        if (width <= 0 || height <= 0 || dw <= 0 || dh <= 0) return null
        val scale = width.toFloat() / dw.toFloat()
        val scaledH = dh * scale
        val maxScroll = (scaledH - height.toFloat()).coerceAtLeast(0f)
        val cropY = targetCropY.coerceIn(0f, maxScroll)
        val vx = (dx * scale).coerceIn(0f, width.toFloat())
        val vy = (dy * scale - cropY).coerceIn(0f, height.toFloat())
        return vx to vy
    }

    companion object {
        private const val FRAME_THROTTLE_MS = 85L
    }
}
