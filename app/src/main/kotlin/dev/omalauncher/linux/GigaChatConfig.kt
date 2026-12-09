package dev.omalauncher.linux

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class GigaChatContour(
    val id: String,
    val host: String,
) {
    PROD("prod", "https://gigachat.sberdevices.ru"),
    IFT("ift", "https://gigachat.ift.sberdevices.ru"),
    ;

    companion object {
        fun fromId(id: String?): GigaChatContour = entries.firstOrNull { it.id == id } ?: PROD
    }
}

data class GigaChatModelSpec(
    val id: String,
    val displayName: String,
    val contextTokens: Int = 131_072,
    val outputTokens: Int = 16_384,
    val reasoning: Boolean = false,
    val variants: List<String> = emptyList(),
)

object GigaChatCatalog {
    const val PROVIDER_ID = "gigachat"
    const val DEFAULT_MODEL = "GigaChat-4-708B-A41B"
    const val SMALL_MODEL = "GigaChat-4-37B-A4B"

    val MODELS: List<GigaChatModelSpec> =
        listOf(
            GigaChatModelSpec(
                id = DEFAULT_MODEL,
                displayName = "GigaChat 4 (708B)",
                contextTokens = 131_072,
                outputTokens = 16_384,
                reasoning = true,
                variants = listOf("off", "low", "medium", "high"),
            ),
            GigaChatModelSpec(
                id = SMALL_MODEL,
                displayName = "GigaChat 4 (37B)",
                contextTokens = 131_072,
                outputTokens = 16_384,
            ),
            GigaChatModelSpec(
                id = "GigaChat-3.5-432B-A28B",
                displayName = "GigaChat 3.5 (432B)",
                contextTokens = 131_072,
                outputTokens = 16_384,
            ),
        )

    fun normalizeModel(id: String?): String = MODELS.firstOrNull { it.id == id }?.id ?: DEFAULT_MODEL
}

data class GigaChatSettings(
    val enabled: Boolean = false,
    val contour: GigaChatContour = GigaChatContour.PROD,
    val defaultModel: String = GigaChatCatalog.DEFAULT_MODEL,
    val setAsDefault: Boolean = true,
)

data class GigaChatCredentials(
    val login: String,
    val password: String,
) {
    val isValid: Boolean get() = login.isNotBlank() && password.isNotBlank()
}

interface SecretCipher {
    fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray>

    fun decrypt(
        iv: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray
}

class AndroidKeyStoreCipher(
    private val alias: String = KEY_ALIAS,
) : SecretCipher {
    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec =
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return cipher.iv.copyOf() to cipher.doFinal(plaintext)
    }

    override fun decrypt(
        iv: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private companion object {
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "omalauncher_gigachat_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}

class GigaChatStore(
    private val storageDir: File,
    private val cipher: SecretCipher = AndroidKeyStoreCipher(),
) {
    private val settingsFile = File(storageDir, SETTINGS_FILE)
    private val authFile = File(storageDir, AUTH_FILE)

    fun loadSettings(): GigaChatSettings {
        val data = Versioned.readFile(settingsFile, SCHEMA_VERSION) ?: return GigaChatSettings()
        return GigaChatSettings(
            enabled = data.optBoolean("enabled", false),
            contour = GigaChatContour.fromId(data.optString("contour", "")),
            defaultModel = GigaChatCatalog.normalizeModel(data.optString("defaultModel", "")),
            setAsDefault = data.optBoolean("setAsDefault", true),
        )
    }

    fun saveSettings(settings: GigaChatSettings) {
        storageDir.mkdirs()
        val data =
            JSONObject()
                .put("enabled", settings.enabled)
                .put("contour", settings.contour.id)
                .put("defaultModel", GigaChatCatalog.normalizeModel(settings.defaultModel))
                .put("setAsDefault", settings.setAsDefault)
        Versioned.writeFile(settingsFile, SCHEMA_VERSION, data)
    }

    fun hasCredentials(): Boolean = authFile.isFile

    fun loadCredentials(): GigaChatCredentials? {
        val data = Versioned.readFile(authFile, SCHEMA_VERSION) ?: return null
        val ivB64 = data.optString("iv").takeIf { it.isNotEmpty() } ?: return null
        val ctB64 = data.optString("ct").takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            val decoder = Base64.getDecoder()
            val plain = cipher.decrypt(decoder.decode(ivB64), decoder.decode(ctB64))
            val obj = JSONObject(String(plain, Charsets.UTF_8))
            GigaChatCredentials(
                login = obj.optString("login").trim(),
                password = obj.optString("password"),
            ).takeIf { it.isValid }
        }.onFailure {
            Log.w(TAG, "cannot decrypt stored gigachat credentials")
        }.getOrNull()
    }

    fun saveCredentials(credentials: GigaChatCredentials) {
        require(credentials.isValid) { "empty credentials" }
        storageDir.mkdirs()
        val payload =
            JSONObject()
                .put("login", credentials.login.trim())
                .put("password", credentials.password)
                .toString()
                .toByteArray(Charsets.UTF_8)
        val (iv, ct) = cipher.encrypt(payload)
        val encoder = Base64.getEncoder()
        val data =
            JSONObject()
                .put("iv", encoder.encodeToString(iv))
                .put("ct", encoder.encodeToString(ct))
        Versioned.writeFile(authFile, SCHEMA_VERSION, data)
    }

    fun clearCredentials() {
        authFile.delete()
    }

    companion object {
        private const val TAG = "gigachat-store"
        const val SCHEMA_VERSION = 1
        const val SETTINGS_FILE = "gigachat-opencode.json"
        const val AUTH_FILE = "gigachat-opencode-auth.json"
    }
}
