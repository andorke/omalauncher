package dev.omalauncher.voice

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import java.io.File
import java.util.Locale
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal fun asrTiming(event: String) {
    if (dev.omalauncher.BuildConfig.DEBUG) {
        android.util.Log.d("AsrTiming", "t=${android.os.SystemClock.elapsedRealtime()} $event")
    }
}

internal object AssistantAsr {
    private val worker = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private const val KEEP_SECONDS = 30L
    private const val MODEL_HEADROOM_BYTES = 384L * 1024 * 1024
    private var generation = 0L
    private var idle: Prepared? = null
    private var active = 0
    private var expiry: ScheduledFuture<*>? = null

    private class Prepared(val dir: File, val generation: Long) {
        @Volatile var receive: ((Long, String, Boolean) -> Unit)? = null
        val engine = EdgeNative.decoder(dir) { id, text, final -> receive?.invoke(id, text, final) }
    }

    private fun take(): Prepared? {
        expiry?.cancel(false)
        expiry = null
        return idle.also { idle = null }
    }

    private fun discard() {
        take()?.let {
            runCatching { it.engine.close() }
            asrTiming("released")
        }
    }

    fun clear() {
        if (!EdgeNative.available) return
        worker.execute {
            generation++
            discard()
        }
    }

    fun prepare(context: Context, source: VoiceSource = VoiceSource.Assistant) {
        if (!EdgeNative.available) return
        val app = context.applicationContext
        worker.execute {
            if (active > 0 || idle != null || !app.voiceUnlocked() ||
                app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return@execute
            val engines = AssistantVoice.options(app).engines(source)
            val dir = engines.asr(app, engines.locale(Locale.getDefault())) ?: return@execute
            if (!canKeep(app)) return@execute
            asrTiming("preparing")
            runCatching { keep(Prepared(dir, generation)) }.onFailure { asrTiming("prepare-failed") }
        }
    }

    private fun canKeep(context: Context): Boolean {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return false
        if (manager.isLowRamDevice) return false
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        return !memory.lowMemory && memory.availMem > memory.threshold + MODEL_HEADROOM_BYTES
    }

    private fun keep(decoder: Prepared) {
        discard()
        idle = decoder
        asrTiming("prepared")
        expiry = worker.schedule({ discard() }, KEEP_SECONDS, TimeUnit.SECONDS)
    }

    fun load(
        context: Context,
        dir: File,
        reuseDecoder: Boolean,
        receive: (Long, String, Boolean) -> Unit,
    ): Future<EdgeDecoder> = worker.submit<EdgeDecoder> {
        val engine = if (reuseDecoder) {
            open(context.applicationContext, dir, receive)
        } else {
            discard()
            EdgeNative.decoder(dir, receive)
        }
        asrTiming("ready")
        engine
    }

    fun abandon(loading: Future<EdgeDecoder>) {
        worker.execute {
            val engine = runCatching { loading.get() }.getOrNull() ?: return@execute
            if (engine is Lease) engine.release() else runCatching { engine.close() }
        }
    }

    private fun open(context: Context, dir: File, receive: (Long, String, Boolean) -> Unit): EdgeDecoder {
        val current = take()
        val decoder = if (current != null && current.dir == dir && current.generation == generation) {
            asrTiming("reuse")
            current
        } else {
            if (current != null) runCatching { current.engine.close() }
            Prepared(dir, generation)
        }
        active++
        decoder.receive = receive
        return Lease(context, decoder)
    }

    private class Lease(private val context: Context, private val decoder: Prepared) : EdgeDecoder {
        private var clean = true
        private var released = false

        override fun push(samples: FloatArray) {
            clean = false
            decoder.engine.push(samples)
        }

        override fun finish() {
            decoder.engine.finish()
            clean = true
        }

        override fun reset() {
            clean = false
            decoder.engine.reset()
        }

        override fun close() {
            worker.execute(::release)
        }

        fun release() {
            if (released) return
            released = true
            decoder.receive = null
            active--
            if (clean && active == 0 && generation == decoder.generation && context.voiceUnlocked() && canKeep(context)) {
                keep(decoder)
            } else {
                runCatching { decoder.engine.close() }
            }
        }
    }
}
