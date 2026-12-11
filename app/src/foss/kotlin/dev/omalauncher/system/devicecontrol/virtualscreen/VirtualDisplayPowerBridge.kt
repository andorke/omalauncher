package dev.omalauncher.system.devicecontrol.virtualscreen

import android.os.Binder
import android.os.IBinder
import android.os.SystemClock
import android.os.WorkSource
import android.util.Log
import android.view.Display
import java.lang.reflect.Method

interface VirtualDisplayPowerOps {
    fun isDisplayInteractive(displayId: Int): Boolean?

    fun wakeUpDisplay(
        displayId: Int,
        uptimeMs: Long,
    ): Boolean

    fun requestDisplayOn(displayId: Int): Boolean

    fun userActivity(
        displayId: Int,
        uptimeMs: Long,
    ): Boolean

    fun acquireDisplayWakeLock(
        token: Any,
        displayId: Int,
        tag: String,
    ): Boolean

    fun releaseWakeLock(token: Any): Boolean

    fun grantTempDozeWhitelist(
        packageName: String,
        durationMs: Long,
    ): Boolean
}

class VirtualDisplayPowerCoordinator(
    private val ops: VirtualDisplayPowerOps,
    private val tokenFactory: () -> Any = { Binder() },
    private val clockMs: () -> Long = { SystemClock.uptimeMillis() },
) {
    private val lock = Any()
    private val keepAwake = LinkedHashMap<Int, Boolean>()
    private val wakeTokens = LinkedHashMap<Int, Any>()
    private val lastRecoveryAtMs = LinkedHashMap<Int, Long>()
    private val lastWhitelistAtMs = LinkedHashMap<String, Long>()

    fun onDisplayCreated(displayId: Int): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        synchronized(lock) {
            keepAwake[displayId] = true
        }
        return ensureDisplayAwake(displayId, forceWake = false)
    }

    fun ensureDisplayAwake(
        displayId: Int,
        forceWake: Boolean = false,
    ): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        val allowed = synchronized(lock) { keepAwake[displayId] != false }
        if (!allowed) return false
        val now = clockMs()
        val interactive = ops.isDisplayInteractive(displayId)
        val woke =
            if (forceWake || interactive != true) {
                ops.wakeUpDisplay(displayId, now)
            } else {
                true
            }
        val powered = ops.requestDisplayOn(displayId)
        val lockHeld = ensureWakeLockLocked(displayId)
        val activity = ops.userActivity(displayId, now)
        return interactive == true || woke || powered || lockHeld || activity
    }

    fun onDisplayChanged(displayId: Int): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        val now = clockMs()
        val shouldCheck =
            synchronized(lock) {
                if (keepAwake[displayId] != true) return false
                val last = lastRecoveryAtMs[displayId] ?: Long.MIN_VALUE
                if (last != Long.MIN_VALUE && (now - last) < RECOVERY_DEBOUNCE_MS) {
                    false
                } else {
                    lastRecoveryAtMs[displayId] = now
                    true
                }
            }
        if (!shouldCheck) return false
        return if (ops.isDisplayInteractive(displayId) == false) {
            ensureDisplayAwake(displayId, forceWake = true)
        } else {
            false
        }
    }

    fun noteUserActivity(displayId: Int): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        val enabled = synchronized(lock) { keepAwake[displayId] == true }
        if (!enabled) return false
        return if (ops.isDisplayInteractive(displayId) == false) {
            ensureDisplayAwake(displayId, forceWake = true)
        } else {
            ensureWakeLockLocked(displayId)
            ops.userActivity(displayId, clockMs())
        }
    }

    fun setKeepAwake(
        displayId: Int,
        awake: Boolean,
    ) {
        if (displayId <= Display.DEFAULT_DISPLAY) return
        if (!awake) {
            val token =
                synchronized(lock) {
                    keepAwake[displayId] = false
                    wakeTokens.remove(displayId)
                }
            if (token != null) {
                ops.releaseWakeLock(token)
            }
            return
        }
        synchronized(lock) {
            keepAwake[displayId] = true
        }
        ensureDisplayAwake(displayId, forceWake = false)
    }

    fun onDisplayReleased(displayId: Int) {
        if (displayId <= Display.DEFAULT_DISPLAY) return
        val token =
            synchronized(lock) {
                keepAwake.remove(displayId)
                lastRecoveryAtMs.remove(displayId)
                wakeTokens.remove(displayId)
            }
        if (token != null) {
            ops.releaseWakeLock(token)
        }
    }

    fun releaseAll() {
        val tokens =
            synchronized(lock) {
                val snapshot = wakeTokens.values.toList()
                wakeTokens.clear()
                keepAwake.clear()
                lastRecoveryAtMs.clear()
                snapshot
            }
        for (token in tokens) {
            ops.releaseWakeLock(token)
        }
    }

    fun grantTempDozeWhitelist(
        packageName: String,
        durationMs: Long,
    ): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || durationMs <= 0L) return false
        val now = clockMs()
        val skip =
            synchronized(lock) {
                val prev = lastWhitelistAtMs[pkg] ?: Long.MIN_VALUE
                prev != Long.MIN_VALUE && (now - prev) < WHITELIST_DEBOUNCE_MS
            }
        if (skip) return true
        val ok = ops.grantTempDozeWhitelist(pkg, durationMs)
        if (ok) {
            synchronized(lock) {
                lastWhitelistAtMs[pkg] = now
            }
        }
        return ok
    }

    internal fun heldWakeLockCount(): Int = synchronized(lock) { wakeTokens.size }

    private fun ensureWakeLockLocked(displayId: Int): Boolean {
        val existing = synchronized(lock) { wakeTokens[displayId] }
        if (existing != null) return true
        val token = tokenFactory()
        val acquired = ops.acquireDisplayWakeLock(token, displayId, "$WAKELOCK_TAG_PREFIX-$displayId")
        if (!acquired) return false
        val keep =
            synchronized(lock) {
                if (keepAwake[displayId] == true && !wakeTokens.containsKey(displayId)) {
                    wakeTokens[displayId] = token
                    true
                } else {
                    false
                }
            }
        if (!keep) {
            ops.releaseWakeLock(token)
            return synchronized(lock) { wakeTokens.containsKey(displayId) }
        }
        return true
    }

    companion object {
        const val RECOVERY_DEBOUNCE_MS = 1_000L
        const val WHITELIST_DEBOUNCE_MS = 90_000L
        const val DEFAULT_TEMP_WHITELIST_MS = 300_000L
        private const val WAKELOCK_TAG_PREFIX = "omalauncher-vd"
    }
}

class AndroidVirtualDisplayPowerOps : VirtualDisplayPowerOps {
    private val serviceManagerGet: Method? by lazy {
        runCatching {
            Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    private val powerService: Any? by lazy {
        resolveBinderInterface("power", "android.os.IPowerManager\$Stub")
    }

    private val displayService: Any? by lazy {
        resolveBinderInterface("display", "android.hardware.display.IDisplayManager\$Stub")
    }

    private val displayManagerGlobal: Any? by lazy {
        runCatching {
            Class.forName("android.hardware.display.DisplayManagerGlobal")
                .getMethod("getInstance")
                .apply { isAccessible = true }
                .invoke(null)
        }.getOrNull()
    }

    private val deviceIdleService: Any? by lazy {
        resolveBinderInterface("deviceidle", "android.os.IDeviceIdleController\$Stub")
    }

    private val isDisplayInteractiveMethod: Method? by lazy {
        resolveMethod(powerService, "isDisplayInteractive", Int::class.javaPrimitiveType)
    }

    private val wakeUpWithDisplayIdMethod: Method? by lazy {
        resolveMethod(
            powerService,
            "wakeUpWithDisplayId",
            Long::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
            String::class.java,
            Int::class.javaPrimitiveType,
        )
    }

    private val userActivityMethod: Method? by lazy {
        resolveMethod(
            powerService,
            "userActivity",
            Int::class.javaPrimitiveType,
            Long::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )
    }

    private val acquireWakeLockMethod: Method? by lazy {
        runCatching {
            val cbClass = Class.forName("android.os.IWakeLockCallback")
            resolveMethod(
                powerService,
                "acquireWakeLock",
                IBinder::class.java,
                Int::class.javaPrimitiveType,
                String::class.java,
                String::class.java,
                WorkSource::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                cbClass,
            )
        }.getOrNull()
    }

    private val releaseWakeLockMethod: Method? by lazy {
        resolveMethod(powerService, "releaseWakeLock", IBinder::class.java, Int::class.javaPrimitiveType)
    }

    private val requestDisplayPowerIntTarget: Pair<Any, Method>? by lazy {
        resolvePair(displayService, "requestDisplayPower", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            ?: resolvePair(displayManagerGlobal, "requestDisplayPower", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
    }

    private val requestDisplayPowerBoolTarget: Pair<Any, Method>? by lazy {
        resolvePair(displayService, "requestDisplayPower", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            ?: resolvePair(displayManagerGlobal, "requestDisplayPower", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
    }

    private val addTempWhitelistMethod: Method? by lazy {
        resolveMethod(
            deviceIdleService,
            "addPowerSaveTempWhitelistApp",
            String::class.java,
            Long::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
        )
    }

    override fun isDisplayInteractive(displayId: Int): Boolean? {
        if (displayId <= Display.DEFAULT_DISPLAY) return null
        val svc = powerService ?: return null
        val method = isDisplayInteractiveMethod ?: return null
        return runCatching { method.invoke(svc, displayId) as? Boolean }.getOrNull()
    }

    override fun wakeUpDisplay(
        displayId: Int,
        uptimeMs: Long,
    ): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        val svc = powerService ?: return false
        val method = wakeUpWithDisplayIdMethod ?: return false
        return runCatching {
            method.invoke(svc, uptimeMs, WAKE_REASON_APPLICATION, WAKE_DETAILS, FakeShellContext.SHELL_PACKAGE, displayId)
            true
        }.onFailure { error ->
            Log.w(TAG, "wakeUpWithDisplayId($displayId) failed", error)
        }.getOrDefault(false)
    }

    override fun requestDisplayOn(displayId: Int): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        requestDisplayPowerIntTarget?.let { (target, method) ->
            return runCatching {
                method.invoke(target, displayId, Display.STATE_ON)
                true
            }.onFailure { error ->
                Log.w(TAG, "requestDisplayPower(int) failed for $displayId", error)
            }.getOrDefault(false)
        }
        requestDisplayPowerBoolTarget?.let { (target, method) ->
            return runCatching {
                method.invoke(target, displayId, true)
                true
            }.onFailure { error ->
                Log.w(TAG, "requestDisplayPower(bool) failed for $displayId", error)
            }.getOrDefault(false)
        }
        return false
    }

    override fun userActivity(
        displayId: Int,
        uptimeMs: Long,
    ): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        val svc = powerService ?: return false
        val method = userActivityMethod ?: return false
        return runCatching {
            method.invoke(svc, displayId, uptimeMs, USER_ACTIVITY_EVENT_OTHER, 0)
            true
        }.onFailure { error ->
            Log.w(TAG, "userActivity($displayId) failed", error)
        }.getOrDefault(false)
    }

    override fun acquireDisplayWakeLock(
        token: Any,
        displayId: Int,
        tag: String,
    ): Boolean {
        if (displayId <= Display.DEFAULT_DISPLAY) return false
        val binder = token as? IBinder ?: return false
        val svc = powerService ?: return false
        val method = acquireWakeLockMethod ?: return false
        return runCatching {
            method.invoke(
                svc,
                binder,
                SCREEN_DIM_WAKE_LOCK,
                tag,
                FakeShellContext.SHELL_PACKAGE,
                null,
                null,
                displayId,
                null,
            )
            true
        }.onFailure { error ->
            Log.w(TAG, "acquireWakeLock($displayId) failed", error)
        }.getOrDefault(false)
    }

    override fun releaseWakeLock(token: Any): Boolean {
        val binder = token as? IBinder ?: return false
        val svc = powerService ?: return false
        val method = releaseWakeLockMethod ?: return false
        return runCatching {
            method.invoke(svc, binder, 0)
            true
        }.onFailure { error ->
            Log.w(TAG, "releaseWakeLock failed", error)
        }.getOrDefault(false)
    }

    override fun grantTempDozeWhitelist(
        packageName: String,
        durationMs: Long,
    ): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || durationMs <= 0L) return false
        val svc = deviceIdleService ?: return false
        val method = addTempWhitelistMethod ?: return false
        return runCatching {
            method.invoke(svc, pkg, durationMs, USER_ID_SYSTEM, REASON_CODE_UNKNOWN, WAKE_DETAILS)
            true
        }.onFailure { error ->
            Log.w(TAG, "addPowerSaveTempWhitelistApp($pkg) failed", error)
        }.getOrDefault(false)
    }

    private fun resolveBinderInterface(
        serviceName: String,
        stubClassName: String,
    ): Any? =
        runCatching {
            val binder = serviceManagerGet?.invoke(null, serviceName) as? IBinder ?: return@runCatching null
            val stubClass = Class.forName(stubClassName)
            stubClass.getMethod("asInterface", IBinder::class.java).apply { isAccessible = true }.invoke(null, binder)
        }.getOrNull()

    private fun resolveMethod(
        target: Any?,
        name: String,
        vararg parameterTypes: Class<*>?,
    ): Method? {
        val instance = target ?: return null
        val nonNullTypes = parameterTypes.map { it ?: return null }.toTypedArray()
        return runCatching {
            instance.javaClass.getMethod(name, *nonNullTypes).apply { isAccessible = true }
        }.getOrNull()
    }

    private fun resolvePair(
        target: Any?,
        name: String,
        vararg parameterTypes: Class<*>?,
    ): Pair<Any, Method>? {
        val instance = target ?: return null
        val method = resolveMethod(instance, name, *parameterTypes) ?: return null
        return instance to method
    }

    companion object {
        private const val SCREEN_DIM_WAKE_LOCK = 0x00000006
        private const val WAKE_REASON_APPLICATION = 2
        private const val USER_ACTIVITY_EVENT_OTHER = 0
        private const val USER_ID_SYSTEM = 0
        private const val REASON_CODE_UNKNOWN = 0
        private const val WAKE_DETAILS = "omalauncher-vd"
        private const val TAG = "VirtualDisplayPower"
    }
}
