package com.aicodeplace.files.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * NFS v3 (RFC 1813) access, written directly on ONC-RPC so it needs no native code or root.
 *
 * Paths: "/" lists the server's exports. Each export is the first path segment, URL-encoded
 * (an export like "/srv/media" becomes "/%2Fsrv%2Fmedia"), then normal folders below it.
 *
 * Android apps cannot use ports below 1024, so the server must allow that: Linux kernel NFS needs
 * the "insecure" export option; NFS-Ganesha and most NAS boxes allow it by default.
 */
class NfsVfs(
    val host: String,
    private val uid: Int = 0,
    private val gid: Int = 0,
    override val label: String = "nfs://$host",
) : Vfs {
    override val root = "/"

    private val mountPort by lazy { RpcClient.portOf(host, MOUNT_PROG, 3).takeIf { it > 0 } ?: throw VfsException("No NFS mount service on $host") }
    private val nfsPort by lazy { RpcClient.portOf(host, NFS_PROG, 3).takeIf { it > 0 } ?: 2049 }
    private var nfsClient: RpcClient? = null
    private val rootHandles = ConcurrentHashMap<String, ByteArray>()
    private val handleCache = object : LinkedHashMap<String, ByteArray>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 4000
    }

    @Synchronized
    private fun nfs(): RpcClient = nfsClient ?: RpcClient(host, nfsPort, NFS_PROG, 3, uid, gid).also { nfsClient = it }

    /** Runs an NFS call, reconnecting once if the TCP connection dropped. */
    private fun <T> withNfs(block: (RpcClient) -> T): T = try {
        block(nfs())
    } catch (e: java.net.SocketException) {
        synchronized(this) { nfsClient?.close(); nfsClient = null }
        block(nfs())
    }

    // ---------- MOUNT protocol ----------

    fun exports(): List<String> = RpcClient(host, mountPort, MOUNT_PROG, 3, uid, gid).use { m ->
        val x = m.call(5) // EXPORT
        val out = ArrayList<String>()
        while (x.bool()) {
            out += x.string()
            while (x.bool()) x.string() // groups
        }
        out
    }

    private fun rootHandle(export: String): ByteArray = rootHandles.getOrPut(export) {
        RpcClient(host, mountPort, MOUNT_PROG, 3, uid, gid).use { m ->
            val x = m.call(1) { string(export) } // MNT
            val st = x.int()
            if (st != 0) throw VfsException("Server refused to mount $export (${mountError(st)})")
            x.opaque()
        }
    }

    // ---------- path handling ----------

    private fun split(path: String): Pair<String, List<String>> {
        val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) throw VfsException("Choose an export first")
        return URLDecoder.decode(parts[0], "UTF-8") to parts.drop(1)
    }

    private fun handle(path: String): ByteArray {
        synchronized(handleCache) { handleCache[path]?.let { return it } }
        val (export, rest) = split(path)
        var fh = rootHandle(export)
        var cur = "/" + URLEncoder.encode(export, "UTF-8")
        for (name in rest) {
            cur = "$cur/$name"
            val cached = synchronized(handleCache) { handleCache[cur] }
            fh = cached ?: lookup(fh, name).also { h -> synchronized(handleCache) { handleCache[cur] = h } }
        }
        return fh
    }

    private fun forget(path: String) = synchronized(handleCache) {
        val keys = handleCache.keys.filter { it == path || it.startsWith("$path/") }
        keys.forEach { handleCache.remove(it) }
    }

    override fun isReadOnlyLevel(path: String) = path.trim('/').isEmpty()

    // ---------- NFS procedures ----------

    private fun lookup(dir: ByteArray, name: String): ByteArray = withNfs { c ->
        val x = c.call(3) { opaque(dir); string(name) }
        check(x.int(), name)
        x.opaque()
    }

    override fun list(path: String): List<VfsEntry> {
        if (isReadOnlyLevel(path)) {
            return exports().map { VfsEntry(it, "/" + URLEncoder.encode(it, "UTF-8"), true, 0, 0) }
        }
        val dir = handle(path)
        val out = ArrayList<VfsEntry>()
        var cookie = 0L
        var verf = ByteArray(8)
        while (true) {
            val x = withNfs { c ->
                c.call(17) { opaque(dir); long(cookie); fixed(verf); int(8192); int(65536) } // READDIRPLUS
            }
            check(x.int(), Paths.name(path))
            skipPostOpAttr(x)
            verf = x.fixed(8)
            while (x.bool()) {
                x.long() // fileid
                val name = x.string()
                cookie = x.long()
                val attr = if (x.bool()) readFattr(x) else null
                val fh = if (x.bool()) x.opaque() else null
                if (name == "." || name == "..") continue
                val p = Paths.join(path, name)
                if (fh != null) synchronized(handleCache) { handleCache[p] = fh }
                val a = attr ?: getattr(fh ?: lookup(dir, name))
                out += VfsEntry(name, p, a.isDir, if (a.isDir) 0 else a.size, a.mtime)
            }
            if (x.bool()) break // eof
        }
        return out
    }

    private class Attr(val isDir: Boolean, val size: Long, val mtime: Long)

    private fun readFattr(x: XdrIn): Attr {
        val type = x.int()
        x.skip(4 * 4) // mode, nlink, uid, gid
        val size = x.long()
        x.skip(8 + 8 + 8 + 8) // used, rdev, fsid, fileid
        x.skip(8) // atime
        val mtime = x.uint() * 1000 + x.uint() / 1_000_000
        x.skip(8) // ctime
        return Attr(type == 2, size, mtime)
    }

    private fun skipPostOpAttr(x: XdrIn) { if (x.bool()) readFattr(x) }
    private fun skipWcc(x: XdrIn) { if (x.bool()) x.skip(24); skipPostOpAttr(x) }

    private fun getattr(fh: ByteArray): Attr = withNfs { c ->
        val x = c.call(1) { opaque(fh) }
        check(x.int(), "file")
        readFattr(x)
    }

    override fun stat(path: String): VfsEntry? {
        if (isReadOnlyLevel(path)) return VfsEntry(host, "/", true, 0, 0)
        return try {
            val a = getattr(handle(path))
            VfsEntry(Paths.name(path).let { if (Paths.parent(path) == "/") URLDecoder.decode(it, "UTF-8") else it }, path, a.isDir, a.size, a.mtime)
        } catch (e: NfsError) {
            if (e.status == NFS3ERR_NOENT || e.status == NFS3ERR_STALE) null else throw e
        }
    }

    override fun openRead(path: String, offset: Long): InputStream {
        val fh = handle(path)
        return object : InputStream() {
            private var pos = offset
            private var buf = ByteArray(0)
            private var bufPos = 0
            private var eof = false

            private fun fill(): Boolean {
                if (bufPos < buf.size) return true
                if (eof) return false
                val x = withNfs { c -> c.call(6) { opaque(fh); long(pos); int(CHUNK) } } // READ
                check(x.int(), Paths.name(path))
                skipPostOpAttr(x)
                x.int() // count
                eof = x.bool()
                buf = x.opaque(); bufPos = 0
                pos += buf.size
                if (buf.isEmpty()) eof = true
                return buf.isNotEmpty()
            }

            override fun read(): Int = if (fill()) buf[bufPos++].toInt() and 0xff else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!fill()) return -1
                val n = minOf(len, buf.size - bufPos)
                System.arraycopy(buf, bufPos, b, off, n)
                bufPos += n
                return n
            }
        }
    }

    override fun openWrite(path: String): OutputStream {
        val dirFh = handle(Paths.parent(path))
        val name = Paths.name(path)
        val fh = withNfs { c ->
            // CREATE, UNCHECKED mode, size=0: creates the file or truncates an existing one.
            val x = c.call(8) {
                opaque(dirFh); string(name); int(0)
                bool(true); int(0x1a4) // mode 0644
                bool(false); bool(false) // uid, gid
                bool(true); long(0) // size
                int(1); int(1) // atime, mtime = server time
            }
            check(x.int(), name)
            if (x.bool()) x.opaque() else lookup(dirFh, name)
        }
        synchronized(handleCache) { handleCache[path] = fh }
        return object : OutputStream() {
            private val buf = ByteArray(CHUNK)
            private var n = 0
            private var pos = 0L
            private var closed = false

            private fun flushChunk() {
                var off = 0
                while (off < n) {
                    val len = n - off
                    val written = withNfs { c ->
                        val x = c.call(7) { opaque(fh); long(pos); int(len); int(0) /* UNSTABLE */; opaque(buf, off, len) }
                        check(x.int(), name)
                        skipWcc(x)
                        x.int()
                    }
                    if (written <= 0) throw IOException("Write failed for $name")
                    off += written; pos += written
                }
                n = 0
            }

            override fun write(b: Int) { if (n == buf.size) flushChunk(); buf[n++] = b.toByte() }
            override fun write(b: ByteArray, off: Int, len: Int) {
                var o = off; var l = len
                while (l > 0) {
                    if (n == buf.size) flushChunk()
                    val k = minOf(l, buf.size - n)
                    System.arraycopy(b, o, buf, n, k)
                    n += k; o += k; l -= k
                }
            }
            override fun close() {
                if (closed) return
                closed = true
                if (n > 0) flushChunk()
                val x = withNfs { c -> c.call(21) { opaque(fh); long(0); int(0) } } // COMMIT
                check(x.int(), name)
            }
        }
    }

    override fun mkdir(path: String) {
        val dirFh = handle(Paths.parent(path))
        val name = Paths.name(path)
        val x = withNfs { c ->
            c.call(9) {
                opaque(dirFh); string(name)
                bool(true); int(0x1ed) // mode 0755
                bool(false); bool(false); bool(false); int(1); int(1)
            }
        }
        check(x.int(), name)
    }

    override fun delete(path: String) {
        val dirFh = handle(Paths.parent(path))
        val name = Paths.name(path)
        val isDir = getattr(handle(path)).isDir
        val x = withNfs { c -> c.call(if (isDir) 13 else 12) { opaque(dirFh); string(name) } } // RMDIR / REMOVE
        check(x.int(), name)
        forget(path)
    }

    override fun rename(from: String, to: String) {
        if (stat(to) != null) throw VfsException("${Paths.name(to)} already exists")
        val x = withNfs { c ->
            c.call(14) {
                opaque(handle(Paths.parent(from))); string(Paths.name(from))
                opaque(handle(Paths.parent(to))); string(Paths.name(to))
            }
        }
        check(x.int(), Paths.name(from))
        forget(from)
    }

    override fun close() { synchronized(this) { nfsClient?.close(); nfsClient = null } }

    class NfsError(val status: Int, what: String) : VfsException("$what: ${nfsError(status)}")

    private fun check(status: Int, what: String) { if (status != 0) throw NfsError(status, what) }

    companion object {
        const val MOUNT_PROG = 100005
        const val NFS_PROG = 100003
        private const val CHUNK = 128 * 1024
        private const val NFS3ERR_NOENT = 2
        private const val NFS3ERR_STALE = 70

        fun nfsError(s: Int) = when (s) {
            1 -> "not permitted"; 2 -> "not found"; 5 -> "I/O error"; 13 -> "access denied"
            17 -> "already exists"; 18 -> "cross-device"; 20 -> "not a folder"; 21 -> "is a folder"
            22 -> "invalid"; 27 -> "file too large"; 28 -> "no space left"; 30 -> "read-only file system"
            63 -> "name too long"; 66 -> "folder not empty"; 69 -> "quota exceeded"; 70 -> "stale handle"
            else -> "NFS error $s"
        }

        fun mountError(s: Int) = when (s) {
            1 -> "not permitted"; 2 -> "no such export"; 13 -> "access denied"; 20 -> "not a folder"
            else -> "error $s"
        }
    }
}
