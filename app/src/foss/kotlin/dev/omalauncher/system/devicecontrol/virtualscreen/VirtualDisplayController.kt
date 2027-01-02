package dev.omalauncher.system.devicecontrol.virtualscreen

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Display
import dev.omalauncher.BuildConfig
import dev.omalauncher.system.ShizukuContract
import dev.omalauncher.system.ShizukuHost
import dev.omalauncher.system.ShizukuState
import dev.omalauncher.system.devicecontrol.IVirtualScreenService
import dev.omalauncher.system.devicecontrol.MAX_VIRTUAL_SESSIONS
import dev.omalauncher.system.devicecontrol.ScreenScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicLong

data class DisplaySpec(
    val width: Int,
    val height: Int,
    val densityDpi: Int,
)

internal fun virtualDisplaySpec(width: Int, height: Int, densityDpi: Int): DisplaySpec {
    val density = (densityDpi * ScreenScale.factor(width, height)).toInt().coerceAtLeast(1)
    fun pixels(size: Int) = (size.toLong() * density / densityDpi).toInt().coerceAtLeast(1)
    return DisplaySpec(pixels(width), pixels(height), density)
}

private data class VirtualDisplaySlot(
    val displayId: Int,
    val spec: DisplaySpec,
    val imageReader: ImageReader,
)

class VirtualDisplayController(
    private val context: Context,
    private val shizuku: ShizukuHost = ShizukuHost(context),
    private val maxDisplays: Int = MAX_VIRTUAL_DISPLAYS,
) {
    private val stateLock = Any()
    private val ioMutex = Mutex()
    private val destroyGeneration = AtomicLong(0L)
    private val slots = LinkedHashMap<Int, VirtualDisplaySlot>()

    val displayId: Int?
        get() = synchronized(stateLock) { slots.keys.lastOrNull() }

    val displaySpec: DisplaySpec?
        get() = synchronized(stateLock) { slots.values.lastOrNull()?.spec }

    val imageReader: ImageReader?
        get() = synchronized(stateLock) { slots.values.lastOrNull()?.imageReader }

    fun displaySpec(displayId: Int): DisplaySpec? = synchronized(stateLock) { slots[displayId]?.spec }

    fun imageReader(displayId: Int): ImageReader? = synchronized(stateLock) { slots[displayId]?.imageReader }

    fun activeDisplayIds(): List<Int> = synchronized(stateLock) { slots.keys.toList() }

    fun activeCount(): Int = synchronized(stateLock) { slots.size }

    private var activeService: IVirtualScreenService? = null
    private var pendingBind: CompletableDeferred<IVirtualScreenService?>? = null
    private var destroyed = false

    private val serviceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context, VirtualScreenUserService::class.java))
            .daemon(false)
            .processNameSuffix(PROCESS_SUFFIX)
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
            .tag(SERVICE_TAG)
    }

    private val serviceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?,
            ) {
                val svc = binder?.let { IVirtualScreenService.Stub.asInterface(it) }
                var wasDestroyed = false
                val deferred =
                    synchronized(stateLock) {
                        wasDestroyed = destroyed
                        if (!wasDestroyed && svc != null) {
                            activeService = svc
                        }
                        pendingBind.also { pendingBind = null }
                    }
                if (wasDestroyed) {
                    deferred?.complete(null)
                    runCatching { Shizuku.unbindUserService(serviceArgs, this, true) }
                    return
                }
                deferred?.complete(svc)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                val oldReaders: List<ImageReader>
                val deferred: CompletableDeferred<IVirtualScreenService?>?
                synchronized(stateLock) {
                    activeService = null
                    oldReaders = slots.values.map { it.imageReader }
                    slots.clear()
                    deferred = pendingBind.also { pendingBind = null }
                }
                deferred?.complete(null)
                oldReaders.forEach { runCatching { it.close() } }
            }
        }

    suspend fun create(): Result<Int> {
        val genSnapshot = destroyGeneration.get()
        synchronized(stateLock) {
            if (destroyed) {
                return Result.failure(IllegalStateException("virtual display controller destroyed"))
            }
            if (slots.size >= maxDisplays) {
                return Result.failure(IllegalStateException("maximum virtual displays ($maxDisplays) active"))
            }
        }
        val state = shizuku.awaitState()
        if (state != ShizukuState.READY) {
            return Result.failure(IllegalStateException(ShizukuContract.denialMessage(state)))
        }
        if (destroyGeneration.get() != genSnapshot) {
            return Result.failure(CancellationException("virtual display creation superseded"))
        }

        val service =
            obtainService(genSnapshot)
                ?: return Result.failure(
                    if (destroyGeneration.get() != genSnapshot) {
                        CancellationException("virtual display creation superseded")
                    } else {
                        IllegalStateException("failed to bind virtual screen user service")
                    },
                )

        return withContext(Dispatchers.IO) {
            ioMutex.withLock {
                synchronized(stateLock) {
                    if (destroyGeneration.get() != genSnapshot || destroyed) {
                        return@withLock Result.failure(CancellationException("virtual display creation superseded"))
                    }
                    if (slots.size >= maxDisplays) {
                        return@withLock Result.failure(IllegalStateException("maximum virtual displays ($maxDisplays) active"))
                    }
                }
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
                if (destroyGeneration.get() != genSnapshot) {
                    if (createdId > Display.DEFAULT_DISPLAY) {
                        runCatching { service.releaseDisplay(createdId, false) }
                    }
                    runCatching { reader.close() }
                    return@withLock Result.failure(CancellationException("virtual display creation superseded"))
                }
                if (createdId <= Display.DEFAULT_DISPLAY) {
                    runCatching { reader.close() }
                    return@withLock Result.failure(IllegalStateException("createDisplay returned invalid display id $createdId"))
                }
                val committed =
                    synchronized(stateLock) {
                        if (destroyGeneration.get() != genSnapshot || destroyed || slots.size >= maxDisplays) {
                            false
                        } else {
                            slots[createdId] = VirtualDisplaySlot(createdId, spec, reader)
                            true
                        }
                    }
                if (!committed) {
                    runCatching { service.releaseDisplay(createdId, false) }
                    runCatching { reader.close() }
                    return@withLock Result.failure(CancellationException("virtual display creation superseded"))
                }
                Result.success(createdId)
            }
        }
    }

    suspend fun teardown(evacuate: Boolean) {
        val targetId = displayId ?: return
        teardown(targetId, evacuate)
    }

    suspend fun teardown(
        displayId: Int,
        evacuate: Boolean,
    ) {
        withContext(Dispatchers.IO) {
            ioMutex.withLock {
                val svc = synchronized(stateLock) { activeService }
                closeDisplayLocked(svc, displayId, evacuate)
            }
        }
    }

    suspend fun teardownAll(evacuate: Boolean) {
        destroyGeneration.incrementAndGet()
        cancelPendingBind()
        withContext(Dispatchers.IO) {
            ioMutex.withLock {
                val svc = synchronized(stateLock) { activeService }
                val removed =
                    synchronized(stateLock) {
                        val all = slots.values.toList()
                        slots.clear()
                        all
                    }
                if (svc != null) {
                    runCatching { svc.releaseAll(evacuate) }
                }
                removed.forEach { runCatching { it.imageReader.close() } }
            }
        }
    }

    suspend fun tap(
        x: Int,
        y: Int,
    ): Boolean {
        val id = displayId ?: return false
        return tap(id, x, y)
    }

    suspend fun tap(
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean = invokeInput(displayId) { it.tap(displayId, x, y) }

    suspend fun swipe(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean {
        val id = displayId ?: return false
        return swipe(id, x1, y1, x2, y2, durationMs)
    }

    suspend fun swipe(
        displayId: Int,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean = invokeInput(displayId) { it.swipe(displayId, x1, y1, x2, y2, durationMs) }

    suspend fun key(keyCode: Int): Boolean {
        val id = displayId ?: return false
        return key(id, keyCode)
    }

    suspend fun key(
        displayId: Int,
        keyCode: Int,
    ): Boolean = invokeInput(displayId) { it.key(displayId, keyCode) }

    suspend fun pasteText(text: String): Boolean {
        val id = displayId ?: return false
        return pasteText(id, text)
    }

    suspend fun pasteText(
        displayId: Int,
        text: String,
    ): Boolean = invokeInput(displayId) { it.pasteText(displayId, text) }

    suspend fun typeText(
        displayId: Int,
        text: String,
    ): Boolean = invokeInput(displayId) { it.typeText(displayId, text) }

    suspend fun setClipboard(text: String): Boolean = invokeServiceCall { it.setClipboard(text) }

    suspend fun ensureDisplayAwake(displayId: Int): Boolean = invokeInput(displayId) { it.ensureDisplayAwake(displayId) }

    suspend fun ensureAllDisplaysAwake() {
        for (id in activeDisplayIds()) {
            ensureDisplayAwake(id)
        }
    }

    suspend fun setDisplayKeepAwake(
        displayId: Int,
        awake: Boolean,
    ) {
        invokeInput(displayId) {
            it.setDisplayKeepAwake(displayId, awake)
            true
        }
    }

    suspend fun grantTempDozeWhitelist(
        packageName: String,
        durationMs: Long = VirtualDisplayPowerCoordinator.DEFAULT_TEMP_WHITELIST_MS,
    ): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || durationMs <= 0L) return false
        return invokeServiceCall { it.grantTempDozeWhitelist(pkg, durationMs) }
    }

    fun destroy() {
        destroyGeneration.incrementAndGet()
        val (svc, readers, pending) =
            synchronized(stateLock) {
                destroyed = true
                val currentSvc = activeService
                val currentReaders = slots.values.map { it.imageReader }
                val currentPending = pendingBind
                activeService = null
                slots.clear()
                pendingBind = null
                Triple(currentSvc, currentReaders, currentPending)
            }
        pending?.complete(null)
        readers.forEach { runCatching { it.close() } }
        val cleanup = {
            runCatching { svc?.releaseAll(false) }
            runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, true) }
            Unit
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread(cleanup, "vscreen-destroy").apply { isDaemon = true }.start()
        } else {
            cleanup()
        }
    }

    private suspend fun invokeInput(
        displayId: Int,
        block: (IVirtualScreenService) -> Boolean,
    ): Boolean {
        val exists = synchronized(stateLock) { slots.containsKey(displayId) }
        if (!exists) return false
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

    private fun closeDisplayLocked(
        svc: IVirtualScreenService?,
        displayId: Int,
        evacuate: Boolean,
    ) {
        val slot = synchronized(stateLock) { slots.remove(displayId) }
        if (svc != null && displayId > Display.DEFAULT_DISPLAY) {
            runCatching { svc.releaseDisplay(displayId, evacuate) }
        }
        runCatching { slot?.imageReader?.close() }
    }

    private fun aliveService(): IVirtualScreenService? {
        val svc =
            synchronized(stateLock) {
                if (destroyed) return null
                activeService
            } ?: return null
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
        var oldPending: CompletableDeferred<IVirtualScreenService?>? = null
        var isDestroyed = false
        val existing =
            synchronized(stateLock) {
                if (destroyed) {
                    isDestroyed = true
                    null
                } else {
                    val active = activeService
                    if (active == null) {
                        oldPending = pendingBind
                        pendingBind = deferred
                    }
                    active
                }
            }
        oldPending?.complete(null)
        if (isDestroyed) return null
        if (existing != null) return existing

        val boundCall =
            runCatching {
                Shizuku.bindUserService(serviceArgs, serviceConnection)
            }
        if (boundCall.isFailure) {
            synchronized(stateLock) {
                if (pendingBind === deferred) pendingBind = null
            }
            deferred.complete(null)
            return null
        }

        val service = withTimeoutOrNull(BIND_TIMEOUT_MS) { deferred.await() }
        val isDestroyedNow =
            synchronized(stateLock) {
                if (pendingBind === deferred) pendingBind = null
                destroyed
            }
        if (isDestroyedNow || destroyGeneration.get() != expectedGen) {
            return null
        }
        if (service == null) {
            runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, false) }
            return null
        }
        return service
    }

    private fun cancelPendingBind() {
        val deferred = synchronized(stateLock) { pendingBind.also { pendingBind = null } }
        deferred?.complete(null)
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
        val mode = d0?.mode
        val displayCtx = d0?.let { runCatching { context.createDisplayContext(it) }.getOrNull() }
        val metrics = displayCtx?.resources?.displayMetrics ?: context.resources.displayMetrics
        val width = mode?.physicalWidth?.takeIf { it > 0 } ?: metrics.widthPixels.takeIf { it > 0 } ?: FALLBACK_WIDTH
        val height = mode?.physicalHeight?.takeIf { it > 0 } ?: metrics.heightPixels.takeIf { it > 0 } ?: FALLBACK_HEIGHT
        val density = metrics.densityDpi.takeIf { it > 0 } ?: FALLBACK_DPI
        return virtualDisplaySpec(width, height, density)
    }

    companion object {
        const val BIND_TIMEOUT_MS = 10_000L
        const val MAX_VIRTUAL_DISPLAYS = MAX_VIRTUAL_SESSIONS
        private const val PROCESS_SUFFIX = "vscreen"
        private const val SERVICE_TAG = "omalauncher-vscreen"
        private const val MAX_IMAGES = 2
        private const val FALLBACK_WIDTH = 1080
        private const val FALLBACK_HEIGHT = 2400
        private const val FALLBACK_DPI = 420
        private const val TAG = "VirtualDisplayCtrl"
    }
}
