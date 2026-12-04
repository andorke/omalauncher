package dev.omalauncher.ui.home

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.compose.ui.platform.UriHandler
import androidx.core.content.FileProvider
import dev.omalauncher.Runtime
import dev.omalauncher.linux.Proot
import dev.omalauncher.voice.isImage
import java.io.File
import java.net.URLDecoder
import java.util.Locale

internal sealed interface DeckLinkTarget {
    data class Web(
        val url: String,
    ) : DeckLinkTarget

    data class Local(
        val path: String,
        val line: Int?,
    ) : DeckLinkTarget

    data class Other(
        val raw: String,
    ) : DeckLinkTarget
}

private val LINE_SUFFIX_RX = Regex("""^(.+?)(?::(\d+)(?::\d+)?|#L(\d+)(?:-L?\d+)?)$""")
private val SCHEME_RX = Regex("""^[a-zA-Z][a-zA-Z0-9+.\-]*:""")
private val TEXT_EXTS =
    setOf(
        "md", "markdown", "txt", "log", "kt", "kts", "java", "py", "js", "ts", "json", "yaml", "yml", "toml",
        "xml", "html", "css", "sh", "bash", "zsh", "conf", "ini", "csv", "owl", "gradle", "rs", "go", "c", "h", "cpp",
    )

private fun decodeLinkPath(p: String): String = runCatching { URLDecoder.decode(p.replace("+", "%2B"), "UTF-8") }.getOrDefault(p)

internal fun classifyDeckLink(raw: String): DeckLinkTarget {
    val s = raw.trim().removeSurrounding("<", ">").trim()
    if (s.isEmpty()) return DeckLinkTarget.Other(raw)
    val lower = s.lowercase(Locale.ROOT)
    val pathPart =
        when {
            lower.startsWith("file://") -> decodeLinkPath(s.substring(7))
            lower.startsWith("file:") -> decodeLinkPath(s.substring(5))
            s.startsWith("/") || s.startsWith("~/") || s.startsWith("./") || s.startsWith("../") -> s
            SCHEME_RX.containsMatchIn(s) -> return DeckLinkTarget.Web(s)
            s.startsWith("#") -> return DeckLinkTarget.Other(s)
            !s.contains(' ') && (s.contains('/') || s.substringAfterLast('.', "").length in 1..5) -> s
            else -> return DeckLinkTarget.Other(s)
        }
    val m = LINE_SUFFIX_RX.matchEntire(pathPart) ?: return DeckLinkTarget.Local(pathPart, null)
    val line = m.groupValues[2].ifEmpty { m.groupValues[3] }.toIntOrNull()
    return DeckLinkTarget.Local(m.groupValues[1], line)
}

internal class DeckLinkHandler(
    private val context: Context,
    private val runtime: Runtime,
    private val fallback: UriHandler,
    private val onImage: (String) -> Unit,
    private val onMissing: () -> Unit,
) : UriHandler {
    override fun openUri(uri: String) {
        when (val target = classifyDeckLink(uri)) {
            is DeckLinkTarget.Web -> runCatching { fallback.openUri(target.url) }.onFailure { onMissing() }
            is DeckLinkTarget.Local -> openLocal(target)
            is DeckLinkTarget.Other -> runCatching { fallback.openUri(uri) }
        }
    }

    private fun openLocal(target: DeckLinkTarget.Local) {
        val guest = guestPathOf(target.path)
        val host = File(guest).takeIf { it.exists() } ?: runtime.proot.guestFile(guest)?.takeIf { it.exists() }
        if (host == null) {
            onMissing()
            return
        }
        val ext = host.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        when {
            host.isDirectory -> runtime.openFiles(guest)
            isImage(host.name) -> onImage(guest)
            ext in TEXT_EXTS -> runtime.edit(guest)
            else -> openExternally(host, guest, ext)
        }
    }

    private fun guestPathOf(path: String): String =
        when {
            path.startsWith("/") -> path
            path.startsWith("~/") -> "${Proot.GUEST_HOME}/${path.removePrefix("~/")}"
            else -> "${Proot.GUEST_HOME}/${path.removePrefix("./")}"
        }

    private fun openExternally(
        host: File,
        guest: String,
        ext: String,
    ) {
        val opened =
            runCatching {
                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", host)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
                val intent =
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }.isSuccess
        if (!opened) runtime.openFiles(guest.substringBeforeLast('/').ifEmpty { Proot.GUEST_HOME })
    }
}
