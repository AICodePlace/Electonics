package com.aicodeplace.routermon.core

import java.net.InetAddress

data class Endpoint(val ip: String, val port: Int?) {
    override fun toString() = if (port == null) ip else if (':' in ip) "[$ip]:$port" else "$ip:$port"
}

/** One tracked connection. "orig" is the direction from whoever opened it, "repl" the answer. */
data class Connection(
    val protocol: String,
    val src: Endpoint,
    val dst: Endpoint,
    /** For port forwards (dst-nat): the LAN machine that really answers. */
    val replySrc: Endpoint?,
    val tcpState: String,
    val origBytes: Long,
    val replBytes: Long,
    val origBps: Double?,
    val replBps: Double?,
    val dstnat: Boolean,
) {
    val key: String get() = "$protocol $src $dst"
}

enum class Direction { Outgoing, Incoming, Local, Router }

object Conns {
    /** `192.168.88.10:51234`, `[2a00::1]:443`, `2a00::1` or `10.0.0.1`. */
    fun endpoint(text: String?): Endpoint? {
        if (text.isNullOrBlank()) return null
        val t = text.trim()
        if (t.startsWith("[")) {
            val end = t.indexOf(']')
            if (end > 0) return Endpoint(t.substring(1, end), t.substring(end + 1).removePrefix(":").toIntOrNull())
        }
        val colons = t.count { it == ':' }
        if (colons == 1) return Endpoint(t.substringBefore(':'), t.substringAfter(':').toIntOrNull())
        return Endpoint(t, null)
    }

    fun parse(r: Map<String, String>): Connection? {
        val src = endpoint(r["src-address"]) ?: return null
        val dst = endpoint(r["dst-address"]) ?: return null
        val dstnat = RouterOs.parseBool(r["dstnat"])
        return Connection(
            protocol = r["protocol"].orEmpty().ifBlank { "?" },
            src = src, dst = dst,
            replySrc = if (dstnat) endpoint(r["reply-src-address"]) else null,
            tcpState = r["tcp-state"].orEmpty(),
            origBytes = RouterOs.parseLong(r["orig-bytes"]),
            replBytes = RouterOs.parseLong(r["repl-bytes"]),
            origBps = r["orig-rate"]?.let { RouterOs.parseRate(it)?.toDouble() },
            replBps = r["repl-rate"]?.let { RouterOs.parseRate(it)?.toDouble() },
            dstnat = dstnat,
        )
    }

    fun classify(c: Connection, lan: Subnets, routerIps: Set<String>): Direction = when {
        c.src.ip in routerIps -> Direction.Router
        lan.contains(c.src.ip) -> if (lan.contains(c.dst.ip) || c.dst.ip in routerIps) Direction.Local else Direction.Outgoing
        else -> Direction.Incoming
    }

    private val wellKnown = mapOf(
        20 to "FTP data", 21 to "FTP", 22 to "SSH", 23 to "Telnet", 25 to "SMTP", 53 to "DNS", 67 to "DHCP", 68 to "DHCP",
        80 to "HTTP", 110 to "POP3", 123 to "NTP", 143 to "IMAP", 443 to "HTTPS", 445 to "SMB", 465 to "SMTPS",
        500 to "IPsec", 587 to "SMTP", 853 to "DNS over TLS", 993 to "IMAPS", 995 to "POP3S", 1194 to "OpenVPN",
        1883 to "MQTT", 1900 to "UPnP", 3074 to "Xbox Live", 3389 to "Remote Desktop", 3478 to "STUN (calls)",
        3479 to "STUN (calls)", 4500 to "IPsec NAT-T", 5060 to "SIP", 5222 to "XMPP / chat", 5223 to "Apple push",
        5228 to "Google push", 5353 to "mDNS", 8080 to "HTTP alt", 8291 to "WinBox", 8443 to "HTTPS alt",
        8728 to "RouterOS API", 8729 to "RouterOS API-SSL", 51820 to "WireGuard", 19302 to "Google Meet / STUN",
    )

    /** A friendly service name for a destination port (QUIC is HTTPS over UDP 443). */
    fun service(protocol: String, port: Int?): String {
        if (port == null) return protocol.uppercase()
        if (protocol == "udp" && port == 443) return "QUIC (HTTPS)"
        return wellKnown[port] ?: "${protocol.uppercase()} $port"
    }

    private val orgs = listOf(
        "1e100.net" to "Google", "google" to "Google", "youtube" to "YouTube", "googlevideo" to "YouTube", "gstatic" to "Google",
        "facebook" to "Meta", "fbcdn" to "Meta", "instagram" to "Meta", "whatsapp" to "WhatsApp",
        "apple.com" to "Apple", "icloud" to "Apple", "aaplimg" to "Apple", "mzstatic" to "Apple",
        "microsoft" to "Microsoft", "msedge" to "Microsoft", "azure" to "Microsoft", "windows" to "Microsoft", "live.com" to "Microsoft", "office" to "Microsoft",
        "amazonaws" to "Amazon AWS", "cloudfront" to "Amazon CloudFront", "amazon" to "Amazon",
        "akamai" to "Akamai CDN", "cloudflare" to "Cloudflare", "fastly" to "Fastly CDN",
        "netflix" to "Netflix", "nflx" to "Netflix", "spotify" to "Spotify", "tiktok" to "TikTok", "byteoversea" to "TikTok",
        "twitter" to "X (Twitter)", "twimg" to "X (Twitter)", "telegram" to "Telegram", "discord" to "Discord",
        "steam" to "Steam", "valve" to "Steam", "playstation" to "PlayStation", "xboxlive" to "Xbox",
        "mikrotik" to "MikroTik", "openai" to "OpenAI", "anthropic" to "Anthropic", "zoom" to "Zoom",
    )

    /** Company behind a host name, when it is a well-known one. */
    fun organization(host: String?): String? {
        val h = host?.lowercase() ?: return null
        return orgs.firstOrNull { h.contains(it.first) }?.second
    }

    /**
     * Address → the name a device asked for, from the router's DNS cache. CNAME chains are followed
     * back, so a CDN address shows as `www.netflix.com`, not the CDN's internal name.
     * Handles v7 rows (`name`, `type`, `data`) and v6 rows (`name`, `address`).
     */
    fun dnsNames(rows: List<Map<String, String>>): Map<String, String> {
        val cnameParent = HashMap<String, String>()   // target -> name that pointed to it
        val addr = ArrayList<Pair<String, String>>()  // ip -> name
        for (r in rows) {
            val name = r["name"]?.trimEnd('.') ?: continue
            val type = r["type"].orEmpty()
            val data = r["data"]?.trimEnd('.') ?: r["address"]
            if (data.isNullOrBlank()) continue
            when {
                type == "CNAME" -> cnameParent[data.lowercase()] = name
                type == "A" || type == "AAAA" || (type.isEmpty() && r.containsKey("address")) -> addr += data to name
            }
        }
        val out = HashMap<String, String>()
        for ((ip, name) in addr) {
            var n = name; var guard = 0
            while (guard++ < 8) n = cnameParent[n.lowercase()] ?: break
            out.putIfAbsent(ip, n)
        }
        return out
    }
}

/** A set of CIDR subnets (IPv4 and IPv6). */
class Subnets(cidrs: Collection<String>) {
    private val nets: List<Pair<ByteArray, Int>> = cidrs.mapNotNull { c ->
        val ip = c.substringBefore('/')
        val bits = c.substringAfter('/', "").toIntOrNull()
        val b = bytes(ip) ?: return@mapNotNull null
        b to (bits ?: b.size * 8)
    }

    fun contains(ip: String): Boolean {
        val b = bytes(ip) ?: return false
        return nets.any { (net, bits) -> net.size == b.size && matches(net, b, bits) }
    }

    private fun matches(net: ByteArray, ip: ByteArray, bits: Int): Boolean {
        var left = bits; var i = 0
        while (left > 0 && i < net.size) {
            val mask = if (left >= 8) 0xFF else (0xFF shl (8 - left)) and 0xFF
            if ((net[i].toInt() and mask) != (ip[i].toInt() and mask)) return false
            left -= 8; i++
        }
        return true
    }

    companion object {
        /** Parses an IP literal without any DNS lookup. */
        fun bytes(ip: String): ByteArray? {
            val s = ip.trim()
            if (s.isEmpty() || !(s.all { it.isDigit() || it == '.' } || ':' in s)) return null
            if (':' in s && !s.all { it.isLetterOrDigit() || it == ':' || it == '.' }) return null
            return try { InetAddress.getByName(s).address } catch (_: Exception) { null }
        }
    }
}

/** Fills in per-connection speeds from byte counters when the router does not report them (RouterOS v6). */
class ConnRateTracker {
    private var lastTime = 0L
    private var last = HashMap<String, Pair<Long, Long>>()

    fun update(timeMs: Long, conns: List<Connection>): List<Connection> {
        val dt = (timeMs - lastTime) / 1000.0
        val next = HashMap<String, Pair<Long, Long>>(conns.size * 2)
        val out = conns.map { c ->
            next[c.key] = c.origBytes to c.replBytes
            if (c.origBps != null && c.replBps != null) return@map c
            val prev = last[c.key]
            if (prev == null || lastTime == 0L || dt <= 0) return@map c.copy(origBps = c.origBps ?: 0.0, replBps = c.replBps ?: 0.0)
            c.copy(
                origBps = c.origBps ?: (maxOf(0L, c.origBytes - prev.first) * 8 / dt),
                replBps = c.replBps ?: (maxOf(0L, c.replBytes - prev.second) * 8 / dt),
            )
        }
        last = next; lastTime = timeMs
        return out
    }
}

data class DestSummary(
    val ip: String,
    val port: Int?,
    val protocol: String,
    val connections: Int,
    val downBytes: Long,
    val upBytes: Long,
    val downBps: Double,
    val upBps: Double,
)

data class DeviceTraffic(
    val ip: String,
    val connections: Int,
    val downBps: Double,
    val upBps: Double,
    val downBytes: Long,
    val upBytes: Long,
    val destinations: List<DestSummary>,
)

data class IncomingSummary(
    val from: String,
    val to: Endpoint,
    val forwardedTo: Endpoint?,
    val protocol: String,
    val connections: Int,
    val inBytes: Long,
    val outBytes: Long,
    val inBps: Double,
)

object ConnSummary {
    /** Outgoing connections grouped by device and then by destination address + port, busiest first. */
    fun outgoing(conns: List<Connection>): List<DeviceTraffic> =
        conns.groupBy { it.src.ip }.map { (ip, list) ->
            val dests = list.groupBy { Triple(it.dst.ip, it.dst.port, it.protocol) }.map { (k, l) ->
                DestSummary(k.first, k.second, k.third, l.size,
                    l.sumOf { it.replBytes }, l.sumOf { it.origBytes },
                    l.sumOf { it.replBps ?: 0.0 }, l.sumOf { it.origBps ?: 0.0 })
            }.sortedWith(compareByDescending<DestSummary> { it.downBps + it.upBps }.thenByDescending { it.downBytes + it.upBytes })
            DeviceTraffic(ip, list.size, dests.sumOf { it.downBps }, dests.sumOf { it.upBps },
                dests.sumOf { it.downBytes }, dests.sumOf { it.upBytes }, dests)
        }.sortedWith(compareByDescending<DeviceTraffic> { it.downBps + it.upBps }.thenByDescending { it.connections })

    /** Connections opened from outside, grouped by source address and the port they came to. */
    fun incoming(conns: List<Connection>): List<IncomingSummary> =
        conns.groupBy { Triple(it.src.ip, it.dst.port, it.protocol) }.map { (_, l) ->
            val f = l.first()
            IncomingSummary(f.src.ip, f.dst, f.replySrc, f.protocol, l.size,
                l.sumOf { it.origBytes }, l.sumOf { it.replBytes }, l.sumOf { it.origBps ?: 0.0 })
        }.sortedWith(compareByDescending<IncomingSummary> { it.forwardedTo != null }.thenByDescending { it.inBytes + it.outBytes })
}

data class SiteTraffic(
    val ip: String,
    val ports: List<Pair<String, Int?>>,
    val devices: List<String>,
    val connections: Int,
    val downBytes: Long,
    val upBytes: Long,
    val downBps: Double,
    val upBps: Double,
)

/** Outgoing connections grouped by destination address: which devices use it, how much. */
fun ConnSummary.sites(conns: List<Connection>): List<SiteTraffic> =
    conns.groupBy { it.dst.ip }.map { (ip, l) ->
        SiteTraffic(
            ip = ip,
            ports = l.map { it.protocol to it.dst.port }.distinct(),
            devices = l.map { it.src.ip }.distinct(),
            connections = l.size,
            downBytes = l.sumOf { it.replBytes }, upBytes = l.sumOf { it.origBytes },
            downBps = l.sumOf { it.replBps ?: 0.0 }, upBps = l.sumOf { it.origBps ?: 0.0 },
        )
    }.sortedWith(compareByDescending<SiteTraffic> { it.downBps + it.upBps }.thenByDescending { it.downBytes + it.upBytes })

/** A row of a [StickyList]: the latest value, and whether it has disappeared from the data. */
data class Sticky<T>(val key: String, val item: T, val ended: Boolean)

/**
 * Keeps rows in place while their values update. A new row is added at the end (in the order the data
 * gives it, e.g. busiest first); a row that disappears stays, marked ended, for [graceMs] and then goes.
 * [resort] takes the order of the next update as-is.
 */
class StickyList<T>(private val graceMs: Long = 15_000, private val keyOf: (T) -> String) {
    private val order = ArrayList<String>()
    private val last = HashMap<String, T>()
    private val goneSince = HashMap<String, Long>()
    private var resortNext = true

    fun resort() { resortNext = true }

    fun update(nowMs: Long, items: List<T>): List<Sticky<T>> {
        val present = LinkedHashMap<String, T>()
        items.forEach { present[keyOf(it)] = it }
        if (resortNext) {
            resortNext = false
            order.clear(); last.clear(); goneSince.clear()
        }
        present.forEach { (k, v) -> if (k !in last) order += k; last[k] = v; goneSince.remove(k) }
        val it = order.iterator()
        while (it.hasNext()) {
            val k = it.next()
            if (k in present) continue
            val since = goneSince.getOrPut(k) { nowMs }
            if (nowMs - since >= graceMs) { it.remove(); last.remove(k); goneSince.remove(k) }
        }
        return order.map { k -> Sticky(k, last[k]!!, k !in present) }
    }
}
