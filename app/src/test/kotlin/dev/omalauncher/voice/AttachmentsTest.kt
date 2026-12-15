package dev.omalauncher.voice

import dev.omalauncher.voice.VoiceSession.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AttachmentsTest {
    @Test
    fun russianSpeechKeepsTimesAndAmountsTogether() {
        assertEquals("В 9 часов 5 минут возьми 3000 рублей.", VoiceSession.spokenText("В 9:05 возьми 3 000 ₽."))
        assertEquals("21 рубль, 12 рублей, 24 рубля", VoiceSession.spokenText("21 ₽, 12 ₽, 24 ₽"))
        assertEquals("https", VoiceSession.spokenText("https"))
        assertEquals(1f, VoiceSession.DEFAULT_RATE, 0f)
    }

    @Test
    fun aPictureAloneIsSomethingSaid() {
        assertTrue(VoiceSession.said(listOf(VoiceSession.Entry("you-image", "/x/a.png|/root/a.png"), VoiceSession.Entry("agent", "a cat"))))
        assertTrue(VoiceSession.said(listOf(VoiceSession.Entry("you", "hi"))))
        assertFalse(VoiceSession.said(listOf(VoiceSession.Entry("note", "about a widget"), VoiceSession.Entry("agent", "hello"))))
    }

    @Test
    fun nothingAttachedIsJustWhatWasSaid() {
        assertEquals("fix it", VoiceSession.withAttachments("fix it", emptyList()))
    }

    @Test
    fun picturesAndTextComeBeforeWhatWasSaid() {
        val parts = listOf(Attachment.Picture(File("/x/a.png"), "/root/.cache/omalauncher/voice-images/a.png"), Attachment.Pasted("error: boom"))
        assertEquals(
            "[Пользователь прикрепил изображение: /root/.cache/omalauncher/voice-images/a.png — посмотри его.]\n\n" +
                "[Пользователь вставил текст:]\n```\nerror: boom\n```\n\n" +
                "what's wrong here?",
            VoiceSession.withAttachments("what's wrong here?", parts),
        )
    }

    @Test
    fun pastedCodeBlocksDontEndTheFence() {
        val text = "see\n```kotlin\nval x = 1\n```"
        assertEquals("[Пользователь вставил текст:]\n````\n$text\n````", VoiceSession.withAttachments("", listOf(Attachment.Pasted(text))))
    }

    @Test
    fun spokenTextReplacesLinksInRussian() {
        assertEquals("смотри ссылка", VoiceSession.spokenText("смотри https://example.com/a"))
    }
}
