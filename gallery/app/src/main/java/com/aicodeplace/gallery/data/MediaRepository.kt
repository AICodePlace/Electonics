package com.aicodeplace.gallery.data

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

@Immutable
data class MediaItem(
    val id: Long,
    val isVideo: Boolean,
    val dateMs: Long,
    val durationMs: Long,
    val bucketId: Long,
    val bucketName: String,
    val name: String,
    val mime: String,
    val width: Int,
    val height: Int,
    val size: Long,
    val orientation: Int,
    /** Full file path, for display and for renaming on Android 9 and older. */
    val path: String,
) {
    val kind: MediaKind
        get() = when {
            isVideo -> MediaKind.Video
            mime.equals("image/gif", ignoreCase = true) || name.endsWith(".gif", ignoreCase = true) -> MediaKind.Gif
            else -> MediaKind.Photo
        }

    val uri: Uri
        get() = ContentUris.withAppendedId(
            if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            id,
        )
}

enum class MediaKind(val label: String) { Photo("IMG"), Gif("GIF"), Video("VID") }

@Immutable
data class Album(val id: Long, val name: String, val count: Int, val cover: MediaItem)

/** A snapshot of the device's media, newest first. [complete] is false while the first rows stream in. */
@Immutable
data class MediaSnapshot(val items: List<MediaItem>, val albums: List<Album>, val complete: Boolean)

class MediaRepository(private val resolver: ContentResolver) {

    /**
     * Reads every image and video with one MediaStore query. The first [FIRST_BATCH] rows are emitted
     * immediately so the grid appears instantly, then the full sorted list follows.
     */
    fun load(): Flow<MediaSnapshot> = flow {
        val out = ArrayList<MediaItem>(4096)
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            COL_DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            COL_DURATION,
            COL_BUCKET_ID,
            COL_BUCKET_NAME,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.WIDTH,
            MediaStore.Files.FileColumns.HEIGHT,
            MediaStore.Files.FileColumns.SIZE,
            COL_ORIENTATION,
            COL_DATA,
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (" +
            "${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE},${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"

        resolver.query(
            MediaStore.Files.getContentUri("external"), projection, selection, null,
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(projection[0])
            val iType = c.getColumnIndexOrThrow(projection[1])
            val iTaken = c.getColumnIndexOrThrow(projection[2])
            val iMod = c.getColumnIndexOrThrow(projection[3])
            val iDur = c.getColumnIndexOrThrow(projection[4])
            val iBucket = c.getColumnIndexOrThrow(projection[5])
            val iBucketName = c.getColumnIndexOrThrow(projection[6])
            val iName = c.getColumnIndexOrThrow(projection[7])
            val iMime = c.getColumnIndexOrThrow(projection[8])
            val iW = c.getColumnIndexOrThrow(projection[9])
            val iH = c.getColumnIndexOrThrow(projection[10])
            val iSize = c.getColumnIndexOrThrow(projection[11])
            val iOrient = c.getColumnIndexOrThrow(projection[12])
            val iData = c.getColumnIndexOrThrow(projection[13])
            // Reuse one String instance per folder name instead of one per row.
            val names = HashMap<Long, String>()
            var emittedFirst = false

            while (c.moveToNext()) {
                val bucket = c.getLong(iBucket)
                val taken = if (c.isNull(iTaken)) 0L else c.getLong(iTaken)
                out += MediaItem(
                    id = c.getLong(iId),
                    isVideo = c.getInt(iType) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                    dateMs = if (taken > 0) taken else c.getLong(iMod) * 1000L,
                    durationMs = if (c.isNull(iDur)) 0L else c.getLong(iDur),
                    bucketId = bucket,
                    bucketName = names.getOrPut(bucket) { c.getString(iBucketName) ?: "Unknown" },
                    name = c.getString(iName) ?: "",
                    mime = c.getString(iMime) ?: "",
                    width = c.getInt(iW),
                    height = c.getInt(iH),
                    size = c.getLong(iSize),
                    orientation = if (c.isNull(iOrient)) 0 else c.getInt(iOrient),
                    path = c.getString(iData) ?: "",
                )
                if (!emittedFirst && out.size == FIRST_BATCH) {
                    emittedFirst = true
                    emit(MediaSnapshot(ArrayList(out), emptyList(), complete = false))
                }
            }
        }
        // date_modified order is close to date-taken order, so this sort is cheap (TimSort on nearly-sorted data).
        out.sortWith(compareByDescending<MediaItem> { it.dateMs }.thenByDescending { it.id })
        emit(MediaSnapshot(out, albumsOf(out), complete = true))
    }.flowOn(Dispatchers.IO)

    private fun albumsOf(items: List<MediaItem>): List<Album> {
        data class Acc(val name: String, var count: Int, val cover: MediaItem)
        val map = LinkedHashMap<Long, Acc>()
        for (m in items) { // items are newest first, so the first one seen is the cover
            val a = map[m.bucketId]
            if (a == null) map[m.bucketId] = Acc(m.bucketName, 1, m) else a.count++
        }
        return map.map { (id, a) -> Album(id, a.name, a.count, a.cover) }
    }

    companion object {
        private const val FIRST_BATCH = 300
        // Raw column names exist on every API level for images/videos (constants were added in API 29).
        private const val COL_DATE_TAKEN = "datetaken"
        private const val COL_DURATION = "duration"
        private const val COL_BUCKET_ID = "bucket_id"
        private const val COL_BUCKET_NAME = "bucket_display_name"
        private const val COL_ORIENTATION = "orientation"
        private const val COL_DATA = "_data"
    }
}
