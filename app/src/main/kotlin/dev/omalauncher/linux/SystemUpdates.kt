package dev.omalauncher.linux

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.upgrade.strings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

private const val TAG = "updates"

private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

private const val RETRY_MS = 15 * 60 * 1000L

data class ToolUpdate(
    val name: String,
    val current: String,
    val latest: String,
)

data class PendingUpdates(
    /** Each as "name old → new"; a result saved before versions were kept has just names. */
    val packages: List<String>,
    val tools: List<ToolUpdate>,
    val checkedAt: Long,
    @StringRes val error: Int? = null,
    val toolsFailed: Boolean = false,
) {
    val count get() = packages.size + tools.size

    fun matchesConfirmation(group: UpdateGroup, shown: PendingUpdates, now: Long) =
        canApply(group, now) && shown.canApply(group, now) && when (group) {
            UpdateGroup.Linux -> packages.sorted() == shown.packages.sorted()
            UpdateGroup.Tools -> tools.groupingBy { it }.eachCount() == shown.tools.groupingBy { it }.eachCount()
        }

    fun confirms(group: UpdateGroup, before: PendingUpdates): Boolean {
        if (error != null) return false
        return when (group) {
            UpdateGroup.Linux -> {
                val previous = before.packages.mapTo(HashSet()) { it.substringBefore(" → ") }
                packages.none { it.substringBefore(" → ") in previous }
            }
            UpdateGroup.Tools -> !toolsFailed && tools.none { remaining ->
                before.tools.any { it.name == remaining.name && it.current == remaining.current }
            }
        }
    }

    fun canApply(group: UpdateGroup, now: Long) =
        error == null && now - checkedAt in 0 until CHECK_INTERVAL_MS &&
            when (group) {
                UpdateGroup.Linux -> packages.isNotEmpty()
                UpdateGroup.Tools -> tools.isNotEmpty() && !toolsFailed
            }
}

enum class UpdateGroup {
    Linux,
    Tools,
}

private fun PendingUpdates.toJson() =
    JSONObject()
        .put("packages", JSONArray(packages))
        .put("tools", JSONArray(tools.map { JSONObject().put("name", it.name).put("current", it.current).put("latest", it.latest) }))
        .put("checkedAt", checkedAt)

private fun JSONObject.pendingUpdates() =
    PendingUpdates(
        packages = optJSONArray("packages")?.strings().orEmpty(),
        tools = optJSONArray("tools")?.mapObjects { ToolUpdate(it.getString("name"), it.getString("current"), it.getString("latest")) }.orEmpty(),
        checkedAt = optLong("checkedAt"),
        error = R.string.goose_check_failed,
    )

internal data class UpdateVerification(val group: UpdateGroup, val bins: List<String>, val before: PendingUpdates) {
    fun script(): String = when (group) {
        UpdateGroup.Linux -> CHECK_LINUX
        UpdateGroup.Tools -> checkTools(bins)
    }

    fun write(file: File) {
        Versioned.writeFile(file, 1, before.toJson().put("group", group.name).put("bins", JSONArray(bins)))
    }

    companion object {
        private const val CHECK_LINUX = "/bin/sh -c true && pacman -Q pacman bash && pacman -Dk"

        private fun checkTools(bins: List<String>) =
            agentsInOrder(bins).filter { it.own == null }.fold("mise --version && mise ls --current") { script, agent ->
                val command = "timeout 30 ${shellQuote(agent.bin)} --version"
                "$script && { $command || { echo ${shellQuote("${agent.bin} --version ✗")}; exit 1; }; }"
            }

        fun recoveryScript(bins: List<String>) =
            "$CHECK_LINUX && { if command -v mise >/dev/null; then ${checkTools(bins)}; else test ! -d ~/.local/share/mise/installs; fi; }"

        fun file(proot: Proot) = File(proot.launcherConfig, "update-verification.json")

        fun read(file: File): UpdateVerification? = runCatching {
            val data = Versioned.readFile(file, 1) ?: return null
            UpdateVerification(UpdateGroup.valueOf(data.getString("group")), data.getJSONArray("bins").strings(), data.pendingUpdates())
        }.getOrNull()

        fun forgetRemoved(file: File, bin: String) {
            val check = read(file) ?: return
            if (bin in check.bins) check.copy(bins = check.bins - bin).write(file)
        }
    }
}

/** Updating is one job the user starts, never automatic: Arch upgrades are big and now and then need attention. */
class SystemUpdates(
    private val proot: Proot,
    private val pacman: Pacman,
    private val agents: AgentStore,
) {
    private val file = File(proot.filesDir, "updates.json")
    private val verificationFile = UpdateVerification.file(proot)

    var needsVerification by mutableStateOf(false)
        private set

    var pending by mutableStateOf<PendingUpdates?>(null)
        private set

    var checking by mutableStateOf(false)
        private set

    var job by mutableStateOf<JobState>(JobState.Idle)
        private set

    fun load() {
        needsVerification = verificationFile.isFile
        lastAttempt = 0L
        pending = Versioned.readFile(file, VERSION)?.pendingUpdates()
    }

    fun forget() {
        file.delete()
        verificationFile.delete()
        needsVerification = false
        pending = null
        job = JobState.Idle
        lastAttempt = 0L
    }

    private var lastAttempt = 0L

    suspend fun check(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (checking || job is JobState.Working) return
        if (needsVerification) {
            if (!force && now - lastAttempt in 0 until RETRY_MS) return
            lastAttempt = now
            withUpdateLocks {
                val verification = withContext(Dispatchers.IO) { UpdateVerification.read(verificationFile) }
                verifyAndRefresh(verification)
            }
            return
        }
        val good = pending?.let { it.error == null && !it.toolsFailed && now - it.checkedAt in 0 until CHECK_INTERVAL_MS }
        if (!force && (good == true || now - lastAttempt in 0 until RETRY_MS)) return
        val result = refresh()
        val previous = job as? JobState.Failed ?: return
        if (previous.log.isEmpty() && result.error == null && !result.toolsFailed && result.count == 0) job = JobState.Idle
    }

    private suspend fun refresh(): PendingUpdates {
        lastAttempt = System.currentTimeMillis()
        checking = true
        try {
            val result = withContext(Dispatchers.IO) { runCheck() }
            pending = result
            if (result.error == null && !result.toolsFailed) withContext(Dispatchers.IO) { save(result) }
            return result
        } finally {
            checking = false
        }
    }

    private fun runCheck(): PendingUpdates {
        val out = StringBuilder()
        val code = runCatching { proot.run(CHECK_SCRIPT) { out.appendLine(it) } }.getOrElse { -1 }
        val text = out.toString()
        val now = System.currentTimeMillis()
        val report = text.substringAfter("#pacman\n", "")
        val packages = parsePacman(report.substringBefore("#mise\n"))
        if (code != 0 || "#pacman-error" in text || "#mise\n" !in report || packages == null) {
            Log.w(TAG, "check failed ($code)")
            return PendingUpdates(pending?.packages.orEmpty(), pending?.tools.orEmpty(), pending?.checkedAt ?: 0L, error = R.string.goose_check_failed)
        }
        val tools = parseMise(report.substringAfter("#mise\n"))
        return PendingUpdates(packages, tools ?: pending?.tools.orEmpty(), now, toolsFailed = tools == null)
    }

    private fun save(p: PendingUpdates) {
        runCatching { Versioned.writeFile(file, VERSION, p.toJson()) }
    }

    suspend fun update(group: UpdateGroup, expected: PendingUpdates): Boolean {
        if (needsVerification || job is JobState.Working || checking || pending != expected || !expected.canApply(group, System.currentTimeMillis())) return false
        if (agents.lock.isLocked || pacman.lock.isLocked) return false
        return withUpdateLocks {
            val fresh = refresh()
            if (!fresh.matchesConfirmation(group, expected, System.currentTimeMillis())) {
                job = JobState.Idle
                return@withUpdateLocks false
            }
            val bins = if (group == UpdateGroup.Tools) agents.installed.filter { it.own == null }.map { it.bin } else emptyList()
            val verification = UpdateVerification(group, bins, fresh)
            withContext(Dispatchers.IO) { verification.write(verificationFile) }
            needsVerification = true
            val script = if (group == UpdateGroup.Linux) LINUX_SCRIPT else TOOLS_SCRIPT
            val (ok, tail) = proot.trackedJob(R.string.linux_job_updating, script) { if (it is JobState.Working) job = it }
            verifyAndRefresh(verification, if (ok) null else tail.toList())
        }
    }

    private suspend fun verifyAndRefresh(
        verification: UpdateVerification?,
        updateFailure: List<String>? = null,
    ): Boolean {
        val checks = verification?.script() ?: UpdateVerification.recoveryScript(agents.installed.map { it.bin })
        val (ok, tail) = proot.trackedJob(R.string.linux_job_checking, checks) { if (it is JobState.Working) job = it }
        withContext(Dispatchers.IO) { agents.load() }
        val result = refresh()
        if (ok) {
            withContext(Dispatchers.IO) { kotlin.check(verificationFile.delete()) }
            needsVerification = false
        }
        val confirmed = ok && updateFailure == null && when (verification) {
            null -> result.error == null && !result.toolsFailed
            else -> result.confirms(verification.group, verification.before)
        }
        job = when {
            confirmed -> JobState.Idle
            !ok -> JobState.Failed(tail.toList())
            else -> JobState.Failed(updateFailure.orEmpty())
        }
        return confirmed
    }

    private suspend fun withUpdateLocks(work: suspend () -> Boolean): Boolean {
        job = JobState.Working(R.string.linux_job_waiting, emptyList())
        try {
            return agents.lock.withLock {
                pacman.lock.withLock { work() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            job = JobState.Failed(listOf(e.message ?: e.toString()))
            return false
        } finally {
            if (job is JobState.Working) job = JobState.Failed(emptyList())
        }
    }

    internal companion object {
        private const val VERSION = 1

        /**
         * pacman against a private copy of the sync databases in /tmp (what checkupdates does,
         * without fakeroot): the real ones stay as they are, so this can't cause a partial
         * upgrade and never waits on pacman's lock. Then mise, if it's installed. A check Android killed
         * leaves its own lock behind in /tmp, which outlives it until Linux restarts; [check] never runs
         * two at once, so a lock no pacman holds is that leftover and goes (#322).
         */
        val CHECK_SCRIPT =
            """
            t=/tmp/omalauncher-updates
            mkdir -p "${'$'}t"
            ln -sfn /var/lib/pacman/local "${'$'}t/local"
            pgrep -x pacman >/dev/null || rm -f "${'$'}t/db.lck"
            if pacman -Sy --dbpath "${'$'}t" --logfile /dev/null >/dev/null 2>&1; then
              if list=${'$'}(pacman -Qu --dbpath "${'$'}t" 2>&1); then
                echo '#pacman'
                printf '%s\n' "${'$'}list"
              elif [ "${'$'}?" = 1 ] && [ -z "${'$'}list" ]; then
                echo '#pacman'
              else
                echo '#pacman-error'
              fi
            else
              echo '#pacman-error'
            fi
            echo '#mise'
            if command -v mise >/dev/null; then
              if report=${'$'}(mise outdated --json 2>/dev/null); then
                printf '%s\n' "${'$'}report"
              else
                echo '#mise-error'
              fi
            elif [ -d ~/.local/share/mise/installs ]; then
              echo '#mise-error'
            else
              echo '{}'
            fi
            true
            """.trimIndent()

        const val LINUX_SCRIPT = "pacman -Syu --noconfirm"
        const val TOOLS_SCRIPT = "mise upgrade --no-prune"
    }
}

private val PACKAGE_UPDATE = Regex("""\S+ \S+ -> \S+(?: \[.+])?""")

internal fun parsePacman(report: String): List<String>? =
    report.lines().filterNot { it.isBlank() }.map {
        val row = it.trim()
        if (!PACKAGE_UPDATE.matches(row)) return null
        row.replace(" -> ", " → ")
    }

/** `mise outdated --json`: `{tool: {current, latest, ...}}`, named after the agent it is. */
internal fun parseMise(json: String): List<ToolUpdate>? {
    val root = runCatching {
        val raw = json.trim()
        if (!raw.startsWith('{') || !raw.endsWith('}')) return null
        val tokens = JSONTokener(raw)
        val result = tokens.nextValue() as? JSONObject ?: return null
        if (tokens.nextClean() != '\u0000') return null
        result
    }.getOrNull() ?: return null
    return root.keys().asSequence().toList().map { key ->
        if (key.isBlank()) return null
        val o = root.optJSONObject(key) ?: return null
        val latest = (o.opt("latest") as? String)?.takeIf { it.isNotBlank() } ?: return null
        val alias = o.optString("name").takeIf { it.isNotBlank() }
        val name = AGENTS.firstOrNull { it.pkg == key || it.pkg == alias }?.name ?: key
        ToolUpdate(name, o.optString("current").ifEmpty { "?" }, latest)
    }.toList()
}
