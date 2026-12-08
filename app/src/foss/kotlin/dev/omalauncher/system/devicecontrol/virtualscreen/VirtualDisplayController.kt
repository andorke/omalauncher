package dev.omalauncher.system.devicecontrol.virtualscreen

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager
import dev.omalauncher.BuildConfig
import dev.omalauncher.system.ShizukuContract
import dev.omalauncher.system.ShizukuHost
import dev.omalauncher.system.ShizukuState
import dev.omalauncher.system.devicecontrol.IVirtualScreenService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

data class DisplaySpec(
    val width: Int,
    val height: Int,
    val densityDpi: Int,
    val refreshRate: Float,
)

class VirtualDisplayController(
    private val context: Context,
    private val shizuku: ShizukuHost = ShizukuHost(context),
) {
    private val stateLock = Any()
    private val ioMutex = Mutex()
    private val generation = AtomicLong(0L)

    @Volatile
    var displayId: Int? = null
        private set

    @Volatile
    var displaySpec: DisplaySpec? = null
        private set

    @Volatile
    var imageReader: ImageReader? = null
        private set

    private var activeService: IVirtualScreenService? = null
    private var pendingBind: CompletableDeferred<IVirtualScreenService?>? = null

    private val serviceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context, VirtualScreenUserService::class.java))
            .daemon(false)
            .processNameSuffix(PROCESS_SUFFIX)
            .debuggable(BuildConfig.DEBUG)
            .version(SERVICE_VERSION)
            .tag(SERVICE_TAG)
    }

    private val serviceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?,
            ) {
                val svc = binder?.let { IVirtualScreenService.Stub.asInterface(it) }
                val deferred =
                    synchronized(stateLock) {
                        if (svc != null) activeService = svc
                        pendingBind.also { pendingBind = null }
                    }
                deferred?.complete(svc)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                val oldReader: ImageReader?
                val deferred: CompletableDeferred<IVirtualScreenService?>?
                synchronized(stateLock) {
                    activeService = null
                    displayId = null
                    displaySpec = null
                    oldReader = imageReader
                    imageReader = null
                    deferred = pendingBind.also { pendingBind = null }
                }
                deferred?.complete(null)
                runCatching { oldReader?.close() }
            }
        }

    suspend fun create(): Result<Int> {
        val myGen = generation.incrementAndGet()
        val state = shizuku.awaitState()
        if (state != ShizukuState.READY) {
            return Result.failure(IllegalStateException(ShizukuContract.denialMessage(state)))
        }
        if (generation.get() != myGen) {
            return Result.failure(CancellationException("virtual display creation superseded"))
        }

        val service =
            obtainService(myGen)
                ?: return Result.failure(
                    if (generation.get() != myGen) {
                        CancellationException("virtual display creation superseded")
                    } else {
                        IllegalStateException("failed to bind virtual screen user service")
                    },
                )

        return withContext(Dispatchers.IO) {
            ioMutex.withLock {
                if (generation.get() != myGen) {
                    return@withLock Result.failure(CancellationException("virtual display creation superseded"))
                }
                closeCurrentDisplayLocked(service, evacuate = false)
                val spec = resolveDisplaySpec()
                val reader = ImageReader.newInstance(spec.width, spec.height, PixelFormat.RGBA_8888, MAX_IMAGES)
                val createdId =
                    runCatching {
                        service.createDisplay(reader.surface, spec.width, spec.height, spec.densityDpi)
                    }.getOrElse { error ->
                        runCatching { reader.close() }
                        invalidateDeadService(service, error)
                        return@withLock Result.failure(error)
                    }
                if (generation.get() != myGen) {
                    runCatching { service.releaseDisplay(false) }
                    runCatching { reader.close() }
                    return@withLock Result.failure(CancellationException("virtual display creation superseded"))
                }
                if (createdId <= Display.DEFAULT_DISPLAY) {
                    runCatching { reader.close() }
                    return@withLock Result.failure(IllegalStateException("createDisplay returned invalid display id $createdId"))
                }
                synchronized(stateLock) {
                    if (generation.get() != myGen) {
                        runCatching { service.releaseDisplay(false) }
                        runCatching { reader.close() }
                        return@withLock Result.failure(CancellationException("virtual display creation superseded"))
                    }
                    displayId = createdId
                    displaySpec = spec
                    imageReader = reader
                }
                Result.success(createdId)
            }
        }
    }

    suspend fun teardown(evacuate: Boolean) {
        generation.incrementAndGet()
        cancelPendingBind()
        withContext(Dispatchers.IO) {
            ioMutex.withLock {
                val svc = synchronized(stateLock) { activeService }
                closeCurrentDisplayLocked(svc, evacuate)
            }
        }
    }

    suspend fun tap(
        x: Int,
        y: Int,
    ): Boolean = invokeInput { it.tap(x, y) }

    suspend fun swipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean = invokeInput { it.swipe(x1, y1, x2, y2, durationMs) }

    suspend fun key(keyCode: Int): Boolean = invokeInput { it.key(keyCode) }

    suspend fun pasteText(text: String): Boolean = invokeInput { it.pasteText(text) }

    suspend fun setClipboard(text: String): Boolean = invokeServiceCall { it.setClipboard(text) }

    fun destroy() {
        generation.incrementAndGet()
        cancelPendingBind()
        val (svc, reader) =
            synchronized(stateLock) {
                val currentSvc = activeService
                val currentReader = imageReader
                activeService = null
                displayId = null
                displaySpec = null
                imageReader = null
                currentSvc to currentReader
            }
        runCatching { reader?.close() }
        val cleanup = {
            runCatching { svc?.releaseDisplay(false) }
            runCatching { svc?.destroy() }
            runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, true) }
            Unit
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread(cleanup, "vscreen-destroy").apply { isDaemon = true }.start()
        } else {
            cleanup()
        }
    }

    private suspend fun invokeInput(block: (IVirtualScreenService) -> Boolean): Boolean {
        if (displayId == null) return false
        return invokeServiceCall(block)
    }

    private suspend fun invokeServiceCall(block: (IVirtualScreenService) -> Boolean): Boolean {
        val svc = aliveService() ?: return false
        return withContext(Dispatchers.IO) {
            runCatching { block(svc) }
                .onFailure { error ->
                    Log.w(TAG, "virtual screen service call failed", error)
                    invalidateDeadService(svc, error)
                }.getOrDefault(false)
        }
    }

    private fun closeCurrentDisplayLocked(
        svc: IVirtualScreenService?,
        evacuate: Boolean,
    ) {
        val reader =
            synchronized(stateLock) {
                val current = imageReader
                displayId = null
                displaySpec = null
                imageReader = null
                current
            }
        if (svc != null) {
            runCatching { svc.releaseDisplay(evacuate) }
        }
        runCatching { reader?.close() }
    }

    private fun aliveService(): IVirtualScreenService? {
        val svc = synchronized(stateLock) { activeService } ?: return null
        val alive =
            runCatching {
                val binder = svc.asBinder()
                binder.isBinderAlive && binder.pingBinder()
            }.getOrDefault(false)
        if (!alive) {
            synchronized(stateLock) {
                if (activeService === svc) activeService = null
            }
            return null
        }
        return svc
    }

    private suspend fun obtainService(expectedGen: Long): IVirtualScreenService? {
        aliveService()?.let { return it }
        val deferred = CompletableDeferred<IVirtualScreenService?>()
        val previous =
            synchronized(stateLock) {
                val existing = activeService
                if (existing != null) {
                    existing
                } else {
                    pendingBind?.cancel()
                    pendingBind = deferred
                    null
                }
            }
        if (previous != null) return previous

        val boundCall =
            runCatching {
                Shizuku.bindUserService(serviceArgs, serviceConnection)
            }
        if (boundCall.isFailure) {
            synchronized(stateLock) {
                if (pendingBind === deferred) pendingBind = null
            }
            deferred.cancel()
            return null
        }

        val service = withTimeoutOrNull(BIND_TIMEOUT_MS) { deferred.await() }
        if (service == null || generation.get() != expectedGen) {
            synchronized(stateLock) {
                if (pendingBind === deferred) pendingBind = null
            }
            if (service == null) {
                runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, false) }
            }
            return null
        }
        return service
    }

    private fun cancelPendingBind() {
        val deferred = synchronized(stateLock) { pendingBind.also { pendingBind = null } }
        deferred?.cancel()
    }

    private fun invalidateDeadService(
        svc: IVirtualScreenService,
        error: Throwable,
    ) {
        val dead = !runCatching { svc.asBinder().isBinderAlive }.getOrDefault(false)
        if (dead || error is android.os.DeadObjectException) {
            synchronized(stateLock) {
                if (activeService === svc) activeService = null
            }
        }
    }

    private fun resolveDisplaySpec(): DisplaySpec {
        val dm = context.getSystemService(DisplayManager::class.java)
        val d0 = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val refresh = d0?.refreshRate?.takeIf { it > 0f } ?: DEFAULT_REFRESH_HZ
        val fallbackMetrics = context.resources.displayMetrics
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = context.getSystemService(WindowManager::class.java)
            val bounds = wm?.maximumWindowMetrics?.bounds
            val width = bounds?.width()?.takeIf { it > 0 } ?: fallbackMetrics.widthPixels.takeIf { it > 0 } ?: FALLBACK_WIDTH
            val height = bounds?.height()?.takeIf { it > 0 } ?: fallbackMetrics.heightPixels.takeIf { it > 0 } ?: FALLBACK_HEIGHT
            val displayCtx = d0?.let { runCatching { context.createDisplayContext(it) }.getOrNull() }
            val density =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && wm != null) {
                    (wm.maximumWindowMetrics.density * DisplayMetrics.DENSITY_DEFAULT).roundToInt().takeIf { it > 0 }
                } else {
                    null
                }
                    ?: displayCtx?.resources?.displayMetrics?.densityDpi?.takeIf { it > 0 }
                    ?: fallbackMetrics.densityDpi.takeIf { it > 0 }
                    ?: FALLBACK_DPI
            return DisplaySpec(width, height, density, refresh)
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        d0?.getRealMetrics(metrics)
        val width = metrics.widthPixels.takeIf { it > 0 } ?: fallbackMetrics.widthPixels.takeIf { it > 0 } ?: FALLBACK_WIDTH
        val height = metrics.heightPixels.takeIf { it > 0 } ?: fallbackMetrics.heightPixels.takeIf { it > 0 } ?: FALLBACK_HEIGHT
        val density = metrics.densityDpi.takeIf { it > 0 } ?: fallbackMetrics.densityDpi.takeIf { it > 0 } ?: FALLBACK_DPI
        return DisplaySpec(width, height, density, refresh)
    }

    companion object {
        const val BIND_TIMEOUT_MS = 10_000L
        private const val PROCESS_SUFFIX = "vscreen"
        private const val SERVICE_TAG = "omalauncher-vscreen"
        private const val SERVICE_VERSION = 1
        private const val MAX_IMAGES = 2
        private const val DEFAULT_REFRESH_HZ = 60f
        private const val FALLBACK_WIDTH = 1080
        private const val FALLBACK_HEIGHT = 2400
        private const val FALLBACK_DPI = 420
        private const val TAG = "VirtualDisplayCtrl"
    }
}
