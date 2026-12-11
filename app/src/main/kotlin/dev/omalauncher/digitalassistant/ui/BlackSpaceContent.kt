package dev.omalauncher.digitalassistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.digitalassistant.state.AssistantOverlayState
import dev.omalauncher.digitalassistant.state.DockEdge
import dev.omalauncher.digitalassistant.state.PresentationMode
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

class TextInputFocusSync {
    private val laidOutText = MutableStateFlow<String?>(null)

    fun onTextLaidOut(text: String) {
        laidOutText.value = text
    }

    suspend fun awaitLayoutFor(text: String) {
        if (laidOutText.value == text) return
        laidOutText.filter { it == text }.first()
    }
}

class DictationFieldTapGate {
    var activeTurn: Boolean = false
    var dictationActive: Boolean = false

    fun onFieldDown(onTakeFromDictation: () -> Unit): Boolean {
        if (activeTurn) return true
        if (dictationActive) {
            onTakeFromDictation()
        }
        return false
    }
}

@Composable
internal fun SidePocketContent(
    state: AssistantOverlayState,
    onTapOpen: () -> Unit,
    onStop: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isRight = state.dock == DockEdge.Right
    val align = if (isRight) Alignment.End else Alignment.Start
    val textAlign = if (isRight) TextAlign.End else TextAlign.Start
    val statusLabel = statusTextFor(state)
    val summary = when {
        state.content.approval != null -> state.content.approval.title
        state.content.deviceControlBanner?.active == true -> state.content.deviceControlBanner.stepLabel
        state.content.liveTranscript.isNotBlank() -> state.content.liveTranscript
        state.content.body.isNotBlank() -> state.content.body
        state.content.headline.isNotBlank() -> state.content.headline
        else -> ""
    }

    Column(
        modifier = modifier
            .clickable(onClick = onTapOpen)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = align,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            text = statusLabel,
            style = Mono.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = Palette.accent,
                textAlign = textAlign,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (summary.isNotBlank()) {
            BasicText(
                text = summary,
                style = TextStyle(
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    textAlign = textAlign,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (state.content.approval != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BlackSpacePill(stringResource(R.string.digital_assistant_allow), primary = true) { onApprove(true, false) }
                BlackSpacePill(stringResource(R.string.digital_assistant_deny), primary = false) { onApprove(false, false) }
            }
        } else if (state.content.deviceControlBanner?.active == true) {
            BlackSpacePill(stringResource(R.string.digital_assistant_stop), primary = true, onClick = onStop)
        }
    }
}

@Composable
internal fun BottomBlackSpaceContent(
    state: AssistantOverlayState,
    onInputChanged: (String) -> Unit,
    onSubmitInput: (String) -> Unit,
    onRequestInput: (Boolean) -> Unit,
    onTakeFieldFromDictation: () -> Unit,
    onStop: () -> Unit,
    onApprove: (allow: Boolean, always: Boolean) -> Unit,
    onChoiceSelected: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val focusSync = remember { TextInputFocusSync() }
    val tapGate = remember { DictationFieldTapGate() }
    val currentTake by rememberUpdatedState(onTakeFieldFromDictation)

    tapGate.activeTurn = state.mode == PresentationMode.Working
    tapGate.dictationActive = state.mode == PresentationMode.Listening

    LaunchedEffect(state.inputRequested, state.inputText) {
        if (state.inputRequested) {
            focusSync.awaitLayoutFor(state.inputText)
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(
            text = statusTextFor(state),
            style = Mono.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Palette.accent),
            maxLines = 1,
        )

        when {
            state.content.agentUnavailable -> {
                BasicText(
                    text = stringResource(R.string.digital_assistant_no_agent),
                    style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, color = Color.White),
                    maxLines = 2,
                )
                BlackSpacePill(stringResource(R.string.digital_assistant_open_agents), primary = true, onClick = onOpenSettings)
            }
            state.content.approval != null -> {
                val approval = state.content.approval
                BasicText(
                    text = approval.title,
                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (approval.detail.isNotBlank()) {
                    BasicText(
                        text = approval.detail,
                        style = Mono.copy(fontSize = 10.sp, color = Color(0xB8FFFFFF)),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BlackSpacePill(stringResource(R.string.digital_assistant_allow), primary = true) { onApprove(true, false) }
                    if (approval.allowAlways) {
                        BlackSpacePill(stringResource(R.string.digital_assistant_always), primary = false) { onApprove(true, true) }
                    }
                    BlackSpacePill(stringResource(R.string.digital_assistant_deny), primary = false) { onApprove(false, false) }
                }
            }
            else -> {
                if (state.content.spokenWords.isNotEmpty()) {
                    KaraokeSubtitleLine(
                        words = state.content.spokenWords,
                        activeIndex = state.content.activeWordIndex,
                        accent = Palette.accent,
                    )
                } else {
                    val primaryText = when {
                        state.content.liveTranscript.isNotBlank() -> state.content.liveTranscript
                        state.content.body.isNotBlank() -> state.content.body
                        state.content.micDenied -> stringResource(R.string.digital_assistant_mic_denied)
                        else -> state.content.headline
                    }
                    if (primaryText.isNotBlank()) {
                        BasicText(
                            text = primaryText,
                            style = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                state.content.codeBlock?.let { block ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x18FFFFFF))
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        BasicText(
                            text = block.title,
                            style = Mono.copy(fontSize = 9.sp, color = Palette.accent),
                            maxLines = 1,
                        )
                        BasicText(
                            text = block.lines.take(4).joinToString("\n"),
                            style = Mono.copy(fontSize = 10.sp, lineHeight = 14.sp, color = Color(0xD6FFFFFF)),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (state.content.choices.isNotEmpty() || state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (state.mode == PresentationMode.Working || state.content.deviceControlBanner?.active == true) {
                            BlackSpacePill(stringResource(R.string.digital_assistant_stop), primary = true, onClick = onStop)
                        }
                        state.content.choices.forEach { choice ->
                            BlackSpacePill(choice.label, primary = choice.primary) { onChoiceSelected(choice.id) }
                        }
                    }
                }
            }
        }

        if (state.mode == PresentationMode.Dialog || state.inputRequested || state.content.micDenied) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x18FFFFFF))
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val down = event.changes.any { it.pressed && !it.previousPressed }
                                if (down) {
                                    val consume = tapGate.onFieldDown {
                                        currentTake()
                                        onRequestInput(true)
                                    }
                                    if (consume) {
                                        event.changes.forEach { it.consume() }
                                    } else if (!state.inputRequested) {
                                        onRequestInput(true)
                                    }
                                }
                            }
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (state.inputText.isEmpty()) {
                        BasicText(
                            text = stringResource(R.string.digital_assistant_ask_hint),
                            style = TextStyle(fontSize = 12.sp, color = Color(0x78FFFFFF)),
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = state.inputText,
                        onValueChange = onInputChanged,
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 12.sp, color = Color.White),
                        cursorBrush = SolidColor(Palette.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                val trimmed = state.inputText.trim()
                                if (trimmed.isNotEmpty()) onSubmitInput(trimmed)
                            },
                        ),
                        onTextLayout = { focusSync.onTextLaidOut(state.inputText) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    )
                }
                if (state.inputText.isNotBlank()) {
                    BlackSpacePill(stringResource(R.string.digital_assistant_send), primary = true) {
                        val trimmed = state.inputText.trim()
                        if (trimmed.isNotEmpty()) onSubmitInput(trimmed)
                    }
                }
            }
        }
    }
}

@Composable
private fun KaraokeSubtitleLine(
    words: List<String>,
    activeIndex: Int,
    accent: Color,
) {
    val styled = buildAnnotatedString {
        words.forEachIndexed { idx, word ->
            if (idx > 0) append(' ')
            val color = when {
                idx == activeIndex -> accent
                idx < activeIndex -> Color(0xD4FFFFFF)
                else -> Color(0x5CFFFFFF)
            }
            withStyle(SpanStyle(color = color)) {
                append(word)
            }
        }
    }
    BasicText(
        text = styled,
        style = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun BlackSpacePill(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (primary) Palette.accent else Color(0x22FFFFFF)
    val fg = Color.White
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        BasicText(
            text = label,
            style = Mono.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = fg),
            maxLines = 1,
        )
    }
}

@Composable
private fun statusTextFor(state: AssistantOverlayState): String =
    when {
        state.content.deviceControlBanner?.active == true -> stringResource(R.string.digital_assistant_device_control)
        state.mode == PresentationMode.Listening -> stringResource(R.string.digital_assistant_listening)
        state.mode == PresentationMode.Working -> stringResource(R.string.digital_assistant_working)
        else -> stringResource(R.string.digital_assistant_ready)
    }
