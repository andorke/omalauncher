package dev.omalauncher.voice

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelFilesTest {
    @Test fun aFullResponseDiscardsThePrefixEvenWhenRangeWasRequested() {
        assertEquals(0L, modelDownloadOffset(4096, 200))
        assertEquals(4096L, modelDownloadOffset(4096, 206))
        assertEquals(0L, modelDownloadOffset(0, 206))
    }

    @Test(expected = IOException::class)
    fun anErrorResponseCannotReplaceThePartialFile() {
        modelDownloadOffset(4096, 403)
    }
}
