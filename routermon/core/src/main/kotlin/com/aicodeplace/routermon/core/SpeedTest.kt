package com.aicodeplace.routermon.core

import java.net.HttpURLConnection
import java.net.URL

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
