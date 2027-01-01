package dev.omalauncher.assistant

import androidx.test.platform.app.InstrumentationRegistry
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.voice.live.CallPlayback
import dev.omalauncher.voice.live.CallStamp
import dev.omalauncher.voice.live.CallTaskRef
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class AssistantCoreStoreDeviceTest {
    private val baseNow = Instant.parse("2027-01-01T12:00:00Z").toEpochMilli()
    private val utc = ZoneId.of("UTC")

    private fun withIsolatedNoBackupDir(block: (File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.noBackupFilesDir, "assistant-core-test-${UUID.randomUUID()}")
        assertTrue(root.mkdirs())
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun realStoragePersistsV3MigrationVoiceRulePausePrecedenceAndFutureReadOnly() = withIsolatedNoBackupDir { root ->
        val stateFile = File(root, AssistantTaskStore.STATE_FILE_NAME)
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
                        .put("followThrough", JSONObject().put("version", 1))
                        .put("ownerGeneration", 2L),
                )
        stateFile.writeText(v3.toString())

        val store = AssistantTaskStore(root)
        val loaded = store.load()
        assertFalse(store.isReadOnlyFutureVersion)
        assertEquals(1L, loaded.followThrough.version)
        assertFalse(loaded.followThrough.allowsVoice("chat-a", "", baseNow, utc))

        val (withVoice, applied) = loaded.followThrough.command(
            JSONObject("""{"operation":"set","version":1,"scope":"chat","voice":true}"""),
            "chat-a",
            baseNow,
            utc,
        )
        assertEquals("applied", applied.getString("status"))
        val (withGlobalPause, paused) = withVoice.command(
            JSONObject("""{"operation":"set","version":2,"scope":"all","pause_until":"2027-01-01T13:00"}"""),
            "chat-a",
            baseNow,
            utc,
        )
        assertEquals("applied", paused.getString("status"))
        store.updateState { it.copy(followThrough = withGlobalPause) }

        val reloaded = AssistantTaskStore(root).load()
        assertEquals(AssistantTaskStore.CURRENT_VERSION, JSONObject(stateFile.readText()).getInt("v"))
        assertFalse(reloaded.followThrough.allowsVoice("chat-a", "", baseNow, utc))
        assertTrue(reloaded.followThrough.allowsVoice("chat-a", "", baseNow + 3_600_000L, utc))
        assertFalse(reloaded.followThrough.allowsVoice("chat-b", "", baseNow + 3_600_000L, utc))

        val futureRaw = JSONObject().put("v", 99).put("data", JSONObject().put("tasks", JSONArray())).toString()
        stateFile.writeText(futureRaw)
        val futureStore = AssistantTaskStore(root)
        futureStore.load()
        assertTrue(futureStore.isReadOnlyFutureVersion)
        assertTrue(futureStore.updateState { it.copy(ownerGeneration = 99L) } is StoreUpdateResult.ReadOnlyFutureVersion)
        assertEquals(futureRaw, stateFile.readText())
    }

    @Test
    fun realStorageVoiceReservationActOnSuggestionAndPetrJsonReceiptReconcileAcrossRestart() = withIsolatedNoBackupDir { root ->
        runBlocking {
            var nowMs = baseNow
            var feedText =
                """{"petr_events":1,"kind":"mail","account":"owner-real","sequence":1,"complete":true,"events":[{"id":"mail-1","revision":1,"status":"needs_reply","topic":"Confirm delivery window","expires_ms":${baseNow + 300_000L}}]}"""

            fun buildCoordinator(): TaskCoordinator {
                val store = AssistantTaskStore(root)
                val index = SourceIndexStore(root)
                val artifacts = TaskArtifactStore(root)
                val reader = TaskSourceReader(index, { emptyList() }) { ref, _ ->
                    if (ref == "inbox.petr.json") Result.success(feedText)
                    else Result.failure(IllegalArgumentException("unexpected:$ref"))
                }
                val discovery = TaskDiscovery { DiscoveryModelResponse("""{"proposals":[]}""") }
                val runner = TaskRunner(artifacts, TaskExecutionTransport { _, _, _, _ -> error("no runner") }, clock = { nowMs })
                return TaskCoordinator(
                    store = store,
                    sourceIndexStore = index,
                    artifactStore = artifacts,
                    sourceReader = reader,
                    discovery = discovery,
                    runner = runner,
                    sandboxBaseDir = root,
                    clock = { nowMs },
                    zoneIdProvider = { utc },
                    ownsConversation = { true },
                )
            }

            val first = buildCoordinator()
            first.addFileSource("inbox.petr.json", targetChat = "chat-home", targetAgentBin = "agy")!!
            first.scanPermittedSources()
            assertEquals(
                "applied",
                JSONObject(first.preferences(JSONObject("""{"operation":"set","version":0,"voice":true}"""), "chat-home") { true }).getString("status"),
            )

            val ctx = FollowContext("chat-home", "agy", emptyList(), false)
            val wrongTab = FollowContext("chat-other", "agy", emptyList(), false)
            assertNull(first.reserveVoice(wrongTab) { true })

            val reserved = first.reserveVoice(ctx) { true }!!
            assertTrue(AssistantTaskStore(root).load().followThrough.shown.isEmpty())
            assertNull(first.reserveVoice(ctx) { true })
            assertTrue(first.confirmVoice(ctx, reserved) { true })
            assertEquals(1, AssistantTaskStore(root).load().followThrough.shown.size)

            var launches = 0
            assertFalse(first.actOnSuggestion(ctx, reserved, FollowChoice.Open, { true }) { _, _ ->
                launches++
                false
            })
            assertEquals(1, launches)

            assertFalse(first.actOnSuggestion(ctx, reserved, FollowChoice.Open, { true }) { _, _ ->
                launches++
                error("connection_lost")
            })
            assertEquals(2, launches)
            val promptId = AssistantTaskStore(root).load().followThrough.attempts[reserved.key]!!.promptId
            assertEquals(FollowAttemptStage.Unconfirmed, AssistantTaskStore(root).load().followThrough.attempts[reserved.key]?.stage)

            val second = buildCoordinator()
            second.recoverAfterCrash()
            assertFalse(second.actOnSuggestion(ctx, reserved, FollowChoice.Open, { true }) { _, _ ->
                launches++
                true
            })
            assertEquals(2, launches)

            feedText =
                """{"petr_events":1,"kind":"mail","account":"owner-real","sequence":2,"complete":true,"events":[{"id":"mail-1","revision":2,"status":"resolved","topic":"Confirm delivery window","expires_ms":${baseNow + 300_000L}}],"receipts":[{"operation_id":"$promptId","object_id":"mail-1","revision":1,"status":"confirmed","confirmed_ms":${baseNow + 5000L}}]}"""
            second.scanPermittedSources()
            assertEquals(FollowAttemptStage.Confirmed, AssistantTaskStore(root).load().followThrough.attempts[reserved.key]?.stage)
        }
    }

    @Test
    fun realStorageScrubsRevokedBatchAndKeepsTraceFreeOfPrivateData() = withIsolatedNoBackupDir { root ->
        runBlocking {
            val nowMs = baseNow
            val secretToken = "PRIVATE_OWNER_QUOTE_9941"
            val store = AssistantTaskStore(root)
            val index = SourceIndexStore(root)
            val artifacts = TaskArtifactStore(root)
            val reader = TaskSourceReader(index, { emptyList() }) { _, _ -> Result.success(secretToken) }
            val runner = TaskRunner(
                artifactStore = artifacts,
                transport = { _, _, _, _ ->
                    TaskTransportResult("""{"summary":"Verified result for owner","claimedComplete":true,"observedFacts":["done"]}""")
                },
                clock = { nowMs },
            )
            val coord = TaskCoordinator(
                store = store,
                sourceIndexStore = index,
                artifactStore = artifacts,
                sourceReader = reader,
                discovery = TaskDiscovery { DiscoveryModelResponse("malformed-crash") },
                runner = runner,
                sandboxBaseDir = root,
                clock = { nowMs },
                zoneIdProvider = { utc },
            )
            val trace = TaskTrace(root) { nowMs }
            coord.tracing = trace

            coord.addFileSource("private/notes.md")!!
            coord.scanPermittedSources()
            assertNotNull(AssistantTaskStore(root).load().pendingScanBatch)
            assertTrue(coord.setSourceEnabled("file:private/notes.md", false))

            val reloaded = AssistantTaskStore(root).load()
            assertNull(reloaded.pendingScanBatch)
            assertFalse(secretToken in File(root, AssistantTaskStore.STATE_FILE_NAME).readText())
            val traceExport = trace.read().export().toString()
            assertFalse(secretToken in traceExport)
            assertFalse("private/notes.md" in traceExport)

            val task = coord.addOrUpdateTask(
                AssistantTask(
                    taskId = "pub-device",
                    origin = TaskLifecycleOrigin.EXPLICIT_REQUEST,
                    basisHash = "bh-pub-device",
                    sourceRefs = emptyList(),
                    title = "Device result",
                    goal = "Check call task",
                    criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Done"),
                    nextStep = "Check",
                    status = TaskStatus.Ready,
                    targetAgentBin = "claude",
                    createdAtMs = nowMs,
                    updatedAtMs = nowMs,
                    targetChat = "chat-device",
                ),
            )!!
            coord.continueTaskManually(task.taskId, "claude", "1.2.0")
            assertEquals(1, AssistantTaskStore(root).load().publicationQueue.count { it.status == PublicationStatus.PENDING })
            val ctx = FollowContext(
                "chat-device",
                "claude",
                listOf(VoiceSession.Entry("note", "Call", call = CallStamp("call-1", false, "", listOf(CallTaskRef(task.taskId, playback = CallPlayback.AfterCall))))),
                false,
            )
            val offered = coord.suggestion(ctx) { true }!!
            assertEquals(FollowKind.Result, offered.kind)
            assertTrue(coord.choose(ctx, offered, FollowChoice.Open) { true })
            assertTrue(AssistantTaskStore(root).load().publicationQueue.none { it.status == PublicationStatus.PENDING })
        }
    }
}
