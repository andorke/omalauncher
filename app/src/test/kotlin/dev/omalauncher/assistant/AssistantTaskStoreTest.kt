package dev.omalauncher.assistant

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class AssistantTaskStoreTest {
    private lateinit var tempDir: File
    private lateinit var store: AssistantTaskStore
    private lateinit var artifacts: TaskArtifactStore

    @Before
    fun setUp() {
        tempDir = createTempDirectory("assistant-store-test").toFile()
        store = AssistantTaskStore(tempDir)
        artifacts = TaskArtifactStore(tempDir)
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test fun v5DispatchAndPartialStayAvailableForReviewWithoutReplaying() {
        val old = task().copy(status = TaskStatus.Completed, dispatchToAgent = true, scheduledAtMs = 100L,
            result = TaskResult(1, task().goal, producedAtMs = 101L))
        val partial = task("part").copy(status = TaskStatus.Completed,
            result = TaskResult(1, "submitted", producedAtMs = 102L, partial = true))
        val owner = AssistantTaskLifecycle.markCompletedByUser(task("owner"), 103L)
        val stopped = task("cancelled", status = TaskStatus.Cancelled)
        store.updateState { it.copy(tasks = listOf(old, partial, owner, stopped).associateBy { t -> t.taskId }) }
        store.stateFile.writeText(JSONObject(store.stateFile.readText()).put("v", 5).toString())
        val loaded = AssistantTaskStore(tempDir).snapshot()
        for (t in listOf(old, partial)) {
            val review = loaded.tasks.getValue(t.taskId)
            assertFalse(review.isTerminal)
            assertFalse(review.isScheduledDispatch)
            assertFalse(review.scope.allowBackground)
            assertFalse(review.hasVerifiedResult)
        }
        assertNull(loaded.tasks.getValue(old.taskId).result)
        assertEquals("submitted", loaded.tasks.getValue("part").result?.summary)
        assertEquals(owner, loaded.tasks["owner"])
        assertEquals(stopped, loaded.tasks["cancelled"])
    }

    private fun task(
        id: String = "t1",
        sourceId: String = "file:notes.md",
        entryId: String = "rev-1",
        goal: String = "Prepare itinerary draft",
        status: TaskStatus = TaskStatus.Ready,
    ): AssistantTask =
        AssistantTask(
            taskId = id,
            origin = TaskLifecycleOrigin.EXPLICIT_REQUEST,
            basisHash = AssistantHashing.basisHash(sourceId, entryId, goal),
            sourceRefs =
                listOf(
                    TaskSourceRef(
                        sourceId = sourceId,
                        entryId = entryId,
                        quote = "Please prepare itinerary draft from notes",
                        observedAtMs = 1000L,
                        fingerprint = "fp-$entryId",
                    ),
                ),
            title = goal,
            goal = goal,
            constraints = listOf("include train options"),
            criterion = CompletionCriterion(CompletionCriterionKind.ARTIFACT_FILE, "Draft markdown"),
            nextStep = "Write draft",
            status = status,
            scope = TaskScope(allowedSourceIds = setOf(sourceId)),
            createdAtMs = 1000L,
            updatedAtMs = 1000L,
        )

    @Test
    fun missingFileReturnsEmptyStateWithBackgroundOff() {
        val loaded = store.load()
        assertTrue(loaded.tasks.isEmpty())
        assertTrue(loaded.sources.isEmpty())
        assertFalse(loaded.settings.backgroundEnabled)
        assertFalse(loaded.settings.notificationsEnabled)
        assertFalse(store.isReadOnlyFutureVersion)
    }

    @Test
    fun statePersistsAcrossRestartAndSurvivesNewChatSession() {
        val source =
            TaskSource(
                sourceId = "chat:claude",
                type = TaskSourceType.CHAT_SESSION,
                enabled = true,
                revision = 1L,
                reference = "claude:session-1",
                label = "Claude chat",
            )
        val first = task(id = "t1", sourceId = "chat:claude")
        store.updateState {
            it.copy(
                sources = mapOf(source.sourceId to source),
                tasks = mapOf(first.taskId to first),
            )
        }
        val reloaded = AssistantTaskStore(tempDir).load()
        assertEquals(1, reloaded.tasks.size)
        assertEquals("Prepare itinerary draft", reloaded.tasks["t1"]?.goal)
        assertEquals(listOf("include train options"), reloaded.tasks["t1"]?.constraints)
        assertFalse(reloaded.settings.backgroundEnabled)
    }

    @Test
    fun corruptedEntryIsSkippedWhilePreservingHealthyRecords() {
        val healthy = task(id = "healthy-1")
        store.upsertTaskFromBasis(healthy, nowMs = 1000L)
        val raw = JSONObject(store.stateFile.readText())
        val tasksArr = raw.getJSONObject("data").getJSONArray("tasks")
        tasksArr.put(JSONObject().put("taskId", "broken-no-goal").put("status", "UNKNOWN_STATUS"))
        store.stateFile.writeText(raw.toString())

        val reloaded = AssistantTaskStore(tempDir).load()
        assertEquals(setOf("healthy-1"), reloaded.tasks.keys)
    }

    @Test
    fun unreadableCorruptFileFallsBackSafely() {
        store.stateFile.parentFile?.mkdirs()
        store.stateFile.writeText("{not valid json!!!")
        val loaded = AssistantTaskStore(tempDir).load()
        assertTrue(loaded.tasks.isEmpty())
        assertFalse(loaded.settings.backgroundEnabled)
    }

    @Test
    fun unknownFutureSchemaVersionIsReadOnlyAndNeverOverwritten() {
        store.stateFile.parentFile?.mkdirs()
        val futureDoc =
            JSONObject()
                .put("v", 99)
                .put(
                    "data",
                    JSONObject()
                        .put("tasks", JSONArray())
                        .put("futureField", "keep-me"),
                )
        val originalText = futureDoc.toString()
        store.stateFile.writeText(originalText)

        val reader = AssistantTaskStore(tempDir)
        reader.load()
        assertTrue(reader.isReadOnlyFutureVersion)
        assertEquals(99, reader.detectedFutureVersion)

        val writeAttempt = reader.upsertTaskFromBasis(task(id = "should-not-write"), nowMs = 2000L)
        assertTrue(writeAttempt is StoreUpdateResult.ReadOnlyFutureVersion)
        assertEquals(originalText, store.stateFile.readText())
    }

    @Test
    fun deletingTaskRemovesOwnedArtifactsAndSuppressesReimportWithoutKeepingQuotes() {
        val item = task(id = "del-1", sourceId = "file:notes.md", entryId = "e1")
        store.upsertTaskFromBasis(item, nowMs = 1000L)
        val written =
            artifacts.writeArtifact(
                taskId = item.taskId,
                runId = "r1",
                proposedName = "draft.md",
                kind = ArtifactKind.MARKDOWN,
                content = "# Private draft",
                nowMs = 1100L,
            )
        assertTrue(written is ArtifactWriteResult.Written)
        val file = (written as ArtifactWriteResult.Written).file
        assertTrue(file.exists())

        val delRes = store.deleteTask(item.taskId, deleteArtifacts = artifacts::deleteTaskArtifacts)
        assertTrue(delRes is StoreUpdateResult.Applied && delRes.value)
        assertFalse(file.exists())
        assertFalse(File(artifacts.resultsRoot, item.taskId).exists())

        val rawStateText = store.stateFile.readText()
        assertFalse("quote must not remain after delete", "Please prepare itinerary draft" in rawStateText)
        assertFalse("title must not remain after delete", "Prepare itinerary draft" in rawStateText)
        assertTrue("minimal basis hash remains", item.basisHash in store.snapshot().suppressedBasisHashes)

        val reimported = store.upsertTaskFromBasis(item.copy(taskId = "del-2"), nowMs = 2000L)
        assertTrue(reimported is StoreUpdateResult.Applied && reimported.value == null)
        assertTrue(store.snapshot().tasks.isEmpty())

        val newExplicit = task(id = "new-explicit", sourceId = "file:notes.md", entryId = "e2")
        val created = store.upsertTaskFromBasis(newExplicit, nowMs = 3000L)
        assertTrue(created is StoreUpdateResult.Applied && created.value != null)
        assertEquals(setOf("new-explicit"), store.snapshot().tasks.keys)
    }

    @Test
    fun completedTaskIsNotReopenedByDuplicateBasisWhileNewExplicitOrderCreatesNewTask() {
        val original = task(id = "done-1", entryId = "e1")
        store.upsertTaskFromBasis(original, nowMs = 1000L)
        store.updateState { s ->
            val closed = AssistantTaskLifecycle.markCompletedByUser(s.tasks.getValue("done-1"), nowMs = 1500L)
            s.copy(tasks = s.tasks + ("done-1" to closed))
        }

        val dup = store.upsertTaskFromBasis(original.copy(taskId = "done-dup"), nowMs = 2000L)
        assertTrue(dup is StoreUpdateResult.Applied)
        assertEquals(TaskStatus.Completed, store.snapshot().tasks["done-1"]?.status)
        assertNull(store.snapshot().tasks["done-dup"])

        val freshExplicit = task(id = "fresh-2", entryId = "e2")
        store.upsertTaskFromBasis(freshExplicit, nowMs = 2500L)
        assertEquals(TaskStatus.Ready, store.snapshot().tasks["fresh-2"]?.status)
    }

    @Test
    fun revokingSourceClearsWorkingContextCancelsActiveRunsAndBlocksTask() {
        val src =
            TaskSource(
                sourceId = "file:plan.md",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "Documents/plan.md",
                label = "plan.md",
                contentFingerprint = "abc123",
            )
        val item = task(id = "t-rev", sourceId = src.sourceId, entryId = "e1")
        val activeRun =
            TaskRun(
                runId = "run-active",
                taskId = item.taskId,
                origin = RunOrigin.BACKGROUND_FOLLOW_THROUGH,
                taskRevision = item.revision,
                conditionRevision = item.conditionRevision,
                permissionRevision = item.permissionRevision,
                ownerGeneration = 1L,
                status = TaskRunStatus.RUNNING,
                startedAtMs = 1200L,
            )
        store.updateState {
            it.copy(
                sources = mapOf(src.sourceId to src),
                tasks = mapOf(item.taskId to item),
                runs = listOf(activeRun),
            )
        }

        val revoked = store.revokeSource(src.sourceId, nowMs = 2000L)
        assertTrue(revoked is StoreUpdateResult.Applied)
        assertEquals(listOf("run-active"), (revoked as StoreUpdateResult.Applied).value)

        val state = store.snapshot()
        assertEquals(TaskSourceAvailability.REVOKED, state.sources[src.sourceId]?.availability)
        assertFalse(state.sources[src.sourceId]?.enabled == true)
        assertNull(state.sources[src.sourceId]?.contentFingerprint)

        val blocked = state.tasks[item.taskId]
        assertNotNull(blocked)
        assertEquals(TaskStatus.Blocked, blocked!!.status)
        assertEquals(TaskBlockReason.SOURCE_REVOKED, blocked.blockReason)
        assertTrue(blocked.sourceRefs.isEmpty())
        assertFalse(src.sourceId in blocked.scope.allowedSourceIds)
        assertEquals(TaskRunStatus.CANCELLED, state.runs.single().status)
    }

    @Test
    fun migratesV3StateToV4AndPreservesExistingRulesAndFutureReadOnly() {
        store.stateFile.parentFile?.mkdirs()
        val v3 =
            JSONObject()
                .put("v", 3)
                .put(
                    "data",
                    JSONObject()
                        .put("sources", JSONArray())
                        .put("tasks", JSONArray())
                        .put("runs", JSONArray())
                        .put("presentations", JSONArray())
                        .put("suppressedBasisHashes", JSONArray())
                        .put("settings", JSONObject().put("backgroundEnabled", false).put("notificationsEnabled", false))
                        .put("committedSources", JSONArray())
                        .put("followThrough", JSONObject().put("version", 2))
                        .put("ownerGeneration", 3L),
                )
        store.stateFile.writeText(v3.toString())

        val migrated = AssistantTaskStore(tempDir)
        val loaded = migrated.load()
        assertFalse(migrated.isReadOnlyFutureVersion)
        assertEquals(2L, loaded.followThrough.version)
        assertEquals(3L, loaded.ownerGeneration)
        assertNull(loaded.pendingScanBatch)
        assertTrue(loaded.publicationQueue.isEmpty())
        assertFalse(loaded.followThrough.allowsVoice("chat", "", 1000L, java.time.ZoneId.of("UTC")))

        migrated.upsertTaskFromBasis(task(id = "after-v3"), nowMs = 2000L)
        assertEquals(AssistantTaskStore.CURRENT_VERSION, JSONObject(store.stateFile.readText()).getInt("v"))
    }

    @Test
    fun stageScanBatchSurvivesReloadAndRevokeSourceScrubsBatchQueueAndAttempts() {
        val src =
            TaskSource(
                sourceId = "file:secret-notes.md",
                type = TaskSourceType.FILE,
                enabled = true,
                revision = 1L,
                reference = "Documents/secret-notes.md",
                label = "secret-notes.md",
                contentFingerprint = "fp-1",
            )
        val item = task(id = "t-secret", sourceId = src.sourceId, entryId = "e1").copy(
            status = TaskStatus.Completed,
            result = TaskResult(
                resultRevision = 1L,
                summary = "CONFIDENTIAL_SUMMARY_TOKEN",
                completionEvidence = CompletionEvidence(CompletionEvidenceKind.OBSERVATION_VERIFIED, "ok", verifiedAtMs = 1000L),
                producedAtMs = 1000L,
            ),
        )
        store.updateState { s ->
            val withData = s.copy(
                sources = mapOf(src.sourceId to src),
                tasks = mapOf(item.taskId to item),
                followThrough = s.followThrough.copy(
                    voiceReservation = VoiceReservation("k1", "chat", "agy", 0, item.taskId, 1000L, 5000L, 1L),
                    attempts = mapOf(
                        "k-unc" to FollowAttempt(
                            key = "k-unc",
                            promptId = "follow-k-unc",
                            chat = "chat",
                            bin = "agy",
                            kind = "Draft",
                            taskId = item.taskId,
                            sourceId = src.sourceId,
                            stage = FollowAttemptStage.Unconfirmed,
                            ownerGeneration = 1L,
                            startedAtMs = 1000L,
                            updatedAtMs = 1000L,
                            topic = "CONFIDENTIAL_TOPIC_TOKEN",
                        ),
                    ),
                ),
            )
            withData.copy(publicationQueue = AssistantTaskStore.upsertPublicationIntent(withData, item, 1000L))
        }
        val expected = store.snapshot()
        val stagedPage = StagedSourcePage(
            source = src,
            priorCursor = null,
            nextCursor = SourceIndexEntry(src.sourceId, setOf("fp-1"), "fp-1", false, 1500L),
            records = listOf(SourceRecord(src.sourceId, "e2", "file", "CONFIDENTIAL_BATCH_TEXT", 1500L, "fp-1")),
        )
        val batch = PendingScanBatch("batch-1", expected.ownerGeneration, expected.followThrough.version, false, 1500L, listOf(stagedPage))
        val staged = store.stageScanBatch(expected, batch)
        assertTrue(staged is StoreUpdateResult.Applied && staged.value)

        val reloaded = AssistantTaskStore(tempDir).load()
        assertEquals("batch-1", reloaded.pendingScanBatch?.batchId)
        assertTrue(reloaded.committedSources.isEmpty())
        assertEquals(1, reloaded.publicationQueue.size)

        store.revokeSource(src.sourceId, nowMs = 2000L)
        val afterRevoke = AssistantTaskStore(tempDir).load()
        assertNull(afterRevoke.pendingScanBatch)
        assertNull(afterRevoke.followThrough.voiceReservation)
        assertEquals(PublicationStatus.SUPPRESSED, afterRevoke.publicationQueue.single().status)
        assertEquals("", afterRevoke.publicationQueue.single().summary)
        val raw = store.stateFile.readText()
        assertFalse("CONFIDENTIAL_BATCH_TEXT" in raw)
        assertFalse("CONFIDENTIAL_TOPIC_TOKEN" in raw)

        store.deleteTask(item.taskId)
        val afterDelete = store.stateFile.readText()
        assertTrue(AssistantTaskStore(tempDir).load().publicationQueue.isEmpty())
        assertFalse("CONFIDENTIAL_SUMMARY_TOKEN" in afterDelete)
    }
}
