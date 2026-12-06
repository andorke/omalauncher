package dev.omalauncher.ui.home

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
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
        val urlSuffix: String = "",
    ) : DeckLinkTarget

    data class Other(
        val raw: String,
    ) : DeckLinkTarget
}

internal const val DECK_HTML_MIME = "text/html"

private val LINE_SUFFIX_RX = Regex("""^(.+?)(?::(\d+)(?::\d+)?|#L(\d+)(?:-L?\d+)?)$""")
private val SCHEME_RX = Regex("""^[a-zA-Z][a-zA-Z0-9+.\-]*:""")
private val TEXT_EXTS =
    setOf(
        "md", "markdown", "txt", "log", "kt", "kts", "java", "py", "js", "ts", "json", "yaml", "yml", "toml",
        "xml", "css", "sh", "bash", "zsh", "conf", "ini", "csv", "owl", "gradle", "rs", "go", "c", "h", "cpp",
    )

internal fun isDeckHtmlFile(
    filename: String?,
    mime: String = "",
): Boolean =
    mime.substringBefore(';').trim().equals(DECK_HTML_MIME, ignoreCase = true) ||
        filename?.endsWith(".html", ignoreCase = true) == true ||
        filename?.endsWith(".htm", ignoreCase = true) == true

private fun decodeLinkPath(p: String): String = runCatching { URLDecoder.decode(p.replace("+", "%2B"), "UTF-8") }.getOrDefault(p)

internal fun classifyDeckLink(raw: String): DeckLinkTarget {
    val s = raw.trim().removeSurrounding("<", ">").trim()
    if (s.isEmpty()) return DeckLinkTarget.Other(raw)
    val fileUri = s.startsWith("file:", ignoreCase = true)
    if (!fileUri && SCHEME_RX.containsMatchIn(s)) return DeckLinkTarget.Web(s)
    val rawPath =
        when {
            s.startsWith("file://localhost/", ignoreCase = true) -> s.substring("file://localhost".length)
            s.startsWith("file://", ignoreCase = true) -> s.substring("file://".length)
            fileUri -> s.substring("file:".length)
            else -> s
        }
    val htmlPath = rawPath.substringBefore('#').substringBefore('?')
    if (isDeckHtmlFile(htmlPath)) return DeckLinkTarget.Local(decodeLinkPath(htmlPath), null, rawPath.substring(htmlPath.length))
    val pathPart =
        when {
            fileUri -> decodeLinkPath(rawPath)
            s.startsWith("/") || s.startsWith("~/") || s.startsWith("./") || s.startsWith("../") -> s
            s.startsWith("#") -> return DeckLinkTarget.Other(s)
            !s.contains(' ') && (s.contains('/') || s.substringAfterLast('.', "").length in 1..5) -> s
            else -> return DeckLinkTarget.Other(s)
        }
    val m = LINE_SUFFIX_RX.matchEntire(pathPart) ?: return DeckLinkTarget.Local(pathPart, null)
    val line = m.groupValues[2].ifEmpty { m.groupValues[3] }.toIntOrNull()
    return DeckLinkTarget.Local(m.groupValues[1], line)
}

internal fun DeckLinkTarget.Local.guestPaths(cwd: String): List<String> =
    when {
        path.startsWith("/") -> listOf(path)
        path.startsWith("~/") -> listOf("${Proot.GUEST_HOME}/${path.removePrefix("~/")}")
        else -> {
            val relative = path.removePrefix("./")
            val home = "${Proot.GUEST_HOME}/$relative"
            if (isDeckHtmlFile(path) && cwd != Proot.GUEST_HOME) listOf("${cwd.trimEnd('/')}/$relative", home) else listOf(home)
        }
    }

internal fun DeckLinkTarget.Local.resolveFile(
    runtime: Runtime,
    cwd: String,
    matches: (File) -> Boolean,
): Pair<String, File>? =
    guestPaths(cwd).firstNotNullOfOrNull { path ->
        val file = File(path).takeIf(matches) ?: runtime.proot.guestFile(path)?.takeIf(matches)
        file?.let { path to it }
    }

internal fun openDeckFileInAndroid(
    context: Context,
    uri: Uri,
    mime: String,
    urlSuffix: String = "",
): Boolean =
    runCatching {
        val target = if (urlSuffix.isEmpty()) uri else Uri.parse("$uri$urlSuffix")
        val intent =
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(target, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if ('#' in urlSuffix) intent.clipData = ClipData.newRawUri(null, Uri.parse("$uri${urlSuffix.substringBefore('#')}"))
        if (mime == DECK_HTML_MIME) {
            val browser =
                Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid"))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .resolveActivity(context.packageManager)
                    ?.packageName
            if (browser != null && runCatching { context.startActivity(Intent(intent).setPackage(browser)) }.isSuccess) return true
        }
        context.startActivity(intent)
    }.isSuccess

internal class DeckLinkHandler(
    private val context: Context,
    private val runtime: Runtime,
    private val cwd: String,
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
        val (guest, host) = target.resolveFile(runtime, cwd, File::exists) ?: return onMissing()
        val html = isDeckHtmlFile(target.path) || isDeckHtmlFile(host.name)
        val ext = host.extension.lowercase(Locale.ROOT)
        when {
            host.isDirectory -> runtime.openFiles(guest)
            html -> openExternally(host, guest, DECK_HTML_MIME, target.urlSuffix)
            isImage(host.name) -> onImage(guest)
            ext in TEXT_EXTS -> runtime.edit(guest)
            else -> openExternally(host, guest, MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*")
        }
    }

    private fun openExternally(
        host: File,
        guest: String,
        mime: String,
        urlSuffix: String = "",
    ) {
        val uri = runCatching { FileProvider.getUriForFile(context, context.packageName + ".files", host) }.getOrNull()
        if (uri == null || !openDeckFileInAndroid(context, uri, mime, urlSuffix)) {
            runtime.openFiles(guest.substringBeforeLast('/').ifEmpty { Proot.GUEST_HOME })
        }
    }
}
