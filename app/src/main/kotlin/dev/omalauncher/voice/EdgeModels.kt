package dev.omalauncher.voice

import android.content.Context
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

internal interface EdgeDecoder : AutoCloseable {
    fun push(samples: FloatArray)
    fun finish()
    fun reset()
}

internal interface EdgeSynth : AutoCloseable {
    val rate: Int
    fun play(text: String, audio: (FloatArray) -> Unit)
    fun cancel()
}

internal interface EdgeFilter : AutoCloseable {
    fun process(input: FloatArray, output: FloatArray)
}

internal enum class EdgePack(val key: String) {
    Asr("asr"), Male("voice_2"), Third("voice_3"), Editor("editor");

    private fun root(context: Context) = File(context.noBackupFilesDir, "edge/$key")
    private fun manifest(context: Context) = context.assets.open("edge-$key.json").bufferedReader().use { it.readText() }
    private var revision by mutableIntStateOf(0)

    private var expected: String? = null
    private var network: ModelFiles? = null
    val archive get() = "edge-$key.zip"

    fun download(context: Context): ModelFiles? {
        if (this == Editor) return null
        network?.let { return it }
        val index = context.assets.open("edge-archives.json").bufferedReader().use { JSONObject(it.readText()) }
        val base = index.getString("base")
        if (base.isBlank()) return null
        val file = index.getJSONObject("files").getJSONArray(key)
        val part = ModelFiles.Part(archive, "$base/$archive", file.getLong(0), file.getString(1))
        return ModelFiles("Edge", "edge-downloads/$key", listOf(part), "edge-download-$key").also { network = it }
    }

    class Space(val missing: Long) : java.io.IOException()

    fun bytes(context: Context): Long {
        val spec = JSONObject(manifest(context))
        return spec.keys().asSequence().sumOf { spec.getJSONArray(it).getLong(0) }
    }

    fun directory(context: Context): File? {
        revision
        if (!EdgeNative.available) return null
        val root = root(context)
        return runCatching {
            val marker = File(root, "active")
            if (!marker.isFile) return null
            val version = expected ?: digest(manifest(context).byteInputStream()).also { expected = it }
            File(root, version).takeIf { marker.readText() == version && File(it, "meta.json").isFile }
        }.getOrNull()
    }

    @Synchronized
    fun install(context: Context, input: InputStream) {
        val raw = manifest(context)
        val manifest = JSONObject(raw)
        val pending = manifest.keys().asSequence().toMutableSet()
        val root = root(context).apply { mkdirs() }
        val version = digest(raw.byteInputStream())
        val stage = File(root, "staging")
        stage.deleteRecursively()
        val missing = pending.sumOf { manifest.getJSONArray(it).getLong(0) } + 16L * 1024 * 1024 - root.usableSpace
        if (missing > 0) throw Space(missing)
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(pending.remove(name))
                    val spec = manifest.getJSONArray(name)
                    val target = File(stage, name)
                    require(target.canonicalFile.toPath().startsWith(stage.canonicalFile.toPath()))
                    target.parentFile!!.mkdirs()
                    target.outputStream().buffered().use { sink ->
                        check(digest(zip, spec.getLong(0), sink) == spec.getString(1))
                    }
                }
            }
            check(pending.isEmpty())
            when (this) {
                Asr -> EdgeNative.decoder(stage) { _, _, _ -> }.close()
                Male, Third -> EdgeNative.synth(stage).close()
                Editor -> DictationModel.validate(stage)
            }
            val active = File(root, version)
            val backup = File(root, "backup")
            backup.deleteRecursively()
            if (active.exists()) check(active.renameTo(backup))
            if (!stage.renameTo(active)) {
                backup.renameTo(active)
                error(key)
            }
            try {
                File(root, "next").apply { writeText(version) }.let { check(it.renameTo(File(root, "active"))) }
            } catch (failure: Exception) {
                active.deleteRecursively()
                if (backup.exists()) check(backup.renameTo(active))
                throw failure
            }
            backup.deleteRecursively()
            root.listFiles()?.filter { it.isDirectory && it != active }?.forEach { it.deleteRecursively() }
            if (this == Editor) DictationModel.clear()
            if (this == Asr) AssistantAsr.clear()
            revision++
        } finally {
            stage.deleteRecursively()
        }
    }

    @Synchronized
    fun delete(context: Context) {
        check(root(context).deleteRecursively())
        if (this == Editor) EdgePrefs.set(context, key, false)
        if (this == Asr) AssistantAsr.clear()
        revision++
    }

    private fun digest(input: InputStream, size: Long? = null, output: java.io.OutputStream? = null): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            count += n
            require(size == null || count <= size)
            sha.update(buffer, 0, n)
            output?.write(buffer, 0, n)
        }
        check(size == null || count == size)
        return sha.digest().joinToString("") { "%02x".format(it) }
    }
}

internal object EdgePrefs {
    private var revision by mutableIntStateOf(0)
    private fun store(context: Context) = context.getSharedPreferences("edge-voice", Context.MODE_PRIVATE)
    private fun data(context: Context): JSONObject {
        revision
        return Versioned.read(store(context).getString("settings", null), 1) as? JSONObject ?: JSONObject()
    }

    fun enabled(context: Context, key: String) = EdgeNative.available && data(context).optBoolean(key, key == "barge")

    fun set(context: Context, key: String, on: Boolean) {
        val next = data(context).put(key, on)
        if (on && key == "voice_2") next.put("voice_3", false)
        if (on && key == "voice_3") next.put("voice_2", false)
        store(context).edit { putString("settings", Versioned.write(1, next)) }
        if (dev.omalauncher.BuildConfig.GIGA_EDITOR && (key == "asr" || key == EdgePack.Editor.key)) DictationModel.clear()
        if (key == "asr") AssistantAsr.clear()
        revision++
    }

    fun asr(context: Context, locale: Locale): File? =
        if (locale.language in setOf("ru", "en") && enabled(context, "asr")) EdgePack.Asr.directory(context) else null

    fun tts(context: Context, locale: Locale): File? =
        if (locale.language != "ru") null else listOf(EdgePack.Male, EdgePack.Third)
            .firstNotNullOfOrNull { if (enabled(context, it.key)) it.directory(context) else null }
}
