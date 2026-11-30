package com.aicodeplace.files.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/** XDR (RFC 4506) encoder: big-endian, everything padded to 4 bytes. */
class XdrOut {
    private val bytes = ByteArrayOutputStream(256)
    private val out = DataOutputStream(bytes)
    fun int(v: Int) = apply { out.writeInt(v) }
    fun long(v: Long) = apply { out.writeLong(v) }
    fun bool(v: Boolean) = int(if (v) 1 else 0)
    fun opaque(b: ByteArray, off: Int = 0, len: Int = b.size) = apply {
        out.writeInt(len); out.write(b, off, len); pad(len)
    }
    fun fixed(b: ByteArray) = apply { out.write(b); pad(b.size) }
    fun string(s: String) = opaque(s.toByteArray(Charsets.UTF_8))
    private fun pad(len: Int) { repeat((4 - len % 4) % 4) { out.writeByte(0) } }
    fun toByteArray(): ByteArray = bytes.toByteArray()
}

/** XDR decoder over one RPC reply. */
class XdrIn(private val buf: ByteBuffer) {
    fun int(): Int = buf.int
    fun uint(): Long = buf.int.toLong() and 0xffffffffL
    fun long(): Long = buf.long
    fun bool(): Boolean = buf.int != 0
    fun opaque(): ByteArray {
        val len = buf.int
        if (len < 0 || len > buf.remaining()) throw IOException("Bad XDR length $len")
        val b = ByteArray(len); buf.get(b); skipPad(len); return b
    }
    fun fixed(len: Int): ByteArray { val b = ByteArray(len); buf.get(b); skipPad(len); return b }
    fun string(): String = String(opaque(), Charsets.UTF_8)
    fun skip(n: Int) { buf.position(buf.position() + n) }
    private fun skipPad(len: Int) { skip((4 - len % 4) % 4) }
}

/**
 * Minimal ONC-RPC v2 client over TCP (RFC 5531) with AUTH_UNIX credentials.
 * One request at a time per connection (calls are synchronized).
 */
class RpcClient(
    host: String,
    port: Int,
    private val program: Int,
    private val version: Int,
    private val uid: Int = 0,
    private val gid: Int = 0,
    timeoutMs: Int = 15000,
) : AutoCloseable {
    private val socket = Socket().apply {
        soTimeout = timeoutMs
        tcpNoDelay = true
        connect(InetSocketAddress(host, port), 8000)
    }
    private val input = DataInputStream(socket.getInputStream().buffered(256 * 1024))
    private val output = socket.getOutputStream().buffered(256 * 1024)

    @Synchronized
    fun call(proc: Int, args: XdrOut.() -> Unit = {}): XdrIn {
        val xid = nextXid.incrementAndGet()
        val msg = XdrOut().apply {
            int(xid); int(0) /* CALL */; int(2) /* RPC v2 */
            int(program); int(version); int(proc)
            // AUTH_UNIX credentials
            val cred = XdrOut().int((System.currentTimeMillis() / 1000).toInt()).string("android").int(uid).int(gid).int(0).toByteArray()
            int(1); opaque(cred)
            int(0); int(0) // verifier: AUTH_NONE
            args()
        }.toByteArray()
        // Record marking: one fragment, last-fragment bit set.
        val header = ByteBuffer.allocate(4).putInt(0x80000000.toInt() or msg.size).array()
        output.write(header); output.write(msg); output.flush()

        // Read all fragments of the reply.
        val reply = ByteArrayOutputStream()
        while (true) {
            val h = input.readInt()
            val len = h and 0x7fffffff
            val chunk = ByteArray(len)
            input.readFully(chunk)
            reply.write(chunk)
            if (h and 0x80000000.toInt() != 0) break
        }
        val x = XdrIn(ByteBuffer.wrap(reply.toByteArray()))
        if (x.int() != xid) throw IOException("RPC reply out of order")
        if (x.int() != 1) throw IOException("Not an RPC reply")
        when (x.int()) {
            0 -> { // MSG_ACCEPTED
                x.int(); x.opaque() // verifier
                when (val stat = x.int()) {
                    0 -> return x
                    1 -> throw IOException("RPC program unavailable")
                    2 -> throw IOException("RPC program version mismatch")
                    3 -> throw IOException("RPC procedure unavailable")
                    4 -> throw IOException("RPC arguments rejected")
                    else -> throw IOException("RPC error $stat")
                }
            }
            else -> {
                val why = x.int()
                throw IOException(if (why == 1) "Server rejected authentication (export may require a privileged port: add 'insecure' on the server)" else "RPC call rejected")
            }
        }
    }

    override fun close() { try { socket.close() } catch (_: Exception) {} }

    companion object {
        private val nextXid = AtomicInteger((System.nanoTime() and 0x7fffffff).toInt())

        /** Ask the portmapper (port 111) which TCP port a program listens on; 0 if not registered. */
        fun portOf(host: String, program: Int, version: Int): Int =
            RpcClient(host, 111, 100000, 2, timeoutMs = 5000).use { pm ->
                pm.call(3) { int(program); int(version); int(6) /* TCP */; int(0) }.int()
            }
    }
}
