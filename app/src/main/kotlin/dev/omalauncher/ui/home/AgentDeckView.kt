package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class AgentDeckMode(val id: String) {
    Split("split"),
    Full("full"),
    Collapsed("collapsed"),
    ;

    companion object {
        fun fromId(id: String?): AgentDeckMode = entries.firstOrNull { it.id == id } ?: Split
    }
}

fun isAgentDeckActive(
    deckEnabled: Boolean,
    faceShowing: Boolean,
    activePage: Int,
    homePage: Int,
    panelShown: Boolean,
): Boolean = deckEnabled && !faceShowing && activePage == homePage && !panelShown

@Composable
fun AgentDeckView(
    runtime: Runtime,
    hub: AgentHub,
    glance: GlanceStore,
    mode: AgentDeckMode,
    onModeChange: (AgentDeckMode) -> Unit,
    onOpenAgents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = hub.activeTab
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GlanceRibbon(glance)

        if (active == null) {
            EmptyDeckNotice(onOpenAgents)
            return@Column
        }

        if (mode == AgentDeckMode.Collapsed) {
            CollapsedTicker(
                tab = active,
                onExpand = { onModeChange(AgentDeckMode.Split) },
            )
            return@Column
        }

        val hasApproval = active.approvals.isNotEmpty()
        val cardShape = RoundedCornerShape(24.dp)
        val borderColor = if (hasApproval) LauncherStyle.signalColor else Palette.border
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(cardShape)
                .background(Palette.surface.copy(alpha = 0.96f))
                .border(1.dp, borderColor, cardShape)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            MagneticAgentTabBar(
                tabs = hub.tabs,
                activeBin = active.bin,
                onSelect = hub::selectTab,
                onCollapse = { onModeChange(AgentDeckMode.Collapsed) },
                onNewSession = { hub.newSession(active.bin) },
            )

            val openTerminal = {
                val cmd = "cd ${shellQuote(active.cwd)} && ${active.bin}; exec bash"
                val found = runtime.agents.installed.firstOrNull { it.bin == active.bin }
                runtime.terminal(cmd, found?.name ?: active.label, found)
            }
            val toggleFull = {
                onModeChange(if (mode == AgentDeckMode.Full) AgentDeckMode.Split else AgentDeckMode.Full)
            }

            if (LauncherStyle.agentDeckStatusTop) {
                AgentDeckStatusBar(
                    tab = active,
                    onOpenTerminal = openTerminal,
                    onToggleFull = toggleFull,
                    fullMode = mode == AgentDeckMode.Full,
                )
            }

            GooseHeroStrip(active)

            var prevIndex by remember { mutableIntStateOf(0) }
            val currentIndex = hub.tabs.indexOfFirst { it.bin == active.bin }.coerceAtLeast(0)
            val direction = if (currentIndex >= prevIndex) 1 else -1
            LaunchedEffect(currentIndex) { prevIndex = currentIndex }

            AnimatedContent(
                targetState = active.bin,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    (slideInHorizontally { w -> direction * (w / 5) } + fadeIn()) togetherWith
                        (slideOutHorizontally { w -> -direction * (w / 5) } + fadeOut())
                },
                label = "agentTabFeed",
            ) { bin ->
                val tab = hub.tab(bin) ?: active
                AgentTabFeed(
                    tab = tab,
                    hub = hub,
                    onOpenAgents = onOpenAgents,
                    hasInstalledAgent = runtime.agents.installed.any { it.bin == tab.bin },
                )
            }

            if (!LauncherStyle.agentDeckStatusTop) {
                AgentDeckStatusBar(
                    tab = active,
                    onOpenTerminal = openTerminal,
                    onToggleFull = toggleFull,
                    fullMode = mode == AgentDeckMode.Full,
                )
            }
        }
    }
}

@Composable
private fun GlanceRibbon(glance: GlanceStore) {
    val item = glance.activeItem()
    val count = glance.items.size
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.surface.copy(alpha = 0.88f))
            .border(1.dp, if (item.urgent) LauncherStyle.signalColor.copy(alpha = 0.55f) else Palette.border, RoundedCornerShape(16.dp))
            .tactilePress(onTap = { glance.cycle() }, hapticOnTap = true)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(if (item.urgent) LauncherStyle.signalColor else Palette.muted),
        )
        BasicText(
            item.tag,
            style = Display.copy(color = if (item.urgent) LauncherStyle.signalColor else Palette.muted, fontSize = 10.sp),
            maxLines = 1,
            softWrap = false,
        )
        BasicText(
            item.headline,
            Modifier.weight(1f),
            style = Mono.copy(color = Palette.foreground, fontSize = 12.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        item.tempLabel?.let { temp ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                WxDotIcon(item.wx, LauncherStyle.signalColor)
                BasicText(
                    temp,
                    style = Display.copy(color = Palette.foreground, fontSize = 11.sp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (count > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (i in 0 until count.coerceAtMost(5)) {
                    Box(
                        Modifier
                            .size(if (i == glance.activeIndex) 5.dp else 3.5.dp)
                            .clip(CircleShape)
                            .background(if (i == glance.activeIndex) LauncherStyle.signalColor else Palette.border),
                    )
                }
            }
        }
    }
}

@Composable
private fun WxDotIcon(
    kind: WxKind,
    color: Color,
) {
    Canvas(Modifier.size(12.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.width * 0.14f
        when (kind) {
            WxKind.Sun -> {
                drawCircle(color, r * 1.4f, Offset(cx, cy))
                drawCircle(color.copy(alpha = 0.6f), r * 0.6f, Offset(cx, r))
                drawCircle(color.copy(alpha = 0.6f), r * 0.6f, Offset(cx, size.height - r))
                drawCircle(color.copy(alpha = 0.6f), r * 0.6f, Offset(r, cy))
                drawCircle(color.copy(alpha = 0.6f), r * 0.6f, Offset(size.width - r, cy))
            }
            WxKind.Rain, WxKind.Storm -> {
                drawCircle(color.copy(alpha = 0.8f), r * 1.2f, Offset(cx - r, cy - r * 0.6f))
                drawCircle(color.copy(alpha = 0.8f), r * 1.1f, Offset(cx + r, cy - r * 0.6f))
                drawCircle(color, r * 0.7f, Offset(cx - r, cy + r * 1.6f))
                drawCircle(color, r * 0.7f, Offset(cx + r, cy + r * 1.6f))
            }
            else -> {
                drawCircle(color.copy(alpha = 0.85f), r * 1.25f, Offset(cx - r * 0.8f, cy))
                drawCircle(color.copy(alpha = 0.85f), r * 1.1f, Offset(cx + r * 0.9f, cy + r * 0.2f))
            }
        }
    }
}

@Composable
private fun MagneticAgentTabBar(
    tabs: List<AgentTab>,
    activeBin: String,
    onSelect: (String) -> Unit,
    onCollapse: () -> Unit,
    onNewSession: () -> Unit,
) {
    val density = LocalDensity.current
    val bounds = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
    val pillX = remember { Animatable(0f) }
    val pillW = remember { Animatable(0f) }

    LaunchedEffect(activeBin, bounds[activeBin]) {
        val target = bounds[activeBin] ?: return@LaunchedEffect
        if (pillW.value == 0f) {
            pillX.snapTo(target.first)
            pillW.snapTo(target.second)
        } else {
            launch { pillX.animateTo(target.first, MotionSpecs.TabPillSpring) }
            launch { pillW.animateTo(target.second, MotionSpecs.TabPillSpring) }
        }
    }

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
        ) {
            if (pillW.value > 0f) {
                Box(
                    Modifier
                        .offset { IntOffset(pillX.value.roundToInt(), 0) }
                        .width(with(density) { pillW.value.toDp() })
                        .height(28.dp)
                        .clip(CircleShape)
                        .background(Palette.foreground),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (t in tabs) {
                    val selected = t.bin == activeBin
                    val live = t.phase != VoiceSession.Phase.Off
                    Row(
                        Modifier
                            .height(28.dp)
                            .onGloballyPositioned { coords ->
                                bounds[t.bin] = coords.positionInParent().x to coords.size.width.toFloat()
                            }.clip(CircleShape)
                            .clickable { onSelect(t.bin) }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (selected || live) {
                            Box(
                                Modifier
                                    .size(if (selected) 5.dp else 4.dp)
                                    .clip(CircleShape)
                                    .background(if (live) LauncherStyle.signalColor else Palette.muted),
                            )
                        }
                        BasicText(
                            t.label.uppercase(),
                            style =
                                Display.copy(
                                    color = if (selected) Palette.background else Palette.muted,
                                    fontSize = 11.sp,
                                ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        Box(
            Modifier
                .height(26.dp)
                .clip(CircleShape)
                .background(Palette.background)
                .border(1.dp, Palette.border, CircleShape)
                .tactilePress(onTap = onNewSession, hapticOnTap = true)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                stringResource(R.string.deck_new_session),
                style = Mono.copy(color = Palette.muted, fontSize = 10.sp),
                maxLines = 1,
                softWrap = false,
            )
        }

        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(Palette.background)
                .border(1.dp, Palette.border, CircleShape)
                .tactilePress(onTap = onCollapse, hapticOnTap = true),
            contentAlignment = Alignment.Center,
        ) {
            BasicText("–", style = Mono.copy(color = Palette.muted, fontSize = 12.sp))
        }
    }
}

@Composable
private fun GooseHeroStrip(tab: AgentTab) {
    var poked by remember { mutableStateOf(false) }
    LaunchedEffect(poked) {
        if (poked) {
            delay(900L)
            poked = false
        }
    }

    val state = tab.gooseState
    val isError = state == GooseState.Failed
    val isHot = state != GooseState.Off && state != GooseState.Ready && state != GooseState.Done && state != GooseState.Cancelled
    val badgeBg =
        when {
            isError -> Palette.red.copy(alpha = 0.16f)
            isHot -> LauncherStyle.signalSoftColor
            else -> Palette.background
        }
    val badgeColor =
        when {
            isError -> Palette.red
            isHot -> LauncherStyle.signalColor
            else -> Palette.muted
        }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.background)
            .border(1.dp, Palette.border, RoundedCornerShape(16.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GooseKingMatrix(
            state = state,
            size = 54.dp,
            onPoke = { poked = true },
        )
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .border(1.dp, badgeColor.copy(alpha = 0.45f), CircleShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    BasicText(
                        stringResource(GooseKingFrames.badgeRes(state)),
                        style = Display.copy(color = badgeColor, fontSize = 9.5.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (tab.statusDetail.isNotEmpty()) {
                    BasicText(
                        tab.statusDetail,
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MonoCode.copy(color = Palette.muted, fontSize = 9.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            BasicText(
                stringResource(if (poked) R.string.goose_quote_poke else GooseKingFrames.quoteRes(state)),
                style = Mono.copy(color = Palette.foreground, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AgentTabFeed(
    tab: AgentTab,
    hub: AgentHub,
    onOpenAgents: () -> Unit,
    hasInstalledAgent: Boolean,
) {
    val entries =
        buildList {
            if (tab.reply.isNotBlank()) add(VoiceSession.Entry("agent", tab.reply))
            addAll(tab.transcript.asReversed())
        }
    val approval = tab.approvals.firstOrNull()

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (entries.isEmpty() && approval == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(
                        stringResource(if (hasInstalledAgent) R.string.deck_empty_hint else R.string.deck_no_agents),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        maxLines = 2,
                    )
                    if (!hasInstalledAgent) {
                        DeckPillButton(stringResource(R.string.deck_install_agents), primary = false, onClick = onOpenAgents)
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                items(entries.size) { idx ->
                    val entry = entries[idx]
                    when (entry.who) {
                        "you" -> {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Box(
                                    Modifier
                                        .widthIn(max = 260.dp)
                                        .clip(RoundedCornerShape(15.dp, 15.dp, 4.dp, 15.dp))
                                        .background(Palette.foreground)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    BasicText(entry.text, style = Mono.copy(color = Palette.background, fontSize = 12.sp))
                                }
                            }
                        }
                        "note" -> {
                            Row(Modifier.fillMaxWidth()) {
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(Palette.background)
                                        .border(1.dp, Palette.border, CircleShape)
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                ) {
                                    BasicText(entry.text, style = MonoCode.copy(color = Palette.muted, fontSize = 10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        else -> {
                            Row(Modifier.fillMaxWidth()) {
                                Box(
                                    Modifier
                                        .widthIn(max = 290.dp)
                                        .clip(RoundedCornerShape(4.dp, 15.dp, 15.dp, 15.dp))
                                        .background(Palette.background)
                                        .border(1.dp, Palette.border, RoundedCornerShape(4.dp, 15.dp, 15.dp, 15.dp))
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    BasicText(entry.text, style = Mono.copy(color = Palette.foreground, fontSize = 12.sp))
                                }
                            }
                        }
                    }
                }
            }
        }

        tab.notice?.let { msg ->
            BasicText(
                msg,
                style = MonoCode.copy(color = Palette.red, fontSize = 10.5.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (approval != null) {
            InlineApprovalCard(
                approval = approval,
                onAllow = { hub.approve(approval.id, allow = true, always = false, bin = tab.bin) },
                onAlways = { hub.approve(approval.id, allow = true, always = true, bin = tab.bin) },
                onDeny = { hub.approve(approval.id, allow = false, always = false, bin = tab.bin) },
                onChoice = { choice -> hub.answerQuestion(approval.id, choice, bin = tab.bin) },
                onSkip = { hub.answerQuestion(approval.id, null, bin = tab.bin) },
            )
        } else if (tab.busy) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    tab.steps.lastOrNull().orEmpty(),
                    Modifier.weight(1f),
                    style = MonoCode.copy(color = Palette.muted, fontSize = 10.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                DeckPillButton(stringResource(R.string.deck_stop), primary = false, danger = true) { hub.cancel(tab.bin) }
            }
        }
    }
}

@Composable
private fun InlineApprovalCard(
    approval: VoiceSession.Approval,
    onAllow: () -> Unit,
    onAlways: () -> Unit,
    onDeny: () -> Unit,
    onChoice: (String) -> Unit,
    onSkip: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.background)
            .border(1.dp, LauncherStyle.signalColor, RoundedCornerShape(14.dp))
            .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            approval.label,
            style = Mono.copy(color = Palette.foreground, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (approval.detail.isNotBlank() && approval.detail != approval.label) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.surface)
                    .padding(horizontal = 7.dp, vertical = 4.dp),
            ) {
                BasicText(
                    approval.detail,
                    style = MonoCode.copy(color = Palette.muted, fontSize = 10.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val choices = approval.choices
        if (choices != null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (c in choices) {
                    DeckPillButton(c, primary = true) { onChoice(c) }
                }
                DeckPillButton(stringResource(R.string.deck_skip), primary = false, onClick = onSkip)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeckPillButton(stringResource(R.string.deck_allow), primary = true, onClick = onAllow)
                DeckPillButton(stringResource(R.string.deck_always), primary = false, onClick = onAlways)
                DeckPillButton(stringResource(R.string.deck_deny), primary = false, danger = true, onClick = onDeny)
            }
        }
    }
}

@Composable
private fun CollapsedTicker(
    tab: AgentTab,
    onExpand: () -> Unit,
) {
    val line =
        tab.reply.ifBlank {
            tab.transcript.lastOrNull()?.text
                ?: stringResource(GooseKingFrames.quoteRes(tab.gooseState))
        }
    Row(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.surface.copy(alpha = 0.96f))
            .border(1.dp, Palette.border, RoundedCornerShape(24.dp))
            .tactilePress(onTap = onExpand, hapticOnTap = true)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        GooseKingMatrix(state = tab.gooseState, size = 34.dp, mini = true)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(tab.label.uppercase(), style = Display.copy(color = LauncherStyle.signalColor, fontSize = 10.5.sp))
                BasicText(stringResource(GooseKingFrames.badgeRes(tab.gooseState)), style = MonoCode.copy(color = Palette.muted, fontSize = 9.5.sp))
            }
            BasicText(line, style = Mono.copy(color = Palette.foreground, fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicText(stringResource(R.string.deck_expand), style = Mono.copy(color = Palette.muted, fontSize = 10.sp))
    }
}

@Composable
private fun EmptyDeckNotice(onOpenAgents: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Palette.surface.copy(alpha = 0.94f))
            .border(1.dp, Palette.border, RoundedCornerShape(20.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(
            stringResource(R.string.deck_no_agents),
            Modifier.weight(1f),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        DeckPillButton(stringResource(R.string.deck_install_agents), primary = true, onClick = onOpenAgents)
    }
}

@Composable
private fun DeckPillButton(
    label: String,
    primary: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (primary) Palette.foreground else Palette.surface
    val fg =
        when {
            primary -> Palette.background
            danger -> Palette.red
            else -> Palette.foreground
        }
    val stroke =
        when {
            primary -> Palette.foreground
            danger -> Palette.red.copy(alpha = 0.5f)
            else -> Palette.border
        }
    Box(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, stroke, CircleShape)
            .tactilePress(onTap = onClick, hapticOnTap = true)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        BasicText(label, style = Mono.copy(color = fg, fontSize = 11.sp, fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal), maxLines = 1, softWrap = false)
    }
}
