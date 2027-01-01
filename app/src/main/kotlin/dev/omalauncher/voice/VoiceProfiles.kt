package dev.omalauncher.voice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.annotation.StringRes
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dev.omalauncher.R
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

    fun binding() = SHA + "/" + java.util.UUID.randomUUID()

    fun matches(score: Double?) = score != null && score.isFinite() && score in 0.65..1.0

    fun score(context: Context, pcm: FloatArray, binding: String): Double? = runCatching {
        val profile = checkNotNull(Profile.Speaker.load(context))
        if (binding.isNotEmpty()) require(binding.startsWith("$SHA/") && binding == profile.word)
        val frames = pcm.size / 512
        val voiced = (0 until frames).filter { i ->
            var sum = 0f
            for (j in i * 512 until (i + 1) * 512) sum += pcm[j] * pcm[j]
            sum > 512f * 0.003f * 0.003f
        }
        require(voiced.size >= 16)
        val first = voiced.first() * 512
        val end = (voiced.last() + 1) * 512
        require(end - first >= 16000)
        var lowest = 1.0
        var start = first
        while (start < end) {
            val stop = minOf(end, start + 48000)
            val cut = pcm.copyOfRange(minOf(start, stop - 16000), stop)
            val embedding = try { vector(context, cut) } finally { cut.fill(0f) }
            require(profile.samples.none { ref -> ref.contentEquals(embedding) })
            lowest = minOf(lowest, compare(profile, embedding))
            start = stop
        }
        lowest
    }.getOrNull()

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

internal class WakeNoiseFloor {
    private var floor = 0.0008f

    fun aboveFloor(rms: Float) = rms.isFinite() && rms > (floor * 1.8f).coerceIn(0.0015f, 0.075f)

    fun voiced(rms: Float): Boolean {
        if (!rms.isFinite()) return false
        val voiced = aboveFloor(rms)
        val rate = if (rms < floor) 0.25f else 0.018f
        floor += rate * (rms.coerceAtMost(0.035f) - floor)
        return voiced
    }
}

internal class WakeTemplateMatcher(private val samples: List<FloatArray>) {
    private val columns = samples.map { sample ->
        FloatArray(sample.size / 16 + 1) { if (it == 0) 0f else Float.POSITIVE_INFINITY }
    }
    private var size = 0
    private val lastMatch = (columns.map { it.lastIndex }.sortedDescending().getOrNull(1) ?: 0) * 3 / 2
    val exhausted get() = size >= lastMatch

    fun clear() {
        if (size == 0) return
        size = 0
        for (column in columns) {
            column.fill(Float.POSITIVE_INFINITY)
            column[0] = 0f
        }
    }

    fun push(frame: FloatArray): Boolean {
        size++
        var hits = 0
        for (index in samples.indices) {
            val reference = samples[index]
            val column = columns[index]
            val n = column.lastIndex
            if (size * 2 > n * 3) continue
            var diagonal = column[0]
            column[0] = Float.POSITIVE_INFINITY
            for (i in 1..n) {
                val old = column[i]
                var distance = 1f
                val offset = (i - 1) * 16
                for (band in 0..15) distance -= frame[band] * reference[offset + band]
                column[i] = distance + minOf(column[i - 1], old, diagonal)
                diagonal = old
            }
            if (size >= 6 && size * 3 >= n * 2 && column[n] < max(n, size) * 0.49f) hits++
        }
        return hits >= 2
    }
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
        if (bands.all { it == bands[0] }) return FloatArray(bands.size)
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

    private fun wakeKey(word: String): String = when (val key = word.lowercase().replace('ё', 'е')) {
        "oma" -> "ома"
        else -> key
    }

    fun sameWord(first: String, second: String) = wakeKey(first) == wakeKey(second)

    fun command(text: String, word: String): String? {
        val match = Regex("^([\\p{L}\\p{N}]+)(?:[\\s,.!?:—-]+|$)").find(text.trim()) ?: return null
        if (!sameWord(word, match.groupValues[1])) return null
        return text.trim().drop(match.value.length).trim().takeIf { it.any(Char::isLetterOrDigit) }
    }
}

internal class TrainingError(@StringRes val reason: Int) : Exception()

internal fun trainingSample(
    kind: Profile,
    finish: () -> Boolean = { false },
    onLevel: (Float) -> Unit = {},
    capture: ((FloatArray) -> Boolean) -> Unit,
): FloatArray {
    val calibration = 16
    val frameSize = 512
    val levels = FloatArray(250)
    val buffer = FloatArray(levels.size * frameSize)
    var threshold = 0f
    var start = -1
    var end = 0
    var ticks = 0
    var manual = false
    capture { chunk ->
        val energy = chunk.energy()
        if (!energy.isFinite()) throw TrainingError(R.string.edge_mic)
        chunk.copyInto(buffer, ticks * frameSize)
        levels[ticks++] = energy
        if (ticks < calibration) return@capture true
        if (ticks == calibration) {
            val ambient = levels.copyOf(calibration).sortedArray()[calibration / 4]
            threshold = (ambient * 2.5f).coerceIn(0.0015f, 0.03f)
            onLevel(0f)
        }
        if (ticks % 3 == 0) onLevel((energy * 12f).coerceAtMost(1f))
        val first = if (ticks == calibration) 0 else ticks - 1
        for (frame in first until ticks) {
            if (levels[frame] > threshold) {
                if (start < 0) start = frame
                end = frame + 1
            } else if (start >= 0 && end - start < 3) {
                start = -1
            }
        }
        manual = finish()
        !manual && ticks < levels.size && (start < 0 || ticks - end < 18)
    }
    if (end == 0) throw TrainingError(R.string.edge_silent)
    val minimum = if (kind == Profile.Wake) 6 else 32
    val maximum = if (kind == Profile.Wake) 80 else 187
    if (start < 0 || end - start < minimum) throw TrainingError(R.string.edge_short)
    if ((!manual && ticks - end < 18) || end - start > maximum) throw TrainingError(R.string.edge_noise)
    val speech = buffer.copyOfRange(start * frameSize, end * frameSize)
    if (speech.count { abs(it) > 0.99f } >= speech.size / 20) throw TrainingError(R.string.edge_loud)
    if (kind == Profile.Speaker && speech.energy() <= 0.002f) throw TrainingError(R.string.edge_silent)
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
