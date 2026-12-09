package dev.omalauncher.system.devicecontrol

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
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
import dev.omalauncher.R
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.devicecontrol.overlay.ActionIndicatorView
import dev.omalauncher.system.devicecontrol.overlay.GeminiEdgeOverlayView
import dev.omalauncher.system.devicecontrol.overlay.GeminiEdgeShaders
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import kotlinx.coroutines.delay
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
        setContent {
            LauncherDirection {
                VdViewerScreen(
                    bridge = bridge,
                    onMinimize = { finish() },
                )
            }
        }
    }

    companion object {
        private const val REQUEST_CODE = 1004
        internal const val EXIT_FINISH_DELAY_MS = (GeminiEdgeShaders.EXIT_DURATION_SEC * 1000f).toLong()

        fun open(context: Context) {
            val intent =
                Intent(context, VdViewerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            runCatching { context.startActivity(intent) }
        }

        fun pendingIntent(context: Context): PendingIntent {
            val intent =
                Intent(context, VdViewerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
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

@Composable
private fun VdViewerScreen(
    bridge: VdSessionBridge,
    onMinimize: () -> Unit,
) {
    val uiState by bridge.state.collectAsState()
    val frame by bridge.frames.collectAsState()
    val scope = rememberCoroutineScope()

    var mirrorSize by remember { mutableStateOf(IntSize.Zero) }
    var keyboardOpen by remember { mutableStateOf(false) }
    val inputState = rememberTextFieldState()
    val replyState = rememberTextFieldState()
    var activeQuestionId by remember { mutableStateOf<String?>(null) }
    val indicatorViewState = remember { mutableStateOf<ActionIndicatorView?>(null) }
    var lastTapSeq by remember { mutableIntStateOf(-1) }
    var lastSwipeSeq by remember { mutableIntStateOf(-1) }

    val spec = bridge.displaySpec()
    val displayW = frame?.width?.takeIf { it > 0 } ?: spec?.width ?: DeviceControlSession.DEFAULT_SCREEN_WIDTH
    val displayH = frame?.height?.takeIf { it > 0 } ?: spec?.height ?: DeviceControlSession.DEFAULT_SCREEN_HEIGHT
    val manualMode = uiState.paused || uiState.phase == OverlayPhase.Manual

    BackHandler {
        onMinimize()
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

    LaunchedEffect(uiState.lastTap, mirrorSize, displayW, displayH) {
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
            indicatorViewState.value?.showTap(vx, vy)
        }
    }

    LaunchedEffect(uiState.lastSwipe, mirrorSize, displayW, displayH) {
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
            indicatorViewState.value?.showSwipe(p1.first, p1.second, p2.first, p2.second)
        }
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color(0xFF07080D)),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .onSizeChanged { mirrorSize = it }
                    .pointerInput(manualMode, mirrorSize, displayW, displayH) {
                        if (!manualMode) return@pointerInput
                        val slopPx = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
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
                                    indicatorViewState.value?.showTap(startPos.x, startPos.y)
                                    scope.launch { bridge.manualTap(mapped.first, mapped.second) }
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
                                    indicatorViewState.value?.showSwipe(startPos.x, startPos.y, lastPos.x, lastPos.y)
                                    scope.launch {
                                        bridge.manualSwipe(p1.first, p1.second, p2.first, p2.second, elapsedMs)
                                    }
                                }
                            }
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            val currentFrame = frame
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

        AndroidView(
            factory = { ctx -> GeminiEdgeOverlayView(ctx) },
            update = { view ->
                view.setPalette(uiState.palette, bridge.themeAccentRgb())
                view.setPhase(uiState.phase)
            },
            onRelease = { view -> view.stopImmediately() },
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 10.dp, start = 14.dp, end = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val dotColor =
                when {
                    uiState.pendingApproval != null || uiState.pendingQuestion != null -> Color(0xFFF59E0B)
                    manualMode -> Color(0xFF22C55E)
                    else -> Color(0xFF4D8EFF)
                }
            Row(
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(Color(0xD90E1018))
                        .border(1.dp, Color(0x38FFFFFF), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                )
                BasicText(
                    text = stringResource(R.string.device_control_viewer_title),
                    style = Mono.copy(color = Color(0xFFF3F4F8), fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    text = stringResource(R.string.device_control_step_of, uiState.step, uiState.maxSteps),
                    style = Mono.copy(color = Color(0xFFA7B1C8), fontSize = TextSize.Small),
                    maxLines = 1,
                )
                if (manualMode) {
                    BasicText(
                        text = stringResource(R.string.device_control_paused_short),
                        style = Mono.copy(color = Color(0xFF4ADE80), fontSize = TextSize.Small),
                        maxLines = 1,
                    )
                }
            }

            AnimatedVisibility(visible = manualMode, enter = fadeIn(), exit = fadeOut()) {
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xCC0F172A))
                            .border(1.dp, Color(0x6622C55E), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    BasicText(
                        text = stringResource(R.string.device_control_manual_banner),
                        style = Mono.copy(color = Color(0xFFDCFCE7), fontSize = 11.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val approval = uiState.pendingApproval
            val question = uiState.pendingQuestion

            if (approval != null) {
                ViewerApprovalCard(
                    approval = approval,
                    onAllow = { bridge.onApproval(ApprovalOutcome.Allow) },
                    onHandOff = {
                        bridge.onApproval(ApprovalOutcome.HandOffToMain)
                        onMinimize()
                    },
                    onDeny = { bridge.onApproval(ApprovalOutcome.Deny) },
                )
            } else if (question != null) {
                ViewerQuestionCard(
                    question = question,
                    state = replyState,
                    onSend = {
                        val trimmed = replyState.text.toString().trim()
                        if (trimmed.isNotEmpty()) {
                            bridge.onAnswer(trimmed)
                            replyState.clearText()
                        }
                    },
                    onStop = {
                        bridge.onStop()
                        onMinimize()
                    },
                )
            } else if (keyboardOpen) {
                ViewerInlineKeyboardBar(
                    state = inputState,
                    onSendText = {
                        val text = inputState.text.toString()
                        if (text.isNotEmpty()) {
                            inputState.clearText()
                            scope.launch { bridge.manualPasteText(text) }
                        }
                    },
                    onEnterKey = {
                        scope.launch { bridge.manualKey(KeyEvent.KEYCODE_ENTER) }
                    },
                    onBackKey = {
                        scope.launch { bridge.manualKey(KeyEvent.KEYCODE_BACK) }
                    },
                )
            }

            Row(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xEB10121B))
                        .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(22.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ViewerControlPill(
                    label =
                        if (manualMode) {
                            "▶ ${stringResource(R.string.device_control_resume)}"
                        } else {
                            "✋ ${stringResource(R.string.device_control_take_control)}"
                        },
                    bg = if (manualMode) Color(0xFF16A34A) else Color(0x2EFFFFFF),
                    fg = if (manualMode) Color(0xFF042211) else Color(0xFFF3F4F8),
                    onClick = {
                        if (manualMode) bridge.onResume() else bridge.onPause()
                    },
                )

                val kbLabel = stringResource(R.string.device_control_keyboard)
                ViewerControlPill(
                    label = "⌨",
                    bg = if (keyboardOpen) Color(0xFF3B82F6) else Color(0x2EFFFFFF),
                    fg = if (keyboardOpen) Color(0xFF071124) else Color(0xFFF3F4F8),
                    modifier = Modifier.semantics { contentDescription = kbLabel },
                    onClick = { keyboardOpen = !keyboardOpen },
                )

                ViewerControlPill(
                    label = "↗ ${stringResource(R.string.device_control_on_screen)}",
                    bg = Color(0x384D8EFF),
                    fg = Color(0xFFBFDBFE),
                    onClick = {
                        bridge.onHandOffToMain()
                        onMinimize()
                    },
                )

                ViewerControlPill(
                    label = "✕ ${stringResource(R.string.device_control_stop)}",
                    bg = Color(0x40EF4444),
                    fg = Color(0xFFFCA5A5),
                    onClick = {
                        bridge.onStop()
                        onMinimize()
                    },
                )
            }
        }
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
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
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
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF2121521))
                .border(1.dp, Color(0x404D8EFF), RoundedCornerShape(18.dp))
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
    onHandOff: () -> Unit,
    onDeny: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF50F1118))
                .border(1.5.dp, Color(0xA6F59E0B), RoundedCornerShape(22.dp))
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
            ViewerControlPill(
                label = "✓ ${stringResource(R.string.device_control_allow)}",
                bg = Color(0xFF22C55E),
                fg = Color(0xFF052E16),
                modifier = Modifier.weight(1f),
                onClick = onAllow,
            )
            ViewerControlPill(
                label = "↗ ${stringResource(R.string.device_control_on_screen)}",
                bg = Color(0x384D8EFF),
                fg = Color(0xFFBFDBFE),
                modifier = Modifier.weight(1f),
                onClick = onHandOff,
            )
            ViewerControlPill(
                label = "✕ ${stringResource(R.string.device_control_deny)}",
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
            Spacer(Modifier.width(4.dp))
            ViewerControlPill(
                label = "✕ ${stringResource(R.string.device_control_stop)}",
                bg = Color(0x40EF4444),
                fg = Color(0xFFFCA5A5),
                modifier = Modifier.weight(1f),
                onClick = onStop,
            )
        }
    }
}
