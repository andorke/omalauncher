package dev.omalauncher.ui.home.openui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.LocalOpenUIIsStreaming
import com.openui.compose.OpenUIBinding
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode

internal fun focusAnswers(tasks: List<String>, choices: List<String>, selected: List<String>): List<String> =
    tasks.mapIndexed { i, task ->
        val entry = selected.getOrNull(i)
        if (entry != null && choices.any { entry == "$task — $it" }) entry else ""
    }

@OpenUIComponent
@Composable
fun FocusQueue(
    title: String,
    tasks: List<String>,
    choices: List<String>,
    index: OpenUIBinding<Int>,
    answers: OpenUIBinding<List<String>>,
    modifier: Modifier = Modifier,
) {
    if (tasks.isEmpty() || choices.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val current = index.value.coerceIn(tasks.indices)
    val selections = focusAnswers(tasks, choices, answers.value)
    val done = selections.count { it.isNotEmpty() }
    val enabled = !LocalOpenUIIsStreaming.current && !LocalDeckOpenUiBusy.current
    val reduced = LocalOpenUiReducedMotion.current
    val pages = rememberLazyListState()
    LaunchedEffect(current, tasks.size) {
        if (pages.layoutInfo.visibleItemsInfo.none { it.index == current && it.offset >= 0 && it.offset + it.size <= pages.layoutInfo.viewportEndOffset }) {
            if (reduced) pages.scrollToItem(current) else pages.animateScrollToItem(current)
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        ShareBar(title, "$done/${tasks.size}", done.toDouble() / tasks.size)
        LazyRow(state = pages, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            items(tasks.size) { position ->
                val active = position == current
                val choice = selections[position]
                Box(
                    Modifier.widthIn(min = 44.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(13.dp))
                        .background(if (active) scheme.primary else scheme.onSurface.copy(alpha = 0.065f))
                        .semantics {
                            selected = active
                            contentDescription = choice.ifEmpty { tasks[position] }
                        }
                        .clickable(enabled = enabled) { index.value = position }.padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        if (choice.isEmpty()) (position + 1).toString() else "✓ ${position + 1}",
                        style = MonoCode.copy(fontSize = 12.sp, color = if (active) scheme.onPrimary else scheme.onSurface),
                    )
                }
            }
        }
        BasicText(
            "${current + 1}. ${tasks[current]}",
            style = Mono.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = scheme.onSurface),
        )
        OpenUiGrid(choices.size.coerceAtMost(3)) {
            for (choice in choices) {
                val value = "${tasks[current]} — $choice"
                val selected = selections[current] == value
                OpenUiButton(if (selected) "✓ $choice" else choice, if (selected) "primary" else "tonal") {
                    if (index.value.coerceIn(tasks.indices) == current) {
                        answers.value = selections.toMutableList().apply { set(current, value) }
                        if (current < tasks.lastIndex) index.value = current + 1
                    }
                }
            }
        }
    }
}
