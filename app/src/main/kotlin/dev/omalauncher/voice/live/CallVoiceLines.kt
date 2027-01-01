package dev.omalauncher.voice.live

internal object PetrVoiceLines {
    private class Variants(private vararg val lines: String) {
        private var last = -1
        private val remaining = mutableListOf<Int>()

        @Synchronized
        fun next(): String {
            if (remaining.isEmpty()) {
                remaining.addAll(lines.indices)
                remaining.shuffle()
                if (remaining.last() == last) remaining.reverse()
            }
            last = remaining.removeAt(remaining.lastIndex)
            return lines[last]
        }
    }

    private val openings = Variants(
        "Га-га! Привет!",
        "Здорово! Га!",
        "Га! Я тут.",
        "Га-га, на связи!",
        "Привет! Га-га!",
        "Га! Слушаю.",
        "Га-га! Подлетел.",
        "О, привет! Га!",
    )
    private val starts = Variants(
        "a crisp, specific Russian action verb with the subject of the request",
        "a quick, warm first-person verb and its object",
        "a lively conversational acknowledgement and one concrete verb",
        "a relaxed conversational phrase in the first person, playful only if the caller is",
    )

    fun greeting() = "Say only this short Russian greeting: «" + openings.next() +
        "». Give the syllable «га» a playful, soft goose-like inflection. No introduction or extra words."

    fun accepted(stages: List<String>): String {
        val state = when {
            stages.all { it == "queued" } -> "Say you will take it next. It is queued, not running."
            stages.size > 1 -> "Several tasks were accepted together. Acknowledge the request once. Do not claim all are running."
            stages.singleOrNull() != "running" -> "Acknowledge the request and say what you will do next. Work has not started yet."
            else -> "Work has begun. Name the immediate action in the first person using the latest request."
        }
        return "In Russian give just one brief first-person spoken acknowledgment, three to seven words. " +
            state + " Use " + starts.next() + ". Mention what you are checking, skip generic filler. Do not announce tools, delegation, IDs, personal details, success or a result."
    }
}

internal class CallStartCue {
    private var turn = -1L
    private var due = 0L
    private val tasks = mutableSetOf<String>()

    fun accept(ownerTurn: Long, id: String, now: Long) {
        if (ownerTurn <= 0L || ownerTurn < turn) return
        if (ownerTurn != turn) {
            turn = ownerTurn
            tasks.clear()
            due = now + 650
        }
        if (due != 0L) tasks.add(id)
    }

    fun ready(ownerTurn: Long, now: Long, active: (String) -> Boolean): Boolean {
        if (due == 0L) return false
        if (ownerTurn != turn || now > due + 2_500) consume()
        if (due == 0L || now < due) return false
        tasks.removeAll { !active(it) }
        if (tasks.isEmpty()) consume()
        return due != 0L
    }

    private var spokenFor = emptySet<String>()

    fun instructions(jobs: Map<String, CallWork>): String {
        spokenFor = tasks.toSet()
        consume()
        return PetrVoiceLines.accepted(spokenFor.mapNotNull { jobs[it]?.currentStage() })
    }

    fun obsolete(jobs: Map<String, CallWork>) = spokenFor.any { id ->
        val work = jobs[id]
        work == null || work.ended || work.paused || work.waiting || work.version != 0
    }

    fun consume() {
        due = 0L
        tasks.clear()
    }
}
