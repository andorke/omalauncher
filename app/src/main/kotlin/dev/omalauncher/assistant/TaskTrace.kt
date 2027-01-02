package dev.omalauncher.assistant

import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal enum class TraceKind {
    Accepted, Command, Duplicate, Invalid, Declined, Local, Read, AnswerOnly, Queued, Correction, Confirmed, Refused, Unknown,
    Registered, WaitingSlot, Slot, Preparing, Reused, Ready, Sent, FirstEvent, Step, Returned,
    AgentDisconnected, AgentUnavailable, AgentTimeout, AgentError, AgentUnconfirmed, ReportMissing, ReportInvalid, ReportRequested, ReportRejected, ReportTimeout,
    ScreenBegin, ScreenReady, ScreenAction, ScreenReturned, ScreenClosed, ScreenFailed,
    Asked, QuestionPlayed, Answered, Applied, Expired, WaitingOwner,
    Verified, Empty, Unconfirmed, Partial, Failed, Cancelled, Stale, Saved, WriteFailed, Recovered,
    Detached, DetachDenied, LateResult, VoiceClosed, WaitingPause, Grouped, VoiceSent, VoiceRejected,
    Generating, Packet, Playing, Drained, Interrupted, Silent, Disconnected,
    Publishing, Published, DeckSaved, DeckSkipped, DeckWriteFailed,
    Scheduled, Alarm, WorkManager, Enqueued, ScheduleFailed, Wake, Deferred, Retry, NoNetwork, NoLinux, Disabled, Limited,
    NoDeadline, Coalesced, AlarmFailed, NotificationRequested, NotificationSkipped, PermissionDenied, ChannelBlocked, Posted, PostFailed, Offered, Resolved, SourceChecked, SourcePartial,
    Reserved, Released, Reconciled, BatchStaged, BatchCommitted, SourceRevoked, CoverageGap;

    val progress get() = this == Step || this == Returned || this == ScreenAction || this == ScreenReturned
}

internal enum class TraceReason {
    QuietHours,
    RulePaused,
    RuleExcluded,
    VoiceDisabled,
    DailyLimit,
    ActiveReservation,
    ReservationExpired,
    SourceRevoked,
    SourceUnavailable,
    SourcePartial,
    SourceBackoff,
    CursorExpired,
    StaleVersion,
    OwnerChanged,
    AlreadyResolved,
    InFlight,
    UnconfirmedOutcome,
    AlreadyDispatched,
    TargetDeleted,
    BackgroundDisabled,
    BudgetExhausted,
    UserBusy,
    Offline,
    LinuxUnavailable,
    NoChanges,
    ModelSkipped,
    RecoveredBatch,
    DryRun,
    ConfirmationRequired,
    ToolResult,
    DeliveredText,
    ConfirmedAction,
    VerifiedArtifact,
    VerifiedObservation,
    MissingMaterial,
}

internal enum class TraceSource { Voice, Deck, Background, Task }

internal fun BackgroundEligibility.Deferred.traceKind(enabled: Boolean) = when {
    !enabled -> TraceKind.Disabled
    blockReason == TaskBlockReason.NETWORK_UNAVAILABLE -> TraceKind.NoNetwork
    blockReason == TaskBlockReason.LINUX_UNAVAILABLE -> TraceKind.NoLinux
    blockReason == TaskBlockReason.LIMIT_EXCEEDED || blockReason == TaskBlockReason.NO_PROGRESS_LIMIT ||
        reason == "active_background_limit" || reason == "user_agent_busy" -> TraceKind.Limited
    reason == "task_already_running" -> TraceKind.Coalesced
    else -> TraceKind.Deferred
}

internal fun NotificationDecision.traceKind() = when (this) {
    is NotificationDecision.Deliver -> TraceKind.NotificationRequested
    is NotificationDecision.Suppress -> if (reason == "system_notifications_not_allowed") TraceKind.PermissionDenied
        else TraceKind.NotificationSkipped
}

internal data class TraceRef(
    val call: String? = null,
    val attempt: String? = null,
    val command: String? = null,
    val task: String? = null,
    val run: String? = null,
    val version: Long = 0,
    val reply: Int = 0,
    val owner: Long = 0,
    val result: Long = 0,
    val source: TraceSource = if (call != null) TraceSource.Voice else TraceSource.Task,
    val stream: String? = null,
) {
    fun privateKeys() = copy(
        call = call?.opaque(),
        attempt = attempt?.opaque(),
        command = command?.opaque(),
        task = task?.opaque(),
        run = run?.opaque(),
        stream = stream?.opaque(),
    )
}

private fun String.opaque(): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(toByteArray())
    return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(hash.copyOf(16))
}

internal data class TraceRow(
    val number: Long,
    val time: Long,
    val elapsed: Long,
    val process: Long,
    val kind: TraceKind,
    val ref: TraceRef,
    val value: Long,
    val reason: TraceReason? = null,
) {
    fun encode() = JSONArray().put(number).put(time).put(elapsed).put(process).put(kind.name)
        .put(ref.call.orEmpty()).put(ref.attempt.orEmpty()).put(ref.command.orEmpty())
        .put(ref.task.orEmpty()).put(ref.run.orEmpty()).put(ref.version).put(ref.reply)
        .put(ref.owner).put(ref.result).put(value).put(ref.source.name)
        .apply {
            if (reason != null || ref.stream != null) {
                put(reason?.name.orEmpty())
                put(ref.stream.orEmpty())
            }
        }

    companion object {
        private val opaque = Regex("[a-zA-Z0-9_-]{22}")
        fun decode(a: JSONArray): TraceRow {
            fun key(i: Int) = if (i < a.length()) a.getString(i).ifEmpty { null }?.also { require(opaque.matches(it)) } else null
            val reason = if (a.length() > 16) a.getString(16).ifEmpty { null }?.let(TraceReason::valueOf) else null
            return TraceRow(a.getLong(0), a.getLong(1), a.getLong(2), a.getLong(3),
                TraceKind.valueOf(a.getString(4)), TraceRef(key(5), key(6), key(7), key(8), key(9),
                    a.getLong(10), a.getInt(11), a.getLong(12), a.getLong(13),
                    if (a.length() > 15) TraceSource.valueOf(a.getString(15))
                    else if (key(5) != null) TraceSource.Voice else TraceSource.Task,
                    key(17)), a.getLong(14), reason)
        }
    }
}

internal data class TraceChoice(val time: Long, val key: String, val kind: TraceKind, val source: TraceSource)

internal class TraceReport(val rows: List<TraceRow>, val gap: Boolean, private val observedAt: Long) {
    private val current by lazy {
        val versions = mutableMapOf<String, Long>()
        val runs = mutableMapOf<String, String?>()
        val starts = mutableMapOf<String, Int>()
        val results = mutableMapOf<String, Long>()
        for ((i, row) in rows.withIndex()) {
            val r = row.ref
            val task = r.task ?: continue
            val version = versions[task] ?: 0L
            if (r.version > version || r.version == version && row.kind == TraceKind.Registered) {
                versions[task] = r.version
                runs[task] = r.run
                starts[task] = i
                results.remove(task)
            }
            if (r.version == versions[task] && row.kind == TraceKind.Saved && r.result > 0) results[task] = r.result
        }
        val floor = starts.values.minOrNull() ?: 0
        val filtered = rows.filterIndexed { i, row ->
            val r = row.ref
            val task = r.task
            if (task == null) i >= floor else {
                val run = runs[task]
                i >= (starts[task] ?: 0) && (r.version == 0L || r.version == versions[task]) &&
                    (run == null || r.run == null || run == r.run) &&
                    (r.result == 0L || r.run != null || r.result == results[task])
            }
        }
        if (floor == 0) filtered else {
            val groups = filtered.mapNotNull { r ->
                if (r.ref.task != null && r.ref.reply > 0) r.ref.call to r.ref.reply else null
            }.toSet()
            filtered.filter { r -> r.ref.task != null || r.ref.reply == 0 || (r.ref.call to r.ref.reply) in groups }
        }
    }
    private val kinds by lazy { current.mapTo(mutableSetOf()) { it.kind } }
    val last get() = current.lastOrNull()?.kind
    val choices by lazy {
        val attempts = linkedMapOf<String, TraceChoice>()
        for (r in rows) {
            val key = r.ref.attempt ?: continue
            if (r.kind == TraceKind.Scheduled || r.kind == TraceKind.Enqueued) continue
            val previous = attempts[key]
            if (previous != null && r.kind in setOf(TraceKind.VoiceClosed, TraceKind.Generating,
                    TraceKind.Packet, TraceKind.Playing, TraceKind.Drained, TraceKind.VoiceSent)) continue
            if (previous == null && r.ref.call != null && r.kind != TraceKind.Accepted && r.ref.command == null) continue
            attempts[key] = TraceChoice(previous?.time ?: r.time, key, r.kind, previous?.source ?: r.ref.source)
        }
        attempts.values.toList().asReversed().take(40)
    }
    val missing by lazy {
        val open = mutableSetOf<String>()
        val starts = mutableSetOf<String>()
        for (r in rows) {
            val attempt = r.ref.attempt ?: continue
            if (r.kind == TraceKind.Accepted && r.ref.call != null) open.add(attempt)
            if (r.kind in decisions) open.remove(attempt)
        }
        for (r in current) {
            val run = r.ref.run ?: continue
            when (r.kind) {
                TraceKind.Registered -> starts.add(run)
                TraceKind.Sent, TraceKind.WaitingSlot, TraceKind.Cancelled, TraceKind.Failed,
                TraceKind.NoNetwork, TraceKind.NoLinux, TraceKind.Stale -> starts.remove(run)
                else -> Unit
            }
        }
        gap || rows.isEmpty() || open.isNotEmpty() || starts.isNotEmpty() || wakeMissing
    }
    val problem by lazy {
        val issues = mutableMapOf<Pair<String?, Int>, TraceKind>()
        val scheduled = current.filter { it.kind == TraceKind.Enqueued || it.kind == TraceKind.Alarm }
            .mapTo(mutableSetOf()) { it.ref.task to it.ref.attempt }
        for (row in current) {
            val kind = row.kind
            val key = row.ref.task to when (kind) {
                TraceKind.Drained, TraceKind.Interrupted, TraceKind.Disconnected, TraceKind.VoiceRejected, TraceKind.Silent -> 1
                TraceKind.DeckWriteFailed, TraceKind.DeckSaved -> 2
                TraceKind.Posted, TraceKind.PostFailed, TraceKind.ChannelBlocked, TraceKind.PermissionDenied -> 3
                TraceKind.WriteFailed, TraceKind.Saved -> 4
                TraceKind.Enqueued, TraceKind.ScheduleFailed, TraceKind.Alarm, TraceKind.AlarmFailed, TraceKind.Wake -> 5
                else -> 0
            }
            when (kind) {
                TraceKind.Drained, TraceKind.DeckSaved, TraceKind.Posted, TraceKind.Saved,
                TraceKind.Enqueued, TraceKind.Alarm, TraceKind.Wake, TraceKind.Sent, TraceKind.Verified, TraceKind.Confirmed -> issues.remove(key)
                TraceKind.AlarmFailed, TraceKind.ScheduleFailed -> {
                    if ((row.ref.task to row.ref.attempt) !in scheduled) issues[key] = kind
                }
                TraceKind.Unknown, TraceKind.Unconfirmed, TraceKind.Failed, TraceKind.Invalid, TraceKind.Silent,
                TraceKind.Partial, TraceKind.Empty, TraceKind.Declined, TraceKind.Refused, TraceKind.WriteFailed, TraceKind.Interrupted,
                TraceKind.Disconnected, TraceKind.Expired, TraceKind.ScreenFailed, TraceKind.VoiceRejected,
                TraceKind.DeckWriteFailed, TraceKind.PostFailed, TraceKind.NoNetwork,
                TraceKind.NoLinux, TraceKind.Disabled, TraceKind.Limited, TraceKind.ChannelBlocked,
                TraceKind.PermissionDenied -> {
                    issues.remove(key)
                    issues[key] = kind
                }
                else -> Unit
            }
        }
        issues.values.lastOrNull()
    }

    private val lastAudio by lazy {
        current.lastOrNull { it.kind in audioOutcomes }
    }
    val audioPlayed get() = lastAudio?.kind == TraceKind.Drained

    val next by lazy {
        var waiting: TraceKind? = null
        for (r in current) when (r.kind) {
            TraceKind.Queued, TraceKind.WaitingSlot -> waiting = TraceKind.Slot
            TraceKind.Correction -> waiting = TraceKind.Confirmed
            TraceKind.Slot, TraceKind.Preparing, TraceKind.Reused -> waiting = TraceKind.Ready
            TraceKind.Ready -> waiting = TraceKind.Sent
            TraceKind.Sent -> waiting = if (r.ref.source == TraceSource.Deck) null else TraceKind.FirstEvent
            TraceKind.FirstEvent, TraceKind.Step, TraceKind.Applied, TraceKind.ScreenReturned -> waiting = TraceKind.Returned
            TraceKind.ScreenBegin -> waiting = TraceKind.ScreenReady
            TraceKind.ScreenAction -> waiting = TraceKind.ScreenReturned
            TraceKind.ScreenReady, TraceKind.ScreenFailed, TraceKind.ScreenClosed -> waiting = TraceKind.Returned
            TraceKind.Asked, TraceKind.WaitingOwner -> waiting = TraceKind.Answered
            TraceKind.Answered -> waiting = TraceKind.Applied
            TraceKind.WaitingPause, TraceKind.Grouped, TraceKind.VoiceSent -> waiting = TraceKind.Drained
            TraceKind.Verified -> waiting = TraceKind.Saved
            TraceKind.Scheduled, TraceKind.Retry -> waiting = TraceKind.Wake
            TraceKind.ScheduleFailed, TraceKind.AlarmFailed -> if (problem == r.kind && waiting == TraceKind.Wake) waiting = null
            TraceKind.Publishing, TraceKind.Published -> waiting = TraceKind.DeckSaved
            TraceKind.NotificationRequested -> waiting = TraceKind.Posted
            TraceKind.NoDeadline -> if (waiting == TraceKind.Wake) waiting = null
            TraceKind.Wake, TraceKind.Stale, TraceKind.Cancelled,
            TraceKind.Failed, TraceKind.Expired, TraceKind.Declined, TraceKind.Invalid,
            TraceKind.Refused, TraceKind.Unknown, TraceKind.Confirmed -> waiting = null
            TraceKind.Interrupted, TraceKind.Disconnected, TraceKind.Silent, TraceKind.VoiceRejected,
            TraceKind.VoiceClosed -> if (waiting == TraceKind.Drained) waiting = null
            TraceKind.PostFailed, TraceKind.PermissionDenied, TraceKind.ChannelBlocked,
            TraceKind.NotificationSkipped -> if (waiting == TraceKind.Posted) waiting = null
            TraceKind.DeckSkipped, TraceKind.DeckWriteFailed -> if (waiting == TraceKind.DeckSaved) waiting = null
            TraceKind.Partial, TraceKind.Empty, TraceKind.Unconfirmed, TraceKind.WriteFailed,
            TraceKind.Saved, TraceKind.Returned -> if (waiting != TraceKind.Wake) waiting = null
            else -> if (r.kind == waiting) waiting = null
        }
        waiting
    }

    val dueAt by lazy {
        if (next != TraceKind.Wake) null else current.lastOrNull {
            it.kind == TraceKind.Retry || it.kind == TraceKind.Scheduled
        }?.let { it.time + it.value }
    }

    val wakeMissing by lazy {
        val deadline = dueAt ?: return@lazy false
        if (deadline >= observedAt) return@lazy false
        val lastSchedule = current.indexOfLast { it.kind == TraceKind.Scheduled || it.kind == TraceKind.Retry }
        val schedule = current[lastSchedule].ref
        current.asSequence().drop(lastSchedule + 1).any {
            it.ref.attempt == schedule.attempt && it.kind in setOf(TraceKind.Enqueued, TraceKind.Alarm)
        }
    }

    val elapsedMs by lazy {
        val initial = current.firstOrNull() ?: return@lazy null
        val run = initial.ref.run
        val first = if (run == null) initial else rows.first { it.ref.run == run && it.ref.task == initial.ref.task }
        val end = current.last()
        if (first.process != end.process) null else (end.elapsed - first.elapsed).coerceAtLeast(0)
    }

    private companion object {
        val audioOutcomes = setOf(TraceKind.Drained, TraceKind.Interrupted, TraceKind.Disconnected,
            TraceKind.Silent, TraceKind.VoiceRejected)
        val verdicts = setOf(TraceKind.Verified, TraceKind.Empty, TraceKind.Unconfirmed, TraceKind.Partial,
            TraceKind.Cancelled, TraceKind.Failed)
        val decisions = setOf(TraceKind.Duplicate, TraceKind.Command, TraceKind.Invalid, TraceKind.Declined,
            TraceKind.Local, TraceKind.Read, TraceKind.AnswerOnly, TraceKind.Correction, TraceKind.Sent)
    }

    fun summary(): JSONObject = encode(false)

    fun export(): JSONObject = encode(true)

    fun timeline(calls: List<String>): JSONObject {
        val ids = mutableMapOf<Pair<String, String>, Int>()
        calls.forEachIndexed { index, id -> ids["call" to id.opaque()] = index + 1 }
        return JSONObject().put("schema", 1).put("gap", gap).put("events", events(ids))
    }

    private fun events(ids: MutableMap<Pair<String, String>, Int>): JSONArray {
        val events = JSONArray()
        val origin = mutableMapOf<Long, Long>()
        for ((i, row) in rows.withIndex()) {
            val r = row.ref
            val start = origin.getOrPut(row.process) { row.elapsed }
            val event = JSONObject().put("seq", i + 1).put("event", row.kind.name).put("source", r.source.name)
                .put("process", origin.keys.indexOf(row.process) + 1).put("ms", (row.elapsed - start).coerceAtLeast(0))
            fun link(type: String, key: String?) {
                if (key != null) event.put(type, ids.getOrPut(type to key) { ids.size + 1 })
            }
            link("attempt", r.attempt)
            link("call", r.call)
            link("command", r.command)
            link("task", r.task)
            link("run", r.run)
            link("stream", r.stream)
            if (r.version > 0) event.put("goal_version", r.version)
            if (r.owner > 0) link("owner", r.owner.toString())
            if (r.result > 0) link("result", "${r.task}/${r.run}/${r.result}")
            if (r.reply > 0) link("reply", "${r.call}/${r.reply}")
            if (row.value != 0L || row.kind == TraceKind.Scheduled || row.kind == TraceKind.Retry) event.put(if (row.kind in setOf(TraceKind.Scheduled, TraceKind.Retry)) "due_in_ms" else "value", row.value)
            row.reason?.let { event.put("reason", it.name) }
            events.put(event)
        }
        return events
    }

    private fun encode(includeEvents: Boolean): JSONObject {
        val ids = mutableMapOf<Pair<String, String>, Int>()
        val events = if (includeEvents) events(ids) else null
        val delivery = JSONArray()
        fun channel(name: String, expected: TraceKind, success: TraceKind, failures: Set<TraceKind>): JSONObject {
            val c = JSONObject().put("channel", name)
            if (expected in kinds || success in kinds) c.put("expected", true)
            val last = current.lastOrNull { it.kind == success || it.kind in failures }?.kind
            if (last != null) c.put("outcome", last.name)
            if (last != null && last != success) c.put("reason", last.name)
            delivery.put(c)
            return c
        }
        channel("deck", TraceKind.Publishing, TraceKind.DeckSaved, setOf(TraceKind.DeckSkipped, TraceKind.DeckWriteFailed))
            .put("published", TraceKind.Published in kinds)
            .put("saved", current.lastOrNull { it.kind == TraceKind.DeckSaved || it.kind == TraceKind.DeckWriteFailed }?.kind == TraceKind.DeckSaved)
        val audio = channel("voice", TraceKind.WaitingPause, TraceKind.Drained,
            setOf(TraceKind.Silent, TraceKind.Interrupted, TraceKind.VoiceRejected, TraceKind.Disconnected))
        audio.put("mention", "unknown")
        lastAudio?.let { reply ->
            if (reply.kind == TraceKind.Drained || reply.kind == TraceKind.Interrupted) audio.put("played_ms", reply.value)
            val ref = reply.ref
            if (ref.reply > 0) ids["reply" to "${ref.call}/${ref.reply}"]?.let { audio.put("reply", it) }
        }
        val notification = channel("notification", TraceKind.NotificationRequested, TraceKind.Posted,
            setOf(TraceKind.ChannelBlocked, TraceKind.PermissionDenied, TraceKind.PostFailed, TraceKind.NotificationSkipped))
        if (notification.optString("outcome") == TraceKind.NotificationSkipped.name) notification.put("expected", false)
        val single = rows.mapNotNull { it.ref.task }.distinct().size == 1
        return JSONObject().put("schema", 1).put("delivery", delivery)
            .apply { if (includeEvents) put("events", events) }
            .put("gaps", JSONArray().apply {
                if (missing) put("incomplete")
                if (wakeMissing) put("wake_not_observed")
            })
            .apply {
                last?.let { put("last", it.name) }
                problem?.let { put("problem", it.name) }
                next?.let { put("next", it.name) }
                elapsedMs?.let { put("elapsed_ms", it) }
                dueAt?.let { due -> put("due_in_ms", due - observedAt) }
                val lastReason = current.lastOrNull { it.reason != null }?.reason
                if (lastReason != null) put("reason", lastReason.name)
                val coverageKinds = setOf(
                    TraceKind.SourceChecked, TraceKind.SourcePartial, TraceKind.SourceRevoked,
                    TraceKind.CoverageGap, TraceKind.BatchStaged, TraceKind.BatchCommitted,
                )
                val coverageRows = rows.filter { it.kind in coverageKinds }
                if (coverageRows.isNotEmpty()) {
                    put("coverage", JSONObject()
                        .put("streams", coverageRows.mapNotNull { it.ref.stream }.distinct().size)
                        .put("checked", coverageRows.count { it.kind == TraceKind.SourceChecked || it.kind == TraceKind.BatchCommitted })
                        .put("partial", coverageRows.count { it.kind == TraceKind.SourcePartial })
                        .put("revoked", coverageRows.count { it.kind == TraceKind.SourceRevoked })
                        .put("gaps", coverageRows.count { it.kind == TraceKind.CoverageGap }))
                }
                if (single) {
                    put("verified", current.lastOrNull { it.kind in verdicts }?.kind == TraceKind.Verified)
                    put("result_saved", current.any { it.kind == TraceKind.Saved })
                }
            }
    }
}

internal class TaskTrace(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val queue = ArrayDeque<TraceRow>()
    private val rows = ArrayDeque<TraceRow>()
    private val lock = Any()
    private val file = File(dir, "task-trace.json")
    private var initialized = false
    private var protected = false
    private var scheduled = false
    private var serial = 0L
    private var lost = false
    private var overflow = false
    private var dirty = false
    private var highWater = 0L
    private val process = java.util.concurrent.ThreadLocalRandom.current().nextLong()
    private var active = emptySet<String>()
    private var activeUpdate: Set<String>? = null

    fun mark(kind: TraceKind, ref: TraceRef, value: Long = 0, reason: TraceReason? = null) {
        synchronized(queue) {
            if (queue.size >= PENDING) {
                overflow = true
                if (kind.progress) return
                val skip = queue.indexOfFirst { it.kind.progress }
                queue.removeAt(skip.coerceAtLeast(0))
            }
            queue.addLast(TraceRow(++serial, clock(), System.nanoTime() / 1_000_000L, process, kind, ref, value, reason))
            schedule()
        }
    }

    private fun schedule() {
        if (scheduled) return
        scheduled = true
        writer.schedule({ synchronized(lock) { drain() } }, 180, TimeUnit.MILLISECONDS)
    }

    fun maintain(tasks: Set<String>) {
        synchronized(queue) {
            activeUpdate = tasks
            schedule()
        }
    }

    private fun load() {
        if (initialized) return
        initialized = true
        if (!file.exists()) return
        runCatching {
            require(file.length() <= LIMIT_BYTES)
            val raw = file.readText()
            val version = JSONObject(raw).optInt("v")
            if (version > 3) {
                protected = true
                lost = true
                return
            }
            val source = Versioned.read(raw, 3) { _, data -> data } as JSONObject
            lost = source.optBoolean("gap")
            highWater = source.optLong("high")
            val list = source.getJSONArray("events")
            for (i in 0 until list.length()) {
                runCatching { TraceRow.decode(list.getJSONArray(i)) }.onSuccess { rows.addLast(it) }.onFailure { lost = true }
            }
        }.onFailure { lost = true }
    }

    private fun drain() {
        load()
        val update: Set<String>?
        val added = synchronized(queue) {
            update = activeUpdate
            activeUpdate = null
            if (overflow) lost = true
            overflow = false
            scheduled = false
            queue.toList().also { queue.clear() }
        }
        if (protected) return
        if (update != null) active = update.mapTo(mutableSetOf()) { it.opaque() }
        val now = clock()
        if (now < highWater) lost = true
        highWater = maxOf(highWater, now)
        for (row in added) rows.addLast(row.copy(ref = row.ref.privateKeys()))
        val oldSize = rows.size
        val cutoff = highWater - RETAIN
        val recent = rows.asSequence().filter { it.time >= cutoff }.mapNotNull { it.ref.task }.toSet()
        val keep = mutableSetOf<String>()
        val anchors = rows.asReversed().filter {
            val id = it.ref.task
            id != null && id in active && !it.kind.progress && keep.add(id)
        }.toSet()
        rows.removeAll { it.time < cutoff && it.ref.task !in recent && it !in anchors }
        if (rows.size > CAP) {
            lost = true
            var extra = rows.size - CAP
            rows.removeAll { row -> (extra > 0 && row.kind.progress).also { if (it) extra-- } }
            if (extra > 0) rows.removeAll { row -> (extra > 0 && row !in anchors).also { if (it) extra-- } }
            while (rows.size > CAP) rows.removeFirst()
        }
        if (!dirty && oldSize == rows.size && added.isEmpty()) return
        runCatching {
            val data = JSONObject().put("gap", lost).put("high", highWater)
                .put("events", JSONArray(rows.map { it.encode() }))
            check(Versioned.write(3, data).toByteArray().size <= LIMIT_BYTES)
            Versioned.writeFile(file, 3, data)
            dirty = false
        }.onFailure { lost = true; dirty = true }
    }

    fun read(call: String? = null, task: String? = null, choice: String? = null): TraceReport = synchronized(lock) {
        drain()
        val c = call?.opaque()
        val t = task?.opaque()
        val exact = rows.filter { row ->
            (c == null || row.ref.call == c) && (t == null || row.ref.task == t) &&
                (choice == null || choice == row.ref.attempt || choice == row.ref.task)
        }
        val tasks = exact.mapNotNull { it.ref.task }.toSet()
        val linked = if (t != null) exact else rows.filter { it.ref.task in tasks }
        val groups = (exact + linked).mapNotNull { r ->
            r.ref.call?.takeIf { r.ref.reply > 0 }?.let { it to r.ref.reply }
        }.toSet()
        val selected = (exact + linked).toSet()
        val attempts = selected.mapNotNull { it.ref.attempt }.toSet()
        val calls = selected.mapNotNull { it.ref.call }.toSet()
        val publication = setOf(TraceKind.Publishing, TraceKind.Published, TraceKind.DeckSaved,
            TraceKind.DeckSkipped, TraceKind.DeckWriteFailed, TraceKind.VoiceClosed)
        val selection = rows.filter { row ->
            row in selected || row.ref.task == null && ((row.ref.call to row.ref.reply) in groups ||
                row.ref.attempt in attempts && row.kind == TraceKind.Accepted ||
                row.ref.call in calls && row.kind in publication)
        }
        TraceReport(selection, lost || selection.zipWithNext().any { (x, y) -> y.process == x.process && y.number <= x.number }, clock())
    }

    fun clear() = synchronized(lock) {
        load()
        synchronized(queue) { queue.clear(); overflow = false }
        rows.clear()
        highWater = 0L
        dirty = false
        if (!protected) lost = file.exists() && !file.delete()
    }

    companion object {
        private const val PENDING = 512
        private const val CAP = 3584
        private const val LIMIT_BYTES = 2_400_000L
        private const val RETAIN = 7L * 86400000
        private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "task-trace").apply { isDaemon = true } }
        private val instances = mutableMapOf<File, TaskTrace>()
        @Synchronized fun open(dir: File): TaskTrace = instances.getOrPut(dir) { TaskTrace(dir) }
    }
}
