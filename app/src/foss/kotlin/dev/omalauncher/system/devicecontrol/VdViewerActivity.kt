package dev.omalauncher.system.devicecontrol

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.omalauncher.R
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.devicecontrol.overlay.ActionIndicatorView
import dev.omalauncher.system.devicecontrol.overlay.DeviceActionFormatter
import dev.omalauncher.system.devicecontrol.overlay.GeminiEdgeOverlayView
import dev.omalauncher.system.devicecontrol.overlay.GeminiEdgeShaders
import dev.omalauncher.system.devicecontrol.overlay.OverlayAppVisuals
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

data class FittedRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    val right: Float
        get() = left + width

    val bottom: Float
        get() = top + height

    fun contains(
        x: Float,
        y: Float,
    ): Boolean = width > 0f && height > 0f && x >= left && x <= right && y >= top && y <= bottom
}

object VdCoordinateMapper {
    fun toDisplay(
        tapX: Float,
        tapY: Float,
        viewW: Int,
        viewH: Int,
        displayW: Int,
        displayH: Int,
    ): Pair<Int, Int> {
        if (viewW <= 0 || viewH <= 0 || displayW <= 0 || displayH <= 0) return 0 to 0
        val nx = (tapX / viewW.toFloat()).coerceIn(0f, 1f)
        val ny = (tapY / viewH.toFloat()).coerceIn(0f, 1f)
        val dx = (nx * displayW.toFloat()).roundToInt().coerceIn(0, displayW - 1)
        val dy = (ny * displayH.toFloat()).roundToInt().coerceIn(0, displayH - 1)
        return dx to dy
    }

    fun fitRect(
        viewW: Int,
        viewH: Int,
        displayW: Int,
        displayH: Int,
    ): FittedRect {
        if (viewW <= 0 || viewH <= 0 || displayW <= 0 || displayH <= 0) {
            return FittedRect(0f, 0f, 0f, 0f)
        }
        val scale = min(viewW.toFloat() / displayW.toFloat(), viewH.toFloat() / displayH.toFloat())
        val fittedW = displayW.toFloat() * scale
        val fittedH = displayH.toFloat() * scale
        val left = (viewW.toFloat() - fittedW) * 0.5f
        val top = (viewH.toFloat() - fittedH) * 0.5f
        return FittedRect(left = left, top = top, width = fittedW, height = fittedH)
    }

    fun toDisplayFitted(
        tapX: Float,
        tapY: Float,
        viewW: Int,
        viewH: Int,
        displayW: Int,
        displayH: Int,
        clampOutside: Boolean = false,
    ): Pair<Int, Int>? {
        val rect = fitRect(viewW, viewH, displayW, displayH)
        if (rect.width <= 0f || rect.height <= 0f) return null
        if (!clampOutside && !rect.contains(tapX, tapY)) return null
        val nx = ((tapX - rect.left) / rect.width).coerceIn(0f, 1f)
        val ny = ((tapY - rect.top) / rect.height).coerceIn(0f, 1f)
        val dx = (nx * displayW.toFloat()).roundToInt().coerceIn(0, displayW - 1)
        val dy = (ny * displayH.toFloat()).roundToInt().coerceIn(0, displayH - 1)
        return dx to dy
    }

    fun toViewFitted(
        displayX: Float,
        displayY: Float,
        viewW: Int,
        viewH: Int,
        displayW: Int,
        displayH: Int,
    ): Pair<Float, Float>? {
        val rect = fitRect(viewW, viewH, displayW, displayH)
        if (rect.width <= 0f || rect.height <= 0f) return null
        val nx = (displayX / displayW.toFloat()).coerceIn(0f, 1f)
        val ny = (displayY / displayH.toFloat()).coerceIn(0f, 1f)
        val vx = rect.left + nx * rect.width
        val vy = rect.top + ny * rect.height
        return vx to vy
    }
}

class VdViewerActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val bridge = VdSessionBridgeHolder.current
        if (bridge == null) {
            finish()
            return
        }
        val sid = intent?.getStringExtra(EXTRA_SESSION_ID)?.takeIf { it.isNotBlank() }
        if (sid != null && bridge.sessionsState.value.actionTarget(sid) == null) {
            finish()
            return
        }
        sid?.let { bridge.focusSession(it) }
        if (intent?.getBooleanExtra(EXTRA_HANDOFF_AFTER_UNLOCK, false) == true) {
            handleHandoffAfterUnlock(bridge, sid)
        }
        setContent {
            LauncherDirection {
                VdViewerScreen(
                    bridge = bridge,
                    onMinimize = { finish() },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        VdSessionBridgeHolder.current?.setViewerVisible(true)
    }

    override fun onStop() {
        VdSessionBridgeHolder.current?.setViewerVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val sid = intent.getStringExtra(EXTRA_SESSION_ID)?.takeIf { it.isNotBlank() }
        val bridge = VdSessionBridgeHolder.current
        if (sid != null && bridge?.sessionsState?.value?.actionTarget(sid) == null) return
        sid?.let { bridge?.focusSession(it) }
        if (bridge != null && intent.getBooleanExtra(EXTRA_HANDOFF_AFTER_UNLOCK, false)) {
            handleHandoffAfterUnlock(bridge, sid)
        }
    }

    private fun handleHandoffAfterUnlock(
        bridge: VdSessionBridge,
        sessionId: String?,
    ) {
        val km = getSystemService(KeyguardManager::class.java)
        if (km != null && km.isKeyguardLocked) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        lifecycleScope.launch {
                            runCatching { bridge.handOffToMainAndAwait(sessionId) }
                            finish()
                        }
                    }

                    override fun onDismissCancelled() {
                        finish()
                    }
                },
            )
        } else {
            lifecycleScope.launch {
                runCatching { bridge.handOffToMainAndAwait(sessionId) }
                finish()
            }
        }
    }

    companion object {
        private const val REQUEST_CODE = 1004
        private const val EXTRA_SESSION_ID = "dev.omalauncher.extra.VD_SESSION_ID"
        private const val EXTRA_HANDOFF_AFTER_UNLOCK = "dev.omalauncher.extra.VD_HANDOFF_AFTER_UNLOCK"
        internal const val EXIT_FINISH_DELAY_MS = (GeminiEdgeShaders.EXIT_DURATION_SEC * 1000f).toLong()

        fun open(
            context: Context,
            sessionId: String? = null,
            handoffAfterUnlock: Boolean = false,
        ): Boolean {
            val intent =
                Intent(context, VdViewerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (!sessionId.isNullOrBlank()) {
                        putExtra(EXTRA_SESSION_ID, sessionId)
                        data = android.net.Uri.fromParts("oma-view", sessionId, null)
                    }
                    if (handoffAfterUnlock) {
                        putExtra(EXTRA_HANDOFF_AFTER_UNLOCK, true)
                    }
                }
            return runCatching { context.startActivity(intent) }.isSuccess
        }

        fun pendingIntent(
            context: Context,
            sessionId: String? = null,
        ): PendingIntent {
            val intent =
                Intent(context, VdViewerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (!sessionId.isNullOrBlank()) {
                        putExtra(EXTRA_SESSION_ID, sessionId)
                        data = android.net.Uri.fromParts("oma-view", sessionId, null)
                    }
                }
            return PendingIntent.getActivity(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

private fun Modifier.blockMirrorTouches(): Modifier = pointerInput(Unit) {}

@Composable
private fun ViewerFrameLayer(
    frames: StateFlow<Bitmap?>,
    onFrameSizeChanged: (Int, Int) -> Unit,
) {
    val frame by frames.collectAsStateWithLifecycle()
    val currentFrame = frame
    LaunchedEffect(currentFrame?.width, currentFrame?.height) {
        if (currentFrame != null && !currentFrame.isRecycled && currentFrame.width > 0 && currentFrame.height > 0) {
            onFrameSizeChanged(currentFrame.width, currentFrame.height)
        }
    }
    if (currentFrame != null && !currentFrame.isRecycled) {
        val bitmap = remember(currentFrame) { currentFrame.asImageBitmap() }
        Image(
            bitmap = bitmap,
            contentDescription = stringResource(R.string.device_control_viewer_title),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        BasicText(
            text = stringResource(R.string.device_control_waiting_frame),
            style = Mono.copy(color = Color(0xFFB8C0D4), fontSize = TextSize.Body),
        )
    }
}

@Composable
private fun VdViewerScreen(
    bridge: VdSessionBridge,
    onMinimize: () -> Unit,
) {
    val sessionsUi by bridge.sessionsState.collectAsStateWithLifecycle()
    val virtualSessions = sessionsUi.virtualSessions
    val uiState =
        virtualSessions.firstOrNull { it.sessionId == sessionsUi.focusedSessionId }
            ?: virtualSessions.firstOrNull()
            ?: sessionsUi.focused
    if (virtualSessions.isEmpty()) {
        LaunchedEffect(Unit) { onMinimize() }
        return
    }
    androidx.compose.runtime.key(uiState.sessionId) {
        ViewerSession(bridge, onMinimize, sessionsUi, uiState)
    }
}

@Composable
private fun ViewerSession(
    bridge: VdSessionBridge,
    onMinimize: () -> Unit,
    sessionsUi: DeviceControlUiState,
    uiState: DeviceSessionUiState,
) {
    val virtualSessions = sessionsUi.virtualSessions
    val activeSessionId = uiState.sessionId
    val latestSessionId by rememberUpdatedState(activeSessionId)
    val framesFlow = remember(activeSessionId) { bridge.framesFlow(activeSessionId) }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val hostView = LocalView.current

    var mirrorSize by remember { mutableStateOf(IntSize.Zero) }
    var frameWidth by remember { mutableIntStateOf(0) }
    var frameHeight by remember { mutableIntStateOf(0) }
    var keyboardOpen by remember { mutableStateOf(false) }
    var dockCollapsed by remember { mutableStateOf(false) }
    val inputState = rememberTextFieldState()
    val replyState = rememberTextFieldState()
    var activeQuestionId by remember { mutableStateOf<String?>(null) }
    val indicatorViewState = remember { mutableStateOf<ActionIndicatorView?>(null) }
    val edgeViewState = remember { mutableStateOf<GeminiEdgeOverlayView?>(null) }
    var lastTapSeq by remember(activeSessionId) { mutableIntStateOf(-1) }
    var lastSwipeSeq by remember(activeSessionId) { mutableIntStateOf(-1) }

    val spec = bridge.displaySpec(activeSessionId)
    val displayW = frameWidth.takeIf { it > 0 } ?: spec?.width ?: DeviceControlSession.DEFAULT_SCREEN_WIDTH
    val displayH = frameHeight.takeIf { it > 0 } ?: spec?.height ?: DeviceControlSession.DEFAULT_SCREEN_HEIGHT
    val manualMode = uiState.paused || uiState.phase == OverlayPhase.Manual
    val hasBlockingCard = uiState.pendingApproval != null || uiState.pendingQuestion != null
    val effectiveEdgePhase =
        when {
            uiState.phase == OverlayPhase.Exit -> OverlayPhase.Exit
            uiState.heldForChat || hasBlockingCard -> OverlayPhase.AwaitingUser
            manualMode -> OverlayPhase.Manual
            uiState.phase == OverlayPhase.Idle -> OverlayPhase.Processing
            else -> uiState.phase
        }
    val latestPhase by rememberUpdatedState(effectiveEdgePhase)
    val latestPalette by rememberUpdatedState(uiState.palette)
    val latestManualMode by rememberUpdatedState(manualMode)
    val latestBlockingCard by rememberUpdatedState(hasBlockingCard)

    val appBadgeBitmap =
        remember(uiState.currentPackage) {
            val sizePx = (24f * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(24)
            OverlayAppVisuals.appSquircleBitmap(context, uiState.currentPackage, sizePx).asImageBitmap()
        }

    val ensurePausedForInput: () -> Unit = {
        if (!latestManualMode) {
            hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            bridge.onPause(latestSessionId)
        }
    }

    val openChatAndClose: () -> Unit = {
        bridge.openChat()
        onMinimize()
    }

    BackHandler {
        onMinimize()
    }

    LaunchedEffect(hasBlockingCard, keyboardOpen) {
        if (hasBlockingCard || keyboardOpen) {
            dockCollapsed = false
        }
    }

    LaunchedEffect(uiState.active, uiState.mode, uiState.phase) {
        when {
            !uiState.active || uiState.mode != DisplayMode.Virtual || uiState.phase == OverlayPhase.Idle -> onMinimize()
            uiState.phase == OverlayPhase.Exit -> {
                delay(VdViewerActivity.EXIT_FINISH_DELAY_MS)
                onMinimize()
            }
        }
    }

    LaunchedEffect(uiState.pendingQuestion?.waitId) {
        val nextId = uiState.pendingQuestion?.waitId
        if (nextId != activeQuestionId) {
            activeQuestionId = nextId
            replyState.clearText()
        }
    }

    LaunchedEffect(edgeViewState.value, uiState.palette, uiState.paletteVersion, effectiveEdgePhase) {
        val edge = edgeViewState.value ?: return@LaunchedEffect
        edge.setPalette(uiState.palette, bridge.themeAccentRgb())
        edge.setPhase(effectiveEdgePhase)
    }

    DisposableEffect(lifecycleOwner, edgeViewState.value, indicatorViewState.value) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> {
                        edgeViewState.value?.pauseLoop()
                        indicatorViewState.value?.clear()
                    }
                    Lifecycle.Event.ON_START -> {
                        val edge = edgeViewState.value ?: return@LifecycleEventObserver
                        edge.setPalette(latestPalette, bridge.themeAccentRgb())
                        edge.setPhase(latestPhase)
                        edge.resumeLoop()
                    }
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(uiState.lastTap, mirrorSize, displayW, displayH, indicatorViewState.value) {
        val indicator = indicatorViewState.value ?: return@LaunchedEffect
        val tap = uiState.lastTap ?: return@LaunchedEffect
        if (tap.seq == lastTapSeq || mirrorSize.width <= 0 || mirrorSize.height <= 0) return@LaunchedEffect
        lastTapSeq = tap.seq
        VdCoordinateMapper.toViewFitted(
            displayX = tap.x.toFloat(),
            displayY = tap.y.toFloat(),
            viewW = mirrorSize.width,
            viewH = mirrorSize.height,
            displayW = displayW,
            displayH = displayH,
        )?.let { (vx, vy) ->
            indicator.showTap(vx, vy, tap.label, tap.isTyping)
        }
    }

    LaunchedEffect(uiState.lastSwipe, mirrorSize, displayW, displayH, indicatorViewState.value) {
        val indicator = indicatorViewState.value ?: return@LaunchedEffect
        val swipe = uiState.lastSwipe ?: return@LaunchedEffect
        if (swipe.seq == lastSwipeSeq || mirrorSize.width <= 0 || mirrorSize.height <= 0) return@LaunchedEffect
        lastSwipeSeq = swipe.seq
        val p1 =
            VdCoordinateMapper.toViewFitted(
                displayX = swipe.x1.toFloat(),
                displayY = swipe.y1.toFloat(),
                viewW = mirrorSize.width,
                viewH = mirrorSize.height,
                displayW = displayW,
                displayH = displayH,
            )
        val p2 =
            VdCoordinateMapper.toViewFitted(
                displayX = swipe.x2.toFloat(),
                displayY = swipe.y2.toFloat(),
                viewW = mirrorSize.width,
                viewH = mirrorSize.height,
                displayW = displayW,
                displayH = displayH,
            )
        if (p1 != null && p2 != null) {
            indicator.showSwipe(p1.first, p1.second, p2.first, p2.second, swipe.label)
        }
    }

    val topDotColor =
        when {
            uiState.heldForChat || hasBlockingCard -> Color(0xFFF59E0B)
            manualMode -> Color(0xFF22C55E)
            else -> Color(0xFF4D8EFF)
        }
    val topBorderColor =
        when {
            uiState.heldForChat || hasBlockingCard -> Color(0x88F59E0B)
            manualMode -> Color(0x7022C55E)
            else -> Color(0x40FFFFFF)
        }
    val locationBadge =
        remember(uiState.currentAppLabel, uiState.screenContext) {
            val app = uiState.currentAppLabel.trim()
            val ctx = uiState.screenContext.trim()
            when {
                app.isNotEmpty() && ctx.isNotEmpty() && !ctx.equals(app, ignoreCase = true) -> "$app · $ctx"
                app.isNotEmpty() -> app
                ctx.isNotEmpty() -> ctx
                else -> ""
            }
        }
    val topHeadline =
        when {
            uiState.heldForChat -> uiState.heldQuestion.ifBlank { stringResource(R.string.device_control_notif_waiting_chat) }
            manualMode -> stringResource(R.string.device_control_manual_banner)
            locationBadge.isNotEmpty() -> locationBadge
            else -> viewerActionLine(uiState)
        }
    val minimizeDesc = stringResource(R.string.device_control_viewer_minimize)

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color(0xFF07080D)),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 8.dp, start = 14.dp, end = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(Color(0xE60C101A))
                            .border(1.dp, topBorderColor, CircleShape)
                            .then(
                                if (uiState.heldForChat) {
                                    Modifier.clickable(onClick = openChatAndClose)
                                } else {
                                    Modifier.blockMirrorTouches()
                                },
                            )
                            .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.size(24.dp)) {
                        Image(
                            bitmap = appBadgeBitmap,
                            contentDescription = null,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(7.dp)),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(topDotColor)
                                    .border(1.5.dp, Color(0xFF0C101A), CircleShape),
                        )
                    }

                    BasicText(
                        text = topHeadline,
                        style =
                            Mono.copy(
                                color = if (uiState.heldForChat) Color(0xFFFEF3C7) else Color(0xFFF3F4F8),
                                fontSize = TextSize.Small,
                                fontWeight = FontWeight.Medium,
                            ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )

                    Box(
                        modifier =
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(0x1EFFFFFF))
                                .semantics { contentDescription = minimizeDesc }
                                .clickable {
                                    hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onMinimize()
                                },
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_vd_chevron_down),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(Color(0xFFE2E8F0)),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                if (virtualSessions.size > 1) {
                    Row(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(Color(0xCC0C101A))
                                .border(1.dp, Color(0x2EFFFFFF), CircleShape)
                                .blockMirrorTouches()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        virtualSessions.forEachIndexed { index, session ->
                            val selected = session.sessionId == uiState.sessionId
                            val pillDot =
                                when {
                                    session.pendingApproval != null || session.pendingQuestion != null || session.heldForChat -> Color(0xFFF59E0B)
                                    session.paused || session.phase == OverlayPhase.Manual -> Color(0xFF22C55E)
                                    else -> Color(0xFF4D8EFF)
                                }
                            val label =
                                session.currentAppLabel.trim()
                                    .ifEmpty { session.goal.trim().take(12) }
                                    .ifEmpty { stringResource(R.string.device_control_screen_n, index + 1) }
                            Row(
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .background(if (selected) Color(0x384D8EFF) else Color.Transparent)
                                        .border(
                                            width = 1.dp,
                                            color = if (selected) Color(0x997CC4FF) else Color.Transparent,
                                            shape = CircleShape,
                                        )
                                        .clickable {
                                            hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            indicatorViewState.value?.clear()
                                            bridge.focusSession(session.sessionId)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(pillDot),
                                )
                                BasicText(
                                    text = label,
                                    modifier = Modifier.widthIn(max = 112.dp),
                                    style =
                                        Mono.copy(
                                            color = if (selected) Color(0xFFF4F7FF) else Color(0xFF9FB1D4),
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF0A0D16))
                        .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(18.dp))
                        .onSizeChanged { mirrorSize = it }
                        .pointerInput(mirrorSize, displayW, displayH) {
                            val slopPx = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = true)
                                if (latestBlockingCard) return@awaitEachGesture
                                val startPos = down.position
                                val startMs = SystemClock.uptimeMillis()
                                var lastPos = startPos
                                var maxDist = 0f
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val activeChange = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                                    if (activeChange != null) {
                                        lastPos = activeChange.position
                                        val dist = hypot(lastPos.x - startPos.x, lastPos.y - startPos.y)
                                        if (dist > maxDist) maxDist = dist
                                        activeChange.consume()
                                    }
                                    if (event.changes.none { it.pressed }) break
                                }
                                val elapsedMs = (SystemClock.uptimeMillis() - startMs).coerceIn(120L, 1200L)
                                val vw = mirrorSize.width
                                val vh = mirrorSize.height
                                if (maxDist <= slopPx) {
                                    val mapped =
                                        VdCoordinateMapper.toDisplayFitted(
                                            tapX = startPos.x,
                                            tapY = startPos.y,
                                            viewW = vw,
                                            viewH = vh,
                                            displayW = displayW,
                                            displayH = displayH,
                                            clampOutside = false,
                                        )
                                    if (mapped != null) {
                                        ensurePausedForInput()
                                        indicatorViewState.value?.showTap(startPos.x, startPos.y)
                                        val sid = latestSessionId
                                        scope.launch { bridge.manualTap(sid, mapped.first, mapped.second) }
                                    }
                                } else {
                                    val p1 =
                                        VdCoordinateMapper.toDisplayFitted(
                                            tapX = startPos.x,
                                            tapY = startPos.y,
                                            viewW = vw,
                                            viewH = vh,
                                            displayW = displayW,
                                            displayH = displayH,
                                            clampOutside = false,
                                        )
                                    val p2 =
                                        VdCoordinateMapper.toDisplayFitted(
                                            tapX = lastPos.x,
                                            tapY = lastPos.y,
                                            viewW = vw,
                                            viewH = vh,
                                            displayW = displayW,
                                            displayH = displayH,
                                            clampOutside = true,
                                        )
                                    if (p1 != null && p2 != null) {
                                        ensurePausedForInput()
                                        val clampedEndView =
                                            VdCoordinateMapper.toViewFitted(
                                                displayX = p2.first.toFloat(),
                                                displayY = p2.second.toFloat(),
                                                viewW = vw,
                                                viewH = vh,
                                                displayW = displayW,
                                                displayH = displayH,
                                            )
                                        val endX = clampedEndView?.first ?: lastPos.x
                                        val endY = clampedEndView?.second ?: lastPos.y
                                        indicatorViewState.value?.showSwipe(startPos.x, startPos.y, endX, endY)
                                        val sid = latestSessionId
                                        scope.launch {
                                            bridge.manualSwipe(sid, p1.first, p1.second, p2.first, p2.second, elapsedMs)
                                        }
                                    }
                                }
                            }
                        },
                contentAlignment = Alignment.Center,
            ) {
                ViewerFrameLayer(
                    frames = framesFlow,
                    onFrameSizeChanged = { w, h ->
                        frameWidth = w
                        frameHeight = h
                    },
                )

                AndroidView(
                    factory = { ctx ->
                        ActionIndicatorView(ctx).also { indicatorViewState.value = it }
                    },
                    onRelease = { view ->
                        view.clear()
                        if (indicatorViewState.value === view) {
                            indicatorViewState.value = null
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        AndroidView(
            factory = { ctx ->
                GeminiEdgeOverlayView(ctx).apply {
                    setIntensity(GeminiEdgeOverlayView.VIEWER_INTENSITY)
                    setPalette(uiState.palette, bridge.themeAccentRgb())
                    setPhase(effectiveEdgePhase)
                }.also { edgeViewState.value = it }
            },
            update = { view ->
                view.setIntensity(GeminiEdgeOverlayView.VIEWER_INTENSITY)
                view.setPalette(uiState.palette, bridge.themeAccentRgb())
                view.setPhase(effectiveEdgePhase)
            },
            onRelease = { view ->
                view.stopImmediately()
                if (edgeViewState.value === view) {
                    edgeViewState.value = null
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val approval = uiState.pendingApproval
            val question = uiState.pendingQuestion

            if (approval != null) {
                ViewerApprovalCard(
                    approval = approval,
                    onAllow = { bridge.onApproval(ApprovalOutcome.Allow, latestSessionId) },
                    onDeny = { bridge.onApproval(ApprovalOutcome.Deny, latestSessionId) },
                )
            } else if (question != null) {
                ViewerQuestionCard(
                    question = question,
                    state = replyState,
                    onSend = {
                        val trimmed = replyState.text.toString().trim()
                        if (trimmed.isNotEmpty()) {
                            bridge.onAnswer(trimmed, latestSessionId)
                            replyState.clearText()
                        }
                    },
                    onStop = {
                        bridge.onStop(latestSessionId)
                        if (virtualSessions.size <= 1) onMinimize()
                    },
                )
            } else if (keyboardOpen) {
                ViewerInlineKeyboardBar(
                    state = inputState,
                    onSendText = {
                        val text = inputState.text.toString()
                        if (text.isNotEmpty()) {
                            ensurePausedForInput()
                            inputState.clearText()
                            val sid = latestSessionId
                            scope.launch { bridge.manualPasteText(sid, text) }
                        }
                    },
                    onEnterKey = {
                        ensurePausedForInput()
                        val sid = latestSessionId
                        scope.launch { bridge.manualKey(sid, KeyEvent.KEYCODE_ENTER) }
                    },
                    onBackKey = {
                        ensurePausedForInput()
                        val sid = latestSessionId
                        scope.launch { bridge.manualKey(sid, KeyEvent.KEYCODE_BACK) }
                    },
                )
            }

            val toggleDockDesc = stringResource(R.string.device_control_viewer_dock_toggle)
            var dragAccum by remember { mutableFloatStateOf(0f) }

            AnimatedVisibility(
                visible = !dockCollapsed,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0xEB0E111B))
                            .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(24.dp))
                            .blockMirrorTouches()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragStart = { dragAccum = 0f },
                                    onVerticalDrag = { _, delta -> dragAccum += delta },
                                    onDragEnd = {
                                        if (dragAccum > 36f && !hasBlockingCard && !keyboardOpen) {
                                            hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            dockCollapsed = true
                                        }
                                        dragAccum = 0f
                                    },
                                )
                            }
                            .padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .width(34.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(Color(0x44FFFFFF))
                                .semantics { contentDescription = toggleDockDesc }
                                .clickable {
                                    if (!hasBlockingCard && !keyboardOpen) {
                                        hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        dockCollapsed = true
                                    }
                                },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when {
                            uiState.heldForChat -> {
                                ViewerActionButton(
                                    iconRes = R.drawable.ic_vd_chat,
                                    label = stringResource(R.string.device_control_notif_open_chat),
                                    bg = Color(0xFFF59E0B),
                                    fg = Color(0xFF1C1002),
                                    modifier = Modifier.weight(1f),
                                    onClick = openChatAndClose,
                                )
                            }
                            manualMode -> {
                                ViewerActionButton(
                                    iconRes = R.drawable.ic_vd_play,
                                    label = stringResource(R.string.device_control_resume),
                                    bg = Color(0xFF22C55E),
                                    fg = Color(0xFF042211),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        keyboardOpen = false
                                        bridge.onResume(latestSessionId)
                                    },
                                )
                            }
                            else -> {
                                ViewerActionButton(
                                    iconRes = R.drawable.ic_vd_pause,
                                    label = stringResource(R.string.device_control_pause),
                                    bg = Color(0xFF4D8EFF),
                                    fg = Color(0xFF051126),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        bridge.onPause(latestSessionId)
                                    },
                                )
                            }
                        }

                        if (manualMode) {
                            ViewerIconSquareButton(
                                iconRes = R.drawable.ic_vd_back,
                                desc = stringResource(R.string.device_control_back),
                                bg = Color(0x26FFFFFF),
                                fg = Color(0xFFF3F4F8),
                                onClick = {
                                    hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    val sid = latestSessionId
                                    scope.launch { bridge.manualKey(sid, KeyEvent.KEYCODE_BACK) }
                                },
                            )
                        }

                        ViewerIconSquareButton(
                            iconRes = R.drawable.ic_vd_keyboard,
                            desc = stringResource(R.string.device_control_keyboard),
                            bg = if (keyboardOpen) Color(0xFF3B82F6) else Color(0x26FFFFFF),
                            fg = if (keyboardOpen) Color(0xFF071124) else Color(0xFFF3F4F8),
                            onClick = {
                                hostView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                keyboardOpen = !keyboardOpen
                            },
                        )

                        ViewerIconSquareButton(
                            iconRes = R.drawable.ic_vd_stop,
                            desc = stringResource(R.string.device_control_stop),
                            bg = Color(0x40EF4444),
                            fg = Color(0xFFFCA5A5),
                            onClick = {
                                hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                bridge.onStop(latestSessionId)
                                if (virtualSessions.size <= 1) onMinimize()
                            },
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = dockCollapsed,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(Color(0xCC0E111B))
                            .border(1.dp, Color(0x38FFFFFF), CircleShape)
                            .semantics { contentDescription = toggleDockDesc }
                            .clickable {
                                hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                dockCollapsed = false
                            }
                            .padding(horizontal = 24.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .width(34.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(Color(0x99FFFFFF)),
                    )
                }
            }
        }
    }
}

@Composable
private fun viewerActionLine(uiState: DeviceSessionUiState): String {
    val context = LocalContext.current
    val action =
        DeviceActionFormatter.formatActionOnly(
            context = context,
            kind = uiState.actionKind,
            target = uiState.actionTarget,
            screenContext = uiState.screenContext,
            appLabel = uiState.currentAppLabel,
        )
    val app = uiState.currentAppLabel.trim()
    return if (app.isNotEmpty() && uiState.actionKind != DeviceActionKind.Opening && uiState.actionKind != DeviceActionKind.Observing) {
        stringResource(R.string.device_control_confirm_action_in_app, app, action)
    } else {
        action
    }
}

@Composable
private fun ViewerActionButton(
    @DrawableRes iconRes: Int,
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            modifier
                .height(38.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            colorFilter = ColorFilter.tint(fg),
            modifier = Modifier.size(15.dp),
        )
        BasicText(
            text = label,
            style = Mono.copy(color = fg, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ViewerIconSquareButton(
    @DrawableRes iconRes: Int,
    desc: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bg)
                .semantics { contentDescription = desc }
                .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            colorFilter = ColorFilter.tint(fg),
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
private fun ViewerControlPill(
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            modifier
                .height(36.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = Mono.copy(color = fg, fontSize = TextSize.Small, fontWeight = FontWeight.Medium),
            maxLines = 1,
        )
    }
}

@Composable
private fun ViewerInlineKeyboardBar(
    state: TextFieldState,
    onSendText: () -> Unit,
    onEnterKey: () -> Unit,
    onBackKey: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF2121521))
                .border(1.dp, Color(0x404D8EFF), RoundedCornerShape(18.dp))
                .blockMirrorTouches()
                .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val textStyle = Mono.copy(color = Color(0xFFF3F4F8), fontSize = TextSize.Body)
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = textStyle,
            cursorBrush = SolidColor(Color(0xFF4D8EFF)),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { onSendText() },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1A1F2E))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            decorator = { inner ->
                Box {
                    if (state.text.isEmpty()) {
                        BasicText(
                            text = stringResource(R.string.device_control_input_hint),
                            style = textStyle.copy(color = Color(0xFF7A8298)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ViewerControlPill(
                label = stringResource(R.string.device_control_send),
                bg = Color(0xFF4D8EFF),
                fg = Color(0xFF071124),
                modifier = Modifier.weight(1f),
                onClick = onSendText,
            )
            ViewerControlPill(
                label = stringResource(R.string.device_control_enter),
                bg = Color(0x2EFFFFFF),
                fg = Color(0xFFF3F4F8),
                onClick = onEnterKey,
            )
            ViewerControlPill(
                label = stringResource(R.string.device_control_back),
                bg = Color(0x2EFFFFFF),
                fg = Color(0xFFF3F4F8),
                onClick = onBackKey,
            )
        }
    }
}

@Composable
private fun ViewerApprovalCard(
    approval: PendingApproval,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF50F1118))
                .border(1.5.dp, Color(0xA6F59E0B), RoundedCornerShape(22.dp))
                .blockMirrorTouches()
                .padding(16.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(Color(0x2AF59E0B))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            BasicText(
                text = stringResource(R.string.device_control_confirm_badge),
                style = Mono.copy(color = Color(0xFFFBBF24), fontSize = 11.sp, fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(8.dp))
        BasicText(
            text = stringResource(R.string.device_control_confirm_title),
            style = Mono.copy(color = Color(0xFFF3F4F8), fontSize = TextSize.Item, fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.height(4.dp))
        val detail =
            if (approval.appPackage.isNotBlank()) {
                stringResource(R.string.device_control_confirm_action_in_app, approval.label, approval.appPackage)
            } else {
                stringResource(R.string.device_control_confirm_action, approval.label)
            }
        BasicText(
            text = detail,
            style = Mono.copy(color = Color(0xFFB8C0D4), fontSize = TextSize.Small),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ViewerActionButton(
                iconRes = R.drawable.ic_vd_check,
                label = stringResource(R.string.device_control_allow),
                bg = Color(0xFF22C55E),
                fg = Color(0xFF052E16),
                modifier = Modifier.weight(1f),
                onClick = onAllow,
            )
            ViewerActionButton(
                iconRes = R.drawable.ic_vd_stop,
                label = stringResource(R.string.device_control_deny),
                bg = Color(0x40EF4444),
                fg = Color(0xFFFCA5A5),
                modifier = Modifier.weight(1f),
                onClick = onDeny,
            )
        }
    }
}

@Composable
private fun ViewerQuestionCard(
    question: PendingQuestion,
    state: TextFieldState,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF50F1118))
                .border(1.5.dp, Color(0xA04D8EFF), RoundedCornerShape(22.dp))
                .blockMirrorTouches()
                .padding(16.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(Color(0x2C4D8EFF))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            BasicText(
                text = stringResource(R.string.device_control_question_badge),
                style = Mono.copy(color = Color(0xFF8AB4FF), fontSize = 11.sp, fontWeight = FontWeight.Bold),
            )
        }
        Spacer(Modifier.height(8.dp))
        BasicText(
            text = question.question,
            style = Mono.copy(color = Color(0xFFF3F4F8), fontSize = TextSize.Body),
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        val textStyle = Mono.copy(color = Color(0xFFF3F4F8), fontSize = TextSize.Body)
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
            textStyle = textStyle,
            cursorBrush = SolidColor(Color(0xFF4D8EFF)),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { onSend() },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF181C28))
                    .border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            decorator = { inner ->
                Box {
                    if (state.text.isEmpty()) {
                        BasicText(
                            text = stringResource(R.string.device_control_reply_hint),
                            style = textStyle.copy(color = Color(0xFF7A8298)),
                            maxLines = 1,
                        )
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ViewerControlPill(
                label = stringResource(R.string.device_control_send),
                bg = Color(0xFF4D8EFF),
                fg = Color(0xFF080C18),
                modifier = Modifier.weight(1f),
                onClick = onSend,
            )
            ViewerIconSquareButton(
                iconRes = R.drawable.ic_vd_stop,
                desc = stringResource(R.string.device_control_stop),
                bg = Color(0x40EF4444),
                fg = Color(0xFFFCA5A5),
                onClick = onStop,
            )
        }
    }
}
