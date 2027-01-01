package dev.omalauncher.assistant

import android.content.Context
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.upgrade.strings
import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentSessionDescriptor
import dev.omalauncher.voice.AgentSessionReader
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
    val conversationId: String? = null,
    val callTaskIds: List<String> = emptyList(),
    val callTaskOutcomes: Map<String, String> = emptyMap(),
    val activeTurn: Boolean = false,
    val pendingQueueCount: Int = 0,
) {
    override fun toString() = "SourceRecord(role=$role, len=${text.length})"
}

data class ChatConversationSnapshot(
    val conversationId: String?,
    val entries: List<VoiceSession.Entry>,
    val sessionId: String? = null,
    val archived: Boolean = false,
    val pendingQueueCount: Int = 0,
    val activeTurn: Boolean = false,
    val incompleteCoverage: Boolean = false,
) {
    override fun toString() = "ChatConversationSnapshot(size=${entries.size}, archived=$archived)"
}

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
    fun readConversations(reference: String): List<ChatConversationSnapshot>? =
        readEntries(reference)?.let { entries ->
            listOf(
                ChatConversationSnapshot(
                    conversationId = conversation(reference),
                    entries = entries,
                    incompleteCoverage = entries.size >= TaskSourceReader.LEGACY_TRANSCRIPT_CAP,
                ),
            )
        }
}

fun interface SelectedFileProvider {
    fun readFile(reference: String, maxBytes: Int): Result<String>
}

class AgentHubChatProvider(
    private val hubProvider: () -> AgentHub?,
    private val voiceStorageDir: File?,
    private val includeSummaries: Boolean = false,
) : ChatTranscriptProvider {
    private val sessionReader = AgentSessionReader(hubProvider, voiceStorageDir, includeSummaries)

    fun listSessions(binFilter: String? = null): List<AgentSessionDescriptor> =
        sessionReader.listSessions(binFilter)

    fun hasUnselectedSessions(reference: String): Int =
        sessionReader.hasUnselectedSessions(reference)

    override fun conversation(reference: String): String? =
        sessionReader.conversation(reference)

    override fun readEntries(reference: String): List<VoiceSession.Entry>? =
        sessionReader.readMatching(reference)?.firstOrNull()?.entries

    override fun readConversations(reference: String): List<ChatConversationSnapshot>? =
        sessionReader.readMatching(reference)?.map { snap ->
            ChatConversationSnapshot(
                conversationId = snap.descriptor.conversationId,
                entries = snap.entries,
                sessionId = snap.descriptor.sessionId,
                archived = snap.descriptor.archived,
                pendingQueueCount = snap.descriptor.pendingQueueCount,
                activeTurn = snap.descriptor.activeTurn,
                incompleteCoverage = snap.descriptor.incompleteCoverage,
            )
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
    internal val context: Context?,
) {
    constructor(
        indexStore: SourceIndexStore,
        chatProvider: ChatTranscriptProvider,
        fileProvider: SelectedFileProvider,
    ) : this(indexStore, chatProvider, fileProvider, null)

    internal var externalAdapters: ExternalSourceAdapters = ExternalSourceAdapters.forContext(context)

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
        val result =
            when (source.type) {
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
        val singleConversationBefore = chatProvider.conversation(source.reference)
        val conversations = chatProvider.readConversations(source.reference)
        val selector = source.reference.substringAfter(':', "")
        val multiScope = selector == "*" || selector == "all"
        if (conversations == null || (!multiScope && chatProvider.conversation(source.reference) != singleConversationBefore)) {
            return SourceReadOutcome.Unavailable(
                source =
                    source.copy(
                        availability = TaskSourceAvailability.UNAVAILABLE,
                        unavailableReason = "chat_transcript_unavailable",
                        lastCheckedAtMs = nowMs,
                    ),
                reason = "chat_transcript_unavailable",
            )
        }
        val seen = existingIndex?.seenFingerprints.orEmpty()
        val allFingerprints = LinkedHashSet<String>(seen)
        val newRecords = ArrayList<SourceRecord>()
        var incompleteCoverage = false

        for (conv in conversations) {
            if (conv.incompleteCoverage || conv.entries.size >= LEGACY_TRANSCRIPT_CAP) {
                incompleteCoverage = true
            }
            val conversation = conv.conversationId
            val occurrenceCounts = HashMap<String, Int>()
            conv.entries.forEach { entry ->
                val call = entry.call
                if (call != null) {
                    if (call.pending) return@forEach
                    val body = entry.text.substringAfter('\n').trim()
                    if (body.isEmpty() || (call.interrupted.isNotEmpty() && call.interrupted.trim() == body)) {
                        return@forEach
                    }
                }
                val who = if (call != null) "call_summary" else entry.who.trim()
                val text = if (call != null) entry.text.substringAfter('\n').trim() else entry.text.trim()
                if (text.isEmpty() || (call == null && who != "you" && who != "agent")) return@forEach
                val stable = call?.id ?: entry.promptId
                val taskSig =
                    call?.tasks
                        ?.takeIf { it.isNotEmpty() }
                        ?.sortedBy { it.id }
                        ?.joinToString(",") { "${it.id}:${it.outcome.orEmpty()}:${it.playback.name}" }
                        .orEmpty()
                val prefix =
                    conversation?.let { "$it|" }.orEmpty() +
                        stable?.let { "$it|" }.orEmpty() +
                        if (taskSig.isNotEmpty()) "tasks=$taskSig|" else ""
                val baseKey = "$prefix$who|$text"
                val occ = (occurrenceCounts[baseKey] ?: 0) + 1
                occurrenceCounts[baseKey] = occ
                val messageHash = AssistantHashing.sha256Hex("$baseKey|$occ").take(24)
                val fp = AssistantHashing.sha256Hex("${source.sourceId}|$baseKey|$occ").take(24)
                if (fp !in seen) {
                    val callIds = call?.tasks?.map { it.id }.orEmpty()
                    val callOutcomes =
                        call?.tasks
                            ?.associate { it.id to it.outcome.orEmpty() }
                            .orEmpty()
                    newRecords +=
                        SourceRecord(
                            sourceId = source.sourceId,
                            entryId = (conversation?.let { "$it/" } ?: "") + (call?.let { "call-${it.id}" } ?: "entry-$messageHash"),
                            role = who,
                            text = text,
                            observedAtMs = nowMs,
                            fingerprint = fp,
                            conversationId = conversation,
                            callTaskIds = callIds,
                            callTaskOutcomes = callOutcomes,
                            activeTurn = conv.activeTurn,
                            pendingQueueCount = conv.pendingQueueCount,
                        )
                }
                allFingerprints += fp
            }
        }
        val combinedFp = AssistantHashing.sha256Hex(allFingerprints.sorted().joinToString("|")).take(24)
        val next =
            SourceIndexEntry(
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
        when (val nativeResult = externalAdapters.readAndroidReference(source.sourceId, source.reference, source.events, nowMs, context)) {
            is ExternalAdapterResult.Parsed -> return availableFromPage(source, nativeResult.page, nowMs, existing, rawFingerprint = null)
            is ExternalAdapterResult.Rejected ->
                return SourceReadOutcome.Unavailable(
                    source =
                        source.copy(
                            availability = TaskSourceAvailability.UNAVAILABLE,
                            unavailableReason = nativeResult.reason,
                            incompleteCoverage = nativeResult.partial || source.incompleteCoverage,
                            lastCheckedAtMs = nowMs,
                        ),
                    reason = nativeResult.reason,
                )
            ExternalAdapterResult.NotApplicable -> Unit
        }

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
        when (val adapted = externalAdapters.parseSelectedFile(source.reference, text, source.events, nowMs)) {
            is ExternalAdapterResult.Parsed -> return availableFromPage(source, adapted.page, nowMs, existing, rawFingerprint = fp)
            is ExternalAdapterResult.Rejected ->
                return SourceReadOutcome.Unavailable(
                    source =
                        source.copy(
                            availability = TaskSourceAvailability.UNAVAILABLE,
                            unavailableReason = adapted.reason,
                            incompleteCoverage = adapted.partial || source.incompleteCoverage,
                            lastCheckedAtMs = nowMs,
                        ),
                    reason = adapted.reason,
                )
            ExternalAdapterResult.NotApplicable ->
                if (source.events != null) {
                    return SourceReadOutcome.Unavailable(
                        source =
                            source.copy(
                                availability = TaskSourceAvailability.UNAVAILABLE,
                                unavailableReason = "format_mismatch",
                                lastCheckedAtMs = nowMs,
                            ),
                        reason = "format_mismatch",
                    )
                }
        }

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
        val next =
            SourceIndexEntry(
                sourceId = source.sourceId,
                seenFingerprints = (existing?.seenFingerprints.orEmpty()) + fp,
                lastFileFingerprint = fp,
                incompleteCoverage = false,
                lastIndexedAtMs = nowMs,
            )
        val updatedSource =
            source.copy(
                availability = TaskSourceAvailability.AVAILABLE,
                contentFingerprint = fp,
                events = null,
                incompleteCoverage = false,
                lastCheckedAtMs = nowMs,
                unavailableReason = null,
            )
        return SourceReadOutcome.Available(
            source = updatedSource,
            newRecords = newRecords,
            incompleteCoverage = false,
            contentFingerprint = fp,
            cursor = next,
        )
    }

    private fun availableFromPage(
        source: TaskSource,
        page: EvidencePage,
        nowMs: Long,
        existing: SourceIndexEntry?,
        rawFingerprint: String?,
    ): SourceReadOutcome.Available {
        val fp = rawFingerprint ?: AssistantHashing.sha256Hex(page.encode().toString()).take(24)
        val next =
            SourceIndexEntry(
                sourceId = source.sourceId,
                seenFingerprints = (existing?.seenFingerprints.orEmpty()) + fp,
                lastFileFingerprint = fp,
                incompleteCoverage = page.partial,
                lastIndexedAtMs = nowMs,
            )
        val updatedSource =
            source.copy(
                availability = TaskSourceAvailability.AVAILABLE,
                contentFingerprint = fp,
                events = page,
                incompleteCoverage = page.partial,
                lastCheckedAtMs = nowMs,
                unavailableReason = null,
            )
        return SourceReadOutcome.Available(
            source = updatedSource,
            newRecords = emptyList(),
            incompleteCoverage = page.partial,
            contentFingerprint = fp,
            cursor = next,
        )
    }

    companion object {
        const val LEGACY_TRANSCRIPT_CAP = 200

        internal fun withAdapters(
            indexStore: SourceIndexStore,
            chatProvider: ChatTranscriptProvider,
            fileProvider: SelectedFileProvider,
            adapters: ExternalSourceAdapters,
            context: Context? = null,
        ): TaskSourceReader =
            TaskSourceReader(indexStore, chatProvider, fileProvider, context).apply {
                externalAdapters = adapters
            }
    }
}
