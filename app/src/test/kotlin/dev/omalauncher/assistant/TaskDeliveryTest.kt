package dev.omalauncher.assistant

import dev.omalauncher.voice.AgentHub
import dev.omalauncher.voice.AgentTabSpec
import dev.omalauncher.voice.ApprovalMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.io.path.createTempDirectory

class TaskDeliveryTest {
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = createTempDirectory("task-delivery-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun readyTaskWithResult(resultRevision: Long = 1L): AssistantTask =
        AssistantTask(
            taskId = "t-deliv",
            origin = TaskLifecycleOrigin.EXPLICIT_REQUEST,
            basisHash = "bh-deliv",
            sourceRefs = emptyList(),
            title = "Flights ready",
            goal = "Find direct flight",
            criterion = CompletionCriterion(CompletionCriterionKind.OBSERVED_FINDING, "Direct flight"),
            nextStep = "Review option",
            status = TaskStatus.Completed,
            result =
                TaskResult(
                    resultRevision = resultRevision,
                    summary = "Direct flight 280 EUR found",
                    completionEvidence = CompletionEvidence(CompletionEvidenceKind.OBSERVATION_VERIFIED, "Direct flight 280 EUR", verifiedAtMs = 1000L),
                    producedAtMs = 1000L,
                ),
            createdAtMs = 500L,
            updatedAtMs = 1000L,
        )

    @Test
    fun notificationsRespectOptInSystemAccessQuietHoursTimezoneAndDeduplication() {
        val task = readyTaskWithResult(resultRevision = 1L)
        val utc = ZoneId.of("UTC")
        val dayMs = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, utc).toInstant().toEpochMilli()
        val nightMs = ZonedDateTime.of(2026, 12, 7, 23, 30, 0, 0, utc).toInstant().toEpochMilli()
        val tokyo = ZoneId.of("Asia/Tokyo")

        val offDefault = AssistantSettings()
        assertFalse(offDefault.backgroundEnabled)
        assertFalse(offDefault.notificationsEnabled)
        val decOff = TaskDelivery.evaluateNotification(task, null, offDefault, systemNotificationsAllowed = true, nowMs = dayMs, zoneId = utc)
        assertTrue(decOff is NotificationDecision.Suppress)

        val enabled = AssistantSettings(backgroundEnabled = true, notificationsEnabled = true)
        val sysOff = TaskDelivery.evaluateNotification(task, null, enabled, systemNotificationsAllowed = false, nowMs = dayMs, zoneId = utc)
        assertTrue(sysOff is NotificationDecision.Suppress)
        assertEquals("system_notifications_not_allowed", (sysOff as NotificationDecision.Suppress).reason)

        val quietUtc = TaskDelivery.evaluateNotification(task, null, enabled, systemNotificationsAllowed = true, nowMs = nightMs, zoneId = utc)
        assertTrue(quietUtc is NotificationDecision.Suppress)
        assertEquals("quiet_hours", (quietUtc as NotificationDecision.Suppress).reason)

        val tokyoMorning = ZonedDateTime.of(2026, 12, 8, 10, 0, 0, 0, tokyo).toInstant().toEpochMilli()
        assertTrue(TaskDelivery.isQuietHours(tokyoMorning, ZoneId.of("UTC"), enabled))
        assertFalse(TaskDelivery.isQuietHours(tokyoMorning, tokyo, enabled))
        val deliverTokyo = TaskDelivery.evaluateNotification(task, null, enabled, systemNotificationsAllowed = true, nowMs = tokyoMorning, zoneId = tokyo)
        assertTrue(deliverTokyo is NotificationDecision.Deliver)
        val unverified = task.copy(status = TaskStatus.Blocked, result = requireNotNull(task.result).copy(partial = true))
        val partial = TaskDelivery.evaluateNotification(unverified, null, enabled, true, tokyoMorning, tokyo)
        assertTrue(partial is NotificationDecision.Suppress)

        val alreadyNotified = TaskPresentation(taskId = task.taskId, resultRevision = 1L, notifiedResultRevision = 1L, notifiedAtMs = tokyoMorning, savedAtMs = 1000L)
        val dup = TaskDelivery.evaluateNotification(task, alreadyNotified, enabled, systemNotificationsAllowed = true, nowMs = dayMs, zoneId = utc)
        assertTrue(dup is NotificationDecision.Suppress)
        assertEquals("already_notified", (dup as NotificationDecision.Suppress).reason)

        val seenPres = TaskPresentation(taskId = task.taskId, resultRevision = 1L, seen = true, savedAtMs = 1000L)
        val seenDec = TaskDelivery.evaluateNotification(task, seenPres, enabled, systemNotificationsAllowed = true, nowMs = dayMs, zoneId = utc)
        assertTrue(seenDec is NotificationDecision.Suppress)
        assertEquals("already_seen", (seenDec as NotificationDecision.Suppress).reason)
    }

    @Test
    fun upgradeFromExistingInstallPreservesChatQueueUserRulesAndKeepsBackgroundOff() {
        val voiceDir = File(tempDir, "voice").apply { mkdirs() }
        val homeDir = File(tempDir, "home").apply { mkdirs() }
        val userPromptFile = File(homeDir, ".config/omalauncher/USER_PROMPT.md").apply {
            parentFile?.mkdirs()
            writeText("Always keep replies concise.")
        }
        File(voiceDir, "approval-mode.txt").writeText("auto")
        File(voiceDir, "session-claude.json").writeText("""{"id":"sess-old","at":${System.currentTimeMillis()},"busy":false}""")
        File(voiceDir, "transcript-claude.json").writeText("""[{"who":"you","text":"hello"},{"who":"agent","text":"hi"}]""")
        File(voiceDir, "queue-claude.json").writeText("""[{"id":"q1","text":"queued prompt","queuedAtMs":${System.currentTimeMillis()}}]""")

        val hub =
            AgentHub(
                initialSpecs = listOf(AgentTabSpec("claude", "claude", "STREAM", "/root")),
                launcher = { _, _, _ -> null },
                storageDir = voiceDir,
            )
        assertEquals(ApprovalMode.Auto, hub.approvalMode)
        assertEquals("sess-old", hub.tab("claude")?.sessionId)
        assertEquals(2, hub.tab("claude")?.transcript?.size)
        assertEquals(1, hub.tab("claude")?.queue?.size)
        assertEquals("Always keep replies concise.", userPromptFile.readText())

        val assistantDir = File(tempDir, "assistant")
        val store = AssistantTaskStore(assistantDir)
        val state = store.load()
        assertFalse("background must stay OFF after upgrade even when chat approval mode is Auto", state.settings.backgroundEnabled)
        assertFalse("notifications must stay OFF after upgrade", state.settings.notificationsEnabled)
    }

    @Test
    fun allFifteenLocalesContainEveryAssistantTasksStringKey() {
        val resDir = File("src/main/res")
        val baseFile = File(resDir, "values/strings_agent_deck.xml")
        assertTrue(baseFile.isFile)
        val keyRegex = Regex("""name="(assistant_tasks_[a-z0-9_]+)"""")
        val baseKeys = keyRegex.findAll(baseFile.readText()).map { it.groupValues[1] }.toSet()
        assertTrue("expected assistant_tasks_* keys", baseKeys.size >= 30)

        val locales = listOf("ar", "de", "es", "fa", "fr", "in", "it", "ja", "pt", "ru", "tr", "uk", "vi", "zh")
        for (loc in locales) {
            val file = File(resDir, "values-$loc/strings_agent_deck.xml")
            assertTrue("missing $file", file.isFile)
            val locKeys = keyRegex.findAll(file.readText()).map { it.groupValues[1] }.toSet()
            val missing = baseKeys - locKeys
            assertTrue("values-$loc missing keys: $missing", missing.isEmpty())
        }
    }
}
