package dev.omalauncher.linux

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.BuildConfig
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class GigaChatController(
    private val storageDir: File,
    private val guestHomeProvider: () -> File,
    private val isLinuxReady: () -> Boolean,
    private val rootCaPem: ByteArray?,
    private val debugImportEnabled: Boolean = BuildConfig.DEBUG,
    cipher: SecretCipher = AndroidKeyStoreCipher(),
    transportOverride: GigaChatHttpTransport? = null,
) {
    private val store = GigaChatStore(storageDir, cipher)
    private val transport: GigaChatHttpTransport =
        transportOverride ?: DirectGigaChatTransport(GigaChatTls.socketFactory(rootCaPem))

    var settings by mutableStateOf(GigaChatSettings())
        private set

    var hasCredentials by mutableStateOf(false)
        private set

    var savedLogin by mutableStateOf("")
        private set

    var bridgeRunning by mutableStateOf(false)
        private set

    var onSessionInvalidated: () -> Unit = {}

    private val tokenManager =
        GigaChatTokenManager(
            hostProvider = { settings.contour.host },
            credentialsProvider = { store.loadCredentials() },
            transport = transport,
        )

    private val bridge =
        GigaChatBridge(
            hostProvider = { settings.contour.host },
            tokenManager = tokenManager,
            transport = transport,
        )

    fun bridgeEnv(): List<String> = bridge.env

    fun load() {
        importDebugStagingIfPresent()
        settings = store.loadSettings()
        val creds = store.loadCredentials()
        hasCredentials = creds != null
        savedLogin = creds?.login.orEmpty()
    }

    fun onLinuxReady() {
        load()
        bridgeRunning = reconcileRuntime(invalidateSession = false)
    }

    fun stop() {
        bridge.stop()
        bridgeRunning = false
    }

    suspend fun save(
        newSettings: GigaChatSettings,
        loginInput: String,
        passwordInput: String,
    ): Result<Unit> {
        val result =
            withContext(Dispatchers.IO) {
                runCatching {
                    val cleanLogin = loginInput.trim()
                    val existing = store.loadCredentials()
                    val effectiveCreds =
                        when {
                            cleanLogin.isNotEmpty() && passwordInput.isNotEmpty() -> GigaChatCredentials(cleanLogin, passwordInput)
                            cleanLogin.isNotEmpty() && existing != null -> GigaChatCredentials(cleanLogin, existing.password)
                            cleanLogin.isEmpty() && passwordInput.isEmpty() -> existing
                            else -> error("password is required for new login")
                        }
                    if (effectiveCreds != null) {
                        store.saveCredentials(effectiveCreds)
                    } else if (newSettings.enabled) {
                        error("login and password are required")
                    }
                    val normalized =
                        newSettings.copy(
                            defaultModel = GigaChatCatalog.normalizeModel(newSettings.defaultModel),
                        )
                    store.saveSettings(normalized)
                    tokenManager.invalidate()
                    Triple(normalized, effectiveCreds != null, effectiveCreds?.login.orEmpty())
                }
            }
        return result.map { (normalized, hasCreds, login) ->
            settings = normalized
            hasCredentials = hasCreds
            savedLogin = login
            val running = withContext(Dispatchers.IO) { reconcileRuntime(invalidateSession = true) }
            bridgeRunning = running
        }
    }

    suspend fun clear() {
        val disabled = settings.copy(enabled = false)
        withContext(Dispatchers.IO) {
            store.clearCredentials()
            store.saveSettings(disabled)
            tokenManager.invalidate()
        }
        settings = disabled
        hasCredentials = false
        savedLogin = ""
        bridgeRunning = withContext(Dispatchers.IO) { reconcileRuntime(invalidateSession = true) }
    }

    suspend fun verify(
        contour: GigaChatContour,
        loginInput: String,
        passwordInput: String,
    ): GigaChatVerifyResult =
        withContext(Dispatchers.IO) {
            val cleanLogin = loginInput.trim()
            val existing = store.loadCredentials()
            val creds =
                when {
                    cleanLogin.isNotEmpty() && passwordInput.isNotEmpty() -> GigaChatCredentials(cleanLogin, passwordInput)
                    cleanLogin.isNotEmpty() && existing != null -> GigaChatCredentials(cleanLogin, existing.password)
                    cleanLogin.isEmpty() && passwordInput.isEmpty() && existing != null -> existing
                    else -> return@withContext GigaChatVerifyResult(ok = false, error = "enter login and password")
                }
            tokenManager.verify(contour.host, creds)
        }

    fun applyDebugImportNow(): Boolean {
        if (!importDebugStagingIfPresent()) return false
        settings = store.loadSettings()
        val creds = store.loadCredentials()
        hasCredentials = creds != null
        savedLogin = creds?.login.orEmpty()
        if (isLinuxReady()) bridgeRunning = reconcileRuntime(invalidateSession = true)
        return true
    }

    private fun reconcileRuntime(invalidateSession: Boolean): Boolean {
        val shouldRun = settings.enabled && hasCredentials && isLinuxReady()
        val running =
            if (shouldRun) {
                if (invalidateSession) bridge.stop()
                bridge.start()
            } else {
                bridge.stop()
                false
            }
        if (isLinuxReady()) {
            OpenCodeConfigSync.sync(guestHomeProvider(), settings).onFailure {
                Log.w(TAG, "cannot sync opencode.json", it)
            }
        }
        if (invalidateSession) {
            onSessionInvalidated()
        }
        return running
    }

    private fun importDebugStagingIfPresent(): Boolean {
        if (!debugImportEnabled) return false
        val staging = File(storageDir, DEBUG_STAGING_FILE)
        if (!staging.isFile) return false
        return try {
            val obj = JSONObject(staging.readText(Charsets.UTF_8))
            val login = obj.optString("login").trim()
            val password = obj.optString("password")
            if (login.isEmpty() || password.isEmpty()) return false
            store.saveCredentials(GigaChatCredentials(login, password))
            val imported =
                GigaChatSettings(
                    enabled = obj.optBoolean("enabled", true),
                    contour = GigaChatContour.fromId(obj.optString("contour", GigaChatContour.PROD.id)),
                    defaultModel = GigaChatCatalog.normalizeModel(obj.optString("defaultModel", GigaChatCatalog.DEFAULT_MODEL)),
                    setAsDefault = obj.optBoolean("setAsDefault", true),
                )
            store.saveSettings(imported)
            tokenManager.invalidate()
            true
        } catch (e: Exception) {
            Log.w(TAG, "debug gigachat import failed", e)
            false
        } finally {
            staging.delete()
        }
    }

    companion object {
        private const val TAG = "gigachat"
        const val DEBUG_STAGING_FILE = "gigachat-import.json"

        fun create(
            context: Context,
            proot: Proot,
            isLinuxReady: () -> Boolean,
        ): GigaChatController {
            val pem =
                runCatching {
                    context.resources.openRawResource(R.raw.russian_trusted_root).use { it.readBytes() }
                }.getOrNull()
            return GigaChatController(
                storageDir = context.noBackupFilesDir,
                guestHomeProvider = { proot.home },
                isLinuxReady = isLinuxReady,
                rootCaPem = pem,
            )
        }
    }
}
