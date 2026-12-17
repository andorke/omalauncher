package dev.omalauncher.digitalassistant.ui

import dev.omalauncher.ui.LocalNothingSurfaceColors
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import dev.omalauncher.ui.home.GooseKingMatrix
import dev.omalauncher.ui.home.MascotActivityClassifier
import dev.omalauncher.ui.home.MascotNameBadge
import dev.omalauncher.ui.home.awakeForTransition
import kotlin.math.roundToInt
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.ui.SpeechActionSlot
import dev.omalauncher.ui.home.AgentPickerPopover
import dev.omalauncher.ui.home.AssistantTaskSheet
import dev.omalauncher.ui.home.JumpToBottomButton
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.home.SessionInspectPopover
import dev.omalauncher.voice.AgentUsageTracker

internal fun DrawScope.drawDeckReveal(
    progress: Float,
    edge: DockEdge,
    centerY: Float,
    pocketWidth: Float,
    pocketHeight: Float,
    bar: Float,
    density: Float,
    fill: Color,
) {
    val bounds = deckRevealBounds(size, progress, edge, centerY, pocketWidth, pocketHeight, bar, density)
    val pad = (if (edge == DockEdge.Bottom) 18f else 32f) * density * (1f - progress)
    drawRoundRect(fill, bounds.topLeft, bounds.size, CornerRadius(pad))
}

internal fun deckRevealBounds(
    size: Size,
    progress: Float,
    edge: DockEdge,
    centerY: Float,
    pocketWidth: Float,
    pocketHeight: Float,
    bar: Float,
    density: Float,
): Rect {
    val bottom = edge == DockEdge.Bottom
    val rest = 1f - progress
    val width = if (bottom) size.width else size.width - (size.width - pocketWidth) * rest
    val start = if (bottom) size.height - bar + 18f * density else centerY - pocketHeight * .5f
    val end = if (bottom) size.height else centerY + pocketHeight * .5f
    val top = start * rest
    val height = end * rest + size.height * progress - top
    val pad = (if (bottom) 18f else 32f) * density * rest
    return Rect(
        Offset(if (edge == DockEdge.Right) size.width - width else -pad, top),
        Size(width + pad * (if (bottom) 2f else 1f), height),
    )
}

internal fun hasDeckArrowRoom(side: Boolean, speaking: Boolean, heightDp: Float): Boolean =
    !side || heightDp >= if (speaking) 216f else 128f

@Composable
internal fun DeckSurface(progress: Float, focusY: Float, modifier: Modifier) {
    val colors = LocalNothingSurfaceColors.current
    val frame = RoundedCornerShape(24.dp)
    Box(
        modifier.graphicsLayer {
            alpha = ((progress - .78f) / .22f).coerceIn(0f, 1f)
            scaleX = .94f + alpha * .06f
            scaleY = scaleX
        }.border(1.dp, colors.border, frame).clip(frame).drawWithCache {
            val pitch = 16.dp.toPx()
            val area = size
            val dots = buildList {
                var y = pitch / 2
                while (y < area.height) {
                    var x = area.width / 2 % pitch
                    while (x < area.width) {
                        add(Offset(x, y))
                        x += pitch
                    }
                    y += pitch
                }
            }
            val glow = Brush.radialGradient(
                listOf(colors.signal.copy(alpha = .07f), Color.Transparent),
                center = Offset(size.width / 2, focusY),
                radius = size.width.coerceAtLeast(1f) * .75f,
            )
            onDrawBehind {
                drawRect(colors.deckFill)
                drawRect(glow)
                drawPoints(dots, PointMode.Points, colors.dotTint.copy(alpha = .12f), 1.25.dp.toPx(), StrokeCap.Round)
            }
        },
    )
}

@Composable
internal fun DeckPortrait(
    runtime: Runtime,
    history: AssistantHistory,
    size: Dp,
    centerY: Float,
    progress: Float,
    modifier: Modifier,
) {
    val tab = history.tab
    val pose = runtime.voice.gooseState.awakeForTransition()
    val entrance = ((progress - .86f) / .14f).coerceIn(0f, 1f)
    Box(
        modifier.offset { IntOffset(0, (centerY - size.toPx() / 2).roundToInt()) }
            .size(size).graphicsLayer {
                scaleX = .5f + .5f * entrance
                scaleY = scaleX
            },
        contentAlignment = Alignment.Center,
    ) {
        GooseKingMatrix(
            state = pose,
            size = size,
            activity = tab?.let { MascotActivityClassifier.classify(pose, it.lastAct) },
            actions = tab?.gooseActions,
        )
        if (size > 56.dp) {
            MascotNameBadge(
                stringResource(R.string.digital_assistant_petr_name),
                Modifier.align(Alignment.BottomCenter).offset(y = 7.dp).graphicsLayer {
                    alpha = ((size.value - 56f) / 10f).coerceIn(0f, 1f) * entrance
                },
                compact = true,
            )
        }
    }
}

internal enum class AssistantMenu { Agent, Session, Attach, Tasks, Apps }

@Composable
internal fun AssistantDeckHeader(
    runtime: Runtime,
    history: AssistantHistory,
    progress: Float,
    portraitGap: Dp,
    reading: Boolean,
    stopReading: () -> Unit,
    settings: () -> Unit,
    dismiss: () -> Unit,
    modifier: Modifier,
) {
    val hub = runtime.agentHub
    val active = history.tab
    val clipboard = LocalClipboardManager.current
    val activity = LocalActivity.current
    val terminalTitle = stringResource(R.string.activity_terminal)
    val menu = history.menu
    val installed = active != null && runtime.voice.voiceAgents.any { it.bin == active.bin }
    val scope = rememberCoroutineScope()
    val close = { history.menu = null }
    fun open(action: () -> Unit) {
        close()
        runCatching(action).onSuccess { dismiss() }
    }
    BackHandler(menu != null, close)
    Box(modifier.graphicsLayer {
        alpha = ((progress - .55f) / .45f).coerceIn(0f, 1f)
        translationY = -30.dp.toPx() * (1f - progress)
    }) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 13.dp).height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val badge = active?.takeIf { installed }?.let { AgentUsageTracker.formatCompactBadge(it.usageState) }
            val label = active?.takeIf { installed }?.label?.uppercase() ?: stringResource(R.string.deck_install_agents)
            DeckPillContent(
                listOfNotNull(label, badge ?: active?.contextPercent?.let { "$it%" }).joinToString("  ·  "),
                Modifier.weight(1f),
                agent = true,
            ) {
                if (active == null) settings() else history.menu = AssistantMenu.Agent
            }
            Box(Modifier.width(portraitGap))
            Box(Modifier.weight(1f).padding(end = 48.dp), contentAlignment = Alignment.CenterEnd) {
                if (reading) SpeechActionSlot(true, stopReading)
                else DeckPill(active?.sessionTitle?.takeIf { it.isNotBlank() } ?: stringResource(R.string.deck_session_title)) {
                    if (!installed) settings() else history.menu = AssistantMenu.Session
                }
            }
        }
        if (menu == null && history.scroll.canScrollForward) {
            JumpToBottomButton(
                hasActivity = active?.busy == true,
                onClick = {
                    history.stopFollowing()
                    scope.launch {
                        val last = history.scroll.layoutInfo.totalItemsCount - 1
                        if (last >= 0) history.scroll.animateScrollToItem(last, history.scroll.layoutInfo.viewportSize.height)
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 78.dp).size(48.dp),
            )
        }
        if (menu != null && active != null) {
            Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = close))
            Box(Modifier.padding(horizontal = 10.dp, vertical = 50.dp)
                .align(when (menu) {
                    AssistantMenu.Agent, AssistantMenu.Apps -> Alignment.TopStart
                    AssistantMenu.Session -> Alignment.TopEnd
                    AssistantMenu.Attach -> Alignment.BottomStart
                    AssistantMenu.Tasks -> Alignment.Center
                })) {
                when (menu) {
                    AssistantMenu.Tasks -> AssistantTaskSheet(
                        coordinator = runtime.assistantTasks,
                        linuxAvailable = runtime.linuxRunning,
                        onContinueTask = { id -> runtime.continueAssistantTask(id) },
                        onEnableBackgroundAndCheck = { runtime.enableAssistantBackgroundAndCheck() },
                        onDismiss = close,
                    )
                    AssistantMenu.Apps -> Column(
                        Modifier.width(256.dp).clip(RoundedCornerShape(22.dp))
                            .background(LocalNothingSurfaceColors.current.headerPillFill)
                            .verticalScroll(rememberScrollState()).padding(8.dp),
                    ) {
                        for (app in runtime.linuxApps.apps) {
                            DeckPill(app.name, Modifier.fillMaxWidth()) {
                                if (runtime.linuxRunning && app in runtime.linuxApps.apps) open { runtime.launch(app) }
                                else close()
                            }
                        }
                    }
                    AssistantMenu.Agent -> AgentPickerPopover(
                        runtime, { close(); settings() }, null, hub, active, runtime.style, false,
                        hub.approvalMode, hub::setApprovalMode, { hub.setEffort(it, active.bin) }, null,
                        { hub.selectTab(it); close() },
                        { hub.newSession(active.bin); close() },
                        {
                            if (runtime.linuxRunning) open {
                                runtime.terminal("cd ${shellQuote(active.activeCwd)}; exec bash", terminalTitle)
                            } else {
                                close()
                                settings()
                            }
                        },
                        assistantActions = {
                            DeckPill(stringResource(R.string.assistant_tasks_title), Modifier.fillMaxWidth()) {
                                history.menu = AssistantMenu.Tasks
                            }
                            DeckPill(stringResource(R.string.settings_linux), Modifier.fillMaxWidth()) {
                                open { runtime.openSettings(SettingsPage.Linux) }
                            }
                            if (runtime.linuxRunning) {
                                DeckPill(stringResource(R.string.deck_attach_files), Modifier.fillMaxWidth()) {
                                    open { runtime.openFiles(active.activeCwd) }
                                }
                                if (runtime.linuxApps.apps.isNotEmpty()) {
                                    DeckPill(listOf(stringResource(R.string.onesearch_all_apps), stringResource(R.string.settings_linux)).joinToString(" · "), Modifier.fillMaxWidth()) {
                                        history.menu = AssistantMenu.Apps
                                    }
                                }
                            }
                        },
                    )
                    AssistantMenu.Session -> SessionInspectPopover(
                        active, hub.tabs, hub.approvalMode, hub::setApprovalMode,
                        { hub.setEffort(it, active.bin) }, { clipboard.setText(AnnotatedString(it)) },
                    )
                    AssistantMenu.Attach -> Column(
                        Modifier.width(220.dp).clip(RoundedCornerShape(22.dp))
                            .background(LocalNothingSurfaceColors.current.headerPillFill)
                            .verticalScroll(rememberScrollState()).padding(8.dp),
                    ) {
                        for (source in AssistantAttachmentSource.entries) {
                            DeckPill(stringResource(source.label), Modifier.fillMaxWidth()) {
                                close()
                                if (!runtime.bootstrap.rootfsReady) settings()
                                else if (activity != null) AssistantPickActivity.open(activity, runtime, active, source)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DeckPill(text: String, modifier: Modifier = Modifier, click: () -> Unit) {
    DeckPillContent(text, modifier, false, click)
}

@Composable
private fun DeckPillContent(text: String, modifier: Modifier, agent: Boolean, click: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = click), contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier.clip(CircleShape).background(LocalNothingSurfaceColors.current.headerPillFill)
                .border(1.dp, LocalNothingSurfaceColors.current.border, CircleShape).padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (agent) {
                Box(Modifier.padding(end = 6.dp).size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
            BasicText(
                text, Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp),
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 12.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun AssistantSetupAction(runtime: Runtime, settings: () -> Unit) {
    val stopped = runtime.linuxStopped
    DeckPill(stringResource(if (stopped) R.string.linux_start else R.string.settings_title)) {
        if (stopped) runtime.startLinux() else settings()
    }
}

@Composable
internal fun AssistantAttachButton(history: AssistantHistory, progress: Float) {
    val ink = MaterialTheme.colorScheme.onSurface
    GooseButton(stringResource(R.string.deck_attach_title), { history.menu = AssistantMenu.Attach },
        modifier = Modifier.width((48f * progress).dp).height(48.dp).graphicsLayer { alpha = progress }) {
        androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
            drawLine(ink, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx())
            drawLine(ink, Offset(center.x, 0f), Offset(center.x, size.height), 2.dp.toPx())
        }
    }
}
