package dev.omalauncher.voice

import dev.omalauncher.assistant.AssistantHashing
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.live.readEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

data class AgentSessionDescriptor(
    val bin: String,
    val sessionId: String?,
    val conversationId: String?,
    val reference: String,
    val sourceId: String,
    val label: String,
    val archived: Boolean,
    val active: Boolean,
    val pendingQueueCount: Int = 0,
    val activeTurn: Boolean = false,
    val incompleteCoverage: Boolean = false,
    internal val previousSlot: Boolean = false,
) {
    override fun toString() = "AgentSessionDescriptor(bin=$bin, archived=$archived, active=$active)"
}

data class AgentSessionSnapshot(
    val descriptor: AgentSessionDescriptor,
    val entries: List<VoiceSession.Entry>,
) {
    override fun toString() = "AgentSessionSnapshot(size=${entries.size})"
}

class AgentSessionReader(
    private val hubProvider: () -> AgentHub?,
    private val voiceStorageDir: File?,
    private val includeSummaries: Boolean = false,
) {
    fun listSessions(binFilter: String? = null): List<AgentSessionDescriptor> {
        val bins = LinkedHashSet<String>()
        if (binFilter != null) {
            if (!isSafeSegment(binFilter)) return emptyList()
            bins += binFilter
        } else {
            hubProvider()?.tabs?.forEach { tab ->
                if (isSafeSegment(tab.bin)) bins += tab.bin
            }
            discoverDiskBins().forEach { bins += it }
        }
        return bins.flatMap { bin -> collectAllForBin(bin).map { it.descriptor } }
    }

    fun conversation(reference: String): String? {
        val parsed = parseReference(reference) ?: return null
        val (bin, selector) = parsed
        if (selector == "*" || selector == "all") return null
        if (selector.isEmpty()) {
            val hub = hubProvider()
            val liveTab = selectPrimaryLiveTab(hub, bin)
            if (liveTab != null && (liveTab.sessionId != null || liveTab.transcript.isNotEmpty())) {
                return liveTab.followKey
            }
            val dir = voiceStorageDir ?: return null
            val session = readSafeJsonObject(dir, File(dir, "session-$bin.json")) ?: return null
            return extractFollowKey(bin, session, fallbackSlot = null)
        }
        val matched = readMatching(reference)?.singleOrNull()
        if (matched != null) return matched.descriptor.conversationId
        val dir = voiceStorageDir ?: return null
        val currentSession = readSafeJsonObject(dir, File(dir, "session-$bin.json"))
        if (currentSession != null) {
            val sid = currentSession.optString("id").takeIf { it.isNotBlank() }
            val fkey = extractFollowKey(bin, currentSession, fallbackSlot = null)
            if (selector == sid || selector == fkey) return fkey
        }
        val prevSession = readSafeJsonObject(dir, File(dir, "previous-session-$bin.json"))
        if (prevSession != null) {
            val sid = prevSession.optString("id").takeIf { it.isNotBlank() }
            val fkey = extractFollowKey(bin, prevSession, fallbackSlot = "previous")
            if (selector == "previous" || selector == sid || selector == fkey) return fkey
        }
        return null
    }

    fun readMatching(reference: String): List<AgentSessionSnapshot>? {
        val parsed = parseReference(reference) ?: return null
        val (bin, selector) = parsed
        val all = collectAllForBin(bin)
        if (selector.isEmpty()) {
            val activeOnly = all.filterNot { it.descriptor.archived }
            val primary = activeOnly.firstOrNull { it.descriptor.active } ?: activeOnly.firstOrNull()
            return primary?.let { listOf(it) }
        }
        if (selector == "*" || selector == "all") {
            return all.takeIf { it.isNotEmpty() }
        }
        val matched =
            all.firstOrNull { snap ->
                val d = snap.descriptor
                selector == d.sessionId ||
                    selector == d.conversationId ||
                    (selector == "previous" && d.previousSlot)
            }
        return matched?.let { listOf(it) }
    }

    fun hasUnselectedSessions(reference: String): Int {
        val parsed = parseReference(reference) ?: return 0
        val (bin, selector) = parsed
        if (selector == "*" || selector == "all") return 0
        val all = collectAllForBin(bin)
        val matched = readMatching(reference).orEmpty()
        return (all.size - matched.size).coerceAtLeast(0)
    }

    fun collectAllForBin(bin: String): List<AgentSessionSnapshot> {
        if (!isSafeSegment(bin)) return emptyList()
        val results = ArrayList<AgentSessionSnapshot>()
        val seenSessions = HashSet<String>()
        val seenConversations = HashSet<String>()

        fun registerSeen(sessionId: String?, conversationId: String?) {
            if (!sessionId.isNullOrBlank()) seenSessions += sessionId
            if (!conversationId.isNullOrBlank()) seenConversations += conversationId
        }

        fun alreadySeen(sessionId: String?, conversationId: String?): Boolean =
            (!sessionId.isNullOrBlank() && sessionId in seenSessions) ||
                (!conversationId.isNullOrBlank() && conversationId in seenConversations)

        val hub = hubProvider()
        val liveTabs = hub?.tabs?.filter { it.bin == bin }.orEmpty()
        val activeTab = hub?.activeTab
        val orderedTabs =
            if (activeTab != null && activeTab.bin == bin) {
                listOf(activeTab) + liveTabs.filterNot { it === activeTab }
            } else {
                liveTabs
            }
        var hasLiveTabData = false
        for (tab in orderedTabs) {
            if (tab.sessionId == null && tab.transcript.isEmpty()) continue
            hasLiveTabData = true
            val rawList = tab.transcript.toList()
            val sanitized = rawList.mapNotNull { it.sanitizeSummary() }
            val convId = tab.followKey
            val sid = tab.sessionId
            val key = sid ?: convId
            val pendingQueue =
                tab.queue.count {
                    it.delivery == QueueState.Queued ||
                        it.delivery == QueueState.Waiting ||
                        it.delivery == QueueState.Sending
                }
            val desc =
                AgentSessionDescriptor(
                    bin = bin,
                    sessionId = sid,
                    conversationId = convId,
                    reference = "$bin:$key",
                    sourceId = "chat:$bin:$key",
                    label = tab.sessionTitle?.takeIf { it.isNotBlank() } ?: tab.label,
                    archived = false,
                    active = tab === activeTab || results.isEmpty(),
                    pendingQueueCount = pendingQueue,
                    activeTurn = tab.busy,
                    incompleteCoverage = tab.transcriptIntegrityMismatch || rawList.size >= LEGACY_TRANSCRIPT_CAP,
                    previousSlot = false,
                )
            results += AgentSessionSnapshot(desc, sanitized)
            registerSeen(sid, convId)
        }

        val dir = voiceStorageDir ?: return results

        val diskTranscript = File(dir, "transcript-$bin.json")
        val diskSession = readSafeJsonObject(dir, File(dir, "session-$bin.json"))
        val hasDiskSessionHash = diskSession?.optString("transcriptSha256")?.isNotBlank() == true
        if (isSafeRegularFile(dir, diskTranscript) || hasDiskSessionHash) {
            val diskSid = diskSession?.optString("id")?.takeIf { it.isNotBlank() }
            val diskConvId = diskSession?.let { extractFollowKey(bin, it, fallbackSlot = null) }
            val duplicateOfLive =
                alreadySeen(diskSid, diskConvId) ||
                    (diskSid == null && diskConvId == null && hasLiveTabData)
            if (!duplicateOfLive) {
                val parsedEntries = readTranscriptFile(dir, diskTranscript, diskSession)
                if (parsedEntries != null) {
                    val queueCount = readQueueCount(dir, File(dir, "queue-$bin.json"))
                    val key = diskSid ?: diskConvId
                    val desc =
                        AgentSessionDescriptor(
                            bin = bin,
                            sessionId = diskSid,
                            conversationId = diskConvId,
                            reference = if (key != null) "$bin:$key" else bin,
                            sourceId = if (key != null) "chat:$bin:$key" else "chat:$bin",
                            label = diskSession?.optString("title")?.takeIf { it.isNotBlank() } ?: bin,
                            archived = false,
                            active = results.isEmpty(),
                            pendingQueueCount = queueCount,
                            activeTurn = diskSession?.optBoolean("busy", false) == true,
                            incompleteCoverage = parsedEntries.checksumMismatch || parsedEntries.rawCount >= LEGACY_TRANSCRIPT_CAP,
                            previousSlot = false,
                        )
                    results += AgentSessionSnapshot(desc, parsedEntries.entries)
                    registerSeen(diskSid, diskConvId)
                }
            }
        }

        val prevTranscript = File(dir, "previous-transcript-$bin.json")
        val prevSession = readSafeJsonObject(dir, File(dir, "previous-session-$bin.json"))
        val hasPrevSessionHash = prevSession?.optString("transcriptSha256")?.isNotBlank() == true
        if (isSafeRegularFile(dir, prevTranscript) || hasPrevSessionHash) {
            val prevSid = prevSession?.optString("id")?.takeIf { it.isNotBlank() }
            val prevConvId = extractFollowKey(bin, prevSession, fallbackSlot = "previous")
            if (!alreadySeen(prevSid, prevConvId)) {
                val parsedEntries = readTranscriptFile(dir, prevTranscript, prevSession)
                if (parsedEntries != null) {
                    val key = prevSid ?: "previous"
                    val desc =
                        AgentSessionDescriptor(
                            bin = bin,
                            sessionId = prevSid,
                            conversationId = prevConvId,
                            reference = "$bin:$key",
                            sourceId = "chat:$bin:$key",
                            label = prevSession?.optString("title")?.takeIf { it.isNotBlank() } ?: "$bin (previous)",
                            archived = true,
                            active = false,
                            pendingQueueCount = 0,
                            activeTurn = false,
                            incompleteCoverage = parsedEntries.checksumMismatch || parsedEntries.rawCount >= LEGACY_TRANSCRIPT_CAP,
                            previousSlot = true,
                        )
                    results += AgentSessionSnapshot(desc, parsedEntries.entries)
                    registerSeen(prevSid, prevConvId)
                }
            }
        }

        val archivePrefix = "archive-transcript-$bin-"
        val archiveFiles =
            dir.listFiles { f ->
                f.name.startsWith(archivePrefix) && f.name.endsWith(".json")
            }?.sortedBy { it.name }?.take(MAX_ARCHIVES_PER_BIN).orEmpty()
        for (archiveFile in archiveFiles) {
            val slot = archiveFile.name.removePrefix(archivePrefix).removeSuffix(".json")
            if (!isSafeSegment(slot) || !isSafeRegularFile(dir, archiveFile)) continue
            val metaFile = File(dir, "archive-session-$bin-$slot.json")
            val meta = readSafeJsonObject(dir, metaFile)
            val sid = meta?.optString("id")?.takeIf { it.isNotBlank() } ?: slot
            val convId = extractFollowKey(bin, meta, fallbackSlot = "archive:$slot")
            if (alreadySeen(sid, convId)) continue
            val parsedEntries = readTranscriptFile(dir, archiveFile, meta) ?: continue
            val desc =
                AgentSessionDescriptor(
                    bin = bin,
                    sessionId = sid,
                    conversationId = convId,
                    reference = "$bin:$sid",
                    sourceId = "chat:$bin:$sid",
                    label = meta?.optString("title")?.takeIf { it.isNotBlank() } ?: "$bin ($slot)",
                    archived = true,
                    active = false,
                    pendingQueueCount = 0,
                    activeTurn = false,
                    incompleteCoverage = parsedEntries.checksumMismatch || parsedEntries.rawCount >= LEGACY_TRANSCRIPT_CAP,
                    previousSlot = false,
                )
            results += AgentSessionSnapshot(desc, parsedEntries.entries)
            registerSeen(sid, convId)
        }

        return results
    }

    private fun discoverDiskBins(): Set<String> {
        val dir = voiceStorageDir ?: return emptySet()
        if (!dir.isDirectory) return emptySet()
        val found = LinkedHashSet<String>()
        val files = dir.listFiles().orEmpty().sortedBy { it.name }
        for (file in files) {
            val name = file.name
            if (!name.endsWith(".json")) continue
            val candidate =
                when {
                    name.startsWith("transcript-") -> name.removePrefix("transcript-").removeSuffix(".json")
                    name.startsWith("session-") -> name.removePrefix("session-").removeSuffix(".json")
                    name.startsWith("previous-transcript-") -> name.removePrefix("previous-transcript-").removeSuffix(".json")
                    name.startsWith("previous-session-") -> name.removePrefix("previous-session-").removeSuffix(".json")
                    else -> null
                }
            if (candidate != null && isSafeSegment(candidate)) found += candidate
        }
        return found
    }

    private fun selectPrimaryLiveTab(hub: AgentHub?, bin: String): AgentTab? {
        if (hub == null) return null
        val active = hub.activeTab
        if (active != null && active.bin == bin && (active.sessionId != null || active.transcript.isNotEmpty())) {
            return active
        }
        return hub.tabs.firstOrNull { it.bin == bin && (it.sessionId != null || it.transcript.isNotEmpty()) }
            ?: hub.tabs.firstOrNull { it.bin == bin }
    }

    private fun extractFollowKey(bin: String, session: JSONObject?, fallbackSlot: String?): String? {
        val explicit = session?.optString("followKey")?.takeIf { it.isNotBlank() }
        if (explicit != null) return explicit
        val sid = session?.optString("id")?.takeIf { it.isNotBlank() }
        if (sid != null) return AssistantHashing.sha256Hex("$bin|$sid").take(32)
        return fallbackSlot?.let { AssistantHashing.sha256Hex("$bin|$it").take(32) }
    }

    private data class ParsedTranscript(
        val entries: List<VoiceSession.Entry>,
        val rawCount: Int,
        val checksumMismatch: Boolean = false,
    )

    private fun readTranscriptFile(dir: File, file: File, session: JSONObject?): ParsedTranscript? {
        val raw = if (isSafeRegularFile(dir, file)) runCatching { file.readText() }.getOrNull() else null
        val pairStatus = AgentHub.verifyTranscriptPair(session, raw)
        if (pairStatus == TranscriptPairStatus.Mismatch) {
            return ParsedTranscript(emptyList(), 0, checksumMismatch = true)
        }
        if (raw == null) return null
        return runCatching {
            val arr = JSONArray(raw)
            val entries =
                (0 until arr.length()).mapNotNull { i ->
                    val row = arr.optJSONObject(i) ?: return@mapNotNull null
                    if (row.has("call") && CallStamp.decode(row.optString("call"))?.pending != false) {
                        return@mapNotNull null
                    }
                    readEntry(row).sanitizeSummary()
                }
            ParsedTranscript(entries, arr.length(), checksumMismatch = false)
        }.getOrNull()
    }

    private fun readQueueCount(dir: File, file: File): Int {
        if (!isSafeRegularFile(dir, file)) return 0
        return runCatching {
            decodeQueue(file.readText()).count {
                it.delivery == QueueState.Queued ||
                    it.delivery == QueueState.Waiting ||
                    it.delivery == QueueState.Sending
            }
        }.getOrDefault(0)
    }

    private fun readSafeJsonObject(dir: File, file: File): JSONObject? {
        if (!isSafeRegularFile(dir, file)) return null
        return runCatching { JSONObject(file.readText()) }.getOrNull()
    }

    private fun isSafeRegularFile(dir: File, file: File): Boolean =
        runCatching {
            if (!file.exists() || !file.isFile || Files.isSymbolicLink(file.toPath())) return false
            val baseCanonical = dir.canonicalFile.toPath()
            val fileCanonical = file.canonicalFile.toPath()
            fileCanonical.startsWith(baseCanonical)
        }.getOrDefault(false)

    private fun VoiceSession.Entry.sanitizeSummary(): VoiceSession.Entry? {
        val stamp = call ?: return this
        val body = text.substringAfter('\n').trim()
        if (!includeSummaries || stamp.pending || body.isEmpty()) return null
        if (stamp.interrupted.isNotEmpty() && stamp.interrupted.trim() == body) return null
        return copy(call = stamp.copy(journal = emptyList()))
    }

    private fun parseReference(reference: String): Pair<String, String>? {
        if (reference.isBlank()) return null
        val colon = reference.indexOf(':')
        if (colon < 0) {
            return if (isSafeSegment(reference)) reference to "" else null
        }
        val bin = reference.substring(0, colon)
        val selector = reference.substring(colon + 1)
        if (!isSafeSegment(bin)) return null
        if (selector.isEmpty()) return null
        if (selector != "*" && selector != "all" && selector != "previous" && !isSafeSegment(selector)) return null
        return bin to selector
    }

    private fun isSafeSegment(value: String): Boolean =
        SAFE_SEGMENT.matches(value) && ".." !in value

    companion object {
        const val LEGACY_TRANSCRIPT_CAP = 200
        private const val MAX_ARCHIVES_PER_BIN = 32
        private val SAFE_SEGMENT = Regex("[a-zA-Z0-9._-]{1,80}")
    }
}
