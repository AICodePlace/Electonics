package com.aicodeplace.files.data

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.webkit.MimeTypeMap
import com.aicodeplace.files.core.LocalVfs
import com.aicodeplace.files.core.NfsVfs
import com.aicodeplace.files.core.Paths
import com.aicodeplace.files.core.SmbVfs
import com.aicodeplace.files.core.Vfs
import java.io.File
import java.net.Inet4Address

/** A place you can browse: a phone storage volume or a saved server. [id] is stable. */
sealed interface Place {
    val id: String
    val title: String

    data class Storage(override val id: String, override val title: String, val path: String, val removable: Boolean) : Place
    data class Server(val config: ServerConfig) : Place {
        override val id get() = "srv:" + config.id
        override val title get() = config.title
    }
}

data class SpaceInfo(val total: Long, val free: Long)

object Storage {
    /** Internal storage plus any SD card / USB drive. */
    fun volumes(context: Context): List<Place.Storage> {
        val out = ArrayList<Place.Storage>()
        val primary = Environment.getExternalStorageDirectory().absolutePath
        out += Place.Storage("vol:primary", "Internal storage", primary, removable = false)
        val sm = context.getSystemService(StorageManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            sm.storageVolumes.filter { !it.isPrimary }.forEach { v ->
                val dir = v.directory ?: return@forEach
                out += Place.Storage("vol:" + (v.uuid ?: dir.name), v.getDescription(context), dir.absolutePath, removable = true)
            }
        } else {
            // App-specific dirs exist on every mounted volume: strip "/Android/data/<pkg>/files".
            context.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
                val root = d.absolutePath.substringBefore("/Android/data/")
                out += Place.Storage("vol:" + File(root).name, "SD card", root, removable = true)
            }
        }
        return out
    }

    fun space(path: String): SpaceInfo? = try {
        val s = StatFs(path)
        SpaceInfo(s.totalBytes, s.availableBytes)
    } catch (_: Exception) {
        null
    }

    fun openVfs(place: Place): Vfs = when (place) {
        is Place.Storage -> LocalVfs(place.path, place.title)
        is Place.Server -> when (place.config.protocol) {
            Protocol.SMB -> SmbVfs(place.config.host, place.config.user, place.config.password, place.config.domain, place.config.allowSmb1, place.config.url)
            Protocol.NFS -> NfsVfs(place.config.host, label = place.config.url)
        }
    }

    /** The phone's IPv4 address and prefix on the current Wi-Fi / Ethernet network. */
    fun currentNetwork(context: Context): Pair<String, Int>? {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        val la = lp.linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress } ?: return null
        return la.address.hostAddress!! to la.prefixLength
    }
}

enum class FileKind { Folder, Image, Gif, Video, Audio, Document, Archive, Apk, Other }

object FileTypes {
    private val images = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "avif")
    private val videos = setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "ts", "wmv", "flv", "mpg", "mpeg")
    private val audio = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma")
    private val docs = setOf("pdf", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "csv", "md", "json", "xml", "html")
    private val archives = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")

    fun kind(name: String, isDir: Boolean): FileKind {
        if (isDir) return FileKind.Folder
        return when (val e = Paths.extension(name)) {
            "gif" -> FileKind.Gif
            in images -> FileKind.Image
            in videos -> FileKind.Video
            in audio -> FileKind.Audio
            in docs -> FileKind.Document
            in archives -> FileKind.Archive
            "apk" -> FileKind.Apk
            else -> if (e.isEmpty()) FileKind.Other else FileKind.Other
        }
    }

    /** Shown in the built-in viewer (swipe gallery). */
    fun isMedia(kind: FileKind) = kind == FileKind.Image || kind == FileKind.Gif || kind == FileKind.Video

    fun mime(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(Paths.extension(name)) ?: "application/octet-stream"
}
