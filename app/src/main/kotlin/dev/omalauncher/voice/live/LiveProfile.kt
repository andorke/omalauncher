package dev.omalauncher.voice.live

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class LiveProfile(
    val key: String = "",
    val facts: String = "",
    val shareDeck: Boolean = true,
    val shareAgents: Boolean = false,
) {
    override fun toString() = "LiveProfile(configured=${key.isNotBlank()})"

    internal fun editFact(operation: String, fact: String, previous: String?): LiveProfile {
        val items = facts.lines().filter { it.isNotBlank() }.toMutableList()
        if (operation != "save") check(previous != null && items.remove(previous))
        if (operation != "forget") {
            check(operation == "save" || operation == "replace")
            check(fact.isNotBlank() && fact.length <= 240 && safeData(fact, 240) == fact)
            if (fact !in items) items += fact
        }
        val text = items.joinToString("\n")
        check(text.length <= 1200)
        return copy(facts = text)
    }

    internal fun encode() = Versioned.write(VERSION, JSONObject().put("key", key).put("facts", facts.take(1200))
        .put("shareDeck", shareDeck).put("shareAgents", shareAgents))

    companion object {
        const val VERSION = 4

        internal fun decode(value: String, ownerOptIn: Boolean = false): LiveProfile {
            val data = Versioned.read(value, VERSION) { from, payload ->
                val prior = payload as JSONObject
                when (from) {
                    1 -> prior.put("shareDeck", false).put("shareAgents", false)
                    2 -> Unit
                    3 -> if (ownerOptIn) prior.put("shareDeck", true)
                    else -> error("Unknown call profile version")
                }
                prior
            } as JSONObject
            return LiveProfile(data.getString("key"), data.optString("facts").take(1200),
                ownerOptIn || data.optBoolean("shareDeck"), data.optBoolean("shareAgents"))
        }
    }
}

internal class LiveStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "petr-call-v1"))
    @Volatile var revision = 0L
        private set
    private val hasKey = MutableStateFlow(false)
    val configured = hasKey.asStateFlow()
    @Volatile var sharedFacts = ""
        private set

    private fun key(): SecretKey {
        val alias = "omalauncher.live"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    @Synchronized
    fun read(): LiveProfile {
        if (!file.baseFile.exists()) return LiveProfile().also(::publish)
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val raw = String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        val profile = LiveProfile.decode(raw, dev.omalauncher.BuildConfig.PETR_DECK_OPT_IN)
        if (JSONObject(raw).optInt("v") in 1 until LiveProfile.VERSION) write(profile)
        return profile.also(::publish)
    }

    private fun publish(profile: LiveProfile) {
        sharedFacts = if (profile.shareAgents) safeData(profile.facts, 1200) else ""
        hasKey.value = profile.key.isNotBlank()
    }

    @Synchronized
    fun remember(expected: LiveProfile, owner: Long, request: CallAction): LiveProfile {
        check(revision == owner && expected.key.isNotBlank() && read() == expected)
        return expected.editFact(request.operation, request.value, request.previous).also { write(it); publish(it) }
    }

    @Synchronized
    fun save(value: LiveProfile) {
        val saved = value.copy(
            facts = value.facts.take(1200),
            shareDeck = dev.omalauncher.BuildConfig.PETR_DECK_OPT_IN || value.shareDeck,
        )
        write(saved)
        revision++
        publish(saved)
    }

    private fun write(value: LiveProfile) {
        if (value.key.isBlank() && value.facts.isBlank()) {
            file.delete()
            check(!file.baseFile.exists())
            return
        }
        val text = value.encode()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val content = cipher.iv + cipher.doFinal(text.toByteArray())
        val stream = file.startWrite()
        try {
            stream.write(content)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }
}
