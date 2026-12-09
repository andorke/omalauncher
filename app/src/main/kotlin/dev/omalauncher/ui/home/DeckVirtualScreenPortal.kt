package dev.omalauncher.ui.home

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.system.devicecontrol.DeviceActionKind
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceSessionUiState
import dev.omalauncher.system.devicecontrol.OverlayPhase
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.tactilePress
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun DeckVirtualScreenPortal(
    deviceControl: DeviceControlHost?,
    motionVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (deviceControl == null || !deviceControl.available) return
    val sessionsUi by deviceControl.sessionsState.collectAsState()
    val virtuals = sessionsUi.virtualSessions
    val focused =
        virtuals.firstOrNull { it.sessionId == sessionsUi.focusedSessionId }
            ?: virtuals.firstOrNull()
    val visible = focused != null

    AnimatedVisibility(
        visible = visible,
        enter =
            scaleIn(spring(dampingRatio = 0.82f, stiffness = 540f), initialScale = 0.92f) +
                slideInVertically(spring(dampingRatio = 0.84f, stiffness = 520f)) { it / 3 } +
                fadeIn(tween(170)),
        exit =
            scaleOut(tween(110), targetScale = 0.92f) +
                slideOutVertically(tween(120)) { it / 3 } +
                fadeOut(tween(100)),
        modifier = modifier,
    ) {
        val session = focused ?: return@AnimatedVisibility
        val isAttention = session.pendingApproval != null || session.pendingQuestion != null || session.heldForChat
        val isPaused = session.paused || session.phase == OverlayPhase.Manual
        val scheme = MaterialTheme.colorScheme
        val phaseAngle =
            if (motionVisible && !isPaused) {
                val transition = rememberInfiniteTransition(label = "deckVdBorder")
                val angle by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = (2.0 * PI).toFloat(),
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(durationMillis = 4200, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                    label = "deckVdAngle",
                )
                angle
            } else {
                0.7f
            }

        val glowColors =
            when {
                isAttention -> listOf(Color(0xFFF59E0B), Color(0xFFFBBF24), Color(0xFFD97706), Color(0xFFF59E0B))
                isPaused -> listOf(Color(0xFF10B981), Color(0xFF34D399), Color(0xFF059669), Color(0xFF10B981))
                else -> listOf(Color(0xFF4D8EFF), Color(0xFF8B5CF6), Color(0xFF22D3EE), Color(0xFF4D8EFF))
            }
        val frameFlow = remember(session.sessionId) { deviceControl.framesFlow(session.sessionId) }
        val liveFrame by frameFlow.collectAsState()

        val locationTitle = formatDeckLocation(session)
        val statusText = formatDeckStatus(session)
        val statusColor =
            when {
                isAttention -> Color(0xFFFBBF24)
                isPaused -> Color(0xFF4ADE80)
                else -> Color(0xFF9FB2D6)
            }

        val shape = RoundedCornerShape(18.dp)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val r = 18.dp.toPx()
                        val cx = size.width * 0.5f + cos(phaseAngle) * size.width * 0.35f
                        val cy = size.height * 0.5f + sin(phaseAngle) * size.height * 0.6f
                        val brush =
                            Brush.linearGradient(
                                colors = glowColors,
                                start = Offset(cx - size.width * 0.5f, cy - size.height),
                                end = Offset(cx + size.width * 0.5f, cy + size.height),
                            )
                        drawRoundRect(
                            brush = brush,
                            topLeft = Offset(-1.5.dp.toPx(), -1.5.dp.toPx()),
                            size = Size(size.width + 3.dp.toPx(), size.height + 3.dp.toPx()),
                            cornerRadius = CornerRadius(r + 1.5.dp.toPx()),
                            alpha = if (isAttention) 0.42f else 0.24f,
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                    .clip(shape)
                    .background(Color(0xEB0E1322))
                    .border(
                        width = 1.dp,
                        brush =
                            Brush.linearGradient(
                                colors = glowColors.map { it.copy(alpha = if (isAttention) 0.85f else 0.58f) },
                            ),
                        shape = shape,
                    )
                    .tactilePress(
                        onTap = { deviceControl.openViewer(session.sessionId) },
                        hapticOnTap = true,
                    )
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (virtuals.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    virtuals.forEachIndexed { idx, item ->
                        val selected = item.sessionId == session.sessionId
                        val dotColor =
                            when {
                                item.pendingApproval != null || item.pendingQuestion != null || item.heldForChat -> Color(0xFFF59E0B)
                                item.paused || item.phase == OverlayPhase.Manual -> Color(0xFF22C55E)
                                else -> Color(0xFF4D8EFF)
                            }
                        val tabLabel =
                            item.currentAppLabel.trim()
                                .ifEmpty { item.goal.trim().take(12) }
                                .ifEmpty { stringResource(R.string.device_control_screen_n, idx + 1) }
                        Row(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (selected) Color(0x304D8EFF) else Color(0x14FFFFFF))
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) Color(0x997CC4FF) else Color(0x20FFFFFF),
                                        shape = CircleShape,
                                    )
                                    .tactilePress(
                                        onTap = { deviceControl.focusSession(item.sessionId) },
                                        hapticOnTap = true,
                                    )
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                            )
                            BasicText(
                                text = tabLabel,
                                style =
                                    Mono.copy(
                                        color = if (selected) Color(0xFFF3F7FF) else Color(0xFFA2B3D1),
                                        fontSize = 10.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DeckVdMicroPreview(
                    frame = liveFrame,
                    borderColor = glowColors.first().copy(alpha = 0.72f),
                    dotColor = glowColors.first(),
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    BasicText(
                        text = locationTitle,
                        style =
                            Mono.copy(
                                color = Color(0xFFF2F6FF),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        text = statusText,
                        style =
                            Mono.copy(
                                color = statusColor,
                                fontSize = 11.sp,
                            ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val pauseDesc =
                    stringResource(
                        if (isPaused) R.string.device_control_resume else R.string.device_control_pause,
                    )
                Box(
                    modifier =
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (isPaused) Color(0x3322C55E) else Color(0x1EFFFFFF))
                            .border(
                                1.dp,
                                if (isPaused) Color(0x8822C55E) else Color(0x2EFFFFFF),
                                CircleShape,
                            )
                            .semantics { contentDescription = pauseDesc }
                            .tactilePress(
                                onTap = {
                                    if (isPaused) {
                                        deviceControl.resumeSession(session.sessionId)
                                    } else {
                                        deviceControl.pauseSession(session.sessionId)
                                    }
                                },
                                hapticOnTap = true,
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(12.dp)) {
                        val fg = if (isPaused) Color(0xFF4ADE80) else Color(0xFFE5EEFF)
                        if (isPaused) {
                            val p =
                                Path().apply {
                                    moveTo(size.width * 0.25f, size.height * 0.14f)
                                    lineTo(size.width * 0.88f, size.height * 0.50f)
                                    lineTo(size.width * 0.25f, size.height * 0.86f)
                                    close()
                                }
                            drawPath(p, color = fg)
                        } else {
                            val barW = size.width * 0.26f
                            val barH = size.height * 0.72f
                            val top = size.height * 0.14f
                            val r = CornerRadius(1.5.dp.toPx())
                            drawRoundRect(fg, Offset(size.width * 0.16f, top), Size(barW, barH), r)
                            drawRoundRect(fg, Offset(size.width * 0.58f, top), Size(barW, barH), r)
                        }
                    }
                }

                val stopDesc = stringResource(R.string.device_control_stop)
                Box(
                    modifier =
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0x2CEF4444))
                            .border(1.dp, Color(0x66EF4444), CircleShape)
                            .semantics { contentDescription = stopDesc }
                            .tactilePress(
                                onTap = { deviceControl.stopSession(session.sessionId) },
                                hapticOnTap = true,
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(10.dp)) {
                        drawRoundRect(
                            color = Color(0xFFFCA5A5),
                            topLeft = Offset(size.width * 0.14f, size.height * 0.14f),
                            size = Size(size.width * 0.72f, size.height * 0.72f),
                            cornerRadius = CornerRadius(2.dp.toPx()),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckVdMicroPreview(
    frame: Bitmap?,
    borderColor: Color,
    dotColor: Color,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier =
            Modifier
                .width(48.dp)
                .height(34.dp)
                .clip(shape)
                .background(Color(0xFF0A0E19))
                .border(1.2.dp, borderColor, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (frame != null && !frame.isRecycled) {
            val img = remember(frame) { frame.asImageBitmap() }
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Canvas(Modifier.size(14.dp)) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val r = size.minDimension * 0.45f
                val inner = r * 0.28f
                val star =
                    Path().apply {
                        moveTo(cx, cy - r)
                        quadraticTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + r, cy)
                        quadraticTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + r)
                        quadraticTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - r, cy)
                        quadraticTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - r)
                        close()
                    }
                drawPath(star, color = dotColor)
            }
        }
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
        )
    }
}

@Composable
private fun formatDeckLocation(state: DeviceSessionUiState): String {
    val app = state.currentAppLabel.trim()
    val ctx = state.screenContext.trim()
    return when {
        app.isNotEmpty() && ctx.isNotEmpty() && !ctx.equals(app, ignoreCase = true) -> "$app · $ctx"
        app.isNotEmpty() -> app
        ctx.isNotEmpty() -> ctx
        state.goal.isNotBlank() -> state.goal.trim()
        else -> stringResource(R.string.device_control_deck_vd_working)
    }
}

@Composable
private fun formatDeckStatus(state: DeviceSessionUiState): String {
    val approval = state.pendingApproval
    if (approval != null) {
        return stringResource(R.string.device_control_confirm_action, approval.label)
    }
    if (state.pendingQuestion != null) {
        return state.pendingQuestion.question.ifBlank { stringResource(R.string.device_control_notif_needs_reply) }
    }
    if (state.heldForChat) {
        return state.heldQuestion.trim().ifEmpty { stringResource(R.string.device_control_notif_waiting_chat) }
    }
    if (state.paused || state.phase == OverlayPhase.Manual) {
        return stringResource(R.string.device_control_paused_short)
    }
    val target = state.actionTarget.trim()
    return when (state.actionKind) {
        DeviceActionKind.Starting -> stringResource(R.string.device_control_action_starting)
        DeviceActionKind.Opening ->
            if (target.isNotEmpty()) stringResource(R.string.device_control_action_opening, target)
            else stringResource(R.string.device_control_action_starting)
        DeviceActionKind.Observing -> stringResource(R.string.device_control_action_observing)
        DeviceActionKind.Tapping ->
            if (target.isNotEmpty()) stringResource(R.string.device_control_action_tapping, target)
            else stringResource(R.string.device_control_action_tapping_generic)
        DeviceActionKind.Typing -> stringResource(R.string.device_control_action_typing)
        DeviceActionKind.Swiping -> stringResource(R.string.device_control_action_swiping)
        DeviceActionKind.KeyPress -> stringResource(R.string.device_control_action_key)
    }
}
