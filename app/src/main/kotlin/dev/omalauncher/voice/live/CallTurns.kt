package dev.omalauncher.voice.live

internal class CallTurns(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private val statusTasks = mutableSetOf<String>()
    private val settledInputs = mutableSetOf<String>()
    private val responses = mutableSetOf<String>()
    private var input: String? = null
    private var candidateUntil = 0L
    var candidate: String? = null
        private set
    private var commitUntil = 0L
    private var quietUntil = 0L
    private var userTurn = false
    private var response: String? = null
    private var requested = false
    private var waiting = false
    private var ownerWaiting = false
    private var interrupted = false
    private var silentResponse = false
    var speaking = false
        private set
    var announcing = false
        private set
    private var openingAt: Long? = null
    private var openingClosed = false
    var greeting = false
        private set

    fun readyToGreet() {
        if (openingAt == null && !openingClosed) openingAt = now() + 450
    }

    fun skipGreeting() {
        openingClosed = true
        openingAt = null
    }

    fun cancelGreeting(): Boolean {
        skipGreeting()
        return greeting && interruptResponse()
    }

    val responding get() = response != null || requested
    val canInterrupt get() = responding && !interrupted

    fun listen(id: String): Boolean {
        skipGreeting()
        if (candidate == id || input == id && (speaking || id.isNotEmpty()) || id in settledInputs) return false
        dismissCandidate()
        candidate = id
        candidateUntil = now() + 2000L
        return true
    }

    fun dismissCandidate() {
        candidate?.takeIf { it.isNotEmpty() }?.let(settledInputs::add)
        candidate = null
    }

    fun probe(voiced: Boolean): Boolean {
        val id = candidate ?: return false
        if (now() >= candidateUntil) {
            dismissCandidate()
            return false
        }
        if (!voiced) return false
        candidate = null
        return speech(true, id)
    }

    fun speech(value: Boolean, id: String = ""): Boolean {
        if (id.isNotEmpty() && id in settledInputs) return false
        if (value) {
            if (speaking && input == id) return false
            input?.takeIf { it.isNotEmpty() && it != id }?.let(settledInputs::add)
            input = id
            commitUntil = 0
        } else {
            if (!speaking || id != input) return false
            commitUntil = now() + 2000
        }
        speaking = value
        return true
    }

    fun clearInput() {
        dismissCandidate()
        input?.takeIf { it.isNotEmpty() }?.let(settledInputs::add)
        input = null
        speaking = false
        commitUntil = 0
    }

    fun committed(id: String = "", defer: Boolean = false): Boolean {
        if (candidate == id) dismissCandidate()
        if (input != id || !speaking && now() >= commitUntil) return false
        clearInput()
        if (!defer) ownerTurn()
        return true
    }

    fun ownerTurn() {
        userTurn = true
        ownerWaiting = true
        statusTasks.clear()
        request()
    }

    fun firstStatus(task: String): Boolean = userTurn && statusTasks.add(task)

    fun background() {
        userTurn = false
    }

    fun deferNotices() {
        quietUntil = now() + 320
    }

    fun silent() {
        silentResponse = true
        userTurn = ownerWaiting
        waiting = ownerWaiting
    }

    fun request() {
        waiting = true
    }

    fun created(id: String): Boolean {
        if (!requested || id.isEmpty() || !responses.add(id)) return false
        response = id
        requested = false
        return true
    }

    fun accepts(id: String) = acceptsAudio(id, started = false)

    fun acceptsAudio(id: String, started: Boolean) = !interrupted && response == id && (started || !silentResponse)

    fun interruptResponse(): Boolean {
        if (!canInterrupt) return false
        interrupted = true
        return response != null
    }

    fun stopOutput(id: String): Boolean = response == id && interruptResponse()

    fun done(id: String): Boolean {
        if (id != response) return false
        response = null
        interrupted = false
        silentResponse = false
        deferNotices()
        return true
    }

    fun takeResponse(playing: Boolean, notice: Boolean = false): Boolean {
        if (candidate != null || speaking || responding || playing || waiting || notice) skipGreeting()
        if (candidate != null || speaking || responding || playing) return false
        if (!waiting && !notice) {
            val due = openingAt ?: return false
            if (now() < due) return false
            skipGreeting()
            if (now() - due > 500) return false
        }
        if (now() < commitUntil || !waiting && now() < quietUntil) return false
        greeting = !waiting && !notice
        announcing = !waiting
        if (announcing) background()
        requested = true
        waiting = false
        ownerWaiting = false
        return true
    }
}
