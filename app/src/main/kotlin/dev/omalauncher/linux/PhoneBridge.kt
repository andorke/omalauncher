package dev.omalauncher.linux

import android.Manifest
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.os.PowerManager
import android.os.StatFs
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.util.Log
import androidx.annotation.AnyThread
import androidx.core.content.FileProvider
import dev.omalauncher.BuildConfig
import dev.omalauncher.PickActivity
import dev.omalauncher.R
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.system.PhoneControlHost
import dev.omalauncher.system.ShizukuHost
import dev.omalauncher.system.ShizukuState
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import dev.omalauncher.system.postLinuxNotification
import dev.omalauncher.ui.files.mimeOf
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.runtime.Aap
import dev.omalauncher.widgets.runtime.MediaListener
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.PhoneLocation
import dev.omalauncher.widgets.runtime.battery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.TimeZone
import kotlin.math.roundToInt

private const val TAG = "phone"

/**
 * Only what the launcher was already allowed: nothing here asks for a permission; a widget's tap does that. A
 * request is a file in the runtime dir's phone/ (<id>.req, the command and its arguments, each ended by a NUL, so a
 * text can span lines), the answer <id>.done: `ok` and then the JSON, or `usage: ...`, `denied: ...` or `error: ...`,
 * which the script tells apart by exit code; like owl-send's inbox. <id>.ack, made as soon as a request is seen,
 * tells the script the launcher is listening, so it waits longer for a slow answer.
 */
class PhoneBridge(
    private val context: Context,
    private val proot: Proot,
    private val location: PhoneLocation,
    private val calendar: PhoneCalendar,
    private val widgets: () -> WidgetEngine,
    private val androidApps: AndroidAppCatalog,
    private val folders: PhoneFolders,
    private val link: () -> ComputerLink,
    private val deviceSync: () -> DeviceSync,
    private val proxyBridge: () -> ProxyBridge,
    private val scope: CoroutineScope,
    private val styleStore: () -> StyleStore? = { null },
    private val assistantTasks: () -> dev.omalauncher.assistant.AssistantTasksBridge? = { null },
    private val deviceControl: DeviceControlHost? = null,
) {
    private val inbox = File(proot.runtimeDir, "phone")
    private val phoneControl = PhoneControlHost(context)
    private val shizuku = ShizukuHost(context)
    private val phoneMcp = PhoneMcpHandler { executeCommand(it) }
    private var observer: FileObserver? = null

    fun managed(): List<Managed> {
        val bin = File(proot.rootfs, "usr/local/bin")
        val files =
            mutableListOf(
                Managed.asset(context, SCRIPT, File(bin, COMMAND), Policy.Owned, executable = true),
                // Agents told about `phone` in 0.20, and AGENTS.md files edited since, still call it that.
                Managed.text(File(bin, OLD_COMMAND), Policy.Owned, executable = true) {
                    "#!/bin/sh\n# omalauncher: phone was the name of omalauncher until 0.20\nexec $COMMAND \"$@\"\n"
                },
                Managed.asset(context, PHONE_MCP_SCRIPT, File(bin, PHONE_MCP_COMMAND), Policy.Owned, executable = true),
            )
        if (shouldInstallDeviceMcp(deviceControl)) {
            files += Managed.asset(context, DEVICE_MCP_SCRIPT, File(bin, DEVICE_MCP_COMMAND), Policy.Owned, executable = true)
        }
        return files
    }

    @AnyThread
    internal suspend fun runOpenUiCommand(
        command: String,
        args: List<String>,
    ): Answer =
        when (command) {
            "airpods" -> airpods(args.getOrNull(0)?.takeIf { it.isNotEmpty() }, args.getOrNull(1))
            "volume" -> volume(args)
            "modes" -> modes(args)
            "proxy" -> proxy(args.getOrNull(0))
            "shizuku.reconnect" -> {
                val state = shizuku.awaitState()
                Answer.Ok(Obj(mapOf("shizuku" to Str(state.name.lowercase()))))
            }
            "share" -> share(args.filter { it.isNotEmpty() })
            "notify" -> notify(args.getOrNull(0).orEmpty(), args.getOrNull(1)?.takeIf { it.isNotEmpty() })
            "launch" -> launchApp(args.getOrNull(0).orEmpty())
            else -> Answer.Denied("blocked command '$command'")
        }

    fun start() {
        if (observer != null) return
        inbox.mkdirs()
        inbox.listFiles()?.forEach { it.delete() }
        observer = observe(inbox, null)
    }

    internal fun callInbox(inbox: File, tools: () -> dev.omalauncher.voice.live.CallInbox): FileObserver {
        check(inbox.mkdirs() || inbox.isDirectory)
        return observe(inbox, tools)
    }

    internal suspend fun callPhone(args: List<String>) = handlePhoneMcp(phoneMcp, args)

    private fun observe(inbox: File, tools: (() -> dev.omalauncher.voice.live.CallInbox)?): FileObserver =
            object : FileObserver(inbox, CLOSE_WRITE or MOVED_TO) {
                override fun onEvent(
                    event: Int,
                    path: String?,
                ) {
                    if (path == null || !path.endsWith(".req") || '/' in path) return
                    val id = path.removeSuffix(".req")
                    runCatching { File(inbox, "$id.ack").createNewFile() }
                    if (tools != null && !id.matches(Regex("[a-zA-Z0-9._-]{1,120}"))) return
                    val target = tools?.invoke()
                    scope.launch { receive(id, inbox, target) }
                }
            }.also { it.startWatching() }

    private suspend fun receive(id: String, inbox: File, tools: dev.omalauncher.voice.live.CallInbox?) {
        val request = File(inbox, "$id.req")
        val args = withContext(Dispatchers.IO) { runCatching { request.readText() }.getOrNull().also { request.delete() } }?.removeSuffix("\u0000")?.split('\u0000') ?: return
        val reply =
            try {
                if (tools != null) tools.handle(args) else when (args[0]) {
                    "phone-mcp" -> withContext(Dispatchers.IO) { handlePhoneMcp(phoneMcp, args.drop(1)) }
                    "device-mcp" -> withContext(Dispatchers.IO) { handleDeviceMcp(deviceControl, args.drop(1)) }
                    "device-mcp-close" -> withContext(Dispatchers.IO) { handleDeviceMcpClose(deviceControl, args.drop(1)) }
                    else -> executeCommand(args)
                }
            } catch (e: Exception) {
                if (tools != null) Answer.Error("voice task failed") else {
                    Log.w(TAG, "phone ${args[0]} failed", e)
                    Answer.Error("${args[0]} failed: ${e.message}")
                }
            }
        val text = reply.text
        withContext(Dispatchers.IO) {
            if (File(inbox, "$id.ack").exists()) runCatching { writeAtomically(File(inbox, "$id.done"), (text + "\n").toByteArray()) }
        }
    }

    internal suspend fun executeCommand(args: List<String>): Answer =
        when (args[0]) {
            "location" -> location()
            "calendar" -> calendar(args.drop(1))
            "battery" -> battery()
            "apps" -> apps()
            "launch" -> launchApp(args.getOrNull(1).orEmpty())
            "url" -> openUrl(args.getOrNull(1).orEmpty())
            "notifications" -> notifications(args.drop(1))
            "sms" -> sms(args.drop(1))
            "calls" -> calls(args.drop(1))
            "contacts" -> withContext(Dispatchers.IO) { contacts(args.drop(1).joinToString(" ").trim()) }
            "clipboard" -> clipboard(args.drop(1))
            "media" -> media(args.getOrNull(1))
            "volume" -> volume(args.drop(1))
            "modes" -> modes(args.drop(1))
            "mascot" -> mascot(args.drop(1))
            "alarm" -> alarm()
            "system" -> systemInfo()
            "ui" -> phoneControl.handle(args.drop(1))
            "shell" -> shizuku.exec(args.drop(1).joinToString(" "))
            "proxy" -> proxy(args.getOrNull(1))
            "share" -> share(args.drop(1).filter { it.isNotEmpty() })
            "version" -> Answer.Ok(Obj(mapOf("version" to Str(BuildConfig.VERSION_NAME), "versionCode" to Num(BuildConfig.VERSION_CODE.toDouble()), "commands" to Lst(COMMANDS.map(::Str)))))
            "notify" -> notify(args.getOrNull(1).orEmpty(), args.getOrNull(2)?.takeIf { it.isNotEmpty() })
            "airpods" -> airpods(args.getOrNull(1)?.takeIf { it.isNotEmpty() }, args.getOrNull(2))
            "folders" -> withContext(Dispatchers.IO) { folders() }
            "ls" -> withContext(Dispatchers.IO) { ls(args.getOrNull(1).orEmpty()) }
            "get" -> withContext(Dispatchers.IO) { get(args.drop(1)) }
            "put" -> withContext(Dispatchers.IO) { put(args.drop(1)) }
            "pick" -> pick(args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: Proot.GUEST_DOWNLOADS)
            "link" -> link().handle(args.drop(1), deviceSync())
            "devices" -> link().devices(args.drop(1), deviceSync())
            "tasks" -> assistantTasks()?.handle(args.drop(1)) ?: Answer.Error("tasks bridge unavailable")
            else -> Answer.Usage("unknown command '${args[0]}'")
        }

    private suspend fun location(): Answer {
        location.recheck()
        val v = location.updates().settle(LOCATION_MS) { !it.flag("granted") || it.flag("available") }
        return when {
            v == null || !v.flag("granted") -> Answer.Denied(NOT_ALLOWED.format("location"))
            !v.flag("available") -> Answer.Error("no location yet; is location on, and the launcher in front?")
            else -> Answer.Ok(v.without("granted", "available"))
        }
    }

    private suspend fun calendar(args: List<String>): Answer {
        if (args.firstOrNull() == "add") return calendarAdd(args)
        val days = args.firstOrNull()
        val n = if (days.isNullOrEmpty()) DAYS else days.toIntOrNull()?.takeIf { it in 1..MAX_DAYS } ?: return Answer.Usage("days: 1 to $MAX_DAYS")
        val events = calendar.read(n, MAX_EVENTS) ?: return Answer.Denied(NOT_ALLOWED.format("calendar"))
        return Answer.Ok(Lst(events))
    }

    private suspend fun calendarAdd(args: List<String>): Answer {
        val req = parseCalendarAdd(args) ?: return Answer.Usage("calendar add <title> <start_sec> <end_sec> [location]")
        if (!context.declares(Manifest.permission.WRITE_CALENDAR)) return Answer.Denied("calendar write is only in the foss build")
        if (!context.hasPermission(Manifest.permission.WRITE_CALENDAR)) return Answer.Denied(NOT_ALLOWED.format("calendar write"))
        val eventId =
            withContext(Dispatchers.IO) {
                val calId = primaryCalendarId() ?: return@withContext null
                val values =
                    ContentValues().apply {
                        put(CalendarContract.Events.CALENDAR_ID, calId)
                        put(CalendarContract.Events.TITLE, req.title)
                        put(CalendarContract.Events.DTSTART, req.startSec * 1000L)
                        put(CalendarContract.Events.DTEND, req.endSec * 1000L)
                        put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                        if (!req.location.isNullOrBlank()) put(CalendarContract.Events.EVENT_LOCATION, req.location)
                    }
                context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)?.lastPathSegment?.toLongOrNull()
            } ?: return Answer.Error("calendar add: no writable calendar")
        return Answer.Ok(Obj(mapOf("id" to Num(eventId.toDouble()), "title" to Str(req.title))))
    }

    private fun primaryCalendarId(): Long? {
        val projection = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        return context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, projection, selection, selectionArgs, null)?.use { c ->
            var fallback: Long? = null
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (c.getInt(1) == 1) return@use id
                if (fallback == null) fallback = id
            }
            fallback
        }
    }

    private suspend fun apps(): Answer {
        val list =
            withContext(Dispatchers.Main) {
                androidApps.apps.map { app ->
                    Obj(
                        mapOf(
                            "package" to Str(app.component.packageName),
                            "activity" to Str(app.component.className),
                            "label" to Str(app.label),
                            "system" to bool(app.system),
                        ),
                    )
                }
            }
        return Answer.Ok(Lst(list))
    }

    private suspend fun launchApp(pkg: String): Answer {
        if (pkg.isBlank()) return Answer.Usage("launch: <package>")
        val match = withContext(Dispatchers.Main) { androidApps.apps.firstOrNull { it.component.packageName == pkg } }
        if (match != null) {
            withContext(Dispatchers.Main) { androidApps.open(match) }
            return Answer.Ok(Obj(mapOf("package" to Str(pkg), "launched" to bool(true))))
        }
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return Answer.Error("launch: no launchable app '$pkg'")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            Answer.Ok(Obj(mapOf("package" to Str(pkg), "launched" to bool(true))))
        } catch (e: ActivityNotFoundException) {
            Answer.Error("launch: cannot open '$pkg'")
        }
    }

    private fun openUrl(uriText: String): Answer {
        if (uriText.isBlank() || !isAllowedUrlScheme(uriText)) return Answer.Usage("url: allowed schemes http, https, tel, mailto, geo, tg, sms")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriText)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            Answer.Ok(Obj(mapOf("url" to Str(uriText), "opened" to bool(true))))
        } catch (e: ActivityNotFoundException) {
            Answer.Error("url: no app for '$uriText'")
        }
    }

    private suspend fun notifications(args: List<String>): Answer {
        val w = widgets()
        if (!w.media.granted || MediaListener.connected == null) return Answer.Denied(NOT_ALLOWED.format("notification access"))
        return when (args.firstOrNull()) {
            null -> Answer.Ok(withContext(Dispatchers.IO) { w.notifications.value() })
            "clear" -> {
                w.notifications.control("clear", null, null)
                Answer.Ok(Obj(mapOf("cleared" to bool(true))))
            }
            "dismiss" -> {
                val key = args.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return Answer.Usage("notifications dismiss <key>")
                w.notifications.control("dismiss", key, null)
                Answer.Ok(Obj(mapOf("dismissed" to Str(key))))
            }
            else -> {
                val limit = args[0].toIntOrNull()?.takeIf { it in 1..200 } ?: return Answer.Usage("notifications [limit|dismiss <key>|clear]")
                val raw = withContext(Dispatchers.IO) { w.notifications.value() } as? Obj ?: return Answer.Ok(Null)
                val items = (raw.fields["items"] as? Lst)?.items?.take(limit).orEmpty()
                Answer.Ok(Obj(raw.fields + ("items" to Lst(items))))
            }
        }
    }

    private suspend fun sms(args: List<String>): Answer {
        val sms = widgets().sms
        return when (args.firstOrNull()) {
            null, "read" -> {
                if (!context.declares(Manifest.permission.READ_SMS)) return Answer.Denied("sms read is only in the foss build")
                if (!context.hasPermission(Manifest.permission.READ_SMS)) return Answer.Denied(NOT_ALLOWED.format("SMS"))
                val limitArg = if (args.firstOrNull() == "read") args.getOrNull(1) else null
                val limit = parseOptionalLimit(limitArg)
                if (limit == -1) return Answer.Usage("sms [read [1-200]|send <to> <text>]")
                sms.recheck()
                val snapshot = sms.updates().settle(BRIDGE_MS) { it.flag("granted") } as? Obj ?: return Answer.Error("sms: unavailable")
                val messages = (snapshot.fields["messages"] as? Lst)?.items.orEmpty()
                val trimmed = if (limit != null) messages.take(limit) else messages
                Answer.Ok(Obj(snapshot.fields + ("messages" to Lst(trimmed))))
            }
            "send" -> {
                val to = args.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return Answer.Usage("sms send <to> <text>")
                val text = args.drop(2).joinToString(" ").trim()
                if (text.isEmpty()) return Answer.Usage("sms send <to> <text>")
                sms.send(Str(to), Str(text))
                Answer.Ok(Obj(mapOf("to" to Str(to), "sent" to bool(true))))
            }
            else -> Answer.Usage("sms [read [limit]|send <to> <text>]")
        }
    }

    private suspend fun calls(args: List<String>): Answer {
        val calls = widgets().calls
        if (args.firstOrNull() == "dial") {
            val number = args.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return Answer.Usage("calls dial <number>")
            calls.call(Str(number))
            return Answer.Ok(Obj(mapOf("number" to Str(number), "dialed" to bool(true))))
        }
        val limit = args.firstOrNull()?.let { it.toIntOrNull()?.takeIf { n -> n in 1..200 } ?: return Answer.Usage("calls [limit|dial <number>]") }
        calls.recheck()
        val snapshot = calls.updates().settle(BRIDGE_MS) { it.flag("granted") } as? Obj ?: return Answer.Error("calls: unavailable")
        if (!snapshot.flag("granted")) return Answer.Denied(NOT_ALLOWED.format("calls"))
        val items = (snapshot.fields["calls"] as? Lst)?.items.orEmpty()
        val trimmed = if (limit != null) items.take(limit) else items
        return Answer.Ok(Obj(snapshot.fields + ("calls" to Lst(trimmed))))
    }

    private fun contacts(query: String): Answer {
        if (!context.hasPermission(Manifest.permission.READ_CONTACTS)) return Answer.Denied(NOT_ALLOWED.format("contacts"))
        val needle = query.lowercase()
        val byId = LinkedHashMap<String, Pair<String, MutableList<String>>>()
        val phoneProjection = arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, phoneProjection, null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1).orEmpty()
                val number = c.getString(2).orEmpty()
                if (needle.isNotEmpty() && !name.lowercase().contains(needle) && !number.lowercase().contains(needle)) continue
                val entry = byId.getOrPut(id) { name to ArrayList() }
                if (number.isNotBlank() && number !in entry.second) entry.second += number
                if (byId.size >= MAX_CONTACTS) break
            }
        }
        val list = byId.values.map { (name, phones) -> Obj(mapOf("name" to Str(name), "phones" to Lst(phones.map(::Str)))) }
        return Answer.Ok(Lst(list))
    }

    private suspend fun clipboard(args: List<String>): Answer =
        withContext(Dispatchers.Main) {
            val manager = context.getSystemService(ClipboardManager::class.java) ?: return@withContext Answer.Error("clipboard: unavailable")
            when (args.firstOrNull()) {
                null, "get" -> {
                    val clip = runCatching { manager.primaryClip }.getOrNull()
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (text == null) Answer.Error("clipboard empty or unavailable in background")
                    else Answer.Ok(Obj(mapOf("text" to Str(text))))
                }
                "set" -> {
                    val text = args.drop(1).joinToString(" ")
                    if (text.isEmpty()) return@withContext Answer.Usage("clipboard set <text>")
                    manager.setPrimaryClip(ClipData.newPlainText("omalauncher", text))
                    Answer.Ok(Obj(mapOf("length" to Num(text.length.toDouble()))))
                }
                else -> Answer.Usage("clipboard [get|set <text>]")
            }
        }

    private fun media(command: String?): Answer {
        val m = widgets().media
        if (!m.granted) return Answer.Denied(NOT_ALLOWED.format("notification access"))
        if (command == null) return Answer.Ok(m.value())
        val mapped =
            when (command) {
                "play", "pause", "toggle", "next" -> command
                "prev", "previous" -> "previous"
                else -> return Answer.Usage("media [play|pause|toggle|next|prev]")
            }
        m.control(mapped)
        return Answer.Ok(m.value())
    }

    private fun volume(args: List<String>): Answer {
        val v = widgets().volume
        if (args.isEmpty()) return Answer.Ok(v.value())
        val (stream, level) = parseVolumeArgs(args) ?: return Answer.Usage("volume [music|media|ring|alarm|notification|call <0-100>]")
        if (stream == "call") {
            val audio = context.getSystemService(AudioManager::class.java) ?: return Answer.Error("volume: audio unavailable")
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
            audio.setStreamVolume(AudioManager.STREAM_VOICE_CALL, (level / 100.0 * max).roundToInt().coerceIn(0, max), 0)
        } else {
            v.control(Num(level.toDouble()), stream)
        }
        return Answer.Ok(v.value())
    }

    private fun modes(args: List<String>): Answer {
        val m = widgets().modes
        if (args.isEmpty()) return Answer.Ok(m.value())
        return when (args[0]) {
            "dnd" -> {
                val toggle = args.getOrNull(1) ?: return Answer.Usage("modes dnd <on|off|priority|alarms|none>")
                if (MediaListener.connected == null) return Answer.Denied(NOT_ALLOWED.format("notification access"))
                m.dnd(argument(toggle)) {}
                Answer.Ok(m.value())
            }
            "torch" -> {
                val toggle = args.getOrNull(1) ?: return Answer.Usage("modes torch <on|off|1-100>")
                m.torch(argument(toggle))
                Answer.Ok(m.value())
            }
            else -> Answer.Usage("modes [dnd on|off|torch on|off]")
        }
    }

    private suspend fun mascot(args: List<String>): Answer {
        val store = styleStore() ?: return Answer.Error("mascot: style store unavailable")
        val next = args.joinToString(" ").trim()
        if (next.isEmpty()) {
            val current = withContext(Dispatchers.Main) { store.style[Style.MASCOT_NAME] }
            return Answer.Ok(Obj(mapOf("name" to Str(current))))
        }
        val clipped = next.take(36)
        withContext(Dispatchers.Main) {
            store.update { it.with(Style.MASCOT_NAME, clipped) }
        }
        return Answer.Ok(Obj(mapOf("name" to Str(clipped))))
    }

    private fun alarm(): Answer = Answer.Ok(widgets().alarm.value())

    private fun proxy(action: String?): Answer =
        when (action) {
            null, "status" -> Answer.Ok(proxyBridge().status())
            "restart" -> {
                proxyBridge().restart()
                Answer.Ok(proxyBridge().status())
            }
            else -> Answer.Usage("proxy [status|restart]")
        }

    private suspend fun systemInfo(): Answer {
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val stat = StatFs(Environment.getDataDirectory().path)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val network =
            when {
                caps == null -> "none"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "other"
            }
        val pm = context.getSystemService(PowerManager::class.java)
        val allFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
        val shizukuState = shizuku.awaitState()
        return Answer.Ok(
            Obj(
                mapOf(
                    "model" to Str("${Build.MANUFACTURER} ${Build.MODEL}".trim()),
                    "android" to Str(Build.VERSION.RELEASE.orEmpty()),
                    "sdk" to Num(Build.VERSION.SDK_INT.toDouble()),
                    "memTotalMb" to Num((mem.totalMem / (1024L * 1024L)).toDouble()),
                    "memAvailMb" to Num((mem.availMem / (1024L * 1024L)).toDouble()),
                    "storageFreeMb" to Num((stat.availableBytes / (1024L * 1024L)).toDouble()),
                    "network" to Str(network),
                    "screenOn" to bool(pm?.isInteractive == true),
                    "allFiles" to bool(allFiles),
                    "accessibility" to bool(phoneControl.enabled()),
                    "shizuku" to bool(shizukuState == ShizukuState.READY),
                    "shizukuState" to Str(shizukuState.wireName),
                ),
            ),
        )
    }

    private fun notify(
        title: String,
        text: String?,
    ): Answer {
        if (title.isBlank()) return Answer.Usage("notify: a title")
        val posted = context.postLinuxNotification(title, text)
        return if (posted) Answer.Ok(null) else Answer.Denied(NO_NOTIFICATIONS)
    }

    private fun battery(): Answer {
        val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val v = battery(context) as Obj
        return Answer.Ok(Obj(v.fields + ("saver" to bool(saver))))
    }

    /** Only files Linux sees, through the launcher's FileProvider, which can't reach the launcher's own. */
    private suspend fun share(paths: List<String>): Answer {
        if (paths.isEmpty()) return Answer.Usage("share: one or more files")
        val uris = ArrayList<Uri>()
        val mimes = HashSet<String>()
        for (path in paths) {
            val file = withContext(Dispatchers.IO) { proot.guestFile(path)?.takeIf { it.isFile } }
            val uri = file?.let { runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", it) }.getOrNull() } ?: return Answer.Error("share: $path can't be handed to Android")
            uris += uri
            mimes += mimeOf(file.name) ?: "*/*"
        }
        val mime = mimes.singleOrNull() ?: mimes.map { it.substringBefore('/') }.toSet().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val send =
            if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }.setType(mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // The apps in the sheet read the uris through the clip, which the chooser passes on.
                .apply { clipData = ClipData.newUri(context.contentResolver, "", uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } } }
        return try {
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            Answer.Ok(null)
        } catch (e: ActivityNotFoundException) {
            Answer.Error("share: no app to share with")
        }
    }

    private fun folders(): Answer = Answer.Ok(Lst(folders.folders().map { Obj(mapOf("name" to Str(it.name))) }))

    private fun ls(path: String): Answer {
        if (path.isEmpty()) return folders()
        val doc = folders.find(path) ?: return noSuch(path)
        val docs = if (doc.isDir) folders.list(doc) else listOf(doc)
        return Answer.Ok(
            Lst(
                docs.map {
                    Obj(mapOf("name" to Str(it.name), "dir" to bool(it.isDir), "size" to Num(it.size.toDouble()), "modified" to Num((it.modified / 1000).toDouble())))
                },
            ),
        )
    }

    private fun get(args: List<String>): Answer {
        if (args.size < 2) return Answer.Usage("get: <folder>/<path>... <linux path>")
        val all = folders.folders()
        val docs = args.dropLast(1).map { folders.find(it, all) ?: return noSuch(it) }
        val dest = proot.guestFs.normalize(args.last())
        val destFile = proot.guestFile(dest) ?: return Answer.Error("get: $dest is out of Linux")
        val into = destFile.isDirectory
        if (docs.size > 1 && !into) return Answer.Usage("get: $dest isn't a folder")
        val written = ArrayList<Value>()
        for (doc in docs) {
            val (file, path) = if (into) File(destFile, doc.name) to proot.guestFs.child(dest, doc.name) else destFile to dest
            if (file.parentFile?.isDirectory != true) return Answer.Error("get: no folder ${dest.substringBeforeLast('/')}")
            folders.copyIn(doc, file)
            written += Str(path)
        }
        return Answer.Ok(Lst(written))
    }

    private fun put(args: List<String>): Answer {
        if (args.size < 2) return Answer.Usage("put: <linux path>... <folder>[/path]")
        val sources = args.dropLast(1).map { p -> (proot.guestFile(p)?.takeIf { it.exists() } ?: return Answer.Error("put: $p can't be read from Linux")) }
        val dest = args.last().trim('/')
        val all = folders.folders()
        val there = folders.find(dest, all)
        val written = ArrayList<Value>()
        if (there?.isDir == true) {
            for (src in sources) written += Str(folders.copyOut(src, there).path)
        } else {
            val parent = dest.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { folders.find(it, all) }
            if (sources.size > 1 || parent == null || !parent.isDir) return noSuch(dest)
            written += Str(folders.copyOut(sources[0], parent, dest.substringAfterLast('/')).path)
        }
        return Answer.Ok(Lst(written))
    }

    private suspend fun pick(dir: String): Answer {
        val into = withContext(Dispatchers.IO) { proot.guestFile(dir)?.takeIf { it.isDirectory || (dir == Proot.GUEST_DOWNLOADS && it.mkdirs()) } } ?: return Answer.Usage("pick: $dir isn't a folder")
        val picked = PickActivity.picked()
        try {
            context.startActivity(Intent(context, PickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            return Answer.Error("pick: no file picker")
        }
        val uris = withTimeoutOrNull(PICK_MS) { picked.await() } ?: emptyList()
        if (uris.isEmpty()) return Answer.Error("nothing picked")
        val paths = withContext(Dispatchers.IO) { uris.map { Str(proot.guestFs.child(dir, folders.copyIn(it, into).name)) } }
        return Answer.Ok(Lst(paths))
    }

    private fun noSuch(path: String): Answer {
        val name = path.trim('/').substringBefore('/')
        return if (folders.folders().none { it.name == name }) {
            Answer.Denied("no phone folder '$name'; `omalauncher folders` lists them, and the launcher's settings (permissions) add one")
        } else {
            Answer.Error("no $path")
        }
    }

    private suspend fun airpods(
        word: String?,
        arg: String?,
    ): Answer {
        if (word != null && word !in CONTROLS) return Answer.Usage("airpods: one of ${CONTROLS.joinToString(", ")}")
        val pods = widgets().airpods
        pods.recheck()
        if (!pods.supported) return Answer.Error("this phone can't link to AirPods (Android 16 QPR3 or later)")
        if (!pods.granted) return Answer.Denied(NOT_ALLOWED.format("Bluetooth"))
        if (!pods.enabled) return Answer.Error("Bluetooth is off")
        val updates = pods.updates()
        val v = updates.settle(AIRPODS_MS) { it.flag("connected") && (it.has("left") || it.has("right") || it.has("headset")) }
        if (v == null || !v.flag("connected")) return Answer.Error("no AirPods connected")
        if (word == null) return Answer.Ok(v.without("supported", "granted"))
        pods.control(word, arg?.takeIf { it.isNotEmpty() }?.let(::argument))
        // A listening mode comes back from the AirPods; the other settings stand as sent at once.
        val after = updates.settle(CONTROL_MS) { it != v } ?: v
        return Answer.Ok(after.without("supported", "granted"))
    }

    internal sealed class Answer(
        val text: String,
    ) {
        class Ok(
            value: Value?,
        ) : Answer("ok" + (value?.let { "\n" + (Json.write(it) ?: "null") } ?: ""))

        class Raw(
            payload: String,
        ) : Answer("ok" + if (payload.isEmpty()) "" else "\n$payload")

        /** Nothing to say: exit code 1. */
        class Error(
            message: String,
        ) : Answer("error: $message")

        /** Wrong arguments: exit code 2. */
        class Usage(
            message: String,
        ) : Answer("usage: $message")

        /** Not allowed: exit code 3. */
        class Denied(
            message: String,
        ) : Answer("denied: $message")
    }

    internal data class CalendarAddRequest(
        val title: String,
        val startSec: Long,
        val endSec: Long,
        val location: String?,
    )

    internal companion object {
        const val COMMAND = "omalauncher"
        const val OLD_COMMAND = "phone"
        const val SCRIPT = "$COMMAND.sh"
        const val PHONE_MCP_COMMAND = "omalauncher-phone-mcp"
        const val PHONE_MCP_SCRIPT = "$PHONE_MCP_COMMAND.sh"
        const val DEVICE_MCP_COMMAND = "omalauncher-device-mcp"
        const val DEVICE_MCP_SCRIPT = "$DEVICE_MCP_COMMAND.sh"
        val COMMANDS =
            listOf(
                "location",
                "calendar",
                "airpods",
                "battery",
                "apps",
                "launch",
                "url",
                "notifications",
                "sms",
                "calls",
                "contacts",
                "clipboard",
                "media",
                "volume",
                "modes",
                "mascot",
                "alarm",
                "system",
                "ui",
                "shell",
                "proxy",
                "notify",
                "share",
                "folders",
                "ls",
                "get",
                "put",
                "pick",
                "devices",
                "tasks",
                "version",
            )
        const val NO_NOTIFICATIONS = "the launcher may not post notifications; turn them on in its settings (permissions), or the \"agents and scripts\" ones in Android's"
        const val NOT_ALLOWED = "the launcher isn't allowed the %s; a widget that shows it asks, or Android's settings for the app"
        const val LOCATION_MS = 10_000L
        const val AIRPODS_MS = 12_000L
        const val BRIDGE_MS = 4_000L
        const val CONTROL_MS = 2_000L
        /** Under the script's 2 minutes, so a picker left open says nothing was picked. */
        const val PICK_MS = 110_000L
        const val DAYS = 14
        const val MAX_DAYS = 366
        const val MAX_EVENTS = 1000
        const val MAX_CONTACTS = 100
        val CONTROLS = Aap.MODES + listOf("next", "conversation", "oneBud", "earDetection", "adaptiveLevel")
        private val ALLOWED_URL_SCHEMES = setOf("http", "https", "tel", "mailto", "geo", "tg", "sms")
        private val VOLUME_STREAMS = setOf("media", "ring", "alarm", "notification", "call")

        fun shouldInstallDeviceMcp(host: DeviceControlHost?): Boolean = host?.available == true

        fun parseReadOnlyFlag(raw: String?): Boolean =
            when (raw?.trim()?.lowercase()) {
                "1", "true", "yes", "on" -> true
                else -> false
            }

        suspend fun handlePhoneMcp(
            handler: PhoneMcpHandler,
            args: List<String>,
        ): Answer {
            if (args.size != 3 || args[0].isBlank()) {
                return Answer.Usage("phone-mcp <pid> <readonly> <json>")
            }
            val reply = handler.handleLine(args[0], args[2], parseReadOnlyFlag(args[1]))
            return if (reply.isNullOrEmpty()) Answer.Ok(null) else Answer.Raw(reply)
        }

        suspend fun handleDeviceMcp(
            host: DeviceControlHost?,
            args: List<String>,
        ): Answer {
            if (host == null || !host.available) {
                return Answer.Denied("device control is only available in the foss build")
            }
            if (args.size != 3 || args[0].isBlank()) {
                return Answer.Usage("device-mcp <pid> <readonly> <json>")
            }
            val reply = host.handleMcp(args[0], args[2], parseReadOnlyFlag(args[1]))
            return if (reply.isNullOrEmpty()) Answer.Ok(null) else Answer.Raw(reply)
        }

        suspend fun handleDeviceMcpClose(
            host: DeviceControlHost?,
            args: List<String>,
        ): Answer {
            if (host == null || !host.available) {
                return Answer.Ok(null)
            }
            val clientPid = args.firstOrNull()?.takeIf { it.isNotBlank() } ?: return Answer.Usage("device-mcp-close <pid>")
            host.handleMcpClose(clientPid)
            return Answer.Ok(null)
        }

        fun isAllowedUrlScheme(uri: String): Boolean {
            val idx = uri.indexOf(':')
            if (idx <= 0) return false
            val scheme = uri.substring(0, idx).lowercase()
            return scheme in ALLOWED_URL_SCHEMES
        }

        fun parseCalendarAdd(args: List<String>): CalendarAddRequest? {
            if (args.size < 4 || args[0] != "add") return null
            val title = args[1].trim().takeIf { it.isNotEmpty() } ?: return null
            val startSec = args[2].toLongOrNull()?.takeIf { it > 0L } ?: return null
            val endSec = args[3].toLongOrNull()?.takeIf { it >= startSec } ?: return null
            val location = args.drop(4).joinToString(" ").trim().takeIf { it.isNotEmpty() }
            return CalendarAddRequest(title, startSec, endSec, location)
        }

        fun parseVolumeArgs(args: List<String>): Pair<String, Int>? {
            if (args.size != 2) return null
            val rawStream = args[0].lowercase()
            val stream = if (rawStream == "music") "media" else rawStream
            if (stream !in VOLUME_STREAMS) return null
            val level = args[1].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            return stream to level
        }

        fun parseOptionalLimit(raw: String?): Int? {
            if (raw == null) return null
            return raw.toIntOrNull()?.takeIf { it in 1..200 } ?: -1
        }

        fun argument(text: String): Value =
            when (text) {
                "on" -> bool(true)
                "off" -> bool(false)
                else -> Json.parseOrText(text)
            }

        fun Value.flag(key: String) = ((this as? Obj)?.fields?.get(key) as? Bool)?.v == true

        fun Value.has(key: String) = (this as? Obj)?.fields?.get(key).let { it != null && it != Null && !(it is Num && it.v.isNaN()) }

        fun Value.without(vararg keys: String): Value = (this as? Obj)?.let { o -> Obj(o.fields - keys.toSet()) } ?: this

        suspend fun <T> Flow<T>.settle(
            ms: Long,
            done: (T) -> Boolean,
        ): T? {
            var last: T? = null
            return withTimeoutOrNull(ms) { onEach { last = it }.first(done) } ?: last
        }
    }
}
