package dev.omalauncher.assistant

import android.os.Looper
import androidx.annotation.WorkerThread
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.killTree
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

internal val EnvironmentAvailability.canAnalyzeSnapshot: Boolean
    get() = linuxReady && networkAvailable && verifiedBackgroundBin == "claude" && verifiedBackgroundVersion != null

private val SUPPORTED_ASSISTANT_BINS = listOf("claude", "codex")
private val CLI_VERSION_REGEX = Regex("""(?<![0-9.])(\d+\.\d+(?:\.\d+)?)""")
private const val VERSION_PROBE_TIMEOUT_MS = 5_000L
private const val MAX_VERSION_OUTPUT_BYTES = 4096

@WorkerThread
internal fun resolveAssistantBackend(
    proot: Proot,
    installedBins: List<String>,
): Pair<String, String>? {
    if (isOnMainThread() || proot.stopped) return null
    return resolveAssistantBackendWith(installedBins) { bin ->
        proot.process("exec $bin --version </dev/null", keepChildren = false).start()
    }
}

internal fun resolveAssistantBackendWith(
    installedBins: List<String>,
    timeoutMs: Long = VERSION_PROBE_TIMEOUT_MS,
    startProbe: (bin: String) -> Process?,
): Pair<String, String>? {
    val normalized = installedBins.map { it.trim().lowercase() }.toSet()
    for (bin in SUPPORTED_ASSISTANT_BINS) {
        if (bin !in normalized) continue
        val minVersion =
            when (bin) {
                "claude" -> TaskRunPolicy.MIN_CLAUDE_VERSION
                "codex" -> TaskRunPolicy.MIN_CODEX_VERSION
                else -> continue
            }
        val detected = probeBackendVersion(bin, timeoutMs, startProbe) ?: continue
        if (TaskRunPolicy.isVersionAtLeast(detected, minVersion)) {
            return bin to detected
        }
    }
    return null
}

internal fun extractCliVersion(rawOutput: String): String? =
    CLI_VERSION_REGEX.find(rawOutput)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

private fun probeBackendVersion(
    bin: String,
    timeoutMs: Long,
    startProbe: (bin: String) -> Process?,
): String? {
    val process = runCatching { startProbe(bin) }.getOrNull() ?: return null
    val output = ByteArrayOutputStream()
    val reader =
        Thread(
            {
                runCatching {
                    val buf = ByteArray(512)
                    var total = 0
                    val stream = process.inputStream
                    while (true) {
                        val read = stream.read(buf)
                        if (read < 0) break
                        val keep = (MAX_VERSION_OUTPUT_BYTES - total).coerceAtLeast(0).coerceAtMost(read)
                        if (keep > 0) {
                            output.write(buf, 0, keep)
                            total += keep
                        }
                    }
                }
            },
            "assistant-ver-$bin",
        ).apply { isDaemon = true }
    reader.start()
    return try {
        val finished = process.waitFor(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        if (!finished) {
            terminateProbeProcess(process)
            reader.interrupt()
            runCatching { reader.join(200L) }
            return null
        }
        runCatching { reader.join(500L) }
        val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
        if (exitCode != 0) return null
        extractCliVersion(output.toString(Charsets.UTF_8.name()))
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        terminateProbeProcess(process)
        null
    } catch (_: Exception) {
        terminateProbeProcess(process)
        null
    } finally {
        runCatching { process.outputStream.close() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
        if (process.isAlive) {
            terminateProbeProcess(process)
        }
    }
}

private fun terminateProbeProcess(process: Process) {
    runCatching { killTree(process) }
    if (process.isAlive) {
        runCatching { process.destroyForcibly() }
        runCatching { process.waitFor(200L, TimeUnit.MILLISECONDS) }
    }
}

private fun isOnMainThread(): Boolean =
    runCatching { Looper.getMainLooper()?.thread === Thread.currentThread() }.getOrDefault(false)
