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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer

/** What has been downloaded for each user, so a second run only fetches new posts. */
class UserIndex(context: Context, val user: String) {
    private val file = File(context.filesDir, "users/${user.lowercase()}.json")
    val done: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet() // read while workers add
    var files = 0
    var lastRun = 0L

    init {
        if (file.exists()) runCatching {
            val o = JSONObject(file.readText())
            o.optJSONArray("done")?.let { a -> for (i in 0 until a.length()) done += a.getString(i) }
            files = o.optInt("files", done.size)
            lastRun = o.optLong("lastRun")
        }
    }

    @Synchronized fun add(key: String) { if (done.add(key)) files++ }

    @Synchronized fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(JSONObject().put("user", user).put("files", files).put("lastRun", lastRun)
            .put("done", JSONArray(done.toList())).toString())
        tmp.renameTo(file)
    }

    companion object {
        data class Summary(val user: String, val files: Int, val lastRun: Long)

        fun all(context: Context): List<Summary> =
            File(context.filesDir, "users").listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
                runCatching {
                    val o = JSONObject(f.readText())
                    Summary(o.getString("user"), o.optInt("files"), o.optLong("lastRun"))
                }.getOrNull()
            }.sortedByDescending { it.lastRun }

        fun forget(context: Context, user: String) { File(context.filesDir, "users/${user.lowercase()}.json").delete() }
    }
}

/** Puts finished files in Download/PostGrab/<user>/, where the gallery and file apps see them. */
object Saver {
    fun folder(user: String) = "${Environment.DIRECTORY_DOWNLOADS}/PostGrab/$user"

    fun save(context: Context, user: String, name: String, src: File) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder(user))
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
