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

/** Deletes a user's or community's downloaded files. */
object Deleter {
    /**
     * Deletes copies among [folder]'s files (same contents), keeping the oldest post's file; remembers each kept
     * file's contents in [index] so later downloads skip copies too. Returns (copies deleted, copies Android
     * wants consent to delete).
     */
    fun removeCopies(context: Context, folder: String, index: UserIndex): Pair<Int, List<android.net.Uri>> {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val files = mutableListOf<Pair<android.net.Uri, String>>()
        context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'", arrayOf(likePrefix(folder) + "%"), null)?.use { c ->
            while (c.moveToNext()) files += android.content.ContentUris.withAppendedId(collection, c.getLong(0)) to c.getString(1)
        }
        val seen = HashSet<String>()
        var deleted = 0
        val consent = mutableListOf<android.net.Uri>()
        for ((uri, _) in files.sortedBy { it.second }) { // names start with the post's date: oldest first
            val hash = runCatching { context.contentResolver.openInputStream(uri)?.let(::sha256) }.getOrNull() ?: continue
            if (seen.add(hash)) { index.media += "sha:$hash"; continue }
            try { if (context.contentResolver.delete(uri, null, null) > 0) deleted++ } catch (e: SecurityException) { consent += uri }
        }
        index.save()
        return deleted to consent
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
