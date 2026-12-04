package dev.omalauncher.ui.home

import dev.omalauncher.widgets.runtime.OngoingItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlanceReducerTest {
    @Test fun priorityOrderPutsUrgentOngoingAboveSoonMeetingAboveAirPodsAboveWeather() {
        val now = 1_700_000_000_000L
        val items =
            GlanceReducer.reduce(
                nowMs = now,
                events = listOf(CalEvent("Синк GigaDude", now + 15 * 60_000L, "andorkke@gmail.com")),
                ongoing = listOf(OngoingItem("k1", "YandexGo", "Белый Geely", "Через 4 мин")),
                nextAlarmMs = now + 7 * 3600_000L,
                airpods = AirPodsSnap(connected = true, anc = true, left = 92, right = 94),
                weather = GlanceWeather(2, WxKind.Cloud, "Москва · дождь в 19:00", now),
            )
        assertEquals("YANDEXGO", items[0].tag)
        assertEquals("Синк GigaDude", items[1].headline)
        assertEquals("in 15m", items[1].meta)
        assertFalse(items[1].tag.contains("@"))
        assertTrue(items[1].kind is GlanceKind.MeetingSoon)
        assertEquals("AIRPODS", items[2].tag)
        assertEquals("+2°", items[0].tempLabel)
        assertTrue(items[0].urgent)
    }
}
