package dev.omalauncher.voice

import org.junit.Assert.*
import org.junit.Test

class AssistantVoicePolicyTest {
    @Test fun incrementalWakeMatchesWholePrefixAndRecoversAfterSilence() {
        val samples = List(3) { shift ->
            WakeTemplates.template(FloatArray(512 * (18 + shift)) { k ->
                kotlin.math.sin((k + shift) * (0.08 + 0.001 * (k / 512))).toFloat()
            })
        }
        val frames = samples.first().asList().chunked(16).map { it.toFloatArray() }
        val matcher = WakeTemplateMatcher(samples)
        repeat(2) {
            val prefix = mutableListOf<FloatArray>()
            for (frame in frames + List(16) { FloatArray(16) }) {
                prefix.add(frame)
                assertEquals(samples.count { WakeTemplates.matches(it, prefix) } >= 2, matcher.push(frame))
            }
            matcher.clear()
        }
        repeat(100) { assertFalse(matcher.push(FloatArray(16))) }
    }

    @Test fun finalWakeRequiredForLiveCallWithOrWithoutCommand() {
        val wrong = WakeTranscript("ома")
        wrong.accept(1, "Ома", false)
        assertFalse(wrong.verified)
        wrong.accept(1, "Омар", true)
        assertFalse(wrong.verified)
        val single = WakeTranscript("ома")
        single.accept(1, "Ома!", true)
        assertTrue(single.verified)
        assertNull(single.command)
        val joined = WakeTranscript("Пётр")
        joined.accept(1, "Петр, проверь расписание", false)
        assertFalse(joined.verified)
        joined.accept(1, "Пётр, проверь расписание", true)
        assertTrue(joined.verified)
        assertEquals("проверь расписание", joined.command)
    }

    @Test fun steadyNoiseStopsCandidateWorkButQuietVoiceStillStartsIt() {
        val trigger = WakeNoiseFloor()
        repeat(400) { assertFalse(trigger.voiced(0f)) }
        assertTrue(trigger.voiced(0.0025f))
        repeat(100) { trigger.voiced(0.012f) }
        assertFalse(trigger.voiced(0.012f))
        assertTrue(trigger.voiced(0.05f))
        repeat(30) { trigger.voiced(0.0003f) }
        assertTrue(trigger.voiced(0.0025f))
    }

    @Test fun longReadoutFitsAndroidAndKeepsWholeWordsAndUnicode() {
        assertEquals(listOf("Read ", "this"), speechParts("Read this", 6))
        assertEquals(listOf("ab", "🪿c"), speechParts("ab🪿c", 3))
        val message = "Первый ответ. Второй ответ. ".repeat(600)
        val parts = speechParts(message, 4000)
        assertTrue(parts.all { it.length in 1..4000 })
        assertEquals(message, parts.joinToString(""))
    }

    @Test fun persistentWakeDefaultsToAllScreensAndHonorsExplicitStop() {
        val area = VoiceOptions().area
        assertEquals(WakeArea.Locked, area)
        assertTrue(area.listens(home = false, unlocked = false))
        assertTrue(AssistantVoice.readWake(null))
        assertFalse(AssistantVoice.readWake(dev.omalauncher.upgrade.Versioned.write(1, false)))
        assertTrue(AssistantVoice.readWake(dev.omalauncher.upgrade.Versioned.write(1, true)))
        assertFalse(AssistantVoice.readWake("broken"))
    }

    @Test fun challengesRequireAnExactReading() {
        assertTrue(matchesChallenge("9 5 1 4", "Девять, пять один четыре."))
        assertTrue(matchesChallenge("9 5 1 4", "9514"))
        assertFalse(matchesChallenge("9 5 1 4", "открой 9514"))
        assertFalse(matchesChallenge("9 5 1 4", "9513"))
    }

    @Test fun enginesAreIndependentOfChecksAndOrigin() {
        val assistant = Engines(InputEngine.GigaAM, OutputEngine.Vits3, "ru")
        val home = Engines(InputEngine.Android, OutputEngine.Android, "en")
        val config = VoiceOptions(assistant, home, true, OwnerScope.Conversation)
        assertSame(assistant, config.engines(VoiceSource.Assistant))
        assertSame(home, config.engines(VoiceSource.Home))
        assertSame(home, config.engines(VoiceSource.Voice))
        assertTrue(config.checks(VoiceSource.Voice))
        assertFalse(config.checks(VoiceSource.Home))
        assertEquals("ru", assistant.locale(java.util.Locale.ENGLISH).language)
    }

    @Test fun queuesPreserveOriginButNeverRestoreAnAdmission() {
        val item = QueuedPrompt(id = "1", text = "test", queuedAtMs = 1, replyVoice = Engines(output = OutputEngine.Vits3, language = "ru"))
        val decoded = decodeQueue(encodeQueue(listOf(item, item.copy(id = "2", admission = { true }))))
        assertEquals("1", decoded.single().id)
        assertEquals(item.replyVoice, decoded.single().replyVoice)
    }

    @Test fun verificationAndWakeAreIndependent() {
        assertEquals(OwnerScope.Everywhere, VoiceOptions().scope)
        assertFalse(VoiceOptions().protected)
        for (area in WakeArea.entries) {
            for ((scope, n) in OwnerScope.entries.withIndex()) {
                val options = VoiceOptions(protected = true, scope = n, area = area)
                assertEquals(VoiceSource.entries.take(scope + 1), VoiceSource.entries.filter(options::checks))
            }
            assertTrue(area.listens(true, true))
            assertEquals(area != WakeArea.Home, area.listens(false, true))
            assertEquals(area == WakeArea.Locked, area.listens(false, false))
            assertEquals(area == WakeArea.Locked, area.listens(true, false))
        }
    }

    @Test fun anAdmissionBelongsToOneCommand() {
        val opts = VoiceOptions(protected = true)
        val attempt = VoiceAttempt(opts, VoiceSource.Assistant)
        assertTrue(attempt.accept(opts, true, true))
        assertFalse(attempt.accept(opts, true, true))
        assertFalse(VoiceAttempt(opts, VoiceSource.Assistant).accept(opts, true, false))
        assertFalse(VoiceAttempt(opts, VoiceSource.Assistant).accept(opts, false, true))
        assertFalse(VoiceAttempt(opts, VoiceSource.Assistant).accept(opts.copy(revision = 2), true, true))
        assertFalse(VoiceAttempt(opts, VoiceSource.Home).accept(opts.copy(protected = false), true, true))
        assertTrue(VoiceAttempt(opts.copy(protected = false), VoiceSource.Home).accept(opts.copy(protected = false), true, false))
    }

    @Test fun keywordDoesNotGrantAccessOrDuplicate() {
        val t = WakeTranscript("ома")
        t.accept(1, "омар", false)
        assertFalse(t.activated)
        t.accept(1, "Ома", false)
        assertTrue(t.activated)
        t.accept(1, "Ома", true)
        assertNull(t.command)
        t.accept(2, "Тише на двадцать", true)
        t.accept(2, "Другая команда", true)
        assertEquals("Тише на двадцать", t.command)
    }

    @Test fun wakeSpellingIsConsistentAcrossEnrollmentRecognitionAndEchoes() {
        val phrase = WakeTranscript("Ома")
        phrase.accept(1, "Oma, убавь громкость на 20%.", true)
        assertEquals("убавь громкость на 20%.", phrase.command)
        val split = WakeTranscript("Oma")
        split.accept(1, "Ома!", true)
        assertTrue(split.activated)
        split.accept(2, "открой календарь", true)
        assertEquals("открой календарь", split.command)
        assertTrue(WakeTemplates.sameWord("ПЁТР", "петр"))
        assertFalse(WakeTemplates.sameWord("Ома", "Omar"))
        assertFalse(WakeTemplates.sameWord("Ома", "омар"))
        assertFalse(WakeTemplates.sameWord("дом", "dom"))
        assertTrue(Readout(true).apply { append("Называй меня Oma.") }.echoesWakeWord("ома"))
    }

    @Test fun theNextDecoderCanRestartItsIdsOnlyAfterAConfirmedKeyword() {
        val phrase = WakeTranscript("ома")
        phrase.accept(1, "Ома", false)
        assertFalse(phrase.continueAfterWake())
        phrase.accept(1, "Ома", true)
        assertTrue(phrase.continueAfterWake())
        phrase.accept(1, "открой календарь", true)
        assertEquals("открой календарь", phrase.command)
        assertFalse(phrase.continueAfterWake())
        val other = WakeTranscript("ома")
        other.accept(1, "Омар", true)
        assertFalse(other.continueAfterWake())
    }

    @Test fun wakePreviewFollowsCorrectionsAndNeverCommitsAPartial() {
        val phrase = WakeTranscript("ома")
        phrase.accept(1, "Ома, открой", false)
        assertEquals("открой", phrase.preview)
        assertNull(phrase.command)
        phrase.accept(1, "Омар", false)
        assertEquals("", phrase.preview)
        phrase.accept(1, "Ома!", true)
        assertEquals("", phrase.preview)
        phrase.accept(2, "календарь", false)
        assertEquals("календарь", phrase.preview)
        phrase.accept(1, "late", false)
        assertEquals("календарь", phrase.preview)
        phrase.accept(2, "открой календарь", true)
        assertEquals("открой календарь", phrase.command)
    }

    @Test fun noUtteranceOrAnInvalidEmbeddingCannotPass() {
        assertFalse(OwnerVoice.matches(null))
        assertFalse(OwnerVoice.matches(Double.NaN))
        assertFalse(OwnerVoice.matches(0.0))
        assertFalse(OwnerVoice.matches(Double.POSITIVE_INFINITY))
    }
}
