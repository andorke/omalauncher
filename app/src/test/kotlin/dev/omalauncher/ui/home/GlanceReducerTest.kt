package dev.omalauncher.ui.home

import dev.omalauncher.widgets.runtime.OngoingItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlanceReducerTest {
    @Test fun ongoingNotificationsAreExcludedFromGlanceAndPriorityOrderHolds() {
        val now = 1_700_000_000_000L
        val items =
            GlanceReducer.reduce(
                nowMs = now,
                events =
                    listOf(
                        CalEvent("Синк GigaDude", now + 15 * 60_000L, "andorkke@gmail.com"),
                        CalEvent("Ревью дизайна", now + 120 * 60_000L, "andorkke@gmail.com"),
                    ),
                ongoing = listOf(OngoingItem("k1", "YandexGo", "Белый Geely", "Через 4 мин")),
                nextAlarmMs = now + 7 * 3600_000L,
                airpods = AirPodsSnap(connected = true, anc = true, left = 92, right = 94),
                weather = GlanceWeather(2, WxKind.Cloud, "Москва · дождь в 19:00", now),
            )
        assertTrue(items.none { it.kind is GlanceKind.LiveActivity })
        assertEquals("Синк GigaDude", items[0].headline)
        assertEquals("in 15m", items[0].meta)
        assertFalse(items[0].tag.contains("@"))
        assertTrue(items[0].kind is GlanceKind.MeetingSoon)
        assertTrue(items[0].urgent)
        assertEquals("+2°", items[0].tempLabel)
        assertEquals("AIRPODS", items[1].tag)
        assertTrue(items[2].kind is GlanceKind.MeetingLater)
        assertEquals(GlanceKind.Alarm, items[3].kind)
        assertEquals(GlanceKind.Weather, items[4].kind)
    }

    @Test fun formatChipProducesCompactDisplayForEveryGlanceKind() {
        val torch =
            GlanceReducer.formatChip(
                GlanceItem("Фонарик", "Фонарик включён", "+18°", WxKind.Sun, urgent = true, kind = GlanceKind.Torch),
                minUnit = "м",
            )
        assertEquals(GlanceChipIcon.UrgentDot, torch.icon)
        assertEquals("Фонарик", torch.lead)
        assertEquals("", torch.primary)
        assertTrue(torch.urgent)

        val soon =
            GlanceReducer.formatChip(
                GlanceItem("СЕГОДНЯ", "Синк GigaDude", "+18°", WxKind.Sun, urgent = true, meta = "через 14 мин", kind = GlanceKind.MeetingSoon(14)),
                minUnit = "м",
            )
        assertEquals(GlanceChipIcon.UrgentDot, soon.icon)
        assertEquals("14м", soon.lead)
        assertEquals("Синк GigaDude", soon.primary)

        val nowMeeting =
            GlanceReducer.formatChip(
                GlanceItem("СЕГОДНЯ", "Синк", null, WxKind.Cloud, urgent = true, meta = "сейчас", kind = GlanceKind.MeetingSoon(0)),
                minUnit = "м",
            )
        assertEquals("сейчас", nowMeeting.lead)

        val later =
            GlanceReducer.formatChip(
                GlanceItem("СЕГОДНЯ", "Синк", "+18°", WxKind.Sun, urgent = false, meta = "15:00", kind = GlanceKind.MeetingLater("15:00")),
            )
        assertEquals(GlanceChipIcon.CalmDot, later.icon)
        assertEquals("15:00", later.lead)
        assertEquals("Синк", later.primary)

        val airpods =
            GlanceReducer.formatChip(
                GlanceItem("AIRPODS", "ANC · L 92% R 94%", null, WxKind.Cloud, urgent = false, kind = GlanceKind.AirPods),
            )
        assertEquals("92%", airpods.lead)
        assertEquals("ANC", airpods.primary)

        val alarm =
            GlanceReducer.formatChip(
                GlanceItem("БУДИЛЬНИК", "БУДИЛЬНИК · 07:30", null, WxKind.Cloud, urgent = false, meta = "07:30", kind = GlanceKind.Alarm),
            )
        assertEquals(GlanceChipIcon.Alarm, alarm.icon)
        assertEquals("07:30", alarm.lead)
        assertEquals("", alarm.primary)

        val weather =
            GlanceReducer.formatChip(
                GlanceItem("ПОГОДА", "+18° · Sun", "+18°", WxKind.Sun, urgent = false, kind = GlanceKind.Weather),
            )
        assertEquals(GlanceChipIcon.Weather, weather.icon)
        assertEquals("+18°", weather.lead)
        assertEquals(WxKind.Sun, weather.wx)

        val clearWithTemp =
            GlanceReducer.formatChip(
                GlanceItem("СЕГОДНЯ", "чт, 10 дек", "+12°", WxKind.Rain, urgent = false, kind = GlanceKind.ClearDay),
            )
        assertEquals(GlanceChipIcon.Weather, clearWithTemp.icon)
        assertEquals("+12°", clearWithTemp.lead)
        assertEquals("чт, 10 дек", clearWithTemp.primary)
    }
}
