package dev.omalauncher.voice

import android.content.Context
import java.io.File

internal object EdgeNative {
    val available = false
    fun command(grammar: String, phrase: String): Int = error("Edge unavailable")
    fun decoder(dir: File, result: (Long, String, Boolean) -> Unit): EdgeDecoder = error("Edge unavailable")
    fun synth(dir: File): EdgeSynth = error("Edge unavailable")
    fun filter(context: Context): EdgeFilter = error("Edge unavailable")
}
