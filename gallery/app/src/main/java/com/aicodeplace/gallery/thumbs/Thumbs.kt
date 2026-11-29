package com.aicodeplace.gallery.thumbs

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import com.aicodeplace.gallery.data.MediaItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Thumbnail pipeline tuned for big folders:
 *  - Uses the system thumbnail cache (ContentResolver.loadThumbnail), so most thumbnails are a small JPEG
 *    read instead of decoding the full photo.
 *  - Keeps decoded bitmaps in a memory LRU sized from the app heap (largeHeap is on).
 *  - Visible cells load on a 6-wide pool; prefetch uses its own 2-wide pool so it never delays visible cells.
 *  - A load is skipped if its cell scrolled away before its turn came (coroutine cancellation).
 */
@OptIn(ExperimentalCoroutinesApi::class)
object Thumbs {
    private val cache = object : LruCache<Long, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 4).toInt()) {
        override fun sizeOf(key: Long, value: Bitmap) = value.allocationByteCount / 1024
    }
    private val visiblePool: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(6)
    private val prefetchPool: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val inFlight: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /**
     * Bumped when the memory cache is cleared (Rebuild thumbnails). Cells read it, so every visible
     * thumbnail reloads when it changes.
     */
    var generation by mutableIntStateOf(0)
        private set

    private val rebuildPool: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(4)

    fun clearMemory() {
        cache.evictAll()
        generation++
    }

    /**
     * Reloads the thumbnail of every item (Android creates any that are missing or stale on the way).
     * Goes oldest-first so the newest photos, at the top of the grid, end up in memory.
     */
    suspend fun rebuild(
        resolver: ContentResolver,
        items: List<MediaItem>,
        px: Int,
        onProgress: (done: Int, failed: Int) -> Unit,
    ) = coroutineScope {
        clearMemory()
        val done = AtomicInteger(0)
        val failed = AtomicInteger(0)
        for (chunk in items.asReversed().chunked(256)) {
            chunk.map { item ->
                async(rebuildPool) {
                    ensureActive()
                    val b = decodeThumb(resolver, item, px)
                    if (b == null) failed.incrementAndGet() else cache.put(item.id, b)
                    onProgress(done.incrementAndGet(), failed.get())
                }
            }.awaitAll()
        }
        generation++
    }

    /** A cached thumbnail that is at least ~70% of the wanted size, or null. */
    fun cached(id: Long, px: Int = 0): Bitmap? =
        cache.get(id)?.takeIf { px == 0 || max(it.width, it.height) * 10 >= px * 7 }

    suspend fun load(resolver: ContentResolver, item: MediaItem, px: Int): Bitmap? {
        cached(item.id, px)?.let { return it }
        return withContext(visiblePool) {
            ensureActive() // cell left the screen while queued: skip the work
            cached(item.id, px) ?: decodeThumb(resolver, item, px)?.also { cache.put(item.id, it) }
        }
    }

    /** Warm the cache for items about to scroll into view. Cancelled automatically when the user scrolls on. */
    suspend fun prefetch(resolver: ContentResolver, items: List<MediaItem>, px: Int) = coroutineScope {
        for (item in items) {
            if (cached(item.id, px) != null || !inFlight.add(item.id)) continue
            launch(prefetchPool) {
                try {
                    ensureActive()
                    if (cached(item.id, px) == null) decodeThumb(resolver, item, px)?.let { cache.put(item.id, it) }
                } finally {
                    inFlight.remove(item.id)
                }
            }
        }
    }

    private fun decodeThumb(resolver: ContentResolver, item: MediaItem, px: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            resolver.loadThumbnail(item.uri, Size(px, px), null)
        } else {
            @Suppress("DEPRECATION")
            val b = if (item.isVideo) {
                MediaStore.Video.Thumbnails.getThumbnail(resolver, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
            } else {
                MediaStore.Images.Thumbnails.getThumbnail(resolver, item.id, MediaStore.Images.Thumbnails.MINI_KIND, null)
            }
            b?.let { rotate(it, item.orientation) }
        }
    } catch (_: Exception) {
        null
    }

    /** Screen-sized decode for the full-screen viewer (never the full 50 MP image). */
    suspend fun loadFull(resolver: ContentResolver, item: MediaItem, maxPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, item.uri)) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val scale = min(1f, maxPx.toFloat() / max(w, h))
                    if (scale < 1f) decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                resolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    ?.let { rotate(it, item.orientation) }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Animated decode for GIFs (Android 9+). Returns an AnimatedImageDrawable, or null to fall back to a still. */
    suspend fun loadAnimated(resolver: ContentResolver, item: MediaItem, maxPx: Int): Drawable? {
        if (Build.VERSION.SDK_INT < 28) return null
        return withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(resolver, item.uri)) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val scale = min(1f, maxPx.toFloat() / max(w, h))
                    if (scale < 1f) decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                }.takeIf { it is AnimatedImageDrawable }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun rotate(b: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return b
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() }
    }
}
