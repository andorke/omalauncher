package dev.omalauncher.voice

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.linux.Proot
import dev.omalauncher.ui.home.DeckImageCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

const val MAX_ATTACHMENT_BYTES: Long = 25L * 1024L * 1024L
const val MAX_CACHED_ATTACHMENTS: Int = 40

enum class AttachmentErrorKind { TooLarge, Failed, ClipboardEmpty }

sealed interface AttachmentCopyResult {
    data class Saved(
        val bytes: Long,
    ) : AttachmentCopyResult

    data object TooLarge : AttachmentCopyResult

    data object Failed : AttachmentCopyResult
}

sealed interface DeckAttachment {
    val id: String
    val displayName: String
    val sizeBytes: Long

    data class Image(
        override val id: String,
        val hostFile: File,
        val guestPath: String,
        override val displayName: String,
        val mime: String,
        override val sizeBytes: Long,
        val ownedByStore: Boolean = true,
    ) : DeckAttachment

    data class FileItem(
        override val id: String,
        val hostFile: File,
        val guestPath: String,
        override val displayName: String,
        val mime: String,
        override val sizeBytes: Long,
        val ownedByStore: Boolean = true,
    ) : DeckAttachment

    data class PastedText(
        override val id: String,
        val text: String,
        override val displayName: String,
        override val sizeBytes: Long,
    ) : DeckAttachment
}

internal fun copyStreamBounded(
    input: InputStream,
    dest: File,
    maxBytes: Long = MAX_ATTACHMENT_BYTES,
): AttachmentCopyResult =
    try {
        dest.parentFile?.mkdirs()
        var total = 0L
        val buf = ByteArray(32 * 1024)
        var exceeded = false
        FileOutputStream(dest).use { out ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    exceeded = true
                    break
                }
                out.write(buf, 0, read)
            }
        }
        if (exceeded) {
            dest.delete()
            AttachmentCopyResult.TooLarge
        } else if (total == 0L) {
            dest.delete()
            AttachmentCopyResult.Failed
        } else {
            AttachmentCopyResult.Saved(total)
        }
    } catch (_: Throwable) {
        dest.delete()
        AttachmentCopyResult.Failed
    }

internal fun pruneOldAttachmentFiles(
    dir: File,
    maxFiles: Int = MAX_CACHED_ATTACHMENTS,
) {
    val files = dir.listFiles()?.filter { it.isFile } ?: return
    if (files.size <= maxFiles) return
    files.sortedBy { it.lastModified() }.take(files.size - maxFiles).forEach { it.delete() }
}

internal fun listRecentGuestFiles(
    homeDir: File,
    limit: Int = 24,
): List<File> {
    if (!homeDir.isDirectory) return emptyList()
    val roots =
        listOf(
            homeDir,
            File(homeDir, "Downloads"),
            File(homeDir, "Documents"),
            File(homeDir, "Desktop"),
        )
    val seen = HashSet<String>()
    val found = ArrayList<File>()
    for (dir in roots) {
        if (!dir.isDirectory) continue
        val children = dir.listFiles() ?: continue
        for (f in children) {
            if (!f.isFile || f.name.startsWith(".")) continue
            val path = f.absolutePath
            if (seen.add(path)) found += f
        }
    }
    found.sortByDescending { it.lastModified() }
    return found.take(limit)
}

internal fun formatAttachmentSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "${safe} B"
    val kb = safe / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    return String.format(Locale.US, "%.1f MB", kb / 1024.0)
}

internal fun formatPromptWithAttachments(
    userText: String,
    attachments: List<DeckAttachment>,
): String {
    val trimmed = userText.trim()
    if (attachments.isEmpty()) return trimmed
    val lines = ArrayList<String>(attachments.size + 2)
    for (att in attachments) {
        when (att) {
            is DeckAttachment.Image ->
                lines += "[Пользователь прикрепил изображение: ${att.guestPath} (${att.displayName}, ${formatAttachmentSize(att.sizeBytes)}) — посмотри его.]"
            is DeckAttachment.FileItem ->
                lines += "[Пользователь прикрепил файл: ${att.guestPath} (${att.displayName}, ${att.mime}, ${formatAttachmentSize(att.sizeBytes)}).]"
            is DeckAttachment.PastedText -> {
                lines += "[Пользователь прикрепил фрагмент текста (${att.text.length} симв.):]"
                lines += att.text
                lines += "[/фрагмент]"
            }
        }
    }
    if (trimmed.isNotEmpty()) lines += trimmed
    return lines.joinToString("\n\n")
}

internal fun toTranscriptEntries(attachments: List<DeckAttachment>): List<VoiceSession.Entry> =
    attachments.mapNotNull { att ->
        when (att) {
            is DeckAttachment.Image -> VoiceSession.Entry("you-image", "${att.hostFile.absolutePath}|${att.guestPath}")
            is DeckAttachment.FileItem ->
                VoiceSession.Entry(
                    "you-file",
                    listOf(
                        att.hostFile.absolutePath,
                        att.guestPath,
                        att.mime,
                        att.displayName.replace('|', '_'),
                        att.sizeBytes.toString(),
                    ).joinToString("|"),
                )
            is DeckAttachment.PastedText ->
                att.text.takeIf { it.isNotBlank() }?.let { VoiceSession.Entry("you", it) }
        }
    }

class DeckAttachmentStore(
    private val context: Context,
    private val proot: Proot,
) {
    private companion object {
        val seq = AtomicLong(1L)
    }

    var discarded = false
        private set

    fun discard() {
        discarded = true
        clear(deleteOwned = true)
    }
    private val attachmentsDir: File get() = File(proot.home, ".cache/omalauncher/attachments")

    val items = mutableStateListOf<DeckAttachment>()
    var loadingCount by mutableIntStateOf(0)
        private set
    var lastError by mutableStateOf<AttachmentErrorKind?>(null)

    fun nextId(): String = "att-${System.currentTimeMillis()}-${seq.getAndIncrement()}"

    fun createCameraCaptureFile(): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        return File(dir, "camera-${System.currentTimeMillis()}.jpg")
    }

    suspend fun importUri(
        uri: Uri,
        mimeHint: String? = null,
    ): Boolean {
        loadingCount++
        return try {
            val resolved =
                withContext(Dispatchers.IO) {
                    val cr = context.contentResolver
                    val detectedMime = mimeHint?.takeIf { it.isNotBlank() } ?: runCatching { cr.getType(uri) }.getOrNull().orEmpty()
                    val name = queryDisplayName(uri) ?: fallbackName(detectedMime)
                    val safeName = sanitizeFilename(name)
                    val ext = safeName.substringAfterLast('.', "").ifBlank { extFromMime(detectedMime) }
                    val stem = safeName.substringBeforeLast('.', safeName).take(40).ifBlank { "file" }
                    val dest = File(attachmentsDir, "${System.currentTimeMillis()}-${seq.getAndIncrement()}-$stem${if (ext.isNotEmpty()) ".$ext" else ""}")
                    val copy =
                        runCatching {
                            cr.openInputStream(uri)?.use { stream ->
                                copyStreamBounded(stream, dest, MAX_ATTACHMENT_BYTES)
                            } ?: AttachmentCopyResult.Failed
                        }.getOrDefault(AttachmentCopyResult.Failed)
                    val mime = detectedMime.ifBlank { mimeFromExt(ext) }
                    if (copy is AttachmentCopyResult.Saved) {
                        if (mime.startsWith("image/", ignoreCase = true) || isImage(safeName)) DeckImageCache.recordFileDimensions(dest)
                        pruneOldAttachmentFiles(attachmentsDir)
                    }
                    Triple(copy, dest, safeName to mime)
                }
            val (copy, dest, meta) = resolved
            val (displayName, mime) = meta
            when (copy) {
                is AttachmentCopyResult.Saved -> {
                    val guest = proot.guestPath(dest)
                    if (guest == null) {
                        dest.delete()
                        lastError = AttachmentErrorKind.Failed
                        false
                    } else {
                        val isImg = mime.startsWith("image/", ignoreCase = true) || isImage(displayName)
                        items +=
                            if (isImg) {
                                DeckAttachment.Image(nextId(), dest, guest, displayName, mime, copy.bytes, ownedByStore = true)
                            } else {
                                DeckAttachment.FileItem(nextId(), dest, guest, displayName, mime, copy.bytes, ownedByStore = true)
                            }
                        lastError = null
                        true
                    }
                }
                AttachmentCopyResult.TooLarge -> {
                    lastError = AttachmentErrorKind.TooLarge
                    false
                }
                AttachmentCopyResult.Failed -> {
                    lastError = AttachmentErrorKind.Failed
                    false
                }
            }
        } finally {
            loadingCount = (loadingCount - 1).coerceAtLeast(0)
            if (discarded) clear(deleteOwned = true)
        }
    }

    suspend fun importCameraFile(tempFile: File): Boolean {
        if (!tempFile.isFile || tempFile.length() !in 1L..MAX_ATTACHMENT_BYTES) {
            lastError = if (tempFile.length() > MAX_ATTACHMENT_BYTES) AttachmentErrorKind.TooLarge else AttachmentErrorKind.Failed
            tempFile.delete()
            return false
        }
        loadingCount++
        return try {
            val saved =
                withContext(Dispatchers.IO) {
                    attachmentsDir.mkdirs()
                    val dest = File(attachmentsDir, "camera-${System.currentTimeMillis()}.jpg")
                    val ok = runCatching { tempFile.copyTo(dest, overwrite = true) }.isSuccess
                    tempFile.delete()
                    if (ok) {
                        DeckImageCache.recordFileDimensions(dest)
                        pruneOldAttachmentFiles(attachmentsDir)
                        dest
                    } else {
                        dest.delete()
                        null
                    }
                }
            val guest = saved?.let(proot::guestPath)
            if (saved == null || guest == null) {
                saved?.delete()
                lastError = AttachmentErrorKind.Failed
                false
            } else {
                items += DeckAttachment.Image(nextId(), saved, guest, saved.name, "image/jpeg", saved.length(), ownedByStore = true)
                lastError = null
                true
            }
        } finally {
            loadingCount = (loadingCount - 1).coerceAtLeast(0)
            if (discarded) clear(deleteOwned = true)
        }
    }

    suspend fun importBitmap(
        bitmap: Bitmap,
        namePrefix: String = "screen",
    ): Boolean {
        loadingCount++
        return try {
            val saved =
                withContext(Dispatchers.IO) {
                    attachmentsDir.mkdirs()
                    val dest = File(attachmentsDir, "$namePrefix-${System.currentTimeMillis()}.png")
                    val ok =
                        runCatching {
                            FileOutputStream(dest).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 92, out) }
                        }.getOrDefault(false)
                    if (ok && dest.length() > 0L) {
                        DeckImageCache.recordFileDimensions(dest)
                        pruneOldAttachmentFiles(attachmentsDir)
                        dest
                    } else {
                        dest.delete()
                        null
                    }
                }
            val guest = saved?.let(proot::guestPath)
            if (saved == null || guest == null) {
                saved?.delete()
                lastError = AttachmentErrorKind.Failed
                false
            } else {
                items += DeckAttachment.Image(nextId(), saved, guest, saved.name, "image/png", saved.length(), ownedByStore = true)
                lastError = null
                true
            }
        } finally {
            loadingCount = (loadingCount - 1).coerceAtLeast(0)
            if (discarded) clear(deleteOwned = true)
        }
    }

    fun toggleGuestFile(file: File): Boolean {
        val existingIdx =
            items.indexOfFirst { att ->
                when (att) {
                    is DeckAttachment.Image -> att.hostFile.absolutePath == file.absolutePath
                    is DeckAttachment.FileItem -> att.hostFile.absolutePath == file.absolutePath
                    is DeckAttachment.PastedText -> false
                }
            }
        if (existingIdx >= 0) {
            items.removeAt(existingIdx)
            return false
        }
        val guest = proot.guestPath(file) ?: return false
        val ext = file.extension.lowercase(Locale.ROOT)
        val mime = mimeFromExt(ext)
        val isImg = mime.startsWith("image/", ignoreCase = true) || isImage(file.name)
        items +=
            if (isImg) {
                DeckAttachment.Image(nextId(), file, guest, file.name, mime, file.length(), ownedByStore = false)
            } else {
                DeckAttachment.FileItem(nextId(), file, guest, file.name, mime, file.length(), ownedByStore = false)
            }
        lastError = null
        return true
    }

    fun selectedIndexForFile(file: File): Int =
        items.indexOfFirst { att ->
            when (att) {
                is DeckAttachment.Image -> att.hostFile.absolutePath == file.absolutePath
                is DeckAttachment.FileItem -> att.hostFile.absolutePath == file.absolutePath
                is DeckAttachment.PastedText -> false
            }
        }

    fun attachPastedText(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val firstLine = clean.lineSequence().firstOrNull()?.trim()?.take(36).orEmpty().ifEmpty { "note.txt" }
        items += DeckAttachment.PastedText(nextId(), clean, firstLine, clean.toByteArray(Charsets.UTF_8).size.toLong())
        lastError = null
        return true
    }

    fun remove(id: String) {
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) return
        val removed = items.removeAt(idx)
        deleteIfOwned(removed)
    }

    fun clear(deleteOwned: Boolean) {
        val snapshot = items.toList()
        items.clear()
        if (deleteOwned) {
            for (att in snapshot) deleteIfOwned(att)
        }
    }

    private fun deleteIfOwned(att: DeckAttachment) {
        when (att) {
            is DeckAttachment.Image -> if (att.ownedByStore) att.hostFile.delete()
            is DeckAttachment.FileItem -> if (att.ownedByStore) att.hostFile.delete()
            is DeckAttachment.PastedText -> Unit
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() } else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

    private fun fallbackName(mime: String): String {
        val ext = extFromMime(mime)
        val prefix = if (mime.startsWith("image/", ignoreCase = true)) "photo" else "file"
        return if (ext.isNotEmpty()) "$prefix.$ext" else prefix
    }

    private fun sanitizeFilename(raw: String): String =
        raw.replace(Regex("""[^\w.\-() ]+"""), "_").trim().take(80).ifEmpty { "file" }

    private fun extFromMime(mime: String): String =
        when (mime.lowercase(Locale.ROOT)) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "application/pdf" -> "pdf"
            "text/plain" -> "txt"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime).orEmpty()
        }

    private fun mimeFromExt(ext: String): String =
        when (ext.lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            "txt", "log", "md", "kt", "java", "py", "js", "ts", "json", "xml", "html", "sh" -> "text/plain"
            "zip" -> "application/zip"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
}
