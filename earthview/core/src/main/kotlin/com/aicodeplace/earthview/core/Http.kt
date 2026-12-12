package com.aicodeplace.earthview.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpException(val code: Int, message: String) : IOException(message)

/** A tiny HTTP client on HttpURLConnection, so the same code runs on Android and in JVM tests. */
object Http {
    var userAgent = "EarthView-Android"
    var timeoutMs = 30_000

    fun get(url: String, headers: Map<String, String> = emptyMap()): ByteArray = request("GET", url, headers, null)

    fun getText(url: String, headers: Map<String, String> = emptyMap()): String = String(get(url, headers), Charsets.UTF_8)

    fun post(url: String, body: String, contentType: String, headers: Map<String, String> = emptyMap()): ByteArray =
        request("POST", url, headers + ("Content-Type" to contentType), body.toByteArray(Charsets.UTF_8))

    private fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs * 2
            c.setRequestProperty("User-Agent", userAgent)
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = (c.errorStream?.use { it.readBytes() } ?: ByteArray(0)).toString(Charsets.UTF_8)
                throw HttpException(code, explain(code, url, err))
            }
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    private fun explain(code: Int, url: String, body: String): String {
        val host = runCatching { URL(url).host }.getOrDefault(url)
        val hint = when (code) {
            401, 403 -> "the key or login was refused"
            404 -> "no data for this time or place"
            429 -> "too many requests; try again in a minute"
            in 500..599 -> "the server is busy or down"
            else -> "request failed"
        }
        val detail = body.replace(Regex("\\s+"), " ").take(160)
        return "$host: $hint (HTTP $code)" + if (detail.isNotBlank()) " — $detail" else ""
    }
}
