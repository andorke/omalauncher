package dev.omalauncher.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.net.LocalNetwork
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.PhoneControlHost
import dev.omalauncher.system.ShizukuHost
import dev.omalauncher.system.ShizukuState
import dev.omalauncher.system.declares
import dev.omalauncher.system.devicecontrol.DeviceControlHost
import dev.omalauncher.system.devicecontrol.DeviceControlSettings
import dev.omalauncher.system.devicecontrol.DiagnosticResult
import dev.omalauncher.system.devicecontrol.DisplayMode
import dev.omalauncher.system.devicecontrol.OverlayPalette
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.appDetails
import dev.omalauncher.ui.card
import dev.omalauncher.ui.rememberAskPermission
import dev.omalauncher.widgets.runtime.PhoneCalls
import dev.omalauncher.widgets.runtime.VoipCalls
import kotlinx.coroutines.launch

private class Permission(
    @StringRes val title: Int,
    val uses: String,
    val granted: Boolean,
    val turnOn: () -> Unit,
    val turnOff: () -> Unit,
)

/** Android keeps the switches: an app can't give a permission back itself, so turning one off opens its page. */
@Composable
fun PermissionsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    deviceControl: DeviceControlHost? = runtime.deviceControl,
) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val changed = {
        tick++
        runtime.location.recheck()
        runtime.calendar.recheck()
        runtime.widgets.calls.recheck()
        runtime.widgets.sms.recheck()
        runtime.widgets.airpods.recheck()
        runtime.widgets.volume.recheck()
    }
    LifecycleResumeEffect(Unit) {
        changed()
        onPauseOrDispose {}
    }
    val answered = { _: Boolean -> changed() }
    val appDetails: () -> Unit = { runCatching { context.startActivity(appDetails(context)) } }
    val phoneControl = remember(context) { PhoneControlHost(context) }
    val shizuku = remember(context) { ShizukuHost(context) }
    DisposableEffect(shizuku) {
        val stop = shizuku.observe { changed() }
        onDispose { stop() }
    }
    val allFilesSettings: () -> Unit = {
        val intent =
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
    val notificationSettings =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    val askMic = rememberAskPermission(Manifest.permission.RECORD_AUDIO, then = answered)
    val askLocation = rememberAskPermission(Manifest.permission.ACCESS_COARSE_LOCATION, then = answered)
    val askCalendar = rememberAskPermission(Manifest.permission.READ_CALENDAR, then = answered)
    val askCallLog = rememberAskPermission(Manifest.permission.READ_CALL_LOG, then = answered)
    val askContacts = rememberAskPermission(Manifest.permission.READ_CONTACTS, then = answered)
    val askCalling = rememberAskPermission(Manifest.permission.CALL_PHONE, then = answered)
    val askSms = rememberAskPermission(Manifest.permission.READ_SMS, then = answered)

    @SuppressLint("InlinedApi")
    val askBluetooth = rememberAskPermission(Manifest.permission.BLUETOOTH_CONNECT, then = answered)

    @SuppressLint("InlinedApi")
    val askNotifications = rememberAskPermission(Manifest.permission.POST_NOTIFICATIONS, notificationSettings, answered)
    val askLocalNetwork = rememberAskPermission(LocalNetwork.PERMISSION, then = answered)

    OverlayPanel(stringResource(R.string.permissions_title), onDismiss, contentWidth = ReadingWidth) {
        tick
        val sdk = Build.VERSION.SDK_INT
        val notifications = context.getSystemService(NotificationManager::class.java)
        val rows =
            listOfNotNull(
                Permission(
                    R.string.permissions_mic,
                    stringResource(R.string.permissions_mic_uses),
                    context.hasPermission(Manifest.permission.RECORD_AUDIO),
                    askMic,
                    appDetails,
                ),
                Permission(
                    R.string.permissions_location,
                    stringResource(R.string.permissions_location_uses),
                    context.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION),
                    askLocation,
                    appDetails,
                ),
                Permission(
                    R.string.permissions_calendar,
                    stringResource(R.string.permissions_calendar_uses),
                    context.hasPermission(Manifest.permission.READ_CALENDAR),
                    askCalendar,
                    appDetails,
                ),
                if (context.declares(Manifest.permission.READ_CALL_LOG)) {
                    Permission(
                        R.string.permissions_call_log,
                        stringResource(R.string.permissions_call_log_uses),
                        context.hasPermission(Manifest.permission.READ_CALL_LOG),
                        askCallLog,
                        appDetails,
                    )
                } else {
                    null
                },
                if (context.declares(Manifest.permission.READ_SMS)) {
                    Permission(
                        R.string.permissions_sms,
                        stringResource(R.string.permissions_sms_uses),
                        context.hasPermission(Manifest.permission.READ_SMS),
                        askSms,
                        appDetails,
                    )
                } else {
                    null
                },
                Permission(
                    R.string.permissions_contacts,
                    stringResource(R.string.permissions_contacts_uses),
                    context.hasPermission(Manifest.permission.READ_CONTACTS),
                    askContacts,
                    appDetails,
                ),
                Permission(
                    R.string.permissions_phone,
                    stringResource(R.string.permissions_phone_uses),
                    context.hasPermission(Manifest.permission.CALL_PHONE),
                    askCalling,
                    appDetails,
                ),
                if (VoipCalls.asked(context)) {
                    Permission(
                        R.string.permissions_kept_calls,
                        stringResource(R.string.permissions_kept_calls_uses),
                        VoipCalls.recording(context),
                        turnOn = {
                            VoipCalls.record(context)
                            changed()
                        },
                        turnOff = {
                            VoipCalls.stop(context)
                            changed()
                        },
                    )
                } else {
                    null
                },
                // Before Android 12, Bluetooth is an install-time permission without a switch.
                if (sdk >= Build.VERSION_CODES.S) {
                    Permission(
                        R.string.permissions_bluetooth,
                        stringResource(R.string.permissions_bluetooth_uses),
                        context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT),
                        askBluetooth,
                        appDetails,
                    )
                } else {
                    null
                },
                // Before Android 13 there's no dialog, only the launcher's notification page.
                Permission(
                    R.string.permissions_notifications,
                    stringResource(R.string.permissions_notifications_uses),
                    notifications.areNotificationsEnabled(),
                    turnOn = {
                        @SuppressLint("InlinedApi")
                        val ask = sdk >= Build.VERSION_CODES.TIRAMISU && !context.hasPermission(Manifest.permission.POST_NOTIFICATIONS)
                        if (ask) askNotifications() else runCatching { context.startActivity(notificationSettings) }
                    },
                    turnOff = { runCatching { context.startActivity(notificationSettings) } },
                ),
                if (sdk >= Build.VERSION_CODES.CINNAMON_BUN) {
                    Permission(
                        R.string.settings_local_network,
                        stringResource(R.string.settings_local_network_subtitle),
                        !LocalNetwork.missing(context),
                        askLocalNetwork,
                        appDetails,
                    )
                } else {
                    null
                },
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && context.declares(Manifest.permission.MANAGE_EXTERNAL_STORAGE)) {
                    Permission(
                        R.string.permissions_all_files,
                        stringResource(R.string.permissions_all_files_uses),
                        Environment.isExternalStorageManager(),
                        allFilesSettings,
                        allFilesSettings,
                    )
                } else {
                    null
                },
                if (phoneControl.available) {
                    Permission(
                        R.string.permissions_accessibility,
                        stringResource(R.string.permissions_accessibility_uses),
                        phoneControl.enabled(),
                        phoneControl::openSettings,
                        phoneControl::openSettings,
                    )
                } else {
                    null
                },
                Permission(
                    R.string.permissions_notification_access,
                    stringResource(R.string.permissions_notification_access_uses),
                    runtime.widgets.media.granted,
                    runtime.widgets.media::openAccessSettings,
                    runtime.widgets.media::openAccessSettings,
                ),
            )
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(stringResource(R.string.permissions_note), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            if (shizuku.available) ShizukuSetup(shizuku, shizuku.state(), changed)
            for (row in rows) PermissionRow(row)
            if (runtime.bootstrap.wanted) PhoneFoldersRow(runtime.phoneFolders)
            if (deviceControl?.available == true) {
                DeviceControlSettingsSection(
                    deviceControl = deviceControl,
                    phoneControlEnabled = phoneControl.enabled(),
                    shizukuReady = shizuku.ready(),
                )
            }
        }
    }
}

@Composable
private fun DeviceControlSettingsSection(
    deviceControl: DeviceControlHost,
    phoneControlEnabled: Boolean,
    shizukuReady: Boolean,
) {
    val context = LocalContext.current
    val settings = remember(context) { DeviceControlSettings(context) }
    val scope = rememberCoroutineScope()

    var displayMode by remember(settings) { mutableStateOf(settings.displayMode) }
    var confirmSensitive by remember(settings) { mutableStateOf(settings.confirmSensitive) }
    var allowLockedVirtualScreen by remember(settings) { mutableStateOf(settings.allowLockedVirtualScreen) }
    var overlayPalette by remember(settings) { mutableStateOf(settings.overlayPalette) }
    var maxSteps by remember(settings) { mutableIntStateOf(settings.maxSteps) }
    var diagRunning by remember { mutableStateOf(false) }
    var diagResult by remember { mutableStateOf<DiagnosticResult?>(null) }

    val sdk = Build.VERSION.SDK_INT
    val readinessText =
        when {
            sdk < Build.VERSION_CODES.R -> stringResource(R.string.device_control_status_unsupported_api)
            !phoneControlEnabled -> stringResource(R.string.device_control_status_needs_a11y)
            sdk >= Build.VERSION_CODES.TIRAMISU && shizukuReady -> stringResource(R.string.device_control_status_ready)
            else -> stringResource(R.string.device_control_status_main_only)
        }
    val readinessColor =
        when {
            sdk < Build.VERSION_CODES.R || !phoneControlEnabled -> Palette.muted
            sdk >= Build.VERSION_CODES.TIRAMISU && shizukuReady -> Palette.green
            else -> Palette.accent
        }

    SectionLabel(stringResource(R.string.device_control_settings_title))
    BasicText(
        stringResource(R.string.device_control_settings_subtitle),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )

    Column(Modifier.card()) {
        BasicText(readinessText, style = Mono.copy(color = readinessColor, fontSize = TextSize.Small))
    }

    val toggleMode = {
        val next = if (displayMode == DisplayMode.Main) DisplayMode.Auto else DisplayMode.Main
        displayMode = next
        settings.displayMode = next
    }
    val modeLabel =
        stringResource(
            if (displayMode == DisplayMode.Main) {
                R.string.device_control_mode_main
            } else {
                R.string.device_control_mode_auto
            },
        )
    ActionsRow(
        Modifier.card(onClick = toggleMode),
        actions = {
            BracketAction(modeLabel, Palette.accent, onClick = toggleMode)
        },
    ) {
        BasicText(stringResource(R.string.device_control_display_mode), style = Mono.copy(fontSize = TextSize.Item))
    }

    SwitchRow(
        title = stringResource(R.string.device_control_confirm_sensitive),
        status = stringResource(R.string.device_control_confirm_sensitive_desc),
        on = confirmSensitive,
        turnOn = {
            confirmSensitive = true
            settings.confirmSensitive = true
        },
        turnOff = {
            confirmSensitive = false
            settings.confirmSensitive = false
        },
    )

    SwitchRow(
        title = stringResource(R.string.device_control_allow_locked),
        status = stringResource(R.string.device_control_allow_locked_desc),
        on = allowLockedVirtualScreen,
        turnOn = {
            allowLockedVirtualScreen = true
            settings.allowLockedVirtualScreen = true
        },
        turnOff = {
            allowLockedVirtualScreen = false
            settings.allowLockedVirtualScreen = false
        },
    )

    val togglePalette = {
        val next = if (overlayPalette == OverlayPalette.Aurora) OverlayPalette.Theme else OverlayPalette.Aurora
        overlayPalette = next
        settings.overlayPalette = next
    }
    val paletteLabel =
        stringResource(
            if (overlayPalette == OverlayPalette.Aurora) {
                R.string.device_control_palette_aurora
            } else {
                R.string.device_control_palette_theme
            },
        )
    ActionsRow(
        Modifier.card(onClick = togglePalette),
        actions = {
            BracketAction(paletteLabel, Palette.accent, onClick = togglePalette)
        },
    ) {
        BasicText(stringResource(R.string.device_control_palette), style = Mono.copy(fontSize = TextSize.Item))
    }

    ActionsRow(
        Modifier.card(),
        actions = {
            BracketAction(
                "-",
                if (maxSteps > DeviceControlSettings.MIN_STEPS) Palette.accent else Palette.muted,
            ) {
                val next = (maxSteps - 5).coerceIn(DeviceControlSettings.MIN_STEPS, DeviceControlSettings.MAX_STEPS)
                maxSteps = next
                settings.maxSteps = next
            }
            BracketAction(
                "+",
                if (maxSteps < DeviceControlSettings.MAX_STEPS) Palette.accent else Palette.muted,
            ) {
                val next = (maxSteps + 5).coerceIn(DeviceControlSettings.MIN_STEPS, DeviceControlSettings.MAX_STEPS)
                maxSteps = next
                settings.maxSteps = next
            }
        },
    ) {
        Column {
            BasicText(stringResource(R.string.device_control_max_steps), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                stringResource(R.string.device_control_max_steps_value, maxSteps),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
    }

    val runDiag: () -> Unit = {
        if (!diagRunning) {
            diagRunning = true
            diagResult = null
            scope.launch {
                try {
                    diagResult = deviceControl.runDiagnostic()
                } finally {
                    diagRunning = false
                }
            }
        }
    }
    val diagStatusText =
        when {
            diagRunning -> stringResource(R.string.device_control_testing_vd)
            diagResult != null -> {
                val res = diagResult!!
                stringResource(
                    if (res.ok) R.string.device_control_test_vd_ok else R.string.device_control_test_vd_failed,
                    res.detail,
                )
            }
            else -> readinessText
        }
    val diagStatusColor =
        when {
            diagRunning -> Palette.accent
            diagResult?.ok == true -> Palette.green
            diagResult != null -> Palette.red
            else -> Palette.muted
        }
    ActionsRow(
        Modifier.card(onClick = runDiag),
        actions = {
            BracketAction(
                stringResource(if (diagRunning) R.string.device_control_testing_vd else R.string.device_control_test_vd),
                if (diagRunning) Palette.muted else Palette.accent,
                onClick = runDiag,
            )
        },
    ) {
        Column {
            BasicText(stringResource(R.string.device_control_test_vd), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(diagStatusText, style = Mono.copy(color = diagStatusColor, fontSize = TextSize.Small))
        }
    }
}

@Composable
private fun ShizukuSetup(host: ShizukuHost, state: ShizukuState, changed: () -> Unit) {
    val context = LocalContext.current
    var manualLink by remember(state) { mutableStateOf<String?>(null) }
    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { manualLink = url }
    }
    val (status, action) = when (state) {
        ShizukuState.NOT_INSTALLED -> R.string.goose_shizuku_add to R.string.voice_parakeet_download
        ShizukuState.PRE_V11 -> R.string.goose_shizuku_old to R.string.settings_update
        ShizukuState.NOT_RUNNING -> R.string.goose_shizuku_start to R.string.agents_open
        ShizukuState.PERMISSION_REQUIRED, ShizukuState.PERMISSION_DESYNC -> R.string.goose_shizuku_grant to R.string.device_control_allow
        ShizukuState.READY -> R.string.permissions_shizuku_uses to R.string.agents_open
        ShizukuState.UNAVAILABLE -> return
    }
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(stringResource(R.string.permissions_shizuku), style = Mono.copy(fontSize = TextSize.Item))
        val uses = stringResource(R.string.permissions_shizuku_uses)
        val ready = state == ShizukuState.READY
        BasicText(
            if (ready) stringResource(R.string.permissions_on, uses) else stringResource(status),
            style = Mono.copy(color = if (ready) Palette.green else Palette.foreground, fontSize = TextSize.Small),
        )
        if (!ready) BasicText(uses, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BracketAction(stringResource(action), Palette.accent) {
                when (state) {
                    ShizukuState.NOT_INSTALLED, ShizukuState.PRE_V11 -> open("https://shizuku.rikka.app/download/")
                    ShizukuState.PERMISSION_REQUIRED, ShizukuState.PERMISSION_DESYNC -> host.requestPermission()
                    else -> host.openManager()
                }
                changed()
            }
            if (!ready) BracketAction(stringResource(R.string.goose_shizuku_guide), Palette.muted) { open("https://shizuku.rikka.app/guide/setup/") }
            BracketAction(stringResource(R.string.settings_check), Palette.muted, onClick = changed)
        }
        manualLink?.let { url ->
            androidx.compose.foundation.text.selection.SelectionContainer {
                BasicText(url, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
            }
        }
    }
}

@Composable
private fun PermissionRow(row: Permission) {
    SwitchRow(stringResource(row.title), stringResource(if (row.granted) R.string.permissions_on else R.string.permissions_off, row.uses), row.granted, row.turnOn, row.turnOff)
}

@Composable
internal fun SwitchRow(
    title: String,
    status: String,
    on: Boolean,
    turnOn: () -> Unit,
    turnOff: () -> Unit,
) {
    ActionsRow(
        Modifier.card(),
        actions = {
            if (on) {
                BracketAction(stringResource(R.string.linux_gpu_turn_off), Palette.red, onClick = turnOff)
            } else {
                BracketAction(stringResource(R.string.linux_gpu_turn_on), Palette.accent, onClick = turnOn)
            }
        },
    ) {
        Column {
            BasicText(title, style = Mono.copy(fontSize = TextSize.Item))
            BasicText(status, style = Mono.copy(color = if (on) Palette.green else Palette.muted, fontSize = TextSize.Small))
        }
    }
}
