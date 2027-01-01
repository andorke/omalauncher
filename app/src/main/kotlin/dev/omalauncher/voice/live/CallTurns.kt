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
    private var turn = 0L
    private var responseTurn = -1L
    private var response: String? = null
    private var playingResponse: String? = null
    private var playingGeneration = -1L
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
    val awaitingCreated get() = requested && response == null
    val responseId get() = response
    val canInterrupt get() = responding && !interrupted
    val hasPendingInput get() = candidate != null || speaking || now() < commitUntil
    val hasWaiting get() = waiting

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
        turn++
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
        finishPlayback()
        response = id
        requested = false
        return true
    }

    fun accepts(id: String) = acceptsAudio(id, started = false)

    fun acceptsTools(id: String) = accepts(id) && !announcing && responseTurn == turn

    fun acceptsAudio(id: String, started: Boolean) = !interrupted && response == id && (started || !silentResponse)

    fun acceptsTranscript(id: String, started: Boolean, generation: Long): Boolean {
        if (id.isEmpty()) return false
        if (acceptsAudio(id, started)) return true
        return started && playingResponse == id && playingGeneration == generation
    }

    fun finishPlayback() {
        playingResponse = null
        playingGeneration = -1L
    }

    fun interruptResponse(): Boolean {
        if (!canInterrupt) return false
        interrupted = true
        finishPlayback()
        return response != null
    }

    fun stopOutput(id: String): Boolean = response == id && interruptResponse()

    fun rejectCreate(): Boolean {
        if (!requested || response != null) return false
        requested = false
        interrupted = false
        silentResponse = false
        greeting = false
        announcing = false
        responseTurn = -1L
        finishPlayback()
        return true
    }

    fun done(
        id: String,
        waitForSilence: Boolean = true,
        keepPlayback: Boolean = false,
        generation: Long = -1L,
    ): Boolean {
        if (id != response) return false
        val wasAccepted = !interrupted && (keepPlayback || !silentResponse)
        response = null
        interrupted = false
        silentResponse = false
        greeting = false
        responseTurn = -1L
        if (keepPlayback && wasAccepted) {
            playingResponse = id
            playingGeneration = generation
        } else {
            finishPlayback()
        }
        if (waitForSilence) deferNotices()
        return true
    }

    fun waitReason(playing: Boolean, notice: Boolean): String? {
        if (!waiting && !notice) return null
        return when {
            candidate != null || speaking || now() < commitUntil -> "wait-speech"
            responding -> "wait-response"
            playing -> "wait-playback"
            !waiting && now() < quietUntil -> "wait-pause"
            else -> null
        }
    }

    fun takeResponse(playing: Boolean, notice: Boolean = false): Boolean {
        if (candidate != null || speaking || responding || playing || waiting || notice) skipGreeting()
        if (candidate != null || speaking || responding || playing) return false
        if (!waiting && !notice) {
            val due = openingAt ?: return false
            if (now() < due) return false
            skipGreeting()
            if (now() - due > 3_000) return false
        }
        if (now() < commitUntil || !waiting && now() < quietUntil) return false
        finishPlayback()
        greeting = !waiting && !notice
        announcing = !waiting
        if (announcing) background()
        responseTurn = turn
        requested = true
        waiting = false
        ownerWaiting = false
        return true
    }
}
