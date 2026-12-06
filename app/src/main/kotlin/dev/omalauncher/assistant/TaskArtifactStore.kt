package dev.omalauncher.assistant

import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

sealed class ArtifactWriteResult {
    data class Written(
        val ref: TaskArtifactRef,
        val file: File,
    ) : ArtifactWriteResult()

    data class Rejected(
        val reason: String,
    ) : ArtifactWriteResult()
}

class TaskArtifactStore(
    private val baseDir: File,
) {
    val resultsRoot: File = File(baseDir, RESULTS_DIR_NAME)

    fun writeArtifact(
        taskId: String,
        runId: String,
        proposedName: String,
        kind: ArtifactKind,
        content: String,
        nowMs: Long,
        maxBytes: Int = RunBudget.DEFAULT_MAX_ARTIFACT_BYTES,
        isPartial: Boolean = false,
    ): ArtifactWriteResult {
        val safeTaskId = sanitizeSegment(taskId) ?: return ArtifactWriteResult.Rejected("invalid_task_id")
        val safeRunId = sanitizeSegment(runId) ?: return ArtifactWriteResult.Rejected("invalid_run_id")
        val safeFileName = normalizeFileName(proposedName, kind) ?: return ArtifactWriteResult.Rejected("invalid_path")
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > maxBytes) {
            return ArtifactWriteResult.Rejected("size_limit_exceeded:${bytes.size}>$maxBytes")
        }
        if (kind == ArtifactKind.JSON) {
            val validJson =
                runCatching {
                    val v = JSONTokener(content).nextValue()
                    v != null
                }.getOrDefault(false)
            if (!validJson) {
                return ArtifactWriteResult.Rejected("invalid_json")
            }
        }
        if (hasSymlinkAlongPath(resultsRoot)) {
            return ArtifactWriteResult.Rejected("symlink_in_root")
        }
        val taskDir = File(resultsRoot, safeTaskId)
        val runDir = File(taskDir, safeRunId)
        val tempDir = File(taskDir, ".tmp-$safeRunId")
        if (hasSymlinkAlongPath(taskDir) || hasSymlinkAlongPath(runDir) || hasSymlinkAlongPath(tempDir)) {
            return ArtifactWriteResult.Rejected("symlink_detected")
        }
        val canonicalRoot =
            runCatching {
                resultsRoot.mkdirs()
                resultsRoot.canonicalFile
            }.getOrElse { return ArtifactWriteResult.Rejected("root_unavailable") }
        runDir.mkdirs()
        tempDir.mkdirs()
        val destFile = File(runDir, safeFileName)
        if (Files.isSymbolicLink(destFile.toPath())) {
            return ArtifactWriteResult.Rejected("symlink_destination")
        }
        val canonicalDest =
            runCatching { destFile.canonicalFile }.getOrElse { return ArtifactWriteResult.Rejected("canonical_failed") }
        if (!isInside(canonicalDest, canonicalRoot)) {
            return ArtifactWriteResult.Rejected("path_traversal")
        }
        val tempFile = File(tempDir, "$safeFileName.part")
        if (Files.isSymbolicLink(tempFile.toPath())) {
            return ArtifactWriteResult.Rejected("symlink_temp")
        }
        return try {
            tempFile.writeBytes(bytes)
            moveAtomically(tempFile, destFile)
            tempDir.deleteRecursively()
            val sha = AssistantHashing.sha256Hex(bytes)
            val relativePath = "$safeTaskId/$safeRunId/$safeFileName"
            val artifactId = AssistantHashing.sha256Hex("$relativePath|$sha").take(16)
            ArtifactWriteResult.Written(
                ref =
                    TaskArtifactRef(
                        artifactId = artifactId,
                        runId = safeRunId,
                        relativePath = relativePath,
                        mimeType = kind.mimeType,
                        kind = kind,
                        sizeBytes = bytes.size.toLong(),
                        sha256 = sha,
                        createdAtMs = nowMs,
                        isPartial = isPartial,
                    ),
                file = destFile,
            )
        } catch (e: IOException) {
            tempFile.delete()
            ArtifactWriteResult.Rejected("io_error:${e.message}")
        }
    }

    fun resolveSafe(ref: TaskArtifactRef): File? {
        if (!resultsRoot.exists() || Files.isSymbolicLink(resultsRoot.toPath())) return null
        val parts = ref.relativePath.split('/')
        if (parts.size != 3 || parts.any { sanitizeFileSegment(it) == null }) return null
        val candidate = File(resultsRoot, ref.relativePath)
        if (hasSymlinkAlongPath(candidate)) return null
        val canonicalRoot = runCatching { resultsRoot.canonicalFile }.getOrNull() ?: return null
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (!isInside(canonicalCandidate, canonicalRoot)) return null
        if (!canonicalCandidate.isFile) return null
        return canonicalCandidate
    }

    fun readArtifactText(ref: TaskArtifactRef): String? {
        val file = resolveSafe(ref) ?: return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun scanRunArtifacts(
        taskId: String,
        runId: String,
    ): List<TaskArtifactRef> {
        val safeTaskId = sanitizeSegment(taskId) ?: return emptyList()
        val safeRunId = sanitizeSegment(runId) ?: return emptyList()
        val runDir = File(File(resultsRoot, safeTaskId), safeRunId)
        if (!runDir.isDirectory || hasSymlinkAlongPath(runDir)) return emptyList()
        val files = runDir.listFiles()?.sortedBy { it.name }.orEmpty()
        return files.mapNotNull { file ->
            if (!file.isFile || Files.isSymbolicLink(file.toPath())) return@mapNotNull null
            val kind = kindForFileName(file.name) ?: return@mapNotNull null
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@mapNotNull null
            val sha = AssistantHashing.sha256Hex(bytes)
            val rel = "$safeTaskId/$safeRunId/${file.name}"
            TaskArtifactRef(
                artifactId = AssistantHashing.sha256Hex("$rel|$sha").take(16),
                runId = safeRunId,
                relativePath = rel,
                mimeType = kind.mimeType,
                kind = kind,
                sizeBytes = bytes.size.toLong(),
                sha256 = sha,
                createdAtMs = file.lastModified(),
                isPartial = false,
            )
        }
    }

    fun deleteTaskArtifacts(taskId: String) {
        val safeTaskId = sanitizeSegment(taskId) ?: return
        val taskDir = File(resultsRoot, safeTaskId)
        if (!Files.exists(taskDir.toPath(), LinkOption.NOFOLLOW_LINKS)) return
        deleteWithoutFollowingLinks(taskDir)
    }

    private fun deleteWithoutFollowingLinks(file: File) {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) {
            Files.deleteIfExists(path)
            return
        }
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteWithoutFollowingLinks(it) }
        }
        Files.deleteIfExists(path)
    }

    private fun moveAtomically(
        src: File,
        dst: File,
    ) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun hasSymlinkAlongPath(target: File): Boolean {
        var current: File? = target
        while (current != null) {
            if (Files.isSymbolicLink(current.toPath())) return true
            if (current == resultsRoot || current == baseDir) break
            current = current.parentFile
        }
        return false
    }

    private fun isInside(
        child: File,
        root: File,
    ): Boolean {
        val rootPath = root.toPath().normalize()
        val childPath = child.toPath().normalize()
        return childPath.startsWith(rootPath) && childPath != rootPath
    }

    private fun sanitizeSegment(raw: String): String? {
        if (raw.isBlank() || raw.length > 96) return null
        if (raw == "." || raw == ".." || '/' in raw || '\\' in raw || '\u0000' in raw) return null
        if (!SAFE_SEGMENT.matches(raw)) return null
        return raw
    }

    private fun sanitizeFileSegment(raw: String): String? {
        if (raw.isBlank() || raw.length > 128) return null
        if (raw == "." || raw == ".." || '/' in raw || '\\' in raw || '\u0000' in raw) return null
        if (raw.startsWith(".")) return null
        return raw
    }

    private fun normalizeFileName(
        proposedName: String,
        kind: ArtifactKind,
    ): String? {
        val trimmed = proposedName.trim()
        if (trimmed.isEmpty() || '\u0000' in trimmed) return null
        if ('/' in trimmed || '\\' in trimmed || ".." in trimmed) return null
        if (trimmed == "." || trimmed.startsWith(".")) return null
        val cleaned =
            trimmed
                .replace(Regex("[^A-Za-z0-9._-]"), "-")
                .replace(Regex("-+"), "-")
                .trim('-', '.')
        if (cleaned.isEmpty()) return null
        val stem =
            when {
                cleaned.endsWith(".md", ignoreCase = true) -> cleaned.dropLast(3)
                cleaned.endsWith(".markdown", ignoreCase = true) -> cleaned.dropLast(9)
                cleaned.endsWith(".txt", ignoreCase = true) -> cleaned.dropLast(4)
                cleaned.endsWith(".json", ignoreCase = true) -> cleaned.dropLast(5)
                else -> cleaned
            }.trim('-', '.')
        if (stem.isEmpty()) return null
        return "${stem.take(80)}.${kind.extension}"
    }

    private fun kindForFileName(name: String): ArtifactKind? =
        when {
            name.endsWith(".md", ignoreCase = true) -> ArtifactKind.MARKDOWN
            name.endsWith(".txt", ignoreCase = true) -> ArtifactKind.TEXT
            name.endsWith(".json", ignoreCase = true) -> ArtifactKind.JSON
            else -> null
        }

    companion object {
        const val RESULTS_DIR_NAME = "results"
        private val SAFE_SEGMENT = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    }
}
