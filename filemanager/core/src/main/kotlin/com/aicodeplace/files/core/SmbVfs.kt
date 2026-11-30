package com.aicodeplace.files.core

import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbException
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

/**
 * SMB / Windows / Samba share access (SMB 2 and 3; SMB 1 only when [allowSmb1] is set for old NAS boxes).
 * Paths: "/" lists the shares of [host], "/share/folder/file" is inside a share.
 */
class SmbVfs(
    val host: String,
    val user: String = "",
    password: String = "",
    domain: String = "",
    allowSmb1: Boolean = false,
    override val label: String = "smb://$host",
) : Vfs {
    override val root = "/"

    private val context: CIFSContext = run {
        val props = Properties().apply {
            setProperty("jcifs.smb.client.minVersion", if (allowSmb1) "SMB1" else "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.responseTimeout", "20000")
            setProperty("jcifs.smb.client.soTimeout", "35000")
            setProperty("jcifs.smb.client.connTimeout", "8000")
            setProperty("jcifs.resolveOrder", "DNS,BCAST")
            setProperty("jcifs.smb.client.dfs.disabled", "true")
            // Guest sessions cannot sign, so a signed IPC$ (needed to list shares) is impossible for them.
            if (user.isEmpty()) setProperty("jcifs.smb.client.ipcSigningEnforced", "false")
        }
        val base = BaseContext(PropertyConfiguration(props))
        when {
            user.isEmpty() -> base.withGuestCrendentials()
            else -> base.withCredentials(NtlmPasswordAuthenticator(domain, user, password))
        }
    }

    private fun url(path: String, dir: Boolean): String {
        val clean = path.trim('/')
        val enc = clean.split('/').filter { it.isNotEmpty() }.joinToString("/")
        return "smb://$host/" + enc + if (dir && enc.isNotEmpty()) "/" else ""
    }

    private fun file(path: String, dir: Boolean = false) = SmbFile(url(path, dir), context)

    private inline fun <T> smb(what: String, block: () -> T): T = try {
        block()
    } catch (e: SmbException) {
        throw VfsException("$what: ${e.message}", e)
    }

    override fun isReadOnlyLevel(path: String) = path.trim('/').isEmpty()

    override fun list(path: String): List<VfsEntry> = smb("Cannot open ${path.ifEmpty { "/" }}") {
        file(path, dir = true).use { dir ->
            val atRoot = isReadOnlyLevel(path)
            dir.listFiles().mapNotNull { f ->
                f.use {
                    val name = f.name.trimEnd('/')
                    // Hide admin/IPC shares (C$, IPC$, print$) at the share level.
                    if (atRoot && name.endsWith("$")) return@mapNotNull null
                    val isDir = f.isDirectory
                    VfsEntry(
                        name, Paths.join(if (path.isEmpty()) "/" else path, name), isDir,
                        if (isDir || atRoot) 0 else f.length(), if (atRoot) 0 else f.lastModified(),
                    )
                }
            }
        }
    }

    override fun stat(path: String): VfsEntry? = smb("Cannot read $path") {
        if (isReadOnlyLevel(path)) return VfsEntry(host, "/", true, 0, 0)
        file(path).use { f ->
            if (!f.exists()) null
            else VfsEntry(Paths.name(path), path, f.isDirectory, if (f.isDirectory) 0 else f.length(), f.lastModified())
        }
    }

    override fun openRead(path: String, offset: Long): InputStream = smb("Cannot read ${Paths.name(path)}") {
        if (offset == 0L) {
            file(path).openInputStream()
        } else {
            // Seekable read for video streaming.
            val raf = SmbRandomAccessFile(file(path), "r")
            raf.seek(offset)
            object : InputStream() {
                override fun read(): Int = raf.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
                override fun close() = raf.close()
            }
        }
    }

    override fun openWrite(path: String): OutputStream = smb("Cannot write ${Paths.name(path)}") {
        BufferedOutputStream(file(path).openOutputStream(false), 256 * 1024)
    }

    override fun mkdir(path: String) = smb("Cannot create folder ${Paths.name(path)}") { file(path, dir = true).use { it.mkdir() } }

    override fun delete(path: String) = smb("Cannot delete ${Paths.name(path)}") {
        val f = file(path)
        val dir = f.isDirectory
        f.close()
        file(path, dir).use { it.delete() }
    }

    override fun rename(from: String, to: String) = smb("Cannot rename ${Paths.name(from)}") {
        val src = file(from)
        val dir = src.isDirectory
        src.close()
        file(from, dir).use { s -> file(to, dir).use { d -> s.renameTo(d) } }
    }

    override fun close() {
        try { context.close() } catch (_: Exception) {}
    }
}
