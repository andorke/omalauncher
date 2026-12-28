package dev.omalauncher.assistant

import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.upgrade.strings
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.VoiceSession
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
    fun readEntries(reference: String): List<VoiceSession.Entry>?
}

fun interface SelectedFileProvider {
    fun readFile(reference: String, maxBytes: Int): Result<String>
}

class AgentHubChatProvider(
    private val hubProvider: () -> AgentHub?,
    private val voiceStorageDir: File?,
) : ChatTranscriptProvider {
    override fun readEntries(reference: String): List<VoiceSession.Entry>? {
        val bin = reference.substringBefore(':').trim()
        if (bin.isEmpty()) return null
        val hub = hubProvider()
        val liveTab = hub?.tabs?.firstOrNull { it.bin == bin }
        if (liveTab != null && liveTab.transcript.isNotEmpty()) {
            return liveTab.transcript.filter { it.call == null }
        }
        val file = voiceStorageDir?.let { File(it, "transcript-$bin.json") } ?: return liveTab?.transcript?.toList()
        if (!file.isFile) return liveTab?.transcript?.toList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                if (obj.has("call")) return@mapNotNull null
                VoiceSession.Entry(obj.optString("who"), obj.optString("text"))
            }
        }.getOrNull()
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
                String(buffer, 0, total.coerceAtMost(maxBytes), Charsets.UTF_8)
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
    ): SourceReadOutcome {
        if (!source.enabled || source.availability == TaskSourceAvailability.REVOKED) {
            return SourceReadOutcome.NotPermitted(source.sourceId)
        }
        return when (source.type) {
            TaskSourceType.CHAT_SESSION -> readChatSource(source, nowMs)
            TaskSourceType.FILE -> readFileSource(source, nowMs, maxBytes)
        }
    }

    private fun readChatSource(
        source: TaskSource,
        nowMs: Long,
    ): SourceReadOutcome {
        val entries = chatProvider.readEntries(source.reference)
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
        val existingIndex = indexStore.get(source.sourceId)
        val seen = existingIndex?.seenFingerprints.orEmpty()
        val occurrenceCounts = HashMap<String, Int>()
        val allFingerprints = LinkedHashSet<String>(seen)
        val newRecords = ArrayList<SourceRecord>()
        entries.forEachIndexed { idx, entry ->
            val who = entry.who.trim()
            val text = entry.text.trim()
            if (text.isEmpty() || (who != "you" && who != "agent")) return@forEachIndexed
            val baseKey = "$who|$text"
            val occ = (occurrenceCounts[baseKey] ?: 0) + 1
            occurrenceCounts[baseKey] = occ
            val fp = AssistantHashing.sha256Hex("${source.sourceId}|$baseKey|$occ").take(24)
            if (fp !in seen) {
                newRecords +=
                    SourceRecord(
                        sourceId = source.sourceId,
                        entryId = "entry-$fp",
                        role = who,
                        text = text,
                        observedAtMs = nowMs,
                        fingerprint = fp,
                    )
            }
            allFingerprints += fp
        }
        val combinedFp = AssistantHashing.sha256Hex(allFingerprints.sorted().joinToString("|")).take(24)
        indexStore.record(
            SourceIndexEntry(
                sourceId = source.sourceId,
                seenFingerprints = allFingerprints,
                lastFileFingerprint = combinedFp,
                incompleteCoverage = incompleteCoverage || (existingIndex?.incompleteCoverage == true),
                lastIndexedAtMs = nowMs,
            ),
        )
        val updatedSource =
            source.copy(
                availability = TaskSourceAvailability.AVAILABLE,
                incompleteCoverage = incompleteCoverage || source.incompleteCoverage,
                contentFingerprint = combinedFp,
                lastCheckedAtMs = nowMs,
                unavailableReason = null,
            )
        return SourceReadOutcome.Available(
            source = updatedSource,
            newRecords = newRecords,
            incompleteCoverage = updatedSource.incompleteCoverage,
            contentFingerprint = combinedFp,
        )
    }

    private fun readFileSource(
        source: TaskSource,
        nowMs: Long,
        maxBytes: Int,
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
        val fp = AssistantHashing.sha256Hex(text).take(24)
        val existing = indexStore.get(source.sourceId)
        val newRecords =
            if (existing?.lastFileFingerprint == fp) {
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
        indexStore.record(
            SourceIndexEntry(
                sourceId = source.sourceId,
                seenFingerprints = (existing?.seenFingerprints.orEmpty()) + fp,
                lastFileFingerprint = fp,
                incompleteCoverage = false,
                lastIndexedAtMs = nowMs,
            ),
        )
        val updatedSource =
            source.copy(
                availability = TaskSourceAvailability.AVAILABLE,
                contentFingerprint = fp,
                lastCheckedAtMs = nowMs,
                unavailableReason = null,
            )
        return SourceReadOutcome.Available(
            source = updatedSource,
            newRecords = newRecords,
            incompleteCoverage = false,
            contentFingerprint = fp,
        )
    }

    companion object {
        const val LEGACY_TRANSCRIPT_CAP = 200
    }
}
