package com.aicodeplace.files.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import com.aicodeplace.files.core.LocalVfs
import com.aicodeplace.files.core.Vfs
import com.aicodeplace.files.core.VfsEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Thumbnails for photos and videos, wherever they live:
 *  - Phone storage: Android's own thumbnail helpers (fast, EXIF-aware).
 *  - Network shares: photos are fetched once (up to 30 MB) and scaled; for videos only the bytes the
 *    decoder asks for are read over the network to grab one frame.
 *  - Every network thumbnail is also saved as a small JPEG on disk, so a folder you have opened before
 *    shows its thumbnails instantly, even after restarting the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object Thumbs {
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 5).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount / 1024
    }
    private val localPool: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val networkPool: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(3)
    private const val PX = 320

    private fun key(vfs: Vfs, e: VfsEntry) = vfs.label + "|" + e.path + "|" + e.modified + "|" + e.size

    fun cached(vfs: Vfs, e: VfsEntry): Bitmap? = memory.get(key(vfs, e))

    suspend fun load(context: Context, vfs: Vfs, e: VfsEntry, kind: FileKind): Bitmap? {
        val k = key(vfs, e)
        memory.get(k)?.let { return it }
        val local = vfs is LocalVfs
        return withContext(if (local) localPool else networkPool) {
            ensureActive() // scrolled away while waiting
            memory.get(k) ?: try {
                (if (local) localThumb(File(e.path), kind) else networkThumb(context, vfs, e, kind, k))
                    ?.also { memory.put(k, it) }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun localThumb(f: File, kind: FileKind): Bitmap? = when {
        kind == FileKind.Video ->
            if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(f, Size(PX, PX), null)
            else @Suppress("DEPRECATION") ThumbnailUtils.createVideoThumbnail(f.path, android.provider.MediaStore.Images.Thumbnails.MINI_KIND)
        Build.VERSION.SDK_INT >= 29 -> ThumbnailUtils.createImageThumbnail(f, Size(PX, PX), null)
        else -> decodeSampled(f)
    }

    private fun networkThumb(context: Context, vfs: Vfs, e: VfsEntry, kind: FileKind, k: String): Bitmap? {
        val disk = File(context.cacheDir, "thumbs/" + sha1(k) + ".jpg")
        if (disk.exists()) BitmapFactory.decodeFile(disk.path)?.let { return it }
        val bmp = when (kind) {
            FileKind.Video -> videoFrame(vfs, e)
            else -> {
                if (e.size > 30L * 1024 * 1024) return null
                val tmp = File.createTempFile("t", null, context.cacheDir)
                try {
                    vfs.openRead(e.path).use { input -> FileOutputStream(tmp).use { input.copyTo(it, 128 * 1024) } }
                    decodeSampled(tmp)
                } finally {
                    tmp.delete()
                }
            }
        } ?: return null
        disk.parentFile?.mkdirs()
        try { FileOutputStream(disk).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) } } catch (_: Exception) {}
        return bmp
    }

    private fun decodeSampled(f: File): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= PX) s *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        return ThumbnailUtils.extractThumbnail(bmp, PX, PX)
    }

    private fun videoFrame(vfs: Vfs, e: VfsEntry): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(VfsMediaDataSource(vfs, e))
            val frame = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, PX, PX)
            else r.getFrameAtTime(1_000_000)
            frame?.let { ThumbnailUtils.extractThumbnail(it, PX, PX) }
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Random-access reads from a network file for MediaMetadataRetriever (reopens the stream on seeks). */
class VfsMediaDataSource(private val vfs: Vfs, private val e: VfsEntry) : MediaDataSource() {
    private var stream: InputStream? = null
    private var pos = -1L

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= e.size) return -1
        if (stream == null || pos != position) {
            stream?.close()
            stream = vfs.openRead(e.path, position)
            pos = position
        }
        val n = stream!!.read(buffer, offset, size)
        if (n > 0) pos += n
        return n
    }

    override fun getSize(): Long = e.size
    override fun close() { stream?.close(); stream = null }
}
