package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import dev.omalauncher.ui.MonoCode
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LocalNothingSurfaceColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentQuestionBubble(
    title: String,
    choices: List<String>,
    shape: RoundedCornerShape,
    onAnswer: (String?) -> Unit,
    modifier: Modifier = Modifier,
    fill: Color = LocalNothingSurfaceColors.current.cardFill,
    border: Color = LocalNothingSurfaceColors.current.border,
    inlineAnswer: Boolean = true,
    arrived: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    var answer by rememberSaveable(title, choices) { mutableStateOf("") }
    ChatCard(shape, modifier, fill, border) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(typedReply(title, arrived), style = ChatStyle.body)
            if (inlineAnswer && choices.isEmpty()) {
                ResponseField(answer, { answer = it }, stringResource(R.string.device_control_reply_hint))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                choices.forEach { choice -> ChatAction(choice, { onAnswer(choice) }) }
                if (inlineAnswer && choices.isEmpty() && answer.isNotBlank()) {
                    ChatAction(stringResource(R.string.voice_send), { onAnswer(answer.trim()) })
                }
                ChatAction(stringResource(R.string.deck_skip), { onAnswer(null) }, scheme.onSurfaceVariant, false)
            }
        }
    }
}

@Composable
private fun ResponseField(text: String, onChange: (String) -> Unit, hint: String) {
    val scheme = MaterialTheme.colorScheme
    BasicTextField(
        value = text,
        onValueChange = onChange,
        textStyle = ChatStyle.body,
        cursorBrush = SolidColor(scheme.primary),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(scheme.onSurface.copy(alpha = .08f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) BasicText(hint, style = ChatStyle.caption)
                field()
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentApprovalBubble(
    title: String,
    detail: String,
    shape: RoundedCornerShape,
    allowAlways: Boolean,
    onApprove: (Boolean, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onDenyWithReason: ((String) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    var reason by rememberSaveable(title, detail) { mutableStateOf("") }
    ChatCard(shape, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(title, style = ChatStyle.title)
            if (detail.isNotBlank() && detail != title) {
                BasicText(detail, style = MonoCode.copy(color = scheme.onSurface, fontSize = 12.sp, lineHeight = 17.sp))
            }
            if (onDenyWithReason != null) {
                ResponseField(reason, { reason = it }, stringResource(R.string.deck_deny_reason))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (reason.isBlank()) {
                    ChatAction(stringResource(R.string.deck_allow), { onApprove(true, false) })
                    if (allowAlways) ChatAction(stringResource(R.string.deck_always), { onApprove(true, true) }, scheme.onSurfaceVariant)
                }
                ChatAction(stringResource(R.string.deck_deny), {
                    if (reason.isNotBlank() && onDenyWithReason != null) onDenyWithReason(reason.trim())
                    else onApprove(false, false)
                }, scheme.error)
            }
        }
    }
}
