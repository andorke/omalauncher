package dev.omalauncher.system.devicecontrol

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import dev.omalauncher.system.PhoneControlService
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayCapture
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualDisplayController
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePump
import dev.omalauncher.system.devicecontrol.virtualscreen.VirtualScreenFramePumpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

object ShotRetention {
    private val TRAILING_NUMBER = Regex("""(\d+)(?=\.[^.]+$)""")

    fun prune(
        dir: File?,
        keep: Int = ScreenPerception.MAX_RETAINED_SHOTS,
    ) {
        if (dir == null || !dir.isDirectory) return
        val maxKeep = keep.coerceAtLeast(0)
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= maxKeep) return
        val sorted =
            files.sortedWith(
                compareBy<File>(
                    { sequenceNumber(it) != null },
                    { sequenceNumber(it) ?: Long.MIN_VALUE },
                    { it.lastModified() },
                    { it.name },
                ),
            )
        val deleteCount = sorted.size - maxKeep
        for (i in 0 until deleteCount) {
            runCatching { sorted[i].delete() }
        }
    }

    fun clearAll(dir: File?) {
        if (dir == null || !dir.isDirectory) return
        dir.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
    }

    internal fun sequenceNumber(file: File): Long? =
        TRAILING_NUMBER.find(file.name)?.groupValues?.getOrNull(1)?.toLongOrNull()
}

class BlackFrameTracker(
    private val threshold: Int = ScreenPerception.BLACK_FRAME_THRESHOLD,
) {
    private val lock = Any()
    private var count = 0

    val consecutiveCount: Int
        get() = synchronized(lock) { count }

    fun record(
        isBlack: Boolean,
        effectiveThreshold: Int = threshold,
    ): Boolean =
        synchronized(lock) {
            if (isBlack) {
                count++
                count >= effectiveThreshold.coerceAtLeast(1)
            } else {
                count = 0
                false
            }
        }

    fun reset() {
        synchronized(lock) {
            count = 0
        }
    }
}

data class GridOverlaySpec(
    val width: Int,
    val height: Int,
    val verticalX: List<Int>,
    val horizontalY: List<Int>,
) {
    companion object {
        fun compute(
            width: Int,
            height: Int,
            divisions: Int = ScreenPerception.GRID_DIVISIONS,
        ): GridOverlaySpec {
            if (width <= 0 || height <= 0 || divisions <= 1) {
                return GridOverlaySpec(width, height, emptyList(), emptyList())
            }
            val xs = (1 until divisions).map { i -> (i * width) / divisions }
            val ys = (1 until divisions).map { j -> (j * height) / divisions }
            return GridOverlaySpec(width, height, xs, ys)
        }
    }
}

data class CapturedObservation(
    val mode: DisplayMode,
    val packageName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val modelWidth: Int,
    val modelHeight: Int,
    val scale: Float,
    val nodes: Map<Int, UiNode>,
    val nodesText: String,
    val treeHash: String,
    val blindTree: Boolean,
    val hasWebView: Boolean,
    val gridDrawn: Boolean,
    val keyboardVisible: Boolean,
    val focusedInput: String?,
    val luma: LumaSignature?,
    val shotFile: File?,
    val imageBytes: ByteArray?,
    val secureBlackFrame: Boolean = false,
    val consecutiveBlackFrames: Int = 0,
    val screenContext: String = "",
    val authPromptVisible: Boolean = false,
    val a11yEmptyWhileLocked: Boolean = false,
    val error: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CapturedObservation) return false
        return mode == other.mode &&
            packageName == other.packageName &&
            screenWidth == other.screenWidth &&
            screenHeight == other.screenHeight &&
            modelWidth == other.modelWidth &&
            modelHeight == other.modelHeight &&
            scale == other.scale &&
            nodes == other.nodes &&
            nodesText == other.nodesText &&
            treeHash == other.treeHash &&
            blindTree == other.blindTree &&
            hasWebView == other.hasWebView &&
            gridDrawn == other.gridDrawn &&
            keyboardVisible == other.keyboardVisible &&
            focusedInput == other.focusedInput &&
            luma == other.luma &&
            shotFile == other.shotFile &&
            imageBytes.contentEquals(other.imageBytes) &&
            secureBlackFrame == other.secureBlackFrame &&
            consecutiveBlackFrames == other.consecutiveBlackFrames &&
            screenContext == other.screenContext &&
            authPromptVisible == other.authPromptVisible &&
            a11yEmptyWhileLocked == other.a11yEmptyWhileLocked &&
            error == other.error
    }

    override fun hashCode(): Int {
        var result = mode.hashCode()
        result = 31 * result + packageName.hashCode()
        result = 31 * result + screenWidth
        result = 31 * result + screenHeight
        result = 31 * result + modelWidth
        result = 31 * result + modelHeight
        result = 31 * result + scale.hashCode()
        result = 31 * result + nodes.hashCode()
        result = 31 * result + nodesText.hashCode()
        result = 31 * result + treeHash.hashCode()
        result = 31 * result + blindTree.hashCode()
        result = 31 * result + hasWebView.hashCode()
        result = 31 * result + gridDrawn.hashCode()
        result = 31 * result + keyboardVisible.hashCode()
        result = 31 * result + (focusedInput?.hashCode() ?: 0)
        result = 31 * result + (luma?.hashCode() ?: 0)
        result = 31 * result + (shotFile?.hashCode() ?: 0)
        result = 31 * result + (imageBytes?.contentHashCode() ?: 0)
        result = 31 * result + secureBlackFrame.hashCode()
        result = 31 * result + consecutiveBlackFrames
        result = 31 * result + screenContext.hashCode()
        result = 31 * result + authPromptVisible.hashCode()
        result = 31 * result + a11yEmptyWhileLocked.hashCode()
        result = 31 * result + (error?.hashCode() ?: 0)
        return result
    }
}

class ScreenPerception(
    private val serviceProvider: () -> PhoneControlService?,
    private val controllerProvider: () -> VirtualDisplayController? = { null },
    private val framePumpProvider: () -> VirtualScreenFramePump? = { null },
    private val framePumpPoolProvider: () -> VirtualScreenFramePumpPool? = { null },
) {
    private val blackFramesByDisplay = ConcurrentHashMap<Int, BlackFrameTracker>()
    private val defaultBlackFrames = BlackFrameTracker(BLACK_FRAME_THRESHOLD)

    fun resetBlackFrameCounter(displayId: Int? = null) {
        if (displayId != null) {
            blackFramesByDisplay.remove(displayId)
        } else {
            blackFramesByDisplay.clear()
            defaultBlackFrames.reset()
        }
    }

    private fun blackFrameTracker(displayId: Int?): BlackFrameTracker =
        if (displayId != null) {
            blackFramesByDisplay.computeIfAbsent(displayId) { BlackFrameTracker(BLACK_FRAME_THRESHOLD) }
        } else {
            defaultBlackFrames
        }

    suspend fun captureMain(
        maskRect: Rect?,
        forceGrid: Boolean,
        shotFile: File,
    ): CapturedObservation {
        val service =
            serviceProvider()
                ?: return emptyObservation(DisplayMode.Main, "accessibility service unavailable")
        val rawBitmap = service.captureScreenshot()
        return try {
            val metrics = service.resources.displayMetrics
            val screenW = rawBitmap?.width ?: metrics.widthPixels.coerceAtLeast(1)
            val screenH = rawBitmap?.height ?: metrics.heightPixels.coerceAtLeast(1)
            val tree = VdWindowTree.captureMain(service, screenW, screenH)
            buildObservation(
                mode = DisplayMode.Main,
                rawBitmap = rawBitmap,
                ownsRawBitmap = true,
                tree = tree,
                screenW = screenW,
                screenH = screenH,
                maskRect = maskRect,
                forceGrid = forceGrid,
                shotFile = shotFile,
                checkBlack = false,
                missingBitmapError = "screenshot unavailable",
            )
        } finally {
            rawBitmap?.recycle()
        }
    }

    suspend fun captureVirtual(
        forceGrid: Boolean,
        shotFile: File,
        displayId: Int? = null,
        screenLocked: Boolean = false,
    ): CapturedObservation {
        val controller =
            controllerProvider()
                ?: return emptyObservation(DisplayMode.Virtual, "virtual display controller unavailable", displayId)
        val resolvedId =
            displayId ?: controller.displayId
                ?: return emptyObservation(DisplayMode.Virtual, "virtual display not active", displayId)
        val pool = framePumpPoolProvider()
        val readLatest: () -> Bitmap? =
            if (pool != null) {
                { pool.latest(resolvedId) }
            } else {
                val pump =
                    framePumpProvider()
                        ?: return emptyObservation(DisplayMode.Virtual, "virtual screen frame pump unavailable", resolvedId)
                val reader: () -> Bitmap? = { pump.latest() }
                reader
            }
        var rawBitmap =
            awaitVirtualFrame(
                retries = VIRTUAL_FRAME_RETRIES,
                delayMs = VIRTUAL_FRAME_RETRY_DELAY_MS,
                onMiss = { attempt ->
                    if (attempt == VIRTUAL_FRAME_WAKE_ATTEMPT) {
                        controller.ensureDisplayAwake(resolvedId)
                    }
                },
                readLatest = readLatest,
            )
        val spec = controller.displaySpec(resolvedId) ?: controller.displaySpec
        val initialW = rawBitmap?.width ?: spec?.width ?: FALLBACK_WIDTH
        val initialH = rawBitmap?.height ?: spec?.height ?: FALLBACK_HEIGHT
        val service = serviceProvider()
        var tree =
            if (service != null) {
                VdWindowTree.captureVirtual(service, resolvedId, initialW, initialH)
            } else {
                VdWindowTree.build(emptyList(), initialW, initialH, keyboardVisible = false, focusedNode = null)
            }
        if (rawBitmap == null && (tree.nodes.isNotEmpty() || tree.packageName.isNotEmpty())) {
            controller.ensureDisplayAwake(resolvedId)
            rawBitmap =
                awaitVirtualFrame(
                    retries = REDRAW_FRAME_RETRIES,
                    delayMs = REDRAW_FRAME_RETRY_DELAY_MS,
                    readLatest = readLatest,
                )
        }
        val currentBitmap = rawBitmap
        if (currentBitmap != null && !currentBitmap.isRecycled && VirtualDisplayCapture.isBlack(currentBitmap)) {
            val recovered =
                recoverBlackVirtualFrame(
                    initialFrame = currentBitmap,
                    isBlack = { VirtualDisplayCapture.isBlack(it) },
                    isValid = { !it.isRecycled },
                    retries = BLACK_FRAME_RECOVERY_RETRIES,
                    delayMs = BLACK_FRAME_RECOVERY_DELAY_MS,
                    wakeDisplay = { controller.ensureDisplayAwake(resolvedId) },
                    readLatest = readLatest,
                )
            rawBitmap = recovered
            if (recovered !== currentBitmap && !VirtualDisplayCapture.isBlack(recovered) && tree.nodes.isEmpty() && service != null) {
                tree = VdWindowTree.captureVirtual(service, resolvedId, recovered.width, recovered.height)
            }
        }
        val screenW = rawBitmap?.width ?: spec?.width ?: FALLBACK_WIDTH
        val screenH = rawBitmap?.height ?: spec?.height ?: FALLBACK_HEIGHT
        return buildObservation(
            mode = DisplayMode.Virtual,
            rawBitmap = rawBitmap,
            ownsRawBitmap = false,
            tree = tree,
            screenW = screenW,
            screenH = screenH,
            maskRect = null,
            forceGrid = forceGrid,
            shotFile = shotFile,
            checkBlack = true,
            displayId = resolvedId,
            screenLocked = screenLocked,
            missingBitmapError = "virtual display frame unavailable",
        )
    }

    private suspend fun awaitVirtualFrame(
        retries: Int = VIRTUAL_FRAME_RETRIES,
        delayMs: Long = VIRTUAL_FRAME_RETRY_DELAY_MS,
        onMiss: (suspend (Int) -> Unit)? = null,
        readLatest: () -> Bitmap?,
    ): Bitmap? {
        repeat(retries) { attempt ->
            val frame = readLatest()
            if (frame != null && !frame.isRecycled) return frame
            onMiss?.invoke(attempt)
            if (attempt + 1 < retries) {
                delay(delayMs)
            }
        }
        return null
    }

    private suspend fun buildObservation(
        mode: DisplayMode,
        rawBitmap: Bitmap?,
        ownsRawBitmap: Boolean,
        tree: CapturedTree,
        screenW: Int,
        screenH: Int,
        maskRect: Rect?,
        forceGrid: Boolean,
        shotFile: File,
        checkBlack: Boolean,
        missingBitmapError: String,
        displayId: Int? = null,
        screenLocked: Boolean = false,
    ): CapturedObservation =
        withContext(Dispatchers.Default) {
            val scale = ScreenScale.factor(screenW, screenH)
            val modelW = (screenW * scale).roundToInt().coerceAtLeast(1)
            val modelH = (screenH * scale).roundToInt().coerceAtLeast(1)
            val screenArea = screenW.toLong() * screenH.toLong()
            val nodesText = ScreenScale.formatTree(tree.nodes, scale, screenArea)
            val screenContext = ScreenContextExtractor.extract(tree.nodes.values, screenH)
            val drawGrid = forceGrid || tree.blindTree
            val tracker = blackFrameTracker(displayId)
            val a11yEmptyLocked = screenLocked && tree.nodes.isEmpty()

            if (rawBitmap == null || rawBitmap.isRecycled) {
                return@withContext CapturedObservation(
                    mode = mode,
                    packageName = tree.packageName,
                    screenWidth = screenW,
                    screenHeight = screenH,
                    modelWidth = modelW,
                    modelHeight = modelH,
                    scale = scale,
                    nodes = tree.nodes,
                    nodesText = nodesText,
                    treeHash = tree.treeHash,
                    blindTree = tree.blindTree,
                    hasWebView = tree.hasWebView,
                    gridDrawn = false,
                    keyboardVisible = tree.keyboardVisible,
                    focusedInput = tree.focusedInput,
                    luma = null,
                    shotFile = null,
                    imageBytes = null,
                    secureBlackFrame = false,
                    consecutiveBlackFrames = if (checkBlack) tracker.consecutiveCount else 0,
                    screenContext = screenContext,
                    authPromptVisible = tree.authPromptVisible,
                    a11yEmptyWhileLocked = a11yEmptyLocked,
                    error = missingBitmapError,
                )
            }

            val luma = computeLumaFromRaw(rawBitmap)
            val effectiveBlackThreshold = if (screenLocked) LOCKED_BLACK_FRAME_THRESHOLD else BLACK_FRAME_THRESHOLD
            val secureBlack =
                if (checkBlack) {
                    tracker.record(VirtualDisplayCapture.isBlack(rawBitmap), effectiveBlackThreshold)
                } else {
                    false
                }

            var maskedCopy: Bitmap? = null
            var scaledBitmap: Bitmap? = null
            var gridBitmap: Bitmap? = null
            try {
                val sourceForScale =
                    if (maskRect != null && !maskRect.isEmpty) {
                        val mutableRaw =
                            if (ownsRawBitmap && rawBitmap.isMutable) {
                                rawBitmap
                            } else {
                                rawBitmap.copy(Bitmap.Config.ARGB_8888, true).also { maskedCopy = it }
                            }
                        applyMaskRect(mutableRaw, maskRect)
                        mutableRaw
                    } else {
                        rawBitmap
                    }

                val resized =
                    if (sourceForScale.width != modelW || sourceForScale.height != modelH) {
                        Bitmap.createScaledBitmap(sourceForScale, modelW, modelH, true).also { scaledBitmap = it }
                    } else {
                        sourceForScale
                    }

                val finalBitmap =
                    if (drawGrid) {
                        val mutableModel =
                            if (resized.isMutable && (resized === maskedCopy || resized === scaledBitmap || (ownsRawBitmap && resized === rawBitmap))) {
                                resized
                            } else {
                                resized.copy(Bitmap.Config.ARGB_8888, true).also { gridBitmap = it }
                            }
                        drawGridOverlay(mutableModel, GridOverlaySpec.compute(modelW, modelH, GRID_DIVISIONS))
                        mutableModel
                    } else {
                        resized
                    }

                val jpegBytes = encodeJpeg(finalBitmap)
                val persisted =
                    withContext(Dispatchers.IO) {
                        writeShotAtomically(shotFile, jpegBytes)
                        ShotRetention.prune(shotFile.parentFile, MAX_RETAINED_SHOTS)
                        shotFile
                    }

                CapturedObservation(
                    mode = mode,
                    packageName = tree.packageName,
                    screenWidth = screenW,
                    screenHeight = screenH,
                    modelWidth = modelW,
                    modelHeight = modelH,
                    scale = scale,
                    nodes = tree.nodes,
                    nodesText = nodesText,
                    treeHash = tree.treeHash,
                    blindTree = tree.blindTree,
                    hasWebView = tree.hasWebView,
                    gridDrawn = drawGrid,
                    keyboardVisible = tree.keyboardVisible,
                    focusedInput = tree.focusedInput,
                    luma = luma,
                    shotFile = persisted,
                    imageBytes = jpegBytes,
                    secureBlackFrame = secureBlack,
                    consecutiveBlackFrames = if (checkBlack) tracker.consecutiveCount else 0,
                    screenContext = screenContext,
                    authPromptVisible = tree.authPromptVisible,
                    a11yEmptyWhileLocked = a11yEmptyLocked,
                    error = null,
                )
            } finally {
                if (gridBitmap !== scaledBitmap && gridBitmap !== maskedCopy && gridBitmap !== rawBitmap) {
                    gridBitmap?.recycle()
                }
                if (scaledBitmap !== maskedCopy && scaledBitmap !== rawBitmap) {
                    scaledBitmap?.recycle()
                }
                if (maskedCopy !== rawBitmap) {
                    maskedCopy?.recycle()
                }
            }
        }

    private fun computeLumaFromRaw(bitmap: Bitmap): LumaSignature {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return LumaSignature.fromArgb(IntArray(0), 0, 0)
        val sampleW = minOf(LUMA_SAMPLE_DIM, w)
        val sampleH = minOf(LUMA_SAMPLE_DIM, h)
        val sampled = IntArray(sampleW * sampleH)
        val rowBuffer = IntArray(w)
        for (sy in 0 until sampleH) {
            val srcY = ((sy * h) / sampleH).coerceIn(0, h - 1)
            bitmap.getPixels(rowBuffer, 0, w, 0, srcY, w, 1)
            val dstOffset = sy * sampleW
            for (sx in 0 until sampleW) {
                val srcX = ((sx * w) / sampleW).coerceIn(0, w - 1)
                sampled[dstOffset + sx] = rowBuffer[srcX]
            }
        }
        return LumaSignature.fromArgb(sampled, sampleW, sampleH)
    }

    private fun applyMaskRect(
        bitmap: Bitmap,
        rect: Rect,
    ) {
        val clipped = Rect(rect)
        if (!clipped.intersect(0, 0, bitmap.width, bitmap.height)) return
        val canvas = Canvas(bitmap)
        val paint =
            Paint().apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
        canvas.drawRect(clipped, paint)
    }

    private fun drawGridOverlay(
        bitmap: Bitmap,
        spec: GridOverlaySpec,
    ) {
        val canvas = Canvas(bitmap)
        val shadowLine =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(110, 0, 0, 0)
                strokeWidth = 3f
                style = Paint.Style.STROKE
            }
        val gridLine =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(150, 0, 229, 255)
                strokeWidth = 1.25f
                style = Paint.Style.STROKE
            }
        val labelBg =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(185, 10, 14, 22)
                style = Paint.Style.FILL
            }
        val textSizePx = (minOf(spec.width, spec.height) * 0.022f).coerceIn(12f, 22f)
        val labelText =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(245, 240, 250, 255)
                textSize = textSizePx
                isFakeBoldText = true
            }
        val fm = labelText.fontMetrics
        val padX = 4f
        val padY = 2f

        for (x in spec.verticalX) {
            val fx = x.toFloat()
            canvas.drawLine(fx, 0f, fx, spec.height.toFloat(), shadowLine)
            canvas.drawLine(fx, 0f, fx, spec.height.toFloat(), gridLine)
            val label = x.toString()
            val textW = labelText.measureText(label)
            val left = (fx - textW / 2f - padX).coerceIn(2f, (spec.width - textW - padX * 2f - 2f).coerceAtLeast(2f))
            val top = 4f
            val bottom = top + (fm.descent - fm.ascent) + padY * 2f
            canvas.drawRoundRect(RectF(left, top, left + textW + padX * 2f, bottom), 4f, 4f, labelBg)
            canvas.drawText(label, left + padX, top + padY - fm.ascent, labelText)
        }

        for (y in spec.horizontalY) {
            val fy = y.toFloat()
            canvas.drawLine(0f, fy, spec.width.toFloat(), fy, shadowLine)
            canvas.drawLine(0f, fy, spec.width.toFloat(), fy, gridLine)
            val label = y.toString()
            val textW = labelText.measureText(label)
            val boxH = (fm.descent - fm.ascent) + padY * 2f
            val left = 4f
            val top = (fy - boxH / 2f).coerceIn(2f, (spec.height - boxH - 2f).coerceAtLeast(2f))
            canvas.drawRoundRect(RectF(left, top, left + textW + padX * 2f, top + boxH), 4f, 4f, labelBg)
            canvas.drawText(label, left + padX, top + padY - fm.ascent, labelText)
        }
    }

    private fun encodeJpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        return out.toByteArray()
    }

    private fun writeShotAtomically(
        shotFile: File,
        bytes: ByteArray,
    ) {
        val parent = shotFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, ".${shotFile.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(shotFile)) {
            shotFile.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun emptyObservation(
        mode: DisplayMode,
        error: String,
        displayId: Int? = null,
    ): CapturedObservation =
        CapturedObservation(
            mode = mode,
            packageName = "",
            screenWidth = 0,
            screenHeight = 0,
            modelWidth = 0,
            modelHeight = 0,
            scale = 1.0f,
            nodes = emptyMap(),
            nodesText = "",
            treeHash = "",
            blindTree = true,
            hasWebView = false,
            gridDrawn = false,
            keyboardVisible = false,
            focusedInput = null,
            luma = null,
            shotFile = null,
            imageBytes = null,
            secureBlackFrame = false,
            consecutiveBlackFrames = if (mode == DisplayMode.Virtual) blackFrameTracker(displayId).consecutiveCount else 0,
            screenContext = "",
            error = error,
        )

    companion object {
        const val JPEG_QUALITY = 70
        const val MAX_RETAINED_SHOTS = 3
        const val GRID_DIVISIONS = 10
        const val BLACK_FRAME_THRESHOLD = 2
        const val LOCKED_BLACK_FRAME_THRESHOLD = 3
        private const val BLACK_FRAME_RECOVERY_RETRIES = 6
        private const val BLACK_FRAME_RECOVERY_DELAY_MS = 80L
        private const val LUMA_SAMPLE_DIM = 64
        private const val VIRTUAL_FRAME_RETRIES = 8
        private const val VIRTUAL_FRAME_WAKE_ATTEMPT = 2
        private const val VIRTUAL_FRAME_RETRY_DELAY_MS = 50L
        private const val REDRAW_FRAME_RETRIES = 6
        private const val REDRAW_FRAME_RETRY_DELAY_MS = 80L
        private const val FALLBACK_WIDTH = 1080
        private const val FALLBACK_HEIGHT = 2400
    }
}

internal suspend fun <T> recoverBlackVirtualFrame(
    initialFrame: T,
    isBlack: (T) -> Boolean,
    isValid: (T) -> Boolean = { true },
    retries: Int = 6,
    delayMs: Long = 80L,
    wakeDisplay: suspend () -> Unit,
    readLatest: () -> T?,
    sleep: suspend (Long) -> Unit = { delay(it) },
): T {
    if (!isValid(initialFrame) || !isBlack(initialFrame)) return initialFrame
    wakeDisplay()
    var latestValid = initialFrame
    repeat(retries.coerceAtLeast(1)) {
        if (delayMs > 0L) {
            sleep(delayMs)
        }
        val candidate = readLatest()
        if (candidate != null && isValid(candidate)) {
            latestValid = candidate
            if (!isBlack(candidate)) {
                return candidate
            }
        }
    }
    return latestValid
}
