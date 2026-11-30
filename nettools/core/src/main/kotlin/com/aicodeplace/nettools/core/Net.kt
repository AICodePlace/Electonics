package com.aicodeplace.nettools.core

import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Well-known TCP ports and what usually listens on them. */
object Ports {
    val NAMES: Map<Int, String> = linkedMapOf(
        21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 80 to "HTTP", 81 to "HTTP alt", 110 to "POP3",
        111 to "RPC portmap", 135 to "Windows RPC", 139 to "NetBIOS/SMB", 143 to "IMAP", 161 to "SNMP", 389 to "LDAP", 443 to "HTTPS",
        445 to "SMB (file sharing)", 465 to "SMTPS", 515 to "LPD printer", 548 to "AFP (Apple file sharing)", 554 to "RTSP (camera)",
        587 to "SMTP submission", 631 to "IPP printer", 853 to "DNS over TLS", 873 to "rsync", 993 to "IMAPS", 995 to "POP3S",
        1080 to "SOCKS proxy", 1433 to "SQL Server", 1883 to "MQTT", 1900 to "UPnP", 2049 to "NFS", 2375 to "Docker", 3000 to "Web app / Grafana",
        3306 to "MySQL", 3389 to "Remote Desktop", 5000 to "Web / Synology", 5001 to "Synology HTTPS", 5353 to "mDNS", 5432 to "PostgreSQL",
        5900 to "VNC", 6379 to "Redis", 6443 to "Kubernetes", 7000 to "AirPlay", 8000 to "HTTP alt", 8006 to "Proxmox", 8008 to "HTTP alt / Chromecast",
        8009 to "Chromecast", 8080 to "HTTP proxy / alt", 8081 to "HTTP alt", 8086 to "InfluxDB", 8123 to "Home Assistant", 8443 to "HTTPS alt",
        8883 to "MQTT over TLS", 8888 to "HTTP alt", 9000 to "Portainer / web", 9090 to "Prometheus / Cockpit", 9100 to "Printer (raw)",
        9443 to "HTTPS alt", 10000 to "Webmin", 32400 to "Plex", 49152 to "UPnP", 51820 to "WireGuard", 62078 to "iPhone sync",
    )

    /** Ports used to discover devices: common services on routers, PCs, phones, NAS, printers, cameras, IoT. */
    val DISCOVERY = listOf(80, 443, 22, 445, 139, 53, 8080, 62078, 5000, 554, 9100, 631, 8008, 8009, 7000, 1883, 8123, 3389, 5900, 49152, 32400, 8443, 2049, 21, 23)

    val COMMON = NAMES.keys.toList()

    fun name(port: Int) = NAMES[port] ?: ""
}

enum class PortState { Open, Closed, Filtered }

/** Tries one TCP connection. "Closed" (refused) still proves the host is up. */
fun probe(host: String, port: Int, timeoutMs: Int): Pair<PortState, Long> {
    val t0 = System.nanoTime()
    return try {
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
        PortState.Open to (System.nanoTime() - t0) / 1_000_000
    } catch (e: ConnectException) {
        // "Connection refused" = the host answered (port closed). Other errors (unreachable) = nobody there.
        if (e.message?.contains("refused", ignoreCase = true) == true) PortState.Closed to (System.nanoTime() - t0) / 1_000_000
        else PortState.Filtered to timeoutMs.toLong()
    } catch (_: SocketTimeoutException) {
        PortState.Filtered to timeoutMs.toLong()
    } catch (_: NoRouteToHostException) {
        PortState.Filtered to timeoutMs.toLong()
    } catch (_: Exception) {
        PortState.Filtered to timeoutMs.toLong()
    }
}

data class Device(
    val ip: String,
    val name: String?,
    val openPorts: List<Int>,
    /** Fastest TCP response, as a rough latency. */
    val latencyMs: Long,
    val isSelf: Boolean = false,
    val isGateway: Boolean = false,
)

/**
 * Finds the devices on a network without root:
 *  - a TCP connection attempt to a set of common ports on every address, 48 hosts in parallel —
 *    an open port *or a refused connection* means something answered at that address;
 *  - then the device's NetBIOS name (Windows/Samba/NAS) or reverse-DNS name, and its open ports.
 * (Android 10+ hides the ARP table and MAC addresses from apps, so vendors can't be shown.)
 */
object DeviceScanner {
    /** All host addresses of an IPv4 network; networks bigger than /22 are cut to the own /24. */
    fun hostsOf(ip: String, prefix: Int): List<String> {
        val p = if (prefix < 22) 24 else prefix.coerceAtMost(30)
        val addr = InetAddress.getByName(ip).address.fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xff) }
        val mask = (0xffffffffL shl (32 - p)) and 0xffffffffL
        val net = addr and mask
        return (1 until (1L shl (32 - p)) - 1).map { i -> ipString(net + i) }
    }

    fun ipString(a: Long) = "${(a shr 24) and 0xff}.${(a shr 16) and 0xff}.${(a shr 8) and 0xff}.${a and 0xff}"

    fun scan(
        hosts: List<String>,
        ports: List<Int> = Ports.DISCOVERY,
        timeoutMs: Int = 400,
        selfIp: String? = null,
        gatewayIp: String? = null,
        onFound: (Device) -> Unit,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val pool = Executors.newFixedThreadPool(48)
        val done = AtomicInteger(0)
        try {
            for (ip in hosts) pool.execute {
                if (isCancelled()) return@execute
                val open = ArrayList<Int>()
                var alive = ip == selfIp
                var best = Long.MAX_VALUE
                for (port in ports) {
                    if (isCancelled()) break
                    val (state, ms) = probe(ip, port, timeoutMs)
                    if (state != PortState.Filtered) { alive = true; best = minOf(best, ms) }
                    if (state == PortState.Open) open += port
                    // A host that refuses one connection answers quickly on the rest: keep going for its ports,
                    // but give up early on silent addresses after a few tries.
                    if (!alive && port == ports.getOrNull(3)) break
                }
                if (alive && !isCancelled()) {
                    onFound(Device(ip, Names.of(ip), open.sorted(), if (best == Long.MAX_VALUE) 0 else best, ip == selfIp, ip == gatewayIp))
                }
                onProgress(done.incrementAndGet(), hosts.size)
            }
            pool.shutdown()
            while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) if (isCancelled()) { pool.shutdownNow(); break }
        } finally {
            pool.shutdownNow()
        }
    }
}

/** Scans many ports on one host, 100 at a time, reporting open ports as they are found. */
object PortScanner {
    fun scan(
        host: String,
        ports: List<Int>,
        timeoutMs: Int = 600,
        onOpen: (Int) -> Unit,
        onProgress: (done: Int, total: Int) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val ip = InetAddress.getByName(host).hostAddress // resolve once
        val pool = Executors.newFixedThreadPool(100)
        val done = AtomicInteger(0)
        try {
            for (p in ports) pool.execute {
                if (isCancelled()) return@execute
                if (probe(ip, p, timeoutMs).first == PortState.Open) onOpen(p)
                onProgress(done.incrementAndGet(), ports.size)
            }
            pool.shutdown()
            while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) if (isCancelled()) { pool.shutdownNow(); break }
        } finally {
            pool.shutdownNow()
        }
    }

    /** "22,80,8000-8100" → ports. */
    fun parse(spec: String): List<Int> = spec.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.flatMap { part ->
        val r = part.split('-').map { it.trim().toInt() }
        if (r.size == 2) (r[0]..r[1]).toList() else listOf(r[0])
    }.filter { it in 1..65535 }.distinct()
}

/** Device names: NetBIOS (what Windows / Samba / most NAS boxes call themselves), then reverse DNS. */
object Names {
    fun of(ip: String): String? = netbios(ip) ?: reverseDns(ip)

    fun reverseDns(ip: String): String? = try {
        InetAddress.getByName(ip).canonicalHostName.takeIf { it != ip && it.isNotBlank() }
    } catch (_: Exception) { null }

    /** NetBIOS node-status query (UDP 137, RFC 1002 4.2.17). */
    fun netbios(ip: String, timeoutMs: Int = 700): String? = try {
        DatagramSocket().use { s ->
            s.soTimeout = timeoutMs
            val q = nbstatQuery()
            s.send(DatagramPacket(q, q.size, InetAddress.getByName(ip), 137))
            val buf = ByteArray(1024)
            val p = DatagramPacket(buf, buf.size)
            s.receive(p)
            parseNbstat(buf.copyOf(p.length))
        }
    } catch (_: Exception) { null }

    fun nbstatQuery(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x13, 0x37, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        out.write(32) // encoded name length
        // "*" padded with 15 NULs, first-level encoded: each nibble + 'A'
        val name = ByteArray(16).also { it[0] = '*'.code.toByte() }
        for (b in name) { out.write(((b.toInt() shr 4) and 0xf) + 'A'.code); out.write((b.toInt() and 0xf) + 'A'.code) }
        out.write(0)
        out.write(byteArrayOf(0, 0x21, 0, 1)) // NBSTAT, IN
        return out.toByteArray()
    }

    /** First unique (non-group) workstation name from a node-status answer. */
    fun parseNbstat(r: ByteArray): String? {
        if (r.size < 57) return null
        var i = 12
        // skip the echoed question name (length-prefixed labels)
        while (i < r.size && r[i].toInt() != 0) i += (r[i].toInt() and 0xff) + 1
        i += 1 + 2 + 2 + 4 + 2 // null, type, class, ttl, rdlength
        if (i >= r.size) return null
        val count = r[i].toInt() and 0xff
        i += 1
        val names = ArrayList<Pair<String, Int>>()
        repeat(count) {
            if (i + 18 > r.size) return@repeat
            val n = String(r, i, 15, Charsets.US_ASCII).trim()
            val suffix = r[i + 15].toInt() and 0xff
            val flags = ((r[i + 16].toInt() and 0xff) shl 8) or (r[i + 17].toInt() and 0xff)
            if (flags and 0x8000 == 0) names += n to suffix // unique name
            i += 18
        }
        return (names.firstOrNull { it.second == 0x00 } ?: names.firstOrNull { it.second == 0x20 })?.first?.takeIf { it.isNotBlank() }
    }
}

/** Wake-on-LAN magic packet: 6 × 0xFF then the MAC address 16 times, sent as UDP broadcast. */
object WakeOnLan {
    fun parseMac(mac: String): ByteArray {
        val hex = mac.filter { it.isLetterOrDigit() }
        require(hex.length == 12 && hex.all { it in "0123456789abcdefABCDEF" }) { "MAC address must look like AA:BB:CC:DD:EE:FF" }
        return ByteArray(6) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    fun packet(mac: String): ByteArray {
        val m = parseMac(mac)
        return ByteArray(6) { 0xff.toByte() } + ByteArray(16 * 6) { m[it % 6] }
    }

    fun send(mac: String, broadcast: String = "255.255.255.255", port: Int = 9) {
        val p = packet(mac)
        DatagramSocket().use { s ->
            s.broadcast = true
            // Send to the subnet broadcast and the global one, on ports 9 and 7, for routers that only forward one.
            for (addr in setOf(broadcast, "255.255.255.255")) for (pt in setOf(port, 7)) {
                s.send(DatagramPacket(p, p.size, InetAddress.getByName(addr), pt))
            }
        }
    }

    /** Broadcast address of a network, e.g. 192.168.1.23/24 → 192.168.1.255. */
    fun broadcastOf(ip: String, prefix: Int): String {
        val a = InetAddress.getByName(ip).address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }
        val mask = (0xffffffffL shl (32 - prefix)) and 0xffffffffL
        return DeviceScanner.ipString((a and mask) or (mask.inv() and 0xffffffffL))
    }
}

data class DnsResult(val name: String, val addresses: List<String>, val reverse: String?, val ms: Long)

object Dns {
    fun lookup(name: String): DnsResult {
        val t0 = System.nanoTime()
        val all = InetAddress.getAllByName(name.trim())
        val ms = (System.nanoTime() - t0) / 1_000_000
        return DnsResult(name.trim(), all.map { it.hostAddress }, Names.reverseDns(all.first().hostAddress), ms)
    }
}

/** Runs a command and returns its output lines as they arrive (used for ping / traceroute). */
fun runLines(cmd: List<String>, onLine: (String) -> Unit, isCancelled: () -> Boolean): Int {
    val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
    val lines = ConcurrentLinkedQueue<String>()
    val reader = Thread { p.inputStream.bufferedReader().forEachLine { lines.add(it) } }.apply { isDaemon = true; start() }
    while (reader.isAlive || lines.isNotEmpty()) {
        while (true) onLine(lines.poll() ?: break)
        if (isCancelled()) { p.destroy(); break }
        Thread.sleep(50)
    }
    return try { p.waitFor(2, TimeUnit.SECONDS); p.exitValue() } catch (_: Exception) { -1 }
}
