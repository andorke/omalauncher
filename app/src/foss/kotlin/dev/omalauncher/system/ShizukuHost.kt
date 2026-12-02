package dev.omalauncher.system

import android.content.Context
import android.content.pm.PackageManager
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class ShizukuHost(
    @Suppress("UNUSED_PARAMETER") private val context: Context,
) {
    val available: Boolean = true

    fun ready(): Boolean =
        runCatching {
            Shizuku.pingBinder() &&
                !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    fun requestPermission() {
        runCatching {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(0)
            }
        }
    }

    internal suspend fun exec(
        command: String,
        timeoutMs: Long = ShizukuContract.DEFAULT_TIMEOUT_MS,
    ): PhoneBridge.Answer {
        if (command.isBlank()) return PhoneBridge.Answer.Usage("shell <command>")
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            return PhoneBridge.Answer.Denied("Shizuku isn't running; start Shizuku and grant Omalauncher access in Settings > Permissions")
        }
        if (runCatching { Shizuku.isPreV11() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED }.getOrDefault(true)) {
            return PhoneBridge.Answer.Denied("Shizuku permission isn't granted; allow it in Settings > Permissions > Shizuku")
        }
        return withContext(Dispatchers.IO) {
            val proc =
                runCatching { newProcess(arrayOf("sh", "-c", command)) }.getOrElse { e ->
                    return@withContext PhoneBridge.Answer.Error("shell: ${e.message ?: "failed to start"}")
                }
            val stdoutRef = AtomicReference("")
            val stderrRef = AtomicReference("")
            val tOut = readStreamAsync(proc.inputStream, stdoutRef)
            val tErr = readStreamAsync(proc.errorStream, stderrRef)
            val finished = runCatching { proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            if (!finished) {
                runCatching { proc.destroyForcibly() }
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
    private fun newProcess(cmd: Array<String>): Process {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(null, cmd, null, null) as Process
    }
}
