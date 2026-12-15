package dev.omalauncher.system.devicecontrol.virtualscreen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import androidx.annotation.Keep
import dev.omalauncher.system.devicecontrol.IVirtualScreenService
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.exitProcess

object VirtualScreenFlags {
    const val FLAG_PUBLIC = 1 shl 0
    const val FLAG_PRESENTATION = 1 shl 1
    const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
    const val FLAG_SUPPORTS_TOUCH = 1 shl 6
    const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
    const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    const val FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 1 shl 9
    const val FLAG_TRUSTED = 1 shl 10
    const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
    const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
    const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
    const val FLAG_OWN_FOCUS = 1 shl 14
    const val FLAG_DEVICE_DISPLAY_GROUP = 1 shl 15
    const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16

    fun forSdk(sdk: Int): Int {
        var flags =
            FLAG_PUBLIC or
                FLAG_PRESENTATION or
                FLAG_OWN_CONTENT_ONLY or
                FLAG_DESTROY_CONTENT_ON_REMOVAL or
                FLAG_SUPPORTS_TOUCH or
                FLAG_ROTATES_WITH_CONTENT
        if (sdk >= Build.VERSION_CODES.TIRAMISU) {
            flags =
                flags or
                    FLAG_TRUSTED or
                    FLAG_OWN_DISPLAY_GROUP or
                    FLAG_ALWAYS_UNLOCKED or
                    FLAG_TOUCH_FEEDBACK_DISABLED
        }
        if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            flags = flags or FLAG_OWN_FOCUS or FLAG_STEAL_TOP_FOCUS_DISABLED
        }
        return flags
    }
}

@Keep
class VirtualScreenUserService : IVirtualScreenService.Stub {
    private val baseContext: Context?
    private val displayLock = Any()
    private val lifecycleLock = Any()
    private val clipboardLock = Any()
    private val displays = LinkedHashMap<Int, VirtualDisplay>()
    private val displaySeq = AtomicInteger(0)
    private val powerCoordinator = VirtualDisplayPowerCoordinator(AndroidVirtualDisplayPowerOps())
    private var displayManagerRef: DisplayManager? = null
    private var displayListenerThread: HandlerThread? = null
    private var displayListenerRegistered = false

    private val displayListener =
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}

            override fun onDisplayRemoved(displayId: Int) {}

            override fun onDisplayChanged(displayId: Int) {
                if (hasDisplay(displayId)) {
                    powerCoordinator.onDisplayChanged(displayId)
                }
            }
        }

    @Volatile
    private var cachedClipboardManager: ClipboardManager? = null

    private val shellContext: FakeShellContext by lazy { FakeShellContext(resolveContext()) }

    private val setDisplayIdMethod: Method? by lazy {
        runCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    private val inputInjector: Pair<Any, Method>? by lazy { resolveInputInjector() }

    @Keep
    constructor() : super() {
        baseContext = null
    }

    @Keep
    constructor(context: Context) : super() {
        baseContext = context
    }

    override fun createDisplay(
        surface: Surface?,
        width: Int,
        height: Int,
        densityDpi: Int,
    ): Int {
        if (surface == null || width <= 0 || height <= 0 || densityDpi <= 0) {
            return Display.INVALID_DISPLAY
        }
        return synchronized(lifecycleLock) {
            val dm = buildDisplayManager(shellContext) ?: return@synchronized Display.INVALID_DISPLAY
            val d0Refresh =
                runCatching {
                    dm.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate?.takeIf { it > 0f }
                }.getOrNull() ?: DEFAULT_REFRESH_HZ
            val flags = VirtualScreenFlags.forSdk(Build.VERSION.SDK_INT)
            val name = "$DISPLAY_NAME-${displaySeq.incrementAndGet()}"
            val created =
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val config =
                            VirtualDisplayConfig.Builder(name, width, height, densityDpi)
                                .setFlags(flags)
                                .setSurface(surface)
                                .setRequestedRefreshRate(d0Refresh)
                                .build()
                        dm.createVirtualDisplay(config)
                    } else {
                        @Suppress("DEPRECATION")
                        dm.createVirtualDisplay(name, width, height, densityDpi, surface, flags)
                    }
                }.onFailure { error ->
                    Log.w(TAG, "createVirtualDisplay failed", error)
                }.getOrNull()
                    ?: return@synchronized Display.INVALID_DISPLAY
            val id = created.display?.displayId ?: Display.INVALID_DISPLAY
            if (id <= Display.DEFAULT_DISPLAY) {
                runCatching { created.release() }
                return@synchronized Display.INVALID_DISPLAY
            }
            synchronized(displayLock) {
                displays[id] = created
            }
            ensureDisplayListenerRegistered(dm)
            powerCoordinator.onDisplayCreated(id)
            configureDisplayIme(id)
            id
        }
    }

    override fun releaseDisplay(
        displayId: Int,
        evacuate: Boolean,
    ) {
        synchronized(lifecycleLock) {
            releaseDisplayLocked(displayId, evacuate)
        }
    }

    override fun releaseAll(evacuate: Boolean) {
        synchronized(lifecycleLock) {
            val snapshot =
                synchronized(displayLock) {
                    val entries = displays.entries.map { it.key to it.value }
                    displays.clear()
                    entries
                }
            for ((id, vd) in snapshot) {
                if (id > Display.DEFAULT_DISPLAY) {
                    handleTasksOnDisplay(id, evacuate)
                }
                powerCoordinator.onDisplayReleased(id)
                runCatching { vd.release() }
            }
            powerCoordinator.releaseAll()
        }
    }

    override fun ensureDisplayAwake(displayId: Int): Boolean {
        if (!hasDisplay(displayId)) return false
        return powerCoordinator.ensureDisplayAwake(displayId, forceWake = true)
    }

    override fun setDisplayKeepAwake(
        displayId: Int,
        awake: Boolean,
    ) {
        if (!hasDisplay(displayId)) return
        powerCoordinator.setKeepAwake(displayId, awake)
    }

    override fun grantTempDozeWhitelist(
        packageName: String?,
        durationMs: Long,
    ): Boolean {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty() || durationMs <= 0L) return false
        return powerCoordinator.grantTempDozeWhitelist(pkg, durationMs)
    }

    override fun tap(
        displayId: Int,
        x: Int,
        y: Int,
    ): Boolean {
        if (!hasDisplay(displayId)) return false
        powerCoordinator.noteUserActivity(displayId)
        val downTime = SystemClock.uptimeMillis()
        if (!injectMotion(displayId, downTime, downTime, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat())) {
            return false
        }
        SystemClock.sleep(HOLD_MS)
        return injectMotion(displayId, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x.toFloat(), y.toFloat())
    }

    override fun swipe(
        displayId: Int,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
    ): Boolean {
        if (!hasDisplay(displayId)) return false
        powerCoordinator.noteUserActivity(displayId)
        val clampedDuration = durationMs.coerceAtLeast(MIN_SWIPE_DURATION_MS)
        val steps = (clampedDuration / MOVE_STEP_MS).toInt().coerceIn(MIN_MOVE_STEPS, MAX_MOVE_STEPS)
        val stepSleepMs = (clampedDuration / steps).coerceAtLeast(1L)
        val downTime = SystemClock.uptimeMillis()
        if (!injectMotion(displayId, downTime, downTime, MotionEvent.ACTION_DOWN, x1.toFloat(), y1.toFloat())) {
            return false
        }
        for (i in 1..steps) {
            val fraction = i.toFloat() / steps.toFloat()
            val px = x1 + (x2 - x1) * fraction
            val py = y1 + (y2 - y1) * fraction
            SystemClock.sleep(stepSleepMs)
            injectMotion(displayId, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, px, py)
        }
        repeat(SETTLE_MOVES) {
            SystemClock.sleep(SETTLE_STEP_MS)
            injectMotion(displayId, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x2.toFloat(), y2.toFloat())
        }
        return injectMotion(displayId, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x2.toFloat(), y2.toFloat())
    }

    override fun key(
        displayId: Int,
        keyCode: Int,
    ): Boolean {
        if (!hasDisplay(displayId)) return false
        powerCoordinator.noteUserActivity(displayId)
        val downTime = SystemClock.uptimeMillis()
        val down =
            KeyEvent(
                downTime,
                downTime,
                KeyEvent.ACTION_DOWN,
                keyCode,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                0,
                InputDevice.SOURCE_KEYBOARD,
            )
        val downOk = injectEvent(down, displayId)
        val up =
            KeyEvent(
                downTime,
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyCode,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                0,
                InputDevice.SOURCE_KEYBOARD,
            )
        val upOk = injectEvent(up, displayId)
        return downOk && upOk
    }

    override fun pasteText(
        displayId: Int,
        text: String?,
    ): Boolean {
        if (!hasDisplay(displayId) || text == null) return false
        powerCoordinator.noteUserActivity(displayId)
        return synchronized(clipboardLock) {
            if (!setClipboardLocked(text)) return@synchronized false
            SystemClock.sleep(HOLD_MS)
            val pasted = key(displayId, KeyEvent.KEYCODE_PASTE)
            SystemClock.sleep(HOLD_MS)
            pasted
        }
    }

    override fun setClipboard(text: String?): Boolean {
        if (text == null) return false
        return synchronized(clipboardLock) {
            setClipboardLocked(text)
        }
    }

    override fun typeText(
        displayId: Int,
        text: String?,
    ): Boolean {
        if (!hasDisplay(displayId) || text == null) return false
        if (text.isEmpty()) return true
        powerCoordinator.noteUserActivity(displayId)
        val kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        val directEvents = runCatching { kcm.getEvents(text.toCharArray()) }.getOrNull()
        if (directEvents != null && directEvents.isNotEmpty()) {
            var allOk = true
            for (ev in directEvents) {
                val timed = KeyEvent.changeTimeRepeat(ev, SystemClock.uptimeMillis(), 0)
                if (!injectEvent(timed, displayId)) {
                    allOk = false
                }
                if (ev.action == KeyEvent.ACTION_UP) {
                    SystemClock.sleep(TYPE_KEY_STEP_MS)
                }
            }
            return allOk
        }
        @Suppress("DEPRECATION")
        val unicodeEvent = KeyEvent(SystemClock.uptimeMillis(), text, KeyCharacterMap.VIRTUAL_KEYBOARD, 0)
        return injectEvent(unicodeEvent, displayId)
    }

    private fun setClipboardLocked(text: String): Boolean =
        runCatching {
            val cm = clipboardManagerLocked() ?: return false
            cm.setPrimaryClip(ClipData.newPlainText(CLIPBOARD_LABEL, text))
            true
        }.onFailure { error ->
            Log.w(TAG, "setClipboard failed", error)
        }.getOrDefault(false)

    override fun destroy() {
        unregisterDisplayListener()
        releaseAll(false)
        powerCoordinator.releaseAll()
        exitProcess(0)
    }

    private fun releaseDisplayLocked(
        id: Int,
        evacuate: Boolean,
    ) {
        val vd = synchronized(displayLock) { displays.remove(id) } ?: return
        if (id > Display.DEFAULT_DISPLAY) {
            handleTasksOnDisplay(id, evacuate)
        }
        powerCoordinator.onDisplayReleased(id)
        runCatching { vd.release() }
    }

    private fun hasDisplay(id: Int): Boolean =
        id > Display.DEFAULT_DISPLAY && synchronized(displayLock) { displays.containsKey(id) }

    private fun resolveContext(): Context {
        baseContext?.let { return it }
        val atClass = Class.forName("android.app.ActivityThread")
        val current =
            atClass.getMethod("currentActivityThread").invoke(null)
                ?: atClass.getMethod("systemMain").invoke(null)
        return (atClass.getMethod("getSystemContext").invoke(current) as? Context)
            ?: error("system context unavailable")
    }

    private fun buildDisplayManager(ctx: Context): DisplayManager? =
        runCatching {
            val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            ctor.isAccessible = true
            ctor.newInstance(ctx)
        }.getOrElse {
            runCatching { ctx.getSystemService(DisplayManager::class.java) }.getOrNull()
        }

    private fun ensureDisplayListenerRegistered(dm: DisplayManager) {
        if (displayListenerRegistered) return
        val thread = HandlerThread("vscreen-display").apply { isDaemon = true; start() }
        val registered =
            runCatching {
                dm.registerDisplayListener(displayListener, Handler(thread.looper))
                true
            }.getOrDefault(false)
        if (registered) {
            displayManagerRef = dm
            displayListenerThread = thread
            displayListenerRegistered = true
        } else {
            runCatching { thread.quitSafely() }
        }
    }

    private fun unregisterDisplayListener() {
        if (!displayListenerRegistered) return
        displayListenerRegistered = false
        runCatching { displayManagerRef?.unregisterDisplayListener(displayListener) }
        displayManagerRef = null
        runCatching { displayListenerThread?.quitSafely() }
        displayListenerThread = null
    }

    private fun configureDisplayIme(id: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val wms = resolveWindowManagerService() ?: error("IWindowManager unavailable")
                val iwmClass = Class.forName("android.view.IWindowManager")
                val method =
                    iwmClass.getMethod(
                        "setDisplayImePolicy",
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    )
                method.isAccessible = true
                method.invoke(wms, id, DISPLAY_IME_POLICY_HIDE)
                Log.i(TAG, "setDisplayImePolicy($id, HIDE) applied")
            }.onFailure { error ->
                Log.w(TAG, "setDisplayImePolicy failed", error)
            }
        }
    }

    private fun resolveWindowManagerService(): Any? {
        val viaServiceManager =
            runCatching {
                val smClass = Class.forName("android.os.ServiceManager")
                val binder =
                    smClass.getMethod("getService", String::class.java)
                        .apply { isAccessible = true }
                        .invoke(null, Context.WINDOW_SERVICE) as? IBinder
                        ?: return@runCatching null
                val stubClass = Class.forName("android.view.IWindowManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java)
                    .apply { isAccessible = true }
                    .invoke(null, binder)
            }.getOrNull()
        if (viaServiceManager != null) return viaServiceManager
        return runCatching {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            wmgClass.getMethod("getWindowManagerService")
                .apply { isAccessible = true }
                .invoke(null)
        }.getOrNull()
    }

    private fun resolveActivityTaskManagerService(): Any? {
        val viaServiceManager =
            runCatching {
                val smClass = Class.forName("android.os.ServiceManager")
                val binder =
                    smClass.getMethod("getService", String::class.java)
                        .apply { isAccessible = true }
                        .invoke(null, ACTIVITY_TASK_SERVICE) as? IBinder
                        ?: return@runCatching null
                val stubClass = Class.forName("android.app.IActivityTaskManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java)
                    .apply { isAccessible = true }
                    .invoke(null, binder)
            }.getOrNull()
        if (viaServiceManager != null) return viaServiceManager
        return runCatching {
            val atmClass = Class.forName("android.app.ActivityTaskManager")
            atmClass.getMethod("getService")
                .apply { isAccessible = true }
                .invoke(null)
        }.getOrNull()
    }

    private fun handleTasksOnDisplay(
        id: Int,
        evacuate: Boolean,
    ) {
        runCatching {
            val service = resolveActivityTaskManagerService() ?: return
            val iAtmClass = Class.forName("android.app.IActivityTaskManager")
            val listMethod =
                iAtmClass.getMethod("getAllRootTaskInfosOnDisplay", Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
            val infos = listMethod.invoke(service, id) as? List<*> ?: return
            val moveMethod =
                if (evacuate) {
                    runCatching {
                        iAtmClass.getMethod(
                            "moveRootTaskToDisplay",
                            Int::class.javaPrimitiveType,
                            Int::class.javaPrimitiveType,
                        ).apply {
                            isAccessible = true
                        }
                    }.getOrNull()
                } else {
                    null
                }
            val removeMethod =
                runCatching {
                    iAtmClass.getMethod("removeTask", Int::class.javaPrimitiveType).apply {
                        isAccessible = true
                    }
                }.getOrNull()
            val taskIdField = Class.forName("android.app.TaskInfo").getField("taskId").apply { isAccessible = true }
            val ordered = if (evacuate) infos.asReversed() else infos
            for (info in ordered) {
                if (info == null) continue
                val taskId = taskIdField.getInt(info)
                if (evacuate && moveMethod != null) {
                    val moved = runCatching { moveMethod.invoke(service, taskId, Display.DEFAULT_DISPLAY) }.isSuccess
                    if (!moved) {
                        runCatching { removeMethod?.invoke(service, taskId) }
                    }
                } else {
                    runCatching { removeMethod?.invoke(service, taskId) }
                }
            }
        }.onFailure { error ->
            Log.w(TAG, "task cleanup on display $id failed", error)
        }
    }

    private fun injectMotion(
        id: Int,
        downTime: Long,
        eventTime: Long,
        action: Int,
        px: Float,
        py: Float,
    ): Boolean {
        val properties =
            arrayOf(
                MotionEvent.PointerProperties().apply {
                    this.id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                },
            )
        val coords =
            arrayOf(
                MotionEvent.PointerCoords().apply {
                    x = px
                    y = py
                    pressure = 1f
                    size = 1f
                },
            )
        val event =
            MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                1,
                properties,
                coords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        return try {
            injectEvent(event, id)
        } finally {
            event.recycle()
        }
    }

    private fun injectEvent(
        event: InputEvent,
        id: Int,
    ): Boolean {
        val (target, method) = inputInjector ?: return false
        return runCatching {
            setDisplayIdMethod?.invoke(event, id)
            (method.invoke(target, event, INJECT_INPUT_EVENT_MODE_ASYNC) as? Boolean) ?: false
        }.onFailure { error ->
            Log.w(TAG, "injectInputEvent failed", error)
        }.getOrDefault(false)
    }

    private fun resolveInputInjector(): Pair<Any, Method>? {
        val global =
            runCatching {
                val cls = Class.forName("android.hardware.input.InputManagerGlobal")
                val instance = cls.getMethod("getInstance").apply { isAccessible = true }.invoke(null) ?: return@runCatching null
                val method =
                    cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType).apply {
                        isAccessible = true
                    }
                instance to method
            }.getOrNull()
        if (global != null) return global

        return runCatching {
            val im =
                shellContext.getSystemService(InputManager::class.java)
                    ?: InputManager::class.java.getMethod("getInstance").apply { isAccessible = true }.invoke(null)
                    ?: return@runCatching null
            val method =
                InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                }
            im to method
        }.getOrNull()
    }

    private fun clipboardManagerLocked(): ClipboardManager? {
        cachedClipboardManager?.let { return it }
        return resolveClipboardManager()?.also { cachedClipboardManager = it }
    }

    private fun resolveClipboardManager(): ClipboardManager? {
        val looper = Looper.getMainLooper() ?: Looper.myLooper()
        if (looper != null) {
            val constructed =
                runCatching {
                    val ctor = ClipboardManager::class.java.getDeclaredConstructor(Context::class.java, Handler::class.java)
                    ctor.isAccessible = true
                    ctor.newInstance(shellContext, Handler(looper))
                }.getOrNull()
            if (constructed != null) return constructed
        }
        val pkgCtx =
            runCatching {
                shellContext.createPackageContext(FakeShellContext.SHELL_PACKAGE, 0)
            }.getOrNull()
        return pkgCtx?.getSystemService(ClipboardManager::class.java)
            ?: shellContext.getSystemService(ClipboardManager::class.java)
    }

    companion object {
        const val DISPLAY_NAME = "omalauncher-vscreen"
        const val HOLD_MS = 90L
        const val MOVE_STEP_MS = 12L
        const val MIN_MOVE_STEPS = 2
        const val MAX_MOVE_STEPS = 40
        const val MIN_SWIPE_DURATION_MS = 24L
        const val SETTLE_MOVES = 5
        const val SETTLE_STEP_MS = 28L
        private const val TYPE_KEY_STEP_MS = 10L
        private const val DISPLAY_IME_POLICY_HIDE = 2
        private const val ACTIVITY_TASK_SERVICE = "activity_task"
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val DEFAULT_REFRESH_HZ = 60f
        private const val CLIPBOARD_LABEL = "omalauncher"
        private const val TAG = "VirtualScreenSvc"
    }
}
