package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.voice.AgentTab
import dev.omalauncher.voice.VoiceSession

internal fun DeckFeedItem.SystemNote.callAction(open: (String) -> Unit): (() -> Unit)? {
    if (!key.startsWith("sys-petr-call-")) return null
    val id = key.removePrefix("sys-petr-call-")
    return { open(id) }
}

@Composable
internal fun CallChat(tab: AgentTab, id: String?, modifier: Modifier, expand: Boolean = false, close: () -> Unit) {
    val entry = id?.let { tab.transcript.firstOrNull { it.call?.id == id } }
    LaunchedEffect(id, entry == null) { if (id != null && entry == null) close() }
    val duration = if (LocalReduceMotion.current) 0 else 210
    AnimatedVisibility(
        visible = entry != null,
        modifier = modifier.clipToBounds(),
        enter = fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { it / 7 } +
            if (expand) expandVertically(tween(duration)) else EnterTransition.None,
        exit = fadeOut(tween(duration / 2)) + slideOutHorizontally(tween(duration)) { it / 9 } +
            if (expand) shrinkVertically(tween(duration)) else ExitTransition.None,
    ) {
        val initial = remember { entry } ?: return@AnimatedVisibility
        val current = entry ?: initial
        key(current.call?.id) { CallConversation(current, close = close) }
    }
}

@Composable
internal fun CallConversation(entry: VoiceSession.Entry, allowExport: Boolean = false, close: () -> Unit) {
    val title = entry.text.substringBefore('\n')
    val events = requireNotNull(entry.call).journal
    val surfaces = LocalNothingSurfaceColors.current
    val ink = deckDetailSecondary
    val endIndex = events.indexOfFirst { it.kind == "end" }
    val duration = title.substringAfterLast(" · ", "").takeIf { it.contains(':') && it.all { c -> c.isDigit() || c == ':' } }
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize().background(surfaces.deckFill.copy(alpha = 1f)).semantics { paneTitle = title }) {
        DeckDetailBar(
            title = if (duration == null) title else title.substringBeforeLast(" · "),
            backLabel = stringResource(R.string.deck_image_close),
            onBack = close,
        ) {
            if (duration != null) {
                DetailGlyph(DetailMark.Call, ink, Modifier.size(15.dp))
                BasicText(
                    duration, Modifier.padding(start = 7.dp, end = if (allowExport) 0.dp else 14.dp),
                    style = ChatStyle.caption.copy(color = ink, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                )
            }
            if (allowExport) CallExportButton(entry.call)
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (events.none { it.kind != "end" }) {
                item { BasicText(entry.text.substringAfter('\n'), style = ChatStyle.body) }
            }
            items(events.size) { i ->
                val event = events[i]
                when (event.kind) {
                    "owner", "petr" -> {
                        val owner = event.kind == "owner"
                        Box(
                            Modifier.fillMaxWidth().padding(start = if (owner) 32.dp else 0.dp, end = if (owner) 0.dp else 32.dp),
                            contentAlignment = if (owner) Alignment.CenterEnd else Alignment.CenterStart,
                        ) {
                            BasicText(
                                event.text,
                                Modifier.widthIn(max = 360.dp).clip(DeckBubbleShape.shape(owner, false, false))
                                    .background(if (owner) surfaces.userBubbleFill else surfaces.cardFill)
                                    .padding(horizontal = 13.dp, vertical = 9.dp),
                                style = ChatStyle.body.copy(
                                    color = if (owner) surfaces.userBubbleFg else MaterialTheme.colorScheme.onSurface,
                                    fontSize = 15.sp, lineHeight = 20.sp,
                                ),
                            )
                        }
                    }
                    "end" -> Row(
                        Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HorizontalDivider(Modifier.weight(1f), color = surfaces.border)
                        BasicText(
                            stringResource(R.string.petr_call_ended), Modifier.padding(horizontal = 10.dp).widthIn(max = 230.dp),
                            style = ChatStyle.caption.copy(textAlign = TextAlign.Center, color = ink, fontSize = 12.sp),
                        )
                        HorizontalDivider(Modifier.weight(1f), color = surfaces.border)
                    }
                    else -> CallActionLine(event.text, endIndex >= 0 && i > endIndex)
                }
            }
        }
    }
}

@Composable
private fun CallActionLine(text: String, afterCall: Boolean) {
    val ink = deckDetailSecondary
    var expanded by remember(text) { mutableStateOf(false) }
    var overflow by remember(text) { mutableStateOf(false) }
    val toggle = if (overflow || expanded) {
        Modifier.clip(RoundedCornerShape(12.dp)).clickable { expanded = !expanded }.heightIn(min = 48.dp)
    } else Modifier
    val motion = if (LocalReduceMotion.current) 0 else 170
    Row(
        Modifier.fillMaxWidth().then(toggle).animateContentSize(tween(motion)).padding(horizontal = 5.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DetailGlyph(if (afterCall) DetailMark.Update else DetailMark.Action, ink, Modifier.size(17.dp))
        BasicText(
            text, Modifier.weight(1f).padding(start = 9.dp),
            style = ChatStyle.caption.copy(color = ink, fontSize = 13.sp, lineHeight = 18.sp),
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow },
        )
    }
}
