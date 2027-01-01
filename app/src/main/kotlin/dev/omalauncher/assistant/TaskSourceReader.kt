package dev.omalauncher.assistant

import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.upgrade.strings
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.live.readEntry
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

data class SourceIndexEntry(
    val sourceId: String,
    val seenFingerprints: Set<String> = emptySet(),
    val lastFileFingerprint: String? = null,
    val incompleteCoverage: Boolean = false,
    val lastIndexedAtMs: Long = 0L,
)

data class SourceRecord(
    val sourceId: String,
    val entryId: String,
    val role: String,
    val text: String,
    val observedAtMs: Long,
    val fingerprint: String,
)

sealed class SourceReadOutcome {
    data class Available(
        val source: TaskSource,
        val newRecords: List<SourceRecord>,
        val incompleteCoverage: Boolean,
        val contentFingerprint: String,
        val cursor: SourceIndexEntry,
    ) : SourceReadOutcome()

    data class Unavailable(
        val source: TaskSource,
        val reason: String,
    ) : SourceReadOutcome()

    data class NotPermitted(
        val sourceId: String,
    ) : SourceReadOutcome()
}

class SourceIndexStore(
    private val baseDir: File,
) {
    val indexFile: File = File(baseDir, INDEX_FILE_NAME)

    private val lock = Any()
    private var entries: MutableMap<String, SourceIndexEntry>? = null
    private var futureVersionDetected: Int? = null

    val isReadOnlyFutureVersion: Boolean
        get() = synchronized(lock) { ensureLoaded(); futureVersionDetected != null }

    fun get(sourceId: String): SourceIndexEntry? = synchronized(lock) { ensureLoaded()[sourceId] }

    fun snapshot(): Map<String, SourceIndexEntry> = synchronized(lock) { ensureLoaded().toMap() }

    fun record(entry: SourceIndexEntry): Boolean =
        synchronized(lock) {
            val map = ensureLoaded()
            if (futureVersionDetected != null) return false
            map[entry.sourceId] = entry
            persistLocked(map)
            true
        }

    fun remove(sourceId: String): Boolean =
        synchronized(lock) {
            val map = ensureLoaded()
            if (futureVersionDetected != null) return false
            if (map.remove(sourceId) != null) {
                persistLocked(map)
                true
            } else {
                false
            }
        }

    private fun ensureLoaded(): MutableMap<String, SourceIndexEntry> {
        entries?.let { return it }
        val loaded = readFromDisk()
        entries = loaded
        return loaded
    }

    private fun readFromDisk(): MutableMap<String, SourceIndexEntry> {
        if (!indexFile.isFile) {
            futureVersionDetected = null
            return LinkedHashMap()
        }
        val text = runCatching { indexFile.readText() }.getOrNull() ?: return LinkedHashMap()
        if (text.isBlank()) return LinkedHashMap()
        val rawVersion =
            runCatching {
                val root = JSONTokener(text).nextValue()
                if (root is JSONObject && root.has("v") && root.has("data")) root.getInt("v") else 0
            }.getOrNull()
        futureVersionDetected = if (rawVersion != null && rawVersion > CURRENT_VERSION) rawVersion else null
        val data = Versioned.read(text, CURRENT_VERSION) { from, d -> if (from == 0) d else error("no migration from v$from") } as? JSONObject
            ?: return LinkedHashMap()
        val list =
            data.optJSONArray("entries")?.mapObjects { o ->
                val id = o.optString("sourceId").takeIf { it.isNotBlank() } ?: return@mapObjects null
                val fps = runCatching { o.optJSONArray("seenFingerprints")?.strings()?.toSet() }.getOrNull().orEmpty()
                SourceIndexEntry(
                    sourceId = id,
                    seenFingerprints = fps,
                    lastFileFingerprint = if (o.has("lastFileFingerprint") && !o.isNull("lastFileFingerprint")) o.optString("lastFileFingerprint") else null,
                    incompleteCoverage = o.optBoolean("incompleteCoverage", false),
                    lastIndexedAtMs = o.optLong("lastIndexedAtMs", 0L),
                )
            }.orEmpty()
        return list.associateByTo(LinkedHashMap()) { it.sourceId }
    }

    private fun persistLocked(map: Map<String, SourceIndexEntry>) {
        if (!baseDir.exists()) baseDir.mkdirs()
        val arr =
            JSONArray().apply {
                map.values.sortedBy { it.sourceId }.forEach { e ->
                    put(
                        JSONObject()
                            .put("sourceId", e.sourceId)
                            .put("seenFingerprints", JSONArray(e.seenFingerprints.sorted()))
                            .put("lastFileFingerprint", e.lastFileFingerprint)
                            .put("incompleteCoverage", e.incompleteCoverage)
                            .put("lastIndexedAtMs", e.lastIndexedAtMs),
                    )
                }
            }
        Versioned.writeFile(indexFile, CURRENT_VERSION, JSONObject().put("entries", arr))
    }

    companion object {
        const val CURRENT_VERSION = 1
        const val INDEX_FILE_NAME = "source-index.json"
    }
}

fun interface ChatTranscriptProvider {
    fun conversation(reference: String): String? = null
    fun readEntries(reference: String): List<VoiceSession.Entry>?
}

fun interface SelectedFileProvider {
    fun readFile(reference: String, maxBytes: Int): Result<String>
}

class AgentHubChatProvider(
    private val hubProvider: () -> AgentHub?,
    private val voiceStorageDir: File?,
    private val includeSummaries: Boolean = false,
) : ChatTranscriptProvider {
    override fun conversation(reference: String): String? {
        val bin = reference.substringBefore(':')
        if (!bin.matches(Regex("[a-zA-Z0-9._-]{1,80}"))) return null
        val tab = hubProvider()?.tabs?.firstOrNull { it.bin == bin }
        if (tab != null && (tab.sessionId != null || tab.transcript.isNotEmpty())) return tab.followKey
        val dir = voiceStorageDir ?: return null
        val session = runCatching { JSONObject(File(dir, "session-$bin.json").readText()) }.getOrNull() ?: return null
        return session.optString("followKey").takeIf { it.isNotBlank() }
            ?: session.optString("id").takeIf { it.isNotEmpty() }?.let { AssistantHashing.sha256Hex("$bin|$it").take(32) }
    }

    override fun readEntries(reference: String): List<VoiceSession.Entry>? {
        val bin = reference.substringBefore(':')
        if (!bin.matches(Regex("[a-zA-Z0-9._-]{1,80}"))) return null
        val selected = reference.substringAfter(':', "")
        val tab = hubProvider()?.tabs?.firstOrNull { it.bin == bin }
        if (tab != null && (tab.sessionId != null || tab.transcript.isNotEmpty())) {
            if (selected.isNotEmpty() && selected != tab.sessionId && selected != tab.followKey) return null
            return tab.transcript.toList().mapNotNull { it.summaryOnly() }
        }
        val dir = voiceStorageDir ?: return null
        if (selected.isNotEmpty() && selected != conversation(reference)) {
            val session = runCatching { JSONObject(File(dir, "session-$bin.json").readText()) }.getOrNull()
            if (selected != session?.optString("id")) return null
        }
        return runCatching {
            val arr = JSONArray(File(dir, "transcript-$bin.json").readText())
            (0 until arr.length()).mapNotNull { i ->
                val row = arr.optJSONObject(i) ?: return@mapNotNull null
                if (row.has("call") && CallStamp.decode(row.optString("call"))?.pending != false) return@mapNotNull null
                readEntry(row).summaryOnly()
            }
        }.getOrNull()
    }

    private fun VoiceSession.Entry.summaryOnly(): VoiceSession.Entry? {
        val stamp = call ?: return this
        if (!includeSummaries || stamp.pending || stamp.interrupted == text.substringAfter('\n')) return null
        return copy(call = stamp.copy(journal = emptyList()))
    }
}

class PhoneFolderFileProvider(
    private val foldersProvider: () -> PhoneFolders?,
    private val openUriStream: (android.net.Uri) -> java.io.InputStream?,
) : SelectedFileProvider {
    override fun readFile(
        reference: String,
        maxBytes: Int,
    ): Result<String> =
        runCatching {
            val folders = foldersProvider() ?: error("folders_unavailable")
            val doc = folders.find(reference) ?: error("file_not_found")
            if (doc.isDir) error("path_is_directory")
            val stream = openUriStream(doc.uri) ?: error("stream_unavailable")
            stream.use { input ->
                val buffer = ByteArray(maxBytes + 1)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                require(total <= maxBytes) { "file_too_large" }
                String(buffer, 0, total, Charsets.UTF_8)
            }
        }
}

class TaskSourceReader(
    private val indexStore: SourceIndexStore,
    private val chatProvider: ChatTranscriptProvider,
    private val fileProvider: SelectedFileProvider,
) {
    fun read(
        source: TaskSource,
        nowMs: Long,
        maxBytes: Int = RunBudget.DEFAULT_MAX_CONTEXT_BYTES,
        commit: Boolean = true,
        cursor: SourceIndexEntry? = null,
    ): SourceReadOutcome {
        if (!source.enabled || source.availability == TaskSourceAvailability.REVOKED) {
            return SourceReadOutcome.NotPermitted(source.sourceId)
        }
        val previous = cursor ?: indexStore.get(source.sourceId)
        val result = when (source.type) {
            TaskSourceType.CHAT_SESSION -> readChatSource(source, nowMs, previous)
            TaskSourceType.FILE -> readFileSource(source, nowMs, maxBytes, previous)
        }
        if (commit && result is SourceReadOutcome.Available) indexStore.record(result.cursor)
        return result
    }

    private fun readChatSource(
        source: TaskSource,
        nowMs: Long,
        existingIndex: SourceIndexEntry?,
    ): SourceReadOutcome {
        val conversation = chatProvider.conversation(source.reference)
        val entries = chatProvider.readEntries(source.reference)?.takeIf { chatProvider.conversation(source.reference) == conversation }
            ?: return SourceReadOutcome.Unavailable(
                source =
                    source.copy(
                        availability = TaskSourceAvailability.UNAVAILABLE,
                        unavailableReason = "chat_transcript_unavailable",
                        lastCheckedAtMs = nowMs,
                    ),
                reason = "chat_transcript_unavailable",
            )
        val incompleteCoverage = entries.size >= LEGACY_TRANSCRIPT_CAP
        val seen = existingIndex?.seenFingerprints.orEmpty()
        val occurrenceCounts = HashMap<String, Int>()
        val allFingerprints = LinkedHashSet<String>(seen)
        val newRecords = ArrayList<SourceRecord>()
        entries.forEachIndexed { _, entry ->
            val call = entry.call
            if (call?.pending == true) return@forEachIndexed
            val who = if (call != null) "call_summary" else entry.who.trim()
            val text = if (call != null) entry.text.substringAfter('\n').trim() else entry.text.trim()
            if (text.isEmpty() || (call == null && who != "you" && who != "agent")) return@forEachIndexed
            val stable = call?.id ?: entry.promptId
            val prefix = conversation?.let { "$it|" }.orEmpty() + stable?.let { "$it|" }.orEmpty()
            val baseKey = "$prefix$who|$text"
            val occ = (occurrenceCounts[baseKey] ?: 0) + 1
            occurrenceCounts[baseKey] = occ
            val fp = AssistantHashing.sha256Hex("${source.sourceId}|$baseKey|$occ").take(24)
            if (fp !in seen) {
                newRecords +=
                    SourceRecord(
                        sourceId = source.sourceId,
                        entryId = (conversation?.let { "$it/" } ?: "") + (call?.let { "call-${it.id}" } ?: "entry-$fp"),
                        role = who,
                        text = text,
                        observedAtMs = nowMs,
                        fingerprint = fp,
                    )
            }
            allFingerprints += fp
        }
        val combinedFp = AssistantHashing.sha256Hex(allFingerprints.sorted().joinToString("|")).take(24)
        val next = SourceIndexEntry(
                sourceId = source.sourceId,
                seenFingerprints = allFingerprints,
                lastFileFingerprint = combinedFp,
                incompleteCoverage = incompleteCoverage,
                lastIndexedAtMs = nowMs,
            )
        val updatedSource =
            source.copy(
                availability = TaskSourceAvailability.AVAILABLE,
                incompleteCoverage = incompleteCoverage,
                contentFingerprint = combinedFp,
                lastCheckedAtMs = nowMs,
                unavailableReason = null,
            )
        return SourceReadOutcome.Available(
            source = updatedSource,
            newRecords = newRecords,
            incompleteCoverage = updatedSource.incompleteCoverage,
            contentFingerprint = combinedFp,
            cursor = next,
        )
    }

    private fun readFileSource(
        source: TaskSource,
        nowMs: Long,
        maxBytes: Int,
        existing: SourceIndexEntry?,
    ): SourceReadOutcome {
        val readResult = fileProvider.readFile(source.reference, maxBytes)
        val text =
            readResult.getOrElse { err ->
                val reason = err.message ?: "file_unreadable"
                return SourceReadOutcome.Unavailable(
                    source =
                        source.copy(
                            availability = TaskSourceAvailability.UNAVAILABLE,
                            unavailableReason = reason,
                            lastCheckedAtMs = nowMs,
                        ),
                    reason = reason,
                )
            }
        val feed = source.reference.endsWith(".petr.json", ignoreCase = true)
        val page = if (feed) runCatching { EvidencePage.read(text, source.events, nowMs) }.getOrNull()
            ?: return SourceReadOutcome.Unavailable(
                source.copy(availability = TaskSourceAvailability.UNAVAILABLE, unavailableReason = "invalid_feed", lastCheckedAtMs = nowMs),
                "invalid_feed",
            ) else null
        val fp = AssistantHashing.sha256Hex(text).take(24)
        val newRecords =
            if (feed || existing?.lastFileFingerprint == fp) {
                emptyList()
            } else {
                listOf(
                    SourceRecord(
                        sourceId = source.sourceId,
                        entryId = "file-rev-$fp",
                        role = "file",
                        text = text,
                        observedAtMs = nowMs,
                        fingerprint = fp,
                    ),
                )
            }
        val next = SourceIndexEntry(
                sourceId = source.sourceId,
                seenFingerprints = (existing?.seenFingerprints.orEmpty()) + fp,
                lastFileFingerprint = fp,
                incompleteCoverage = page?.partial == true,
                lastIndexedAtMs = nowMs,
            )
        val updatedSource =
            source.copy(
                availability = TaskSourceAvailability.AVAILABLE,
                contentFingerprint = fp,
                events = page,
                incompleteCoverage = next.incompleteCoverage,
                lastCheckedAtMs = nowMs,
                unavailableReason = null,
            )
        return SourceReadOutcome.Available(
            source = updatedSource,
            newRecords = newRecords,
            incompleteCoverage = next.incompleteCoverage,
            contentFingerprint = fp,
            cursor = next,
        )
    }

    companion object {
        const val LEGACY_TRANSCRIPT_CAP = 200
    }
}
