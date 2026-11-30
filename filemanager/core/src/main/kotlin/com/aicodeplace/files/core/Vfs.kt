package com.aicodeplace.files.core

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One file or folder. [path] is always absolute inside its [Vfs], "/"-separated. */
data class VfsEntry(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
)

/**
 * A file system: local storage, an SMB server or an NFS server. All calls block, so callers run
 * them on a background thread. Paths are absolute and "/"-separated.
 */
interface Vfs : Closeable {
    /** Short label, e.g. "Internal storage" or "smb://nas". */
    val label: String

    /** Path of the top level (e.g. "/" for servers, "/storage/emulated/0" for local). */
    val root: String

    fun list(path: String): List<VfsEntry>
    fun stat(path: String): VfsEntry?
    fun openRead(path: String, offset: Long = 0): InputStream

    /** Creates or truncates the file. */
    fun openWrite(path: String): OutputStream
    fun mkdir(path: String)

    /** Deletes a file or an empty folder. */
    fun delete(path: String)
    fun rename(from: String, to: String)

    /** True where nothing can be created (the list of shares / exports on a server). */
    fun isReadOnlyLevel(path: String): Boolean = false

    override fun close() {}
}

object Paths {
    fun join(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else "$dir/$name"
    fun parent(path: String): String {
        val p = path.trimEnd('/')
        val i = p.lastIndexOf('/')
        return if (i <= 0) "/" else p.substring(0, i)
    }
    fun name(path: String): String = path.trimEnd('/').substringAfterLast('/')
    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()
}

open class VfsException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Deletes a file or a whole folder tree. */
fun Vfs.deleteRecursively(path: String, isDir: Boolean, cancelled: () -> Boolean = { false }) {
    if (isDir) {
        for (e in list(path)) {
            if (cancelled()) throw InterruptedException()
            deleteRecursively(e.path, e.isDir, cancelled)
        }
    }
    delete(path)
}

/** "photo.jpg" → "photo (1).jpg", "photo (2).jpg", … until [exists] is false. */
fun uniqueName(name: String, exists: (String) -> Boolean): String {
    if (!exists(name)) return name
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var n = 1
    while (true) {
        val candidate = "$base ($n)$ext"
        if (!exists(candidate)) return candidate
        n++
    }
}
