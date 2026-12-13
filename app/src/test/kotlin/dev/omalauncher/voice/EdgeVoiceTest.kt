package dev.omalauncher.voice

import org.junit.Assert.*
import org.junit.Test

class EdgeVoiceTest {
    @Test fun wakePrefixIsRemovedOnceAcrossARealPause() {
        val split = WakeTranscript("ома")
        assertNull(split.accept(0, "Ома.", true))
        assertFalse(split.done)
        assertNull(split.accept(0, "Ома.", true))
        assertEquals("тише", split.accept(1, "тише", false))
        split.accept(1, "тише на двадцать", true)
        assertEquals("тише на двадцать", split.command)
        assertTrue(split.done)
        assertNull(split.accept(2, "громче", true))
        val joined = WakeTranscript("ома")
        joined.accept(1, "Ома, тише на двадцать", true)
        assertEquals(split.command, joined.command)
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
