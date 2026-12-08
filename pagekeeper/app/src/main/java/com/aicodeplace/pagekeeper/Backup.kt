package com.aicodeplace.pagekeeper

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Whole-library backup as a single .zip of the pages/ tree — the same layout the desktop
 * app and (later) the sync service use, so a backup moves between devices unchanged.
 * Each entry is  pages/<id>/<file>  (meta.json, content.html, images, search.txt, original.html).
 */
object Backup {

    /** Write every saved page into [uri] as a zip. Returns the number of pages written. */
    fun export(ctx: Context, uri: Uri): Int {
        val root = Store.root(ctx)
        var count = 0
        ctx.contentResolver.openOutputStream(uri)?.use { os ->
            ZipOutputStream(BufferedOutputStream(os)).use { zos ->
                root.listFiles { f -> f.isDirectory }?.sortedBy { it.name }?.forEach { dir ->
                    count++
                    dir.walkTopDown().filter { it.isFile }.forEach { f ->
                        val rel = "pages/" + root.toURI().relativize(f.toURI()).path
                        zos.putNextEntry(ZipEntry(rel))
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
        }
        return count
    }

    /** Read a backup zip from [uri] into the library. Returns the number of pages imported. */
    fun import(ctx: Context, uri: Uri): Int {
        val root = Store.root(ctx)
        val ids = HashSet<String>()
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            ZipInputStream(BufferedInputStream(ins)).use { zis ->
                var e: ZipEntry? = zis.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        var name = e.name.replace('\\', '/')
                        if (name.startsWith("pages/")) name = name.substring("pages/".length)
                        val parts = name.split("/").filter { it.isNotEmpty() && it != ".." }
                        if (parts.size >= 2) {
                            ids.add(parts[0])
                            val out = File(root, parts.joinToString(File.separator))
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zis.copyTo(it) }
                        }
                    }
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
        }
        return ids.size
    }
}
