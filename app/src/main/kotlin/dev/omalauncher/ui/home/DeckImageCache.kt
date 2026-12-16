package dev.omalauncher.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.collection.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal class DeckThumbnailCache<T : Any>(
    maxBytes: Int,
    dispatcher: CoroutineDispatcher,
    private val byteCount: (T) -> Int,
) {
    private class Pending<T>(val result: Deferred<T?>, var waiters: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val memory = object : LruCache<String, T>(maxBytes) {
        override fun sizeOf(key: String, value: T): Int = byteCount(value)
    }
    private val pending = HashMap<String, Pending<T>>()

    fun peek(key: String): T? = memory.get(key)

    suspend fun load(key: String, decode: suspend () -> T?): T? {
        val request = synchronized(pending) {
            peek(key)?.let { return it }
            pending.getOrPut(key) {
                Pending(scope.async(start = CoroutineStart.LAZY) {
                    val hasWaiters = synchronized(pending) {
                        val waiting = pending.getValue(key).waiters > 0
                        if (!waiting) pending.remove(key)
                        waiting
                    }
                    if (!hasWaiters) return@async null
                    try {
                        decode()?.also { memory.put(key, it) }
                    } finally {
                        synchronized(pending) { pending.remove(key) }
                    }
                })
            }.also { it.waiters++ }
        }
        try {
            return request.result.await()
        } finally {
            synchronized(pending) { request.waiters-- }
        }
    }
}

internal object DeckImageCache {
    private const val MAX_DIM = 1440
    private const val MAX_BYTES = 12 * 1024 * 1024
    private const val THUMBNAIL_CACHE_BYTES = 32 * 1024 * 1024
    private const val TIMEOUT_MS = 15_000

    private class Thumbnail(bitmap: Bitmap) {
        val image = bitmap.asImageBitmap()
        val bytes = bitmap.allocationByteCount
    }

    private val memory = DeckThumbnailCache<Thumbnail>(THUMBNAIL_CACHE_BYTES, Dispatchers.IO.limitedParallelism(3)) { it.bytes }
    private val sizes = LruCache<String, IntSize>(256)

    fun dimensions(source: String): IntSize? = sizes.get(cacheKey(source))

    fun peek(source: String): ImageBitmap? = memory.peek(cacheKey(source))?.image

    fun recordFileDimensions(file: File) {
        runCatching { readBounds { BitmapFactory.decodeFile(file.path, it) } }.getOrNull()?.let { sizes.put(file.absolutePath, it) }
    }

    suspend fun load(
        context: Context,
        source: String,
        resolveLocalFile: (String) -> File?,
    ): ImageBitmap? {
        val clean = source.trim()
        if (clean.isEmpty()) return null
        val key = cacheKey(clean)
        return memory.load(key) {
            when {
                clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true) ->
                    loadNetwork(context, clean, key)
                clean.startsWith("content://", ignoreCase = true) ->
                    loadContentUri(context, clean, key)
                else -> resolveLocalFile(clean)?.let { decodeSampled(key) { opts -> BitmapFactory.decodeFile(it.path, opts) } }
            }
        }?.image
    }

    private fun cacheKey(source: String): String {
        val clean = source.trim()
        return if (clean.startsWith("file:///")) clean.removePrefix("file://") else clean
    }

    private fun loadNetwork(
        context: Context,
        urlStr: String,
        key: String,
    ): Thumbnail? {
        val cacheDir = File(context.cacheDir, "deck-images").apply { mkdirs() }
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(urlStr.toByteArray(Charsets.UTF_8))
                .take(12)
                .joinToString("") { "%02x".format(it) }
        val cached = File(cacheDir, digest)
        if (cached.isFile && cached.length() > 0L) {
            decodeSampled(key) { BitmapFactory.decodeFile(cached.path, it) }?.let { return it }
            cached.delete()
        }
        val bytes = fetchBytes(urlStr) ?: return null
        val thumb = decodeSampled(key) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) } ?: return null
        runCatching {
            val tmp = File(cached.path + ".tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(cached)
        }
        return thumb
    }

    private fun fetchBytes(
        urlStr: String,
        depth: Int = 0,
    ): ByteArray? {
        if (depth > 4) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", "GooseLauncher/1.0")
                setRequestProperty("Accept", "image/*,*/*;q=0.8")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val next = conn.getHeaderField("Location") ?: return null
                val resolved = URL(URL(urlStr), next).toString()
                conn.disconnect()
                return fetchBytes(resolved, depth + 1)
            }
            if (code !in 200..299) return null
            conn.inputStream.use(::readBoundedBytes)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun readBoundedBytes(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_BYTES) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun loadContentUri(
        context: Context,
        uriStr: String,
        key: String,
    ): Thumbnail? =
        runCatching {
            context.contentResolver.openInputStream(Uri.parse(uriStr))?.use(::readBoundedBytes)
        }.getOrNull()?.let { bytes -> decodeSampled(key) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) } }

    private fun readBounds(decode: (BitmapFactory.Options) -> Bitmap?): IntSize? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(bounds)
        return IntSize(bounds.outWidth, bounds.outHeight).takeIf { it.width > 0 && it.height > 0 }
    }

    private fun decodeSampled(key: String, decode: (BitmapFactory.Options) -> Bitmap?): Thumbnail? =
        runCatching {
            val size = readBounds(decode) ?: return null
            sizes.put(key, size)
            var sample = 1
            while (size.width / sample > MAX_DIM || size.height / sample > MAX_DIM) sample *= 2
            decode(BitmapFactory.Options().apply { inSampleSize = sample })?.let(::Thumbnail)
        }.getOrNull()
}
