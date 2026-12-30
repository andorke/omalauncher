package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PromptQueueTest {
    @Test fun restoreKeepsAddressAndOrderButNeverReplaysMidTurnCorrections() {
        val pending = QueuedPrompt("q1", "same", queuedAtMs = 20, target = QueueTarget(4, 8, "chat", 10),
            anchor = "m7", order = 99L, delivery = QueueState.Sending)
        val waiting = pending.copy(id = "q2", delivery = QueueState.Waiting, order = 100L)
        val sent = pending.copy(delivery = QueueState.Sent)
        assertEquals(encodeQueue(listOf(pending)), encodeQueue(listOf(sent)))
        val restored = decodeQueue(encodeQueue(listOf(pending, waiting)))
        assertEquals(listOf(pending.copy(delivery = QueueState.Unknown), waiting.copy(delivery = QueueState.Refused)), restored)
    }

    @Test fun oldItemsAndMalformedGuard() {
        val old = decodeQueue("""[{"id":"q","text":"old","at":1}]""").single()
        assertEquals(false, old.guarded)
        val guarded = old.copy(guarded = true)
        assertEquals(guarded, decodeQueue(encodeQueue(listOf(guarded))).single())
        assertEquals(true, decodeQueue("""[{"id":"q","voiceGuard":null}]""").single().guarded)
        assertEquals(true, decodeQueue("""[{"id":"q","voiceGuard":"bad"}]""").single().guarded)
    }

    @Test
    fun dispatchEnqueuesWhenBusyApprovalOrQueueNotEmpty() {
        assertEquals(QueueDispatch.SendNow, resolveQueueDispatch(busy = false, approvalsPending = false, queueNonEmpty = false))
        assertEquals(QueueDispatch.Enqueue, resolveQueueDispatch(busy = true, approvalsPending = false, queueNonEmpty = false))
        assertEquals(QueueDispatch.Enqueue, resolveQueueDispatch(busy = false, approvalsPending = true, queueNonEmpty = false))
        assertEquals(QueueDispatch.Enqueue, resolveQueueDispatch(busy = false, approvalsPending = false, queueNonEmpty = true))
    }

    @Test
    fun queueRoundTripsTextImagesFilesAndVoiceEntries() {
        val items =
            listOf(
                QueuedPrompt(id = "q1", text = "сделай отчёт", queuedAtMs = 10L),
                QueuedPrompt(
                    id = "q2",
                    text = "",
                    attachments =
                        listOf(
                            DeckAttachment.Image("i1", File("/data/x/a.png"), "/root/a.png", "a.png", "image/png", 12L),
                            DeckAttachment.FileItem("f1", File("/data/x/r.pdf"), "/root/r.pdf", "r.pdf", "application/pdf", 99L, ownedByStore = false),
                            DeckAttachment.PastedText("t1", "лог ошибки", "лог ошибки", 19L),
                        ),
                    displayText = "голосом",
                    extraEntries = listOf(VoiceSession.Entry("you-image", "/data/p.png|/root/p.png")),
                    queuedAtMs = 20L,
                ),
            )
        assertEquals(items, decodeQueue(encodeQueue(items)))
        assertEquals(emptyList<QueuedPrompt>(), decodeQueue("not json"))
    }
}
