package dev.omalauncher.ui.home

import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeckImageTest {
    @Test
    fun frameUsesKnownBoundsAndClampsTallAndWideImages() {
        assertEquals(184, deckImageFrameHeight(280, deckImageFrameAspect(null), 120, 300))
        assertEquals(deckImageFrameAspect(null), deckImageFrameAspect(IntSize(0, 1000)), 0f)
        assertEquals(210, deckImageFrameHeight(280, deckImageFrameAspect(IntSize(400, 300)), 120, 300))
        assertEquals(300, deckImageFrameHeight(280, deckImageFrameAspect(IntSize(600, 1600)), 120, 300))
        assertEquals(120, deckImageFrameHeight(280, deckImageFrameAspect(IntSize(1600, 300)), 120, 300))
    }

    @Test
    fun thumbnailCacheEvictsByBytesAndRetainsRecentlyUsedImages() = runBlocking {
        val cache = DeckThumbnailCache<Int>(10, Dispatchers.Default) { it }
        cache.load("a") { 4 }
        cache.load("b") { 4 }
        assertEquals(4, cache.peek("a"))
        cache.load("c") { 6 }
        assertEquals(4, cache.peek("a"))
        assertNull(cache.peek("b"))
        assertEquals(6, cache.peek("c"))
    }

    @Test
    fun duplicateWaiterStillGetsThumbnailWhenFirstWaiterLeaves() = runBlocking {
        withTimeout(5_000) {
            val cache = DeckThumbnailCache<Int>(10, Dispatchers.Default) { it }
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val first = async {
                cache.load("same") {
                    started.complete(Unit)
                    finish.await()
                    4
                }
            }
            try {
                started.await()
                val second = async(start = CoroutineStart.UNDISPATCHED) {
                    cache.load("same") { 5 }
                }
                first.cancelAndJoin()
                finish.complete(Unit)
                assertEquals(4, second.await())
                assertEquals(4, cache.peek("same"))
            } finally {
                finish.complete(Unit)
            }
        }
    }

    @Test
    fun failedThumbnailCanBeRetried() = runBlocking {
        val cache = DeckThumbnailCache<Int>(10, Dispatchers.Default) { it }
        assertNull(cache.load("retry") { null })
        assertEquals(4, cache.load("retry") { 4 })
    }
}
