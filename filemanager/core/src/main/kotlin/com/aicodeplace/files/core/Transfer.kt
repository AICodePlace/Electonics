package com.aicodeplace.files.core

/** Live progress of a copy / move / delete. */
data class TransferProgress(
    val doneFiles: Int,
    val totalFiles: Int,
    val doneBytes: Long,
    val totalBytes: Long,
    val currentName: String,
)

class TransferCancelled : RuntimeException("Cancelled")

/**
 * Copies or moves entries into a destination folder, across any two file systems
 * (phone ↔ SMB ↔ NFS). Rules:
 *  - A move inside the same file system is a rename (instant).
 *  - Otherwise files are streamed with a 256 KB buffer, then the source is deleted for a move.
 *  - A name that already exists at the destination gets " (1)", " (2)", … — nothing is overwritten.
 *  - Moving or copying a folder into itself is refused.
 */
class Transfer(
    private val src: Vfs,
    private val entries: List<VfsEntry>,
    private val dest: Vfs,
    private val destDir: String,
    private val move: Boolean,
    private val onProgress: (TransferProgress) -> Unit,
    private val isCancelled: () -> Boolean,
) {
    private var doneFiles = 0
    private var totalFiles = 0
    private var doneBytes = 0L
    private var totalBytes = 0L
    private var lastReport = 0L
    private val buffer = ByteArray(256 * 1024)

    fun run() {
        for (e in entries) {
            if (src === dest && e.isDir && (destDir == e.path || destDir.startsWith(e.path.trimEnd('/') + "/"))) {
                throw VfsException("Cannot ${if (move) "move" else "copy"} ${e.name} into itself")
            }
        }
        val sameFs = src === dest
        // Count the work first so the progress bar is accurate (renames need no counting).
        if (!(move && sameFs)) for (e in entries) count(e) else totalFiles = entries.size
        report(entries.firstOrNull()?.name ?: "", force = true)

        val existing = dest.list(destDir).map { it.name }.toMutableSet()
        for (e in entries) {
            cancelCheck()
            val sameFolder = Paths.parent(e.path) == destDir.trimEnd('/').ifEmpty { "/" }
            if (move && sameFs && sameFolder) { doneFiles++; continue } // already there
            val name = uniqueName(e.name) { it in existing }
            existing += name
            val target = Paths.join(destDir, name)
            if (move && sameFs) {
                src.rename(e.path, target)
                doneFiles++
                report(e.name, force = true)
            } else {
                copy(e, target)
                if (move) src.deleteRecursively(e.path, e.isDir, isCancelled)
            }
        }
        report("", force = true)
    }

    private fun count(e: VfsEntry) {
        cancelCheck()
        if (e.isDir) src.list(e.path).forEach(::count) else { totalFiles++; totalBytes += e.size }
    }

    private fun copy(e: VfsEntry, target: String) {
        cancelCheck()
        if (e.isDir) {
            dest.mkdir(target)
            for (child in src.list(e.path)) copy(child, Paths.join(target, child.name))
            return
        }
        report(e.name, force = true)
        var ok = false
        try {
            src.openRead(e.path).use { input ->
                dest.openWrite(target).use { output ->
                    while (true) {
                        cancelCheck()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        doneBytes += n
                        report(e.name)
                    }
                }
            }
            ok = true
        } finally {
            // Never leave a half-written file behind.
            if (!ok) try { dest.delete(target) } catch (_: Exception) {}
        }
        doneFiles++
        report(e.name, force = true)
    }

    private fun cancelCheck() { if (isCancelled()) throw TransferCancelled() }

    private fun report(name: String, force: Boolean = false) {
        val now = System.nanoTime()
        if (!force && now - lastReport < 100_000_000) return // at most 10 updates a second
        lastReport = now
        onProgress(TransferProgress(doneFiles, totalFiles, doneBytes, totalBytes, name))
    }
}

/** Deletes entries (folders recursively) with progress. */
fun deleteAll(vfs: Vfs, entries: List<VfsEntry>, onProgress: (TransferProgress) -> Unit, isCancelled: () -> Boolean) {
    var done = 0
    for (e in entries) {
        if (isCancelled()) throw TransferCancelled()
        onProgress(TransferProgress(done, entries.size, 0, 0, e.name))
        vfs.deleteRecursively(e.path, e.isDir, isCancelled)
        done++
    }
    onProgress(TransferProgress(done, entries.size, 0, 0, ""))
}
