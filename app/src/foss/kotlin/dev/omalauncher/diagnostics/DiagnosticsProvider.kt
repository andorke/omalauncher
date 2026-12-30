package dev.omalauncher.diagnostics

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.net.toUri
import dev.omalauncher.digitalassistant.vis.OmalauncherVoiceInteractionService
import dev.omalauncher.voice.live.CallDiagnostics
import dev.omalauncher.voice.voiceUnlocked
import java.io.FileNotFoundException
import java.io.IOException

class DiagnosticsProvider : ContentProvider() {
    private val endpoint by lazy { "content://${requireNotNull(context).packageName}.diagnostics/v1/snapshot".toUri() }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val app = requireNotNull(context)
        if (Binder.getCallingUid() != Process.SHELL_UID || !app.voiceUnlocked()) throw SecurityException()
        if (uri != endpoint || mode != "r") throw FileNotFoundException()
        return openPipeHelper(uri, "application/json", null, Unit) { pipe, _, _, _, _ ->
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { output ->
                    val active = OmalauncherVoiceInteractionService.current()?.callSession?.callDiagnostics
                    val data = CallDiagnostics.snapshot(app.noBackupFilesDir, active).toString().toByteArray()
                    if (app.voiceUnlocked()) output.write(data)
                }
            } catch (_: IOException) {
                return@openPipeHelper
            } catch (_: RuntimeException) {
                return@openPipeHelper
            }
        }
    }

    override fun getType(uri: Uri): String? = if (uri == endpoint) "application/json" else null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = throw UnsupportedOperationException()
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
