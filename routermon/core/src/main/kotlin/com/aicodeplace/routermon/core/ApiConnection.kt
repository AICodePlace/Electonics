package com.aicodeplace.routermon.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest

/** An error the router reported (a `!trap`), or a broken connection (a `!fatal`). */
class ApiException(message: String, val fatal: Boolean = false) : IOException(message)

/** Rows (`!re`) and the attributes of the final `!done` (for example `ret`). */
data class Reply(val rows: List<Map<String, String>>, val done: Map<String, String>)

/**
 * A client for the MikroTik RouterOS API (TCP 8728), which works on RouterOS v6 and v7.
 *
 * The protocol sends "sentences": a list of length-prefixed words ending with an empty word.
 * A command such as `/interface/print` gets zero or more `!re` replies (one per row) and then
 * `!done`; an error is a `!trap` with `=message=`, still followed by `!done`.
 */
class ApiConnection(
    private val host: String,
    private val port: Int = 8728,
    private val timeoutMs: Int = 6000,
) : Closeable {
    private var socket: Socket? = null
    private lateinit var input: InputStream
    private lateinit var output: OutputStream

    val isOpen: Boolean get() = socket?.isClosed == false

    @Synchronized
    fun connect() {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), timeoutMs)
        s.soTimeout = timeoutMs
        s.tcpNoDelay = true
        socket = s
        input = BufferedInputStream(s.getInputStream())
        output = BufferedOutputStream(s.getOutputStream())
    }

    /** Logs in. Uses the plain login of RouterOS 6.43+; falls back to the old MD5 challenge. */
    @Synchronized
    fun login(user: String, password: String) {
        val r = try {
            call("/login", mapOf("name" to user, "password" to password))
        } catch (e: ApiException) {
            throw ApiException(friendlyLoginError(e.message), e.fatal)
        }
        val challenge = r.done["ret"] ?: return
        // RouterOS before 6.43: response = "00" + md5(0x00 + password + challenge bytes).
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(0)
        md5.update(password.toByteArray(Charsets.UTF_8))
        md5.update(hexToBytes(challenge))
        val response = "00" + md5.digest().joinToString("") { "%02x".format(it) }
        try {
            call("/login", mapOf("name" to user, "response" to response))
        } catch (e: ApiException) {
            throw ApiException(friendlyLoginError(e.message), e.fatal)
        }
    }

    private fun friendlyLoginError(msg: String?): String =
        if (msg != null && msg.contains("invalid user name or password", ignoreCase = true))
            "Wrong username or password" else "Login failed: ${msg ?: "unknown error"}"

    /**
     * Runs [command] with `=key=value` [attributes] and `?key=value` [queries].
     * Throws [ApiException] if the router answers with `!trap` or `!fatal`.
     */
    @Synchronized
    fun call(
        command: String,
        attributes: Map<String, String> = emptyMap(),
        queries: List<String> = emptyList(),
    ): Reply {
        val words = ArrayList<String>()
        words += command
        attributes.forEach { (k, v) -> words += "=$k=$v" }
        queries.forEach { words += "?$it" }
        writeSentence(words)

        val rows = ArrayList<Map<String, String>>()
        var trap: String? = null
        while (true) {
            val sentence = readSentence()
            if (sentence.isEmpty()) continue
            val attrs = attributes(sentence)
            when (sentence[0]) {
                "!re" -> rows += attrs
                "!trap" -> if (trap == null) trap = attrs["message"] ?: "error"
                "!empty" -> {}
                "!fatal" -> {
                    close()
                    throw ApiException(sentence.getOrNull(1) ?: attrs["message"] ?: "connection closed by router", fatal = true)
                }
                "!done" -> {
                    trap?.let { throw ApiException(it) }
                    return Reply(rows, attrs)
                }
            }
        }
    }

    /** `print` style command: returns only the rows. */
    fun print(command: String, attributes: Map<String, String> = emptyMap(), queries: List<String> = emptyList()) =
        call(command, attributes, queries).rows

    @Synchronized
    override fun close() {
        try { socket?.close() } catch (_: IOException) {}
        socket = null
    }

    private fun writeSentence(words: List<String>) {
        for (w in words) {
            val bytes = w.toByteArray(Charsets.UTF_8)
            output.write(encodeLength(bytes.size))
            output.write(bytes)
        }
        output.write(0)
        output.flush()
    }

    private fun readSentence(): List<String> {
        val words = ArrayList<String>()
        while (true) {
            val len = decodeLength(input)
            if (len == 0) return words
            val buf = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(buf, off, len - off)
                if (n < 0) throw EOFException("connection closed")
                off += n
            }
            words += String(buf, Charsets.UTF_8)
        }
    }

    companion object {
        /** RouterOS API word length: 1–5 bytes, the high bits of the first byte say how many. */
        fun encodeLength(len: Int): ByteArray = when {
            len < 0x80 -> byteArrayOf(len.toByte())
            len < 0x4000 -> (len or 0x8000).let { byteArrayOf((it shr 8).toByte(), it.toByte()) }
            len < 0x200000 -> (len or 0xC00000).let { byteArrayOf((it shr 16).toByte(), (it shr 8).toByte(), it.toByte()) }
            len < 0x10000000 -> (len or 0xE0000000.toInt()).let {
                byteArrayOf((it ushr 24).toByte(), (it shr 16).toByte(), (it shr 8).toByte(), it.toByte())
            }
            else -> byteArrayOf(0xF0.toByte(), (len ushr 24).toByte(), (len shr 16).toByte(), (len shr 8).toByte(), len.toByte())
        }

        fun decodeLength(input: InputStream): Int {
            fun next(): Int = input.read().also { if (it < 0) throw EOFException("connection closed") }
            val b = next()
            return when {
                b and 0x80 == 0x00 -> b
                b and 0xC0 == 0x80 -> ((b and 0x3F) shl 8) or next()
                b and 0xE0 == 0xC0 -> ((b and 0x1F) shl 16) or (next() shl 8) or next()
                b and 0xF0 == 0xE0 -> ((b and 0x0F) shl 24) or (next() shl 16) or (next() shl 8) or next()
                b == 0xF0 -> (next() shl 24) or (next() shl 16) or (next() shl 8) or next()
                else -> throw IOException("bad length byte $b")
            }
        }

        /** `=key=value` words to a map (the value may itself contain `=`). */
        fun attributes(sentence: List<String>): Map<String, String> {
            val m = LinkedHashMap<String, String>()
            for (w in sentence) {
                if (!w.startsWith("=")) continue
                val i = w.indexOf('=', 1)
                if (i < 0) m[w.substring(1)] = "" else m[w.substring(1, i)] = w.substring(i + 1)
            }
            return m
        }

        private fun hexToBytes(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

        /** For tests: write one sentence to a stream. */
        fun writeSentenceTo(out: OutputStream, words: List<String>) {
            for (w in words) { val b = w.toByteArray(Charsets.UTF_8); out.write(encodeLength(b.size)); out.write(b) }
            out.write(0); out.flush()
        }

        /** For tests: read one sentence from a stream (null at end of stream). */
        fun readSentenceFrom(input: InputStream): List<String>? {
            val words = ArrayList<String>()
            while (true) {
                val len = try { decodeLength(input) } catch (_: EOFException) { return null }
                if (len == 0) return words
                val buf = ByteArray(len)
                var off = 0
                while (off < len) { val n = input.read(buf, off, len - off); if (n < 0) return null; off += n }
                words += String(buf, Charsets.UTF_8)
            }
        }
    }
}
