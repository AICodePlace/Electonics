package com.aicodeplace.gallery.data

import android.content.ContentResolver
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/** A set of files with identical content. [items] are oldest first: the first is the one to keep. */
@Immutable
data class DuplicateGroup(val items: List<MediaItem>) {
    val wastedBytes: Long get() = items.first().size * (items.size - 1)
}

/**
 * Fast duplicate detection:
 *  1. Group by exact byte size (free, from MediaStore). Files with a unique size cannot be duplicates,
 *     which rules out almost everything without reading a byte.
 *  2. Hash only the remaining candidates, 4 in parallel: the full file up to 16 MB, or for bigger
 *     files (videos) the size plus three 1 MB samples from the start, middle and end.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object DuplicateFinder {
    private const val FULL_HASH_LIMIT = 16L * 1024 * 1024
    private const val SAMPLE = 1024 * 1024
    private val pool = Dispatchers.IO.limitedParallelism(4)

    suspend fun find(
        resolver: ContentResolver,
        items: List<MediaItem>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): List<DuplicateGroup> = coroutineScope {
        val candidates = items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }.flatten()
        val total = candidates.size
        val done = AtomicInteger(0)
        onProgress(0, total)

        val hashed = candidates.map { item ->
            async(pool) {
                ensureActive()
                val h = hash(resolver, item)
                onProgress(done.incrementAndGet(), total)
                h?.let { item to it }
            }
        }.awaitAll().filterNotNull()

        withContext(Dispatchers.Default) {
            hashed.groupBy({ it.second }, { it.first }).values
                .filter { it.size > 1 }
                .map { g -> DuplicateGroup(g.sortedWith(compareBy<MediaItem> { it.dateMs }.thenBy { it.id })) }
                .sortedByDescending { it.wastedBytes }
        }
    }

    private fun hash(resolver: ContentResolver, item: MediaItem): String? = try {
        resolver.openFileDescriptor(item.uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { input ->
                val md = MessageDigest.getInstance("SHA-1")
                val buf = ByteArray(64 * 1024)
                if (item.size <= FULL_HASH_LIMIT) {
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        md.update(buf, 0, n)
                    }
                } else {
                    val ch = input.channel
                    md.update(item.size.toString().toByteArray())
                    for (start in longArrayOf(0, item.size / 2 - SAMPLE / 2, item.size - SAMPLE)) {
                        ch.position(start)
                        var left = SAMPLE
                        while (left > 0) {
                            val n = input.read(buf, 0, minOf(buf.size, left))
                            if (n < 0) break
                            md.update(buf, 0, n)
                            left -= n
                        }
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            }
        }
    } catch (_: Exception) {
        null
    }
}
