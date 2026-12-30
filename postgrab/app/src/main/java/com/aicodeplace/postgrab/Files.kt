package com.aicodeplace.postgrab

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Environment
import android.provider.MediaStore
import com.aicodeplace.postgrab.core.LookAlike
import com.aicodeplace.postgrab.core.Source
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer

/** What has been downloaded for each user or community, so a second run only fetches new posts. */
class UserIndex(context: Context, val source: Source) {
    private val file = fileFor(context, source)
    val done: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet() // read while workers add
    /**
     * Media already saved, by address ("url:…") and by contents ("sha:…"): the same picture posted to many
     * communities, or crossposted, is saved once.
     */
    val media: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** True if [key] was new (and is now taken): two workers never save the same file. */
    fun claim(key: String) = media.add(key)
    var files = 0
    var lastRun = 0L
    /** What you chose to download for this user or community; you can change it later in the list. */
    var photos = true
    var videos = true
    /** The kinds ("photos", "videos") whose posts have all been read once: "Get new" can stop early for those. */
    val scanned = mutableSetOf<String>()

    /** Kinds chosen but never fully read: "Get new" has to read everything once to fetch them. */
    val missing get() = wanted - scanned
    val wanted get() = listOfNotNull("photos".takeIf { photos }, "videos".takeIf { videos }).toSet()

    init {
        if (file.exists()) runCatching {
            val o = JSONObject(file.readText())
            o.optJSONArray("done")?.let { a -> for (i in 0 until a.length()) done += a.getString(i) }
            o.optJSONArray("media")?.let { a -> for (i in 0 until a.length()) media += a.getString(i) }
            files = o.optInt("files", done.size)
            lastRun = o.optLong("lastRun")
            photos = o.optBoolean("photos", true)
            videos = o.optBoolean("videos", true)
            val s = o.optJSONArray("scanned")
            // Saved before this was kept: those runs downloaded everything.
            if (s == null) { if (lastRun > 0) scanned += listOf("photos", "videos") }
            else for (i in 0 until s.length()) scanned += s.getString(i)
        }
    }

    @Synchronized fun add(key: String) { if (done.add(key)) files++ }

    @Synchronized fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject().put("id", source.id).put("user", source.name).put("files", files).put("lastRun", lastRun)
            .put("photos", photos).put("videos", videos).put("scanned", JSONArray(scanned.toList()))
            .put("done", JSONArray(done.toList())).put("media", JSONArray(media.toList())).toString())
        tmp.renameTo(file)
    }

    companion object {
        /** [id] is "u/name" or "r/name". */
        data class Summary(val id: String, val files: Int, val lastRun: Long, val photos: Boolean, val videos: Boolean,
                           val missing: Set<String>)

        fun all(context: Context): List<Summary> =
            listOf("users", "subs").flatMap { dir ->
                File(context.filesDir, dir).listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
                    runCatching {
                        val o = JSONObject(f.readText())
                        val id = o.optString("id").ifEmpty { "u/" + o.getString("user") }
                        val i = UserIndex(context, Source.fromId(id))
                        Summary(id, i.files, i.lastRun, i.photos, i.videos, i.missing)
                    }.getOrNull()
                }
            }.sortedByDescending { it.lastRun }

        private fun fileFor(context: Context, source: Source) =
            File(context.filesDir, "${if (source.community) "subs" else "users"}/${source.name.lowercase()}.json")

        /** Takes [id] off the Downloaded list; its files stay. A later download starts afresh (skipping nothing). */
        fun forget(context: Context, id: String) { fileFor(context, Source.fromId(id)).delete() }

        /** Changes what to download for [id] next time. */
        fun setWanted(context: Context, id: String, photos: Boolean, videos: Boolean) {
            UserIndex(context, Source.fromId(id)).apply { this.photos = photos; this.videos = videos; save() }
        }
    }
}

/** SHA-256 of a file's contents, to spot copies whatever they are called. */
fun sha256(input: java.io.InputStream): String = input.use { inp ->
    val md = java.security.MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(256 * 1024)
    while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    md.digest().joinToString("") { "%02x".format(it) }
}

/** Fingerprints of how pictures look ([LookAlike]), from Android bitmaps. */
object Looks {
    private fun of(bitmap: android.graphics.Bitmap): Long {
        val soft = if (bitmap.config == android.graphics.Bitmap.Config.HARDWARE) bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else bitmap
        val small = android.graphics.Bitmap.createScaledBitmap(soft, 9, 8, true)
        val gray = IntArray(72) { i ->
            val p = small.getPixel(i % 9, i / 9)
            (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000
        }
        return LookAlike.fingerprint(gray)
    }

    /** From MediaStore's thumbnail: works for photos and for videos (a frame). */
    fun ofUri(context: Context, uri: android.net.Uri): Long? =
        runCatching { of(context.contentResolver.loadThumbnail(uri, android.util.Size(96, 96), null)) }.getOrNull()

    /** (fingerprint, width, height) of a downloaded picture file, or null if it is not one Android can read. */
    fun ofFile(file: File): Triple<Long, Int, Int>? = runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 64) sample *= 2
        val bm = android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        Triple(of(bm), bounds.outWidth, bounds.outHeight)
    }.getOrNull()

    /** How a kept photo is remembered in [UserIndex.media]. */
    fun key(fingerprint: Long, w: Int, h: Int) = "look:%016x:%d:%d".format(fingerprint, w, h)

    /** True if [index] already has a photo that looks like this one (strictly: copies, not similar photos). */
    fun known(index: UserIndex, look: Triple<Long, Int, Int>): Boolean {
        val me = LookAlike.Candidate(look.first, look.second, look.third)
        return index.media.any { k ->
            if (!k.startsWith("look:")) return@any false
            val p = k.split(':')
            val other = LookAlike.Candidate(java.lang.Long.parseUnsignedLong(p[1], 16), p[2].toInt(), p[3].toInt())
            LookAlike.same(me, other, maxDistance = 3)
        }
    }
}

/** Deletes a user's or community's downloaded files. */
object Deleter {
    /** What "Remove duplicates" did: files checked, exact copies deleted, look-alikes to move to the trash. */
    data class CopyReport(val checked: Int, val deleted: Int, val toTrash: List<android.net.Uri>, val groups: Int)

    /**
     * Finds copies among [folder]'s photos, and among its videos, by how they look ([LookAlike]): reposts are
     * re-compressed, so their bytes differ. From each group it keeps the best one (most pixels, then biggest
     * file, then the oldest post) and remembers its look in [index], so later downloads skip copies of it.
     * Exact copies (same size and pixels) it deletes; look-alikes it returns for Android's trash, where they can
     * be restored, in case two different photos looked alike.
     */
    fun removeCopies(context: Context, folder: String, index: UserIndex, onProgress: (Int, Int) -> Unit): CopyReport {
        data class Entry(val uri: android.net.Uri, val name: String, val video: Boolean, val w: Int, val h: Int,
                         val size: Long, val duration: Long)
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val entries = mutableListOf<Entry>()
        context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DURATION),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'", arrayOf(likePrefix(folder) + "%"), null)?.use { c ->
            while (c.moveToNext()) {
                val type = c.getInt(2)
                if (type != MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE && type != MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) continue
                entries += Entry(android.content.ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1),
                    type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, c.getInt(3), c.getInt(4), c.getLong(5), c.getLong(6))
            }
        }
        val looks = HashMap<android.net.Uri, Long>()
        entries.forEachIndexed { i, e ->
            Looks.ofUri(context, e.uri)?.let { looks[e.uri] = it }
            if (i % 20 == 0) onProgress(i, entries.size)
        }
        var deleted = 0
        var groups = 0
        val trash = mutableListOf<android.net.Uri>()
        for (video in listOf(false, true)) {
            val list = entries.filter { it.video == video && it.uri in looks }
            val found = LookAlike.groups(list.map { LookAlike.Candidate(looks.getValue(it.uri), it.w, it.h, it.duration) })
            for (g in found) {
                groups++
                val files = g.map { list[it] }
                val keep = files.sortedWith(compareByDescending<Entry> { it.w.toLong() * it.h }.thenByDescending { it.size }
                    .thenBy { it.name }).first()
                if (!video) index.media += Looks.key(looks.getValue(keep.uri), keep.w, keep.h)
                for (f in files) {
                    if (f == keep) continue
                    val exact = f.size == keep.size && f.w == keep.w && f.h == keep.h
                    if (exact) {
                        try { if (context.contentResolver.delete(f.uri, null, null) > 0) { deleted++; continue } } catch (e: SecurityException) { }
                    }
                    trash += f.uri
                }
            }
        }
        index.save()
        return CopyReport(entries.size, deleted, trash, groups)
    }

    private fun likePrefix(folder: String) =
        "${Environment.DIRECTORY_DOWNLOADS}/PostGrab/$folder/".replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    data class Result(val deleted: Int, val needConsent: List<android.net.Uri>)

    /** Everything in Download/PostGrab/<folder>/ and its Photos and Videos folders. */
    fun files(context: Context, folder: String): List<android.net.Uri> {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        // LIKE treats _ and % as wildcards, and usernames have _: escape them.
        val prefix = "${Environment.DIRECTORY_DOWNLOADS}/PostGrab/$folder/".replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val out = mutableListOf<android.net.Uri>()
        context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'", arrayOf("$prefix%"), null)?.use { c ->
            while (c.moveToNext()) out += android.content.ContentUris.withAppendedId(collection, c.getLong(0))
        }
        return out
    }

    /** Deletes what this install saved; files from an earlier install need Android's consent ([Result.needConsent]). */
    fun delete(context: Context, folder: String): Result {
        var n = 0
        val consent = mutableListOf<android.net.Uri>()
        for (uri in files(context, folder)) {
            try { if (context.contentResolver.delete(uri, null, null) > 0) n++ } catch (e: SecurityException) { consent += uri }
        }
        return Result(n, consent)
    }
}

/** Puts finished files in Download/PostGrab/<user>/Photos or /Videos, where the gallery and file apps see them. */
object Saver {
    /** [sub]: a user's name or r/<community>, then /Photos or /Videos. */
    fun folder(sub: String) = "${Environment.DIRECTORY_DOWNLOADS}/PostGrab/$sub"

    /** True if [sub] already has a file called [name] (e.g. saved just before the app was killed). */
    fun exists(context: Context, sub: String, name: String): Boolean =
        context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(folder(sub) + "/", name), null)?.use { it.count > 0 } ?: false

    fun save(context: Context, sub: String, name: String, src: File) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder(sub))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw java.io.IOException("cannot create $name in Downloads")
        try {
            resolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out, 256 * 1024) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun mime(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        else -> "application/octet-stream"
    }
}

/** Joins a Reddit video (no sound) and its separate sound track into one MP4, without re-encoding. */
object Muxer {
    @SuppressLint("WrongConstant")
    fun join(video: File, audio: File, out: File) {
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val sources = listOf(video to "video/", audio to "audio/").map { (file, prefix) ->
            val ex = MediaExtractor().apply { setDataSource(file.path) }
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith(prefix) }
            ex.selectTrack(track)
            ex to muxer.addTrack(ex.getTrackFormat(track))
        }
        try {
            muxer.start()
            val buf = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            for ((ex, track) in sources) {
                while (true) {
                    info.size = ex.readSampleData(buf, 0)
                    if (info.size < 0) break
                    info.offset = 0
                    info.presentationTimeUs = ex.sampleTime
                    info.flags = ex.sampleFlags
                    muxer.writeSampleData(track, buf, info)
                    ex.advance()
                }
            }
            muxer.stop()
        } finally {
            sources.forEach { it.first.release() }
            muxer.release()
        }
    }
}
