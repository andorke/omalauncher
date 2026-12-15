package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackEnvelopeTest {
    @Test fun followsThePlayheadAcrossPartialWritesWithoutKeepingAudioOrReplayingOldBlocks() {
        val levels = PlaybackEnvelope(16000)
        val pcm = FloatArray(960) { if (it in 320..639) .1f else 0f }
        levels.append(pcm, 0, 340)
        levels.append(pcm, 340, 620)
        assertEquals(0f, levels.at(285), .001f)
        assertEquals(.7f, levels.at(455), .001f)
        assertEquals(0f, levels.at(640), .001f)
        assertEquals(0f, levels.at(970), .001f)
        repeat(64) { levels.append(pcm, 0, pcm.size) }
        assertEquals(0f, levels.at(455), .001f)
        levels.clear()
        assertEquals(0f, levels.at(455), .001f)
        levels.append(FloatArray(320) { Float.NaN }, 0, 320)
        assertEquals(0f, levels.at(0), .001f)
    }
}
