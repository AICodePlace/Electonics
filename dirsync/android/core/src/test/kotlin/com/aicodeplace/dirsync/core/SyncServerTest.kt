package com.aicodeplace.dirsync.core

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.Socket
import java.nio.file.Files

class SyncServerTest {
    private lateinit var root: File
    private lateinit var server: SyncServer
    private val port = 18765

    @Before fun setUp() {
        root = Files.createTempDirectory("dirsync").toFile()
        server = SyncServer(root, { "secret" }, "test")
        server.start(port)
    }

    @After fun tearDown() { server.stop(); root.deleteRecursively() }

    private inner class Client {
        val sock = Socket("127.0.0.1", port)
        val inp = DataInputStream(sock.getInputStream())
        val out = DataOutputStream(sock.getOutputStream())

        fun send(o: JSONObject, data: ByteArray? = null) {
            val b = o.toString().toByteArray()
            out.writeInt(b.size); out.write(b); data?.let { out.write(it) }; out.flush()
        }
        fun recv(): JSONObject { val b = ByteArray(inp.readInt()); inp.readFully(b); return JSONObject(String(b)) }
        fun call(o: JSONObject, data: ByteArray? = null): JSONObject { send(o, data); return recv() }
        fun hello(token: String = "secret") = call(JSONObject().put("op", "hello").put("token", token).put("v", 1))
    }

    @Test fun refusesWrongTokenAndRequestsBeforeHello() {
        assertFalse(Client().call(JSONObject().put("op", "list").put("path", "")).getBoolean("ok"))
        assertFalse(Client().hello("nope").getBoolean("ok"))
        val r = Client().hello()
        assertTrue(r.getBoolean("ok")); assertEquals(1, r.getInt("v")); assertTrue(r.getBoolean("storage"))
    }

    @Test fun putGetListRoundTrip() {
        val c = Client(); c.hello()
        val data = ByteArray(1_000_000) { (it % 251).toByte() }
        val put = c.call(JSONObject().put("op", "put").put("path", "A/b c/f.bin").put("size", data.size).put("mtime", 1_600_000_000_000L), data)
        assertTrue(put.toString(), put.getBoolean("ok"))
        assertEquals(1_600_000_000_000L, put.getLong("mtime"))
        assertArrayEquals(data, File(root, "A/b c/f.bin").readBytes())
        assertFalse(File(root, "A/b c/.f.bin.dirsync-part").exists())

        val list = c.call(JSONObject().put("op", "list").put("path", "A"))
        val f = list.getJSONArray("files").getJSONArray(0)
        assertEquals("b c/f.bin", f.getString(0)); assertEquals(data.size.toLong(), f.getLong(1))

        c.send(JSONObject().put("op", "get").put("path", "A/b c/f.bin"))
        val head = c.recv(); assertEquals(data.size.toLong(), head.getLong("size"))
        val back = ByteArray(data.size); c.inp.readFully(back); assertArrayEquals(data, back)

        assertFalse(c.call(JSONObject().put("op", "list").put("path", "missing")).getBoolean("exists"))
    }

    @Test fun refusesPathsOutsideRootAndStaysInSync() {
        val c = Client(); c.hello()
        val bad = c.call(JSONObject().put("op", "put").put("path", "../escape.txt").put("size", 5), "hello".toByteArray())
        assertFalse(bad.getBoolean("ok"))
        assertFalse(File(root.parentFile, "escape.txt").exists())
        assertFalse(c.call(JSONObject().put("op", "get").put("path", "../../etc/passwd")).getBoolean("ok"))
        // The refused put's bytes were skipped, so the next request still works.
        assertTrue(c.call(JSONObject().put("op", "put").put("path", "ok.txt").put("size", 2), "hi".toByteArray()).getBoolean("ok"))
    }

    @Test fun moveAndRmdir() {
        val c = Client(); c.hello()
        c.call(JSONObject().put("op", "put").put("path", "d/x.txt").put("size", 1), "x".toByteArray())
        assertTrue(c.call(JSONObject().put("op", "move").put("from", "d/x.txt").put("to", "d/.dirsync-trash/t1/x.txt")).getBoolean("ok"))
        assertTrue(File(root, "d/.dirsync-trash/t1/x.txt").isFile)
        assertFalse(c.call(JSONObject().put("op", "rmdir").put("path", "d")).getBoolean("removed"))
        File(root, "e").mkdir()
        assertTrue(c.call(JSONObject().put("op", "rmdir").put("path", "e")).getBoolean("removed"))
        val dirs = c.call(JSONObject().put("op", "dirs").put("path", ""))
        assertEquals("d", dirs.getJSONArray("entries").getJSONArray(0).getString(0))
    }
}
