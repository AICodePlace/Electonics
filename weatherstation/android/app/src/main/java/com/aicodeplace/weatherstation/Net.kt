package com.aicodeplace.weatherstation

import android.content.Context
import android.net.wifi.WifiManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds `<name>.local` hosts (the ESP8266's mDNS name) on the Wi-Fi.
 *
 * Android's own resolver does not answer `.local` names on most phones, so this sends a
 * small mDNS query itself (multicast 224.0.0.251:5353) and reads the A record from the
 * answer. The last address found is remembered, so the app still works for a while if
 * mDNS is blocked by the router.
 */
object Mdns {
    private val memo = ConcurrentHashMap<String, Pair<InetAddress, Long>>()
    private const val GROUP = "224.0.0.251"
    private const val PORT = 5353
    private const val MEMO_MS = 10 * 60 * 1000L

    fun resolve(ctx: Context, host: String, timeoutMs: Int = 2500): InetAddress? {
        val name = host.lowercase().trimEnd('.')
        memo[name]?.let { (ip, at) -> if (System.currentTimeMillis() - at < MEMO_MS) return ip }

        val found = query(ctx, name, timeoutMs)
            ?: runCatching { InetAddress.getByName(name).takeIf { it is Inet4Address } }.getOrNull()
        val prefs = ctx.getSharedPreferences("mdns", Context.MODE_PRIVATE)
        if (found != null) {
            memo[name] = found to System.currentTimeMillis()
            prefs.edit().putString(name, found.hostAddress).apply()
            return found
        }
        // fall back to the address that worked last time
        return prefs.getString(name, null)?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }
    }

    fun forget(host: String) { memo.remove(host.lowercase().trimEnd('.')) }

    private fun wifiInterface(): NetworkInterface? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().firstOrNull { nif ->
            nif.isUp && !nif.isLoopback && nif.supportsMulticast() &&
                nif.inetAddresses.toList().any { it is Inet4Address && it.isSiteLocalAddress } &&
                (nif.name.startsWith("wlan") || nif.name.startsWith("eth") || nif.name.startsWith("ap"))
        }
    }.getOrNull()

    private fun query(ctx: Context, name: String, timeoutMs: Int): InetAddress? {
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("weather-mdns").apply { setReferenceCounted(false) }
        val group = InetAddress.getByName(GROUP)
        var sock: MulticastSocket? = null
        try {
            lock.acquire()
            // Listen on 5353 so multicast answers reach us; fall back to any port, where a
            // responder answers "legacy" queries by unicast.
            sock = try {
                MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
            } catch (e: IOException) {
                MulticastSocket(0)
            }
            wifiInterface()?.let { nif ->
                runCatching { sock.networkInterface = nif }
                runCatching { sock.joinGroup(InetSocketAddress(group, PORT), nif) }
            }
            sock.timeToLive = 255
            val q = buildQuery(name)
            val deadline = System.currentTimeMillis() + timeoutMs
            var nextSend = 0L
            val buf = ByteArray(1500)
            while (true) {
                val now = System.currentTimeMillis()
                if (now >= deadline) return null
                if (now >= nextSend) { // resend a couple of times: UDP on Wi-Fi can drop
                    sock.send(DatagramPacket(q, q.size, group, PORT))
                    nextSend = now + 700
                }
                sock.soTimeout = (minOf(deadline, nextSend) - now).toInt().coerceAtLeast(1)
                val pkt = DatagramPacket(buf, buf.size)
                try { sock.receive(pkt) } catch (e: SocketTimeoutException) { continue }
                parseA(pkt.data, pkt.length, name)?.let { return it }
            }
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { sock?.close() }
            runCatching { lock.release() }
        }
    }

    private fun buildQuery(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0)) // id 0, flags 0, 1 question
        for (label in name.split('.')) {
            val b = label.toByteArray(Charsets.UTF_8)
            out.write(b.size); out.write(b)
        }
        out.write(0)
        out.write(byteArrayOf(0, 1, 0x80.toByte(), 1)) // type A, class IN + "unicast answer ok"
        return out.toByteArray()
    }

    /** Returns the IPv4 address for [name] from an mDNS answer packet, if it holds one. */
    private fun parseA(d: ByteArray, len: Int, name: String): InetAddress? {
        fun u16(i: Int) = ((d[i].toInt() and 0xff) shl 8) or (d[i + 1].toInt() and 0xff)
        fun readName(start: Int): Pair<String, Int> { // (name, offset after the name)
            val parts = ArrayList<String>()
            var i = start
            var end = -1
            var jumps = 0
            while (i < len) {
                val l = d[i].toInt() and 0xff
                when {
                    l == 0 -> { if (end < 0) end = i + 1; break }
                    l and 0xC0 == 0xC0 -> {
                        if (end < 0) end = i + 2
                        i = ((l and 0x3F) shl 8) or (d[i + 1].toInt() and 0xff)
                        if (++jumps > 20) break
                    }
                    else -> { parts.add(String(d, i + 1, l, Charsets.UTF_8)); i += l + 1 }
                }
            }
            return parts.joinToString(".").lowercase() to (if (end < 0) len else end)
        }
        try {
            if (len < 12) return null
            if (u16(2) and 0x8000 == 0) return null // not a response
            val qd = u16(4)
            val rr = u16(6) + u16(8) + u16(10)
            var i = 12
            repeat(qd) { i = readName(i).second + 4 }
            repeat(rr) {
                val (n, after) = readName(i)
                val type = u16(after)
                val rdlen = u16(after + 8)
                val rdata = after + 10
                if (type == 1 && rdlen == 4 && n == name) {
                    return InetAddress.getByAddress(d.copyOfRange(rdata, rdata + 4))
                }
                i = rdata + rdlen
                if (i > len) return null
            }
        } catch (e: Exception) { /* malformed packet */ }
        return null
    }
}

object Http {
    class Result(val status: Int, val body: String)

    /**
     * Rewrite a `.local` URL to one using the station's current IP, so a normal browser
     * (which can't resolve `.local` on most phones) can open it. Non-`.local` URLs are
     * returned unchanged. Throws IOException if the name can't be found on the Wi-Fi.
     */
    fun resolvedUrl(ctx: Context, url: String): String {
        val u = try { URL(url) } catch (e: Exception) { throw IOException("invalid address") }
        if (!u.host.endsWith(".local", ignoreCase = true)) return url
        val ip = Mdns.resolve(ctx, u.host) ?: throw IOException("can’t find ${u.host} on this Wi-Fi")
        return URL(u.protocol, ip.hostAddress, u.port, u.file).toString()
    }

    /** GET [url] and return the status and body. Throws IOException with a short, readable message. */
    fun get(ctx: Context, url: String, timeoutMs: Int): Result {
        val u = try { URL(url) } catch (e: Exception) { throw IOException("invalid address") }
        var target = u
        if (u.host.endsWith(".local", ignoreCase = true)) {
            val ip = Mdns.resolve(ctx, u.host)
                ?: throw IOException("can’t find ${u.host} on this Wi-Fi")
            target = URL(u.protocol, ip.hostAddress, u.port, u.file)
        }
        try {
            return fetch(target, timeoutMs)
        } catch (e: IOException) {
            if (target !== u) Mdns.forget(u.host) // the board may have a new address: look again next time
            throw IOException(friendly(e))
        }
    }

    private fun fetch(u: URL, timeoutMs: Int): Result {
        val c = u.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.useCaches = false
            c.setRequestProperty("Accept", "application/json")
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Result(code, body)
        } finally {
            c.disconnect()
        }
    }

    private fun friendly(e: IOException): String = when (e) {
        is SocketTimeoutException -> "no answer (timed out)"
        is UnknownHostException -> "unknown address"
        is ConnectException -> "connection refused or not reachable"
        is NoRouteToHostException -> "not reachable from this network"
        else -> e.message ?: e.javaClass.simpleName
    }
}
