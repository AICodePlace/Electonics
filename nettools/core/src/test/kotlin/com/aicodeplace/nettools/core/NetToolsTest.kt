package com.aicodeplace.nettools.core

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.Collections

class NetToolsTest {
    /** Some sandboxes/VPNs answer for every address; then "silent host" checks can't be tested. */
    private val networkIntercepted by lazy { probe("192.0.2.1", 80, 300).first != PortState.Filtered }

    @Test fun subnet() {
        val h = DeviceScanner.hostsOf("192.168.1.77", 24)
        assertEquals(254, h.size); assertEquals("192.168.1.1", h.first()); assertEquals("192.168.1.254", h.last())
        assertEquals("192.168.1.255", WakeOnLan.broadcastOf("192.168.1.77", 24))
        assertEquals("10.0.3.255", WakeOnLan.broadcastOf("10.0.1.5", 22))
    }

    @Test fun probeOpenClosedAndSilent() {
        ServerSocket(0).use { s ->
            assertEquals(PortState.Open, probe("127.0.0.1", s.localPort, 500).first)
        }
        val freePort = ServerSocket(0).use { it.localPort }
        assertEquals(PortState.Closed, probe("127.0.0.1", freePort, 500).first)
        if (!networkIntercepted) assertEquals(PortState.Filtered, probe("192.0.2.1", 80, 300).first) // TEST-NET: never answers
        else println("network intercepted: skipping silent-address check")
    }

    @Test fun deviceScanFindsLiveHostOnly() {
        ServerSocket(0).use { s ->
            val found = Collections.synchronizedList(ArrayList<Device>())
            DeviceScanner.scan(listOf("127.0.0.1", "192.0.2.1"), ports = listOf(s.localPort, 1), timeoutMs = 300, selfIp = null,
                onFound = { found += it }, onProgress = { _, _ -> }, isCancelled = { false })
            println("found: $found")
            val d = if (networkIntercepted) found.single { it.ip == "127.0.0.1" } else found.single()
            assertEquals("127.0.0.1", d.ip)
            assertEquals(listOf(s.localPort), d.openPorts)
        }
    }

    @Test fun portScanFindsOpenPorts() {
        ServerSocket(0).use { a -> ServerSocket(0).use { b ->
            val open = Collections.synchronizedList(ArrayList<Int>())
            val ports = listOf(a.localPort, b.localPort, ServerSocket(0).use { it.localPort })
            PortScanner.scan("localhost", ports, 500, onOpen = { open += it }, onProgress = { _, _ -> }, isCancelled = { false })
            assertEquals(setOf(a.localPort, b.localPort), open.toSet())
        } }
        assertEquals(listOf(22, 80, 8000, 8001, 8002), PortScanner.parse("22, 80,8000-8002,99999"))
    }

    @Test fun wakeOnLanPacket() {
        val p = WakeOnLan.packet("AA:bb-cc:dd:ee:01")
        assertEquals(102, p.size)
        assertTrue(p.take(6).all { it == 0xff.toByte() })
        assertEquals(0xAA.toByte(), p[6]); assertEquals(0x01.toByte(), p[101])
        try { WakeOnLan.parseMac("12:34"); throw AssertionError("should reject") } catch (_: IllegalArgumentException) {}
    }

    @Test fun pingParsing() {
        // Android / Linux iputils output
        val r = Ping.parseLine("64 bytes from 192.168.1.1: icmp_seq=3 ttl=64 time=2.47 ms")!!
        assertEquals(3, r.seq); assertEquals(64, r.ttl); assertEquals(2.47, r.ms!!, 0.001)
        assertNotNull(Ping.parseLine("64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time<1 ms"))
        assertNull(Ping.parseLine("PING 192.168.1.1 (192.168.1.1) 56(84) bytes of data."))
        val s = Ping.summary(listOf(PingReply(1, 2.0, 64), PingReply(2, 4.0, 64)), 4)
        assertEquals(50, s.lossPercent); assertEquals(3.0, s.avg!!, 0.001)
    }

    @Test fun tracerouteParsing() {
        val (hop1, done1) = Traceroute.parseHop(1, listOf(
            "PING 8.8.8.8 (8.8.8.8) 56(84) bytes of data.",
            "From 192.168.1.1 icmp_seq=1 Time to live exceeded",
        ), 3.2)
        assertEquals("192.168.1.1", hop1.ip); assertTrue(!done1)
        val (hop9, done9) = Traceroute.parseHop(9, listOf("64 bytes from 8.8.8.8: icmp_seq=1 ttl=117 time=14.1 ms"), 15.0)
        assertEquals("8.8.8.8", hop9.ip); assertEquals(14.1, hop9.ms!!, 0.01); assertTrue(done9)
        val (silent, _) = Traceroute.parseHop(4, listOf("--- 8.8.8.8 ping statistics ---", "1 packets transmitted, 0 received"), null)
        assertNull(silent.ip)
    }

    @Test fun systemPingLocalhost() {
        val replies = ArrayList<PingReply>()
        val ran = Ping.system("127.0.0.1", 2, { replies += it }, {}, { false })
        println("system ping available=$ran replies=$replies")
        if (ran) assertTrue(replies.isNotEmpty())
        val tcp = ArrayList<PingReply>()
        ServerSocket(443.takeIf { false } ?: 0).use { Ping.tcp("127.0.0.1", 1, { tcp += it }, { false }) }
        assertEquals(1, tcp.size)
    }

    @Test fun dnsLookup() {
        val r = Dns.lookup("localhost")
        assertTrue(r.addresses.isNotEmpty())
    }

    @Test fun speedTestAgainstLocalServer() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/__down") { ex ->
                val n = ex.requestURI.query.substringAfter("bytes=").toLong()
                ex.sendResponseHeaders(200, if (n == 0L) -1 else n)
                ex.responseBody.use { o -> var left = n; val buf = ByteArray(65536); while (left > 0) { val k = minOf(left, buf.size.toLong()).toInt(); try { o.write(buf, 0, k) } catch (_: Exception) { break }; left -= k } }
            }
            createContext("/__up") { ex -> ex.requestBody.use { it.readBytes() }; ex.sendResponseHeaders(200, -1); ex.close() }
            executor = java.util.concurrent.Executors.newFixedThreadPool(8)
            start()
        }
        try {
            val st = SpeedTest("http://127.0.0.1:${server.address.port}")
            val lat = st.latency(3)
            val down = st.download(1.0, {}, { false })
            val up = st.upload(1.0, {}, { false })
            println("local speed test: latency=%.1f ms down=%.0f Mbps up=%.0f Mbps".format(lat, down, up))
            assertTrue(lat >= 0); assertTrue(down > 10); assertTrue(up > 10)
        } finally { server.stop(0) }
    }

    @Test fun netbiosQueryShape() {
        val q = Names.nbstatQuery()
        assertEquals(50, q.size)
        assertEquals(0x21, q[q.size - 3].toInt()) // NBSTAT type
        println("NetBIOS name of 127.0.0.1: " + Names.netbios("127.0.0.1"))
    }
}
