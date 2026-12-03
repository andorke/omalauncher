package dev.omalauncher.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ShizukuHost(
    private val context: Context,
) {
    val available: Boolean = true

    fun state(): ShizukuState = probeState().first

    fun ready(): Boolean = state() == ShizukuState.READY

    suspend fun awaitState(timeoutMs: Long = ShizukuContract.BINDER_WAIT_MS): ShizukuState {
        val attempts = (timeoutMs / ShizukuContract.BINDER_POLL_MS).toInt().coerceAtLeast(1)
        return ShizukuContract.awaitState(
            maxAttempts = attempts,
            delayStep = { waitForBinderStep(ShizukuContract.BINDER_POLL_MS) },
            probe = ::probeState,
        )
    }

    fun observe(onChange: () -> Unit): () -> Unit {
        val received = Shizuku.OnBinderReceivedListener { onChange() }
        val dead = Shizuku.OnBinderDeadListener { onChange() }
        val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> onChange() }
        runCatching { Shizuku.addBinderReceivedListenerSticky(received) }
        runCatching { Shizuku.addBinderDeadListener(dead) }
        runCatching { Shizuku.addRequestPermissionResultListener(permission) }
        return {
            runCatching { Shizuku.removeBinderReceivedListener(received) }
            runCatching { Shizuku.removeBinderDeadListener(dead) }
            runCatching { Shizuku.removeRequestPermissionResultListener(permission) }
        }
    }

    fun openManager() {
        runCatching {
            val intent =
                context.packageManager.getLaunchIntentForPackage(ShizukuContract.MANAGER_PACKAGE)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ?: return
            context.startActivity(intent)
        }
    }

    fun requestPermission() {
        val current = state()
        val rationale =
            if (current == ShizukuState.PERMISSION_REQUIRED || current == ShizukuState.PERMISSION_DESYNC) {
                runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
            } else {
                false
            }
        if (ShizukuContract.shouldRequestPermissionDialog(current, rationale)) {
            runCatching { Shizuku.requestPermission(0) }.onFailure { openManager() }
        } else if (current != ShizukuState.NOT_INSTALLED) {
            openManager()
        }
    }

    internal suspend fun exec(
        command: String,
        timeoutMs: Long = ShizukuContract.DEFAULT_TIMEOUT_MS,
    ): PhoneBridge.Answer {
        if (command.isBlank()) return PhoneBridge.Answer.Usage("shell <command>")
        val current = awaitState()
        if (current != ShizukuState.READY) {
            return PhoneBridge.Answer.Denied(ShizukuContract.denialMessage(current))
        }
        return withContext(Dispatchers.IO) {
            val proc =
                startShellProcess(command).getOrElse { e ->
                    return@withContext PhoneBridge.Answer.Error("shell: ${e.message ?: "failed to start"}")
                }
            val stdoutRef = AtomicReference("")
            val stderrRef = AtomicReference("")
            val tOut = readStreamAsync(proc.inputStream, stdoutRef)
            val tErr = readStreamAsync(proc.errorStream, stderrRef)
            val finished =
                runCatching { proc.waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS) }.getOrElse { error ->
                    runCatching { proc.destroy() }
                    tOut.join(1_000L)
                    tErr.join(1_000L)
                    return@withContext PhoneBridge.Answer.Error("shell wait failed: ${error.message ?: error.javaClass.simpleName}")
                }
            if (!finished) {
                runCatching { proc.destroy() }
                tOut.join(1_000L)
                tErr.join(1_000L)
                return@withContext PhoneBridge.Answer.Error("shell timed out after ${timeoutMs / 1_000L}s")
            }
            tOut.join(2_000L)
            tErr.join(2_000L)
            val (stdout, outCut) = ShizukuContract.truncate(stdoutRef.get())
            val (stderr, errCut) = ShizukuContract.truncate(stderrRef.get())
            PhoneBridge.Answer.Ok(
                Obj(
                    mapOf(
                        "exitCode" to Num(proc.exitValue().toDouble()),
                        "stdout" to Str(stdout),
                        "stderr" to Str(stderr),
                        "truncated" to bool(outCut || errCut),
                    ),
                ),
            )
        }
    }

    private suspend fun startShellProcess(command: String): Result<ShizukuRemoteProcess> {
        val first = runCatching { newProcess(arrayOf("sh", "-c", command)) }
        if (first.isSuccess) return first
        if (awaitState() != ShizukuState.READY) return first
        return runCatching { newProcess(arrayOf("sh", "-c", command)) }
    }

    private fun probeState(): Pair<ShizukuState, Boolean> {
        val installed = isManagerInstalled()
        if (!installed) {
            return ShizukuState.NOT_INSTALLED to false
        }
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            return ShizukuState.NOT_RUNNING to false
        }
        val preV11 = runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        val apiV23Granted =
            runCatching {
                context.checkSelfPermission(ShizukuContract.PERMISSION_API_V23) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        var transientError = false
        val shizukuGranted =
            if (preV11) {
                false
            } else {
                runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
                    .onFailure { transientError = true }
                    .getOrDefault(false)
            }
        val state =
            ShizukuContract.classify(
                available = true,
                installed = true,
                binderAlive = true,
                preV11 = preV11,
                shizukuGranted = shizukuGranted,
                apiV23Granted = apiV23Granted,
            )
        return state to transientError
    }

    private suspend fun waitForBinderStep(waitMs: Long) {
        val signal = CompletableDeferred<Unit>()
        val listener = Shizuku.OnBinderReceivedListener { signal.complete(Unit) }
        runCatching { Shizuku.addBinderReceivedListener(listener) }
        try {
            withTimeoutOrNull(waitMs) { signal.await() }
        } finally {
            runCatching { Shizuku.removeBinderReceivedListener(listener) }
        }
    }

    private fun isManagerInstalled(): Boolean =
        runCatching {
            context.packageManager.getPackageInfo(ShizukuContract.MANAGER_PACKAGE, 0)
            true
        }.getOrDefault(false)

    private fun readStreamAsync(
        stream: InputStream,
        target: AtomicReference<String>,
    ): Thread =
        Thread {
            runCatching {
                val cap = ShizukuContract.MAX_OUTPUT_BYTES + 1024
                val buf = ByteArray(8192)
                val out = java.io.ByteArrayOutputStream()
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    val room = cap - out.size()
                    if (room > 0) out.write(buf, 0, minOf(n, room))
                }
                target.set(out.toString(Charsets.UTF_8.name()))
            }
        }.apply {
            isDaemon = true
            start()
        }

    // Android Shizuku 13.1.5 marks Shizuku.newProcess @RestrictTo so reflection invokes it cleanly.
    private fun newProcess(cmd: Array<String>): ShizukuRemoteProcess {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(null, cmd, null, null) as ShizukuRemoteProcess
    }
}
