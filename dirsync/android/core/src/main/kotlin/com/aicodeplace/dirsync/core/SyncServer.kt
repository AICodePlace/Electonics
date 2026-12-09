package com.aicodeplace.dirsync.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/**
 * The DirSync wire protocol, version 1.
 *
 * Every message is a frame: a 4-byte big-endian length, then that many bytes of UTF-8 JSON.
 * A `put` request and a `get` reply are followed by exactly `size` raw bytes of file data.
 * The first request on a connection must be `hello` with the right token.
 *
 * Paths are relative to the storage root (on a phone, /storage/emulated/0) and use `/`.
 * The server refuses any path that resolves outside the root.
 *
 * Requests (`op`) and replies (all replies carry `ok`, and `error` when `ok` is false):
 *  - hello {token, v}           -> {v, device, storage}  (`storage`: false if the app lacks file access)
 *  - list  {path}               -> {exists, files: [[relPath, size, mtimeMs], ...]}  (recursive)
 *  - dirs  {path}               -> {exists, entries: [[name, isDir, size, mtimeMs], ...]}  (one level)
 *  - get   {path}               -> {size, mtime} + bytes
 *  - put   {path, size, mtime} + bytes -> {mtime}  (the mtime the file really has afterwards)
 *  - move  {from, to}           -> {}  (creates the parents of `to`)
 *  - rmdir {path}               -> {removed}  (only removes an empty directory)
 */
const val PROTOCOL_VERSION = 1
const val DEFAULT_PORT = 8765
private const val MAX_FRAME = 64 * 1024 * 1024
private const val BUF = 256 * 1024

class SyncServer(
    root: File,
    private val token: () -> String,
    private val deviceName: String,
    private val storageAccess: () -> Boolean = { true },
    private val listener: Listener = object : Listener {},
) {
    interface Listener {
        /** Number of open client connections changed. */
        fun onClients(count: Int) {}
        /** A short line for the activity log. */
        fun onLog(line: String) {}
    }

    private val root: File = root.canonicalFile
    @Volatile private var server: ServerSocket? = null
    private val clients = AtomicInteger(0)
    private val sockets = java.util.Collections.synchronizedSet(HashSet<Socket>())

    val isRunning get() = server?.isClosed == false
    val clientCount get() = clients.get()

    /** Listens on [port]; on localhost only (USB via `adb forward`) unless [allowNetwork]. */
    @Synchronized
    fun start(port: Int = DEFAULT_PORT, allowNetwork: Boolean = false) {
        stop()
        val s = ServerSocket()
        s.reuseAddress = true
        val addr = if (allowNetwork) InetSocketAddress(port) else InetSocketAddress(InetAddress.getLoopbackAddress(), port)
        s.bind(addr)
        server = s
        Thread({ acceptLoop(s) }, "dirsync-accept").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        server?.let { runCatching { it.close() } }
        server = null
        synchronized(sockets) { sockets.forEach { runCatching { it.close() } }; sockets.clear() }
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val sock = try { s.accept() } catch (e: IOException) { break }
            Thread({ serve(sock) }, "dirsync-client").apply { isDaemon = true }.start()
        }
    }

    private fun serve(sock: Socket) {
        sockets.add(sock)
        listener.onClients(clients.incrementAndGet())
        try {
            sock.tcpNoDelay = true
            sock.sendBufferSize = 1 shl 20
            sock.receiveBufferSize = 1 shl 20
            val input = DataInputStream(BufferedInputStream(sock.getInputStream(), BUF))
            val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream(), BUF))
            Session(input, output).run()
        } catch (_: EOFException) {
        } catch (_: SocketException) {
        } catch (e: Exception) {
            listener.onLog("Connection error: ${e.message}")
        } finally {
            runCatching { sock.close() }
            sockets.remove(sock)
            listener.onClients(clients.decrementAndGet())
        }
    }

    private inner class Session(val input: DataInputStream, val output: DataOutputStream) {
        var authed = false
        var received = 0
        var sent = 0

        fun run() {
            try {
                while (true) {
                    val req = readFrame() ?: return
                    val op = req.optString("op")
                    if (!authed && op != "hello") { reply(err("say hello first")); return }
                    val reply = try {
                        when (op) {
                            "hello" -> hello(req) ?: run { reply(err("wrong token")); return }
                            "list" -> list(req)
                            "dirs" -> dirs(req)
                            "get" -> { get(req); continue }
                            "put" -> put(req)
                            "move" -> move(req)
                            "rmdir" -> rmdir(req)
                            else -> err("unknown op '$op'")
                        }
                    } catch (e: BadPath) {
                        // A refused put still has its bytes on the wire: skip them to stay in sync.
                        if (op == "put") skip(req.optLong("size"))
                        err(e.message ?: "bad path")
                    } catch (e: IOException) {
                        if (e is SocketException || e is EOFException) throw e
                        err(e.message ?: e.javaClass.simpleName)
                    }
                    reply(reply)
                }
            } finally {
                if (received + sent > 0) listener.onLog("Session done: $received received, $sent sent")
            }
        }

        private fun hello(req: JSONObject): JSONObject? {
            val given = req.optString("token").toByteArray()
            val want = token().toByteArray()
            if (want.isEmpty() || !MessageDigest.isEqual(given, want)) return null
            authed = true
            return ok().put("v", PROTOCOL_VERSION).put("device", deviceName).put("storage", storageAccess())
        }

        private fun list(req: JSONObject): JSONObject {
            val dir = resolve(req.getString("path"))
            if (!dir.isDirectory) return ok().put("exists", false).put("files", JSONArray())
            val files = JSONArray()
            val base = dir.toPath()
            Files.walkFileTree(base, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) {
                        val rel = base.relativize(file).toString().replace(File.separatorChar, '/')
                        files.put(JSONArray().put(rel).put(attrs.size()).put(attrs.lastModifiedTime().toMillis()))
                    }
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
            })
            return ok().put("exists", true).put("files", files)
        }

        private fun dirs(req: JSONObject): JSONObject {
            val dir = resolve(req.optString("path", ""))
            val entries = JSONArray()
            if (!dir.isDirectory) return ok().put("exists", false).put("entries", entries)
            dir.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { f ->
                entries.put(JSONArray().put(f.name).put(f.isDirectory).put(if (f.isFile) f.length() else 0).put(f.lastModified()))
            }
            return ok().put("exists", true).put("entries", entries)
        }

        private fun get(req: JSONObject) {
            val f = try { resolve(req.getString("path")) } catch (e: BadPath) { reply(err(e.message!!)); return }
            val stream = try { FileInputStream(f) } catch (e: IOException) { reply(err("cannot read: ${e.message}")); return }
            stream.use { s ->
                val size = f.length()
                reply(ok().put("size", size).put("mtime", f.lastModified()), flush = false)
                // Send exactly `size` bytes even if the file changes underneath us.
                val buf = ByteArray(BUF)
                var left = size
                while (left > 0) {
                    val want = minOf(buf.size.toLong(), left).toInt()
                    var n = s.read(buf, 0, want)
                    if (n < 0) { java.util.Arrays.fill(buf, 0); n = want } // file shrank: pad with zeros
                    output.write(buf, 0, n); left -= n
                }
                output.flush()
                sent++
            }
        }

        private fun put(req: JSONObject): JSONObject {
            val size = req.getLong("size")
            val f = resolve(req.getString("path"))
            if (f == root) throw BadPath("cannot write the root")
            val parent = f.parentFile!!
            if (!parent.isDirectory && !parent.mkdirs()) { skip(size); return err("cannot create folder ${relative(parent)}") }
            if (f.isDirectory) { skip(size); return err("a folder is in the way") }
            val tmp = File(parent, ".${f.name}.dirsync-part")
            try {
                FileOutputStream(tmp).use { out -> copyN(input, out, size); out.fd.sync() }
            } catch (e: IOException) {
                tmp.delete()
                if (e is SocketException || e is EOFException) throw e
                return err("write failed: ${e.message}")
            }
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) { tmp.delete(); return err("cannot replace ${relative(f)}") }
            }
            if (req.has("mtime")) f.setLastModified(req.getLong("mtime"))
            received++
            return ok().put("mtime", f.lastModified())
        }

        private fun move(req: JSONObject): JSONObject {
            val from = resolve(req.getString("from"))
            val to = resolve(req.getString("to"))
            if (!from.exists()) return err("not found")
            if (from == root) throw BadPath("cannot move the root")
            to.parentFile?.mkdirs()
            if (!from.renameTo(to)) {
                // Different volume: copy then delete.
                if (from.isFile) { from.copyTo(to, overwrite = true); to.setLastModified(from.lastModified()); from.delete() }
                else return err("cannot move")
            }
            return ok()
        }

        private fun rmdir(req: JSONObject): JSONObject {
            val d = resolve(req.getString("path"))
            if (d == root) return ok().put("removed", false)
            val removed = d.isDirectory && (d.list()?.isEmpty() == true) && d.delete()
            return ok().put("removed", removed)
        }

        private fun skip(n: Long) { var left = n; while (left > 0) { val s = input.skip(left); if (s <= 0) { input.readByte(); left-- } else left -= s } }

        private fun copyN(inp: InputStream, out: FileOutputStream, n: Long) {
            val buf = ByteArray(BUF)
            var left = n
            while (left > 0) {
                val r = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (r < 0) throw EOFException("connection closed mid-file")
                out.write(buf, 0, r)
                left -= r
            }
        }

        private fun readFrame(): JSONObject? {
            val len = try { input.readInt() } catch (_: EOFException) { return null }
            if (len < 0 || len > MAX_FRAME) throw IOException("bad frame length $len")
            val bytes = ByteArray(len)
            input.readFully(bytes)
            return JSONObject(String(bytes, Charsets.UTF_8))
        }

        private fun reply(o: JSONObject, flush: Boolean = true) {
            val bytes = o.toString().toByteArray(Charsets.UTF_8)
            output.writeInt(bytes.size)
            output.write(bytes)
            if (flush) output.flush()
        }
    }

    private class BadPath(msg: String) : IOException(msg)

    /** Resolves a client path under the root, refusing anything that escapes it. */
    internal fun resolve(path: String): File {
        if (path.contains('\u0000')) throw BadPath("bad path")
        val f = File(root, path.trimStart('/')).canonicalFile
        if (f != root && !f.path.startsWith(root.path + File.separator)) throw BadPath("path outside storage: $path")
        return f
    }

    private fun relative(f: File) = f.path.removePrefix(root.path).trimStart('/')

    private fun ok() = JSONObject().put("ok", true)
    private fun err(msg: String) = JSONObject().put("ok", false).put("error", msg)
}
