package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ai.elements.ui.chat.Conversation
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.theme.LocalDotField
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.voice.AgentChatProjection
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class AgentDeckMode(val id: String) {
    Split("split"),
    Full("full"),
    ;

    companion object {
        fun fromId(id: String?): AgentDeckMode = if (id == "full") Full else Split
    }
}

fun isAgentDeckActive(
    deckEnabled: Boolean,
    faceShowing: Boolean,
    activePage: Int,
    homePage: Int,
    panelShown: Boolean,
): Boolean = deckEnabled && !faceShowing && activePage == homePage && !panelShown

private val EMPTY_MEMES =
    intArrayOf(
        R.string.deck_meme_1,
        R.string.deck_meme_2,
        R.string.deck_meme_3,
        R.string.deck_meme_4,
        R.string.deck_meme_5,
    )

private val QUICK_PROMPTS =
    intArrayOf(
        R.string.deck_quick_1,
        R.string.deck_quick_2,
        R.string.deck_quick_3,
    )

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
    val scheme = MaterialTheme.colorScheme
    val alert = active?.approvals?.isNotEmpty() == true
    val borderColor by animateColorAsState(
        targetValue = if (alert) scheme.primary else scheme.outlineVariant,
        animationSpec = tween(220),
        label = "deckBorder",
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = scheme.surfaceContainerLow.copy(alpha = 0.97f),
        contentColor = scheme.onSurface,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(Modifier.fillMaxSize()) {
            GlanceRibbon(glance)
            DeckHairline()

            if (active == null) {
                EmptyDeckNotice(onOpenAgents)
                return@Column
            }

            MagneticAgentTabBar(
                tabs = hub.tabs,
                activeBin = active.bin,
                onSelect = hub::selectTab,
                onNewSession = { hub.newSession(active.bin) },
            )
            DeckHairline()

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
                DeckHairline()
            }

            GooseHeroStrip(active)
            DeckHairline()

            var prevIndex by remember { mutableIntStateOf(0) }
            val currentIndex = hub.tabs.indexOfFirst { it.bin == active.bin }.coerceAtLeast(0)
            val direction = if (currentIndex >= prevIndex) 1 else -1
            LaunchedEffect(currentIndex) { prevIndex = currentIndex }

            AnimatedContent(
                targetState = active.bin,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    (slideInHorizontally(tween(220)) { w -> direction * (w / 5) } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(170)) { w -> -direction * (w / 5) } + fadeOut(tween(140)))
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
                DeckHairline()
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
private fun DeckHairline() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)))
}

@Composable
private fun GlanceRibbon(glance: GlanceStore) {
    val scheme = MaterialTheme.colorScheme
    val item = glance.activeItem()
    val count = glance.items.size
    Row(
        Modifier
            .fillMaxWidth()
            .background(scheme.surfaceContainer.copy(alpha = 0.72f))
            .tactilePress(onTap = { glance.cycle() }, hapticOnTap = true)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (item.urgent) scheme.primary else scheme.primary.copy(alpha = 0.72f)),
        )
        AnimatedContent(
            targetState = item.tag to item.headline,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                (slideInVertically(tween(200)) { it / 2 } + fadeIn(tween(180))) togetherWith
                    (slideOutVertically(tween(150)) { -it / 2 } + fadeOut(tween(130)))
            },
            label = "glanceText",
        ) { (tag, headline) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    tag,
                    style = Display.copy(color = if (item.urgent) scheme.primary else scheme.onSurfaceVariant, fontSize = 11.5.sp),
                    maxLines = 1,
                    softWrap = false,
                )
                BasicText(
                    headline,
                    Modifier.weight(1f),
                    style = Mono.copy(color = scheme.onSurface, fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item.tempLabel?.let { temp ->
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(scheme.surfaceContainerHigh)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                WxVectorIcon(item.wx, scheme.primary)
                BasicText(
                    temp,
                    style = Display.copy(color = scheme.onSurface, fontSize = 12.5.sp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (count > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 0 until count.coerceAtMost(5)) {
                    Box(
                        Modifier
                            .size(if (i == glance.activeIndex) 6.dp else 4.dp)
                            .clip(CircleShape)
                            .background(if (i == glance.activeIndex) scheme.primary else scheme.outlineVariant),
                    )
                }
            }
        }
    }
}

@Composable
private fun WxVectorIcon(
    kind: WxKind,
    color: Color,
) {
    Canvas(Modifier.size(14.dp)) {
        val u = size.width / 14f
        val stroke = Stroke(width = 1.5f * u, cap = StrokeCap.Round)
        when (kind) {
            WxKind.Sun -> {
                drawCircle(color, 3.2f * u, Offset(7f * u, 7f * u), style = stroke)
                drawLine(color, Offset(7f * u, 1.4f * u), Offset(7f * u, 2.5f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(7f * u, 11.5f * u), Offset(7f * u, 12.6f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(1.4f * u, 7f * u), Offset(2.5f * u, 7f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(11.5f * u, 7f * u), Offset(12.6f * u, 7f * u), 1.4f * u, StrokeCap.Round)
            }
            WxKind.Rain, WxKind.Storm -> {
                drawCircle(color, 2.8f * u, Offset(5.5f * u, 5.5f * u))
                drawCircle(color, 2.2f * u, Offset(9.2f * u, 6.2f * u))
                drawLine(color, Offset(4.5f * u, 10.2f * u), Offset(3.8f * u, 12.4f * u), 1.4f * u, StrokeCap.Round)
                drawLine(color, Offset(8.5f * u, 10.2f * u), Offset(7.8f * u, 12.4f * u), 1.4f * u, StrokeCap.Round)
            }
            else -> {
                drawCircle(color, 3.1f * u, Offset(5.6f * u, 6.8f * u))
                drawCircle(color, 2.5f * u, Offset(9.2f * u, 7.6f * u))
                drawLine(color, Offset(4.5f * u, 9.6f * u), Offset(9.8f * u, 9.6f * u), 2.4f * u, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun MagneticAgentTabBar(
    tabs: List<AgentTab>,
    activeBin: String,
    onSelect: (String) -> Unit,
    onNewSession: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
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
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(scheme.primaryContainer),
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
                            .height(36.dp)
                            .onGloballyPositioned { coords ->
                                bounds[t.bin] = coords.positionInParent().x to coords.size.width.toFloat()
                            }.clip(CircleShape)
                            .clickable { onSelect(t.bin) }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (selected || live) {
                            Box(
                                Modifier
                                    .size(if (selected) 7.dp else 5.dp)
                                    .clip(CircleShape)
                                    .background(if (live) scheme.primary else scheme.onSurfaceVariant),
                            )
                        }
                        BasicText(
                            t.label.uppercase(),
                            style =
                                Display.copy(
                                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                    fontSize = 13.sp,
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
                .height(36.dp)
                .clip(CircleShape)
                .background(scheme.secondaryContainer)
                .tactilePress(onTap = onNewSession, hapticOnTap = true)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                stringResource(R.string.deck_new_session),
                style = Mono.copy(color = scheme.onSecondaryContainer, fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun GooseHeroStrip(tab: AgentTab) {
    val scheme = MaterialTheme.colorScheme
    var poked by remember { mutableStateOf(false) }
    LaunchedEffect(poked) {
        if (poked) {
            delay(900L)
            poked = false
        }
    }

    val state = tab.gooseState
    val isError = state == GooseState.Failed
    val isDone = state == GooseState.Done
    val isHot = state != GooseState.Off && state != GooseState.Ready && !isDone && state != GooseState.Cancelled
    val targetBadgeBg =
        when {
            isError -> scheme.errorContainer
            isDone -> scheme.tertiaryContainer
            isHot -> scheme.primaryContainer
            else -> scheme.surfaceContainerHigh
        }
    val targetBadgeColor =
        when {
            isError -> scheme.onErrorContainer
            isDone -> scheme.onTertiaryContainer
            isHot -> scheme.onPrimaryContainer
            else -> scheme.onSurfaceVariant
        }
    val badgeBg by animateColorAsState(targetBadgeBg, tween(200), label = "badgeBg")
    val badgeColor by animateColorAsState(targetBadgeColor, tween(200), label = "badgeFg")

    Row(
        Modifier
            .fillMaxWidth()
            .background(scheme.surfaceContainer.copy(alpha = 0.65f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GooseKingMatrix(
            state = state,
            size = 72.dp,
            onPoke = { poked = true },
        )
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText(
                    stringResource(R.string.deck_goose_title),
                    style = Display.copy(color = scheme.onSurfaceVariant, fontSize = 11.sp),
                    maxLines = 1,
                    softWrap = false,
                )
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    BasicText(
                        stringResource(GooseKingFrames.badgeRes(state)),
                        style = Display.copy(color = badgeColor, fontSize = 10.5.sp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            val quoteText = stringResource(if (poked) R.string.goose_quote_poke else GooseKingFrames.quoteRes(state))
            AnimatedContent(
                targetState = quoteText,
                transitionSpec = {
                    (slideInVertically(tween(180)) { it / 3 } + fadeIn(tween(160))) togetherWith
                        (slideOutVertically(tween(130)) { -it / 3 } + fadeOut(tween(110)))
                },
                label = "gooseQuote",
            ) { q ->
                BasicText(
                    q,
                    style = Mono.copy(color = scheme.onSurface, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (tab.statusDetail.isNotEmpty() && tab.busy) {
                BasicText(
                    tab.statusDetail,
                    style = MonoCode.copy(color = scheme.primary, fontSize = 11.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
    val scheme = MaterialTheme.colorScheme
    val dotField = LocalDotField.current
    val chatState = tab.chat.state
    val isEmpty = chatState.messages.isEmpty() && chatState.inputRequests.isEmpty() && !tab.busy

    Column(Modifier.fillMaxSize()) {
        if (isEmpty) {
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (!hasInstalledAgent) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            stringResource(R.string.deck_no_agents),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = onOpenAgents) {
                            Text(stringResource(R.string.deck_install_agents))
                        }
                    }
                } else {
                    MemeEmptyStage(
                        bin = tab.bin,
                        onQuickSend = { prompt ->
                            dotField?.trigger(0.5f, 0.55f)
                            hub.sendPrompt(prompt, speakReplies = false, bin = tab.bin)
                        },
                    )
                }
            }
        } else {
            Conversation(
                state = chatState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                onRegenerate = {
                    tab.chat.lastUserPrompt()?.let { prompt ->
                        hub.sendPrompt(prompt, speakReplies = false, bin = tab.bin)
                    }
                },
                onDismissError = { tab.chat.onDismissError() },
                onToolApproval = { toolCallId, approved ->
                    hub.approve(toolCallId, allow = approved, always = false, bin = tab.bin)
                },
                onToolDecision = { toolCallId, decision ->
                    hub.approve(
                        id = toolCallId,
                        allow = decision.approved,
                        always = decision.remember,
                        instead = decision.reason,
                        bin = tab.bin,
                    )
                },
                onInputResponse = { requestId, response ->
                    hub.answerQuestion(requestId, AgentChatProjection.extractAnswer(response), bin = tab.bin)
                },
            )
        }

        if (tab.busy && tab.approvals.isEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(scheme.surfaceContainer.copy(alpha = 0.72f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicText(
                    tab.steps.lastOrNull().orEmpty(),
                    Modifier.weight(1f),
                    style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 12.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Button(
                    onClick = { hub.cancel(tab.bin) },
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.errorContainer, contentColor = scheme.onErrorContainer),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text(stringResource(R.string.deck_stop), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun MemeEmptyStage(
    bin: String,
    onQuickSend: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var memeIdx by remember(bin) { mutableIntStateOf(bin.hashCode().and(0x7fffffff) % EMPTY_MEMES.size) }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .tactilePress(onTap = { memeIdx = (memeIdx + 1) % EMPTY_MEMES.size }, hapticOnTap = true),
            shape = RoundedCornerShape(22.dp),
            color = scheme.surfaceContainer,
            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f)),
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(scheme.primary))
                    BasicText(
                        stringResource(R.string.deck_meme_kicker),
                        style = Display.copy(color = scheme.primary, fontSize = 11.5.sp),
                        maxLines = 1,
                    )
                }
                AnimatedContent(
                    targetState = memeIdx,
                    transitionSpec = {
                        (slideInVertically(tween(200)) { it / 3 } + fadeIn(tween(180))) togetherWith
                            (slideOutVertically(tween(140)) { -it / 3 } + fadeOut(tween(120)))
                    },
                    label = "memeQuote",
                ) { i ->
                    Text(
                        stringResource(EMPTY_MEMES[i]),
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                    )
                }
            }
        }

        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (promptRes in QUICK_PROMPTS) {
                val prompt = stringResource(promptRes)
                SuggestionChip(
                    onClick = { onQuickSend(prompt) },
                    label = { Text(prompt, style = MaterialTheme.typography.labelLarge) },
                    shape = CircleShape,
                    colors =
                        SuggestionChipDefaults.suggestionChipColors(
                            containerColor = scheme.surfaceContainerHigh,
                            labelColor = scheme.onSurface,
                        ),
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                )
            }
        }
    }
}

@Composable
private fun EmptyDeckNotice(onOpenAgents: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            stringResource(R.string.deck_no_agents),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        Button(onClick = onOpenAgents) {
            Text(stringResource(R.string.deck_install_agents))
        }
    }
}
