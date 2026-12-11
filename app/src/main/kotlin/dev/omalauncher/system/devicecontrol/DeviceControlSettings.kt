package dev.omalauncher.system.devicecontrol

import android.content.Context
import android.content.SharedPreferences
import dev.omalauncher.storage.LauncherData

class DeviceControlSettings(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(LauncherData.prefs(context))

    var displayMode: DisplayMode
        get() {
            val raw = prefs.getString(KEY_DISPLAY_MODE, null) ?: return DisplayMode.Auto
            return DisplayMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DisplayMode.Auto
        }
        set(value) {
            prefs.edit().putString(KEY_DISPLAY_MODE, value.name).apply()
        }

    var confirmSensitive: Boolean
        get() = prefs.getBoolean(KEY_CONFIRM_SENSITIVE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CONFIRM_SENSITIVE, value).apply()
        }

    var overlayPalette: OverlayPalette
        get() {
            val raw = prefs.getString(KEY_OVERLAY_PALETTE, null) ?: return OverlayPalette.Aurora
            return OverlayPalette.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OverlayPalette.Aurora
        }
        set(value) {
            prefs.edit().putString(KEY_OVERLAY_PALETTE, value.name).apply()
        }

    var maxSteps: Int
        get() = prefs.getInt(KEY_MAX_STEPS, DEFAULT_MAX_STEPS).coerceIn(MIN_STEPS, MAX_STEPS)
        set(value) {
            prefs.edit().putInt(KEY_MAX_STEPS, value.coerceIn(MIN_STEPS, MAX_STEPS)).apply()
        }

    var bubbleLeft: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE_LEFT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_BUBBLE_LEFT, value).apply()
        }

    var bubbleYFraction: Float
        get() {
            val raw = prefs.getFloat(KEY_BUBBLE_Y_FRACTION, DEFAULT_BUBBLE_Y)
            return if (raw.isFinite()) raw.coerceIn(0f, 1f) else DEFAULT_BUBBLE_Y
        }
        set(value) {
            val clamped = if (value.isFinite()) value.coerceIn(0f, 1f) else DEFAULT_BUBBLE_Y
            prefs.edit().putFloat(KEY_BUBBLE_Y_FRACTION, clamped).apply()
        }

    var bubbleSubtitlesEnabled: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE_SUBTITLES, true)
        set(value) {
            prefs.edit().putBoolean(KEY_BUBBLE_SUBTITLES, value).apply()
        }

    var allowLockedVirtualScreen: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_LOCKED_VD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ALLOW_LOCKED_VD, value).apply()
        }

    fun saveBubblePosition(
        left: Boolean,
        yFraction: Float,
    ) {
        val clamped = if (yFraction.isFinite()) yFraction.coerceIn(0f, 1f) else DEFAULT_BUBBLE_Y
        prefs.edit()
            .putBoolean(KEY_BUBBLE_LEFT, left)
            .putFloat(KEY_BUBBLE_Y_FRACTION, clamped)
            .apply()
    }

    fun registerOnChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterOnChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val KEY_DISPLAY_MODE = "device_control_display_mode"
        const val KEY_CONFIRM_SENSITIVE = "device_control_confirm_sensitive"
        const val KEY_OVERLAY_PALETTE = "device_control_overlay_palette"
        const val KEY_MAX_STEPS = "device_control_max_steps"
        const val KEY_BUBBLE_LEFT = "device_control_bubble_left"
        const val KEY_BUBBLE_Y_FRACTION = "device_control_bubble_y_fraction"
        const val KEY_BUBBLE_SUBTITLES = "device_control_bubble_subtitles"
        const val KEY_ALLOW_LOCKED_VD = "device_control_allow_locked_vd"
        const val MIN_STEPS = 10
        const val DEFAULT_MAX_STEPS = 20
        const val MAX_STEPS = 40
        const val DEFAULT_BUBBLE_Y = 0.45f
    }
}
