package com.aicodeplace.files.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** The phone's own storage (or any directory tree on a normal JVM). */
class LocalVfs(override val root: String, override val label: String) : Vfs {

    private fun entry(f: File) = VfsEntry(f.name, f.absolutePath, f.isDirectory, if (f.isDirectory) 0 else f.length(), f.lastModified())

    override fun list(path: String): List<VfsEntry> {
        val files = File(path).listFiles() ?: throw VfsException("Cannot open $path (no permission?)")
        return files.map(::entry)
    }

    override fun stat(path: String): VfsEntry? = File(path).takeIf { it.exists() }?.let(::entry)

    override fun openRead(path: String, offset: Long): InputStream =
        FileInputStream(path).also { if (offset > 0) it.channel.position(offset) }

    override fun openWrite(path: String): OutputStream = FileOutputStream(path)

    override fun mkdir(path: String) {
        val f = File(path)
        if (!f.mkdir() && !f.isDirectory) throw VfsException("Cannot create folder ${f.name}")
    }

    override fun delete(path: String) {
        val f = File(path)
        if (!f.delete() && f.exists()) throw VfsException("Cannot delete ${f.name}")
    }

    override fun rename(from: String, to: String) {
        if (File(to).exists()) throw VfsException("${Paths.name(to)} already exists")
        if (!File(from).renameTo(File(to))) throw VfsException("Cannot rename ${Paths.name(from)}")
    }

    fun file(path: String) = File(path)
}
