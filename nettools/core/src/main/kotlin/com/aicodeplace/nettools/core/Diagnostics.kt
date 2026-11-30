package com.aicodeplace.nettools.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

/** One ping reply, or a timeout. */
data class PingReply(val seq: Int, val ms: Double?, val ttl: Int?)

data class PingSummary(val sent: Int, val received: Int, val min: Double?, val avg: Double?, val max: Double?) {
    val lossPercent get() = if (sent == 0) 0 else (sent - received) * 100 / sent
}

/**
 * Ping using the system `ping` tool (available to apps on Android, no root needed) and, if that is
 * missing or blocked, a TCP "ping" (time to open a connection to port 443 / 80).
 */
object Ping {
    private val reply = Regex("""icmp_seq=(\d+).*?ttl=(\d+).*?time[=<]([\d.]+)""")
    private val unreachable = Regex("""(?i)(from .*?(unreachable|exceeded))|request timeout""")

    fun parseLine(line: String): PingReply? = reply.find(line)?.let { m ->
        PingReply(m.groupValues[1].toInt(), m.groupValues[3].toDouble(), m.groupValues[2].toInt())
    }

    fun summary(replies: List<PingReply>, sent: Int): PingSummary {
        val times = replies.mapNotNull { it.ms }
        return PingSummary(sent, times.size, times.minOrNull(), if (times.isEmpty()) null else times.average(), times.maxOrNull())
    }

    /** Returns false if the system ping tool couldn't be run (caller falls back to [tcp]). */
    fun system(host: String, count: Int, onReply: (PingReply) -> Unit, onText: (String) -> Unit, isCancelled: () -> Boolean): Boolean {
        return try {
            var seen = 0
            runLines(listOf("ping", "-c", count.toString(), "-W", "2", host), { line ->
                val r = parseLine(line)
                if (r != null) { seen++; onReply(r) } else if (unreachable.containsMatchIn(line)) onText(line.trim())
            }, isCancelled)
            true
        } catch (_: IOException) {
            false
        }
    }

    /** Connection time to a TCP port, as a ping substitute that always works. */
    fun tcp(host: String, count: Int, onReply: (PingReply) -> Unit, isCancelled: () -> Boolean) {
        val port = listOf(443, 80, 22, 53).firstOrNull { probe(host, it, 1500).first != PortState.Filtered } ?: 443
        for (i in 1..count) {
            if (isCancelled()) return
            val (state, ms) = probe(host, port, 2000)
            onReply(PingReply(i, if (state == PortState.Filtered) null else ms.toDouble(), null))
            Thread.sleep(max(0L, 1000 - ms))
        }
    }
}

data class Hop(val ttl: Int, val ip: String?, val ms: Double?, val name: String? = null)

/**
 * Traceroute without root: ping with increasing TTL. Each router that drops the packet replies
 * "Time to live exceeded" from its own address; the destination replies normally.
 */
object Traceroute {
    private val from = Regex("""(?i)from\s+([0-9a-f.:]+)""")
    private val ok = Regex("""(?i)bytes from\s+([0-9a-f.:]+).*time[=<]([\d.]+)""")

    /** Parses the output of `ping -c 1 -t TTL host` into a hop (ip null = no answer). */
    fun parseHop(ttl: Int, output: List<String>, ms: Double?): Pair<Hop, Boolean> {
        for (l in output) {
            ok.find(l)?.let { return Hop(ttl, it.groupValues[1].trimEnd(':'), it.groupValues[2].toDouble()) to true }
        }
        for (l in output) {
            if (l.contains("exceeded", true) || l.contains("unreachable", true)) {
                from.find(l)?.let { return Hop(ttl, it.groupValues[1].trimEnd(':'), ms) to l.contains("unreachable", true) }
            }
        }
        return Hop(ttl, null, null) to false
    }

    fun run(host: String, maxHops: Int = 30, onHop: (Hop) -> Unit, isCancelled: () -> Boolean) {
        for (ttl in 1..maxHops) {
            if (isCancelled()) return
            val lines = ArrayList<String>()
            val t0 = System.nanoTime()
            runLines(listOf("ping", "-c", "1", "-W", "2", "-t", ttl.toString(), host), { lines += it }, isCancelled)
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            val (hop, done) = parseHop(ttl, lines, ms)
            onHop(hop.copy(name = hop.ip?.let { Names.reverseDns(it) }))
            if (done) return
        }
    }
}

data class SpeedResult(val latencyMs: Double, val downloadMbps: Double, val uploadMbps: Double)

/**
 * Internet speed test against Cloudflare's public speed-test endpoints (no account or key):
 * latency = median of small requests; download/upload = several parallel transfers for a few
 * seconds each, measured in megabits per second.
 */
class SpeedTest(private val base: String = "https://speed.cloudflare.com") {
    fun latency(samples: Int = 8): Double {
        val times = (1..samples).map {
            val t0 = System.nanoTime()
            get("$base/__down?bytes=0").let { c -> try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() } }
            (System.nanoTime() - t0) / 1_000_000.0
        }.sorted()
        return times[times.size / 2]
    }

    fun download(seconds: Double = 6.0, onMbps: (Double) -> Unit, isCancelled: () -> Boolean): Double =
        measure(seconds, onMbps, isCancelled) { counter ->
            val c = get("$base/__down?bytes=25000000")
            c.inputStream.use { s -> val buf = ByteArray(64 * 1024); while (!isCancelled()) { val n = s.read(buf); if (n < 0) break; counter(n.toLong()) } }
        }

    fun upload(seconds: Double = 6.0, onMbps: (Double) -> Unit, isCancelled: () -> Boolean): Double =
        measure(seconds, onMbps, isCancelled) { counter ->
            val c = URL("$base/__up").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 10000; c.readTimeout = 20000
            val chunk = ByteArray(64 * 1024)
            val size = 10_000_000
            c.setFixedLengthStreamingMode(size)
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.outputStream.use { o -> var sent = 0; while (sent < size && !isCancelled()) { val n = minOf(chunk.size, size - sent); o.write(chunk, 0, n); sent += n; counter(n.toLong()) } }
            try { c.inputStream.use { it.readBytes() } } catch (_: Exception) {}
            c.disconnect()
        }

    private fun get(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 20000; useCaches = false }

    /** Runs 4 parallel streams (restarting each when it finishes) for [seconds]; returns Mbps. */
    private fun measure(seconds: Double, onMbps: (Double) -> Unit, isCancelled: () -> Boolean, stream: ((Long) -> Unit) -> Unit): Double {
        val bytes = java.util.concurrent.atomic.AtomicLong(0)
        val start = System.nanoTime()
        val end = start + (seconds * 1e9).toLong()
        val stop = { isCancelled() || System.nanoTime() > end }
        val threads = (1..4).map {
            Thread {
                while (!stop()) try { stream { n -> bytes.addAndGet(n); if (stop()) throw StopTransfer() } } catch (_: StopTransfer) { break } catch (_: Exception) { if (stop()) break; Thread.sleep(200) }
            }.apply { isDaemon = true; start() }
        }
        while (threads.any { it.isAlive } && !stop()) {
            Thread.sleep(250)
            onMbps(mbps(bytes.get(), System.nanoTime() - start))
        }
        threads.forEach { it.join(3000) }
        val result = mbps(bytes.get(), minOf(System.nanoTime(), end) - start)
        onMbps(result)
        return result
    }

    private class StopTransfer : RuntimeException()

    private fun mbps(bytes: Long, nanos: Long) = if (nanos <= 0) 0.0 else bytes * 8 / (nanos / 1e9) / 1e6
}
