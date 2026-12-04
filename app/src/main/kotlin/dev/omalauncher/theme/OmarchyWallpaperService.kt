package dev.omalauncher.theme

import android.app.WallpaperColors
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.ui.decodeForScreen
import dev.omalauncher.ui.wallpaperCrop
import java.util.concurrent.Executors

/**
 * Android 12+ derives the system color scheme (quick settings, notifications,
 * Settings, keyboard, dynamic-color apps) from the colors the wallpaper reports.
 */
class OmarchyWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = OmarchyEngine()

    private inner class OmarchyEngine : Engine() {
        private val main = Handler(Looper.getMainLooper())
        private val decoder = Executors.newSingleThreadExecutor()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        private var colors: Map<String, String> = emptyMap()
        private var bitmap: Bitmap? = null
        private var loadedPath: String? = null
        private var isNothing = false
        private var dotField = false
        private var forceDotField = false
        private var accentSource = "system"

        private var xOffset = 0.5f

        private val onThemeChanged: () -> Unit = { main.post { reload() } }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setOffsetNotificationsEnabled(true)
            ThemeStore.changeListeners.add(onThemeChanged)
            reload()
        }

        override fun onDestroy() {
            ThemeStore.changeListeners.remove(onThemeChanged)
            decoder.shutdownNow()
            super.onDestroy()
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            draw()
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            if (xOffset == this.xOffset) return
            this.xOffset = xOffset
            if (isVisible) draw()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) draw()
        }

        private fun reload() {
            if (decoder.isShutdown) return
            decoder.execute {
                val savedStyle = StyleStore.read(this@OmarchyWallpaperService)
                val nothing = savedStyle[Style.APPEARANCE] == "nothing"
                val nextAccent = savedStyle[Style.ACCENT_SOURCE]
                val pattern = savedStyle[Style.WALLPAPER_PATTERN]
                val nextForceDot = pattern == "dots"
                val nextDot = nextForceDot || (pattern == "auto" && nothing)
                val (themeColors, file) = ThemeStore.savedSelection(this@OmarchyWallpaperService) ?: (emptyMap<String, String>() to null)
                val decoded = if (file?.path != loadedPath) file?.let { decodeForScreen(it, this@OmarchyWallpaperService) } else null
                main.post {
                    val colorsChanged = themeColors != colors || nothing != isNothing || nextAccent != accentSource
                    colors = themeColors
                    isNothing = nothing
                    accentSource = nextAccent
                    dotField = nextDot
                    forceDotField = nextForceDot
                    if (file?.path != loadedPath) {
                        loadedPath = file?.path
                        bitmap?.recycle()
                        bitmap = decoded
                    }
                    draw()
                    if (colorsChanged) notifyColorsChanged()
                }
            }
        }

        private fun resolvedAccentArgb(): Int {
            val isLight = colors["mode"] == "light"
            val themeSig = colors["signal"]?.let { runCatching { androidx.compose.ui.graphics.Color(Color.parseColor(it)) }.getOrNull() }
            val themeAcc = androidx.compose.ui.graphics.Color(color("accent", Color.BLUE))
            return SystemAccent.resolve(
                isNothing = isNothing,
                isLight = isLight,
                source = accentSource,
                liveWallpaperActive = true,
                systemDark = null,
                systemLight = null,
                themeSignal = themeSig,
                themeAccent = themeAcc,
            ).signal.toArgb()
        }

        private fun draw() {
            val holder = surfaceHolder
            val canvas = runCatching { holder.lockHardwareCanvas() }.getOrNull() ?: return
            try {
                if (forceDotField || (dotField && bitmap == null)) {
                    val rawBg = androidx.compose.ui.graphics.Color(color("background", Color.BLACK))
                    val rawFg = androidx.compose.ui.graphics.Color(color("foreground", Color.WHITE))
                    val sig = androidx.compose.ui.graphics.Color(resolvedAccentArgb())
                    val bgArgb = if (isNothing) lerp(rawBg, sig, 0.03f).toArgb() else rawBg.toArgb()
                    val fgArgb = if (isNothing) lerp(rawFg, sig, 0.16f).toArgb() else rawFg.toArgb()
                    DotFieldGeometry.drawOnAndroidCanvas(
                        canvas = canvas,
                        bgArgb = bgArgb,
                        fgArgb = fgArgb,
                        density = resources.displayMetrics.density,
                        xOffset = xOffset,
                    )
                } else {
                    canvas.drawColor(color("background", Color.BLACK))
                    bitmap?.let { bmp ->
                        val src = wallpaperCrop(bmp.width, bmp.height, canvas.width, canvas.height, xOffset)
                        canvas.drawBitmap(bmp, src, Rect(0, 0, canvas.width, canvas.height), paint)
                    }
                }
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        private fun color(
            key: String,
            fallback: Int,
        ): Int = colors[key]?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: fallback

        /** The theme palette, accent first: Android seeds its system colors from the most prominent one. */
        override fun onComputeColors(): WallpaperColors? {
            if (colors.isEmpty()) return null
            val primary = Color.valueOf(resolvedAccentArgb())
            val secondary = Color.valueOf(color("magenta", resolvedAccentArgb()))
            val tertiary = Color.valueOf(color("background", Color.BLACK))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return WallpaperColors(primary, secondary, tertiary)
            val hints =
                if (colors["mode"] == "light") WallpaperColors.HINT_SUPPORTS_DARK_TEXT else WallpaperColors.HINT_SUPPORTS_DARK_THEME
            return WallpaperColors(primary, secondary, tertiary, hints)
        }
    }
}
