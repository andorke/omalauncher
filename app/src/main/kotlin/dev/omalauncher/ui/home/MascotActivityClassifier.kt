package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.voice.Act
import java.util.Locale

enum class MascotActivityKind(
    val emoji: String,
    @param:StringRes val labelRes: Int,
) {
    Calendar("📅", R.string.mascot_act_calendar),
    Messages("💬", R.string.mascot_act_messages),
    Coding("💻", R.string.mascot_act_coding),
    ReadingCode("🔎", R.string.mascot_act_reading_code),
    Widget("🧩", R.string.mascot_act_widget),
    Testing("🧪", R.string.mascot_act_testing),
    Git("🌿", R.string.mascot_act_git),
    WebSearch("🌐", R.string.mascot_act_web),
    Phone("📱", R.string.mascot_act_phone),
    Media("🎨", R.string.mascot_act_media),
    Notes("📄", R.string.mascot_act_notes),
    Writing("✍️", R.string.mascot_act_writing),
    Command("⚡", R.string.mascot_act_command),
    Subagent("🤖", R.string.mascot_act_subagent),
    Planning("🗺️", R.string.mascot_act_planning),
    Thinking("🧠", R.string.mascot_act_thinking),
    Working("✨", R.string.mascot_act_working),
    Approval("🙋", R.string.mascot_act_approval),
    Question("❓", R.string.mascot_act_question),
    Done("✅", R.string.mascot_act_done),
    Failed("💥", R.string.mascot_act_failed),
    Stopped("🛑", R.string.mascot_act_stopped),
    Starting("🚀", R.string.mascot_act_starting),
    Listening("🎙️", R.string.mascot_act_listening),
    Speaking("🔊", R.string.mascot_act_speaking),
}

object MascotActivityClassifier {
    private val CODE_EXT =
        listOf(
            ".kt",
            ".kts",
            ".java",
            ".py",
            ".ts",
            ".tsx",
            ".js",
            ".jsx",
            ".c",
            ".cpp",
            ".h",
            ".rs",
            ".go",
            ".swift",
            ".xml",
            ".gradle",
            ".sh",
            ".css",
            ".html",
        )
    private val NOTE_EXT = listOf(".md", ".txt", ".json", ".toml", ".yaml", ".yml", ".pdf", ".docx", ".csv")
    private val MEDIA_EXT = listOf(".png", ".jpg", ".jpeg", ".webp", ".svg", ".mp4", ".mp3", ".wav", ".gif", "ffmpeg", "image", "photo", "audio", "video")
    private val CALENDAR_KEYS = listOf("calendar", "календар", "event", "meeting", "schedule", ".ics", "встреч")
    private val MESSAGE_KEYS = listOf("sms", "telegram", "tg-send", "mattermost", "mail", "email", "inbox", "notif", "сообщ", "почт", "чат")
    private val PHONE_KEYS = listOf("omalauncher ", "torch", "alarm", "volume", "battery", "wifi", "bluetooth", "shizuku", "airpods", "weather", "location", "brightness", "phone-setup", "настройк", "фонарик", "будильник")
    private val TEST_KEYS = listOf("gradlew", "pytest", "jest", "vitest", "cargo test", "go test", "npm test", "lint", "unittest", "assemble", "build", "compile", "sanitize")
    private val WEB_KEYS = listOf("http://", "https://", "curl ", "wget ", "fetch", "websearch", "wikipedia", "google", "perplexity", "search_web")

    fun classify(
        state: GooseState,
        lastAct: Act?,
    ): MascotActivityKind =
        when (state) {
            GooseState.Starting -> MascotActivityKind.Starting
            GooseState.Thinking, GooseState.Retrying -> MascotActivityKind.Thinking
            GooseState.Ask -> MascotActivityKind.Approval
            GooseState.Question -> MascotActivityKind.Question
            GooseState.Done -> MascotActivityKind.Done
            GooseState.Failed -> MascotActivityKind.Failed
            GooseState.Cancelled -> MascotActivityKind.Stopped
            GooseState.Listening -> MascotActivityKind.Listening
            GooseState.Speaking -> MascotActivityKind.Speaking
            GooseState.Text -> MascotActivityKind.Writing
            GooseState.Plan -> MascotActivityKind.Planning
            GooseState.Subtask -> MascotActivityKind.Subagent
            GooseState.SearchWeb -> MascotActivityKind.WebSearch
            else -> classifyAct(state, lastAct)
        }

    private fun classifyAct(
        state: GooseState,
        act: Act?,
    ): MascotActivityKind {
        val raw = act?.what.orEmpty().lowercase(Locale.ROOT)
        val verb = act?.verb
        if (raw.isNotEmpty()) {
            if (CALENDAR_KEYS.any { raw.contains(it) }) return MascotActivityKind.Calendar
            if (raw.contains(".owl") || raw.contains("owl-check") || raw.contains("widgets/")) return MascotActivityKind.Widget
            if (raw.startsWith("git ") || raw.contains(" git ") || raw.contains(".git")) return MascotActivityKind.Git
            if (TEST_KEYS.any { raw.contains(it) }) return MascotActivityKind.Testing
            if (MESSAGE_KEYS.any { raw.contains(it) }) return MascotActivityKind.Messages
            if (PHONE_KEYS.any { raw.contains(it) }) return MascotActivityKind.Phone
            if (WEB_KEYS.any { raw.contains(it) }) return MascotActivityKind.WebSearch
            if (MEDIA_EXT.any { raw.contains(it) }) return MascotActivityKind.Media
            if (CODE_EXT.any { raw.contains(it) }) {
                return if (verb == Act.Verb.Edit || verb == Act.Verb.Write || verb == Act.Verb.Delete || state == GooseState.Edit || state == GooseState.Write) {
                    MascotActivityKind.Coding
                } else {
                    MascotActivityKind.ReadingCode
                }
            }
            if (NOTE_EXT.any { raw.contains(it) }) {
                return if (verb == Act.Verb.Edit || verb == Act.Verb.Write) MascotActivityKind.Writing else MascotActivityKind.Notes
            }
        }
        return when (verb ?: verbFromState(state)) {
            Act.Verb.Edit, Act.Verb.Write, Act.Verb.Delete -> MascotActivityKind.Coding
            Act.Verb.Read, Act.Verb.Search -> MascotActivityKind.ReadingCode
            Act.Verb.SearchWeb -> MascotActivityKind.WebSearch
            Act.Verb.Run -> MascotActivityKind.Command
            Act.Verb.Subtask -> MascotActivityKind.Subagent
            Act.Verb.Plan -> MascotActivityKind.Planning
            Act.Verb.Tool -> MascotActivityKind.Working
            null -> MascotActivityKind.Working
        }
    }

    private fun verbFromState(state: GooseState): Act.Verb? =
        when (state) {
            GooseState.Run -> Act.Verb.Run
            GooseState.Read -> Act.Verb.Read
            GooseState.Write -> Act.Verb.Write
            GooseState.Edit -> Act.Verb.Edit
            GooseState.Delete -> Act.Verb.Delete
            GooseState.Search -> Act.Verb.Search
            GooseState.SearchWeb -> Act.Verb.SearchWeb
            GooseState.Subtask -> Act.Verb.Subtask
            GooseState.Plan -> Act.Verb.Plan
            GooseState.Tool -> Act.Verb.Tool
            else -> null
        }
}
