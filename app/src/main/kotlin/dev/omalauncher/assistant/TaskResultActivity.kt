package dev.omalauncher.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.InstantActivity
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.voice.voiceUnlocked

class TaskResultActivity : InstantActivity() {
    override fun create(savedInstanceState: Bundle?) {
        if (!voiceUnlocked()) {
            finish()
            return
        }
        val id = intent.getStringExtra("task")
        val revision = intent.getLongExtra("revision", -1)
        val coordinator = runtime.assistantTasks
        val task = id?.let { coordinator.store.snapshot().tasks[it] }?.takeIf {
            (it.result?.resultRevision ?: it.revision) == revision
        }
        val result = task?.let { coordinator.handleCardAction(TaskCardAction.OpenResult(it.taskId, it.revision)) }
        val text = when (result) {
            is CardActionOutcome.ResultOpened -> result.artifactTexts.entries
                .joinToString("\n\n") { (path, body) -> "$path\n$body" }.ifBlank { result.task.result?.summary.orEmpty() }
            is CardActionOutcome.DecisionOpened -> result.task.goal
            else -> null
        }
        setInstantContent {
            Column(
                Modifier.fillMaxSize().background(Palette.surface).systemBarsPadding()
                    .verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                BasicText(task?.title ?: stringResource(R.string.assistant_tasks_title), style = Mono.copy(color = Palette.accent))
                BasicText(text ?: stringResource(R.string.assistant_tasks_result_missing), style = Mono.copy(color = Palette.foreground))
                BasicText(stringResource(R.string.deck_image_close),
                    Modifier.clickable(role = Role.Button, onClick = ::closeInstantly).padding(vertical = 14.dp),
                    style = Mono.copy(color = Palette.accent))
            }
        }
    }

    companion object {
        internal fun intent(context: Context, task: String, revision: Long): Intent =
            Intent(context, TaskResultActivity::class.java).apply {
                identifier = "$task/$revision"
                putExtra("task", task)
                putExtra("revision", revision)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
