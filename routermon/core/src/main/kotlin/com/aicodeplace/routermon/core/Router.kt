package com.aicodeplace.routermon.core

import java.io.Closeable

data class SystemInfo(
    val identity: String,
    val boardName: String,
    val model: String,
    val version: String,
    val architecture: String,
    val cpu: String,
    val cpuCount: Int,
    val cpuFrequencyMhz: Int?,
    val serial: String,
    val firmware: String,
)

data class Resource(
    val uptimeSec: Long,
    val cpuLoad: Int,
    val freeMemory: Long,
    val totalMemory: Long,
    val freeHdd: Long,
    val totalHdd: Long,
) {
    val memoryUsedPercent: Double get() = if (totalMemory > 0) 100.0 * (totalMemory - freeMemory) / totalMemory else 0.0
    val hddUsedPercent: Double get() = if (totalHdd > 0) 100.0 * (totalHdd - freeHdd) / totalHdd else 0.0
}

data class Iface(
    val name: String,
    val type: String,
    val running: Boolean,
    val disabled: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
    val rxPackets: Long,
    val txPackets: Long,
    val rxErrors: Long,
    val txErrors: Long,
    val linkDowns: Long,
    val mac: String,
    val comment: String,
)

data class HealthItem(val name: String, val value: Double, val unit: String) {
    val isTemperature: Boolean get() = unit == "°C"
}

data class Address(val address: String, val network: String, val iface: String, val disabled: Boolean, val dynamic: Boolean) {
    val ip: String get() = address.substringBefore('/')
}

data class DhcpClient(val iface: String, val status: String, val address: String, val gateway: String, val dns: String)

data class PppoeClient(val name: String, val iface: String)

data class PingResult(val ok: Boolean, val rttMs: Double?)

data class EthLink(val name: String, val status: String, val rateBps: Long?, val fullDuplex: Boolean?)

data class Lease(
    val address: String,
    val mac: String,
    val hostName: String,
    val comment: String,
    val status: String,
    val lastSeenSec: Long?,
    val dynamic: Boolean,
) {
    val displayName: String get() = comment.ifBlank { hostName }.ifBlank { mac }
}

data class WifiClient(
    val iface: String,
    val mac: String,
    val signalDbm: Int?,
    val txRate: String,
    val rxRate: String,
    val uptimeSec: Long?,
    val lastIp: String,
)

data class LogEntry(val time: String, val topics: String, val message: String)

/** Parsing for values the way RouterOS writes them. */
object RouterOs {
    private val durationToken = Regex("""(\d+(?:\.\d+)?)(ms|us|ns|w|d|h|m|s)""")
    private val clock = Regex("""(\d+):(\d{1,2}):(\d{1,2}(?:\.\d+)?)$""")

    /**
     * Seconds from a RouterOS duration: `1w2d3h4m5s`, `12ms345us`, `3d04:05:06`, `00:00:01.5`.
     * Returns null for blank or unparseable text.
     */
    fun parseDuration(text: String?): Double? {
        if (text.isNullOrBlank()) return null
        var s = text.trim()
        var total = 0.0
        var matched = false
        clock.find(s)?.let { m ->
            total += m.groupValues[1].toDouble() * 3600 + m.groupValues[2].toDouble() * 60 + m.groupValues[3].toDouble()
            s = s.substring(0, m.range.first)
            matched = true
        }
        for (m in durationToken.findAll(s)) {
            val v = m.groupValues[1].toDouble()
            total += v * when (m.groupValues[2]) {
                "w" -> 604800.0; "d" -> 86400.0; "h" -> 3600.0; "m" -> 60.0; "s" -> 1.0
                "ms" -> 1e-3; "us" -> 1e-6; else -> 1e-9
            }
            matched = true
        }
        if (!matched) return s.toDoubleOrNull()
        return total
    }

    fun parseBool(text: String?): Boolean = text == "true" || text == "yes"

    fun parseLong(text: String?): Long = text?.trim()?.toLongOrNull() ?: text?.trim()?.toDoubleOrNull()?.toLong() ?: 0L

    /** Bits per second from `1Gbps`, `100Mbps`, `2.5Gbps`, `10M`, `10Mbps`. */
    fun parseRate(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val m = Regex("""([\d.]+)\s*([kKMGT]?)""").find(text) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2]) { "k", "K" -> 1e3; "M" -> 1e6; "G" -> 1e9; "T" -> 1e12; else -> 1.0 }
        return (v * mult).toLong()
    }

    /** First integer in a signal value: `-62`, `-62@6Mbps`, `-62dBm`. */
    fun parseSignal(text: String?): Int? = text?.let { Regex("""-?\d+""").find(it)?.value?.toIntOrNull() }

    private val healthUnits = mapOf("C" to "°C", "V" to "V", "A" to "A", "W" to "W", "RPM" to "RPM", "%" to "%")

    /** RouterOS v7 returns one row per sensor (`name`, `value`, `type`); v6 one row with a field per sensor. */
    fun parseHealth(rows: List<Map<String, String>>): List<HealthItem> {
        if (rows.isEmpty()) return emptyList()
        if (rows.all { it.containsKey("name") && it.containsKey("value") }) {
            return rows.mapNotNull { r ->
                val v = r["value"]?.toDoubleOrNull() ?: return@mapNotNull null
                HealthItem(r["name"]!!, v, healthUnits[r["type"]] ?: r["type"].orEmpty())
            }
        }
        return rows.first().mapNotNull { (k, raw) ->
            if (k.startsWith(".")) return@mapNotNull null
            val v = raw.toDoubleOrNull() ?: return@mapNotNull null
            val unit = when {
                "temperature" in k -> "°C"
                "voltage" in k -> "V"
                "current" in k -> "A"
                "power" in k -> "W"
                "speed" in k -> "RPM"
                else -> ""
            }
            HealthItem(k, v, unit)
        }
    }

    /**
     * Which interface carries the internet: the interface of the active default route.
     * v7 writes `immediate-gw=192.168.1.1%ether1`, v6 `gateway-status=192.168.1.1 reachable via  ether1`,
     * and a PPPoE route's gateway is the interface name itself. Falls back to the PPPoE or DHCP client.
     */
    fun detectWan(
        routes: List<Map<String, String>>,
        ifaceNames: Set<String>,
        dhcpClients: List<DhcpClient>,
        pppoe: List<PppoeClient>,
    ): String? {
        val defaults = routes.filter { it["dst-address"] == "0.0.0.0/0" && !parseBool(it["disabled"]) }
            .sortedWith(compareByDescending<Map<String, String>> { parseBool(it["active"]) }
                .thenBy { it["distance"]?.toIntOrNull() ?: 255 })
        for (r in defaults) {
            fromGateway(r["immediate-gw"], ifaceNames)?.let { return it }
            r["gateway-status"]?.let { gs ->
                for (part in gs.split(',')) {
                    val via = part.substringAfter(" via ", "").trim().split(Regex("\\s+")).firstOrNull()
                    if (!via.isNullOrEmpty() && via in ifaceNames) return via
                    val first = part.trim().split(Regex("\\s+")).firstOrNull()
                    if (first != null && first in ifaceNames) return first
                }
            }
            fromGateway(r["gateway"], ifaceNames)?.let { return it }
        }
        pppoe.firstOrNull()?.let { return it.name }
        dhcpClients.firstOrNull { it.status == "bound" }?.let { return it.iface }
        return dhcpClients.firstOrNull()?.iface
    }

    private fun fromGateway(gw: String?, names: Set<String>): String? {
        if (gw.isNullOrBlank()) return null
        for (g in gw.split(',')) {
            val t = g.trim()
            if (t in names) return t
            val after = t.substringAfter('%', "")
            if (after.isNotEmpty() && after in names) return after
        }
        return null
    }

    /** True for addresses that are not reachable from the internet (private, CGNAT, link-local). */
    fun isPrivateIpv4(ip: String): Boolean {
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || p[0] == 127 ||
            (p[0] == 172 && p[1] in 16..31) ||
            (p[0] == 192 && p[1] == 168) ||
            (p[0] == 100 && p[1] in 64..127) ||
            (p[0] == 169 && p[1] == 254)
    }
}

/**
 * High-level access to one router. Commands that need a package the router does not have
 * (wireless, wifi, health…) return empty results and are not tried again.
 */
class RouterClient(
    host: String,
    port: Int,
    private val user: String,
    private val password: String,
    timeoutMs: Int = 6000,
) : Closeable {
    private val api = ApiConnection(host, port, timeoutMs)
    private val unsupported = HashSet<String>()

    val isOpen: Boolean get() = api.isOpen

    fun open() {
        api.connect()
        try { api.login(user, password) } catch (e: Exception) { api.close(); throw e }
    }

    override fun close() = api.close()

    private fun optional(cmd: String, attrs: Map<String, String> = emptyMap(), queries: List<String> = emptyList()): List<Map<String, String>> {
        if (cmd in unsupported) return emptyList()
        return try {
            api.print(cmd, attrs, queries)
        } catch (e: ApiException) {
            if (e.fatal) throw e
            val m = e.message.orEmpty()
            if (m.contains("no such command", true) || m.contains("not enough permissions", true)) unsupported += cmd
            emptyList()
        }
    }

    fun systemInfo(): SystemInfo {
        val identity = api.print("/system/identity/print").firstOrNull()?.get("name").orEmpty()
        val res = api.print("/system/resource/print").firstOrNull().orEmpty()
        val rb = optional("/system/routerboard/print").firstOrNull().orEmpty()
        return SystemInfo(
            identity = identity,
            boardName = res["board-name"].orEmpty(),
            model = rb["model"].orEmpty().ifBlank { res["board-name"].orEmpty() },
            version = res["version"].orEmpty(),
            architecture = res["architecture-name"].orEmpty(),
            cpu = res["cpu"].orEmpty(),
            cpuCount = res["cpu-count"]?.toIntOrNull() ?: 1,
            cpuFrequencyMhz = res["cpu-frequency"]?.toIntOrNull(),
            serial = rb["serial-number"].orEmpty(),
            firmware = rb["current-firmware"].orEmpty(),
        )
    }

    fun resource(): Resource {
        val r = api.print("/system/resource/print", mapOf(".proplist" to "uptime,cpu-load,free-memory,total-memory,free-hdd-space,total-hdd-space")).firstOrNull().orEmpty()
        return Resource(
            uptimeSec = RouterOs.parseDuration(r["uptime"])?.toLong() ?: 0,
            cpuLoad = r["cpu-load"]?.toIntOrNull() ?: 0,
            freeMemory = RouterOs.parseLong(r["free-memory"]),
            totalMemory = RouterOs.parseLong(r["total-memory"]),
            freeHdd = RouterOs.parseLong(r["free-hdd-space"]),
            totalHdd = RouterOs.parseLong(r["total-hdd-space"]),
        )
    }

    fun interfaces(): List<Iface> = api.print(
        "/interface/print",
        mapOf(".proplist" to "name,type,running,disabled,rx-byte,tx-byte,rx-packet,tx-packet,rx-error,tx-error,link-downs,mac-address,comment"),
    ).map { r ->
        Iface(
            name = r["name"].orEmpty(), type = r["type"].orEmpty(),
            running = RouterOs.parseBool(r["running"]), disabled = RouterOs.parseBool(r["disabled"]),
            rxBytes = RouterOs.parseLong(r["rx-byte"]), txBytes = RouterOs.parseLong(r["tx-byte"]),
            rxPackets = RouterOs.parseLong(r["rx-packet"]), txPackets = RouterOs.parseLong(r["tx-packet"]),
            rxErrors = RouterOs.parseLong(r["rx-error"]), txErrors = RouterOs.parseLong(r["tx-error"]),
            linkDowns = RouterOs.parseLong(r["link-downs"]),
            mac = r["mac-address"].orEmpty(), comment = r["comment"].orEmpty(),
        )
    }

    fun health(): List<HealthItem> = RouterOs.parseHealth(optional("/system/health/print"))

    fun routes(): List<Map<String, String>> = optional("/ip/route/print", queries = listOf("dst-address=0.0.0.0/0"))

    fun addresses(): List<Address> = api.print("/ip/address/print").map {
        Address(it["address"].orEmpty(), it["network"].orEmpty(), it["interface"].orEmpty(),
            RouterOs.parseBool(it["disabled"]), RouterOs.parseBool(it["dynamic"]))
    }

    fun dhcpClients(): List<DhcpClient> = optional("/ip/dhcp-client/print").map {
        DhcpClient(it["interface"].orEmpty(), it["status"].orEmpty(), it["address"].orEmpty(), it["gateway"].orEmpty(), it["primary-dns"].orEmpty())
    }

    fun pppoeClients(): List<PppoeClient> = optional("/interface/pppoe-client/print").map {
        PppoeClient(it["name"].orEmpty(), it["interface"].orEmpty())
    }

    /** The public address RouterOS learned through IP → Cloud (only when DDNS or "update time" is on). */
    fun cloudPublicIp(): String? = optional("/ip/cloud/print").firstOrNull()?.get("public-address")?.takeIf { it.isNotBlank() }

    /** One ping from the router itself (so the result is the router's internet latency). */
    fun ping(target: String): PingResult {
        val rows = try { api.print("/ping", mapOf("address" to target, "count" to "1")) } catch (e: ApiException) {
            if (e.fatal) throw e
            return PingResult(false, null)
        }
        val r = rows.lastOrNull() ?: return PingResult(false, null)
        val received = r["received"]?.toIntOrNull() ?: 0
        val rtt = RouterOs.parseDuration(r["time"] ?: r["avg-rtt"])?.times(1000)
        return PingResult(received > 0 && r["status"] == null, if (received > 0) rtt else null)
    }

    fun ethernetLink(name: String): EthLink? {
        val r = optional("/interface/ethernet/monitor", mapOf("numbers" to name, "once" to "")).firstOrNull() ?: return null
        return EthLink(name, r["status"].orEmpty(), RouterOs.parseRate(r["rate"]),
            r["full-duplex"]?.let { RouterOs.parseBool(it) })
    }

    fun leases(): List<Lease> = optional("/ip/dhcp-server/lease/print").map {
        Lease(
            address = it["active-address"].orEmpty().ifBlank { it["address"].orEmpty() },
            mac = it["active-mac-address"].orEmpty().ifBlank { it["mac-address"].orEmpty() },
            hostName = it["host-name"].orEmpty(), comment = it["comment"].orEmpty(),
            status = it["status"].orEmpty(),
            lastSeenSec = RouterOs.parseDuration(it["last-seen"])?.toLong(),
            dynamic = RouterOs.parseBool(it["dynamic"]),
        )
    }

    /** Wi-Fi clients from the old `wireless` package, the v7 `wifi` package and CAPsMAN, whichever exist. */
    fun wifiClients(): List<WifiClient> {
        val out = ArrayList<WifiClient>()
        for (cmd in listOf("/interface/wireless/registration-table/print", "/interface/wifi/registration-table/print", "/caps-man/registration-table/print")) {
            optional(cmd).forEach {
                out += WifiClient(
                    iface = it["interface"].orEmpty(), mac = it["mac-address"].orEmpty(),
                    signalDbm = RouterOs.parseSignal(it["signal"] ?: it["signal-strength"] ?: it["rx-signal"]),
                    txRate = it["tx-rate"].orEmpty(), rxRate = it["rx-rate"].orEmpty(),
                    uptimeSec = RouterOs.parseDuration(it["uptime"])?.toLong(),
                    lastIp = it["last-ip"].orEmpty(),
                )
            }
        }
        return out
    }

    /** Number of tracked connections (firewall connection tracking). */
    fun connectionCount(): Long? {
        val cmd = "/ip/firewall/connection/print"
        if (cmd in unsupported) return null
        return try {
            api.call(cmd, mapOf("count-only" to "")).done["ret"]?.toLongOrNull()
        } catch (e: ApiException) {
            if (e.fatal) throw e
            unsupported += cmd; null
        }
    }

    private val connProps = "protocol,src-address,dst-address,reply-src-address,tcp-state,orig-bytes,repl-bytes,orig-rate,repl-rate,dstnat"
    private var connProplist = true

    /** All tracked connections (IPv4, plus IPv6 if the router has it). */
    fun connections(): List<Connection> {
        val out = ArrayList<Connection>()
        for (cmd in listOf("/ip/firewall/connection/print", "/ipv6/firewall/connection/print")) {
            if (cmd in unsupported) continue
            val rows = try {
                api.print(cmd, if (connProplist) mapOf(".proplist" to connProps) else emptyMap())
            } catch (e: ApiException) {
                if (e.fatal) throw e
                val m = e.message.orEmpty()
                if (connProplist && !m.contains("no such command", true)) {
                    // An old RouterOS that rejects unknown names in .proplist: ask for everything instead.
                    connProplist = false
                    optional(cmd)
                } else { unsupported += cmd; emptyList() }
            }
            rows.mapNotNullTo(out) { Conns.parse(it) }
        }
        return out
    }

    /** Address → name from the router's DNS cache (only filled if devices use the router as DNS server). */
    fun dnsNames(): Map<String, String> {
        val rows = optional("/ip/dns/cache/all/print").ifEmpty { optional("/ip/dns/cache/print") }
        return Conns.dnsNames(rows)
    }

    fun ipv6Addresses(): List<Address> = optional("/ipv6/address/print").map {
        Address(it["address"].orEmpty(), "", it["interface"].orEmpty(), RouterOs.parseBool(it["disabled"]), RouterOs.parseBool(it["dynamic"]))
    }

    fun logs(limit: Int = 200): List<LogEntry> = optional("/log/print").takeLast(limit).map {
        LogEntry(it["time"].orEmpty(), it["topics"].orEmpty(), it["message"].orEmpty())
    }.reversed()
}
