package com.aicodeplace.routermon.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.security.MessageDigest

/** A tiny RouterOS API server on localhost that answers from [handler]. */
class FakeRouter(private val handler: (List<String>) -> List<List<String>>) : AutoCloseable {
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort
    val received = java.util.concurrent.CopyOnWriteArrayList<List<String>>()

    init {
        Thread {
            try {
                server.accept().use { s ->
                    val input = s.getInputStream().buffered()
                    val out = s.getOutputStream().buffered()
                    while (true) {
                        val sentence = ApiConnection.readSentenceFrom(input) ?: break
                        received += sentence
                        for (reply in handler(sentence)) ApiConnection.writeSentenceTo(out, reply)
                    }
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }
    }

    override fun close() = server.close()
}

private fun re(vararg kv: Pair<String, String>) = listOf("!re") + kv.map { "=${it.first}=${it.second}" }
private val done = listOf("!done")

class RouterTest {
    private var fake: FakeRouter? = null

    @After fun tearDown() { fake?.close() }

    private fun routerV7(): FakeRouter = FakeRouter { s ->
        val attrs = ApiConnection.attributes(s)
        when (s[0]) {
            "/login" -> if (attrs["name"] == "admin" && attrs["password"] == "secret") listOf(done)
                else listOf(listOf("!trap", "=message=invalid user name or password (6)"), done)
            "/system/identity/print" -> listOf(re("name" to "Home-hAP"), done)
            "/system/resource/print" -> listOf(re(
                "uptime" to "1w2d3h4m5s", "cpu-load" to "7", "free-memory" to "200000000", "total-memory" to "1000000000",
                "free-hdd-space" to "10", "total-hdd-space" to "40", "version" to "7.16.1 (stable)", "board-name" to "hAP ax^3",
                "architecture-name" to "arm64", "cpu" to "ARM64", "cpu-count" to "4", "cpu-frequency" to "864"), done)
            "/system/routerboard/print" -> listOf(re("model" to "C53UiG+5HPaxD2HPaxD", "serial-number" to "HE1234", "current-firmware" to "7.16.1"), done)
            "/interface/print" -> listOf(
                re("name" to "ether1", "type" to "ether", "running" to "true", "disabled" to "false", "rx-byte" to "1000", "tx-byte" to "500"),
                re("name" to "bridge", "type" to "bridge", "running" to "true", "disabled" to "false", "rx-byte" to "42", "tx-byte" to "43"),
                done)
            "/system/health/print" -> listOf(
                re("name" to "cpu-temperature", "value" to "52", "type" to "C"),
                re("name" to "voltage", "value" to "24.1", "type" to "V"), done)
            "/interface/wireless/registration-table/print" -> listOf(listOf("!trap", "=message=no such command prefix"), done)
            "/interface/wifi/registration-table/print" -> listOf(
                re("interface" to "wifi1", "mac-address" to "AA:BB:CC:00:11:22", "signal" to "-61", "tx-rate" to "1.2Gbps", "uptime" to "1h2m"), done)
            "/ip/firewall/connection/print" -> listOf(listOf("!done", "=ret=345"))
            "/ping" -> if (attrs["address"] == "1.1.1.1") listOf(re("seq" to "0", "host" to "1.1.1.1", "time" to "12ms345us", "sent" to "1", "received" to "1", "packet-loss" to "0"), done)
                else listOf(re("seq" to "0", "host" to attrs["address"].orEmpty(), "status" to "timeout", "sent" to "1", "received" to "0", "packet-loss" to "100"), done)
            "/interface/ethernet/monitor" -> listOf(re("name" to "ether1", "status" to "link-ok", "rate" to "1Gbps", "full-duplex" to "true"), done)
            else -> listOf(done)
        }
    }

    private fun client(f: FakeRouter, pass: String = "secret") = RouterClient("127.0.0.1", f.port, "admin", pass, 3000)

    @Test fun lengthEncodingRoundTrips() {
        for (len in listOf(0, 1, 0x7F, 0x80, 0x3FFF, 0x4000, 0x1FFFFF, 0x200000, 0xFFFFFFF, 0x10000000)) {
            val bytes = ApiConnection.encodeLength(len)
            val expected = when { len < 0x80 -> 1; len < 0x4000 -> 2; len < 0x200000 -> 3; len < 0x10000000 -> 4; else -> 5 }
            assertEquals("bytes for $len", expected, bytes.size)
            assertEquals(len, ApiConnection.decodeLength(ByteArrayInputStream(bytes)))
        }
    }

    @Test fun sentenceRoundTripsWithLongWord() {
        val out = ByteArrayOutputStream()
        val long = "=comment=" + "x".repeat(300)
        ApiConnection.writeSentenceTo(out, listOf("!re", long, "=name=ether1"))
        val back = ApiConnection.readSentenceFrom(ByteArrayInputStream(out.toByteArray()))!!
        assertEquals(listOf("!re", long, "=name=ether1"), back)
        assertEquals("x".repeat(300), ApiConnection.attributes(back)["comment"])
    }

    @Test fun attributeValuesMayContainEquals() {
        assertEquals("a=b=c", ApiConnection.attributes(listOf("!re", "=comment=a=b=c"))["comment"])
    }

    @Test fun loginAndReadEverything() {
        val f = routerV7().also { fake = it }
        client(f).use { c ->
            c.open()
            val info = c.systemInfo()
            assertEquals("Home-hAP", info.identity)
            assertEquals("C53UiG+5HPaxD2HPaxD", info.model)
            assertEquals(4, info.cpuCount)

            val r = c.resource()
            assertEquals(7, r.cpuLoad)
            assertEquals(1 * 604800L + 2 * 86400 + 3 * 3600 + 4 * 60 + 5, r.uptimeSec)
            assertEquals(80.0, r.memoryUsedPercent, 0.01)

            val ifs = c.interfaces()
            assertEquals(listOf("ether1", "bridge"), ifs.map { it.name })
            assertEquals(1000L, ifs[0].rxBytes)
            assertTrue(ifs[0].running)

            val health = c.health()
            assertEquals(52.0, health.first { it.isTemperature }.value, 0.0)
            assertEquals("V", health.first { it.name == "voltage" }.unit)

            val wifi = c.wifiClients()
            assertEquals(1, wifi.size)
            assertEquals(-61, wifi[0].signalDbm)
            assertEquals(3720L, wifi[0].uptimeSec)

            assertEquals(345L, c.connectionCount())

            val ping = c.ping("1.1.1.1")
            assertTrue(ping.ok)
            assertEquals(12.345, ping.rttMs!!, 0.001)
            val lost = c.ping("10.9.9.9")
            assertFalse(lost.ok)
            assertNull(lost.rttMs)

            val eth = c.ethernetLink("ether1")!!
            assertEquals(1_000_000_000L, eth.rateBps)
            assertEquals(true, eth.fullDuplex)

            // The wireless package is missing: it is asked once, then remembered as unsupported.
            c.wifiClients()
            assertEquals(1, f.received.count { it[0] == "/interface/wireless/registration-table/print" })
        }
        val iface = f.received.first { it[0] == "/interface/print" }
        assertTrue(iface.any { it.startsWith("=.proplist=") && "rx-byte" in it })
    }

    @Test fun wrongPasswordGivesClearMessage() {
        val f = routerV7().also { fake = it }
        try {
            client(f, "nope").open()
            fail("expected a login error")
        } catch (e: ApiException) {
            assertEquals("Wrong username or password", e.message)
        }
    }

    @Test fun oldChallengeLogin() {
        val challenge = "0123456789abcdef0123456789abcdef"
        val md5 = MessageDigest.getInstance("MD5")
        md5.update(0); md5.update("secret".toByteArray())
        md5.update(ByteArray(16) { challenge.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        val expected = "00" + md5.digest().joinToString("") { "%02x".format(it) }
        val f = FakeRouter { s ->
            val a = ApiConnection.attributes(s)
            when {
                s[0] == "/login" && a.containsKey("password") -> listOf(listOf("!done", "=ret=$challenge"))
                s[0] == "/login" && a["response"] == expected -> listOf(done)
                s[0] == "/login" -> listOf(listOf("!trap", "=message=cannot log in"), done)
                else -> listOf(done)
            }
        }.also { fake = it }
        client(f).use { it.open() }
        assertEquals(2, f.received.count { it[0] == "/login" })
    }

    @Test fun fatalClosesConnection() {
        val f = FakeRouter { s -> if (s[0] == "/quit") listOf(listOf("!fatal", "session terminated on request")) else listOf(done) }.also { fake = it }
        val c = ApiConnection("127.0.0.1", f.port, 3000)
        c.connect()
        try { c.call("/quit"); fail() } catch (e: ApiException) { assertTrue(e.fatal) }
        assertFalse(c.isOpen)
    }

    @Test fun durations() {
        assertEquals(5.0, RouterOs.parseDuration("5s")!!, 1e-9)
        assertEquals(0.012345, RouterOs.parseDuration("12ms345us")!!, 1e-9)
        assertEquals(3 * 86400.0 + 4 * 3600 + 5 * 60 + 6, RouterOs.parseDuration("3d04:05:06")!!, 1e-9)
        assertEquals(1.5, RouterOs.parseDuration("00:00:01.5")!!, 1e-9)
        assertEquals(2 * 604800.0 + 3 * 3600, RouterOs.parseDuration("2w3h")!!, 1e-9)
        assertEquals(90.0, RouterOs.parseDuration("1m30s")!!, 1e-9)
        assertNull(RouterOs.parseDuration(""))
    }

    @Test fun ratesAndSignals() {
        assertEquals(2_500_000_000L, RouterOs.parseRate("2.5Gbps"))
        assertEquals(100_000_000L, RouterOs.parseRate("100Mbps"))
        assertEquals(-62, RouterOs.parseSignal("-62@6Mbps"))
        assertNull(RouterOs.parseRate(null))
    }

    @Test fun healthV6SingleRow() {
        val h = RouterOs.parseHealth(listOf(mapOf("voltage" to "23.9", "temperature" to "41", "state" to "ok")))
        assertEquals(2, h.size)
        assertEquals("°C", h.first { it.name == "temperature" }.unit)
    }

    @Test fun wanDetection() {
        val names = setOf("ether1", "ether2", "bridge", "pppoe-out1", "lte1")
        // v7 dhcp default route
        assertEquals("ether1", RouterOs.detectWan(listOf(mapOf("dst-address" to "0.0.0.0/0", "gateway" to "192.168.100.1", "immediate-gw" to "192.168.100.1%ether1", "active" to "true")), names, emptyList(), emptyList()))
        // v6 gateway-status
        assertEquals("ether2", RouterOs.detectWan(listOf(mapOf("dst-address" to "0.0.0.0/0", "gateway" to "10.0.0.1", "gateway-status" to "10.0.0.1 reachable via  ether2", "active" to "true")), names, emptyList(), emptyList()))
        // PPPoE: gateway is the interface itself
        assertEquals("pppoe-out1", RouterOs.detectWan(listOf(mapOf("dst-address" to "0.0.0.0/0", "gateway" to "pppoe-out1", "active" to "true")), names, emptyList(), emptyList()))
        // active route wins over an inactive backup with a lower distance
        assertEquals("lte1", RouterOs.detectWan(listOf(
            mapOf("dst-address" to "0.0.0.0/0", "immediate-gw" to "1.1.1.1%ether1", "distance" to "1", "active" to "false"),
            mapOf("dst-address" to "0.0.0.0/0", "gateway" to "lte1", "distance" to "2", "active" to "true"),
        ), names, emptyList(), emptyList()))
        // no route: fall back to the DHCP client
        assertEquals("ether1", RouterOs.detectWan(emptyList(), names, listOf(DhcpClient("ether1", "bound", "", "", "")), emptyList()))
        assertNull(RouterOs.detectWan(emptyList(), names, emptyList(), emptyList()))
    }

    @Test fun privateAddresses() {
        assertTrue(RouterOs.isPrivateIpv4("100.72.1.2"))
        assertTrue(RouterOs.isPrivateIpv4("192.168.88.1"))
        assertFalse(RouterOs.isPrivateIpv4("85.12.3.4"))
    }

    @Test fun rateTracker() {
        val t = RateTracker()
        assertTrue(t.update(1000, mapOf("ether1" to (0L to 0L))).isEmpty())
        val r = t.update(3000, mapOf("ether1" to (2_000_000L to 500_000L)))["ether1"]!!
        assertEquals(8_000_000.0, r.rxBps, 0.1)   // 2 MB in 2 s = 8 Mbit/s
        assertEquals(2_000_000.0, r.txBps, 0.1)
        // counter reset (reboot) gives no sample instead of a huge negative one
        assertTrue(t.update(5000, mapOf("ether1" to (10L to 10L))).isEmpty())
    }

    @Test fun seriesRingBuffer() {
        val s = Series(3)
        for (i in 1..5) s.add(i * 1000L, i.toFloat())
        val p = s.snapshot()
        assertEquals(listOf(3f, 4f, 5f), p.values.toList())
        assertEquals(listOf(4f, 5f), s.snapshot(sinceMs = 4000).values.toList())
        assertEquals(5f, s.last())
    }

    @Test fun formatting() {
        assertEquals("12.4 Mbps", Format.bitsPerSecond(12_400_000.0))
        assertEquals("1.02 Gbps", Format.bitsPerSecond(1_020_000_000.0))
        assertEquals("850 kbps", Format.bitsPerSecond(850_000.0))
        assertEquals("1.5G", Format.bitsShort(1.5e9))
        assertEquals("20M", Format.bitsShort(20e6))
        assertEquals(200.0, Format.niceMax(180.0), 0.0)
        assertEquals(250.0, Format.niceMax(210.0), 0.0)
        assertEquals("3h 05m", Format.duration(3 * 3600 + 5 * 60))
        assertEquals("2.00 GB", Format.bytes(2_000_000_000))
    }
}

class ConnectionsTest {
    @Test fun endpoints() {
        assertEquals(Endpoint("192.168.88.10", 51234), Conns.endpoint("192.168.88.10:51234"))
        assertEquals(Endpoint("2a00:1450::e", 443), Conns.endpoint("[2a00:1450::e]:443"))
        assertEquals(Endpoint("2a00:1450::e", null), Conns.endpoint("2a00:1450::e"))
        assertEquals(Endpoint("10.0.0.1", null), Conns.endpoint("10.0.0.1"))
    }

    @Test fun subnets() {
        val s = Subnets(listOf("192.168.88.1/24", "2a02:1:2:3::1/64"))
        assertTrue(s.contains("192.168.88.200"))
        assertFalse(s.contains("192.168.89.1"))
        assertTrue(s.contains("2a02:1:2:3:abcd::5"))
        assertFalse(s.contains("2a02:1:2:4::5"))
        assertFalse(s.contains("not-an-ip"))
    }

    private fun conn(src: String, dst: String, proto: String = "tcp", orig: Long = 0, repl: Long = 0,
                     origRate: String? = null, replRate: String? = null, dstnat: Boolean = false, replySrc: String? = null) =
        Conns.parse(buildMap {
            put("protocol", proto); put("src-address", src); put("dst-address", dst)
            put("orig-bytes", orig.toString()); put("repl-bytes", repl.toString())
            origRate?.let { put("orig-rate", it) }; replRate?.let { put("repl-rate", it) }
            if (dstnat) put("dstnat", "true"); replySrc?.let { put("reply-src-address", it) }
        })!!

    @Test fun classifyDirections() {
        val lan = Subnets(listOf("192.168.88.1/24"))
        val router = setOf("192.168.88.1", "85.1.2.3")
        assertEquals(Direction.Outgoing, Conns.classify(conn("192.168.88.10:5000", "142.250.1.1:443"), lan, router))
        assertEquals(Direction.Local, Conns.classify(conn("192.168.88.10:5000", "192.168.88.1:53", "udp"), lan, router))
        assertEquals(Direction.Router, Conns.classify(conn("85.1.2.3:4000", "1.1.1.1:53", "udp"), lan, router))
        assertEquals(Direction.Incoming, Conns.classify(conn("203.0.113.5:6000", "85.1.2.3:8080", dstnat = true, replySrc = "192.168.88.20:80"), lan, router))
    }

    @Test fun summaries() {
        val cs = listOf(
            conn("192.168.88.10:1", "142.250.1.1:443", orig = 1000, repl = 50_000, origRate = "10kbps", replRate = "5.2Mbps"),
            conn("192.168.88.10:2", "142.250.1.1:443", orig = 1000, repl = 50_000, origRate = "0bps", replRate = "1Mbps"),
            conn("192.168.88.10:3", "1.1.1.1:443", "udp", orig = 10, repl = 10),
            conn("192.168.88.11:1", "17.1.1.1:5223"),
        )
        val out = ConnSummary.outgoing(cs)
        assertEquals("192.168.88.10", out[0].ip)
        assertEquals(3, out[0].connections)
        assertEquals(6_200_000.0, out[0].downBps, 1.0)
        assertEquals("142.250.1.1", out[0].destinations[0].ip)
        assertEquals(2, out[0].destinations[0].connections)
        assertEquals(100_000L, out[0].destinations[0].downBytes)

        val inc = ConnSummary.incoming(listOf(conn("203.0.113.5:6000", "85.1.2.3:8080", dstnat = true, replySrc = "192.168.88.20:80")))
        assertEquals(Endpoint("192.168.88.20", 80), inc[0].forwardedTo)
    }

    @Test fun rateFallbackFromBytes() {
        val t = ConnRateTracker()
        t.update(1000, listOf(conn("192.168.88.10:1", "1.2.3.4:443", orig = 0, repl = 0)))
        val r = t.update(2000, listOf(conn("192.168.88.10:1", "1.2.3.4:443", orig = 1000, repl = 125_000)))[0]
        assertEquals(1_000_000.0, r.replBps!!, 0.1)
        assertEquals(8_000.0, r.origBps!!, 0.1)
    }

    @Test fun dnsCacheFollowsCnames() {
        val names = Conns.dnsNames(listOf(
            mapOf("name" to "www.netflix.com", "type" to "CNAME", "data" to "www.dradis.netflix.com"),
            mapOf("name" to "www.dradis.netflix.com", "type" to "CNAME", "data" to "edge-1.nflxvideo.net"),
            mapOf("name" to "edge-1.nflxvideo.net", "type" to "A", "data" to "45.57.1.1"),
            mapOf("name" to "example.org", "address" to "93.184.216.34"),   // RouterOS v6
        ))
        assertEquals("www.netflix.com", names["45.57.1.1"])
        assertEquals("example.org", names["93.184.216.34"])
    }

    @Test fun servicesAndOrgs() {
        assertEquals("HTTPS", Conns.service("tcp", 443))
        assertEquals("QUIC (HTTPS)", Conns.service("udp", 443))
        assertEquals("TCP 9999", Conns.service("tcp", 9999))
        assertEquals("Google", Conns.organization("lhr25s34-in-f14.1e100.net"))
        assertEquals(null, Conns.organization("example.org"))
    }

    @Test fun clientReadsConnectionsAndDns() {
        val f = FakeRouter { s ->
            when (s[0]) {
                "/login" -> listOf(listOf("!done"))
                "/ip/firewall/connection/print" -> listOf(
                    listOf("!re", "=protocol=tcp", "=src-address=192.168.88.10:5000", "=dst-address=142.250.1.1:443", "=orig-bytes=10", "=repl-bytes=20"),
                    listOf("!done"))
                "/ipv6/firewall/connection/print" -> listOf(listOf("!trap", "=message=no such command prefix"), listOf("!done"))
                "/ip/dns/cache/all/print" -> listOf(listOf("!re", "=name=google.com", "=type=A", "=data=142.250.1.1"), listOf("!done"))
                else -> listOf(listOf("!done"))
            }
        }
        f.use {
            RouterClient("127.0.0.1", f.port, "a", "b", 3000).use { c ->
                c.open()
                val cs = c.connections()
                assertEquals(1, cs.size)
                assertEquals(20L, cs[0].replBytes)
                assertEquals("google.com", c.dnsNames()["142.250.1.1"])
                c.connections()
                assertEquals(1, f.received.count { it[0] == "/ipv6/firewall/connection/print" })
            }
        }
    }
}

class StickyListTest {
    @Test fun keepsOrderAddsAtEndAndFadesOut() {
        val s = StickyList<Pair<String, Int>>(graceMs = 10_000) { it.first }
        assertEquals(listOf("a", "b"), s.update(0, listOf("a" to 1, "b" to 2)).map { it.key })
        // b got busier and c is new: a and b keep their places, c goes to the end, values update.
        val r = s.update(1000, listOf("b" to 9, "c" to 5, "a" to 1))
        assertEquals(listOf("a", "b", "c"), r.map { it.key })
        assertEquals(9, r[1].item.second)
        // a disappears: it stays, marked ended, until the grace time passes.
        val r2 = s.update(2000, listOf("b" to 9, "c" to 5))
        assertEquals(listOf("a", "b", "c"), r2.map { it.key })
        assertTrue(r2[0].ended)
        assertEquals(listOf("b", "c"), s.update(12_500, listOf("b" to 9, "c" to 5)).map { it.key })
        // a comes back before... (it is new again) and goes to the end
        assertEquals(listOf("b", "c", "a"), s.update(13_000, listOf("a" to 1, "b" to 9, "c" to 5)).map { it.key })
        // resort: next update takes the data order
        s.resort()
        assertEquals(listOf("b", "c", "a"), s.update(14_000, listOf("b" to 9, "c" to 5, "a" to 1)).map { it.key })
        s.resort()
        assertEquals(listOf("a", "c", "b"), s.update(15_000, listOf("a" to 50, "c" to 5, "b" to 1)).map { it.key })
    }

    @Test fun sitesGroupDevices() {
        val c = { src: String, dst: String, rate: String -> Conns.parse(mapOf("protocol" to "tcp", "src-address" to src, "dst-address" to dst, "repl-rate" to rate, "orig-rate" to "0bps"))!! }
        val s = ConnSummary.sites(listOf(c("192.168.88.10:1", "1.1.1.1:443", "1Mbps"), c("192.168.88.11:1", "1.1.1.1:443", "2Mbps"), c("192.168.88.10:2", "8.8.8.8:53", "0bps")))
        assertEquals("1.1.1.1", s[0].ip)
        assertEquals(listOf("192.168.88.10", "192.168.88.11"), s[0].devices)
        assertEquals(3_000_000.0, s[0].downBps, 1.0)
    }
}
