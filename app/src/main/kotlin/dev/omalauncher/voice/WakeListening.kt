package dev.omalauncher.voice

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.system.declares
import dev.omalauncher.system.hasPermission
import kotlinx.coroutines.*
import java.io.File

internal object WakeListening {
    var running by mutableStateOf(false)
        private set
    var background by mutableStateOf(false)
        private set
    @Volatile private var generation = 0L
    private var service = java.lang.ref.WeakReference<WakeService>(null)

    fun stop() {
        generation++
        running = false
        background = false
        service.get()?.stopSelf()
        service.clear()
    }

    fun stopped(owner: WakeService) {
        if (service.get() === owner) stop()
    }

    fun allowed(context: Context) = context.declares(Manifest.permission.SYSTEM_ALERT_WINDOW) &&
        (android.os.Build.VERSION.SDK_INT < 34 || context.declares(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE)) && Settings.canDrawOverlays(context)

    fun start(context: Context, owner: WakeService? = null) {
        val app = context.applicationContext as App
        val runtime = app.runtime
        val manager = app.getSystemService(KeyguardManager::class.java)
        val power = app.getSystemService(android.os.PowerManager::class.java)
        val main = Handler(Looper.getMainLooper())
        fun ready() = !manager.isKeyguardLocked && power.isInteractive && app.hasPermission(Manifest.permission.RECORD_AUDIO) &&
            (owner == null || allowed(app)) && !runtime.speaker.speaking
        val dir = EdgePack.Asr.directory(app)
        if (!ready() || dir == null || !EdgePrefs.enabled(app, "asr") || runtime.agentHub.activeTab?.approvals?.isNotEmpty() == true) {
            owner?.stopSelf()
            return
        }
        Speech.cancelActive()
        val id = ++generation
        running = true
        service = java.lang.ref.WeakReference(owner)
        background = owner != null
        val tab = runtime.agentHub.activeTab
        val target = tab?.let { VoiceSession.AssistantTarget(it) }
        captureThread.execute {
            val text = runCatching {
                val profile = checkNotNull(Profile.Wake.load(app))
                detect(app, dir, profile, { id == generation && ready() }) { value ->
                    main.post { if (id == generation && ready()) owner?.display(value) }
                }
            }.getOrNull()
            main.post {
                if (id != generation) return@post
                stop()
                if (text.isNullOrBlank() || !ready() || tab !== runtime.agentHub.activeTab || target?.isCurrent(runtime.agentHub) == false) return@post
                if (runtime.routeVoice(app, CoroutineScope(Dispatchers.Main), text)) return@post
                if (target != null && tab.approvals.isEmpty() && runtime.bootstrap.rootfsReady && !runtime.linuxStopped) {
                    runtime.voice.tryAsk(text, target, spoken = true, guarded = true)
                }
            }
        }
    }

    private fun detect(context: Context, dir: File, profile: VoiceProfile, alive: () -> Boolean, display: (String) -> Unit): String? {
        val frames = mutableListOf<FloatArray>()
        val pcm = mutableListOf<FloatArray>()
        var silence = 0
        var ticks = 0
        var decoder: EdgeDecoder? = null
        val result = WakeTranscript(profile.word)
        try {
            recordVoice(context, false) { chunk ->
                if (!alive()) return@recordVoice false
                val current = decoder
                if (current != null) {
                    current.push(chunk)
                    ticks++
                    return@recordVoice !result.done && ticks < 320
                }
                val quiet = chunk.energy() < 0.003f
                silence = if (quiet) silence + 1 else 0
                if (silence >= 8) {
                    pcm.clear()
                    frames.clear()
                    return@recordVoice true
                }
                if (quiet && pcm.isEmpty()) return@recordVoice true
                pcm.add(chunk.copyOf())
                frames.add(runCatching { WakeTemplates.frame(chunk) }.getOrElse { FloatArray(16) })
                if (frames.size > 90) {
                    frames.removeAt(0)
                    pcm.removeAt(0)
                }
                if (!quiet && frames.size % 2 == 0 && profile.samples.count { WakeTemplates.matches(it, frames) } >= 2) {
                    display("")
                    val engine = EdgeNative.decoder(dir) { id, text, final ->
                        result.accept(id, text, final)?.let(display)
                    }
                    decoder = engine
                    pcm.forEach(engine::push)
                    pcm.clear()
                }
                alive()
            }
            if (!alive()) return null
            decoder?.finish()
            return result.command
        } finally {
            decoder?.close()
        }
    }
}

internal class WakeService : Service() {
    private var overlay: TextView? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START || !WakeListening.allowed(this) || !hasPermission(Manifest.permission.RECORD_AUDIO)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val channel = "edge-mic"
        val label = getString(R.string.edge_wake)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(channel, label, NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, WakeService::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(label).setContentText(getString(R.string.edge_background)).setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.voice_stop), stop).build()).build()
        startForeground(5862, notification)
        WakeListening.start(this, this)
        return START_NOT_STICKY
    }

    fun display(value: String) {
        runCatching {
            val view = overlay ?: TextView(this).also {
                it.setTextColor(android.graphics.Color.WHITE)
                it.setBackgroundColor(0xe01a5548.toInt())
                it.maxLines = 1
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT,
                )
                params.gravity = Gravity.TOP
                params.alpha = 0.75f
                getSystemService(WindowManager::class.java).addView(it, params)
                overlay = it
            }
            view.text = value
        }.onFailure { WakeListening.stop() }
    }

    override fun onDestroy() {
        WakeListening.stopped(this)
        overlay?.let { getSystemService(WindowManager::class.java).removeView(it) }
        super.onDestroy()
    }

    companion object {
        const val START = "dev.omalauncher.START_WAKE"
    }
}
