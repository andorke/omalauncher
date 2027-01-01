package dev.omalauncher.voice.live

import android.content.Context
import dev.omalauncher.upgrade.Versioned
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal class CallDiagnostics(private val activeId: String? = null) {
    private val events = ArrayDeque<Point>()
    private var dropped = 0
    @Volatile private var instanceFingerprint: String? = null

    fun setFingerprint(value: String?) {
        val valid = value?.takeIf { it.matches(safeFingerprint) }
        if (valid != null) instanceFingerprint = valid
    }

    private data class Point(
        val ms: Long, val event: String, val turn: Long, val reply: Int, val step: Int,
        val played: Long, val speaker: Boolean, val muted: Boolean, val surface: CallSurface,
        val task: Int, val value: Long, val version: Int = -1, val part: Int = -1,
    ) {
        fun encode() = JSONObject()
            .put("ms", ms).put("event", event).put("turn", turn).put("reply", reply).put("step", step)
            .put("played_ms", played).put("speaker", speaker).put("muted", muted).put("surface", surface.name)
            .apply {
                if (task > 0) put("task", task)
                if (version >= 0) put("version", version)
                if (part >= 0) put("part", part)
                if (value > 0) put("value", value)
            }
    }

    @Synchronized
    fun record(
        ms: Long, event: String, turn: Long, reply: Int, step: Int,
        played: Long, speaker: Boolean, muted: Boolean, surface: CallSurface,
        task: Int = 0, value: Long = 0, version: Int = -1, part: Int = -1,
    ): Boolean {
        if (event !in allowed) return false
        if (events.size == LIMIT) {
            events.removeFirst()
            dropped++
        }
        events.addLast(Point(ms, event, turn, reply, step, played, speaker, muted, surface, task, value, version, part))
        return true
    }

    @Synchronized
    private fun capture() = events.toList() to dropped

    @androidx.annotation.VisibleForTesting
    @Synchronized
    internal fun eventNames() = events.map { it.event }

    fun finish(
        root: File, id: String, build: Int, sdk: Int,
        fingerprint: String? = instanceFingerprint ?: cachedFingerprint,
    ): kotlinx.coroutines.Job {
        val (snapshot, omitted) = capture()
        val digest = fingerprint?.takeIf { it.matches(safeFingerprint) }
        return scope.launch {
            runCatching {
                val data = JSONObject().put("build", build).put("sdk", sdk).put("model", REALTIME_MODEL)
                    .put("dropped", omitted).put("events", JSONArray(snapshot.map { it.encode() }))
                    .apply { if (digest != null) put("fingerprint", digest) }
                save(root, id, data)
            }
        }
    }

    companion object {
        const val LIMIT = 384
        private const val HISTORY = 8
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
        private val safeFingerprint = Regex("[0-9a-f]{8,16}")
        @Volatile private var cachedFingerprint: String? = null
        @Volatile private var fingerprintAttempted = false

        fun computeFingerprint(file: File): String? = runCatching {
            if (!file.isFile || !file.canRead()) return null
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16_384)
            file.inputStream().use { stream ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val bytes = digest.digest()
            buildString(12) {
                for (i in 0 until 6) append("%02x".format(bytes[i].toInt() and 0xff))
            }
        }.getOrNull()

        fun loadFingerprint(context: Context): String? {
            if (fingerprintAttempted) return cachedFingerprint
            val computed = runCatching {
                context.applicationInfo?.sourceDir?.let(::File)?.let(::computeFingerprint)
            }.getOrNull()
            synchronized(this) {
                if (!fingerprintAttempted) {
                    cachedFingerprint = computed
                    fingerprintAttempted = true
                }
                return cachedFingerprint
            }
        }

        private val allowed = setOf(
            "mic-bluetooth", "mic-wired", "mic-usb", "mic-phone", "mic-other", "mic-silenced", "mic-restored",
            "audio-ready", "focus-paused", "focus-resumed", "focus-lost",
            "start", "connected", "ready", "locked", "unlocked", "greeting", "work-ack", "vad-start", "vad-confirmed", "vad-noise", "vad-stop",
            "commit-ignored", "commit", "create", "created", "packet", "played", "cut", "drained", "flush-ms",
            "barge-in", "cancel-speech", "cancel-greeting", "cancel-route", "cancel-overflow", "done", "done-partial", "ask", "question",
            "function", "function-silent", "step", "report", "report-retry", "report-unheard", "result",
            "text-ready", "reading-start", "reading-paused", "reading-finished", "reading-gap", "reading-mismatch",
            "fact-ready", "first-fact", "snapshot", "task-revised",
            "part-confirmed", "part-unconfirmed", "part-cut", "part-evicted", "part-revoked",
            "wait-speech", "wait-playback", "wait-response", "wait-pause", "wait-question", "wait-overlap", "wait-history", "wait-locked",
            "output-held", "output-released",
            "send-rejected", "create-rejected", "create-timeout", "response-timeout",
            "truncate-ok", "truncate-error", "truncate-deleted", "truncate-timeout",
            "history-error", "history-timeout", "cancel-ignored", "aux-error", "context-error", "stale-error", "session-lost",
            "overlap-weak", "speech-sustained", "speech-distinct",
            "overlap-held", "overlap-owner", "overlap-echo", "overlap-unclear", "overlap-cleared",
            "queued", "started", "agent-loading", "tool-args", "tool-done", "tool-final", "tool-duplicate",
            "mute", "unmute", "route", "route-error", "end", "failure",
            "server-error", "server-busy", "auth-error", "connect-error", "transport-error", "audio-error",
            "malformed-event", "model-error", "timeout", "socket-closed", "memory_save", "memory_read", "manage_preferences", "manage_tasks",
            "phone_action", "wait_for_user", "tool-error", "tool-failed", "tool-busy", "tool-unavailable",
            "tool-denied", "tool-inactive", "tool-no_originating_agent", "tool-linux_stopped",
            "tool-linux_not_installed", "tool-unknown_task", "tool-stopped_outcome_unknown",
            "question-played", "question-timeout", "question-cut", "question-unheard", "answer-accepted", "answer-rejected",
            "suggestion-reserved", "suggestion-ask", "suggestion-played", "suggestion-confirmed",
            "suggestion-cut", "suggestion-unheard", "suggestion-released", "suggestion-expired",
            "suggestion-decided", "suggestion-rejected",
            "report-pending", "report-behind-question", "report-ready", "task-at-hangup",
            "idle-timeout", "session-invalid", "speech-busy", "background-lost", "hangup", "response-failed",
        ) + CallState.entries.map { "task-" + it.wire } +
            taskOperations.map { "delegate-" + it } +
            ReportIssue.values().map { "report-issue-" + it.code }
        private val safeId = Regex("[a-zA-Z0-9-]{1,64}")

        fun isAllowed(event: String) = event in allowed

        private fun files(root: File) = File(root, "call-diagnostics").listFiles().orEmpty()
            .filter { it.extension == "json" && it.nameWithoutExtension.matches(safeId) }
            .sortedByDescending { it.lastModified() }

        @Synchronized
        private fun save(root: File, id: String, data: JSONObject) {
            require(id.matches(safeId))
            val folder = File(root, "call-diagnostics")
            folder.mkdirs()
            val target = File(folder, "$id.json")
            Versioned.writeFile(target, 1, data)
            files(root).filterNot { it == target }.drop(HISTORY - 1).forEach { it.delete() }
        }

        fun exportTask(root: File, task: String?, choice: String?): String? {
            if (task == null && choice == null) return null
            val report = dev.omalauncher.assistant.TaskTrace.open(root).read(task = task, choice = choice)
            if (report.rows.isEmpty()) return null
            return JSONObject().put("schema", 1).put("journal_included", false)
                .put("task_diagnostics", report.export()).toString(2)
        }

        fun snapshot(root: File, active: CallDiagnostics? = null): JSONObject {
            val calls = JSONArray()
            val ids = mutableListOf<String>()
            var unavailable = 0
            active?.activeId?.let { id ->
                val (points, omitted) = active.capture()
                val digest = (active.instanceFingerprint ?: cachedFingerprint)?.takeIf { it.matches(safeFingerprint) }
                ids.add(id)
                calls.put(JSONObject().put("call", ids.size).put("active", true).put("model", REALTIME_MODEL)
                    .put("dropped", omitted).put("events", JSONArray(points.map { it.encode() }))
                    .apply { if (digest != null) put("fingerprint", digest) })
            }
            val files = synchronized(this) { files(root).filterNot { it.nameWithoutExtension in ids }.take(HISTORY) }
            for (file in files) {
                val data = timeline(file)
                if (data == null) {
                    unavailable++
                    continue
                }
                ids.add(file.nameWithoutExtension)
                calls.put(data.put("call", ids.size).put("active", false))
            }
            val tasks = dev.omalauncher.assistant.TaskTrace.open(root).read()
            return JSONObject().put("schema", 1).put("journal_included", false)
                .put("calls", calls).put("unavailable_calls", unavailable)
                .put("task_diagnostics", tasks.timeline(ids))
        }

        private fun timeline(file: File): JSONObject? {
            val stored = file.takeIf { it.length() in 1..160_000 }?.let {
                runCatching { Versioned.readFile(it, 1) }.getOrNull()
            }
            val result = JSONObject().put("schema", 1)
            val timeline = JSONArray()
            stored?.let { data ->
                val rows = data.optJSONArray("events") ?: return null
                result.put("build", data.optInt("build")).put("sdk", data.optInt("sdk"))
                    .put("dropped", data.optInt("dropped"))
                val digest = data.optString("fingerprint")
                if (digest.matches(safeFingerprint)) result.put("fingerprint", digest)
                val model = data.optString("model")
                if (matchesLiveModel(model)) result.put("model", model)
                for (i in 0 until minOf(LIMIT, rows.length())) {
                    val row = rows.optJSONObject(i) ?: continue
                    val name = row.optString("event").takeIf { it in allowed } ?: continue
                    val surface = CallSurface.entries.firstOrNull { it.name == row.optString("surface") } ?: continue
                    timeline.put(Point(
                        row.optLong("ms"), name, row.optLong("turn"), row.optInt("reply"), row.optInt("step"),
                        row.optLong("played_ms"), row.optBoolean("speaker"), row.optBoolean("muted"), surface,
                        row.optInt("task"), row.optLong("value"),
                        row.optInt("version", -1), row.optInt("part", -1),
                    ).encode())
                }
            } ?: return null
            return result.put("trace_available", timeline.length() > 0).put("events", timeline)
        }

        @Synchronized
        fun export(root: File, stamp: CallStamp?, includeJournal: Boolean): String? {
            val file = files(root).firstOrNull { stamp == null || it.nameWithoutExtension == stamp.id }
            val result = file?.let(::timeline) ?: if (stamp == null) return null else
                JSONObject().put("schema", 1).put("trace_available", false).put("events", JSONArray())
            if (stamp != null) {
                result.put("pending", stamp.pending)
                result.put("journal_available", stamp.journal.any { it.kind != "end" })
                    .put("journal_included", includeJournal)
                result.put("tasks", JSONArray(stamp.tasks.mapIndexed { i, task ->
                    JSONObject().put("task", i + 1).put("playback", task.playback.name)
                        .put("outcome", CallState.entries.find { it.wire == task.outcome }?.wire ?: "unknown")
                }))
                if (includeJournal) {
                    fun encode(lines: List<CallLine>) = JSONArray(lines.map {
                        JSONObject().put("kind", it.kind).put("text", it.text)
                    })
                    val rows = encode(stamp.journal.takeLast(CallJournal.LIMIT))
                    result.put("journal", encode(CallJournal.decode(rows)))
                }
            }
            val id = stamp?.id ?: file?.nameWithoutExtension
            if (id != null) {
                val trace = dev.omalauncher.assistant.TaskTrace.open(root).read(call = id)
                result.put("task_diagnostics", trace.export())
            }
            return result.toString(2)
        }
    }
}
