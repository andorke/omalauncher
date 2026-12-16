package dev.omalauncher.voice

import dev.omalauncher.R
import org.junit.Assert.*
import org.junit.Test

class EdgeVoiceTest {
    private fun sample(kind: Profile, vararg parts: Pair<Int, Float>): FloatArray =
        trainingSample(kind) { accept ->
            for ((count, amplitude) in parts) {
                val chunk = FloatArray(512) { if (it % 2 == 0) amplitude else -amplitude }
                repeat(count) { if (!accept(chunk)) return@trainingSample }
            }
        }

    @Test fun playbackBreaksOnceForNewSpeechButIgnoresItsOwnWords() {
        val audio = Readout(reply = true)
        audio.append("Сейчас в Москве")
        audio.append("хорошая погода.")
        val gate = BargeIn(audio)
        assertFalse(gate.accept("в Москве", false))
        assertFalse(gate.accept("Хорошая погода!", true))
        assertFalse(gate.accept("...", false))
        assertFalse(gate.accept("А", false))
        assertTrue(gate.accept("А завтра", false))
        assertFalse(gate.accept("А завтра какая погода?", true))
        assertTrue(gate.interrupted)
        assertTrue(stopReadingOnly("Стоп!"))
        assertTrue(stopReadingOnly("прекрати озвучку"))
        assertFalse(stopReadingOnly("Стоп, лучше скажи про завтра"))
        assertFalse(stopReadingOnly("стопка книг"))
    }

    @Test fun longTtsSilenceIsBoundedAcrossBuffersWithoutClippingSoftSpeech() {
        val limiter = SpeechPauses(1000)
        val head = floatArrayOf(0.1f, 0.003f) + FloatArray(110)
        assertArrayEquals(head, limiter.trim(head.copyOf()), 0f)
        val tail = limiter.trim(FloatArray(400) + floatArrayOf(-0.02f, 0.002f) + FloatArray(60))
        assertArrayEquals(FloatArray(310) + floatArrayOf(-0.02f, 0.002f) + FloatArray(60), tail, 0f)
    }

    @Test fun tapThenPauseDoesNotFinishBeforeTheFirstWord() {
        val pcm = sample(Profile.Wake, 1 to 0.06f, 35 to 0f, 15 to 0.04f, 24 to 0f)
        assertEquals(15 * 512, pcm.size)
    }

    @Test fun aWordStartingDuringMicrophoneSetupKeepsItsFirstSyllable() {
        val pcm = sample(Profile.Wake, 6 to 0f, 1 to 0.08f, 14 to 0.04f, 24 to 0f)
        assertEquals(15 * 512, pcm.size)
        assertEquals(0.08f, pcm.first())
    }

    @Test fun speakerPhraseCanFinishAboveTheOldSilenceThreshold() {
        val pcm = sample(Profile.Speaker, 32 to 0.005f, 64 to 0.05f, 200 to 0.005f)
        assertEquals(64 * 512, pcm.size)
    }

    @Test fun silentFramesInsideTheWordDoNotInvalidateItsTemplate() {
        val pcm = sample(Profile.Wake, 32 to 0f, 9 to 0.04f, 3 to 0f, 9 to 0.05f, 24 to 0f)
        assertTrue(WakeTemplates.template(pcm).all { it.isFinite() })
    }

    @Test fun doneKeepsTheLastSpokenFrameEvenWithoutAPause() {
        var frames = 0
        val pcm = trainingSample(Profile.Speaker, finish = { frames == 80 }) { accept ->
            while (++frames <= 100 && accept(FloatArray(512) { if (frames <= 16) 0f else 0.06f })) Unit
        }
        assertEquals(80, frames)
        assertEquals(64 * 512, pcm.size)
    }

    @Test fun rejectedRecordingsExplainWhatToChange() {
        fun reason(vararg parts: Pair<Int, Float>) = assertThrows(TrainingError::class.java) {
            sample(Profile.Speaker, 32 to 0f, *parts)
        }.reason
        assertEquals(R.string.edge_silent, reason(240 to 0f))
        assertEquals(R.string.edge_short, reason(16 to 0.03f, 20 to 0f))
        assertEquals(R.string.edge_noise, reason(240 to 0.03f))
        assertEquals(R.string.edge_loud, reason(64 to 1f, 20 to 0f))
    }

    @Test fun anUnfinishedTailCannotBeSentAsAConfirmedPhrase() {
        val split = WakeTranscript("ома")
        split.accept(0, "Ома, добавь", true)
        split.accept(1, "два", false)
        assertEquals("добавь два", split.preview)
        assertNull(split.command)
        split.accept(1, "три", true)
        assertEquals("добавь три", split.command)
        assertNull(split.accept(0, "late", true))
    }

    @Test fun wakePrefixIsRemovedOnceAcrossARealPause() {
        val split = WakeTranscript("ома")
        assertNull(split.accept(0, "Ома.", true))
        assertFalse(split.done)
        assertNull(split.accept(0, "Ома.", true))
        assertEquals("тише", split.accept(1, "тише", false))
        split.accept(1, "тише на двадцать", true)
        assertEquals("тише на двадцать", split.command)
        assertFalse(split.done)
        assertEquals("тише на двадцать эээ", split.accept(2, "эээ", false))
        assertEquals("тише на двадцать процентов", split.accept(2, "процентов", true))
        assertNull(split.accept(2, "late", true))
        val joined = WakeTranscript("ома")
        joined.accept(1, "Ома, тише на двадцать", true)
        assertEquals("тише на двадцать", joined.command)
        assertEquals("тише на двадцать процентов", split.command)
        val different = WakeTranscript("ома")
        different.accept(0, "Омар, тише", true)
        assertNull(different.command)
        assertTrue(different.done)
        val repeat = WakeTranscript("ома")
        repeat.accept(0, "Ома", true)
        repeat.accept(1, "Ома", true)
        assertNull(repeat.command)
    }

    @Test fun typedCommandsOnlyDispatchOnce() = kotlinx.coroutines.runBlocking {
        val apps = listOf("Telegram" to "org.telegram.messenger")
        val calls = mutableListOf<List<String>>()
        suspend fun route(text: String, catalog: List<Pair<String, String>> = apps) =
            VoiceGrammar.parse(text)?.runCommand(catalog) {
                calls += it
                org.json.JSONObject().put("level", 60)
            }
        route("тише на двадцать")
        assertEquals(listOf(listOf("volume"), listOf("volume", "media", "40")), calls)
        calls.clear()
        route("открой телегу", apps + apps)
        route("громкость 125")
        route("не открывай телегу")
        assertTrue(calls.isEmpty())
        route("открой телегу")
        assertEquals(listOf(listOf("launch", "org.telegram.messenger")), calls)
        for ((text, expected) in mapOf("пауза" to "media pause", "шумодав" to "airpods anc", "когда будильник" to "alarm", "статус прокси" to "proxy status", "включи фонарик" to "modes torch on", "выключи не беспокоить" to "modes dnd off")) {
            calls.clear()
            route(text)
            assertEquals(expected, calls.single().joinToString(" "))
        }
        calls.clear()
        val action = VoiceGrammar.parse("пауза")!!
        assertTrue(runCatching { action.runCommand(apps) { calls += it; error("denied") } }.isFailure)
        assertEquals(1, calls.size)
    }

    @Test
    fun onlyWholeCommandsAreActions() {
        assertEquals(QuickAction.Volume(-20, true), VoiceGrammar.parse("Тише на двадцать!"))
        assertEquals(QuickAction.Volume(75, false), VoiceGrammar.parse("Громкость семьдесят пять процентов"))
        assertEquals(QuickAction.Invalid, VoiceGrammar.parse("Громкость 150"))
        assertEquals(QuickAction.Control.Anc, VoiceGrammar.parse("Шумодав."))
        assertEquals(QuickAction.Open("телегу"), VoiceGrammar.parse("открой телегу"))
        for (text in listOf("не открывай телегу", "напомни включить шумодав", "перезагрузи прокси", "shell id", "пауза и позвони", "тише на 20 потом громче")) {
            assertNull(text, VoiceGrammar.parse(text))
        }
    }

    @Test
    fun aRepeatedFinalCannotSendTwice() {
        val turn = EdgeTranscript(false)
        assertEquals("раз", turn.accept(0, "раз", false))
        assertEquals("Раз.", turn.accept(0, "Раз.", true))
        assertTrue(turn.done)
        assertNull(turn.accept(0, "Раз.", true))
        assertNull(turn.accept(1, "два", false))
    }

    @Test
    fun emptyPartialKeepsTheLastWordsUntilTheNextHypothesis() {
        val turn = EdgeTranscript(true)
        assertEquals("Гусь", turn.accept(0, "Гусь", true))
        assertEquals("Гусь Пе", turn.accept(1, "Пе", false))
        assertNull(turn.accept(1, "   ", false))
        assertEquals("Гусь Пе", turn.preview)
        assertEquals("Гусь", turn.committed)
        assertEquals("Гусь Пётр", turn.accept(1, "Пётр", false))
        assertEquals("Гусь Пётр.", turn.accept(1, "Пётр.", true))
    }

    @Test
    fun holdingKeepsSegmentsUntilReleaseAndEraseInvalidatesEarlierResults() {
        val turn = EdgeTranscript(true)
        assertEquals("Раз", turn.accept(1, "Раз", true))
        assertNull(turn.accept(1, "Раз", true))
        assertFalse(turn.done)
        assertEquals("Раз два", turn.accept(2, "два", false))
        assertEquals("Раз два.", turn.accept(2, "два.", true))
        assertEquals("Раз два.", turn.committed)
    }
}
