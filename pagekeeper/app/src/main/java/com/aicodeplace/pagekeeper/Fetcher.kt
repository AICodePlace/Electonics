package com.aicodeplace.pagekeeper

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream

/**
 * Minimal HTTP GET for fetching a web page and its images. Follows redirects
 * (including http<->https, which HttpURLConnection won't do on its own), sends a
 * desktop browser User-Agent so sites return the full article, and decodes the
 * body with the charset from the headers or a <meta charset> tag.
 */
object Fetcher {
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0 Safari/537.36"
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_REDIRECTS = 6

    class Response(val finalUrl: String, val contentType: String, val bytes: ByteArray) {
        fun text(): String {
            val cs = charsetFromType(contentType) ?: charsetFromMeta(bytes) ?: "UTF-8"
            return runCatching { String(bytes, charset(cs)) }.getOrElse { String(bytes, Charsets.UTF_8) }
        }
    }

    /**
     * [deadline] is an absolute System.currentTimeMillis() cutoff for the whole transfer (so a
     * slow, rate-limited site can't hang a save forever); [stop] lets a cancelled/paused job abort
     * mid-download. Both throw IOException when tripped.
     */
    fun get(
        url: String,
        timeoutMs: Int = 20000,
        maxBytes: Int = MAX_BYTES,
        deadline: Long = Long.MAX_VALUE,
        stop: () -> Boolean = { false },
    ): Response {
        var current = url
        var redirects = 0
        while (true) {
            if (stop()) throw IOException("paused")
            if (System.currentTimeMillis() > deadline) throw IOException("timed out")
            val remaining = (deadline - System.currentTimeMillis()).coerceIn(1000L, timeoutMs.toLong()).toInt()
            val c = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = minOf(timeoutMs, remaining)
                readTimeout = minOf(timeoutMs, remaining)
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,image/*,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en,*;q=0.5")
                setRequestProperty("Accept-Encoding", "gzip, deflate")
                // Don't reuse pooled sockets: after a network blip a kept-alive connection can be
                // half-dead and hang the next request until it times out (the classic "stuck until
                // I toggle Wi-Fi"). A fresh connection each time avoids that.
                setRequestProperty("Connection", "close")
            }
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IOException("redirect without a location")
                    if (++redirects > MAX_REDIRECTS) throw IOException("too many redirects")
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code !in 200..299) throw IOException("HTTP $code")
                val enc = c.contentEncoding?.lowercase()
                val raw = (if (code >= 400) c.errorStream else c.inputStream) ?: throw IOException("empty response")
                val stream = when (enc) {
                    "gzip" -> GZIPInputStream(raw)
                    "deflate" -> InflaterInputStream(raw)
                    else -> raw
                }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                stream.use {
                    while (true) {
                        val n = it.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > maxBytes) throw IOException("page too large")
                        if (stop()) throw IOException("paused")
                        if (System.currentTimeMillis() > deadline) throw IOException("timed out")
                    }
                }
                return Response(current, c.contentType ?: "", out.toByteArray())
            } finally {
                c.disconnect()
            }
        }
    }

    private fun charsetFromType(ct: String): String? =
        Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(ct)?.groupValues?.get(1)

    private fun charsetFromMeta(bytes: ByteArray): String? {
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        return Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
    }
}
