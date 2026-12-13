package dev.omalauncher.voice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import java.io.*
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.*

internal data class VoiceProfile(val word: String, val samples: List<FloatArray>)

internal enum class Profile(val count: Int) {
    Wake(10), Speaker(3);

    private val alias get() = "oma.edge.$name.1"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, alias))
    private fun key(): SecretKey? = store().getKey(alias, null) as? SecretKey

    @Synchronized
    fun save(context: Context, profile: VoiceProfile) {
        require(profile.samples.size == count)
        val data = ByteArrayOutputStream()
        DataOutputStream(data).use { out ->
            out.writeInt(1)
            out.writeUTF(profile.word)
            for (sample in profile.samples) {
                require(sample.size in 1..2048 && sample.all(Float::isFinite))
                out.writeInt(sample.size)
                sample.forEach(out::writeFloat)
            }
        }
        val secret = key() ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        val target = file(context)
        val out = target.startWrite()
        try {
            out.write(cipher.iv)
            out.write(cipher.doFinal(data.toByteArray()))
            target.finishWrite(out)
        } catch (failure: Throwable) {
            target.failWrite(out)
            throw failure
        }
    }

    @Synchronized
    fun load(context: Context): VoiceProfile? = runCatching {
        val bytes = file(context).readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key()), GCMParameterSpec(128, bytes, 0, 12))
        DataInputStream(cipher.doFinal(bytes, 12, bytes.size - 12).inputStream()).use { input ->
            check(input.readInt() == 1)
            VoiceProfile(input.readUTF(), List(count) {
                FloatArray(input.readInt().also { require(it in 1..2048) }) { input.readFloat().also { require(it.isFinite()) } }
            })
        }
    }.getOrNull()

    fun exists(context: Context) = file(context).baseFile.isFile

    @Synchronized
    fun delete(context: Context) {
        file(context).delete()
        store().deleteEntry(alias)
    }
}

internal object OwnerVoice {
    private const val SHA = "00eddc01af58afef93d870df1138e41711619b4b7c1c505b48106ee003daa833"
    private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/wespeaker_en_voxceleb_CAM%2B%2B.onnx"
    val files by lazy { ModelFiles("WeSpeaker", "edge/speaker", listOf(ModelFiles.Part("speaker.onnx", URL, 29281675, SHA)), "edge-speaker") }

    fun vector(context: Context, samples: FloatArray): FloatArray {
        require(samples.size >= 16000 && samples.energy() > 0.002f)
        val path = File(files.dir(context), "speaker.onnx")
        val hash = MessageDigest.getInstance("SHA-256")
        path.inputStream().buffered().use { input ->
            val block = ByteArray(65536)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                hash.update(block, 0, n)
            }
        }
        check(hash.digest().joinToString("") { "%02x".format(it) } == SHA)
        val engine = SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model = path.path, numThreads = 2))
        try {
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(samples, 16000)
                stream.inputFinished()
                check(engine.isReady(stream))
                return normalize(engine.compute(stream))
            } finally {
                stream.release()
            }
        } finally {
            engine.release()
        }
    }

    fun compare(profile: VoiceProfile, sample: FloatArray) = profile.samples.map { ref ->
        require(ref.size == sample.size)
        ref.indices.sumOf { (ref[it] * sample[it]).toDouble() }
    }.average()
}

private fun normalize(input: FloatArray): FloatArray {
    val length = sqrt(input.sumOf { (it * it).toDouble() }).toFloat()
    require(length.isFinite() && length > 0.00001f)
    return FloatArray(input.size) { input[it] / length }
}

internal object WakeTemplates {
    private val coefficients = FloatArray(16) { (2 * cos(2 * PI * 210 * 1.24.pow(it) / 16000)).toFloat() }

    fun frame(pcm: FloatArray): FloatArray {
        val bands = FloatArray(coefficients.size) { i ->
            var last = 0f
            var older = 0f
            val c = coefficients[i]
            for (value in pcm) {
                val next = value + c * last - older
                older = last
                last = next
            }
            ln(max(1e-8f, last * last + older * older - c * last * older))
        }
        val mean = bands.average().toFloat()
        return normalize(FloatArray(bands.size) { bands[it] - mean })
    }

    fun template(pcm: FloatArray): FloatArray {
        val n = pcm.size / 512
        require(n in 6..80)
        return FloatArray(n * 16).also { target ->
            for (i in 0 until n) frame(pcm.copyOfRange(i * 512, (i + 1) * 512)).copyInto(target, i * 16)
        }
    }

    fun matches(ref: FloatArray, frames: List<FloatArray>): Boolean {
        val n = ref.size / 16
        val m = frames.size
        if (m < 6 || m * 3 < n * 2 || m * 2 > n * 3) return false
        var prev = FloatArray(m + 1) { Float.POSITIVE_INFINITY }
        prev[0] = 0f
        for (i in 0 until n) {
            val next = FloatArray(m + 1) { Float.POSITIVE_INFINITY }
            for (j in 1..m) {
                val actual = frames[j - 1]
                var distance = 1f
                for (k in 0..15) distance -= actual[k] * ref[i * 16 + k]
                next[j] = distance + minOf(prev[j], next[j - 1], prev[j - 1])
            }
            prev = next
        }
        return prev[m] < max(n, m) * 0.49f
    }

    fun command(text: String, word: String): String? {
        val match = Regex("^([\\p{L}\\p{N}]+)(?:[\\s,.!?:—-]+|$)").find(text.trim()) ?: return null
        if (!word.equals(match.groupValues[1], ignoreCase = true)) return null
        return text.trim().drop(match.value.length).trim().takeIf { it.any(Char::isLetterOrDigit) }
    }
}

internal fun trainingSample(context: Context, cancelled: () -> Boolean): FloatArray {
    val buffer = FloatArray(16000 * 6)
    var size = 0
    var quiet = 0
    var ticks = 0
    recordVoice(context, false) { chunk ->
        if (cancelled()) return@recordVoice false
        ticks++
        val sound = chunk.energy() > 0.003f
        if (sound || size > 0) {
            if (size + chunk.size > buffer.size) return@recordVoice false
            chunk.copyInto(buffer, size)
            size += chunk.size
            quiet = if (sound) 0 else quiet + 1
        }
        ticks < 250 && quiet < 18
    }
    check(!cancelled() && quiet >= 18)
    val speech = buffer.copyOf(size - quiet * 512)
    require(speech.size >= 3072 && speech.all { it.isFinite() } && speech.count { abs(it) > 0.99f } < speech.size / 20)
    return speech
}

internal fun transcribeSample(dir: File, pcm: FloatArray): String {
    val result = EdgeTranscript(false)
    EdgeNative.decoder(dir) { id, text, final -> result.accept(id, text, final) }.use { decoder ->
        for (offset in pcm.indices step 512) decoder.push(pcm.copyOfRange(offset, min(offset + 512, pcm.size)))
        repeat(40) { decoder.push(FloatArray(512)) }
        decoder.finish()
    }
    return result.committed
}
