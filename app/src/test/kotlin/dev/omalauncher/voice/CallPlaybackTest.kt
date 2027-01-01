package dev.omalauncher.voice

import dev.omalauncher.voice.live.CallReadings
import dev.omalauncher.voice.live.CallText
import dev.omalauncher.voice.live.OutputHold
import dev.omalauncher.voice.live.PlayedItem
import dev.omalauncher.voice.live.PlaybackOverlap
import dev.omalauncher.voice.live.ReadingPart
import dev.omalauncher.voice.live.SpokenReply
import dev.omalauncher.voice.live.firstAudibleSample
import dev.omalauncher.voice.live.interruptOutputTrack
import dev.omalauncher.voice.live.playedItems
import dev.omalauncher.voice.live.unplayedAudio
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPlaybackTest {
    @Test fun outputHoldAutoReleasesAtTimeOrSampleBudgetWhicheverComesFirst() {
        var clock = 1_000L
        val hold = OutputHold({ clock })
        assertEquals(OutputHold.Action.None, hold.onStart())
        val epoch = hold.epoch
        assertTrue(hold.hold(epoch))
        assertFalse(hold.hold(epoch))
        assertTrue(hold.held)
        assertTrue(hold.outputPaused)
        assertEquals(200L, hold.remainingMs())

        clock = 1_199L
        assertEquals(OutputHold.Action.None, hold.checkTimeout())
        assertTrue(hold.held)
        assertEquals(1L, hold.remainingMs())

        clock = 1_200L
        assertEquals(OutputHold.Action.Resume, hold.checkTimeout())
        assertFalse(hold.held)
        assertFalse(hold.outputPaused)
        assertEquals(OutputHold.Action.None, hold.release(epoch))

        assertTrue(hold.hold(epoch))
        assertEquals(OutputHold.Action.None, hold.onSamples(2_400L))
        assertTrue(hold.held)
        assertEquals(OutputHold.Action.Resume, hold.onSamples(2_400L))
        assertFalse(hold.held)
        assertEquals(OutputHold.Action.None, hold.release(epoch))

        assertTrue(hold.hold(epoch))
        clock = 1_250L
        assertEquals(OutputHold.Action.Resume, hold.release(epoch))
        assertFalse(hold.held)
        assertEquals(OutputHold.Action.None, hold.release(epoch))
    }

    @Test fun staleReleaseNeverBreaksFocusPauseFocusLossRouteStopOrInterrupt() {
        var clock = 0L
        val hold = OutputHold({ clock })
        hold.onStart()

        val focusEpoch = hold.epoch
        assertTrue(hold.hold(focusEpoch))
        assertEquals(OutputHold.Action.None, hold.onFocusPaused(true))
        assertFalse(hold.held)
        assertTrue(hold.outputPaused)
        assertEquals(OutputHold.Action.None, hold.release(focusEpoch))
        assertFalse(hold.hold(hold.epoch))
        clock = 500L
        assertEquals(OutputHold.Action.None, hold.checkTimeout())
        assertTrue(hold.outputPaused)
        assertEquals(OutputHold.Action.Resume, hold.onFocusPaused(false))
        assertFalse(hold.outputPaused)

        val routeEpoch = hold.epoch
        assertTrue(hold.hold(routeEpoch))
        assertEquals(OutputHold.Action.Resume, hold.onRouteChanged(resumeHeld = true))
        assertFalse(hold.held)
        assertEquals(OutputHold.Action.None, hold.release(routeEpoch))
        assertFalse(hold.hold(routeEpoch))

        val routeLossEpoch = hold.epoch
        assertTrue(hold.hold(routeLossEpoch))
        assertEquals(OutputHold.Action.None, hold.onRouteLost())
        assertTrue(hold.outputPaused)
        assertEquals(OutputHold.Action.None, hold.onRouteChanged(resumeHeld = false))
        assertTrue(hold.outputPaused)
        assertEquals(OutputHold.Action.None, hold.release(routeLossEpoch))
        assertEquals(OutputHold.Action.Resume, hold.onInterrupt())
        assertFalse(hold.outputPaused)

        val interruptEpoch = hold.epoch
        assertTrue(hold.hold(interruptEpoch))
        assertEquals(OutputHold.Action.Resume, hold.onInterrupt())
        assertEquals(OutputHold.Action.None, hold.release(interruptEpoch))
        assertFalse(hold.hold(interruptEpoch))

        val responseEpoch = hold.epoch
        assertTrue(hold.hold(responseEpoch))
        assertEquals(OutputHold.Action.Resume, hold.onBeginResponse())
        assertEquals(OutputHold.Action.None, hold.release(responseEpoch))

        val lossEpoch = hold.epoch
        assertTrue(hold.hold(lossEpoch))
        assertEquals(OutputHold.Action.None, hold.onFocusLost())
        assertTrue(hold.outputPaused)
        assertEquals(OutputHold.Action.None, hold.release(lossEpoch))
        assertEquals(OutputHold.Action.None, hold.onInterrupt())
        assertTrue(hold.outputPaused)

        val stopHold = OutputHold({ clock })
        stopHold.onStart()
        val stopEpoch = stopHold.epoch
        assertTrue(stopHold.hold(stopEpoch))
        stopHold.onStop()
        assertEquals(OutputHold.Action.None, stopHold.release(stopEpoch))
        assertFalse(stopHold.hold(stopHold.epoch))
    }

    @Test fun interruptDuringHoldFlushesBeforeAnyPlayAndInvalidatesStaleRelease() {
        var clock = 1_000L
        val hold = OutputHold({ clock })
        hold.onStart()
        val ops = mutableListOf<String>()

        val bargeEpoch = hold.epoch
        assertTrue(hold.hold(bargeEpoch))
        interruptOutputTrack(
            hold,
            resume = true,
            pause = { ops += "pause" },
            flush = { ops += "flush" },
            play = { ops += "play" },
        )
        assertEquals(listOf("pause", "flush", "play"), ops)
        assertFalse(hold.held)
        assertFalse(hold.outputPaused)
        assertEquals(OutputHold.Action.None, hold.release(bargeEpoch))

        ops.clear()
        val focusEpoch = hold.epoch
        assertTrue(hold.hold(focusEpoch))
        assertEquals(OutputHold.Action.None, hold.onFocusPaused(true))
        interruptOutputTrack(
            hold,
            resume = true,
            pause = { ops += "pause" },
            flush = { ops += "flush" },
            play = { ops += "play" },
        )
        assertEquals(listOf("pause", "flush"), ops)
        assertTrue(hold.outputPaused)
        assertEquals(OutputHold.Action.Resume, hold.onFocusPaused(false))

        ops.clear()
        val stopEpoch = hold.epoch
        assertTrue(hold.hold(stopEpoch))
        interruptOutputTrack(
            hold,
            resume = false,
            pause = { ops += "pause" },
            flush = { ops += "flush" },
            play = { ops += "play" },
        )
        assertEquals(listOf("pause", "flush"), ops)
        assertFalse(hold.held)
        clock += 500L
        assertEquals(OutputHold.Action.None, hold.checkTimeout())
        assertEquals(OutputHold.Action.None, hold.release(stopEpoch))

        val normalHold = OutputHold({ clock })
        normalHold.onStart()
        val normalEpoch = normalHold.epoch
        assertTrue(normalHold.hold(normalEpoch))
        assertEquals(OutputHold.Action.Resume, normalHold.release(normalEpoch))
        assertFalse(normalHold.held)
    }

    @Test fun overlapIgnoresNoiseEchoAndBackchannelDuringPlaybackButProcessesShortCommandsOnce() {
        var clock = 100L
        val gate = PlaybackOverlap { clock }
        val events = mutableListOf<Triple<String, PlaybackOverlap.Decision, String>>()
        fun drain() = gate.drain { id, decision, text -> events += Triple(id, decision, text) }

        val output = "Сегодня три встречи: в десять, в два и в пять."
        gate.listen("noise", playing = true)
        gate.hold("noise")
        gate.transcribed("noise", "")
        assertFalse(gate.distinctFrom(output))

        gate.listen("echo", playing = true)
        gate.hold("echo")
        gate.transcribed("echo", "Три встречи!")
        assertFalse(gate.distinctFrom(output))

        gate.listen("backchannel", playing = true)
        gate.hold("backchannel")
        gate.transcribed("backchannel", "Угу.")
        assertFalse(gate.distinctFrom(output))

        gate.finished(output)
        assertTrue(drain())
        assertEquals(
            listOf(
                Triple("noise", PlaybackOverlap.Decision.Unclear, ""),
                Triple("echo", PlaybackOverlap.Decision.Echo, "Три встречи!"),
                Triple("backchannel", PlaybackOverlap.Decision.Unclear, "Угу."),
            ),
            events,
        )
        events.clear()

        gate.listen("no", playing = true)
        gate.hold("no")
        gate.transcribed("no", "Нет.")
        assertTrue(gate.distinctFrom(output))
        gate.finished(output)
        assertTrue(drain())
        gate.hold("no")
        assertTrue(drain())
        assertEquals(listOf(Triple("no", PlaybackOverlap.Decision.Owner, "Нет.")), events)
        events.clear()

        gate.listen("stop", playing = true)
        gate.hold("stop")
        gate.transcribed("stop", "Стоп!")
        assertTrue(gate.distinctFrom(output))
        gate.finished(output)
        assertTrue(drain())
        assertEquals(listOf(Triple("stop", PlaybackOverlap.Decision.Owner, "Стоп!")), events)
        events.clear()

        clock += 100L
        gate.finished("Отправить сообщение сейчас?")
        gate.listen("answer", playing = false)
        assertTrue(gate.matches("answer"))
        gate.hold("answer")
        gate.transcribed("answer", "Угу")
        assertTrue(drain())
        assertEquals(listOf(Triple("answer", PlaybackOverlap.Decision.Owner, "Угу")), events)
    }

    @Test fun playbackItemsTrackExactAbsoluteFramesAcrossMultipleItemsAndResponses() {
        val items = linkedMapOf("a" to 0L, "b" to 24_000L, "c" to 72_000L)

        assertEquals(
            listOf(
                PlayedItem("a", 0L, 24_000L, 12_000L),
                PlayedItem("b", 24_000L, 72_000L, 24_000L),
                PlayedItem("c", 72_000L, 96_000L, 72_000L),
            ),
            playedItems(items, 12_000L, 96_000L),
        )

        assertEquals(
            listOf(
                PlayedItem("a", 0L, 24_000L, 24_000L),
                PlayedItem("b", 24_000L, 72_000L, 30_000L),
                PlayedItem("c", 72_000L, 96_000L, 72_000L),
            ),
            playedItems(items, 30_000L, 96_000L),
        )
        assertEquals(listOf("b" to 250L, "c" to 0L), unplayedAudio(items, 30_000L, 96_000L))

        assertEquals(
            listOf(
                PlayedItem("a", 0L, 24_000L, 24_000L),
                PlayedItem("b", 24_000L, 72_000L, 72_000L),
                PlayedItem("c", 72_000L, 96_000L, 96_000L),
            ),
            playedItems(items, 96_000L, 96_000L),
        )
        assertTrue(unplayedAudio(items, 96_000L, 96_000L).isEmpty())

        val secondResponse = linkedMapOf("d" to 96_000L, "e" to 120_000L)
        assertEquals(
            listOf(
                PlayedItem("d", 96_000L, 120_000L, 120_000L),
                PlayedItem("e", 120_000L, 144_000L, 132_000L),
            ),
            playedItems(secondResponse, 132_000L, 144_000L),
        )
    }

    @Test fun playbackItemsMarkAudibleOnlyWhenItemHadAudibleSamplesInPlayedPart() {
        fun pcm(vararg samples: Int): ByteArray = ByteArray(samples.size * 2).also { out ->
            for (i in samples.indices) {
                val value = samples[i]
                out[i * 2] = (value and 255).toByte()
                out[i * 2 + 1] = ((value shr 8) and 255).toByte()
            }
        }

        assertEquals(-1, firstAudibleSample(ByteArray(0)))
        assertEquals(-1, firstAudibleSample(pcm(0, 0, 64, -64)))
        assertEquals(2, firstAudibleSample(pcm(0, 64, 65, 0)))
        assertEquals(1, firstAudibleSample(pcm(-64, -65, 100)))

        val introAndSilent = linkedMapOf("intro" to 0L, "silent" to 24_000L)
        val introOnset = mapOf("intro" to 100L)
        assertEquals(
            listOf(
                PlayedItem("intro", 0L, 24_000L, 24_000L, audible = true),
                PlayedItem("silent", 24_000L, 48_000L, 48_000L, audible = false),
            ),
            playedItems(introAndSilent, 48_000L, 48_000L, introOnset),
        )

        val delayedBody = linkedMapOf("intro" to 0L, "body" to 24_000L)
        val delayedOnsets = mapOf("intro" to 0L, "body" to 30_000L)
        assertEquals(
            listOf(
                PlayedItem("intro", 0L, 24_000L, 0L, audible = false),
                PlayedItem("body", 24_000L, 48_000L, 24_000L, audible = false),
            ),
            playedItems(delayedBody, 0L, 48_000L, delayedOnsets),
        )
        assertEquals(
            listOf(
                PlayedItem("intro", 0L, 24_000L, 1L, audible = true),
                PlayedItem("body", 24_000L, 48_000L, 24_000L, audible = false),
            ),
            playedItems(delayedBody, 1L, 48_000L, delayedOnsets),
        )
        assertEquals(
            listOf(
                PlayedItem("intro", 0L, 24_000L, 24_000L, audible = true),
                PlayedItem("body", 24_000L, 48_000L, 30_000L, audible = false),
            ),
            playedItems(delayedBody, 30_000L, 48_000L, delayedOnsets),
        )
        assertEquals(
            listOf(
                PlayedItem("intro", 0L, 24_000L, 24_000L, audible = true),
                PlayedItem("body", 24_000L, 48_000L, 30_001L, audible = true),
            ),
            playedItems(delayedBody, 30_001L, 48_000L, delayedOnsets),
        )

        val secondResponse = linkedMapOf("d" to 96_000L, "e" to 120_000L)
        val tailOnset = mapOf("e" to 143_999L)
        assertEquals(
            listOf(
                PlayedItem("d", 96_000L, 120_000L, 120_000L, audible = false),
                PlayedItem("e", 120_000L, 144_000L, 143_999L, audible = false),
            ),
            playedItems(secondResponse, 143_999L, 144_000L, tailOnset),
        )
        assertEquals(
            listOf(
                PlayedItem("d", 96_000L, 120_000L, 120_000L, audible = false),
                PlayedItem("e", 120_000L, 144_000L, 144_000L, audible = true),
            ),
            playedItems(secondResponse, 144_000L, 144_000L, tailOnset),
        )

        val outOfRange = mapOf("intro" to 24_000L, "body" to 10L)
        assertEquals(
            listOf(
                PlayedItem("intro", 0L, 24_000L, 24_000L, audible = false),
                PlayedItem("body", 24_000L, 48_000L, 48_000L, audible = false),
            ),
            playedItems(delayedBody, 48_000L, 48_000L, outOfRange),
        )
    }

    @Test fun finalTextRequiresSubstantiveFinalTranscriptConfirmedByResponseDone() {
        val reply = SpokenReply()
        fun delta(id: String, value: String) = JSONObject().put("item_id", id).put("delta", value)
        fun done(id: String, value: String) = JSONObject().put("item_id", id).put("transcript", value)
        fun message(id: String, phase: String? = null, status: String? = null, transcript: String? = null) =
            JSONObject().put("type", "message").put("id", id).apply {
                if (phase != null) put("phase", phase)
                if (status != null) put("status", status)
                if (transcript != null) {
                    put("content", JSONArray().put(JSONObject().put("type", "output_audio").put("transcript", transcript)))
                }
            }

        reply.accept(delta("a", "Секунду"), done = false)
        reply.accept(delta("b", "Готово"), done = false)
        assertNull(reply.finalText("a"))
        assertNull(reply.finalText("b"))

        reply.accept(done("a", "Секунду."), done = true)
        reply.accept(done("b", "Встреча в пять."), done = true)
        assertNull(reply.finalText("a"))
        assertNull(reply.finalText("b"))

        reply.finish(
            JSONObject().put("status", "completed").put(
                "output",
                JSONArray().put(message("a", phase = "commentary")).put(message("b", phase = "final_answer")),
            ),
        )
        assertNull(reply.finalText("a"))
        assertEquals("Встреча в пять.", reply.finalText("b"))
        assertNull(reply.finalText("missing"))
        assertNull(reply.finalText(""))

        reply.clear()
        reply.finish(
            JSONObject().put("status", "completed").put(
                "output",
                JSONArray().put(message("late", phase = "final_answer")),
            ),
        )
        assertNull(reply.finalText("late"))
        reply.accept(done("late", "Поздний транскрипт."), done = true)
        assertEquals("Поздний транскрипт.", reply.finalText("late"))

        reply.clear()
        reply.accept(delta("inline", "Из response"), done = false)
        reply.finish(
            JSONObject().put("status", "completed").put(
                "output",
                JSONArray().put(message("inline", transcript = "Из response.done.")),
            ),
        )
        assertEquals("Из response.done.", reply.finalText("inline"))
        assertEquals("Из response.done.", reply.text)

        reply.clear()
        reply.accept(done("ok", "Первая часть."), done = true)
        reply.accept(done("cut", "Обрыв."), done = true)
        reply.finish(
            JSONObject().put("status", "cancelled").put(
                "output",
                JSONArray()
                    .put(message("ok", phase = "final_answer", status = "completed"))
                    .put(message("cut", phase = "final_answer", status = "incomplete")),
            ),
        )
        assertEquals("Первая часть.", reply.finalText("ok"))
        assertNull(reply.finalText("cut"))

        reply.clear()
        reply.accept(JSONObject().put("item_id", "null_t").put("transcript", JSONObject.NULL), done = true)
        reply.finish(JSONObject().put("status", "completed").put("output", JSONArray().put(message("null_t"))))
        assertNull(reply.finalText("null_t"))

        reply.clear()
        reply.accept(done("fail", "Ответ."), done = true)
        reply.finish(JSONObject().put("status", "failed").put("output", JSONArray().put(message("fail", status = "completed"))))
        assertNull(reply.finalText("fail"))
    }

    @Test fun readingMatchAllowsUnambiguousRussianNumbersAndDatesWhileGuardingSemantics() {
        fun ok(expected: String, actual: String) = assertTrue("$expected == $actual", ReadingPart("t", expected).matches(actual))
        fun no(expected: String, actual: String) = assertFalse("$expected != $actual", ReadingPart("t", expected).matches(actual))

        ok("Осталось 25 минут.", "Осталось двадцать пять минут")
        ok("Встреча 5 марта.", "Встреча пятое марта.")
        ok("Перенесли на 5 марта.", "Перенесли на пятого марта")
        ok("Срок до 5-го марта.", "Срок до пятого марта.")
        ok("Дата: 5 марта 2026 года.", "Дата пятое марта две тысячи двадцать шестого года")
        ok("Дата 05.03.2026.", "Дата пятое марта две тысячи двадцать шестого года.")
        ok("В 2026 году всё готово.", "В две тысячи двадцать шестом году все готово.")
        ok("Баланс 100₽.", "Баланс сто рублей.")
        ok("Скидка 15%.", "Скидка пятнадцать процентов.")
        ok("Температура -5 градусов.", "Температура минус пять градусов.")
        ok("Поправка +3 градуса.", "Поправка плюс три градуса.")
        ok("Курс 1.5.", "Курс 1,5")
        ok("Остаток -12.50₽.", "Остаток минус 12,50 рублей.")
        ok("Код 007 подтверждён.", "Код 007 подтвержден")
        ok("Сумма 2500 рублей.", "Сумма две тысячи пятьсот рублей.")

        no("Температура -5 градусов.", "Температура 5 градусов.")
        no("Температура -5 градусов.", "Температура плюс пять градусов.")
        no("Поправка +5.", "Поправка 5.")
        no("Курс 1.5.", "Курс 15.")
        no("Курс 1.5.", "Курс 1.6.")
        no("Курс 1.5.", "Курс 1.")
        no("Доля 1/2.", "Доля 12.")
        no("Доля 1/2.", "Доля 1/3.")
        no("Баланс 100₽.", "Баланс 200₽.")
        no("Баланс 100₽.", "Баланс 100$.")
        no("Баланс 100₽.", "Баланс сто долларов.")
        no("Баланс 100₽.", "Баланс сто.")
        no("Скидка 15%.", "Скидка пятнадцать.")
        no("Вес 10 кг.", "Вес 10 г.")
        no("Температура 20°C.", "Температура 20°F.")
        no("Температура 20°C.", "Температура 20.")
        no("Дата 5 марта 2026 года.", "Дата пятое марта две тысячи двадцать пятого года.")
        no("Дата 5 марта 2026 года.", "Дата пятое марта.")
        no("Дата 5 марта.", "Дата пятое марта две тысячи двадцать шестого года.")
        no("Дата 5 марта.", "Дата шестое марта.")
        no("Дата 5 марта.", "Дата пятое апреля.")
        no("Счёт не оплачен.", "Счёт оплачен.")
        no("Без комиссии.", "С комиссией.")
        no("Код 05.", "Код 5.")
        no("Код 007.", "Код семь.")
        no("Код 007.", "Код 07.")
        no("Числа 25 и 30.", "Числа 30 и 25.")
        no("Значение 05.03.", "Значение пятое марта.")
        no("Пара яблок.", "2 яблока.")
        no("Коды 100, 25.", "Коды сто двадцать пять.")
        no("Встреча 5 марта в пять.", "Встреча 5 марта")
    }

    @Test fun readingMatchPreservesSpacedSignsAndSignificantUnitSymbols() {
        fun ok(expected: String, actual: String) = assertTrue("$expected == $actual", ReadingPart("t", expected).matches(actual))
        fun no(expected: String, actual: String) = assertFalse("$expected != $actual", ReadingPart("t", expected).matches(actual))

        no("Температура − 5 градусов.", "Температура 5 градусов.")
        no("Температура - 5 градусов.", "Температура 5 градусов.")
        no("Температура – 5 градусов.", "Температура 5 градусов.")
        no("Температура −\u00A05 градусов.", "Температура 5 градусов.")
        no("Температура − пять градусов.", "Температура пять градусов.")
        no("Поправка + 5 градусов.", "Поправка 5 градусов.")
        no("Поправка + пять градусов.", "Поправка пять градусов.")
        no("Разница 10 − 5.", "Разница 10 5.")
        no("Разница 10 - 5.", "Разница 10 5.")
        no("Разница 10- 5.", "Разница 10 5.")
        no("Значение t=-5.", "Значение t=5.")
        no("Остаток − 12.50₽.", "Остаток 12.50₽.")
        ok("Температура − 5 градусов.", "Температура минус пять градусов.")
        ok("Температура - 5 градусов.", "Температура -5 градусов.")
        ok("Температура −\u00A05 градусов.", "Температура минус 5 градусов.")
        ok("Температура − пять градусов.", "Температура минус пять градусов.")
        ok("Поправка + 3 градуса.", "Поправка плюс три градуса.")
        ok("Поправка + три градуса.", "Поправка +3 градуса.")
        ok("Остаток − 12.50₽.", "Остаток минус 12,50 рублей.")
        ok("Баланс — 100 рублей.", "Баланс 100 рублей.")
        no("Коды сто — двадцать пять.", "Коды сто двадцать пять.")
        ok("Модель GPT-4 готова.", "Модель GPT 4 готова.")

        no("Площадь 10 м².", "Площадь 10 м³.")
        no("Площадь 10 м².", "Площадь 10 м.")
        ok("Площадь 25 м².", "Площадь двадцать пять м².")
        no("Площадь 10 ㎡.", "Площадь 10 ㎥.")
        no("Ускорение 9.8 м/с².", "Ускорение 9.8 м/с.")
        no("Скорость 10 м·с⁻¹.", "Скорость 10 м·с¹.")
        no("Скорость 10 м·с⁻¹.", "Скорость 10 м·с.")
        no("Газ O₂.", "Газ O₃.")
        no("Газ O₂.", "Газ O.")
        no("Доля ½.", "Доля ¼.")
        no("Доля 1 / 2.", "Доля 1 2.")
        ok("Доля 1 / 2.", "Доля 1/2.")
        no("Промилле 5‰.", "Промилле 5%.")
        no("Промилле 5‰.", "Промилле 5.")
        no("Угол 5′.", "Угол 5″.")
        no("Температура 20℃.", "Температура 20℉.")
        no("Температура 20℃.", "Температура 20.")
        ok("Температура 20℃.", "Температура 20°C.")
        no("Погрешность ±2%.", "Погрешность 2%.")
        no("Погрешность ±2%.", "Погрешность +2%.")
        no("Лимит ≤ 10.", "Лимит ≥ 10.")
        no("Лимит ≤ 10.", "Лимит 10.")
        no("Размер 10 × 5.", "Размер 10 ÷ 5.")
        no("Размер 10 × 5.", "Размер 10 5.")
        no("Степень 2^3.", "Степень 2 3.")
        no("Код 10 != 5.", "Код 10 = 5.")
        no("Сумма 100₹.", "Сумма 100₩.")
        no("Сумма 100₹.", "Сумма 100.")
        no("Пункт § 5.", "Пункт 5.")
        ok("Готово! 🪶", "Готово!")
    }

    @Test fun naturalSplittingPreservesTextBoundariesAndResumeNeverSkipsOnMismatchOrCut() {
        val shortFirst = "Короткая первая фраза. "
        val longSecond = "Второе предложение длиннее обычного, но оно спокойно помещается целиком в один фрагмент, если первую фразу отделить на её границе, а не резать второе предложение посередине без всякого смысла, потому что слушателю важно слышать целую мысль до конца, а не оборванный кусок текста, который совсем неудобно воспринимать на слух в живом разговоре."
        val twoSentences = requireNotNull(CallText.create(shortFirst + longSecond))
        val chunk1 = twoSentences.next(0)
        assertEquals(shortFirst, chunk1)
        assertEquals(longSecond, twoSentences.next(chunk1.length))

        val abbrev = "Совещание состоялось в г. Москва и продолжилось " +
            "на следующем этапе обсуждения без точек внутри текста ".repeat(6)
        val abbrevText = requireNotNull(CallText.create(abbrev))
        val abbrevChunk = abbrevText.next(0)
        assertFalse(abbrevChunk.trimEnd().endsWith("г."))
        assertTrue(abbrevChunk.length > 120)
        assertTrue(abbrevChunk.length <= 360)

        val longClause = "Очень длинное предложение без точек в начале " +
            "проверяет перенос по безопасному знаку препинания в середине текста ".repeat(3) +
            "и фиксирует итог, а вторая часть длинного предложения продолжает объяснение деталей и заканчивается здесь без лишних разрывов."
        val clauseText = requireNotNull(CallText.create(longClause))
        val clauseChunk = clauseText.next(0)
        assertTrue(clauseChunk.length <= 360)
        assertTrue(clauseChunk.trimEnd().endsWith(","))

        val trailingEmoji = requireNotNull(CallText.create("Фрагмент один. ".repeat(24) + "🪶"))
        val firstPart = trailingEmoji.next(0)
        val secondPart = trailingEmoji.next(firstPart.length)
        assertEquals(trailingEmoji.size, firstPart.length + secondPart.length)
        assertTrue(ReadingPart("emoji", secondPart).matches(secondPart))

        val readings = CallReadings()
        val story = "Встреча 5 марта на 25 минут. Сумма 100₽ без комиссии. Код 007."
        readings.add("story", requireNotNull(CallText.create(story)))
        val first = requireNotNull(readings.begin())
        assertFalse(readings.finish(played = true, transcript = "Встреча пятое марта на двадцать пять минут. Сумма 200 рублей без комиссии. Код 007."))
        assertFalse(readings.ready)
        assertEquals("resumed", readings.control("story", "resume"))
        val retry = requireNotNull(readings.begin())
        assertEquals(first.text, retry.text)
        assertFalse(readings.finish(played = false, transcript = "Встреча пятое марта на двадцать пять минут."))
        assertEquals("resumed", readings.control("story", "resume"))
        val finalAttempt = requireNotNull(readings.begin())
        assertEquals(first.text, finalAttempt.text)
        assertTrue(readings.finish(played = true, transcript = "Встреча пятое марта на двадцать пять минут. Сумма сто рублей без комиссии. Код 007."))
        assertFalse(readings.ready)
    }
}
