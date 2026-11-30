package com.aicodeplace.files.core

import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Totals for a folder (or a selection), used by "Details". */
data class SizeInfo(val files: Int, val folders: Int, val bytes: Long)

/** Walks a folder tree and adds up files and bytes, reporting as it goes. */
fun folderSize(vfs: Vfs, entries: List<VfsEntry>, onProgress: (SizeInfo) -> Unit = {}, isCancelled: () -> Boolean = { false }): SizeInfo {
    var files = 0; var folders = 0; var bytes = 0L
    var last = 0L
    fun walk(e: VfsEntry) {
        if (isCancelled()) throw TransferCancelled()
        if (e.isDir) {
            folders++
            for (c in vfs.list(e.path)) walk(c)
        } else {
            files++; bytes += e.size
        }
        val now = System.nanoTime()
        if (now - last > 150_000_000) { last = now; onProgress(SizeInfo(files, folders, bytes)) }
    }
    entries.forEach(::walk)
    return SizeInfo(files, folders, bytes).also(onProgress)
}

/**
 * Finds files and folders whose name contains [query] (case-insensitive) under [dir], depth-first,
 * reporting each match as soon as it is found. Hidden folders (".name") are skipped unless asked.
 */
fun search(
    vfs: Vfs,
    dir: String,
    query: String,
    includeHidden: Boolean = false,
    onMatch: (VfsEntry) -> Unit,
    onFolder: (String) -> Unit = {},
    isCancelled: () -> Boolean = { false },
) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return
    val stack = ArrayDeque<String>().apply { add(dir) }
    while (stack.isNotEmpty()) {
        if (isCancelled()) return
        val d = stack.removeLast()
        onFolder(d)
        val children = try { vfs.list(d) } catch (_: Exception) { continue } // unreadable folder: skip it
        for (c in children.sortedBy { it.name.lowercase() }) {
            if (!includeHidden && c.name.startsWith(".")) continue
            if (c.name.lowercase().contains(q)) onMatch(c)
            if (c.isDir) stack.add(c.path)
        }
    }
}

/** Counts bytes read through it (ZIP extraction progress is measured on the compressed file). */
private class CountingStream(input: InputStream, private val onRead: (Int) -> Unit) : FilterInputStream(input) {
    override fun read(): Int = super.read().also { if (it >= 0) onRead(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) onRead(it) }
}

object Zip {
    /**
     * Packs [entries] (files and whole folders) into a new ZIP file at [zipPath] on [dest].
     * Works across file systems, e.g. phone files into a ZIP on a network share.
     */
    fun compress(
        src: Vfs, entries: List<VfsEntry>, dest: Vfs, zipPath: String,
        onProgress: (TransferProgress) -> Unit, isCancelled: () -> Boolean,
    ) {
        val total = folderSize(src, entries, isCancelled = isCancelled)
        var doneFiles = 0; var doneBytes = 0L; var last = 0L
        val buf = ByteArray(256 * 1024)
        var ok = false
        try {
            ZipOutputStream(dest.openWrite(zipPath).buffered(256 * 1024)).use { zip ->
                fun add(e: VfsEntry, prefix: String) {
                    if (isCancelled()) throw TransferCancelled()
                    val name = prefix + e.name
                    if (e.isDir) {
                        zip.putNextEntry(ZipEntry("$name/").apply { if (e.modified > 0) time = e.modified }); zip.closeEntry()
                        for (c in src.list(e.path)) add(c, "$name/")
                        return
                    }
                    zip.putNextEntry(ZipEntry(name).apply { if (e.modified > 0) time = e.modified })
                    src.openRead(e.path).use { input ->
                        while (true) {
                            if (isCancelled()) throw TransferCancelled()
                            val n = input.read(buf)
                            if (n < 0) break
                            zip.write(buf, 0, n)
                            doneBytes += n
                            val now = System.nanoTime()
                            if (now - last > 100_000_000) { last = now; onProgress(TransferProgress(doneFiles, total.files, doneBytes, total.bytes, e.name)) }
                        }
                    }
                    zip.closeEntry()
                    doneFiles++
                }
                entries.forEach { add(it, "") }
            }
            ok = true
        } finally {
            if (!ok) try { dest.delete(zipPath) } catch (_: Exception) {}
        }
        onProgress(TransferProgress(doneFiles, total.files, doneBytes, total.bytes, ""))
    }

    /**
     * Extracts a ZIP into [destDir] (created if missing). Entry names that would escape the target
     * folder ("../", absolute paths) are refused ("zip slip" protection). Existing files are not
     * overwritten: a clashing name gets " (1)".
     */
    fun extract(
        src: Vfs, zip: VfsEntry, dest: Vfs, destDir: String,
        onProgress: (TransferProgress) -> Unit, isCancelled: () -> Boolean,
    ) {
        if (dest.stat(destDir) == null) dest.mkdir(destDir)
        var read = 0L; var files = 0; var last = 0L
        val made = HashSet<String>().apply { add(destDir) }
        val buf = ByteArray(256 * 1024)
        fun ensureDir(path: String) {
            if (path in made) return
            ensureDir(Paths.parent(path))
            if (dest.stat(path) == null) dest.mkdir(path)
            made += path
        }
        ZipInputStream(CountingStream(src.openRead(zip.path).buffered(256 * 1024)) { read += it }).use { zin ->
            while (true) {
                if (isCancelled()) throw TransferCancelled()
                val entry = zin.nextEntry ?: break
                val parts = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
                if (parts.isEmpty()) continue
                if (parts.any { it == ".." } || entry.name.startsWith("/")) throw VfsException("Unsafe path in ZIP: ${entry.name}")
                val target = parts.fold(destDir) { acc, p -> Paths.join(acc, p) }
                if (entry.isDirectory) { ensureDir(target); continue }
                ensureDir(Paths.parent(target))
                val dir = Paths.parent(target)
                val existing = dest.list(dir).map { it.name }.toSet()
                val finalPath = Paths.join(dir, uniqueName(Paths.name(target)) { it in existing })
                var ok = false
                try {
                    dest.openWrite(finalPath).use { out ->
                        while (true) {
                            if (isCancelled()) throw TransferCancelled()
                            val n = zin.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            val now = System.nanoTime()
                            if (now - last > 100_000_000) { last = now; onProgress(TransferProgress(files, 0, read, zip.size, entry.name)) }
                        }
                    }
                    ok = true
                } finally {
                    if (!ok) try { dest.delete(finalPath) } catch (_: Exception) {}
                }
                files++
            }
        }
        onProgress(TransferProgress(files, files, zip.size, zip.size, ""))
    }

    fun isZip(name: String) = Paths.extension(name) == "zip"
}
