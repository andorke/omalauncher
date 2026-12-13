package dev.omalauncher.voice

import ai.gigaedge.Asr
import ai.gigaedge.SynthesisListener
import ai.gigaedge.Tts
import android.content.Context
import com.gigaedge.enhance.Features
import com.gigaedge.enhance.Models
import com.gigaedge.enhance.Processor
import kotlinx.coroutines.runBlocking
import java.io.File

internal object EdgeNative {
    val available = true

    private val loaded by lazy { System.loadLibrary("giga_edge") }
    private external fun match(grammar: String, phrase: String): Int

    fun command(grammar: String, phrase: String): Int {
        loaded
        return match(grammar, phrase)
    }

    fun decoder(dir: File, result: (Long, String, Boolean) -> Unit): EdgeDecoder = object : EdgeDecoder {
        private val asr = Asr(dir.path) { result(it.utteranceId, it.text, it.isFinal) }
        override fun push(samples: FloatArray) = runBlocking { asr.acceptAudio(samples) }
        override fun finish() = runBlocking { asr.finish() }
        override fun reset() = runBlocking { asr.reset() }
        override fun close() = runBlocking { asr.close() }
    }

    fun synth(dir: File): EdgeSynth = object : EdgeSynth {
        private val tts = Tts(dir.path)
        override val rate = tts.sampleRate
        override fun play(text: String, audio: (FloatArray) -> Unit) = runBlocking {
            tts.synthesize(text, object : SynthesisListener {
                override fun onAudioChunk(samples: FloatArray) = audio(samples)
                override fun onComplete() = Unit
            })
        }
        override fun cancel() = runBlocking { tts.cancel() }
        override fun close() = runBlocking { tts.close() }
    }

    fun filter(context: Context): EdgeFilter = object : EdgeFilter {
        private val processor = Processor(context, 16000).apply {
            setFeatures(Features(normalization = true, noiseSuppression = Models.available(context).first()))
        }
        override fun process(input: FloatArray, output: FloatArray) = processor.process(input, output, input.size)
        override fun close() = processor.close()
    }
}
