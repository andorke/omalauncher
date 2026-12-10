package dev.omalauncher.ui.home

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R
import dev.omalauncher.net.openHttp
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.widgets.WidgetServices
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.runtime.OngoingItem
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.PhoneLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class WxKind { Sun, Cloud, Rain, Snow, Storm }

data class CalEvent(
    val title: String,
    val startMs: Long,
    val calendar: String = "",
    val allDay: Boolean = false,
)

data class AirPodsSnap(
    val connected: Boolean,
    val anc: Boolean = false,
    val left: Int? = null,
    val right: Int? = null,
)

data class GlanceWeather(
    val tempC: Int,
    val kind: WxKind,
    val summary: String,
    val updatedAtMs: Long,
)

sealed interface GlanceKind {
    data object Torch : GlanceKind

    data class LiveActivity(
        val app: String,
    ) : GlanceKind

    data class MeetingSoon(
        val inMinutes: Int,
    ) : GlanceKind

    data object AirPods : GlanceKind

    data class MeetingLater(
        val timeLabel: String,
    ) : GlanceKind

    data object Alarm : GlanceKind

    data object Weather : GlanceKind

    data object ClearDay : GlanceKind
}

data class GlanceItem(
    val tag: String,
    val headline: String,
    val tempLabel: String?,
    val wx: WxKind,
    val urgent: Boolean,
    val meta: String? = null,
    val kind: GlanceKind = GlanceKind.ClearDay,
)

enum class GlanceChipIcon {
    UrgentDot,
    CalmDot,
    Weather,
    Alarm,
}

data class GlanceChipDisplay(
    val icon: GlanceChipIcon,
    val lead: String? = null,
    val primary: String = "",
    val wx: WxKind = WxKind.Cloud,
    val urgent: Boolean = false,
)

object GlanceReducer {
    private const val SOON_MEETING_MS = 45 * 60_000L
    private const val SOON_ALARM_MS = 12 * 3600_000L
    private val BATTERY_PCT = Regex("""\d+%""")

    fun formatTemp(tempC: Int): String = if (tempC > 0) "+${tempC}°" else "${tempC}°"

    fun formatChip(
        item: GlanceItem,
        minUnit: String = "m",
    ): GlanceChipDisplay =
        when (val kind = item.kind) {
            GlanceKind.Torch ->
                GlanceChipDisplay(
                    icon = GlanceChipIcon.UrgentDot,
                    lead = item.tag,
                    urgent = true,
                )

            is GlanceKind.MeetingSoon ->
                GlanceChipDisplay(
                    icon = if (item.urgent) GlanceChipIcon.UrgentDot else GlanceChipIcon.CalmDot,
                    lead = if (kind.inMinutes <= 0) item.meta else "${kind.inMinutes}$minUnit",
                    primary = item.headline,
                    urgent = item.urgent,
                )

            is GlanceKind.MeetingLater ->
                GlanceChipDisplay(
                    icon = GlanceChipIcon.CalmDot,
                    lead = kind.timeLabel,
                    primary = item.headline,
                    urgent = false,
                )

            GlanceKind.AirPods -> {
                val pct = BATTERY_PCT.find(item.headline)?.value
                if (pct != null) {
                    GlanceChipDisplay(
                        icon = GlanceChipIcon.CalmDot,
                        lead = pct,
                        primary = if (item.headline.startsWith("ANC")) "ANC" else item.tag,
                        urgent = false,
                    )
                } else {
                    GlanceChipDisplay(
                        icon = GlanceChipIcon.CalmDot,
                        primary = item.headline,
                        urgent = false,
                    )
                }
            }

            GlanceKind.Alarm ->
                GlanceChipDisplay(
                    icon = GlanceChipIcon.Alarm,
                    lead = item.meta,
                    primary = if (item.meta.isNullOrBlank()) item.headline else "",
                    urgent = false,
                )

            GlanceKind.Weather ->
                GlanceChipDisplay(
                    icon = GlanceChipIcon.Weather,
                    lead = item.tempLabel ?: item.headline,
                    wx = item.wx,
                    urgent = false,
                )

            GlanceKind.ClearDay ->
                if (item.tempLabel != null) {
                    GlanceChipDisplay(
                        icon = GlanceChipIcon.Weather,
                        lead = item.tempLabel,
                        primary = item.headline,
                        wx = item.wx,
                        urgent = false,
                    )
                } else {
                    GlanceChipDisplay(
                        icon = GlanceChipIcon.CalmDot,
                        primary = item.headline,
                        urgent = false,
                    )
                }

            is GlanceKind.LiveActivity ->
                GlanceChipDisplay(
                    icon = if (item.urgent) GlanceChipIcon.UrgentDot else GlanceChipIcon.CalmDot,
                    primary = item.headline,
                    urgent = item.urgent,
                )
        }

    fun wmoToKind(code: Int): WxKind =
        when (code) {
            0, 1 -> WxKind.Sun
            in 2..48 -> WxKind.Cloud
            in 51..67, in 80..82 -> WxKind.Rain
            in 71..77, 85, 86 -> WxKind.Snow
            in 95..99 -> WxKind.Storm
            else -> WxKind.Cloud
        }

    fun reduce(
        nowMs: Long,
        events: List<CalEvent>,
        ongoing: List<OngoingItem> = emptyList(),
        nextAlarmMs: Long?,
        airpods: AirPodsSnap?,
        weather: GlanceWeather?,
        torchOn: Boolean = false,
        torchLabel: String = "TORCH",
        torchHeadline: String = "Flashlight on",
        todayLabel: String = "TODAY",
        alarmLabel: String = "ALARM",
        weatherLabel: String = "WEATHER",
        airpodsLabel: String = "AIRPODS",
        clearLabel: String = "All clear today",
        nowLabel: String = "now",
        inMinutes: (Int) -> String = { "in ${it}m" },
    ): List<GlanceItem> {
        val temp = weather?.let { formatTemp(it.tempC) }
        val wx = weather?.kind ?: WxKind.Cloud
        val out = ArrayList<GlanceItem>()

        if (torchOn) {
            out +=
                GlanceItem(
                    tag = torchLabel,
                    headline = torchHeadline,
                    tempLabel = temp,
                    wx = wx,
                    urgent = true,
                    kind = GlanceKind.Torch,
                )
        }

        val upcoming = events.filter { !it.allDay && it.startMs >= nowMs - 10 * 60_000L }.sortedBy { it.startMs }
        val soon = upcoming.firstOrNull { it.startMs - nowMs <= SOON_MEETING_MS }
        if (soon != null) {
            val diffMin = ((soon.startMs - nowMs) / 60_000L).toInt()
            val whenText = if (diffMin <= 0) nowLabel else inMinutes(diffMin)
            out +=
                GlanceItem(
                    tag = todayLabel,
                    headline = soon.title,
                    tempLabel = temp,
                    wx = wx,
                    urgent = diffMin <= 15,
                    meta = whenText,
                    kind = GlanceKind.MeetingSoon(diffMin),
                )
        }

        if (airpods != null && airpods.connected) {
            val bat =
                listOfNotNull(
                    airpods.left?.let { "L $it%" },
                    airpods.right?.let { "R $it%" },
                ).joinToString(" ")
            val anc = if (airpods.anc) "ANC" else ""
            val line = listOf(anc, bat).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { airpodsLabel }
            out += GlanceItem(tag = airpodsLabel, headline = line, tempLabel = temp, wx = wx, urgent = false, meta = airpodsLabel, kind = GlanceKind.AirPods)
        }

        val later = upcoming.firstOrNull { it != soon }
        if (later != null) {
            val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(later.startMs))
            out +=
                GlanceItem(
                    tag = todayLabel,
                    headline = later.title,
                    tempLabel = temp,
                    wx = wx,
                    urgent = false,
                    meta = hm,
                    kind = GlanceKind.MeetingLater(hm),
                )
        }

        if (nextAlarmMs != null && nextAlarmMs in nowMs..(nowMs + SOON_ALARM_MS)) {
            val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nextAlarmMs))
            out += GlanceItem(tag = alarmLabel, headline = "$alarmLabel · $hm", tempLabel = temp, wx = wx, urgent = false, meta = hm, kind = GlanceKind.Alarm)
        }

        if (weather != null) {
            out +=
                GlanceItem(
                    tag = weatherLabel,
                    headline = weather.summary.ifBlank { formatTemp(weather.tempC) },
                    tempLabel = temp,
                    wx = wx,
                    urgent = false,
                    kind = GlanceKind.Weather,
                )
        }

        if (out.isEmpty()) {
            val dateLine = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(nowMs))
            out +=
                GlanceItem(
                    tag = todayLabel,
                    headline = dateLine,
                    tempLabel = temp,
                    wx = wx,
                    urgent = false,
                    meta = clearLabel,
                    kind = GlanceKind.ClearDay,
                )
        }
        return out
    }
}

@Stable
class GlanceStore(
    private val context: Context,
    private val calendar: PhoneCalendar,
    private val location: PhoneLocation,
    private val services: WidgetServices,
    private val scope: CoroutineScope,
) {
    private val cacheFile = File(context.filesDir, "glance/weather.json")

    private var events: List<CalEvent> = emptyList()
    private var nextAlarmMs: Long? = null
    private var airpods: AirPodsSnap? = null
    private var weather: GlanceWeather? = readCachedWeather()

    var torchOn by mutableStateOf(false)
        private set

    var torchSinceMs by mutableStateOf(0L)
        private set

    var items by mutableStateOf(reduceNow())
        private set

    var activeIndex by mutableIntStateOf(0)
        private set

    fun toggleTorch() {
        services.modes.torch(Str("toggle"))
    }

    private var visible = false
    private var jobs: List<Job> = emptyList()

    fun activeItem(): GlanceItem = items.getOrElse(activeIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.first() }

    fun cycle() {
        if (items.size <= 1) return
        activeIndex = (activeIndex + 1) % items.size
    }

    fun setVisible(nowVisible: Boolean) {
        val active = nowVisible && LauncherStyle.agentDeck
        if (active == visible) return
        visible = active
        if (!active) {
            jobs.forEach { it.cancel() }
            jobs = emptyList()
            return
        }
        jobs =
            listOf(
                scope.launch {
                    calendar.updates().collectLatest { v ->
                        events = parseEvents(v)
                        refresh()
                    }
                },
                scope.launch {
                    services.alarm.updates().collectLatest { v ->
                        val sec = ((v as? Obj)?.fields?.get("time") as? Num)?.v
                        nextAlarmMs = sec?.let { (it * 1000.0).toLong() }
                        refresh()
                    }
                },
                scope.launch {
                    services.airpods.updates().collectLatest { v ->
                        airpods = parseAirPods(v)
                        refresh()
                    }
                },
                scope.launch {
                    services.modes.updates().collectLatest { v ->
                        val nextTorch = ((v as? Obj)?.fields?.get("torch") as? Bool)?.v == true
                        if (nextTorch != torchOn) {
                            torchOn = nextTorch
                            torchSinceMs = if (nextTorch) System.currentTimeMillis() else 0L
                            refresh()
                        }
                    }
                },
                scope.launch {
                    location.updates().collectLatest { v ->
                        val obj = v as? Obj ?: return@collectLatest
                        val lat = (obj.fields["lat"] as? Num)?.v ?: return@collectLatest
                        val lon = (obj.fields["lon"] as? Num)?.v ?: return@collectLatest
                        maybeFetchWeather(lat, lon)
                    }
                },
            )
    }

    private fun refresh() {
        items = reduceNow()
        if (activeIndex >= items.size) activeIndex = 0
    }

    private fun reduceNow(): List<GlanceItem> =
        GlanceReducer.reduce(
            nowMs = System.currentTimeMillis(),
            events = events,
            ongoing = emptyList(),
            nextAlarmMs = nextAlarmMs,
            airpods = airpods,
            weather = weather,
            torchOn = torchOn,
            torchLabel = context.getString(R.string.qs_torch),
            torchHeadline = context.getString(R.string.deck_glance_torch_on),
            todayLabel = context.getString(R.string.deck_glance_today),
            alarmLabel = context.getString(R.string.deck_glance_alarm),
            weatherLabel = context.getString(R.string.deck_glance_weather),
            airpodsLabel = context.getString(R.string.deck_glance_airpods),
            clearLabel = context.getString(R.string.deck_glance_clear),
            nowLabel = context.getString(R.string.deck_glance_now),
            inMinutes = { mins -> context.getString(R.string.deck_glance_in_min, mins) },
        )

    private suspend fun maybeFetchWeather(
        lat: Double,
        lon: Double,
    ) {
        val now = System.currentTimeMillis()
        val current = weather
        if (current != null && now - current.updatedAtMs < WEATHER_TTL_MS) return
        val fetched = withContext(Dispatchers.IO) { fetchOpenMeteo(lat, lon, now) } ?: return
        weather = fetched
        withContext(Dispatchers.IO) { writeCachedWeather(fetched) }
        refresh()
    }

    private fun fetchOpenMeteo(
        lat: Double,
        lon: Double,
        nowMs: Long,
    ): GlanceWeather? =
        runCatching {
            val url =
                String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f&current=temperature_2m,weather_code",
                    lat,
                    lon,
                )
            val conn = openHttp(url, connectTimeout = 6_000, readTimeout = 8_000)
            try {
                if (conn.responseCode !in 200..299) return null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val cur = JSONObject(body).optJSONObject("current") ?: return null
                val temp = cur.optDouble("temperature_2m", Double.NaN)
                if (temp.isNaN()) return null
                val code = cur.optInt("weather_code", 3)
                val kind = GlanceReducer.wmoToKind(code)
                val rounded = temp.roundToInt()
                GlanceWeather(
                    tempC = rounded,
                    kind = kind,
                    summary = "${GlanceReducer.formatTemp(rounded)} · ${kind.name}",
                    updatedAtMs = nowMs,
                )
            } finally {
                conn.disconnect()
            }
        }.getOrNull()

    private fun readCachedWeather(): GlanceWeather? =
        runCatching {
            if (!cacheFile.isFile) return null
            val j = JSONObject(cacheFile.readText())
            GlanceWeather(
                tempC = j.getInt("tempC"),
                kind = WxKind.entries.firstOrNull { it.name == j.optString("kind") } ?: WxKind.Cloud,
                summary = j.optString("summary"),
                updatedAtMs = j.optLong("updatedAtMs"),
            )
        }.getOrNull()

    private fun writeCachedWeather(w: GlanceWeather) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(
                JSONObject()
                    .put("tempC", w.tempC)
                    .put("kind", w.kind.name)
                    .put("summary", w.summary)
                    .put("updatedAtMs", w.updatedAtMs)
                    .toString(),
            )
        }
    }

    private fun parseEvents(v: Value): List<CalEvent> {
        val obj = v as? Obj ?: return emptyList()
        val list = obj.fields["events"] as? Lst ?: return emptyList()
        return list.items.mapNotNull { item ->
            val o = item as? Obj ?: return@mapNotNull null
            val title = (o.fields["title"] as? Str)?.v?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val startSec = (o.fields["start"] as? Num)?.v ?: return@mapNotNull null
            val cal = (o.fields["calendar"] as? Str)?.v.orEmpty()
            val allDay = (o.fields["allDay"] as? Bool)?.v == true
            CalEvent(title = title, startMs = (startSec * 1000.0).toLong(), calendar = cal, allDay = allDay)
        }
    }

    private fun parseAirPods(v: Value): AirPodsSnap? {
        val obj = v as? Obj ?: return null
        val connected = (obj.fields["connected"] as? Bool)?.v == true
        if (!connected) return null
        val mode = (obj.fields["mode"] as? Str)?.v.orEmpty()
        val left = (obj.fields["left"] as? Num)?.v?.toInt()
        val right = (obj.fields["right"] as? Num)?.v?.toInt()
        return AirPodsSnap(connected = true, anc = mode == "anc", left = left, right = right)
    }

    companion object {
        private const val WEATHER_TTL_MS = 30 * 60_000L
    }
}
